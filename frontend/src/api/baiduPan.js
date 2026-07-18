import request from './request'
import { desktopDownload } from './files'
import { isDesktopClient } from '@/utils/desktopRuntime'

export const baiduPanAccountApi = {
  uinfo: (vipV2 = true) => request.get('/baidu-pan/account/uinfo', { params: { vipV2 } }),
  quota: (checkfree = 1, checkexpire = 1) =>
    request.get('/baidu-pan/account/quota', { params: { checkfree, checkexpire } })
}

export const baiduPanFileApi = {
  list: (params) => request.get('/baidu-pan/file/list', { params }),
  categorylist: (params) => request.get('/baidu-pan/file/categorylist', { params }),
  rename: (data) => request.post('/baidu-pan/file/rename', data),
  move: (data) => request.post('/baidu-pan/file/move', data),
  copy: (data) => request.post('/baidu-pan/file/copy', data),
  delete: (data) => request.post('/baidu-pan/file/delete', data),
  mkdir: (data) => request.post('/baidu-pan/file/mkdir', data),
  upload: (file, cid = '0', filename, speedLimitKBps, axiosConfig) => {
    const form = new FormData()
    form.append('file', file)
    if (cid) form.append('cid', cid)
    if (filename) form.append('filename', filename)
    if (speedLimitKBps) form.append('speedLimitKBps', String(speedLimitKBps))
    return request.post('/baidu-pan/file/upload', form, {
      headers: { 'Content-Type': 'multipart/form-data' },
      ...(axiosConfig || {})
    })
  },
  search: (params) => request.get('/baidu-pan/file/search', { params }),
  download: (fileId, onProgress, desktopOptions = {}) => {
    if (isDesktopClient() && desktopOptions.targetDir) {
      return desktopDownload('/api/baidu-pan/file/download', {
        ...desktopOptions,
        method: 'POST',
        body: { file_id: fileId }
      })
    }
    return request.post('/baidu-pan/file/download', { file_id: fileId }, { responseType: 'blob', onDownloadProgress: onProgress })
  }
}
