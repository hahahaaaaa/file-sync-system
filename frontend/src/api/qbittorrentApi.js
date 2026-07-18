import request from './request'

export function getQBAccounts() {
  return request({
    url: '/qbittorrent/accounts',
    method: 'get'
  })
}

export function getQBAccount(id) {
  return request({
    url: `/qbittorrent/accounts/${id}`,
    method: 'get'
  })
}

export function createQBAccount(data) {
  return request({
    url: '/qbittorrent/accounts',
    method: 'post',
    data
  })
}

export function updateQBAccount(id, data) {
  return request({
    url: `/qbittorrent/accounts/${id}`,
    method: 'put',
    data
  })
}

export function deleteQBAccount(id) {
  return request({
    url: `/qbittorrent/accounts/${id}`,
    method: 'delete'
  })
}

export function testQBConnection(id) {
  return request({
    url: `/qbittorrent/accounts/${id}/test`,
    method: 'post'
  })
}

export function getTorrents(accountId) {
  return request({
    url: `/qbittorrent/accounts/${accountId}/torrents`,
    method: 'get'
  })
}

export function getTorrent(accountId, hash) {
  return request({
    url: `/qbittorrent/accounts/${accountId}/torrents/${hash}`,
    method: 'get'
  })
}

export function getTorrentFiles(accountId, hash) {
  return request({
    url: `/qbittorrent/accounts/${accountId}/torrents/${hash}/files`,
    method: 'get'
  })
}

export function addTorrent(accountId, data) {
  return request({
    url: `/qbittorrent/accounts/${accountId}/torrents`,
    method: 'post',
    data
  })
}

export function addTorrentAdvanced(accountId, data) {
  return request({
    url: `/qbittorrent/accounts/${accountId}/torrents/advanced`,
    method: 'post',
    data
  })
}

export function addTorrentFromFile(accountId, file, params = {}) {
  const formData = new FormData()
  formData.append('file', file)
  Object.entries(params || {}).forEach(([k, v]) => {
    if (v === undefined || v === null) return
    if (typeof v === 'string' && v.trim() === '') return
    formData.append(k, v)
  })
  return request({
    url: `/qbittorrent/accounts/${accountId}/torrents/file`,
    method: 'post',
    data: formData,
    headers: { 'Content-Type': 'multipart/form-data' }
  })
}

export function deleteTorrent(accountId, hash, deleteFiles = false) {
  return request({
    url: `/qbittorrent/accounts/${accountId}/torrents/${hash}`,
    method: 'delete',
    params: { deleteFiles }
  })
}

export function pauseTorrent(accountId, hash) {
  return request({
    url: `/qbittorrent/accounts/${accountId}/torrents/${hash}/pause`,
    method: 'post'
  })
}

export function resumeTorrent(accountId, hash) {
  return request({
    url: `/qbittorrent/accounts/${accountId}/torrents/${hash}/resume`,
    method: 'post'
  })
}

export function renameTorrent(accountId, hash, name) {
  return request({
    url: `/qbittorrent/accounts/${accountId}/torrents/${hash}/rename`,
    method: 'post',
    data: { name }
  })
}

export function setFilePriority(accountId, hash, fileIds, priority) {
  return request({
    url: `/qbittorrent/accounts/${accountId}/torrents/${hash}/priority`,
    method: 'post',
    data: { fileIds, priority }
  })
}

export function processExcludedTerms(accountId) {
  return request({
    url: `/qbittorrent/accounts/${accountId}/process-excluded`,
    method: 'post'
  })
}

export function getExcludedTerms(accountId) {
  return request({
    url: `/qbittorrent/accounts/${accountId}/excluded-terms`,
    method: 'get'
  })
}

export function addExcludedTerm(accountId, data) {
  return request({
    url: `/qbittorrent/accounts/${accountId}/excluded-terms`,
    method: 'post',
    data
  })
}

export function deleteExcludedTerm(termId) {
  return request({
    url: `/qbittorrent/excluded-terms/${termId}`,
    method: 'delete'
  })
}

export function importExcludedTerms(accountId, terms) {
  return request({
    url: `/qbittorrent/accounts/${accountId}/excluded-terms/import`,
    method: 'post',
    data: terms
  })
}

export function exportExcludedTerms(accountId) {
  return request({
    url: `/qbittorrent/accounts/${accountId}/excluded-terms/export`,
    method: 'get'
  })
}

export function getCategories(accountId) {
  return request({
    url: `/qbittorrent/accounts/${accountId}/categories`,
    method: 'get'
  })
}

export function getPreferences(accountId) {
  return request({
    url: `/qbittorrent/accounts/${accountId}/preferences`,
    method: 'get'
  })
}

export function setPreferences(accountId, data) {
  return request({
    url: `/qbittorrent/accounts/${accountId}/preferences`,
    method: 'post',
    data
  })
}

export function getTransferLimits(accountId) {
  return request({
    url: `/qbittorrent/accounts/${accountId}/transfer/limits`,
    method: 'get'
  })
}

export function setGlobalDownloadLimit(accountId, limit) {
  return request({
    url: `/qbittorrent/accounts/${accountId}/transfer/downloadLimit`,
    method: 'post',
    params: { limit }
  })
}

export function setGlobalUploadLimit(accountId, limit) {
  return request({
    url: `/qbittorrent/accounts/${accountId}/transfer/uploadLimit`,
    method: 'post',
    params: { limit }
  })
}

export function toggleSpeedLimitsMode(accountId) {
  return request({
    url: `/qbittorrent/accounts/${accountId}/transfer/toggleSpeedLimitsMode`,
    method: 'post'
  })
}

export function getMainLog(accountId, params = {}) {
  return request({
    url: `/qbittorrent/accounts/${accountId}/logs/main`,
    method: 'get',
    params
  })
}
