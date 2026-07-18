<template>
  <div class="path-selector">
    <!-- 单选模式：显示输入框 -->
    <el-input
      v-if="!multiple"
      :model-value="modelValue"
      :placeholder="placeholder"
      :readonly="true"
      @click="openBrowser"
      class="path-input vercel-input"
    >
      <template #append>
        <el-button @click="openBrowser" class="vercel-button-secondary">
          <LucideIcon name="FolderOpen" size="16" />
        </el-button>
      </template>
    </el-input>

    <!-- 多选模式：显示标签列表 -->
    <div v-else class="multi-path-display vercel-card" @click="openBrowser">
      <div v-if="selectedPaths.length === 0" class="placeholder">
        {{ placeholder }}
      </div>
      <div v-else class="selected-tags">
        <el-tag
          v-for="(path, index) in selectedPaths"
          :key="index"
          closable
          @close.stop="removeCommittedPath(index)"
          type="primary"
          effect="light"
          class="vercel-tag"
        >
          {{ getDisplayName(path) }}
        </el-tag>
      </div>
      <el-button class="browse-btn vercel-button-secondary" @click.stop="openBrowser">
        <LucideIcon name="FolderOpen" size="16" />
      </el-button>
    </div>

    <el-dialog
      v-model="dialogVisible"
      :title="dialogTitle"
      width="600px"
      append-to-body
      class="vercel-dialog"
    >
      <div class="dir-browser">
        <div class="dir-breadcrumb vercel-card">
          <el-breadcrumb separator="/">
            <el-breadcrumb-item @click="navigateToRoot" style="cursor: pointer">
              <LucideIcon name="Home" size="14" />
              {{ rootLabel }}
            </el-breadcrumb-item>
            <el-breadcrumb-item
              v-for="(item, index) in dirPath"
              :key="item.id || item.path"
              @click="navigateToDir(item, index)"
              style="cursor: pointer"
            >
              {{ item.name || item.path }}
            </el-breadcrumb-item>
          </el-breadcrumb>
          <el-button size="small" @click="refresh" :loading="loading" class="vercel-button-ghost">
            <LucideIcon name="RefreshCw" size="14" />
          </el-button>
        </div>

        <!-- 多选模式：添加当前目录到选择 -->
        <div v-if="multiple && canSelectCurrent" class="add-current-dir">
          <el-button 
            type="primary" 
            plain 
            size="small" 
            @click="addCurrentDir"
            :disabled="isCurrentDirSelected"
            class="vercel-button-primary"
          >
            <LucideIcon name="Plus" size="14" />
            {{ isCurrentDirSelected ? '已添加当前目录' : '添加当前目录到选择' }}
          </el-button>
        </div>

        <div class="dir-list vercel-list" v-loading="loading">
          <div
            v-if="canGoBack"
            class="dir-item go-back"
            @click="goBack"
          >
            <LucideIcon name="ArrowLeft" size="16" />
            <span>{{ backLabel }}</span>
          </div>
          <div
            v-for="dir in directories"
            :key="dir.fid || dir.path"
            class="dir-item"
            :class="{ 
              selected: multiple ? isSelected(dir) : selectedId === (dir.fid || dir.path),
              'multi-selected': multiple && isSelected(dir)
            }"
            @click="selectDir(dir)"
            @dblclick="enterDir(dir)"
          >
            <LucideIcon name="FolderOpen" size="18" class="dir-icon" />
            <span class="dir-name">{{ dir.fn || dir.name || dir.path }}</span>
            <!-- 多选模式：显示勾选图标 -->
            <LucideIcon 
              v-if="multiple && isSelected(dir)" 
              name="Check" 
              size="16" 
              class="check-icon" 
            />
            <el-button
              v-if="isMobile"
              size="small"
              link
              type="primary"
              @click.stop="enterDir(dir)"
              style="margin-left: auto"
              class="vercel-link"
            >
              {{ enterLabel }}
            </el-button>
          </div>
          <el-empty
            v-if="directories.length === 0 && !loading"
            :description="emptyText"
            :image-size="60"
          />
        </div>

        <!-- 多选模式：显示已选择的目录 -->
        <div v-if="multiple" class="selected-area vercel-card">
          <div class="selected-header">
            <span>{{ selectedLabel }} ({{ selectedPaths.length }})</span>
            <el-link v-if="selectedPaths.length > 0" type="danger" :underline="false" @click="clearSelection" class="vercel-link-danger">
              清空
            </el-link>
          </div>
          <div v-if="selectedPaths.length > 0" class="selected-tags-dialog">
            <el-tag
              v-for="(path, index) in selectedPaths"
              :key="index"
              closable
              @close="removePath(index)"
              type="primary"
              effect="light"
              size="small"
              class="vercel-tag"
            >
              {{ getDisplayName(path) }}
            </el-tag>
          </div>
          <div v-else class="no-selection">请点击目录添加到选择，或使用"添加当前目录"按钮</div>
        </div>
        <div v-else class="selected-path" v-if="selectedPath">
          {{ selectedLabel }}: {{ selectedPath }}
        </div>
      </div>

      <template #footer>
        <el-button @click="dialogVisible = false" class="vercel-button-secondary">{{ cancelText }}</el-button>
        <el-button
          v-if="!multiple"
          type="primary"
          @click="confirmSelection"
          :disabled="!selectedId"
          class="vercel-button-primary"
        >
          {{ confirmText }}
        </el-button>
        <el-button
          v-else
          type="primary"
          @click="confirmMultipleSelection"
          class="vercel-button-primary"
        >
          {{ confirmText }} ({{ selectedPaths.length }})
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { ref, computed, watch, onMounted } from 'vue'
import { ElMessage } from 'element-plus'
import LucideIcon from '@/components/LucideIcon'

const props = defineProps({
  modelValue: {
    type: [String, Array],
    default: ''
  },
  accountType: {
    type: String,
    default: 'CLOUD115'
  },
  accountId: {
    type: [String, Number],
    default: null
  },
  multiple: {
    type: Boolean,
    default: false
  },
  max: {
    type: Number,
    default: 0 // 0 means no limit
  },
  placeholder: {
    type: String,
    default: '点击选择路径'
  },
  rootLabel: {
    type: String,
    default: '根目录'
  },
  backLabel: {
    type: String,
    default: '返回上一级'
  },
  enterLabel: {
    type: String,
    default: '进入'
  },
  emptyText: {
    type: String,
    default: '此目录下没有子目录'
  },
  selectedLabel: {
    type: String,
    default: '已选择'
  },
  cancelText: {
    type: String,
    default: '取消'
  },
  confirmText: {
    type: String,
    default: '确定'
  },
  dialogTitle: {
    type: String,
    default: '选择目录'
  }
})

const emit = defineEmits(['update:modelValue', 'change'])

const dialogVisible = ref(false)
const loading = ref(false)
const directories = ref([])
const dirPath = ref([])
const selectedId = ref('')
const selectedPath = ref('')
const selectedIds = ref([])
const selectedPaths = ref([])
const currentParentId = ref('0')
const isMobile = ref(false)

// 同步 modelValue 到 selectedPaths，确保外部传入的值能正确显示
const syncModelValueToSelectedPaths = () => {
  if (props.multiple) {
    selectedPaths.value = Array.isArray(props.modelValue) ? [...props.modelValue] : []
  } else {
    selectedPath.value = props.modelValue || ''
  }
}

// 监听 modelValue 变化，实时更新显示
watch(() => props.modelValue, () => {
  syncModelValueToSelectedPaths()
}, { immediate: true, deep: true })

const canGoBack = computed(() => {
  return props.accountType !== 'OBJECT_STORAGE' && currentParentId.value !== '0' && currentParentId.value !== ''
})

// 处理 accountId，正确转换空值
// 对于 OBJECT_STORAGE，传递实际的 accountId
// 对于 CLOUD115/BAIDU_PAN，如果传入了 accountId，也传递过去
const resolvedAccountId = computed(() => {
  if (props.accountType === 'OBJECT_STORAGE') {
    if (!props.accountId && props.accountId !== 0) return null
    const n = Number(props.accountId)
    return Number.isFinite(n) ? n : null
  }
  // 115/百度网盘也支持传入 accountId
  if (props.accountId || props.accountId === 0 || props.accountId === '0') {
    return String(props.accountId)
  }
  return null
})

const canSelectCurrent = computed(() => {
  return dirPath.value.length > 0 || props.accountType === 'OBJECT_STORAGE'
})

const getSelectionKey = (path) => {
  if (!path) return ''
  if (typeof path === 'object') {
    return String(path.path || path.id || path.fid || path.directoryId || path.file_id || path.fileId || '')
  }
  return String(path)
}

const findSelectedPathIndex = (...keys) => {
  const normalizedKeys = keys.filter(Boolean).map(key => String(key))
  return selectedPaths.value.findIndex(path => normalizedKeys.includes(getSelectionKey(path)))
}

const emitSelectedPaths = () => {
  const value = [...selectedPaths.value]
  emit('update:modelValue', value)
  emit('change', value)
}

const isCurrentDirSelected = computed(() => {
  if (!canSelectCurrent.value) return false
  const currentPath = getCurrentPath()
  return findSelectedPathIndex(currentPath, currentParentId.value) > -1
})

const getCurrentPath = () => {
  if (props.accountType === 'OBJECT_STORAGE') {
    return currentParentId.value || ''
  } else {
    const pathParts = dirPath.value.map(d => d.name || d.path)
    return '/' + pathParts.join('/')
  }
}

const openBrowser = () => {
  dialogVisible.value = true
  
  // 同步外部传入的 modelValue 到内部状态
  syncModelValueToSelectedPaths()
  
  if (props.multiple) {
    selectedIds.value = []
  } else {
    selectedId.value = ''
  }
  
  dirPath.value = []
  currentParentId.value = props.accountType === 'OBJECT_STORAGE' ? '' : '0'
  loadDirectories()
}

const navigateToRoot = () => {
  dirPath.value = []
  currentParentId.value = props.accountType === 'OBJECT_STORAGE' ? '' : '0'
  loadDirectories()
}

const navigateToDir = (item, index) => {
  dirPath.value = dirPath.value.slice(0, index + 1)
  currentParentId.value = item.id
  loadDirectories()
}

const goBack = () => {
  if (dirPath.value.length > 0) {
    dirPath.value.pop()
    if (dirPath.value.length > 0) {
      currentParentId.value = dirPath.value[dirPath.value.length - 1].id
    } else {
      currentParentId.value = props.accountType === 'OBJECT_STORAGE' ? '' : '0'
    }
    loadDirectories()
  }
}

const selectDir = (dir) => {
  const dirId = dir.fid || dir.path
  const pathParts = dirPath.value.map(d => d.name || d.path)
  pathParts.push(dir.fn || dir.name || dir.path)
  const dirPath_ = props.accountType === 'OBJECT_STORAGE' 
    ? dirId 
    : '/' + pathParts.join('/')

  if (props.multiple) {
    // 多选模式：切换选择状态
    const index = findSelectedPathIndex(dirPath_, dirId)
    if (index > -1) {
      selectedPaths.value.splice(index, 1)
    } else if (props.max === 0 || selectedPaths.value.length < props.max) {
      selectedPaths.value.push(dirPath_)
    } else {
      ElMessage.warning(`最多只能选择 ${props.max} 个目录`)
    }
  } else {
    // 单选模式
    selectedId.value = dirId
    selectedPath.value = dirPath_
  }
}

const isSelected = (dir) => {
  const dirId = dir.fid || dir.path
  const pathParts = dirPath.value.map(d => d.name || d.path)
  pathParts.push(dir.fn || dir.name || dir.path)
  const dirPath_ = props.accountType === 'OBJECT_STORAGE' 
    ? dirId 
    : '/' + pathParts.join('/')
  return findSelectedPathIndex(dirPath_, dirId) > -1
}

const addCurrentDir = () => {
  const currentPath = getCurrentPath()
  if (findSelectedPathIndex(currentPath, currentParentId.value) === -1) {
    if (props.max === 0 || selectedPaths.value.length < props.max) {
      selectedPaths.value.push(currentPath)
    } else {
      ElMessage.warning(`最多只能选择 ${props.max} 个目录`)
    }
  }
}

const removePath = (index) => {
  selectedPaths.value.splice(index, 1)
}

const removeCommittedPath = (index) => {
  removePath(index)
  emitSelectedPaths()
}

const clearSelection = () => {
  selectedPaths.value = []
}

const enterDir = (dir) => {
  dirPath.value.push({ id: dir.fid, name: dir.fn || dir.name || dir.path })
  currentParentId.value = dir.fid
  
  if (!props.multiple) {
    selectedId.value = ''
    selectedPath.value = ''
  }
  
  loadDirectories()
}

const refresh = () => {
  loadDirectories()
}

const confirmSelection = () => {
  emit('update:modelValue', selectedPath.value)
  emit('change', selectedPath.value)
  dialogVisible.value = false
}

const confirmMultipleSelection = () => {
  emitSelectedPaths()
  dialogVisible.value = false
}

const getDisplayName = (path) => {
  if (!path) return ''
  if (typeof path === 'object') {
    return path.path || path.id || ''
  }
  const parts = path.split('/').filter(p => p)
  return parts.length > 0 ? parts[parts.length - 1] : path
}

const loadDirectories = async () => {
  loading.value = true
  directories.value = []
  
  try {
    if (props.accountType === 'CLOUD115') {
      await loadCloud115Dirs()
    } else if (props.accountType === 'BAIDU_PAN') {
      await loadBaiduPanDirs()
    } else if (props.accountType === 'OBJECT_STORAGE') {
      await loadObjectStorageDirs()
    }
  } catch (error) {
    console.error('加载目录失败', error)
  } finally {
    loading.value = false
  }
}

const loadCloud115Dirs = async () => {
  const { cacheApi } = await import('@/api/cache')
  const res = await cacheApi.getCloudDirectories(currentParentId.value, props.accountType, resolvedAccountId.value)
  if (res.success) {
    directories.value = (res.data || []).filter(item => item.fc !== '1')
  }
}

const loadBaiduPanDirs = async () => {
  const { cacheApi } = await import('@/api/cache')
  const parentId = currentParentId.value === '0' ? '0' : currentParentId.value
  const res = await cacheApi.getCloudDirectories(parentId, props.accountType, resolvedAccountId.value)
  if (res.success) {
    directories.value = (res.data || []).filter(item => item.fc === '0')
  }
}

const loadObjectStorageDirs = async () => {
  const { default: Api } = await import('@/api/objectStorage')
  const res = await Api.listObjects(resolvedAccountId.value, currentParentId.value || '')
  if (res.success) {
    directories.value = (res.data || []).filter(item => item.isDir || item.isdir)
  }
}

onMounted(() => {
  isMobile.value = window.innerWidth < 768
  window.addEventListener('resize', () => {
    isMobile.value = window.innerWidth < 768
  })
})
</script>

<style scoped lang="scss">
// Vercel Design System Variables
:root {
  --gray-50: #fafafa;
  --gray-100: #f5f5f5;
  --gray-200: #e5e5e5;
  --gray-300: #d4d4d4;
  --gray-400: #a3a3a3;
  --gray-500: #737373;
  --gray-600: #525252;
  --gray-700: #404040;
  --gray-800: #262626;
  --gray-900: #171717;
  --pure-white: #ffffff;
  --link-blue: #0070f3;
  --link-blue-hover: #0051a8;
  --shadow-card: 0 0 0 1px rgba(0, 0, 0, 0.03), 0 2px 8px rgba(0, 0, 0, 0.04);
  --shadow-border: rgba(0, 0, 0, 0.08);
}

.path-input {
  :deep(.el-input__wrapper) {
    cursor: pointer;
    background-color: var(--pure-white);
    border: 1px solid var(--shadow-border);
    border-radius: 6px;
    box-shadow: none;
    transition: all 0.2s ease;
    
    &:hover {
      border-color: var(--gray-400);
    }
    
    &.is-focus {
      border-color: var(--link-blue);
      box-shadow: 0 0 0 3px rgba(0, 112, 243, 0.1);
    }
  }
  
  :deep(.el-input__inner) {
    color: var(--gray-900);
    font-size: 14px;
    
    &::placeholder {
      color: var(--gray-500);
    }
  }
}

.multi-path-display {
  display: flex;
  align-items: center;
  gap: 12px;
  min-height: 40px;
  padding: 8px 12px;
  background: var(--pure-white);
  border: 1px solid var(--gray-100);
  border-radius: var(--radius-sm);
  cursor: pointer;
  transition: all 0.2s ease;

  &:hover {
    border-color: var(--gray-300);
  }

  .placeholder {
    flex: 1;
    color: var(--gray-500);
    font-size: 14px;
  }

  .selected-tags {
    flex: 1;
    display: flex;
    flex-wrap: wrap;
    gap: 8px;
  }

  .browse-btn {
    padding: 6px 10px;
    height: auto;
  }
}

.dir-browser {
  .dir-breadcrumb {
    display: flex;
    align-items: center;
    justify-content: space-between;
    padding: 12px 16px;
    background: var(--gray-50);
    border-radius: 8px;
    margin-bottom: 16px;
    border: 1px solid var(--shadow-border);
    box-shadow: var(--shadow-card);
  }

  .add-current-dir {
    margin-bottom: 16px;
    padding: 0 4px;
  }

  .dir-list {
    min-height: 200px;
    max-height: 300px;
    overflow-y: auto;
    background: var(--pure-white);
    border: 1px solid var(--shadow-border);
    border-radius: 8px;
    box-shadow: var(--shadow-card);
  }

  .dir-item {
    display: flex;
    align-items: center;
    gap: 12px;
    padding: 12px 16px;
    cursor: pointer;
    transition: all 0.15s ease;
    border-bottom: 1px solid var(--gray-100);

    &:hover {
      background: var(--gray-50);
    }

    &.selected {
      background: rgba(0, 112, 243, 0.06);
      border-left: 3px solid var(--link-blue);
    }

    &.multi-selected {
      background: rgba(34, 197, 94, 0.06);
      border-left: 3px solid #22c55e;
    }

    &.go-back {
      color: var(--gray-600);
      background: #fffbeb;

      &:hover {
        background: #fef3c7;
      }
    }

    .dir-icon {
      color: #f59e0b;
      flex-shrink: 0;
    }

    .dir-name {
      flex: 1;
      overflow: hidden;
      text-overflow: ellipsis;
      white-space: nowrap;
      color: var(--gray-900);
      font-size: 14px;
    }

    .check-icon {
      color: #22c55e;
      flex-shrink: 0;
    }
  }

  .selected-area {
    margin-top: 16px;
    padding: 16px;
    background: var(--gray-50);
    border-radius: 8px;
    border: 1px solid var(--shadow-border);
    box-shadow: var(--shadow-card);

    .selected-header {
      display: flex;
      justify-content: space-between;
      align-items: center;
      margin-bottom: 12px;
      font-weight: 500;
      color: var(--gray-700);
      font-size: 14px;

      .el-link {
        font-size: 13px;
      }
    }

    .selected-tags-dialog {
      display: flex;
      flex-wrap: wrap;
      gap: 8px;
    }

    .no-selection {
      color: var(--gray-500);
      font-size: 13px;
      text-align: center;
      padding: 12px 0;
    }
  }

  .selected-path {
    margin-top: 16px;
    padding: 12px 16px;
    background: rgba(0, 112, 243, 0.06);
    border-radius: 8px;
    font-size: 13px;
    color: var(--link-blue);
    font-weight: 500;
    border: 1px solid rgba(0, 112, 243, 0.12);
  }
}

// Vercel Button Styles
.vercel-button-primary {
  background-color: var(--link-blue) !important;
  border-color: var(--link-blue) !important;
  color: white !important;
  font-weight: 500 !important;
  border-radius: 6px !important;
  padding: 8px 16px !important;
  transition: all 0.2s ease !important;
  
  &:hover:not(:disabled) {
    background-color: var(--link-blue-hover) !important;
    border-color: var(--link-blue-hover) !important;
    transform: translateY(-1px);
  }
  
  &:disabled {
    opacity: 0.5;
    cursor: not-allowed;
  }
}

.vercel-button-secondary {
  background-color: var(--pure-white) !important;
  border-color: var(--shadow-border) !important;
  color: var(--gray-700) !important;
  font-weight: 500 !important;
  border-radius: 6px !important;
  transition: all 0.2s ease !important;
  
  &:hover {
    border-color: var(--gray-400) !important;
    color: var(--gray-900) !important;
    background-color: var(--gray-50) !important;
  }
}

.vercel-button-ghost {
  background-color: transparent !important;
  border-color: transparent !important;
  color: var(--gray-600) !important;
  
  &:hover {
    background-color: var(--gray-100) !important;
    color: var(--gray-900) !important;
  }
}

// Vercel Tag Styles
.vercel-tag {
  border-radius: 6px !important;
  font-weight: 500 !important;
  
  &.el-tag--primary {
    background-color: rgba(0, 112, 243, 0.08) !important;
    border-color: rgba(0, 112, 243, 0.2) !important;
    color: var(--link-blue) !important;
  }
}

// Vercel Link Styles
.vercel-link {
  color: var(--link-blue) !important;
  
  &:hover {
    color: var(--link-blue-hover) !important;
  }
}

.vercel-link-danger {
  color: #ef4444 !important;
  
  &:hover {
    color: #dc2626 !important;
  }
}
</style>

<style lang="scss">
// Global Dialog Styles
.vercel-dialog {
  .el-dialog {
    border-radius: 12px;
    box-shadow: 0 25px 50px -12px rgba(0, 0, 0, 0.15);
    
    .el-dialog__header {
      padding: 20px 24px;
      border-bottom: 1px solid var(--shadow-border);
      margin-right: 0;
      
      .el-dialog__title {
        font-size: 16px;
        font-weight: 600;
        color: var(--gray-900);
      }
    }
    
    .el-dialog__body {
      padding: 20px 24px;
    }
    
    .el-dialog__footer {
      padding: 16px 24px;
      border-top: 1px solid var(--shadow-border);
    }
  }
}
</style>
