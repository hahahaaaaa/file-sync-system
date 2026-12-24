import { CronDate, CronExpressionParser } from 'cron-parser'

// SyncSchedulerService 只在 CUSTOM 模式读取 cronExpression。
const syncDefaults = {
  HOURLY: '0 0 * * * ?',
  DAILY: '0 0 2 * * ?',
  WEEKLY: '0 0 2 ? * SUN'
}
export const weekdays = ['MON', 'TUE', 'WED', 'THU', 'FRI', 'SAT', 'SUN']
export const pad = n => String(n).padStart(2, '0')
export const dayMs = 86400000

export function scheduleSummary(p) {
  if (p.mode === 'WEEKLY') return '每周' + p.days.map(i => '一二三四五六日'[i]).join('、') + ' ' + p.time
  if (p.mode === 'DAILY') return '每天 ' + p.time
  if (p.mode === 'MONTHLY') return '每月' + (p.date === 'L' ? '最后一天' : p.date + ' 日') + ' ' + p.time
  if (p.mode === 'INTERVAL') return '每 ' + p.interval + ' 分钟'
  if (p.mode === 'HOURLY') return '每小时 ' + pad(p.minute) + ' 分'
  return p.mode === 'OFF' ? '手动' : '自定义计划'
}

export function readSchedule(kind, form) {
  if (kind === 'Backup') return form.cron || '0 0 3 * * ?'
  if (kind === 'Sync') return syncDefaults[form.syncFrequency] ?? form.cronExpression ?? ''
  if (kind === 'VideoStrm') return form.cronExpression || ''
  if (!form.scheduleEnabled) return ''
  return form.cronExpression || (kind === 'Duplicates' ? syncDefaults.HOURLY : '')
}

export function scheduleFields(kind, cron) {
  if (kind === 'Backup') return { cron }
  if (kind === 'Sync') {
    const syncFrequency = Object.keys(syncDefaults).find(k => syncDefaults[k] === cron) || 'CUSTOM'
    return { syncFrequency, cronExpression: cron }
  }
  if (kind === 'VideoStrm') {
    const mode = parseSchedule(cron).mode
    return { scheduleFrequency: mode === 'MONTHLY' || mode === 'OFF' ? 'CUSTOM' : mode, cronExpression: cron }
  }
  return { scheduleEnabled: !!cron, cronExpression: cron }
}

export function serializeSchedule(plan) {
  const [h, m] = plan.time.split(':').map(Number)
  if (!plan.time && ['DAILY', 'WEEKLY', 'MONTHLY'].includes(plan.mode)) return ''
  switch (plan.mode) {
    case 'OFF': return ''
    case 'INTERVAL': return '0 */' + plan.interval + ' * * * ?'
    case 'HOURLY': return '0 ' + plan.minute + ' * * * ?'
    case 'DAILY': return '0 ' + m + ' ' + h + ' * * ?'
    case 'WEEKLY': return plan.days.length ? '0 ' + m + ' ' + h + ' ? * ' + plan.days.map(i => weekdays[i]).join(',') : ''
    case 'MONTHLY': return '0 ' + m + ' ' + h + ' ' + plan.date + ' * ?'
    default: return plan.custom.trim()
  }
}

// 只有能无损还原的表达式才进入简易模式，其他历史值保留原文。
export function parseSchedule(cron) {
  const plan = { mode: 'OFF', time: '02:00', minute: 0, interval: 15, days: [0], date: 1, custom: cron || syncDefaults.DAILY }
  if (!cron) return plan
  const [, m, h, date, , dow] = cron.split(/\s+/)
  if (/^\*\/([1-9]|[1-5]\d)$/.test(m)) {
    plan.mode = 'INTERVAL'
    plan.interval = Number(m.slice(2))
  } else if (/^([0-5]?\d)$/.test(m) && h === '*') {
    plan.mode = 'HOURLY'
    plan.minute = Number(m)
  } else if (/^[0-5]?\d$/.test(m) && /^([01]?\d|2[0-3])$/.test(h)) {
    plan.time = pad(h) + ':' + pad(m)
    if (date === '*') plan.mode = 'DAILY'
    else if (date === '?' && dow?.split(',').every(d => weekdays.includes(d))) {
      plan.mode = 'WEEKLY'
      plan.days = dow.split(',').map(d => weekdays.indexOf(d))
    } else if (/^(L|[1-9]|[12]\d|3[01])$/.test(date)) {
      plan.mode = 'MONTHLY'
      plan.date = date === 'L' ? date : Number(date)
    }
  }
  if (serializeSchedule(plan) !== cron) plan.mode = 'CUSTOM'
  return plan
}

// Quartz 的 1 是星期日，cron-parser 的 0 是星期日。只转换用于预览的副本。
function previewExpression(cron, spring) {
  const fields = cron.toUpperCase().split(/\s+/)
  // 备份由 Spring CronExpression 调度，数字星期与 cron-parser 一致。
  if (spring) return fields.length === 6 ? fields.join(' ') : null
  if (fields.length !== 6 || (fields[3] === '?') === (fields[5] === '?')) return null
  if (fields[5] !== '?') {
    fields[5] = fields[5].replace(/(^|[,-])(\d+)/g, (_, prefix, value) => {
      if (+value < 1 || +value > 7) throw new Error('星期应为 1 到 7')
      return prefix + (+value - 1)
    })
  }
  return fields.join(' ')
}

export function previewSchedule(cron, now, { zone = 'Asia/Shanghai', spring = false } = {}) {
  const expression = previewExpression(cron, spring)
  if (!expression) throw new Error(spring ? '请填写六段 Spring 表达式' : '请填写六段 Quartz 表达式，日期和星期其中一项应为 ?')
  // 预览组件用 UTC 字段展示计划所在地的日期和时间。先按当地钟面枚举，
  // 再排除夏令时跳过的时间，避免 cron-parser 跳过切换后的第一个整点。
  const displayTime = d => Date.UTC(d.getFullYear(), d.getMonth(), d.getDate(), d.getHours(), d.getMinutes(), d.getSeconds())
  function iterator(at) {
    const cursor = CronExpressionParser.parse(expression, { tz: 'UTC', currentDate: new Date(at) })
    return () => {
      let candidate = cursor.next().toDate()
      while (displayTime(new CronDate(candidate.toISOString().slice(0, 19), zone)) !== +candidate) {
        candidate = cursor.next().toDate()
      }
      return candidate
    }
  }
  const runs = Array.from({ length: 3 }, iterator(displayTime(new CronDate(new Date(now), zone))))
  // 从每天零点直接找下一次触发，跳过空白日期和高频任务的当天重复触发。
  function calendar(start) {
    const cells = Array((new Date(start).getUTCDay() + 6) % 7).fill(null)
    const first = Math.floor(+runs[0] / dayMs) * dayMs
    let next = first
    for (let a = start; new Date(a).getUTCMonth() === new Date(start).getUTCMonth(); a += dayMs) {
      if (next < a) next = Math.floor(+iterator(a - 1)() / dayMs) * dayMs
      cells.push({ day: new Date(a).getUTCDate(), has: next === a, first: first === a })
    }
    return cells
  }
  return { runs, calendar, zone }
}

