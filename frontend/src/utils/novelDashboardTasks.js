import { normalizeCrawlerTask } from './crawlerTaskReader.js'

const statusText = {
  RUNNING: '运行中', PENDING: '等待中', PAUSED: '已暂停', SUCCESS: '已完成',
  FAILED: '失败', CANCELLED: '已取消', WATCHING: '追更中', DISABLED: '已禁用'
}
const phases = {
  queued: '排队', scheduled: '已计划', discovering: '发现链接', fetching_list: '抓列表',
  fetching_detail: '抓详情', fetching_chapter: '抓章节', saving: '保存', cleaning: '清洗',
  verification_required: '等待验证', browser_starting: '启动浏览器', page_loading: '加载页面',
  retrying: '重试中', prune: '清理中'
}
const siteName = code => ({ uaa: 'UAA', pixiv: 'Pixiv', sis001: 'SIS001' }[code] || code || '')
const time = value => String(value || '').replace('T', ' ').slice(5, 16)

function taskRequest(task) {
  try {
    return typeof task.requestJson === 'string' ? JSON.parse(task.requestJson) : task.requestJson
  } catch {
    return null
  }
}

export async function loadCrawlerTasks(listTasks) {
  const tasks = new Map()
  let page = 0
  while (true) {
    const result = await listTasks({ page, size: 100 })
    if (!result.success) throw new Error(result.message || '加载采集任务失败')
    const { content = [], totalPages } = result.data || {}
    for (const task of content) tasks.set(task.id, task)
    if (!content.length || ++page >= (totalPages || 1)) return tasks
  }
}

// 订阅在空闲期间仍然可见；有对应的追更执行记录时只展示执行记录。
export function novelDashboardTasks(tasks, subscriptions) {
  const byArticle = new Map(subscriptions.map(s => [String(s.articleId), s]))
  const represented = new Set()
  const rows = []
  for (const source of tasks) {
    const task = normalizeCrawlerTask(source)
    const follow = task.taskSource === 'FOLLOW'
    const request = follow || !task.contentType ? taskRequest(task) : null
    const comic = String(task.contentType || request?.contentType || '').toLowerCase() === 'comic'
    const unit = comic ? '话' : '章'
    const subscription = follow && byArticle.get(String(request?.options?.recrawlArticleId))
    if (subscription) represented.add(subscription.id)
    const site = siteName(task.siteCode)
    const kind = task.taskType === 'CRAWL_DETAIL' ? '详情采集' : '列表采集'
    const book = follow && (subscription?.title || task.currentArticleTitle)
    const meta = book ? [site, '#' + task.id] : []
    if (task.status === 'RUNNING') meta.push('已采 ' + (task.savedChapterCount || 0) + ' ' + unit)
    if (task.scheduleEnabled && task.nextRunTime) meta.push('下次 ' + time(task.nextRunTime))
    else if (task.finishedAt) meta.push(time(task.finishedAt))
    rows.push({
      _type: follow ? 'follow' : comic ? 'comic' : 'crawler', id: task.id, taskId: task.id,
      taskName: book || [site, follow ? '追更' : kind].filter(Boolean).join(' ') + ' #' + task.id,
      status: task.status, statusText: statusText[task.status] || '等待中',
      meta: meta.filter(Boolean).join(' · '),
      phase: phases[task.phase] || (follow ? '追更中' : '采集中'),
      progressPercent: task.progressPercent,
      currentFile: follow
        ? task.currentArticleChapterTitle || book || kind
        : task.currentArticleChapterNo > 0 ? '第 ' + task.currentArticleChapterNo + ' ' + unit : kind,
      fetchPhase: task.currentArticleChapterTotal > 0
        ? (task.currentArticleChapterSaved || 0) + ' / ' + task.currentArticleChapterTotal + ' ' + unit
        : (task.successCount || 0) + ' / ' + (task.totalCount || 0) + ' 条'
    })
  }
  for (const sub of subscriptions) {
    if (represented.has(sub.id)) continue
    const status = sub.enabled === false ? 'DISABLED' : sub.paused ? 'PAUSED' : sub.lastFailureReason ? 'FAILED' : 'WATCHING'
    rows.push({
      _type: 'follow', id: 'subscription-' + sub.id, status, statusText: statusText[status],
      taskName: sub.title || '作品 #' + sub.articleId,
      meta: [siteName(sub.siteCode), sub.lastCheckedAt ? '上次检查 ' + time(sub.lastCheckedAt) : '尚未检查'].filter(Boolean).join(' · ')
    })
  }
  return rows
}
