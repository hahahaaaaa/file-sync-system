import test from 'node:test'
import assert from 'node:assert/strict'
import { parseSchedule, previewSchedule, readSchedule, scheduleFields, scheduleSummary, serializeSchedule } from './taskSchedule.js'

test('备份复用任务调度表单，停用不丢失计划，应用时间只更新 cron', () => {
  const daily = parseSchedule(readSchedule('Backup', {}))
  assert.equal(scheduleSummary(daily), '每天 03:00')
  const weekly = { ...daily, mode: 'WEEKLY', days: [0, 2, 4], time: '08:15' }
  assert.equal(scheduleSummary(weekly), '每周一、三、五 08:15')
  const fields = scheduleFields('Backup', serializeSchedule(weekly))
  assert.deepEqual(fields, { cron: '0 15 8 ? * MON,WED,FRI' })
  assert.equal(readSchedule('Backup', { ...fields, enabled: false }), fields.cron)
  const custom = '0 30 9 ? * MON#2'
  assert.equal(serializeSchedule(parseSchedule(readSchedule('Backup', { cron: custom }))), custom)
})

test('备份按 Spring 的数字星期和所选时区预览，跨夏令时仍保持本地执行时间', () => {
  const now = Date.parse('2026-03-07T08:10:00Z')
  const options = { zone: 'America/New_York', spring: true }
  const result = previewSchedule('0 0 3 * * ?', now, options)
  assert.deepEqual(result.runs.map(d => d.toISOString().slice(0, 16)), [
    '2026-03-08T03:00', '2026-03-09T03:00', '2026-03-10T03:00'
  ])
  const skipped = previewSchedule('0 30 2 * * ?', now, options)
  assert.equal(skipped.runs[0].toISOString().slice(0, 16), '2026-03-09T02:30')
  const monday = previewSchedule('0 0 0 ? * 1', now, options)
  assert.deepEqual(monday.calendar(Date.UTC(2026, 2)).filter(c => c?.has).map(c => c.day), [9, 16, 23, 30])
})

test('同步任务采用服务端固定频率，非默认时间写入 CUSTOM', () => {
  assert.equal(readSchedule('Sync', { syncFrequency: 'WEEKLY', cronExpression: '0 0 1 * * ?' }), '0 0 2 ? * SUN')
  assert.equal(scheduleFields('Sync', '0 0 2 * * ?').syncFrequency, 'DAILY')
  assert.equal(scheduleFields('Sync', '0 25 8 ? * MON,WED').syncFrequency, 'CUSTOM')
  assert.equal(readSchedule('Duplicates', { scheduleEnabled: true }), '0 0 * * * ?')
  assert.equal(readSchedule('NovelCrawler', { scheduleEnabled: false }), '')
})

test('可视化与自定义表达式均无损回填', () => {
  for (const cron of ['', '0 */15 * * * ?', '0 25 * * * ?', '0 0 0 * * ?', '0 25 8 ? * MON,WED',
    '0 0 2 31 * ?', '0 0 2 L * ?', '0 35 3 ? * 2-6', '0 0 12 ? * MON#2']) {
    assert.equal(serializeSchedule(parseSchedule(cron)), cron)
  }
})

test('按北京时间预览多个星期，Quartz 数字星期从周日开始', () => {
  const now = Date.parse('2026-12-20T23:59:00+08:00')
  for (const days of ['MON,WED', '2,4']) {
    const result = previewSchedule('0 25 8 ? * ' + days, now)
    assert.deepEqual(result.runs.map(d => d.toISOString().slice(0, 16)), [
      '2026-12-21T08:25', '2026-12-23T08:25', '2026-12-28T08:25'
    ])
    assert.deepEqual(result.calendar(Date.UTC(2026, 11)).filter(c => c?.has).map(c => c.day), [21, 23, 28, 30])
  }
})

test('每月 31 日跳过短月，最后一天覆盖闰年二月', () => {
  const now = Date.parse('2028-01-01T00:00:00+08:00')
  const dates = day => previewSchedule('0 0 2 ' + day + ' * ?', now).runs.map(d => d.toISOString().slice(5, 10))
  assert.deepEqual(dates(31), ['01-31', '03-31', '05-31'])
  assert.deepEqual(dates('L'), ['01-31', '02-29', '03-31'])
  assert.throws(() => previewSchedule('0 0 2 * * *', now))
})
