<template>
  <GDialog
    v-model="dialogVisible"
    title="移动到"
    width="520px"
    fullscreen-on-mobile
    @close="handleClose"
  >
    <div class="flex flex-col h-[60vh] md:h-[480px] bg-white -m-5 max-[768px]:-m-4 max-[768px]:h-full">
      <!-- 目标位置 -->
      <div class="px-5 py-4 bg-gradient-to-b from-gray-50 to-white shadow-[0_1px_0_0_rgba(0,0,0,0.08)]">
        <div class="flex items-center gap-2 text-sm text-gray-500 font-medium mb-2">
          <MapPin :size="15" class="text-link" />
          <span>目标位置</span>
          <div class="flex-1"></div>
          <div class="flex rounded shadow-border-light overflow-hidden bg-white">
            <button
              type="button"
              class="flex items-center justify-center w-8 h-8 transition-colors max-[768px]:min-w-11 max-[768px]:min-h-11"
              :class="moveViewMode === 'list' ? 'bg-gray-900 text-white' : 'text-gray-600 hover:bg-gray-50'"
              title="列表视图"
              aria-label="列表视图"
              @click="moveViewMode = 'list'"
            >
              <List :size="14" />
            </button>
            <button
              type="button"
              class="flex items-center justify-center w-8 h-8 transition-colors max-[768px]:min-w-11 max-[768px]:min-h-11"
              :class="moveViewMode === 'grid' ? 'bg-gray-900 text-white' : 'text-gray-600 hover:bg-gray-50'"
              title="网格视图"
              aria-label="网格视图"
              @click="moveViewMode = 'grid'"
            >
              <LayoutGrid :size="14" />
            </button>
          </div>
        </div>
        <div class="bg-white rounded-md shadow-border px-3 py-2">
          <div class="flex items-center flex-wrap text-[15px]">
            <template v-for="(item, index) in movePathSegments" :key="index">
              <ChevronRight v-if="index > 0" :size="14" class="text-gray-400 mx-1 shrink-0" />
              <span
                class="font-medium transition-colors"
                :class="index === movePathSegments.length - 1
                  ? 'text-gray-900 font-semibold pointer-events-none'
                  : 'text-gray-600 cursor-pointer hover:text-link hover:underline'"
                @click="moveNavigateToIndex(index)"
              >
                {{ item.name }}
              </span>
            </template>
          </div>
        </div>
      </div>

      <!-- 文件夹列表 -->
      <div class="relative flex-1 overflow-y-auto px-5 py-4 bg-white">
        <div v-if="moveLoading" class="absolute inset-0 z-10 flex items-center justify-center bg-white/70">
          <GSpin text="加载中..." />
        </div>
        <div v-if="moveFolders.length === 0" class="h-full flex items-center justify-center">
          <GEmpty description="没有子文件夹" />
        </div>
        <template v-else>
          <div v-if="moveViewMode === 'list'" class="flex flex-col">
            <div
              v-for="folder in moveFolders"
              :key="folder.id"
              class="group flex items-center px-3 py-3 rounded-md cursor-pointer transition-colors hover:bg-gray-50 max-[768px]:min-h-11"
              aria-label="进入子目录"
              @click="moveEnterFolder(folder)"
            >
              <Folder :size="18" class="text-link mr-3 shrink-0" />
              <span class="flex-1 text-[15px] text-gray-900 truncate" :title="folder.name">{{ folder.name }}</span>
              <ChevronRight :size="14" class="text-gray-400 opacity-0 transition-all group-hover:opacity-100 group-hover:text-link max-md:opacity-100 max-[768px]:opacity-100" />
            </div>
          </div>
          <div v-else class="grid grid-cols-[repeat(auto-fill,minmax(100px,1fr))] max-md:grid-cols-[repeat(auto-fill,minmax(80px,1fr))] gap-3 max-md:gap-2">
            <div
              v-for="folder in moveFolders"
              :key="folder.id"
              class="flex flex-col items-center px-2 py-4 max-md:py-3 rounded-md cursor-pointer bg-white shadow-card transition-all hover:bg-gray-50 hover:shadow-elevated hover:-translate-y-0.5"
              @click="moveEnterFolder(folder)"
            >
              <div class="w-12 h-12 max-md:w-10 max-md:h-10 bg-info-light rounded-md flex items-center justify-center mb-2">
                <Folder :size="24" class="text-link max-md:w-5 max-md:h-5" />
              </div>
              <span class="w-full text-center text-[13px] max-md:text-xs text-gray-900 truncate" :title="folder.name">{{ folder.name }}</span>
            </div>
          </div>
        </template>
      </div>
    </div>
    <template #footer>
      <GButton @click="handleCancel">取消</GButton>
      <GButton type="primary" :loading="moving" @click="handleConfirm">移动到此处</GButton>
    </template>
  </GDialog>
</template>

<script setup>
import { ref, watch } from 'vue'
import { Folder, MapPin, ChevronRight, List, LayoutGrid } from 'lucide-vue-next'
import { toast } from '@/utils/toast'
import { GButton, GDialog, GEmpty, GSpin } from '@/components/ui'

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
    toast.error('加载文件夹失败: ' + (e.message || '未知错误'))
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
    toast.error('移动失败: ' + (e.message || '未知错误'))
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
