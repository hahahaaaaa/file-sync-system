import request from './request'

export function getRobotConfigs() {
  return request({
    url: '/notification-robot',
    method: 'get'
  })
}

export function getRobotConfig(id) {
  return request({
    url: `/notification-robot/${id}`,
    method: 'get'
  })
}

export function createRobotConfig(data) {
  return request({
    url: '/notification-robot',
    method: 'post',
    data
  })
}

export function updateRobotConfig(id, data) {
  return request({
    url: `/notification-robot/${id}`,
    method: 'put',
    data
  })
}

export function deleteRobotConfig(id) {
  return request({
    url: `/notification-robot/${id}`,
    method: 'delete'
  })
}

export function testRobotConfig(id) {
  return request({
    url: `/notification-robot/${id}/test`,
    method: 'post'
  })
}

export function sendRobotNotification(data) {
  return request({
    url: '/notification-robot/send',
    method: 'post',
    data
  })
}
