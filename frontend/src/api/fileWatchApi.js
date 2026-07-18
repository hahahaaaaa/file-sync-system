import request from './request'

export function getFileWatchMetrics() {
  return request({
    url: '/api/file-watch/metrics',
    method: 'get'
  })
}

export function resetFileWatchMetrics() {
  return request({
    url: '/api/file-watch/metrics/reset',
    method: 'post'
  })
}
