import request from './request'
import { desktopDownload } from './files'
import { isDesktopClient } from '@/utils/desktopRuntime'

export const objectStorageApi = {
  list (accountId, prefix, delimiter, marker, limit) {
    const params = {}
    if (prefix) params.prefix = prefix
    if (delimiter !== undefined && delimiter !== null) params.delimiter = delimiter
    if (marker) params.marker = marker
    if (limit) params.limit = limit
    return request.get(`/storage/accounts/${accountId}/list`, { params })
  },
  head (accountId, key) {
    return request.get(`/storage/accounts/${accountId}/head`, { params: { key } })
  },
  signedUrl (accountId, key, ttlSeconds = 300) {
    return request.get(`/storage/accounts/${accountId}/signed-url`, { params: { key, ttlSeconds } })
  },
  download (accountId, key, onDownloadProgress, desktopOptions = {}) {
    if (isDesktopClient() && desktopOptions.targetDir) {
      return desktopDownload(`/api/storage/accounts/${accountId}/download?key=${encodeURIComponent(key)}`, {
        ...desktopOptions,
        method: 'GET'
      })
    }
    return request.get(`/storage/accounts/${accountId}/download`, {
      params: { key },
      responseType: 'blob',
      onDownloadProgress
    })
  },
  upload (accountId, file, key, axiosConfig) {
    const form = new FormData()
    form.append('file', file)
    if (key) form.append('key', key)
    return request.post(`/storage/accounts/${accountId}/upload`, form, {
      headers: { 'Content-Type': 'multipart/form-data' },
      ...(axiosConfig || {})
    })
  },
  delete (accountId, keys) {
    const params = new URLSearchParams()
    keys.forEach(k => params.append('keys', k))
    return request.delete(`/storage/accounts/${accountId}`, { params })
  },
  deletePrefix (accountId, prefixes) {
    const params = new URLSearchParams()
    prefixes.forEach(p => params.append('prefixes', p))
    return request.delete(`/storage/accounts/${accountId}/prefix`, { params })
  },
  rename (accountId, sourceKey, destKey) {
    const params = { sourceKey, destKey }
    return request.post(`/storage/accounts/${accountId}/rename`, null, { params })
  },
  move (accountId, keys, destPrefix) {
    return request.post(`/storage/accounts/${accountId}/move`, { keys, destPrefix })
  },
  transfer (sourceAccountId, sourceKey, destAccountId, destKey) {
    return request.post('/storage/transfer', { sourceAccountId, sourceKey, destAccountId, destKey })
  }
}
