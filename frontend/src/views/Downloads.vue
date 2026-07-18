<template>
  <div class="page-container downloads-page">
    <!-- Page Header with Hero Style -->
    <div class="page-header">
      <div class="header-text">
        <h1 class="display-hero">传输管理</h1>
        <span class="body-small">Transfer Manager</span>
      </div>
      <div class="header-actions">
        <el-button @click="downloadManager.clearCompleted()">
          <LucideIcon name="Trash2" size="16" />
          清除已完成
        </el-button>
      </div>
    </div>

    <div class="vercel-card downloads-container">
      <el-empty v-if="downloadManager.tasks.length === 0" description="暂无传输任务" />
      
      <div v-else class="tasks-list">
        <div v-for="task in downloadManager.tasks" :key="task.id" class="task-item">
          <div class="task-info">
            <div class="task-main">
              <LucideIcon v-if="task.type === 'upload'" name="UploadCloud" size="24" class="file-icon" />
              <LucideIcon v-else name="DownloadCloud" size="24" class="file-icon" />
              <div class="name-box">
                <span class="task-name" :title="task.name">{{ task.name }}</span>
                <span class="task-meta">
                  {{ formatSize(task.loaded) }} / {{ formatSize(task.size) }}
                  <span v-if="task.status === 'downloading' || task.status === 'queued'" class="speed-info">
                    - {{ task.percentage }}%
                  </span>
                  <span v-if="task.speedBytesPerSec" class="speed-info">
                    - {{ formatSpeed(task.speedBytesPerSec) }}
                  </span>
                </span>
                <span v-if="task.filePath" class="task-path" :title="task.filePath">{{ task.filePath }}</span>
              </div>
            </div>
            <div class="task-status">
              <el-tag :type="getStatusType(task.status)" size="small">
                {{ getStatusText(task.status) }}
              </el-tag>
              <el-tooltip v-if="task.status === 'paused'" content="继续" placement="top">
                <el-button circle size="small" @click="downloadManager.resumeDesktopTask(task.id)">
                  <LucideIcon name="Play" size="14" />
                </el-button>
              </el-tooltip>
              <el-tooltip v-else-if="task.status === 'downloading' || task.status === 'queued'" content="暂停" placement="top">
                <el-button circle size="small" @click="downloadManager.pauseDesktopTask(task.id)">
                  <LucideIcon name="Pause" size="14" />
                </el-button>
              </el-tooltip>
              <el-tooltip v-if="task.status === 'downloading' || task.status === 'queued' || task.status === 'paused' || task.status === 'pausing'" content="取消" placement="top">
                <el-button circle size="small" class="btn-danger-light" @click="downloadManager.cancelDesktopTask(task.id)">
                  <LucideIcon name="X" size="14" />
                </el-button>
              </el-tooltip>
              <el-button
                v-else
                circle 
                size="small" 
                class="btn-danger-light"
                @click="downloadManager.removeTask(task.id)"
              >
                <LucideIcon name="X" size="14" />
              </el-button>
            </div>
          </div>
          
          <div class="task-progress">
            <el-progress 
              :percentage="task.percentage" 
              :status="task.status === 'failed' ? 'exception' : (task.status === 'completed' ? 'success' : '')"
              :stroke-width="8"
              :show-text="false"
            />
          </div>
          
          <div v-if="task.error" class="task-error">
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
import { downloadManager } from '@/utils/downloadManager'
import { isDesktopClient } from '@/utils/desktopRuntime'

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

<style lang="scss" scoped>
.downloads-page {
  .page-header {
    display: flex;
    justify-content: space-between;
    align-items: center;
    margin-bottom: var(--space-8);
    flex-wrap: wrap;
    gap: var(--space-4);
    
    .header-text {
      .display-hero {
        margin: 0 0 var(--space-2) 0;
      }
    }
    
    .header-actions {
      display: flex;
      align-items: center;
      gap: var(--space-2);
    }
  }
}

.downloads-container {
  padding: var(--space-5);
  min-height: 400px;
}

.tasks-list {
  display: flex;
  flex-direction: column;
  gap: var(--space-4);
}

.task-item {
  padding: var(--space-4);
  border: 1px solid var(--color-border-light);
  border-radius: var(--radius-md);
  transition: all var(--transition-base);
  background: var(--pure-white);
  
  &:hover {
    border-color: var(--link-blue);
    box-shadow: 0 2px 8px rgba(0, 0, 0, 0.05);
  }
  
  .task-info {
    display: flex;
    justify-content: space-between;
    align-items: center;
    margin-bottom: var(--space-3);
    
    .task-main {
      display: flex;
      align-items: center;
      gap: var(--space-3);
      flex: 1;
      min-width: 0;
      
      .file-icon {
        font-size: 1.25rem;
        color: var(--link-blue);
        flex-shrink: 0;
      }
      
      .name-box {
        display: flex;
        flex-direction: column;
        min-width: 0;
        
        .task-name {
          font-weight: 500;
          color: var(--gray-900);
          white-space: nowrap;
          overflow: hidden;
          text-overflow: ellipsis;
        }
        
        .task-meta {
          font-size: 0.75rem;
          color: var(--gray-500);
        }

        .task-path {
          margin-top: 2px;
          font-size: 0.75rem;
          color: var(--gray-500);
          white-space: nowrap;
          overflow: hidden;
          text-overflow: ellipsis;
        }
      }
    }
    
    .task-status {
      display: flex;
      align-items: center;
      gap: var(--space-3);
      flex-shrink: 0;
    }
  }
  
  .task-progress {
    margin-top: var(--space-2);
  }
  
  .task-error {
    margin-top: var(--space-3);
    font-size: 0.75rem;
    color: var(--color-error);
    background: var(--color-error-light);
    padding: var(--space-2) var(--space-3);
    border-radius: var(--radius-sm);
  }
}

@media (max-width: 768px) {
  .downloads-page {
    .page-header {
      flex-direction: column;
      align-items: flex-start;
      
      .header-actions {
        width: 100%;
      }
    }
  }
  
  .task-item {
    .task-info {
      flex-direction: column;
      align-items: flex-start;
      gap: var(--space-3);
      
      .task-status {
        width: 100%;
        justify-content: flex-end;
      }
    }
  }
}
</style>
