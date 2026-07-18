import request from './request'
import { createApiModule } from './generator'

export const cloudAccountsApi = createApiModule('cloud-accounts', {
  customEndpoints: {
    list(provider, enabled) {
      const params = {}
      if (provider) params.provider = provider
      if (enabled !== null && enabled !== undefined) params.enabled = enabled
      return request.get('/cloud-accounts', { params })
    }
  }
})
