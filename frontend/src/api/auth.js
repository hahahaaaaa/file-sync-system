import request from './request'

export const authApi = {
  // 获取授权URL
  getAuthUrl(state = 'filesync', clientId = '', redirectUri = '', provider = 'CLOUD115') {
    const params = { state, provider }
    if (clientId) params.clientId = clientId
    if (redirectUri) params.redirectUri = redirectUri
    return request.get('/auth/url', { params })
  },
  
  // 获取默认配置
  getDefaultConfig(provider = 'CLOUD115') {
    return request.get('/auth/config', { params: { provider } })
  },
  
  // 使用授权码获取令牌
  exchangeToken(code, accountId = '', accountName = '', config = {}) {
    const params = { code, accountId, provider: config.provider || 'CLOUD115' }
    if (accountName) params.accountName = accountName
    if (config.clientId) params.clientId = config.clientId
    if (config.clientSecret) params.clientSecret = config.clientSecret
    if (config.redirectUri) params.redirectUri = config.redirectUri
    return request.post('/auth/token', null, { params })
  },
  
  // 刷新令牌
  refreshToken(provider = 'CLOUD115') {
    return request.post('/auth/refresh', null, { params: { provider } })
  },
  
  // 获取所有账号
  getAccounts(provider = '') {
    const params = {}
    if (provider) params.provider = provider
    return request.get('/auth/accounts', { params })
  },
  
  // 设置活跃账号
  setActiveAccount(accountId, provider = 'CLOUD115') {
    return request.post(`/auth/accounts/${accountId}/activate`, null, { params: { provider } })
  },
  
  // 重新激活账号（包含令牌刷新）
  reactivateAccount(accountId, provider = 'CLOUD115') {
    return request.post(`/auth/accounts/${accountId}/reactivate`, null, { params: { provider } })
  },
  
  // 删除账号
  deleteAccount(accountId, provider = 'CLOUD115') {
    return request.delete(`/auth/accounts/${accountId}`, { params: { provider } })
  },

  updateAccount(accountId, data, provider = 'CLOUD115') {
    return request.put(`/auth/accounts/${accountId}`, data, { params: { provider } })
  },
  
  // 获取认证状态
  getStatus(provider = 'CLOUD115') {
    return request.get('/auth/status', { params: { provider } })
  }
}
