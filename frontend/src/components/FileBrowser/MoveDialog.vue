<template>
  <el-dialog
    v-model="dialogVisible"
    title="移动到"
    width="520px"
    append-to-body
    class="move-dialog vercel-dialog"
    destroy-on-close
    @close="handleClose"
  >
    <div class="move-dialog-content">
      <div class="current-dest-card vercel-card">
        <div class="dest-label">
          <el-icon><Location /></el-icon>
          <span>目标位置</span>
          <div style="flex:1"></div>
          <el-radio-group v-model="moveViewMode" size="small">
            <el-radio-button label="list">
              <el-icon><Menu /></el-icon>
            </el-radio-button>
            <el-radio-button label="grid">
              <el-icon><GridIcon /></el-icon>
            </el-radio-button>
          </el-radio-group>
        </div>
        <div class="dest-path-wrapper">
          <el-breadcrumb separator-icon="ArrowRight" class="dest-breadcrumb">
            <el-breadcrumb-item v-for="(item, index) in movePathSegments" :key="index">
              <span
                class="crumb-link"
                :class="{ 'is-last': index === movePathSegments.length - 1 }"
                @click="moveNavigateToIndex(index)"
              >
                {{ item.name }}
              </span>
            </el-breadcrumb-item>
          </el-breadcrumb>
        </div>
      </div>

      <div class="folder-list-wrapper" v-loading="moveLoading">
        <div v-if="moveFolders.length === 0" class="empty-state">
          <el-empty description="没有子文件夹" :image-size="60" />
        </div>
        <template v-else>
          <div v-if="moveViewMode === 'list'" class="folder-list">
            <div
              v-for="folder in moveFolders"
              :key="folder.id"
              class="folder-item-list"
              @click="moveEnterFolder(folder)"
            >
              <el-icon class="folder-icon"><Folder /></el-icon>
              <span class="folder-name" :title="folder.name">{{ folder.name }}</span>
              <el-icon class="arrow-icon"><ArrowRight /></el-icon>
            </div>
          </div>
          <div v-else class="folder-grid">
            <div
              v-for="folder in moveFolders"
              :key="folder.id"
              class="folder-card vercel-card"
              @click="moveEnterFolder(folder)"
            >
              <div class="folder-icon-wrapper">
                <el-icon class="folder-icon"><Folder /></el-icon>
              </div>
              <span class="folder-name" :title="folder.name">{{ folder.name }}</span>
              <el-icon class="arrow-icon"><ArrowRight /></el-icon>
            </div>
          </div>
        </template>
      </div>
    </div>
    <template #footer>
      <div class="dialog-footer">
        <el-button @click="handleCancel" class="vercel-btn-secondary">取消</el-button>
        <el-button type="primary" @click="handleConfirm" :loading="moving" class="vercel-btn-primary">
          移动到此处
        </el-button>
      </div>
    </template>
  </el-dialog>
</template>

<script setup>
import { ref, watch } from 'vue'
import {
  Folder, Location, ArrowRight, Menu, Grid as GridIcon
} from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'

const props = defineProps({
  modelValue: {
    type: Boolean,
    default: false
  },
  mode: {
    type: String,
    required: true
  },
  customApi: {
    type: Object,
    default: null
  },
  files: {
    type: Array,
    default: () => []
  }
})

const emit = defineEmits(['update:modelValue', 'confirm', 'close'])

// Internal state
const movePathSegments = ref([])
const moveFolders = ref([])
const moveLoading = ref(false)
const moving = ref(false)
const moveCurrentPath = ref('')
const moveViewMode = ref('grid')

const dialogVisible = ref(false)

watch(() => props.modelValue, (val) => {
  dialogVisible.value = val
  if (val) {
    initDialog()
  }
})

watch(dialogVisible, (val) => {
  emit('update:modelValue', val)
})

const initDialog = async () => {
  moveCurrentPath.value = props.mode === 'local' ? 'root' : '0'
  movePathSegments.value = props.mode === 'local'
    ? [{ name: '此电脑', id: 'root' }]
    : [{ name: '根目录', id: '0' }]
  await loadMoveFolders(moveCurrentPath.value)
}

const loadMoveFolders = async (cid) => {
  moveLoading.value = true
  try {
    const api = props.customApi || (props.mode === 'cloud' ? getFileApi().cloud : getFileApi().local)
    const targetCid = (typeof cid === 'object' ? cid.id : cid) || (props.mode === 'local' ? 'root' : '0')
    const res = await api.list(props.mode === 'local' ? { path: targetCid === 'root' ? '' : targetCid } : { cid: targetCid })
    const list = Array.isArray(res.data) ? res.data : (res.data.data || [])
    moveFolders.value = list
      .filter(f => {
        if (f.isDir !== undefined) return f.isDir
        return f.fc === '0'
      })
      .map(f => ({
        ...f,
        name: f.fn || f.name,
        id: f.fid || f.path || f.id,
        path: f.path || f.id,
        isDir: true
      }))
  } catch (e) {
    console.error('loadMoveFolders error:', e)
    ElMessage.error('加载文件夹失败: ' + (e.message || '未知错误'))
  } finally {
    moveLoading.value = false
  }
}

const moveEnterFolder = async (folder) => {
  const isBaidu = props.mode === 'cloud' && props.customApi && props.customApi.__cloudKind === 'baidu'
  const nextCid = isBaidu && folder.path ? folder.path : folder.id
  moveCurrentPath.value = nextCid
  movePathSegments.value.push({ name: folder.name, id: nextCid })
  await loadMoveFolders(nextCid)
}

const moveNavigateToIndex = async (index) => {
  const segment = movePathSegments.value[index]
  moveCurrentPath.value = segment.id
  movePathSegments.value = movePathSegments.value.slice(0, index + 1)
  await loadMoveFolders(segment.id)
}

const handleConfirm = async () => {
  if (!props.files.length) return

  moving.value = true
  try {
    emit('confirm', {
      files: props.files,
      targetPath: moveCurrentPath.value
    })
    dialogVisible.value = false
  } catch (e) {
    ElMessage.error('移动失败: ' + (e.message || '未知错误'))
  } finally {
    moving.value = false
  }
}

const handleCancel = () => {
  dialogVisible.value = false
}

const handleClose = () => {
  emit('close')
}

// Helper to get fileApi (import dynamically to avoid circular dependency)
let fileApi = null
const getFileApi = () => {
  if (!fileApi) {
    fileApi = require('@/api/files').fileApi
  }
  return fileApi
}
</script>

<style scoped lang="scss">
.move-dialog {
  :deep(.el-dialog) {
    border-radius: var(--radius-lg);
    overflow: hidden;
    box-shadow: var(--shadow-elevated);
  }

  :deep(.el-dialog__header) {
    margin: 0;
    padding: var(--space-4) var(--space-5);
    border-bottom: var(--shadow-border);

    .el-dialog__title {
      font-weight: 600;
      font-size: 1.125rem;
      color: var(--gray-900);
    }
  }

  :deep(.el-dialog__body) {
    padding: 0 !important;
  }

  :deep(.el-dialog__footer) {
    padding: var(--space-4) var(--space-5);
    border-top: var(--shadow-border);
    background: var(--gray-50);
  }
}

.move-dialog-content {
  display: flex;
  flex-direction: column;
  height: 480px;
  background: var(--pure-white);

  .current-dest-card {
    padding: var(--space-4) var(--space-5);
    background: linear-gradient(to bottom, var(--gray-50), var(--pure-white));
    border-bottom: var(--shadow-border);
    border-radius: 0;
    box-shadow: none;

    .dest-label {
      display: flex;
      align-items: center;
      gap: var(--space-2);
      font-size: 0.875rem;
      color: var(--gray-500);
      margin-bottom: var(--space-2);
      font-weight: 500;

      .el-icon {
        color: var(--link-blue);
      }
    }

    .dest-path-wrapper {
      background: var(--pure-white);
      border: var(--shadow-border);
      border-radius: var(--radius-md);
      padding: var(--space-2) var(--space-3);
      box-shadow: var(--shadow-subtle);

      .dest-breadcrumb {
        font-size: 0.9375rem;

        :deep(.el-breadcrumb__separator) {
          color: var(--gray-400);
          margin: 0 4px;
        }

        .crumb-link {
          cursor: pointer;
          color: var(--gray-600);
          transition: color var(--transition-fast);
          font-weight: 500;

          &:hover {
            color: var(--link-blue);
            text-decoration: underline;
          }

          &.is-last {
            color: var(--gray-900);
            font-weight: 600;
            pointer-events: none;

            &:hover {
              text-decoration: none;
            }
          }
        }
      }
    }
  }

  .folder-list-wrapper {
    flex: 1;
    overflow-y: auto;
    padding: var(--space-4) var(--space-5);
    background: var(--pure-white);

    &::-webkit-scrollbar {
      width: 6px;
    }
    &::-webkit-scrollbar-thumb {
      background-color: var(--gray-100);
      border-radius: var(--radius-sm);
    }
    &::-webkit-scrollbar-track {
      background: transparent;
    }

    .empty-state {
      height: 100%;
      display: flex;
      align-items: center;
      justify-content: center;
    }

    .folder-list {
      .folder-item-list {
        display: flex;
        align-items: center;
        padding: var(--space-3) var(--space-3);
        border-radius: var(--radius-md);
        cursor: pointer;
        transition: all var(--transition-fast);

        &:hover {
          background: var(--gray-50);
          
          .arrow-icon {
            opacity: 1;
            color: var(--link-blue);
          }
        }

        .folder-icon {
          color: var(--link-blue);
          margin-right: var(--space-3);
          font-size: 1.125rem;
        }

        .folder-name {
          flex: 1;
          font-size: 0.9375rem;
          color: var(--gray-900);
          overflow: hidden;
          text-overflow: ellipsis;
          white-space: nowrap;
        }

        .arrow-icon {
          color: var(--gray-400);
          font-size: 0.875rem;
          opacity: 0;
          transition: all var(--transition-fast);
        }
      }
    }

    .folder-grid {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(100px, 1fr));
      gap: var(--space-3);

      .folder-card {
        display: flex;
        flex-direction: column;
        align-items: center;
        padding: var(--space-4) var(--space-2);
        border-radius: var(--radius-md);
        cursor: pointer;
        transition: all var(--transition-fast);
        background: var(--pure-white);
        box-shadow: var(--shadow-card);

        &:hover {
          background: var(--gray-50);
          box-shadow: var(--shadow-elevated);
          transform: translateY(-2px);
        }

        .folder-icon-wrapper {
          width: 48px;
          height: 48px;
          background: rgba(0, 114, 245, 0.1);
          border-radius: var(--radius-md);
          display: flex;
          align-items: center;
          justify-content: center;
          margin-bottom: var(--space-2);

          .folder-icon {
            font-size: 1.5rem;
            color: var(--link-blue);
          }
        }

        .folder-name {
          width: 100%;
          text-align: center;
          font-size: 0.8125rem;
          color: var(--gray-900);
          overflow: hidden;
          text-overflow: ellipsis;
          white-space: nowrap;
        }

        .arrow-icon {
          display: none;
        }
      }
    }
  }
}

.dialog-footer {
  display: flex;
  justify-content: flex-end;
  gap: var(--space-3);
}

// Mobile responsive
@media (max-width: 768px) {
  .move-dialog {
    :deep(.el-dialog) {
      width: 95% !important;
      margin: 0 auto;
    }
  }
  
  .move-dialog-content {
    height: 60vh;
    
    .folder-list-wrapper {
      padding: var(--space-3);
      
      .folder-grid {
        grid-template-columns: repeat(auto-fill, minmax(80px, 1fr));
        gap: var(--space-2);
        
        .folder-card {
          padding: var(--space-3) var(--space-1);
          
          .folder-icon-wrapper {
            width: 40px;
            height: 40px;
            
            .folder-icon {
              font-size: 1.25rem;
            }
          }
          
          .folder-name {
            font-size: 0.75rem;
          }
        }
      }
    }
  }
}
</style>
