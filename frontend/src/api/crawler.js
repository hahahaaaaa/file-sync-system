import request from './request'

/** 浏览器端 baseURL 为 /api，桌面端为绝对地址；<img src> 等原生请求必须拼完整前缀。 */
const apiBase = () => (request.defaults.baseURL || '/api').replace(/\/+$/, '')

export const crawlerApi = {
  listTasks: (params) => request.get('/crawler/tasks', { params }),
  getTask: (id) => request.get(`/crawler/tasks/${id}`),
  accountSchedules: (ids) => request.get('/crawler/account-schedules', { params: { ids: ids.join(',') } }),
  createTask: (data) => request.post('/crawler/tasks', data),
  updateTask: (id, data) => request.put(`/crawler/tasks/${id}`, data),
  retryTask: (id) => request.post(`/crawler/tasks/${id}/retry`),
  cancelTask: (id) => request.post(`/crawler/tasks/${id}/cancel`),
  runTask: (id) => request.post(`/crawler/tasks/${id}/run`),
  skipVerification: (id) => request.post(`/crawler/tasks/${id}/skip-verification`),
  deleteTask: (id) => request.delete(`/crawler/tasks/${id}`),
  getTaskLogs: (id) => request.get(`/crawler/tasks/${id}/logs`),
  listSites: () => request.get('/crawler/sites'),
  getSite: (code) => request.get(`/crawler/sites/${code}`),
  createSite: (data) => request.post('/crawler/sites', data),
  updateSite: (code, data) => request.put(`/crawler/sites/${code}`, data),
  deleteSite: (code) => request.delete(`/crawler/sites/${code}`),
  verifySite: (code) => request.post(`/crawler/sites/${code}/verify`),
  listAdapters: () => request.get('/crawler/adapters'),
  listDomains: (params) => request.get('/crawler/site-domains', { params }),
  createDomain: (data) => request.post('/crawler/site-domains', data),
  updateDomain: (id, data) => request.put(`/crawler/site-domains/${id}`, data),
  deleteDomain: (id, force = false) => request.delete(`/crawler/site-domains/${id}`, { params: { force } }),
  listTypeConfigs: () => request.get('/crawler/site-type-configs'),
  saveTypeConfig: (adapter, data) => request.put(`/crawler/site-type-configs/${adapter}`, data),
  pauseTask: (id, data) => request.post(`/crawler/tasks/${id}/pause`, data),
  resumeTask: (id) => request.post(`/crawler/tasks/${id}/resume`),
  listProxies: () => request.get('/crawler/proxies'),
  saveProxy: (data) => request.post('/crawler/proxies', data),
  testProxy: (id) => request.post(`/crawler/proxies/${id}/test`),
  deleteProxy: (id) => request.delete(`/crawler/proxies/${id}`),
  // 采集全局黑白名单：所有采集任务共用一份（复用 file_filter_list，scope=CRAWL）
  listFilters: (params) => request.get('/crawler/filters', { params }),
  addFilter: (data) => request.post('/crawler/filters', data),
  setFilterEnabled: (id, enabled) => request.put(`/crawler/filters/${id}/enabled`, null, { params: { enabled } }),
  deleteFilter: (id) => request.delete(`/crawler/filters/${id}`),
  listSiteAccounts: (params) => request.get('/crawler/site-accounts', { params }),
  // 需求 #7：会员剩余额度汇总（顶部卡片主指标）
  quotaSummary: (params) => request.get('/crawler/quota/summary', { params }),
  saveSiteAccount: (data, id = null) => id
    ? request.put(`/crawler/site-accounts/${id}`, data)
    : request.post('/crawler/site-accounts', data),
  deleteSiteAccount: (id) => request.delete(`/crawler/site-accounts/${id}`),
  resetSiteAccount: (id) => request.post(`/crawler/site-accounts/${id}/reset`),
  resetSiteAccountDailyUsage: (id) => request.post(`/crawler/site-accounts/${id}/daily-usage/reset`),
  // 会员信息（会员有效期）：GET 读缓存，POST 实时查 UAA 并回写缓存
  getSiteAccountMemberInfo: (id) => request.get(`/crawler/site-accounts/${id}/member-info`),
  refreshSiteAccountMemberInfo: (id) => request.post(`/crawler/site-accounts/${id}/member-info/refresh`),
  // 478 待人工处理：验证码只能人手动登录 UAA 提交，系统只负责停止调度 + 显示凭据 + 人工恢复
  siteAccountLoginCredential: (id) => request.get(`/crawler/site-accounts/${id}/login-credential`),
  siteAccountResume: (id) => request.post(`/crawler/site-accounts/${id}/resume`),
  // 修改登录密码（需求 3.3）
  siteAccountChangePassword: (id, data) => request.post(`/crawler/site-accounts/${id}/password`, data),
  listSessions: (params) => request.get('/crawler/session-bundles', { params }),
  listBrowserProfiles: () => request.get('/crawler/browser-profiles'),
  revokeSession: (id) => request.post(`/crawler/session-bundles/${id}/revoke`),
  testSession: (id) => request.post(`/crawler/session-bundles/${id}/test`),
  listRules: (type) => request.get(`/crawler/rules/${type}`),
  createRule: (type, data) => request.post(`/crawler/rules/${type}`, data),
  updateRule: (type, id, data) => request.put(`/crawler/rules/${type}/${id}`, data),
  deleteRule: (type, id) => request.delete(`/crawler/rules/${type}/${id}`),
  importRules: (type, data, mode = 'append') => request.post(`/crawler/rules/${type}/import`, data, { params: { mode } }),
  exportRules: (type) => request.get(`/crawler/rules/${type}/export`, { responseType: 'blob' })
}

export const novelsApi = {
  list: (params) => request.get('/novels', { params }),
  detail: (id, includeContent = false) => request.get(`/novels/${id}`, { params: { includeContent } }),
  favorite: (id) => request.put(`/novels/${id}/favorite`),
  unfavorite: (id) => request.delete(`/novels/${id}/favorite`),
  deleteNovel: (id) => request.delete(`/novels/${id}`),
  batchDelete: (ids) => request.post('/novels/batch-delete', { ids }),
  recrawlNovel: (id, data) => request.post(`/novels/${id}/recrawl`, data || {}),
  recrawlChapter: (id, chapterId, data) => request.post(`/novels/${id}/chapters/${chapterId}/recrawl`, data || {}),
  chapters: (id) => request.get(`/novels/${id}/chapters`),
  chapterStates: (id) => request.get(`/novels/${id}/chapters/states`),
  restoreIllustrations: (id, chapterId, params) => request.post(`/novels/${id}/chapters/${chapterId}/illustrations`, null, { params, timeout: 120000 }),
  missingIllustrations: (id) => request.get(`/novels/${id}/chapters/missing-illustrations`),
  cacheBook: (id) => request.post(`/novels/${id}/chapters/cache`),
  stopBookCache: (id) => request.delete(`/novels/${id}/chapters/cache`),
  deleteChapters: (id, chapterIds) => request.post(`/novels/${id}/chapters/delete`, { chapterIds }),
  chapterManage: (id) => request.get(`/novels/${id}/chapters/manage`),
  updateChapter: (id, chapterId, data) => request.put(`/novels/${id}/chapters/${chapterId}`, data),
  renumberChapters: (id, data, dryRun = true) => request.post(`/novels/${id}/chapters/renumber`, data, { params: { dryRun } }),
  previewChapterSplit: (id, chapterId) => request.get(`/novels/${id}/chapters/${chapterId}/split/preview`),
  splitChapter: (id, chapterId, data) => request.post(`/novels/${id}/chapters/${chapterId}/split`, data || {}),
  scanSplittableChapters: (id) => request.get(`/novels/${id}/chapters/split/scan`),
  // 目录重复检测（需求 #2）：三档分组 + 保留建议；确认后永久删除重复章
  findChapterDuplicates: (id) => request.get(`/novels/${id}/chapters/duplicates`),
  mergeChapterDuplicates: (id, pairs, dryRun = true) =>
    request.post(`/novels/${id}/chapters/dedupe`, { pairs }, { params: { dryRun, hardDelete: true } }),
  splitCollections: (id, dryRun = true) =>
    request.post(`/novels/${id}/collections/split`, {}, { params: { dryRun } }),
  rebuildChapterOrder: (id, dryRun = true) =>
    request.post(`/novels/${id}/chapters/order/rebuild`, {}, { params: { dryRun } }),
  chapter: (id, chapterId, params, timeout = 50000) => request.get(`/novels/${id}/chapters/${chapterId}`, { params, timeout }),
  tags: () => request.get('/novels/tags'),
  categories: () => request.get('/novels/categories'),
  authors: () => request.get('/novels/authors'),
  forums: () => request.get('/novels/forums'),
  importNovels: (files) => {
    const form = new FormData()
    for (const file of files) {
      form.append('files', file)
    }
    return request.post('/novels/import', form, {
      headers: { 'Content-Type': 'multipart/form-data' },
      timeout: 120000
    })
  },
  export: (data) => request.post('/novels/export', data),
  exportStatus: (jobId) => request.get(`/novels/export/${jobId}`),
  downloadExport: (jobId) => request.get(`/novels/export/${jobId}/download`, { responseType: 'blob' }),
  /** 封面字节端点：列表卡片 <img src> 直接引用，后端优先读已落库 cover_base64。 */
  coverUrl: (id) => `${apiBase()}/novels/${id}/cover`,
  /** 存量封面批量回填：limit<=0 表示全部，concurrency 默认 6。 */
  backfillCovers: (params = {}) => request.post('/novels/covers/backfill', null, { params }),
  coverBackfillProgress: () => request.get('/novels/covers/backfill/progress'),
  stopCoverBackfill: () => request.post('/novels/covers/backfill/stop')
}

export const novelReaderApi = {
  getProgress: (articleId) => request.get(`/novels/${articleId}/reading-progress`),
  saveProgress: (articleId, data) => request.put(`/novels/${articleId}/reading-progress`, data),
  recentProgress: (size = 20) => request.get('/novels/reading-progress/recent', { params: { size } }),
  deleteProgress: (articleId) => request.delete(`/novels/${articleId}/reading-progress`),
  // 灌水检测：按书或粘贴文本扫候选句；生成规则写进 replace 规则库
  waterDetect: (data) => request.post('/novels/water-detect', data, { timeout: 180000 }),
  // 生成正文规则。skipExisting=true 跳过已被现有规则覆盖的句子；
  // 页面手工编辑过句子时应传 false，否则改写成通用片段的句子会被「已覆盖」拦掉。
  generateWaterRules: (texts, skipExisting = true) =>
    request.post('/novels/water-detect/rules', { texts, skipExisting }, { timeout: 120000 })
}

// reader 引擎全局浏览器会话配置（内网使用，GET/PUT /reader/engine-config）
export const readerEngineApi = {
  getConfig: () => request.get('/reader/engine-config'),
  saveConfig: (data) => request.put('/reader/engine-config', data)
}

// UAA 在线阅读按需入库（见 md/UAA在线阅读按需入库方案.md）
export const uaaReadApi = {
  search: (data) => request.post('/uaa-read/search', data),
  enrich: (data) => request.post('/uaa-read/enrich', data),
  catalog: (data) => request.post('/uaa-read/catalog', data),
  // force=false：打开阅读器自动触发，后端 10 分钟内直接用缓存；手动「刷新目录」传 true
  refreshCatalog: (articleId, data, force = false) => request.post(`/uaa-read/books/${articleId}/refresh`, data || {}, { params: { force } }),
  fillChapter: (articleId, chapterId, data) =>
    request.post(`/uaa-read/books/${articleId}/chapters/${chapterId}/fill`, data || {}, { timeout: 105000 })
}
