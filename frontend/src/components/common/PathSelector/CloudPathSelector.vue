<template>
  <div class="w-full">
    <!-- 单选模式：显示输入框 -->
    <div
      v-if="!multiple"
      class="flex items-center w-full h-9 pl-3 pr-1 bg-white rounded shadow-border-light cursor-pointer transition-shadow duration-150 hover:shadow-border"
      @click="openBrowser"
    >
      <span
        class="flex-1 truncate text-sm"
        :class="modelValue ? 'text-gray-900' : 'text-gray-400'"
      >
        {{ modelValue || placeholder }}
      </span>
      <GButton size="small" icon="FolderOpen" aria-label="浏览" @click.stop="openBrowser" />
    </div>

    <!-- 多选模式：显示标签列表 -->
    <div
      v-else
      class="flex items-center gap-3 w-full min-h-[40px] px-3 py-2 bg-white rounded shadow-border-light cursor-pointer transition-shadow duration-150 hover:shadow-border"
      @click="openBrowser"
    >
      <div v-if="selectedPaths.length === 0" class="flex-1 text-sm text-gray-400">
        {{ placeholder }}
      </div>
      <div v-else class="flex-1 flex flex-wrap gap-2">
        <GTag
          v-for="(path, index) in selectedPaths"
          :key="index"
          type="blue"
        >
          {{ getDisplayName(path) }}
          <button
            type="button"
            class="inline-flex items-center justify-center w-4 h-4 -mr-0.5 rounded-pill hover:bg-badge-blue-text/10 transition-colors cursor-pointer"
            aria-label="移除"
            @click.stop="removeCommittedPath(index)"
          >
            <LucideIcon name="X" :size="12" />
          </button>
        </GTag>
      </div>
      <GButton size="small" icon="FolderOpen" aria-label="浏览" @click.stop="openBrowser" />
    </div>

    <GDialog v-model="dialogVisible" :title="dialogTitle" width="600px">
      <div>
        <!-- 面包屑 + 刷新 -->
        <div class="flex items-center justify-between gap-2 px-4 py-3 mb-4 bg-gray-50 rounded-md shadow-border-light">
          <div class="flex items-center flex-wrap gap-1 min-w-0 text-sm">
            <button
              type="button"
              class="inline-flex items-center gap-1 text-gray-500 hover:text-gray-900 transition-colors cursor-pointer"
              @click="navigateToRoot"
            >
              <LucideIcon name="Home" :size="14" />
              {{ rootLabel }}
            </button>
            <template v-for="(item, index) in dirPath" :key="item.id || item.path">
              <span class="text-gray-300">/</span>
              <button
                type="button"
                class="max-w-[160px] truncate text-gray-500 hover:text-gray-900 transition-colors cursor-pointer max-md:max-w-none max-md:whitespace-normal max-md:break-all"
                @click="navigateToDir(item, index)"
              >
                {{ item.name || item.path }}
              </button>
            </template>
          </div>
          <GButton
            type="text"
            size="small"
            icon="RefreshCw"
            :loading="loading"
            aria-label="刷新"
            @click="refresh"
          />
        </div>

        <!-- 多选模式：添加当前目录到选择 -->
        <div v-if="multiple && canSelectCurrent" class="mb-4 px-1">
          <GButton
            type="primary"
            size="small"
            icon="Plus"
            :disabled="isCurrentDirSelected"
            @click="addCurrentDir"
          >
            {{ isCurrentDirSelected ? '已添加当前目录' : '添加当前目录到选择' }}
          </GButton>
        </div>

        <!-- 目录列表 -->
        <div class="relative min-h-[200px] max-h-[300px] overflow-y-auto bg-white rounded-md shadow-border-light">
          <div
            v-if="loading"
            class="absolute inset-0 z-10 flex items-center justify-center bg-white/70"
          >
            <GSpin />
          </div>
          <div
            v-if="canGoBack"
            class="flex items-center gap-3 px-4 py-3 cursor-pointer border-b border-gray-100 bg-warning-light/60 hover:bg-warning-light text-gray-600 transition-colors"
            @click="goBack"
          >
            <LucideIcon name="ArrowLeft" :size="16" />
            <span class="text-sm">{{ backLabel }}</span>
          </div>
          <div
            v-for="dir in directories"
            :key="dir.fid || dir.path"
            class="flex items-center gap-3 px-4 py-3 cursor-pointer border-b border-l-2 border-gray-100 border-l-transparent transition-colors hover:bg-gray-50"
            :class="{
              'bg-info-light border-l-link hover:bg-info-light': !multiple && selectedId === (dir.fid || dir.path),
              'bg-success-light border-l-success hover:bg-success-light': multiple && isSelected(dir)
            }"
            @click="selectDir(dir)"
            @dblclick="enterDir(dir)"
          >
            <LucideIcon name="FolderOpen" :size="18" class="shrink-0 text-warning" />
            <span class="flex-1 truncate text-sm text-gray-900">{{ dir.fn || dir.name || dir.path }}</span>
            <!-- 多选模式：显示勾选图标 -->
            <LucideIcon
              v-if="multiple && isSelected(dir)"
              name="Check"
              :size="16"
              class="shrink-0 text-success"
            />
            <GButton
              v-if="isMobile"
              type="text"
              size="small"
              class="ml-auto"
              @click.stop="enterDir(dir)"
            >
              {{ enterLabel }}
            </GButton>
          </div>
          <GEmpty
            v-if="directories.length === 0 && !loading"
            :description="emptyText"
          />
        </div>

        <!-- 多选模式：显示已选择的目录 -->
        <div v-if="multiple" class="mt-4 p-4 bg-gray-50 rounded-md shadow-border-light">
          <div class="flex items-center justify-between mb-3 text-sm font-medium text-gray-700">
            <span>{{ selectedLabel }} ({{ selectedPaths.length }})</span>
            <button
              v-if="selectedPaths.length > 0"
              type="button"
              class="text-[13px] text-danger-text hover:text-ship transition-colors cursor-pointer"
              @click="clearSelection"
            >
              清空
            </button>
          </div>
          <div v-if="selectedPaths.length > 0" class="flex flex-wrap gap-2">
            <GTag
              v-for="(path, index) in selectedPaths"
              :key="index"
              type="blue"
            >
              {{ getDisplayName(path) }}
              <button
                type="button"
                class="inline-flex items-center justify-center w-4 h-4 -mr-0.5 rounded-pill hover:bg-badge-blue-text/10 transition-colors cursor-pointer"
                aria-label="移除"
                @click="removePath(index)"
              >
                <LucideIcon name="X" :size="12" />
              </button>
            </GTag>
          </div>
          <div v-else class="py-3 text-center text-[13px] text-gray-400">请点击目录添加到选择，或使用"添加当前目录"按钮</div>
        </div>
        <div
          v-else-if="selectedPath"
          class="mt-4 px-4 py-3 rounded-md bg-info-light text-[13px] font-medium text-link"
        >
          {{ selectedLabel }}: {{ selectedPath }}
        </div>
      </div>

      <template #footer>
        <GButton @click="dialogVisible = false">{{ cancelText }}</GButton>
        <GButton
          v-if="!multiple"
          type="primary"
          :disabled="!selectedId"
          @click="confirmSelection"
        >
          {{ confirmText }}
        </GButton>
        <GButton
          v-else
          type="primary"
          @click="confirmMultipleSelection"
        >
          {{ confirmText }} ({{ selectedPaths.length }})
        </GButton>
      </template>
    </GDialog>
  </div>
</template>

<script setup>
import { ref, computed, watch } from 'vue'
import { toast } from '@/utils/toast'
import LucideIcon from '@/components/LucideIcon'
import { GButton, GDialog, GEmpty, GSpin, GTag } from '@/components/ui'
import { useIsMobile } from '@/composables/useIsMobile'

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
const isMobile = useIsMobile()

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
      toast.warning(`最多只能选择 ${props.max} 个目录`)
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
      toast.warning(`最多只能选择 ${props.max} 个目录`)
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
</script>
