import request from './request'

export const webdavApi = {
  // 获取 WebDAV 配置
  getConfig() {
    return request.get('/webdav/config')
  },

  // 更新 WebDAV 配置
  updateConfig(data) {
    return request.put('/webdav/config', data)
  },

  // 修改 WebDAV 账户密码
  changePassword(data) {
    return request.post('/webdav/config/change-password', data)
  }
}
