import request from './request'

export function getAlertConfigs() {
  return request({
    url: '/alert-configs',
    method: 'get'
  })
}

export function createAlertConfig(type, data) {
  return request({
    url: `/alert-configs/${type}`,
    method: 'post',
    data
  })
}

export function updateAlertConfig(type, id, data) {
  return request({
    url: `/alert-configs/${type}/${id}`,
    method: 'put',
    data
  })
}

export function deleteAlertConfig(type, id) {
  return request({
    url: `/alert-configs/${type}/${id}`,
    method: 'delete'
  })
}

export function testAlertConfig(type, id) {
  return request({
    url: `/alert-configs/${type}/${id}/test`,
    method: 'post'
  })
}

export function toggleAlertConfig(type, id, enabled) {
  return request({
    url: `/alert-configs/${type}/${id}/toggle`,
    method: 'post',
    params: { enabled }
  })
}

export default {
  getAlertConfigs,
  createAlertConfig,
  updateAlertConfig,
  deleteAlertConfig,
  testAlertConfig,
  toggleAlertConfig
}
