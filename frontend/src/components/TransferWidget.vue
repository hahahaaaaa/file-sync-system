<template>
  <div class="transfer-widget">
    <el-popover
      placement="bottom-end"
      :width="400"
      trigger="click"
      popper-class="transfer-popper vercel-card"
    >
      <template #reference>
        <div class="transfer-icon-wrapper" :class="{ 'has-active': activeTasksCount > 0 }">
          <el-badge :value="activeTasksCount" :hidden="activeTasksCount === 0" type="primary">
            <el-icon :size="20"><Sort /></el-icon>
          </el-badge>
        </div>
      </template>

      <div class="transfer-container">
        <div class="transfer-header">
          <span class="title">传输列表 ({{ transferManager.tasks.length }})</span>
          <div class="actions">
            <el-button 
              class="action-link primary" 
              link 
              @click="transferManager.clearCompleted"
            >
              清除已完成
            </el-button>
            <el-button 
              class="action-link" 
              link 
              @click="$router.push('/downloads')"
            >
              查看全部
            </el-button>
          </div>
        </div>

        <div v-if="transferManager.tasks.length === 0" class="empty-status">
          <el-empty description="暂无传输任务" :image-size="60" />
        </div>

        <div v-else class="task-list">
          <div v-for="task in transferManager.tasks.slice(0, 10)" :key="task.id" class="task-item">
            <div class="task-info">
              <div class="task-main">
                <el-icon class="type-icon" :class="task.type">
                  <component :is="task.type === 'download' ? 'Download' : 'Upload'" />
                </el-icon>
                <div class="name-box">
                  <span class="task-name" :title="task.name">{{ task.name }}</span>
                  <div class="task-meta">
                    <span class="size">{{ formatSize(task.loaded) }} / {{ formatSize(task.size) }}</span>
                    <span v-if="task.status === 'downloading'" class="speed">{{ task.percentage }}%</span>
                  </div>
                </div>
              </div>
              <div class="task-status">
                <el-icon v-if="task.status === 'completed'" class="success-icon"><CircleCheck /></el-icon>
                <el-icon v-else-if="task.status === 'failed'" class="error-icon"><CircleClose /></el-icon>
                <el-button v-if="task.status === 'paused'" link @click="transferManager.resumeDesktopTask(task.id)">
                  <el-icon><VideoPlay /></el-icon>
                </el-button>
                <el-button v-else-if="task.status === 'downloading' || task.status === 'queued'" link @click="transferManager.pauseDesktopTask(task.id)">
                  <el-icon><VideoPause /></el-icon>
                </el-button>
                <el-button v-else link @click="transferManager.removeTask(task.id)">
                  <el-icon><Close /></el-icon>
                </el-button>
              </div>
            </div>
            <div class="task-progress-wrapper">
              <div class="vercel-progress">
                <div 
                  class="vercel-progress-fill" 
                  :style="{ width: task.percentage + '%' }"
                  :class="{ 'is-error': task.status === 'failed', 'is-success': task.status === 'completed' }"
                ></div>
              </div>
            </div>
          </div>
          <div v-if="transferManager.tasks.length > 10" class="more-tasks" @click="$router.push('/downloads')">
            查看更多传输任务...
          </div>
        </div>
      </div>
    </el-popover>
  </div>
</template>

<script setup>
import { computed, onMounted, onUnmounted } from 'vue'
import { transferManager } from '@/utils/downloadManager'
import { isDesktopClient } from '@/utils/desktopRuntime'
import {
  Sort, Download, Upload, CircleCheck, CircleClose, Close, VideoPause, VideoPlay
} from '@element-plus/icons-vue'
import { formatSize } from '@/utils/format'

const activeTasksCount = computed(() => {
  return transferManager.tasks.filter(t => ['queued', 'downloading', 'pausing'].includes(t.status)).length
})

let desktopTimer = null

onMounted(() => {
  if (!isDesktopClient()) return
  transferManager.refreshDesktopTasks().catch(() => {})
  desktopTimer = setInterval(() => {
    transferManager.refreshDesktopTasks().catch(() => {})
  }, 1000)
})

onUnmounted(() => {
  if (desktopTimer) clearInterval(desktopTimer)
})
</script>

<style scoped lang="scss">
.transfer-icon-wrapper {
  cursor: pointer;
  padding: var(--space-2);
  border-radius: var(--radius-md);
  display: flex;
  align-items: center;
  justify-content: center;
  transition: all var(--transition-fast);
  color: var(--gray-600);
  background: transparent;

  &:hover {
    background: var(--gray-50);
    color: var(--link-blue);
  }

  &.has-active {
    color: var(--link-blue);
    animation: pulse 2s infinite;
  }
}

@keyframes pulse {
  0% { opacity: 1; }
  50% { opacity: 0.6; }
  100% { opacity: 1; }
}

.transfer-container {
  max-height: 500px;
  display: flex;
  flex-direction: column;

  .transfer-header {
    display: flex;
    justify-content: space-between;
    align-items: center;
    padding: var(--space-3) var(--space-4);
    border-bottom: var(--shadow-border);

    .title {
      font-weight: 600;
      font-size: 0.875rem;
      color: var(--gray-900);
    }

    .actions {
      display: flex;
      gap: var(--space-2);

      .action-link {
        padding: 0;
        font-size: 0.8125rem;
        font-weight: 400;
        height: auto;
        color: var(--gray-500);
        background: transparent !important;
        border: none !important;

        &:hover {
          color: var(--link-blue);
        }

        &.primary {
          color: var(--link-blue);
          
          &:hover {
            color: var(--console-blue);
          }
        }
      }
    }
  }

  .task-list {
    overflow-y: auto;
    padding: var(--space-2) 0;

    .task-item {
      padding: var(--space-3) var(--space-4);
      transition: background var(--transition-fast);
      border-bottom: var(--shadow-border);

      &:last-child {
        border-bottom: none;
      }

      &:hover {
        background: var(--gray-50);
      }

      .task-info {
        display: flex;
        justify-content: space-between;
        align-items: flex-start;
        margin-bottom: var(--space-2);

        .task-main {
          display: flex;
          gap: var(--space-3);
          flex: 1;
          min-width: 0;

          .type-icon {
            font-size: 1.125rem;
            margin-top: 2px;
            flex-shrink: 0;
            
            &.download { color: var(--link-blue); }
            &.upload { color: var(--color-success); }
          }

          .name-box {
            flex: 1;
            min-width: 0;
            display: flex;
            flex-direction: column;

            .task-name {
              font-size: 0.8125rem;
              font-weight: 500;
              color: var(--gray-900);
              white-space: nowrap;
              overflow: hidden;
              text-overflow: ellipsis;
            }

            .task-meta {
              display: flex;
              gap: var(--space-2);
              font-size: 0.6875rem;
              color: var(--gray-500);
              margin-top: var(--space-1);
            }
          }
        }

        .task-status {
          margin-left: var(--space-3);
          
          .success-icon { color: var(--color-success); }
          .error-icon { color: var(--color-error); }
        }
      }

      .task-progress-wrapper {
        .vercel-progress {
          height: 4px;
          background: var(--gray-100);
          border-radius: var(--radius-pill);
          overflow: hidden;

          .vercel-progress-fill {
            height: 100%;
            background: var(--link-blue);
            border-radius: var(--radius-pill);
            transition: width var(--transition-base);

            &.is-success {
              background: var(--color-success);
            }

            &.is-error {
              background: var(--color-error);
            }
          }
        }
      }
    }

    .more-tasks {
      padding: var(--space-3);
      text-align: center;
      font-size: 0.75rem;
      color: var(--link-blue);
      cursor: pointer;
      transition: all var(--transition-fast);
      
      &:hover {
        text-decoration: underline;
        background: rgba(0, 114, 245, 0.04);
      }
    }
  }

  .empty-status {
    padding: var(--space-10) 0;
  }
}
</style>

<style lang="scss">
// Popper styling - global since it's rendered in body
.transfer-popper {
  padding: 0 !important;
  border-radius: var(--radius-lg) !important;
  box-shadow: var(--shadow-elevated) !important;
  border: var(--shadow-border) !important;
  overflow: hidden;
}
</style>
