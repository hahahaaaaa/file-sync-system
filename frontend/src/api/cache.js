import request from './request'

export const cacheApi = {
  // 获取所有目录缓存
  getAllCaches() {
    return request.get('/cache/directories')
  },
  
  // 刷新指定目录缓存
  refreshCache(path) {
    return request.post('/cache/directories/refresh', null, { params: { path } })
  },
  
  // 清除所有缓存
  clearAllCache() {
    return request.delete('/cache/directories')
  },
  
  // 解析目录路径
  resolveDirectory(path) {
    return request.get('/cache/directories/resolve', { params: { path } })
  },
  
  // 实时获取云端目录列表
  getCloudDirectories(parentId = '0', cloudAccountType, cloudAccountId) {
    const params = { parentId }
    if (cloudAccountType) params.cloudAccountType = cloudAccountType
    if (cloudAccountId !== undefined && cloudAccountId !== null && cloudAccountId !== '') params.cloudAccountId = cloudAccountId
    return request.get('/cache/cloud-directories', { params })
  },
  
  // 获取目录信息
  getDirectoryInfo(dirId, cloudAccountType, cloudAccountId) {
    const params = { dirId }
    if (cloudAccountType) params.cloudAccountType = cloudAccountType
    if (cloudAccountId !== undefined && cloudAccountId !== null && cloudAccountId !== '') params.cloudAccountId = cloudAccountId
    return request.get('/cache/directory-info', { params })
  },

  // 获取目录树缓存状态
  getDirectoryTreeStatus() {
    return request.get('/cache/directory-tree/status')
  },

  // 刷新目录树缓存
  refreshDirectoryTree(full = true) {
    return request.post('/cache/directory-tree/refresh', null, { params: { full } })
  },

  // 清空目录树缓存
  clearDirectoryTree() {
    return request.delete('/cache/directory-tree')
  }
}
