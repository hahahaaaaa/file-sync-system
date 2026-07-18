import request from './request'
import { clientApi } from './clients'

export const historyApi = {
  // 获取统一历史记录（分页，支持筛选 source: SYNC | DUPLICATE）
  getUnifiedHistory(source = null, taskId = null, operationType = null, status = null, page = 0, size = 20) {
    const params = { source, page, size }
    if (taskId) params.taskId = taskId
    if (operationType) params.operationType = operationType
    if (status) params.status = status
    return request.get('/history/unified', { params })
  },

  // 获取历史记录（分页，支持筛选）
  getHistory(taskId = null, operationType = null, status = null, page = 0, size = 20) {
    return request.get('/history', { params: { taskId, operationType, status, page, size } })
  },
  
  // 导出CSV
  exportCsv(source = null, taskId = null, operationType = null, status = null) {
    const params = {}
    if (source !== null && source !== undefined && source !== '') params.source = source
    if (taskId !== null && taskId !== undefined) params.taskId = taskId
    if (operationType !== null && operationType !== undefined && operationType !== '') params.operationType = operationType
    if (status !== null && status !== undefined && status !== '') params.status = status
    return request.get('/history/export', { 
      params,
      responseType: 'blob'
    })
  },
  
  // 获取任务统计
  getTaskStats(taskId) {
    return request.get(`/history/stats/${taskId}`)
  },

  getUnifiedStats(source = null, taskId = null, operationType = null) {
    const params = {}
    if (source !== null && source !== undefined && source !== '') params.source = source
    if (taskId !== null && taskId !== undefined) params.taskId = taskId
    if (operationType !== null && operationType !== undefined && operationType !== '') params.operationType = operationType
    return request.get('/history/unified/stats', { params })
  },

  clearAll() {
    return request.delete('/history/clear')
  },

  getClientHistory(clientId) {
    return clientApi.history(clientId)
  }
}
