import request from './request'

export const notificationEmailApi = {
  getConfig() {
    return request.get('/notification/email-config')
  },

  saveConfig(data) {
    return request.put('/notification/email-config', data)
  },

  sendTest(data) {
    return request.post('/notification/email-config/test', data || {})
  }
}

