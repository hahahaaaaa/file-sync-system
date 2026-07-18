import request from './request'
import { desktopInvoke, isDesktopClient } from '@/utils/desktopRuntime'

export default {
  recent(limit = 200) {
    return request.get('/logs/recent', { params: { limit } })
  },
  
  getLogs(params = {}) {
    const { limit = 200, level = null, keyword = null } = params
    return request.get('/logs/ws-log', { 
      params: { limit, level, keyword }
    })
  },
  
  export(filters) {
    return request.get('/logs/export', { 
      params: filters,
      responseType: 'blob'
    })
  },

  clientRecent() {
    if (!isDesktopClient()) return Promise.resolve({ success: true, data: [] })
    return desktopInvoke('listClientLogs').then(data => ({
      success: true,
      data: (data || []).map(item => ({
        timestamp: item.timestamp,
        level: item.level || 'INFO',
        thread: 'windows-client',
        logger: 'client',
        message: item.message || ''
      }))
    }))
  },

  exportClient(targetDir) {
    return desktopInvoke('exportClientLogs', { targetDir })
  }
}
