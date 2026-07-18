import request from './request'
import { createApiModule } from './generator'

/**
 * 重命名规则 API
 */
export const renameRuleApi = createApiModule('rename-rules', {
  customEndpoints: {
    getAll: () => request.get('/rename-rules'),
    search: (keyword) => request.get('/rename-rules/search', { params: { keyword } })
  }
})
