import request from './request'

/** 站点额度（实时计量 + 配置即时生效）。 */
const QUOTA = '/crawler/quota'

export const quotaApi = {
  current: (params) => request.get(`${QUOTA}/current`, { params }),
  accounts: (siteCode = 'uaa') => request.get(`${QUOTA}/accounts`, { params: { siteCode } }),
  saveConfig: (data) => request.put(`${QUOTA}/config`, data)
}
