import request from './request'

export const clientApi = {
  list() {
    return request.get('/clients')
  },

  history(clientId) {
    return request.get(`/clients/${clientId}/history`)
  },

  transferProgress(clientId) {
    return request.get(`/clients/${clientId}/transfer-progress`)
  }
}
