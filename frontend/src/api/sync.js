import request from './request'
import {
  desktopInvoke,
  getBackendBaseUrl,
  getDesktopAuthorization,
  isDesktopClient,
  toApiResponse
} from '@/utils/desktopRuntime'
import { stripWindowsVerbatimPrefix } from '@/utils/path'

const toList = (value) => {
  if (Array.isArray(value)) return value.filter(Boolean)
  if (typeof value === 'string') {
    return value
      .split(',')
      .map(item => item.trim())
      .filter(Boolean)
  }
  return []
}

const normalizeDesktopSyncTask = (task) => ({
  ...task,
  localPath: stripWindowsVerbatimPrefix(task.localPath),
  fileTypeFilter: toList(task.fileTypeFilter),
  customExtensions: toList(task.customExtensions),
  excludeFileTypeFilter: toList(task.excludeFileTypeFilter),
  excludeCustomExtensions: toList(task.excludeCustomExtensions),
  specificFiles: toList(task.specificFiles),
  includePatterns: toList(task.includePatterns),
  excludePatterns: toList(task.excludePatterns),
  syncFrequency: task.syncFrequency || 'DAILY',
  cronExpression: task.cronExpression || '',
  downloadMode: task.downloadMode || 'RECURSIVE_FILES',
  hashCompareEnabled: !!task.hashCompareEnabled,
  categoryFilterEnabled: !!task.categoryFilterEnabled,
  categoryCode: task.categoryCode || '4',
  categoryFilterType: task.categoryFilterType || 'COUNT',
  categoryLimitValue: task.categoryLimitValue || null,
  categorySortField: task.categorySortField || 'user_utime',
  categorySortAsc: !!task.categorySortAsc
})

const downloadBlacklistFileOnDesktop = async (item, localPath) => {
  if (!item?.id || !item?.fileId) {
    throw new Error('Windows 客户端下载黑名单文件需要 fileId')
  }
  const { desktopDownload } = await import('@/api/files')
  const res = await desktopDownload(`/api/cloud/file/download?file_id=${encodeURIComponent(item.fileId)}`, {
    method: 'GET',
    targetDir: stripWindowsVerbatimPrefix(localPath),
    fileName: item.fileName || null,
    conflictStrategy: 'AUTO_RENAME',
    directUrl: true
  })
  await request.delete(`/sync/filterlist/${item.id}`).catch(error => {
    console.warn('移除已下载黑名单条目失败', error)
  })
  return res.data
}

export const syncApi = {
  // 获取所有同步任务
  getTasks() {
    return request.get('/sync/tasks')
  },

  // 导出所有任务
  exportAllTasks() {
    return request.get('/sync/tasks/export', { responseType: 'blob' })
  },

  // 导出单个任务
  exportTask(id) {
    return request.get(`/sync/tasks/${id}/export`, { responseType: 'blob' })
  },

  // 导入任务
  importTasks(data) {
    return request.post('/sync/tasks/import', data)
  },
  
  // 获取任务详情
  getTask(id) {
    return request.get(`/sync/tasks/${id}`)
  },
  
  // 创建同步任务
  createTask(data) {
    return request.post('/sync/tasks', data)
  },
  
  // 更新同步任务
  updateTask(id, data) {
    return request.put(`/sync/tasks/${id}`, data)
  },
  
  // 删除同步任务
  deleteTask(id) {
    return request.delete(`/sync/tasks/${id}`)
  },
  
  // 启动同步任务
  startSync(id) {
    return request.post(`/sync/tasks/${id}/start`)
  },

  startClientSync(task) {
    if (!isDesktopClient()) {
      return request.post(`/sync/tasks/${task.id}/start`)
    }
    return desktopInvoke('startClientSyncTask', {
      request: {
        backendUrl: getBackendBaseUrl(),
        authorization: getDesktopAuthorization(),
        task: normalizeDesktopSyncTask(task)
      }
    }).then(data => toApiResponse(data, data?.message || '客户端同步已启动'))
  },

  watchClientSync(task) {
    if (!isDesktopClient()) {
      return Promise.resolve(toApiResponse(null, '非客户端环境无需托管'))
    }
    return desktopInvoke('watchClientSyncTask', {
      request: {
        backendUrl: getBackendBaseUrl(),
        authorization: getDesktopAuthorization(),
        task: normalizeDesktopSyncTask(task)
      }
    }).then(data => toApiResponse(data, data?.message || '客户端同步任务已托管'))
  },

  unwatchClientSync(id) {
    if (!isDesktopClient()) {
      return Promise.resolve(toApiResponse(null, '非客户端环境无需取消托管'))
    }
    return desktopInvoke('unwatchClientSyncTask', { taskId: id })
      .then(data => toApiResponse(data, data?.message || '客户端同步任务已取消托管'))
  },

  listClientManagedSyncTasks() {
    if (!isDesktopClient()) {
      return Promise.resolve(toApiResponse([], '非客户端环境'))
    }
    return desktopInvoke('listClientManagedSyncTasks')
      .then(data => toApiResponse(data || [], '获取成功'))
  },

  previewClientSync(task) {
    if (!isDesktopClient()) {
      return request.post(`/sync/tasks/${task.id}/preview`)
    }
    return desktopInvoke('previewClientSyncTask', {
      request: {
        backendUrl: getBackendBaseUrl(),
        authorization: getDesktopAuthorization(),
        task: normalizeDesktopSyncTask(task)
      }
    }).then(data => toApiResponse(data, '客户端同步预览完成'))
  },

  getClientProgress(id) {
    if (!isDesktopClient()) {
      return request.get(`/sync/tasks/${id}/progress`)
    }
    return desktopInvoke('getClientSyncProgress', { taskId: id })
      .then(data => toApiResponse(data, '获取成功'))
  },

  getAllClientRunningProgress() {
    if (!isDesktopClient()) {
      return request.get('/sync/progress/running')
    }
    return desktopInvoke('listClientSyncProgress')
      .then(items => toApiResponse((items || []).filter(item => item.status === 'RUNNING' || item.status === 'PAUSED'), '获取成功'))
  },
  
  // 停止同步任务
  stopSync(id) {
    return request.post(`/sync/tasks/${id}/stop`)
  },

  stopClientSync(id) {
    if (!isDesktopClient()) {
      return request.post(`/sync/tasks/${id}/stop`)
    }
    return desktopInvoke('cancelClientSyncTask', { taskId: id })
      .then(data => toApiResponse(data?.progress || data, data?.message || '客户端同步已停止'))
  },

  // 暂停同步任务
  pauseSync(id) {
    return request.post(`/sync/tasks/${id}/pause`)
  },

  pauseClientSync(id) {
    if (!isDesktopClient()) {
      return request.post(`/sync/tasks/${id}/pause`)
    }
    return desktopInvoke('pauseClientSyncTask', { taskId: id })
      .then(data => toApiResponse(data?.progress || data, data?.message || '客户端同步已暂停'))
  },

  resumeClientSync(id) {
    if (!isDesktopClient()) {
      return request.post(`/sync/tasks/${id}/start`)
    }
    return desktopInvoke('resumeClientSyncTask', { taskId: id })
      .then(data => toApiResponse(data?.progress || data, data?.message || '客户端同步已恢复'))
  },
  
  // 获取同步进度
  getProgress(id) {
    return request.get(`/sync/tasks/${id}/progress`)
  },

  // 预览同步操作
  previewSync(id) {
    return request.post(`/sync/tasks/${id}/preview`)
  },

  // 获取同步统计
  getSyncStats(taskId, granularity = 'day') {
    const params = { granularity }
    if (taskId) params.taskId = taskId
    return request.get('/sync/stats', { params })
  },

  // 获取全局统计概览
  getOverallStats() {
    return request.get('/sync/stats/overall')
  },

  // 获取并发状态
  getConcurrencyStatus() {
    return request.get('/sync/concurrency/status')
  },

  // 更新并发配置
  updateConcurrencyConfig(maxConcurrentTasks) {
    return request.put('/sync/concurrency/config', { maxConcurrentTasks })
  },
  
  // 获取所有运行中任务的进度
  getAllRunningProgress() {
    return request.get('/sync/progress/running')
  },
  
  // 获取黑名单
  getBlacklist(keyword, startDate, endDate) {
    const params = {}
    if (keyword) params.keyword = keyword
    if (startDate) params.startDate = startDate
    if (endDate) params.endDate = endDate
    return request.get('/sync/blacklist', { params })
  },

  // 获取任务级黑名单
  getTaskBlacklist(taskId, keyword, startDate, endDate) {
    const params = {}
    if (keyword) params.keyword = keyword
    if (startDate) params.startDate = startDate
    if (endDate) params.endDate = endDate
    return request.get(`/sync/blacklist/task/${taskId}`, { params })
  },

  // 批量添加到黑名单
  batchAddToBlacklist(items) {
    return request.post('/sync/blacklist/batch', items)
  },

  // 批量移除黑名单（按记录ID）
  batchRemoveFromBlacklist(ids) {
    return request.post('/sync/blacklist/batch-remove', ids)
  },

  // 按 fileId 批量移除黑名单
  batchRemoveFromBlacklistByFileId(fileIds) {
    return request.post('/sync/blacklist/remove-by-fileid', fileIds)
  },
  
  // 获取总同步字节数
  getTotalSyncedBytes() {
    return request.get('/sync/stats/total-synced')
  },
  
  // 获取白名单
  getWhitelist(keyword, startDate, endDate) {
    const params = {}
    if (keyword) params.keyword = keyword
    if (startDate) params.startDate = startDate
    if (endDate) params.endDate = endDate
    return request.get('/sync/whitelist', { params })
  },

  // 获取任务级白名单
  getTaskWhitelist(taskId, keyword, startDate, endDate) {
    const params = {}
    if (keyword) params.keyword = keyword
    if (startDate) params.startDate = startDate
    if (endDate) params.endDate = endDate
    return request.get(`/sync/whitelist/task/${taskId}`, { params })
  },

  exportWhitelist() {
    return request.get('/sync/whitelist/export', { responseType: 'blob' })
  },

  importWhitelist(items) {
    return request.post('/sync/whitelist/import', items)
  },

  exportBlacklist() {
    return request.get('/sync/blacklist/export', { responseType: 'blob' })
  },

  importBlacklist(items) {
    return request.post('/sync/blacklist/import', items)
  },
  
  // 添加到黑名单
  addToBlacklist(fileId, pickCode, fileName, taskId, reason) {
    return request.post('/sync/blacklist', null, { 
      params: { fileId, pickCode, fileName, taskId, reason } 
    })
  },
  
  // 添加到白名单
  addToWhitelist(fileId, pickCode, fileName, taskId, reason) {
    return request.post('/sync/whitelist', null, { 
      params: { fileId, pickCode, fileName, taskId, reason } 
    })
  },
  
  // 从名单移除
  removeFromFilterList(id) {
    return request.delete(`/sync/filterlist/${id}`)
  },
  
  // 手动下载黑名单文件
  downloadBlacklistFile(idOrItem, localPath, itemData = null) {
    const item = typeof idOrItem === 'object' ? idOrItem : itemData
    const id = typeof idOrItem === 'object' ? idOrItem.id : idOrItem
    if (isDesktopClient()) {
      return downloadBlacklistFileOnDesktop(item, localPath)
        .then(data => toApiResponse(data, '下载成功'))
    }
    return request.post(`/sync/blacklist/${id}/download`, null, {
      params: { localPath: stripWindowsVerbatimPrefix(localPath) }
    })
  },
  
  // 批量下载黑名单文件
  async batchDownloadBlacklistFiles(idsOrItems, localPath) {
    if (isDesktopClient()) {
      let successCount = 0
      for (const item of idsOrItems || []) {
        try {
          await downloadBlacklistFileOnDesktop(item, localPath)
          successCount++
        } catch (error) {
          console.error('客户端下载黑名单文件失败', error)
        }
      }
      return toApiResponse(successCount, `成功下载 ${successCount} 个文件`)
    }
    return request.post('/sync/blacklist/batch-download', idsOrItems, {
      params: { localPath: stripWindowsVerbatimPrefix(localPath) }
    })
  },
  
  // 获取风控状态
  getRateLimitStatus(params) {
    return request.get('/sync/rate-limit/status', params ? { params } : undefined)
  },
  
  // 清除风控状态
  clearRateLimit(params) {
    return request.post('/sync/rate-limit/clear', null, params ? { params } : undefined)
  },
  
  // 清除待处理队列
  clearPendingQueue(params) {
    return request.post('/sync/rate-limit/clear-queue', null, params ? { params } : undefined)
  },

  listRateLimitPolicies() {
    return request.get('/sync/rate-limit/policies')
  },

  upsertRateLimitPolicy(data) {
    return request.put('/sync/rate-limit/policies', data)
  },

  getCloud115IssueStatus() {
    return request.get('/sync/cloud115/issue/status')
  },

  clearCloud115Issue() {
    return request.post('/sync/cloud115/issue/clear')
  },
  
  // 获取文件夹文件列表（用于文件选择）
  getFolderFiles(cloudPath, cloudAccountId) {
    const params = { cloudPath }
    if (cloudAccountId !== null && cloudAccountId !== undefined && cloudAccountId !== '') {
      params.cloudAccountId = cloudAccountId
    }
    return request.get('/sync/folder/files', { params })
  },

  getSelectionStats(data) {
    return request.post('/sync/selection/stats', data)
  },

  updateConflictStrategy(taskId, strategy) {
    return request.post(`/conflicts/task/${taskId}/strategy`, null, { params: { strategy } })
  },

  // 文件版本管理
  getFileVersions(fileId, source) {
    const params = { fileId, source }
    return request.get('/sync/versions', { params })
  },

  getLatestVersion(fileId, source) {
    const params = { fileId, source }
    return request.get('/sync/versions/latest', { params })
  },

  getVersionDetail(versionId) {
    return request.get(`/sync/versions/${versionId}`)
  },

  getVersionCount(fileId) {
    const params = { fileId }
    return request.get('/sync/versions/count', { params })
  },

  getCloud115Categories() {
    return request.get('/sync/cloud115/categories')
  }
}
