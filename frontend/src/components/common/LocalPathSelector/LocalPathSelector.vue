<template>
  <div class="w-full">
    <!-- 只读输入框：点击打开目录浏览器 -->
    <div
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
            <template v-for="(item, index) in dirPath" :key="item.path">
              <span class="text-gray-300">/</span>
              <button
                type="button"
                class="max-w-[160px] truncate text-gray-500 hover:text-gray-900 transition-colors cursor-pointer max-md:max-w-none max-md:whitespace-normal max-md:break-all"
                @click="navigateToDir(item, index)"
              >
                {{ item.name }}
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

        <!-- 目录列表 -->
        <div class="relative min-h-[300px] max-h-[400px] overflow-y-auto bg-white rounded-md shadow-border-light">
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
            :key="dir.path"
            class="flex items-center gap-3 px-4 py-3 cursor-pointer border-b border-l-2 border-gray-100 border-l-transparent transition-colors hover:bg-gray-50"
            :class="{ 'bg-info-light border-l-link hover:bg-info-light': selectedId === dir.path }"
            @click="selectDir(dir)"
            @dblclick="enterDir(dir)"
          >
            <LucideIcon name="FolderOpen" :size="18" class="shrink-0 text-warning" />
            <span class="flex-1 truncate text-sm text-gray-900">{{ dir.name }}</span>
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

        <!-- 已选路径 -->
        <div
          v-if="selectedPath"
          class="mt-4 px-4 py-3 rounded-md bg-info-light text-[13px] font-medium text-link"
        >
          {{ selectedLabel }}: {{ selectedPath }}
        </div>
      </div>

      <template #footer>
        <GButton @click="dialogVisible = false">{{ cancelText }}</GButton>
        <GButton
          type="primary"
          :disabled="!selectedId"
          @click="confirmSelection"
        >
          {{ confirmText }}
        </GButton>
      </template>
    </GDialog>
  </div>
</template>

<script setup>
import { ref, computed } from 'vue'
import LucideIcon from '@/components/LucideIcon'
import { GButton, GDialog, GEmpty, GSpin } from '@/components/ui'
import { useIsMobile } from '@/composables/useIsMobile'
import { fileApi } from '@/api/files'
import { stripWindowsVerbatimPrefix } from '@/utils/path'

const props = defineProps({
  modelValue: {
    type: String,
    default: ''
  },
  placeholder: {
    type: String,
    default: '点击选择本地路径'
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
    default: '选择本地目录'
  }
})

const emit = defineEmits(['update:modelValue', 'change'])

const dialogVisible = ref(false)
const loading = ref(false)
const directories = ref([])
const dirPath = ref([])
const selectedId = ref('')
const selectedPath = ref('')
const currentPath = ref('')
const isMobile = useIsMobile()

const canGoBack = computed(() => {
  return currentPath.value !== '' && currentPath.value !== 'root'
})

const openBrowser = () => {
  dialogVisible.value = true
  selectedId.value = ''
  selectedPath.value = ''
  dirPath.value = []
  currentPath.value = ''
  loadDirectories('')
}

const navigateToRoot = () => {
  dirPath.value = []
  currentPath.value = ''
  loadDirectories('')
}

const navigateToDir = (item, index) => {
  dirPath.value = dirPath.value.slice(0, index + 1)
  currentPath.value = item.path
  loadDirectories(item.path)
}

const goBack = () => {
  if (dirPath.value.length > 0) {
    dirPath.value.pop()
    if (dirPath.value.length > 0) {
      currentPath.value = dirPath.value[dirPath.value.length - 1].path
    } else {
      currentPath.value = ''
    }
    loadDirectories(currentPath.value)
  }
}

const selectDir = (dir) => {
  selectedId.value = stripWindowsVerbatimPrefix(dir.path)
  selectedPath.value = stripWindowsVerbatimPrefix(dir.path)
}

const enterDir = (dir) => {
  const path = stripWindowsVerbatimPrefix(dir.path)
  dirPath.value.push({ path, name: dir.name })
  currentPath.value = path
  selectedId.value = ''
  selectedPath.value = ''
  loadDirectories(path)
}

const refresh = () => {
  loadDirectories(currentPath.value)
}

const confirmSelection = () => {
  emit('update:modelValue', selectedPath.value)
  emit('change', selectedPath.value)
  dialogVisible.value = false
}

const loadDirectories = async (path) => {
  loading.value = true
  directories.value = []

  try {
    const res = await fileApi.local.list({ path: path || 'root' })
    if (res.success) {
      // 兼容后端返回的分页结构 { total, data: [] }
      const list = Array.isArray(res.data) ? res.data : (res.data?.data || [])
      // 仅展示文件夹
      directories.value = list.filter(item => item.isDir).map(item => ({
        path: stripWindowsVerbatimPrefix(item.path),
        name: item.name
      }))
    } else {
      console.error('获取本地目录失败', res.message)
    }
  } catch (error) {
    console.error('获取本地目录失败', error)
  } finally {
    loading.value = false
  }
}
</script>
