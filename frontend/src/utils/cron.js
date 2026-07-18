import { CronExpressionParser } from 'cron-parser'

export const PRESET_CRON = {
  EVERY_5_MIN: '0 */5 * * * ?',
  EVERY_10_MIN: '0 */10 * * * ?',
  EVERY_15_MIN: '0 */15 * * * ?',
  EVERY_30_MIN: '0 */30 * * * ?',
  HOURLY: '0 0 * * * ?',
  EVERY_2_HOURS: '0 */2 * * * ?',
  EVERY_4_HOURS: '0 */4 * * * ?',
  EVERY_6_HOURS: '0 */6 * * * ?',
  EVERY_12_HOURS: '0 */12 * * * ?',
  DAILY: '0 0 2 * * ?',
  WEEKLY: '0 0 2 ? * MON'
}

export const FREQUENCY_TYPES = [
  { value: 'INTERVAL', label: '每 N 分钟' },
  { value: 'HOURLY', label: '每小时' },
  { value: 'DAILY', label: '每天' },
  { value: 'WEEKLY', label: '每周' },
  { value: 'CUSTOM', label: '自定义' }
]

export const WEEK_DAYS = [
  { value: 1, label: '周日' },
  { value: 2, label: '周一' },
  { value: 3, label: '周二' },
  { value: 4, label: '周三' },
  { value: 5, label: '周四' },
  { value: 6, label: '周五' },
  { value: 7, label: '周六' }
]

export function validateCron(cronExpression) {
  if (!cronExpression || typeof cronExpression !== 'string') {
    return { valid: false, error: 'Cron 表达式不能为空' }
  }
  
  const cron = cronExpression.trim()
  if (!cron) {
    return { valid: false, error: 'Cron 表达式不能为空' }
  }
  
  const cronRegex = /^(\d+|\*|\?|\d+-\d+|\d+\/\d+)(\s+(\d+|\*|\?|\d+-\d+|\d+\/\d+)){5}$/
  if (!cronRegex.test(cron)) {
    return { valid: false, error: 'Cron 表达式格式不正确，应为 6 个字段' }
  }
  
  try {
    CronExpressionParser.parse(cron)
    return { valid: true, error: null }
  } catch (error) {
    return { valid: false, error: `Cron 表达式解析失败：${error.message}` }
  }
}

export function frequencyToCron(frequency, options = {}) {
  const {
    intervalMinutes = 30,
    dailyHour = 2,
    dailyMinute = 0,
    weeklyDay = 1,
    monthlyDay = 1
  } = options
  
  switch (frequency) {
    case 'INTERVAL':
      if (intervalMinutes <= 0 || intervalMinutes > 60) {
        return PRESET_CRON.EVERY_30_MIN
      }
      if (intervalMinutes === 5) return PRESET_CRON.EVERY_5_MIN
      if (intervalMinutes === 10) return PRESET_CRON.EVERY_10_MIN
      if (intervalMinutes === 15) return PRESET_CRON.EVERY_15_MIN
      if (intervalMinutes === 30) return PRESET_CRON.EVERY_30_MIN
      return `0 */${intervalMinutes} * * * ?`
    
    case 'HOURLY':
      return PRESET_CRON.HOURLY
    
    case 'DAILY':
      const h = Number(dailyHour) || 2
      const m = Number(dailyMinute) || 0
      return `0 ${m} ${h} * * ?`
    
    case 'WEEKLY':
      const day = Number(weeklyDay) || 1
      const dh = Number(dailyHour) || 2
      const dm = Number(dailyMinute) || 0
      return `0 ${dm} ${dh} ? * ${day}`
    
    case 'MONTHLY':
      const mDay = Number(monthlyDay) || 1
      const mh = Number(dailyHour) || 2
      const mm = Number(dailyMinute) || 0
      return `0 ${mm} ${mh} ${mDay} * ?`
    
    case 'CUSTOM':
    default:
      return options.cronExpression || ''
  }
}

export function cronToFrequency(cronExpression) {
  if (!cronExpression || typeof cronExpression !== 'string') {
    return { frequency: 'CUSTOM', options: {} }
  }
  
  const cron = cronExpression.trim()
  const parts = cron.split(/\s+/)
  
  if (parts.length !== 6) {
    return { frequency: 'CUSTOM', options: {} }
  }
  
  const [second, minute, hour, day, month, week] = parts
  
  if (minute.startsWith('*/')) {
    const interval = parseInt(minute.substring(2))
    if ([5, 10, 15, 30].includes(interval)) {
      return { frequency: 'INTERVAL', options: { intervalMinutes: interval } }
    }
    return { frequency: 'INTERVAL', options: { intervalMinutes: interval } }
  }
  
  if (hour === '*' && minute === '0') {
    return { frequency: 'HOURLY', options: {} }
  }
  
  if (hour.startsWith('*/')) {
    const interval = parseInt(hour.substring(2))
    if (interval === 2) return { frequency: 'HOURLY', options: { everyNHours: 2 } }
    if (interval === 4) return { frequency: 'HOURLY', options: { everyNHours: 4 } }
    if (interval === 6) return { frequency: 'HOURLY', options: { everyNHours: 6 } }
    if (interval === 12) return { frequency: 'HOURLY', options: { everyNHours: 12 } }
    return { frequency: 'HOURLY', options: { everyNHours: interval } }
  }
  
  if (day === '*' && week === '?') {
    const h = parseInt(hour) || 2
    const m = parseInt(minute) || 0
    return { frequency: 'DAILY', options: { dailyHour: h, dailyMinute: m } }
  }
  
  if (day === '?' && !['?', '*'].includes(week)) {
    const w = parseInt(week) || 1
    const h = parseInt(hour) || 2
    const m = parseInt(minute) || 0
    return { frequency: 'WEEKLY', options: { weeklyDay: w, dailyHour: h, dailyMinute: m } }
  }
  
  if (!['?', '*'].includes(day) && week === '?') {
    const d = parseInt(day) || 1
    const h = parseInt(hour) || 2
    const m = parseInt(minute) || 0
    return { frequency: 'MONTHLY', options: { monthlyDay: d, dailyHour: h, dailyMinute: m } }
  }
  
  return { frequency: 'CUSTOM', options: {} }
}

export function describeCron(cronExpression) {
  if (!cronExpression || typeof cronExpression !== 'string') {
    return '未设置定时'
  }
  
  const cron = cronExpression.trim()
  if (!cron) {
    return '未设置定时'
  }
  
  const { frequency, options } = cronToFrequency(cron)
  
  switch (frequency) {
    case 'INTERVAL':
      return `每${options.intervalMinutes || 30}分钟执行一次`
    
    case 'HOURLY':
      if (options.everyNHours) {
        return `每${options.everyNHours}小时执行一次`
      }
      return '每小时执行一次'
    
    case 'DAILY':
      const h = String(options.dailyHour || 2).padStart(2, '0')
      const m = String(options.dailyMinute || 0).padStart(2, '0')
      return `每天${h}:${m}执行一次`
    
    case 'WEEKLY':
      const wh = String(options.dailyHour || 2).padStart(2, '0')
      const wm = String(options.dailyMinute || 0).padStart(2, '0')
      const dayLabel = WEEK_DAYS.find(d => d.value === options.weeklyDay)?.label || '周一'
      return `每周${dayLabel}${wh}:${wm}执行一次`
    
    case 'MONTHLY':
      const mh = String(options.dailyHour || 2).padStart(2, '0')
      const mm = String(options.dailyMinute || 0).padStart(2, '0')
      return `每月${options.monthlyDay || 1}日${mh}:${mm}执行一次`
    
    case 'CUSTOM':
    default:
      return '自定义 Cron 表达式'
  }
}

export function getNextRunTime(cronExpression, fromDate = new Date()) {
  if (!cronExpression || typeof cronExpression !== 'string') {
    return null
  }
  
  try {
    const cron = cronExpression.trim()
    if (!cron) return null
    
    const interval = CronExpressionParser.parse(cron, {
      currentDate: fromDate
    })
    
    const next = interval.next()
    return next.toDate().toLocaleString('zh-CN', {
      year: 'numeric',
      month: '2-digit',
      day: '2-digit',
      hour: '2-digit',
      minute: '2-digit',
      second: '2-digit'
    })
  } catch (error) {
    console.error('计算下次执行时间失败:', error)
    return null
  }
}

export function buildCronFromBuilder(builderConfig) {
  const { mode, everyNMinutes, everyNHours, dailyTime, weeklyDay, monthlyDay } = builderConfig
  
  switch (mode) {
    case 'minute':
      if (!everyNMinutes || everyNMinutes <= 0) return PRESET_CRON.EVERY_5_MIN
      if (everyNMinutes === 1) return '0 * * * * ?'
      return `0 */${everyNMinutes} * * * ?`
    
    case 'hour':
      if (!everyNHours || everyNHours <= 0) return PRESET_CRON.HOURLY
      if (everyNHours === 1) return PRESET_CRON.HOURLY
      return `0 0 */${everyNHours} * * ?`
    
    case 'day':
      const time = dailyTime || '02:00'
      const [h, m] = time.split(':').map(n => parseInt(n) || 0)
      return `0 ${m} ${h} * * ?`
    
    case 'week':
      const wDay = weeklyDay || 1
      const wTime = dailyTime || '02:00'
      const [wh, wm] = wTime.split(':').map(n => parseInt(n) || 0)
      return `0 ${wm} ${wh} ? * ${wDay}`
    
    case 'month':
      const mDay = monthlyDay || 1
      const mTime = dailyTime || '02:00'
      const [mh, mm] = mTime.split(':').map(n => parseInt(n) || 0)
      return `0 ${mm} ${mh} ${mDay} * ?`
    
    default:
      return PRESET_CRON.DAILY
  }
}

export function guessFrequencyFromCron(cronExpression) {
  if (!cronExpression || typeof cronExpression !== 'string') {
    return 'CUSTOM'
  }
  
  const cron = cronExpression.trim()
  const { frequency } = cronToFrequency(cron)
  return frequency
}
