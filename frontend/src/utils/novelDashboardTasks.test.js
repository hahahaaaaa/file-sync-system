import test from 'node:test'
import assert from 'node:assert/strict'
import { loadCrawlerTasks, novelDashboardTasks } from './novelDashboardTasks.js'

test('采集按内容类型分类，列表和运行进度不展示作品名或章节名', () => {
  const item = { id: 39, siteCode: 'uaa', taskType: 'CRAWL_LIST', status: 'RUNNING',
    currentArticleTitle: '作品标题', currentArticleChapterTitle: '章节标题', currentArticleChapterNo: 3 }
  const rows = novelDashboardTasks([
    { ...item, contentType: 'comic' },
    { ...item, id: 67, contentType: 'novel' },
    { ...item, id: 12, requestJson: '{"contentType":"comic"}' }
  ], [])
  assert.deepEqual(rows.map(t => t._type), ['comic', 'crawler', 'comic'])
  assert.equal(rows[0].taskName, 'UAA 列表采集 #39')
  assert.equal(rows[0].currentFile, '第 3 话')
  assert.equal(rows[1].currentFile, '第 3 章')
  assert.doesNotMatch(JSON.stringify(rows), /作品标题|章节标题/)
})

test('读取所有采集页，相同任务只保留一个条目', async () => {
  const tasks = await loadCrawlerTasks(async ({ page }) => ({
    success: true, data: { totalPages: 2, content: [{ id: page }, { id: page + 1 }] }
  }))
  assert.deepEqual([...tasks.keys()], [0, 1, 2])
})

test('追更执行记录与订阅按作品合并，暂停和取消不计入运行中', () => {
  const subscriptions = [
    { id: 1, articleId: 42, title: '追更作品' },
    { id: 2, articleId: 43, paused: true }
  ]
  const tasks = [
    { id: 1, status: 'FAILED', phase: 'cancelled' },
    { id: 2, status: 'RUNNING', taskSource: 'FOLLOW', progressPercent: 75,
      requestJson: JSON.stringify({ options: { recrawlArticleId: 42 } }) }
  ]
  const rows = novelDashboardTasks(tasks, subscriptions)
  assert.equal(rows.length, 3)
  assert.deepEqual(rows.map(t => t.statusText), ['已取消', '运行中', '已暂停'])
  assert.equal(rows[1].taskName, '追更作品')
  assert.equal(rows[1].progressPercent, 75)
  assert.equal(novelDashboardTasks([], subscriptions)[0].statusText, '追更中')
})
