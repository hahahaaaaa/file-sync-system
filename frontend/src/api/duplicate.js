import request from './request'
import { desktopInvoke, getBackendBaseUrl, isDesktopClient, toApiResponse } from '@/utils/desktopRuntime'
import { fileApi } from './files'

export const duplicateApi = {
  // ==================== 任务管理 ====================
  
  // 获取所有任务
  getTasks() {
    return request.get('/duplicates/tasks')
  },
  
  // 创建任务
  createTask(task) {
    return request.post('/duplicates/tasks', task)
  },
  
  // 更新任务
  updateTask(taskId, task) {
    return request.put(`/duplicates/tasks/${taskId}`, task)
  },
  
  // 删除任务
  deleteTask(taskId) {
    return request.delete(`/duplicates/tasks/${taskId}`)
  },
  
  // 运行任务
  runTask(taskId) {
    return request.post(`/duplicates/tasks/${taskId}/run`)
  },

  async runLocalTask(task) {
    if (!isDesktopClient()) {
      return request.post(`/duplicates/tasks/${task.id}/run`)
    }
    const cloudFiles = await collectCloudFilesForClientTask(task)
    return desktopInvoke('scanLocalDuplicates', {
      config: {
        localDirectories: task.localDirectories || [],
        includeSuffixes: task.includeSuffixes || [],
        checkBySize: task.checkBySize !== false,
        checkByName: task.checkByName === true,
        cloudFiles,
        backendUrl: getBackendBaseUrl(),
        taskId: task.id || null
      }
    }).then(data => toApiResponse(data, '本机排重扫描完成'))
  },

  processLocalGroup(keepFileIds, deleteFileIds) {
    return desktopInvoke('processLocalDuplicateGroup', {
      request: {
        keepFileIds: keepFileIds.filter(id => String(id).startsWith('local:')),
        deleteFileIds: deleteFileIds.filter(id => String(id).startsWith('local:')),
        useRecycleBin: true
      }
    }).then(data => toApiResponse(data, '本机重复文件已处理'))
  },

  // 暂停任务
  pauseTask(taskId) {
    return request.post(`/duplicates/tasks/${taskId}/pause`)
  },

  // 恢复任务
  resumeTask(taskId) {
    return request.post(`/duplicates/tasks/${taskId}/resume`)
  },
  
  // 启用/禁用定时任务
  toggleSchedule(taskId, enabled) {
    return request.post(`/duplicates/tasks/${taskId}/schedule`, null, {
      params: { enabled }
    })
  },
  
  // ==================== 扫描操作 ====================
  
  // 开始扫描重复文件
  startScan(config = null) {
    return request.post('/duplicates/scan', config)
  },
  
  // 获取扫描进度
  getProgress() {
    return request.get('/duplicates/progress')
  },
  
  // 检查扫描状态
  isScanning() {
    return request.get('/duplicates/status')
  },
  
  // ==================== 重复组管理 ====================
  
  // 获取待处理的重复组
  getPendingGroups(taskId = null) {
    return request.get('/duplicates/groups', {
      params: taskId ? { taskId } : {}
    })
  },

  // 获取待处理重复组数量
  getPendingGroupCount(taskId = null) {
    return request.get('/duplicates/groups/count', {
      params: taskId ? { taskId } : {}
    })
  },

  getPendingGroupStats(taskId = null) {
    return request.get('/duplicates/groups/stats', {
      params: taskId ? { taskId } : {}
    })
  },
  
  // 处理重复组
  processGroup(groupId, keepFileIds, deleteFileIds) {
    return request.post(`/duplicates/groups/${groupId}/process`, {
      groupId,
      keepFileIds,
      deleteFileIds
    })
  },
  
  // 删除重复组中的所有文件
  deleteAllFilesInGroup(groupId) {
    return request.delete(`/duplicates/groups/${groupId}/all`)
  },
  
  // 批量处理重复组
  batchProcess(requests) {
    return request.post('/duplicates/groups/batch-process', requests)
  },
  
  // 跨组批量删除选中文件
  batchDeleteSelected(deleteFileIds) {
    return request.post('/duplicates/groups/batch-delete', { deleteFileIds })
  },
  
  // 清空所有重复组记录
  clearAllGroups(taskId = null) {
    return request.delete('/duplicates/groups/clear', {
      params: taskId ? { taskId } : {}
    })
  },
  
  // 获取已释放空间大小
  getSavedSpace() {
    return request.get('/duplicates/stats/saved-space')
  },
  
  // ==================== 黑白名单 ====================
  
  // 添加到白名单
  addToWhitelist(fileId, pickCode, fileName, reason) {
    return request.post('/duplicates/whitelist', null, {
      params: { fileId, pickCode, fileName, reason }
    })
  },
  
  batchAddToWhitelist(fileIds, reason) {
    const requests = (fileIds || []).map(fid => ({ fileId: fid, reason }))
    return Promise.all(requests.map(r => 
      request.post('/duplicates/whitelist', null, { params: { fileId: r.fileId, reason: r.reason } })
    ))
  },
  
  // 添加到黑名单
  addToBlacklist(fileId, pickCode, fileName, reason) {
    return request.post('/duplicates/blacklist', null, {
      params: { fileId, pickCode, fileName, reason }
    })
  },

  batchAddToBlacklist(items) {
    const requests = (items || []).map(item => this.addToBlacklist(
      item.fileId, item.pickCode, item.fileName, item.reason
    ))
    return Promise.all(requests)
  },
  
  // ==================== 历史记录 ====================
  
  // 获取排重历史记录
  getHistory(taskId = null, page = 0, size = 20) {
    return request.get('/duplicates/history', {
      params: { taskId, page, size }
    })
  }
}

const collectCloudFilesForClientTask = async (task) => {
  const dirs = Array.isArray(task.cloudDirectories) ? task.cloudDirectories : []
  if (!dirs.length) return []
  const out = []
  for (const dir of dirs) {
    const cid = typeof dir === 'string' ? dir : (dir.id || dir.cid || dir.path || '0')
    try {
      let offset = 0
      const limit = 1000
      while (true) {
        const res = task.cloudAccountType === 'BAIDU_PAN'
          ? await request.get('/baidu-pan/file/list', { params: { cid, limit, offset } })
          : await fileApi.cloud.list({ cid, limit, offset })
        const data = res?.data?.data || res?.data || []
        const total = Number(res?.data?.total || data.length || 0)
        for (const item of data) {
          const isDir = item.isDir === true || item.is_dir === true || item.fc === '0'
          if (isDir) continue
          const fileName = item.name || item.fn || item.fileName
          const fileId = String(item.id || item.fid || item.fileId || '')
          if (!fileName || !fileId) continue
          out.push({
            fileId,
            fileName,
            fileSize: Number(item.size || item.fs || item.fileSize || 0),
            filePath: item.path || item.filePath || fileName,
            source: 'CLOUD',
            modified: Number(item.upt || item.updated || item.modified || 0)
          })
        }
        offset += data.length
        if (!data.length || data.length < limit || offset >= total) break
      }
    } catch (error) {
      console.warn('客户端混合排重云端元数据加载失败', error)
    }
  }
  return out
}
