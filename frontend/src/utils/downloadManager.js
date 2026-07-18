import { reactive } from 'vue'
import { desktopInvoke, isDesktopClient } from '@/utils/desktopRuntime'

const DESKTOP_STATUS_MAP = {
  QUEUED: 'queued',
  RUNNING: 'downloading',
  PAUSING: 'pausing',
  PAUSED: 'paused',
  COMPLETED: 'completed',
  SKIPPED: 'completed',
  FAILED: 'failed',
  CANCELLED: 'cancelled'
}

const normalizeDesktopTask = (task) => {
  const size = Number(task.totalBytes || 0)
  const loaded = Number(task.downloadedBytes || 0)
  return {
    id: task.downloadId,
    desktop: true,
    rawStatus: task.status,
    name: task.fileName || 'download',
    size,
    loaded,
    percentage: size > 0 ? Math.min(100, Math.round((loaded * 100) / size)) : (task.status === 'COMPLETED' ? 100 : 0),
    status: DESKTOP_STATUS_MAP[task.status] || String(task.status || '').toLowerCase(),
    type: 'download',
    error: task.error || null,
    speedBytesPerSec: Number(task.speedBytesPerSec || 0),
    filePath: task.filePath,
    targetDir: task.targetDir,
    resumable: !!task.resumable,
    skipped: !!task.skipped,
    startTime: task.createdAt ? new Date(task.createdAt) : null,
    updatedAt: task.updatedAt ? new Date(task.updatedAt) : null
  }
}

export const transferManager = reactive({
  tasks: [],

  addTask(name, size, type = 'download') {
    const task = {
      id: Date.now() + Math.random().toString(36).substr(2, 9),
      name,
      size,
      loaded: 0,
      percentage: 0,
      status: 'downloading', // 'downloading', 'completed', 'failed'
      type, // 'download' or 'upload'
      error: null,
      startTime: new Date()
    }
    this.tasks.unshift(task)
    return task
  },

  updateTask(id, loaded, total) {
    const task = this.tasks.find(t => t.id === id)
    if (task) {
      task.loaded = loaded
      if (total || task.size) {
        task.percentage = Math.round((loaded * 100) / (total || task.size))
      }
    }
  },

  completeTask(id) {
    const task = this.tasks.find(t => t.id === id)
    if (task) {
      task.status = 'completed'
      task.percentage = 100
      task.endTime = new Date()
    }
  },

  failTask(id, error) {
    const task = this.tasks.find(t => t.id === id)
    if (task) {
      task.status = 'failed'
      task.error = error
      task.endTime = new Date()
    }
  },

  clearCompleted() {
    if (isDesktopClient()) {
      return this.clearDesktopFinished()
    }
    this.tasks = this.tasks.filter(t => t.status !== 'completed')
  },

  removeTask(id) {
    if (isDesktopClient()) {
      const task = this.tasks.find(t => t.id === id)
      if (task?.desktop && task.status !== 'completed' && task.status !== 'failed' && task.status !== 'cancelled') {
        return this.cancelDesktopTask(id)
      }
    }
    const index = this.tasks.findIndex(t => t.id === id)
    if (index !== -1) {
      this.tasks.splice(index, 1)
    }
  },

  async refreshDesktopTasks() {
    if (!isDesktopClient()) return this.tasks
    const data = await desktopInvoke('listDownloadTasks')
    this.tasks = (data || []).map(normalizeDesktopTask)
    return this.tasks
  },

  async startDesktopDownload(request) {
    const task = await desktopInvoke('startDownloadTask', { request })
    await this.refreshDesktopTasks()
    return normalizeDesktopTask(task)
  },

  async pauseDesktopTask(id) {
    await desktopInvoke('pauseDownload', { downloadId: id })
    return this.refreshDesktopTasks()
  },

  async resumeDesktopTask(id) {
    await desktopInvoke('resumeDownload', { downloadId: id })
    return this.refreshDesktopTasks()
  },

  async cancelDesktopTask(id) {
    await desktopInvoke('cancelDownload', { downloadId: id })
    return this.refreshDesktopTasks()
  },

  async clearDesktopFinished() {
    const data = await desktopInvoke('clearFinishedDownloadTasks')
    this.tasks = (data || []).map(normalizeDesktopTask)
    return this.tasks
  }
})

// For backward compatibility during migration
export const downloadManager = transferManager;
