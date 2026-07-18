<template>
  <div class="cloud-file-transfer">
    <div class="transfer-header">
      <div class="transfer-title">
        <el-icon><Upload /></el-icon>
        <span>{{ title }}</span>
      </div>
      <div class="transfer-actions">
        <el-button type="primary" size="small" @click="showUploadDialog" :disabled="!canUpload">
          <el-icon><Upload /></el-icon>
          上传文件
        </el-button>
        <el-button size="small" @click="showDownloadDialog" :disabled="!hasSelection">
          <el-icon><Download /></el-icon>
          下载选中
        </el-button>
      </div>
    </div>

    <div class="transfer-progress" v-if="transferring">
      <el-progress 
        :percentage="transferProgress" 
        :status="transferStatus"
        :stroke-width="8"
      />
      <div class="transfer-info">
        <span>{{ transferFileName }}</span>
        <span>{{ formatBytes(transferredBytes) }} / {{ formatBytes(totalBytes) }}</span>
      </div>
    </div>

    <el-dialog
      v-model="uploadDialogVisible"
      title="上传文件"
      width="500px"
      class="modern-dialog"
    >
      <el-upload
        ref="uploadRef"
        :auto-upload="false"
        :on-change="handleFileChange"
        :file-list="uploadFileList"
        :limit="10"
        :multiple="true"
        drag
      >
        <el-icon class="el-icon--upload"><UploadFilled /></el-icon>
        <div class="el-upload__text">
          拖拽文件到此处或 <em>点击选择</em>
        </div>
        <template #tip>
          <div class="el-upload__tip">
            最多上传10个文件，单个文件不超过2GB
          </div>
        </template>
      </el-upload>
      <template #footer>
        <el-button @click="uploadDialogVisible = false">取消</el-button>
        <el-button type="primary" @click="startUpload" :loading="uploading">
          开始上传
        </el-button>
      </template>
    </el-dialog>

    <el-dialog
      v-model="downloadDialogVisible"
      title="下载文件"
      width="500px"
      class="modern-dialog"
    >
      <el-form label-width="100px">
        <el-form-item label="保存路径">
          <el-input v-model="downloadPath" placeholder="请输入本地保存路径">
            <template #prefix>
              <el-icon><Folder /></el-icon>
            </template>
          </el-input>
        </el-form-item>
        <el-form-item label="选中文件">
          <div class="selected-files">
            <el-tag v-for="file in selectedFiles" :key="file.id || file.name" size="small" style="margin: 2px;">
              {{ file.name }}
            </el-tag>
          </div>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="downloadDialogVisible = false">取消</el-button>
        <el-button type="primary" @click="startDownload" :loading="downloading">
          开始下载
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { ref, computed, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { Upload, Download, UploadFilled, Folder } from '@element-plus/icons-vue'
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
const uploadRef = ref(null)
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
    ElMessage.warning('请先选择要下载的文件')
    return
  }
  downloadDialogVisible.value = true
}

const handleFileChange = (file, fileList) => {
  uploadFileList.value = fileList
}

const startUpload = async () => {
  if (uploadFileList.value.length === 0) {
    ElMessage.warning('请选择要上传的文件')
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

    ElMessage.success('上传完成')
    uploadDialogVisible.value = false
    emit('upload-complete')
  } catch (error) {
    transferStatus.value = 'exception'
    ElMessage.error(error.message || '上传失败')
  } finally {
    uploading.value = false
    transferring.value = false
    uploadFileList.value = []
  }
}

const startDownload = async () => {
  if (!downloadPath.value.trim()) {
    ElMessage.warning('请输入保存路径')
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
    ElMessage.success('下载完成')
    downloadDialogVisible.value = false
    emit('download-complete')
  } catch (error) {
    transferStatus.value = 'exception'
    ElMessage.error(error.message || '下载失败')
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

<style lang="scss" scoped>
.cloud-file-transfer {
  .transfer-header {
    display: flex;
    justify-content: space-between;
    align-items: center;
    padding: 12px 16px;
    background: rgba(37, 99, 235, 0.03);
    border-radius: 8px;
    margin-bottom: 12px;

    .transfer-title {
      display: flex;
      align-items: center;
      gap: 8px;
      font-weight: 600;
      color: var(--color-text-primary);

      .el-icon {
        color: var(--color-primary);
      }
    }

    .transfer-actions {
      display: flex;
      gap: 8px;
    }
  }

  .transfer-progress {
    padding: 16px;
    background: #f9fafb;
    border-radius: 8px;
    margin-bottom: 12px;

    .transfer-info {
      display: flex;
      justify-content: space-between;
      margin-top: 8px;
      font-size: 12px;
      color: var(--color-text-secondary);
    }
  }

  .selected-files {
    max-height: 150px;
    overflow-y: auto;
    padding: 8px;
    background: #f9fafb;
    border-radius: 4px;
  }
}

.modern-dialog {
  :deep(.el-upload-dragger) {
    border-radius: 8px;
  }
}
</style>
