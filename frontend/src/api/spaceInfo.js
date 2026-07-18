import request from './request'

export const spaceInfoApi = {
  // 获取单个账号空间信息
  getSpaceInfo(provider, accountId) {
    const params = { provider }
    if (accountId) params.accountId = accountId
    return request.get('/sync/space-info', { params })
  },

  // 获取所有账号空间信息
  getAllSpaceInfo() {
    return request.get('/sync/space-info/all')
  },

  // 获取空间不足告警
  getSpaceWarnings(threshold = 90) {
    const params = { threshold }
    return request.get('/sync/space-info/warnings', { params })
  }
}
