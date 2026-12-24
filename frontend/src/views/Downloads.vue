<template>
  <div class="space-y-6">
    <!-- Page Header -->
    <div class="flex flex-col sm:flex-row sm:items-center sm:justify-between gap-4">
      <div>
        <h1 class="text-2xl font-semibold tracking-heading text-gray-900">传输管理</h1>
        <p class="text-sm text-gray-500 mt-1">Transfer Manager</p>
      </div>
      <div class="flex items-center gap-2">
        <GButton icon="Trash2" @click="downloadManager.clearCompleted()">清除已完成</GButton>
      </div>
    </div>

    <div class="g-card p-5 min-h-[400px]">
      <GEmpty v-if="downloadManager.tasks.length === 0" description="暂无传输任务" />

      <div v-else class="flex flex-col gap-4">
        <div
          v-for="task in downloadManager.tasks"
          :key="task.id"
          class="p-4 bg-white rounded-md shadow-border-light transition-shadow duration-200 hover:shadow-border"
        >
          <div class="flex flex-col md:flex-row md:items-center justify-between gap-3 mb-3">
            <div class="flex items-center gap-3 flex-1 min-w-0">
              <LucideIcon v-if="task.type === 'upload'" name="UploadCloud" :size="24" class="text-link shrink-0" />
              <LucideIcon v-else name="DownloadCloud" :size="24" class="text-link shrink-0" />
              <div class="flex flex-col min-w-0">
                <span class="font-medium text-gray-900 truncate" :title="task.name">{{ task.name }}</span>
                <span class="text-xs text-gray-500">
                  {{ formatSize(task.loaded) }} / {{ formatSize(task.size) }}
                  <span v-if="task.status === 'downloading' || task.status === 'queued'">
                    - {{ task.percentage }}%
                  </span>
                  <span v-if="task.speedBytesPerSec">
                    - {{ formatSpeed(task.speedBytesPerSec) }}
                  </span>
                </span>
                <span v-if="task.filePath" class="mt-0.5 text-xs text-gray-500 truncate" :title="task.filePath">{{ task.filePath }}</span>
              </div>
            </div>
            <div class="flex items-center gap-3 shrink-0 self-end md:self-auto">
              <GTag :type="getStatusType(task.status) === 'primary' ? 'blue' : getStatusType(task.status)">
                {{ getStatusText(task.status) }}
              </GTag>
              <button
                v-if="task.status === 'paused'"
                type="button"
                title="继续"
                aria-label="继续传输"
                class="flex items-center justify-center w-7 h-7 max-md:min-h-11 max-md:min-w-11 rounded-pill text-gray-500 hover:bg-gray-100 hover:text-gray-900 transition-colors"
                @click="downloadManager.resumeDesktopTask(task.id)"
              >
                <LucideIcon name="Play" :size="14" />
              </button>
              <button
                v-else-if="task.status === 'downloading' || task.status === 'queued'"
                type="button"
                title="暂停"
                aria-label="暂停传输"
                class="flex items-center justify-center w-7 h-7 max-md:min-h-11 max-md:min-w-11 rounded-pill text-gray-500 hover:bg-gray-100 hover:text-gray-900 transition-colors"
                @click="downloadManager.pauseDesktopTask(task.id)"
              >
                <LucideIcon name="Pause" :size="14" />
              </button>
              <button
                v-if="task.status === 'downloading' || task.status === 'queued' || task.status === 'paused' || task.status === 'pausing'"
                type="button"
                title="取消"
                aria-label="取消传输"
                class="flex items-center justify-center w-7 h-7 max-md:min-h-11 max-md:min-w-11 rounded-pill text-danger-text hover:bg-danger-light transition-colors"
                @click="downloadManager.cancelDesktopTask(task.id)"
              >
                <LucideIcon name="X" :size="14" />
              </button>
              <button
                v-else
                type="button"
                aria-label="移除传输记录"
                class="flex items-center justify-center w-7 h-7 max-md:min-h-11 max-md:min-w-11 rounded-pill text-danger-text hover:bg-danger-light transition-colors"
                @click="downloadManager.removeTask(task.id)"
              >
                <LucideIcon name="X" :size="14" />
              </button>
            </div>
          </div>

          <GProgress
            :percentage="task.percentage"
            :status="task.status === 'failed' ? 'exception' : (task.status === 'completed' ? 'success' : '')"
            :show-text="false"
          />

          <div v-if="task.error" class="mt-3 text-xs text-danger-text bg-danger-light px-3 py-2 rounded-sm">
            {{ task.error }}
          </div>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup>
import { onMounted, onUnmounted } from 'vue'
import LucideIcon from '@/components/LucideIcon'
import { GButton, GEmpty, GProgress, GTag } from '@/components/ui'
import { downloadManager } from '@/utils/downloadManager'
import { isDesktopClient } from '@/utils/desktopRuntime'
import { usePageRefresh } from '@/composables/usePageRefresh'

const formatSize = (bytes) => {
  if (!bytes) return '0 B'
  const k = 1024
  const sizes = ['B', 'KB', 'MB', 'GB', 'TB']
  const i = Math.floor(Math.log(bytes) / Math.log(k))
  return parseFloat((bytes / Math.pow(k, i)).toFixed(2)) + ' ' + sizes[i]
}

const formatSpeed = (bytesPerSecond) => `${formatSize(bytesPerSecond)}/s`

const getStatusType = (status) => {
  switch (status) {
    case 'queued': return 'info'
    case 'downloading': return 'primary'
    case 'pausing':
    case 'paused': return 'warning'
    case 'completed': return 'success'
    case 'failed': return 'danger'
    case 'cancelled': return 'info'
    default: return 'info'
  }
}

const getStatusText = (status) => {
  switch (status) {
    case 'queued': return '排队中'
    case 'downloading': return '传输中'
    case 'pausing': return '暂停中'
    case 'paused': return '已暂停'
    case 'completed': return '已完成'
    case 'failed': return '失败'
    case 'cancelled': return '已取消'
    default: return status
  }
}

let desktopTimer = null

usePageRefresh(() => downloadManager.refreshDesktopTasks().catch(() => {}))

onMounted(() => {
  if (!isDesktopClient()) return
  downloadManager.refreshDesktopTasks().catch(() => {})
  desktopTimer = setInterval(() => {
    downloadManager.refreshDesktopTasks().catch(() => {})
  }, 1000)
})

onUnmounted(() => {
  if (desktopTimer) clearInterval(desktopTimer)
})
</script>
