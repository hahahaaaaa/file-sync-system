import request from './request'

export function getAllConflicts() {
  return request({
    url: '/conflicts',
    method: 'get'
  })
}

export function getTaskConflicts(taskId) {
  return request({
    url: `/conflicts/task/${taskId}`,
    method: 'get'
  })
}

export function getConflictStats() {
  return request({
    url: '/conflicts/stats',
    method: 'get'
  })
}

export function resolveConflict(conflictId, strategy, targetDirId) {
  return request({
    url: `/conflicts/${conflictId}/resolve`,
    method: 'post',
    params: { strategy, targetDirId }
  })
}

export function resolveConflictsBatch(taskId, strategy) {
  return request({
    url: '/conflicts/resolve/batch',
    method: 'post',
    params: { taskId, strategy }
  })
}

export function updateConflictStrategy(taskId, strategy) {
  return request({
    url: `/conflicts/task/${taskId}/strategy`,
    method: 'post',
    params: { strategy }
  })
}
