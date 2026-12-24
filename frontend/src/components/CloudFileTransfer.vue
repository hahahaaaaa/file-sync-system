<template>
  <div class="cloud-file-transfer">
    <div class="flex items-center justify-between px-4 py-3 bg-gray-50 rounded-md mb-3">
      <div class="flex items-center gap-2 font-semibold text-gray-900">
        <Upload :size="16" class="text-link" />
        <span>{{ title }}</span>
      </div>
      <div class="flex items-center gap-2">
        <GButton type="primary" size="small" icon="Upload" @click="showUploadDialog" :disabled="!canUpload">
          上传文件
        </GButton>
        <GButton size="small" icon="Download" @click="showDownloadDialog" :disabled="!hasSelection">
          下载选中
        </GButton>
      </div>
    </div>

    <div v-if="transferring" class="p-4 bg-gray-50 rounded-md mb-3">
      <GProgress :percentage="transferProgress" :status="transferStatus" />
      <div class="flex justify-between mt-2 text-xs text-gray-500">
        <span class="truncate mr-2">{{ transferFileName }}</span>
        <span class="shrink-0 font-mono">{{ formatBytes(transferredBytes) }} / {{ formatBytes(totalBytes) }}</span>
      </div>
    </div>

    <GDialog v-model="uploadDialogVisible" title="上传文件" width="480px">
      <div
        class="flex flex-col items-center justify-center rounded-md border border-dashed px-4 py-8 cursor-pointer transition-colors"
        :class="isDragOver ? 'border-link bg-info-light' : 'border-gray-200 hover:border-gray-400'"
        @click="triggerFileSelect"
        @dragover.prevent="isDragOver = true"
        @dragleave.prevent="isDragOver = false"
        @drop.prevent="onDrop"
      >
        <UploadCloud :size="40" :stroke-width="1.5" class="text-gray-400" />
        <p class="mt-3 text-sm text-gray-600">
          <span class="desktop-only-hint">拖拽文件到此处或 </span><span class="text-link">点击选择</span>
        </p>
        <p class="mt-1 text-xs text-gray-400">最多上传10个文件，单个文件不超过2GB</p>
      </div>
      <input ref="fileInputRef" type="file" multiple class="hidden" @change="onFileInputChange" />

      <ul v-if="uploadFileList.length" class="mt-3 max-h-[180px] overflow-y-auto rounded-md shadow-border-light">
        <li
          v-for="(file, index) in uploadFileList"
          :key="file.uid"
          class="flex items-center gap-2 px-3 py-2 text-sm text-gray-900 shadow-[0_-1px_0_0_rgba(0,0,0,0.06)] first:shadow-none"
        >
          <FileIcon :size="14" class="shrink-0 text-gray-400" />
          <span class="flex-1 truncate" :title="file.name">{{ file.name }}</span>
          <span class="shrink-0 text-xs text-gray-400 font-mono">{{ formatBytes(file.size) }}</span>
          <button
            type="button"
            class="shrink-0 flex items-center justify-center w-5 h-5 rounded text-gray-400 hover:text-gray-900 hover:bg-gray-50 transition-colors"
            @click="removeUploadFile(index)"
          >
            <X :size="12" />
          </button>
        </li>
      </ul>

      <template #footer>
        <GButton @click="uploadDialogVisible = false">取消</GButton>
        <GButton type="primary" @click="startUpload" :loading="uploading">
          开始上传
        </GButton>
      </template>
    </GDialog>

    <GDialog v-model="downloadDialogVisible" title="下载文件" width="480px">
      <div class="space-y-4">
        <div>
          <label class="g-label">保存路径</label>
          <GInput v-model="downloadPath" placeholder="请输入本地保存路径" />
        </div>
        <div>
          <label class="g-label">选中文件</label>
          <div class="max-h-[150px] overflow-y-auto p-2 bg-gray-50 rounded flex flex-wrap gap-1">
            <GTag v-for="file in selectedFiles" :key="file.id || file.name" type="info">
              {{ file.name }}
            </GTag>
          </div>
        </div>
      </div>
      <template #footer>
        <GButton @click="downloadDialogVisible = false">取消</GButton>
        <GButton type="primary" @click="startDownload" :loading="downloading">
          开始下载
        </GButton>
      </template>
    </GDialog>
  </div>
</template>

<script setup>
import { ref, computed } from 'vue'
import { toast } from '@/utils/toast'
import { Upload, Download, UploadCloud, X, File as FileIcon } from 'lucide-vue-next'
import { GButton, GDialog, GInput, GProgress, GTag } from '@/components/ui'
import { filesApi } from '@/api/files'

const props = defineProps({
  title: {
    type: String,
    default: '文件传输'
  },
  storageType: {
    type: String,
    required: true
  },
  accountId: {
    type: [String, Number],
    required: true
  },
  currentPath: {
    type: String,
    default: '/'
  },
  selectedFiles: {
    type: Array,
    default: () => []
  },
  canUpload: {
    type: Boolean,
    default: true
  }
})

const emit = defineEmits(['upload-complete', 'download-complete', 'progress'])

const uploadDialogVisible = ref(false)
const downloadDialogVisible = ref(false)
const uploadFileList = ref([])
const fileInputRef = ref(null)
const isDragOver = ref(false)
const uploading = ref(false)
const downloading = ref(false)
const transferring = ref(false)
const transferProgress = ref(0)
const transferStatus = ref('')
const transferFileName = ref('')
const transferredBytes = ref(0)
const totalBytes = ref(0)
const downloadPath = ref('')

const hasSelection = computed(() => props.selectedFiles.length > 0)

const showUploadDialog = () => {
  uploadFileList.value = []
  uploadDialogVisible.value = true
}

const showDownloadDialog = () => {
  if (!hasSelection.value) {
    toast.warning('请先选择要下载的文件')
    return
  }
  downloadDialogVisible.value = true
}

const triggerFileSelect = () => {
  fileInputRef.value?.click()
}

const addFiles = (files) => {
  const next = [...uploadFileList.value]
  for (const f of files) {
    if (next.length >= 10) {
      toast.warning('最多上传10个文件')
      break
    }
    next.push({ name: f.name, size: f.size, raw: f, uid: `${Date.now()}-${Math.random()}` })
  }
  uploadFileList.value = next
  if (fileInputRef.value) fileInputRef.value.value = ''
}

const onFileInputChange = (event) => {
  addFiles(Array.from(event.target.files || []))
}

const onDrop = (event) => {
  isDragOver.value = false
  addFiles(Array.from(event.dataTransfer?.files || []))
}

const removeUploadFile = (index) => {
  uploadFileList.value.splice(index, 1)
}

const startUpload = async () => {
  if (uploadFileList.value.length === 0) {
    toast.warning('请选择要上传的文件')
    return
  }

  uploading.value = true
  transferring.value = true
  transferProgress.value = 0
  transferStatus.value = ''

  try {
    for (let i = 0; i < uploadFileList.value.length; i++) {
      const file = uploadFileList.value[i]
      transferFileName.value = file.name
      transferredBytes.value = 0
      totalBytes.value = file.size

      const formData = new FormData()
      formData.append('file', file.raw)
      formData.append('path', props.currentPath)
      formData.append('accountId', props.accountId)

      const res = await filesApi.upload(props.storageType, formData, {
        onUploadProgress: (progressEvent) => {
          transferredBytes.value = progressEvent.loaded
          totalBytes.value = progressEvent.total
          transferProgress.value = Math.round((progressEvent.loaded / progressEvent.total) * 100)
          emit('progress', {
            loaded: progressEvent.loaded,
            total: progressEvent.total,
            percentage: transferProgress.value
          })
        }
      })

      if (res.success) {
        transferProgress.value = 100
        transferStatus.value = 'success'
      } else {
        throw new Error(res.message || '上传失败')
      }
    }

    toast.success('上传完成')
    uploadDialogVisible.value = false
    emit('upload-complete')
  } catch (error) {
    transferStatus.value = 'exception'
    toast.error(error.message || '上传失败')
  } finally {
    uploading.value = false
    transferring.value = false
    uploadFileList.value = []
  }
}

const startDownload = async () => {
  if (!downloadPath.value.trim()) {
    toast.warning('请输入保存路径')
    return
  }

  downloading.value = true
  transferring.value = true
  transferProgress.value = 0
  transferStatus.value = ''

  try {
    for (let i = 0; i < props.selectedFiles.length; i++) {
      const file = props.selectedFiles[i]
      transferFileName.value = file.name
      transferProgress.value = Math.round((i / props.selectedFiles.length) * 100)

      const res = await filesApi.download(
        props.storageType,
        file.id || file.path,
        downloadPath.value,
        { accountId: props.accountId }
      )

      if (!res.success) {
        throw new Error(res.message || '下载失败')
      }
    }

    transferProgress.value = 100
    transferStatus.value = 'success'
    toast.success('下载完成')
    downloadDialogVisible.value = false
    emit('download-complete')
  } catch (error) {
    transferStatus.value = 'exception'
    toast.error(error.message || '下载失败')
  } finally {
    downloading.value = false
    transferring.value = false
  }
}

const formatBytes = (bytes) => {
  const b = Number(bytes || 0)
  if (!b) return '0 B'
  const units = ['B', 'KB', 'MB', 'GB', 'TB']
  let v = b
  let i = 0
  while (v >= 1024 && i < units.length - 1) {
    v /= 1024
    i++
  }
  return `${v.toFixed(i === 0 ? 0 : 2)} ${units[i]}`
}

defineExpose({
  showUploadDialog,
  showDownloadDialog
})
</script>
