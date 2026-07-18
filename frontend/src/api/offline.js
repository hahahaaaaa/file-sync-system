import request from './request'

export const offlineApi = {
  // 获取配额信息
  getQuota() {
    return request.get('/offline/quota')
  },

  // 获取云下载任务列表
  getTaskList(page = 1) {
    return request.get('/offline/tasks', { params: { page } })
  },

  // 添加链接任务
  addTaskUrls(urls, wpPathId) {
    return request.post('/offline/tasks/urls', { urls, wp_path_id: wpPathId })
  },

  // 获取失败缓存链接
  getCachedUrls(page = 0, size = 20) {
    return request.get('/offline/cache', { params: { page, size } })
  },

  // 重提缓存链接
  retryCachedUrl(id) {
    return request.post(`/offline/cache/${id}/retry`)
  },

  // 批量重提缓存链接
  retryAllCachedUrls() {
    return request.post('/offline/cache/retry-all')
  },

  // 取消缓存链接
  cancelCachedUrl(id) {
    return request.post(`/offline/cache/${id}/cancel`)
  },

  // 添加BT任务
  addTaskBt(params) {
    return request.post('/offline/tasks/bt', params)
  },

  // 删除云下载任务
  deleteTask(infoHash, delSourceFile = 0) {
    return request.post('/offline/tasks/delete', { info_hash: infoHash, del_source_file: delSourceFile })
  },

  // 清空云下载任务
  clearTasks(flag = 1) {
    return request.post('/offline/tasks/clear', { flag })
  },

  // 上传并解析BT种子
  uploadAndParseTorrent(file) {
    const formData = new FormData()
    formData.append('file', file)
    return request.post('/offline/torrent/upload-and-parse', formData, {
      headers: {
        'Content-Type': 'multipart/form-data'
      }
    })
  }
}
