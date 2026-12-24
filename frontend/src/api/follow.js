import request from './request'

/** 追更监听（独立模块，不并入备份）。 */
const FOLLOW = '/follow'

export const followApi = {
  list: () => request.get(`${FOLLOW}/subscriptions`),
  mark: (articleId) => request.post(`${FOLLOW}/subscriptions`, { articleId }),
  update: (id, data) => request.patch(`${FOLLOW}/subscriptions/${id}`, data),
  unmark: (id) => request.delete(`${FOLLOW}/subscriptions/${id}`),
  recrawlFull: (id) => request.post(`${FOLLOW}/subscriptions/${id}/recrawl-full`, null, { timeout: 120000 }),
  logs: (id) => request.get(`${FOLLOW}/subscriptions/${id}/logs`),
  getConfig: () => request.get(`${FOLLOW}/config`),
  saveConfig: (data) => request.put(`${FOLLOW}/config`, data),
  barrier: () => request.get(`${FOLLOW}/barrier`)
}
