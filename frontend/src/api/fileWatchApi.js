import request from './request'

// request 的 baseURL 已是 /api，这里不要再带 /api 前缀，
// 否则会请求 /api/api/file-watch/... 并 404（2026-12-02 修复）。
export function getFileWatchMetrics() {
  return request({
    url: '/file-watch/metrics',
    method: 'get'
  })
}

export function resetFileWatchMetrics() {
  return request({
    url: '/file-watch/metrics/reset',
    method: 'post'
  })
}
