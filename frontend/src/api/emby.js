import request from './request'

export const embyApi = {
  test: (data) => request.post('/emby/test', data),
  listUsers: (params) => request.get('/emby/users', { params }),
  listLibraries: (params) => request.get('/emby/libraries', { params }),
  refresh: (data) => request.post('/emby/refresh', data),
  duplicates: (params) => request.get('/emby/duplicates', { params }),
  deleteDuplicates: (data) => request.post('/emby/duplicates/delete', data),
  scrape: (data) => request.post('/emby/scrape', data),
  listScrapeTasks: (params) => request.get('/emby/scrape/tasks', { params }),
  namePathCheck: (params) => request.get('/emby/name-path-check', { params }),
  exportNamePathCheck: (params) => request.get('/emby/name-path-check/export', { params, responseType: 'blob' }),
  getUnscraped: (params) => request.get('/emby/unscraped', { params }),
  startUnscrapedScan: (params) => request.post('/emby/unscraped/start', null, { params }),
  batchScrape: (embyAccountId, userId, data) => request.post('/emby/scrape/batch', data, { params: { embyAccountId, userId } })
}
