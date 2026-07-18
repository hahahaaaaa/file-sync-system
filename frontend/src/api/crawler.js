import request from './request'

export const crawlerApi = {
  listTasks: (params) => request.get('/crawler/tasks', { params }),
  getTask: (id) => request.get(`/crawler/tasks/${id}`),
  createTask: (data) => request.post('/crawler/tasks', data),
  updateTask: (id, data) => request.put(`/crawler/tasks/${id}`, data),
  retryTask: (id) => request.post(`/crawler/tasks/${id}/retry`),
  cancelTask: (id) => request.post(`/crawler/tasks/${id}/cancel`),
  skipVerification: (id) => request.post(`/crawler/tasks/${id}/skip-verification`),
  deleteTask: (id) => request.delete(`/crawler/tasks/${id}`),
  getTaskLogs: (id) => request.get(`/crawler/tasks/${id}/logs`),
  listSites: () => request.get('/crawler/sites'),
  updateSite: (code, data) => request.put(`/crawler/sites/${code}`, data),
  listProxies: () => request.get('/crawler/proxies'),
  saveProxy: (data) => request.post('/crawler/proxies', data),
  testProxy: (id) => request.post(`/crawler/proxies/${id}/test`),
  listSessions: (params) => request.get('/crawler/session-bundles', { params }),
  revokeSession: (id) => request.post(`/crawler/session-bundles/${id}/revoke`),
  testSession: (id) => request.post(`/crawler/session-bundles/${id}/test`),
  listRules: (type) => request.get(`/crawler/rules/${type}`),
  createRule: (type, data) => request.post(`/crawler/rules/${type}`, data),
  updateRule: (type, id, data) => request.put(`/crawler/rules/${type}/${id}`, data),
  deleteRule: (type, id) => request.delete(`/crawler/rules/${type}/${id}`),
  importRules: (type, data) => request.post(`/crawler/rules/${type}/import`, data),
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
  reparseNovel: (id, data) => request.post(`/novels/${id}/reparse`, data || {}),
  reparseChapter: (id, chapterId, data) => request.post(`/novels/${id}/chapters/${chapterId}/reparse`, data || {}),
  previewReparseNovel: (id, data) => request.post(`/novels/${id}/reparse/preview`, data || {}),
  previewReparseChapter: (id, chapterId, data) => request.post(`/novels/${id}/chapters/${chapterId}/reparse/preview`, data || {}),
  batchReparse: (articleIds, data = {}) => request.post('/novels/reparse/batch', { ...data, articleIds }),
  chapters: (id) => request.get(`/novels/${id}/chapters`),
  chapter: (id, chapterId, params) => request.get(`/novels/${id}/chapters/${chapterId}`, { params }),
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
  downloadExport: (jobId) => request.get(`/novels/export/${jobId}/download`, { responseType: 'blob' })
}

export const novelReaderApi = {
  getProgress: (articleId) => request.get(`/novels/${articleId}/reading-progress`),
  saveProgress: (articleId, data) => request.put(`/novels/${articleId}/reading-progress`, data),
  recentProgress: (size = 20) => request.get('/novels/reading-progress/recent', { params: { size } }),
  deleteProgress: (articleId) => request.delete(`/novels/${articleId}/reading-progress`)
}

export const readerApi = {
  getConfig: () => request.get('/reader/config'),
  saveConfig: (data) => request.put('/reader/config', data),
  testConnection: () => request.post('/reader/config/test'),
  importBookSource: () => request.post('/reader/book-source/import'),
  getBookSourceStatus: () => request.get('/reader/book-source/status'),
  syncArticle: (articleId) => request.post(`/reader/sync/articles/${articleId}`),
  manualSyncArticle: (articleId) => request.post(`/reader/sync/articles/${articleId}/manual`),
  manualSyncAllArticles: () => request.post('/reader/sync/articles/manual-all'),
  retrySyncArticle: (articleId) => request.post(`/reader/sync/articles/${articleId}/retry`),
  getSyncState: (articleId) => request.get(`/reader/sync/articles/${articleId}`),
  getSyncStatuses: (articleIds) => request.get('/reader/sync/status', { params: { articleIds } })
}
