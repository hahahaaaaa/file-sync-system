<template>
  <div class="path-selector">
    <el-input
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
              :key="item.path"
              @click="navigateToDir(item, index)"
              style="cursor: pointer"
            >
              {{ item.name }}
            </el-breadcrumb-item>
          </el-breadcrumb>
          <el-button size="small" @click="refresh" :loading="loading" class="vercel-button-ghost">
            <LucideIcon name="RefreshCw" size="14" />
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
            :key="dir.path"
            class="dir-item"
            :class="{ selected: selectedId === dir.path }"
            @click="selectDir(dir)"
            @dblclick="enterDir(dir)"
          >
            <LucideIcon name="FolderOpen" size="18" class="dir-icon" />
            <span class="dir-name">{{ dir.name }}</span>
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

        <div class="selected-path" v-if="selectedPath">
          {{ selectedLabel }}: {{ selectedPath }}
        </div>
      </div>

      <template #footer>
        <el-button @click="dialogVisible = false" class="vercel-button-secondary">{{ cancelText }}</el-button>
        <el-button
          type="primary"
          @click="confirmSelection"
          :disabled="!selectedId"
          class="vercel-button-primary"
        >
          {{ confirmText }}
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { ref, computed, onMounted } from 'vue'
import LucideIcon from '@/components/LucideIcon'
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
const isMobile = ref(false)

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

  .dir-list {
    min-height: 300px;
    max-height: 400px;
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

// Vercel Link Styles
.vercel-link {
  color: var(--link-blue) !important;
  
  &:hover {
    color: var(--link-blue-hover) !important;
  }
}

// Vercel Card Styles
.vercel-card {
  background: var(--pure-white);
  border: 1px solid var(--shadow-border);
  border-radius: 8px;
  box-shadow: var(--shadow-card);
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
