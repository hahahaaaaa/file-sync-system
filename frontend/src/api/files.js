import request from './request'
import {
  desktopInvoke,
  getDesktopAuthorization,
  getBackendBaseUrl,
  getCachedDesktopConfig,
  isDesktopClient,
  toApiResponse
} from '@/utils/desktopRuntime'
import { transferManager } from '@/utils/downloadManager'
import { stripWindowsVerbatimPrefix } from '@/utils/path'

const localCommand = async (command, args = {}, message) => {
  const data = await desktopInvoke(command, args)
  return toApiResponse(data, message)
}

const toPathArray = (paths) => {
  if (Array.isArray(paths)) return paths.filter(Boolean)
  if (typeof paths === 'string') {
    return paths
      .split(',')
      .map(s => s.trim())
      .filter(Boolean)
  }
  return []
}

export const desktopDownload = (endpoint, options = {}) => {
  const targetDir = stripWindowsVerbatimPrefix(options.targetDir || getCachedDesktopConfig().defaultDownloadDir || '')
  const request = {
    backendUrl: getBackendBaseUrl(),
    endpoint,
    method: options.method || 'GET',
    body: options.body || null,
    targetDir,
    fileName: options.fileName || null,
    conflictStrategy: options.conflictStrategy || 'AUTO_RENAME',
    authorization: getDesktopAuthorization(),
    taskId: options.taskId || null,
    directUrl: !!options.directUrl
  }
  return transferManager
    .startDesktopDownload(request)
    .then(data => toApiResponse(data, '下载任务已创建'))
}

export const fileApi = {
  // Cloud Operations
  cloud: {
    list: (params) => request.get('/cloud/file/list', { params }),
    upload: (file, cid = '0', filename, speedLimitKBps, axiosConfig) => {
      const form = new FormData()
      form.append('file', file)
      if (cid) form.append('cid', cid)
      if (filename) form.append('filename', filename)
      if (speedLimitKBps) form.append('speedLimitKBps', String(speedLimitKBps))
      return request.post('/cloud/file/upload', form, {
        headers: { 'Content-Type': 'multipart/form-data' },
        ...(axiosConfig || {})
      })
    },
    rename: (data) => request.post('/cloud/file/rename', data),
    batchRename: (items) => request.post('/cloud/file/batch-rename', items),
    move: (data) => request.post('/cloud/file/move', data),
    copy: (data) => request.post('/cloud/file/copy', data),
    delete: (data) => request.post('/cloud/file/delete', data),
    search: (params) => request.get('/cloud/file/search', { params }),
    rollbackRename: (fileId) => request.post('/cloud/file/rollback-rename', { file_id: fileId }),
    rollbackBatch: (historyIds) => request.post('/cloud/file/rollback-batch', { history_ids: historyIds }),
    download: (fileId, onProgress, desktopOptions = {}) => {
      if (isDesktopClient() && desktopOptions.targetDir) {
        return desktopDownload(`/api/cloud/file/download?file_id=${encodeURIComponent(fileId)}`, {
          ...desktopOptions,
          method: 'GET',
          directUrl: true
        })
      }
      return request.post('/cloud/file/download', { file_id: fileId }, {
        responseType: 'blob',
        onDownloadProgress: onProgress
      })
    }
  },
  
  // Local Operations
  local: {
    list: (params) => isDesktopClient()
      ? localCommand('list', {
        path: params?.path || 'root',
        limit: params?.limit,
        offset: params?.offset
      })
      : request.get('/local/file/list', { params }),
    rename: (data) => isDesktopClient()
      ? localCommand('rename', data, '重命名成功')
      : request.post('/local/file/rename', data),
    move: (data) => isDesktopClient()
      ? localCommand('movePaths', { ...data, paths: toPathArray(data.paths) }, '移动成功')
      : request.post('/local/file/move', data),
    copy: (data) => isDesktopClient()
      ? localCommand('copyPaths', { ...data, paths: toPathArray(data.paths) }, '复制成功')
      : request.post('/local/file/copy', data),
    delete: (data) => isDesktopClient()
      ? localCommand('delete', { ...data, paths: toPathArray(data.paths), useRecycleBin: data.useRecycleBin !== false }, '删除成功')
      : request.post('/local/file/delete', data),
    mkdir: (data) => isDesktopClient()
      ? localCommand('mkdir', data, '创建成功')
      : request.post('/local/file/mkdir', data),
    search: (params) => isDesktopClient()
      ? localCommand('list', {
        path: params?.path || params?.cid || 'root',
        limit: params?.limit,
        offset: params?.offset
      })
      : request.get('/local/file/list', { params }),
    rollbackRename: (path) => isDesktopClient()
      ? localCommand('rollbackRename', { path }, '回滚成功')
      : request.post('/local/file/rollback-rename', { path }),
    rollbackBatch: (historyIds) => isDesktopClient()
      ? localCommand('rollbackBatch', { historyIds }, '回滚成功')
      : request.post('/local/file/rollback-batch', { history_ids: historyIds }),
    extractVideos: (data) => isDesktopClient()
      ? localCommand('extractVideos', data, '提取完成')
      : request.post('/local/file/extract-videos', data),
    rollbackExtractVideos: (historyIds) => isDesktopClient()
      ? localCommand('rollbackExtractVideos', { historyIds }, '撤销完成')
      : request.post('/local/file/rollback-extract-videos', { history_ids: historyIds }),
    listHistory: () => isDesktopClient()
      ? localCommand('listHistory', {}, '获取成功')
      : request.get('/history/unified', { params: { source: 'FILEMGMT', operationType: 'RENAME', status: 'SUCCESS' } })
  }
}

export const filesApi = {
  upload(storageType, formData, config) {
    if (storageType === 'baidu') return request.post('/baidu-pan/file/upload', formData, config)
    if (storageType === 'cloud' || storageType === '115') return request.post('/cloud/file/upload', formData, config)
    return request.post('/cloud/file/upload', formData, config)
  },
  download(storageType, fileId, targetDir, options = {}) {
    if (isDesktopClient()) {
      if (storageType === 'baidu') {
        return desktopDownload('/api/baidu-pan/file/download', {
          method: 'POST',
          body: { file_id: fileId },
          targetDir,
          fileName: options.fileName
        })
      }
      if (storageType === 'oss' || storageType === 'objectStorage') {
        return desktopDownload(`/api/storage/accounts/${options.accountId}/download?key=${encodeURIComponent(fileId)}`, {
          method: 'GET',
          targetDir,
          fileName: options.fileName
        })
      }
      return desktopDownload(`/api/cloud/file/download?file_id=${encodeURIComponent(fileId)}`, {
        method: 'GET',
        targetDir,
        fileName: options.fileName,
        directUrl: true
      })
    }
    if (storageType === 'baidu') {
      return request.post('/baidu-pan/file/download', { file_id: fileId }, { responseType: 'blob' })
    }
    return request.get('/cloud/file/download', { params: { file_id: fileId }, responseType: 'blob' })
  }
}
