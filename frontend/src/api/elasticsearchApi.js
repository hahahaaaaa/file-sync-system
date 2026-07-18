import request from './request'

export function getElasticsearchConfigs() {
  return request({
    url: '/elasticsearch-config',
    method: 'get'
  })
}

export function getElasticsearchConfig(id) {
  return request({
    url: `/elasticsearch-config/${id}`,
    method: 'get'
  })
}

export function getActiveElasticsearchConfig() {
  return request({
    url: '/elasticsearch-config/active',
    method: 'get'
  })
}

export function createElasticsearchConfig(data) {
  return request({
    url: '/elasticsearch-config',
    method: 'post',
    data
  })
}

export function updateElasticsearchConfig(id, data) {
  return request({
    url: `/elasticsearch-config/${id}`,
    method: 'put',
    data
  })
}

export function deleteElasticsearchConfig(id) {
  return request({
    url: `/elasticsearch-config/${id}`,
    method: 'delete'
  })
}

export function activateElasticsearchConfig(id) {
  return request({
    url: `/elasticsearch-config/${id}/activate`,
    method: 'post'
  })
}

export function getElasticsearchStatus() {
  return request({
    url: '/elasticsearch-config/status',
    method: 'get'
  })
}

export function testElasticsearchConnection(data) {
  return request({
    url: '/elasticsearch-config/test',
    method: 'post',
    data
  })
}

export function reloadElasticsearchConfig() {
  return request({
    url: '/elasticsearch-config/reload',
    method: 'post'
  })
}
