<template>
  <div class="h-[calc(100dvh-5.5rem)] max-md:min-h-[32rem] md:h-[calc(100vh-120px)] flex flex-col gap-3 md:gap-4 max-w-[1600px] mx-auto md:p-4">
    <!-- Toolbar -->
    <div class="g-card px-4 py-3 flex items-center justify-between flex-wrap gap-3 shrink-0">
      <div class="flex items-center gap-4 flex-1 min-w-[200px] max-md:w-full max-md:flex-wrap">
        <div class="flex bg-gray-50 rounded-md p-1 gap-1 shadow-border-light">
          <button
            type="button"
            class="flex items-center gap-2 px-3 py-1.5 rounded-sm text-[13px] font-medium transition-colors whitespace-nowrap"
            :class="!dualPane ? 'bg-gray-900 text-white shadow-subtle' : 'text-gray-500 hover:bg-white hover:text-gray-900'"
            @click="dualPane = false"
          >
            <LucideIcon name="FileText" :size="16" />
            <span>单栏</span>
          </button>
          <button
            type="button"
            class="flex items-center gap-2 px-3 py-1.5 rounded-sm text-[13px] font-medium transition-colors whitespace-nowrap"
            :class="dualPane ? 'bg-gray-900 text-white shadow-subtle' : 'text-gray-500 hover:bg-white hover:text-gray-900'"
            @click="dualPane = true"
          >
            <LucideIcon name="LayoutGrid" :size="16" />
            <span>双栏</span>
          </button>
        </div>

        <div v-if="!dualPane" class="flex bg-gray-50 rounded-md p-1 gap-1 shadow-border-light">
          <button
            type="button"
            class="flex items-center gap-2 px-3 py-1.5 rounded-sm text-[13px] font-medium transition-colors whitespace-nowrap"
            :class="singlePaneMode === 'local' ? 'bg-gray-900 text-white shadow-subtle' : 'text-gray-500 hover:bg-white hover:text-gray-900'"
            aria-label="本地"
            @click="singlePaneMode = 'local'"
          >
            <LucideIcon name="Server" :size="14" />
            <span class="hidden md:inline">本地</span>
          </button>
          <button
            type="button"
            class="flex items-center gap-2 px-3 py-1.5 rounded-sm text-[13px] font-medium transition-colors whitespace-nowrap"
            :class="singlePaneMode === 'cloud' ? 'bg-gray-900 text-white shadow-subtle' : 'text-gray-500 hover:bg-white hover:text-gray-900'"
            aria-label="云端"
            @click="singlePaneMode = 'cloud'"
          >
            <LucideIcon name="Cloud" :size="14" />
            <span class="hidden md:inline">云端</span>
          </button>
        </div>
      </div>

      <div v-if="dualPane || singlePaneMode === 'cloud'" class="flex items-center gap-3 flex-wrap max-md:w-full">
        <div class="w-[120px] max-md:flex-1 max-md:min-w-[120px]">
          <GSelect
            v-model="storageType"
            placeholder="存储类型"
            :options="[
              { label: '115网盘', value: '115' },
              { label: '百度网盘', value: 'baidu' },
              { label: '对象存储', value: 'oss' }
            ]"
            @change="onStorageTypeChange"
          />
        </div>
        <div class="w-[220px] max-md:flex-1 max-md:min-w-[120px]">
          <GSelect
            v-model="selectedAccount"
            placeholder="选择账号"
            :options="currentAccounts.map(acc => ({ label: (acc.name || acc.accountId) + (acc.active ? '（默认）' : ''), value: acc.id || acc.accountId }))"
            @change="onAccountChange"
          />
        </div>
        <GTag v-if="currentAccount && currentAccount.active" type="success">默认</GTag>
      </div>
    </div>

    <!-- File Panes Container -->
    <div class="flex-1 min-h-0 grid grid-cols-1 auto-rows-fr gap-4 overflow-hidden" :class="{ 'lg:grid-cols-2': dualPane }">
      <!-- Local File Pane -->
      <div
        class="g-card flex flex-col overflow-hidden relative min-h-0"
        v-if="dualPane || singlePaneMode === 'local'"
      >
        <div class="px-4 py-3 bg-gray-50 shadow-[0_1px_0_0_rgba(0,0,0,0.08)] flex items-center gap-3 shrink-0">
          <div class="w-9 h-9 max-md:w-8 max-md:h-8 rounded-md bg-gradient-to-br from-gray-900 to-gray-600 flex items-center justify-center text-white shrink-0">
            <LucideIcon name="Server" :size="20" />
          </div>
          <div class="flex-1">
            <h3 class="text-[15px] max-md:text-sm font-semibold text-gray-900 tracking-tight16 m-0">本地文件</h3>
            <span class="text-[11px] text-gray-500 uppercase tracking-wider font-medium">Local Files</span>
          </div>
          <div class="w-7 h-7 bg-white rounded-sm flex items-center justify-center text-gray-500 shadow-border">
            <LucideIcon name="HardDrive" :size="16" />
          </div>
        </div>

        <FileBrowser
          ref="localBrowser"
          mode="local"
          :clipboard="clipboard"
          @clipboard-copy="onClipboardCopy"
          @clipboard-cut="onClipboardCut"
          @paste-files="onPaste"
          @drag-drop="onDragDrop"
          class="flex-1 overflow-hidden min-h-0"
        />
      </div>

      <!-- Cloud File Pane -->
      <div
        class="g-card flex flex-col overflow-hidden relative min-h-0"
        v-if="dualPane || singlePaneMode === 'cloud'"
      >
        <div class="px-4 py-3 bg-gray-50 shadow-[0_1px_0_0_rgba(0,0,0,0.08)] flex items-center gap-3 shrink-0">
          <div class="w-9 h-9 max-md:w-8 max-md:h-8 rounded-md bg-gradient-to-br from-gray-900 to-gray-700 flex items-center justify-center text-white shrink-0">
            <LucideIcon name="Cloud" :size="20" />
          </div>
          <div class="flex-1">
            <h3 class="text-[15px] max-md:text-sm font-semibold text-gray-900 tracking-tight16 m-0">云端文件</h3>
            <span class="text-[11px] text-gray-500 uppercase tracking-wider font-medium">Cloud Storage</span>
          </div>
          <div class="w-7 h-7 bg-white rounded-sm flex items-center justify-center text-gray-500 shadow-border">
            <LucideIcon name="Link" :size="16" />
          </div>
        </div>

        <FileBrowser
          ref="cloudBrowser"
          mode="cloud"
          :custom-api="provideCloudApi()"
          :clipboard="clipboard"
          @clipboard-copy="onClipboardCopy"
          @clipboard-cut="onClipboardCut"
          @paste-files="onPaste"
          @drag-drop="onDragDrop"
          class="flex-1 overflow-hidden min-h-0"
        />
      </div>
    </div>

    <!-- Clipboard Status Bar -->
    <transition name="slide-up">
      <div
        v-if="clipboard.files.length > 0"
        class="g-card fixed z-[1000] left-4 right-4 bottom-4 max-md:bottom-[calc(16px+env(safe-area-inset-bottom))] sm:left-auto sm:right-6 min-[769px]:bottom-6 sm:min-w-[300px] px-4 py-3 flex items-center gap-3"
      >
        <div
          class="w-9 h-9 rounded-md flex items-center justify-center text-white shrink-0"
          :class="clipboard.op === 'copy' ? 'bg-gray-900' : 'bg-warning'"
        >
          <LucideIcon v-if="clipboard.op === 'copy'" name="Copy" :size="18" />
          <LucideIcon v-else name="Scissors" :size="18" />
        </div>
        <div class="flex-1">
          <span class="block font-semibold text-[13px] text-gray-900 mb-0.5">{{ clipboard.op === 'copy' ? '已复制' : '已剪切' }}</span>
          <span class="block text-xs text-gray-500">{{ clipboard.files.length }} 个文件</span>
        </div>
        <div class="flex gap-2">
          <GButton size="small" icon="Eye" @click="showClipboardPreview">预览</GButton>
          <GButton size="small" icon="X" @click="clearClipboard">清除</GButton>
        </div>
      </div>
    </transition>

    <!-- 剪贴板文件列表预览 -->
    <GDialog v-model="clipboardPreviewVisible" title="剪贴板文件列表" width="480px">
      <div class="max-h-[400px] overflow-y-auto -mx-1">
        <div
          v-for="(f, i) in clipboard.files"
          :key="i"
          class="flex items-center gap-2 px-1 py-2 shadow-[0_1px_0_0_rgba(0,0,0,0.05)]"
        >
          <LucideIcon name="FileText" :size="14" class="text-gray-400 shrink-0" />
          <span class="text-sm text-gray-600 break-all">{{ f.name }}</span>
        </div>
      </div>
      <template #footer>
        <GButton type="primary" @click="clipboardPreviewVisible = false">确定</GButton>
      </template>
    </GDialog>
  </div>
</template>

<script setup>
import { ref, onMounted, nextTick, computed } from 'vue'
import { useRouter } from 'vue-router'
import LucideIcon from '@/components/LucideIcon'
import { toast } from '@/utils/toast'
import { confirmDialog } from '@/utils/confirm'
import { GButton, GDialog, GSelect, GTag } from '@/components/ui'
import FileBrowser from '@/components/FileBrowser.vue'
import { fileApi } from '@/api/files'
import { authApi } from '@/api/auth'
import { cloudAccountsApi } from '@/api/cloudAccounts'
import { objectStorageApi } from '@/api/objectStorage'
import { baiduPanFileApi } from '@/api/baiduPan'
import { usePageRefresh } from '@/composables/usePageRefresh'

const router = useRouter()

const localBrowser = ref(null)
const cloudBrowser = ref(null)

const clipboard = ref({
  op: '', // 'copy' | 'cut'
  files: [],
  sourceMode: '' // 'local' | 'cloud'
})

const dualPane = ref(false)
const singlePaneMode = ref('cloud')
const storageType = ref('115')
const accounts115 = ref([])
const accountsBaidu = ref([])
const accountsOss = ref([])
const currentAccounts = ref([])
const selectedAccount = ref('')
const loadingAccounts = ref(false)

const currentAccount = computed(() => {
  return currentAccounts.value.find(acc => (acc.id || acc.accountId) === selectedAccount.value) || null
})

const goDownloads = () => {
  router.push('/downloads')
}

// Provide custom API implementations to FileBrowser based on storage type
const provideCloudApi = () => {
  if (storageType.value === '115') {
    return { ...fileApi.cloud, __cloudKind: '115' }
  } else if (storageType.value === 'baidu') {
    return { ...baiduPanFileApi, __cloudKind: 'baidu' }
  } else {
    // Adapter for Object Storage to match fileApi.cloud interface
    return {
      list: async (params) => {
        if (!selectedAccount.value) {
          return { data: [] }
        }
        // map params: cid -> prefix/marker
        // For object storage, we need to handle "directory" navigation via prefix
        // cid is treated as prefix (or '0'/'root' as empty)
        let prefix = params.cid
        if (prefix === '0' || prefix === 'root') prefix = ''
        // Ensure prefix ends with / if not empty
        if (prefix && !prefix.endsWith('/')) prefix += '/'

        const res = await objectStorageApi.list(selectedAccount.value, prefix, '/')
        // Transform response to match fileApi format
        // ObjectStorage returns: { objects: [...], nextMarker, truncated }
        // FileApi expects: { data: [...] } where items have fn, fid, fc='0'(dir)/'1'(file), fs, upt
        const items = res.data.objects.map(obj => ({
          fn: obj.name,
          fid: obj.key, // Use full key as ID
          fc: obj.type === 'DIRECTORY' ? '0' : '1',
          fs: obj.size,
          upt: obj.lastModified,
          // Extra props
          isDir: obj.type === 'DIRECTORY'
        }))
        return { data: items }
      },
      rename: async (data) => {
        // data: { file_id, file_name, parent_cid, old_name }
        // Object Storage rename = copy + delete
        // We need full source key and full dest key
        // file_id is the full source key
        // parent_cid is the prefix
        let prefix = data.parent_cid
        if (prefix === '0' || prefix === 'root') prefix = ''
        if (prefix && !prefix.endsWith('/')) prefix += '/'

        const destKey = prefix + data.file_name
        await objectStorageApi.rename(selectedAccount.value, data.file_id, destKey)
      },
      delete: async (data) => {
        // data: { file_ids: "key1,key2" }
        const files = Array.isArray(data.files) ? data.files : []
        const keys = String(data.file_ids || '')
          .split(',')
          .map(s => s.trim())
          .filter(Boolean)
        const dirPrefixes = files.filter(f => f && f.isDir).map(f => f.id)
        const fileKeys = files.filter(f => f && !f.isDir).map(f => f.id)
        if (dirPrefixes.length > 0) {
          await objectStorageApi.deletePrefix(selectedAccount.value, dirPrefixes)
        }
        if (fileKeys.length > 0) {
          await objectStorageApi.delete(selectedAccount.value, fileKeys)
        }
        if (dirPrefixes.length === 0 && fileKeys.length === 0 && keys.length > 0) {
          await objectStorageApi.delete(selectedAccount.value, keys)
        }
      },
      download: async (fileId, onProgress) => {
        return objectStorageApi.download(selectedAccount.value, fileId, onProgress)
      },
      upload: async (file, key) => {
        return objectStorageApi.upload(selectedAccount.value, file, key)
      },
      // Other methods (batchRename, move, copy) might need specific impls or disable
      search: async () => { throw new Error('对象存储暂不支持搜索') },
      batchRename: async () => { throw new Error('对象存储暂不支持批量重命名') },
      move: async (data) => {
        let prefix = data.to_cid || data.pid || data.targetDir || ''
        if (prefix === '0' || prefix === 'root') prefix = ''
        if (prefix && !prefix.endsWith('/')) prefix += '/'
        const keys = String(data.file_ids || '')
          .split(',')
          .map(s => s.trim())
          .filter(Boolean)
        await objectStorageApi.move(selectedAccount.value, keys, prefix)
      },
      copy: async () => { throw new Error('对象存储暂不支持复制') },
      __cloudKind: 'oss',
      __accountId: selectedAccount.value
    }
  }
}

const onStorageTypeChange = async () => {
  selectedAccount.value = ''
  if (storageType.value === '115') {
    currentAccounts.value = accounts115.value
    if (currentAccounts.value.length) {
      selectedAccount.value = currentAccounts.value.find(a => a.active)?.accountId || currentAccounts.value[0].accountId
    }
  } else if (storageType.value === 'baidu') {
    currentAccounts.value = accountsBaidu.value
    if (currentAccounts.value.length) {
      selectedAccount.value = currentAccounts.value.find(a => a.active)?.accountId || currentAccounts.value[0].accountId
    }
  } else {
    currentAccounts.value = accountsOss.value
    if (currentAccounts.value.length) {
      selectedAccount.value = currentAccounts.value[0].id
    }
  }
  await nextTick()
  if (cloudBrowser.value?.resetToRoot) {
    await cloudBrowser.value.resetToRoot()
  }
}

const loadAccounts = async () => {
  loadingAccounts.value = true
  try {
    // Load 115 accounts
    const res115 = await authApi.getAccounts('CLOUD115')
    accounts115.value = res115.data || []

    const resBaidu = await authApi.getAccounts('BAIDU_PAN')
    accountsBaidu.value = resBaidu.data || []

    // Load OSS accounts
    const resOss = await cloudAccountsApi.list(null, true) // enabled only
    accountsOss.value = resOss.data || []

    // Init
    onStorageTypeChange()
  } catch (e) {
    console.error('加载账号失败', e)
  } finally {
    loadingAccounts.value = false
  }
}

const onAccountChange = async (val) => {
  if (storageType.value === '115') {
    try {
      await authApi.setActiveAccount(val, 'CLOUD115')
      if (cloudBrowser.value?.resetToRoot) await cloudBrowser.value.resetToRoot()
      else if (cloudBrowser.value && cloudBrowser.value.refreshCloud) cloudBrowser.value.refreshCloud(true)
      else if (cloudBrowser.value) cloudBrowser.value.refresh()
      toast.success('已切换账号')
    } catch (e) {
      toast.error('切换账号失败')
    }
  } else if (storageType.value === 'baidu') {
    try {
      await authApi.setActiveAccount(val, 'BAIDU_PAN')
      if (cloudBrowser.value?.resetToRoot) await cloudBrowser.value.resetToRoot()
      else if (cloudBrowser.value && cloudBrowser.value.refreshCloud) cloudBrowser.value.refreshCloud(true)
      else if (cloudBrowser.value) cloudBrowser.value.refresh()
      toast.success('已切换账号')
    } catch (e) {
      toast.error('切换账号失败')
    }
  } else {
    // For OSS, just refresh browser, the ID is used in API calls
    if (cloudBrowser.value?.resetToRoot) await cloudBrowser.value.resetToRoot()
    else if (cloudBrowser.value && cloudBrowser.value.refreshCloud) cloudBrowser.value.refreshCloud(true)
    else if (cloudBrowser.value) cloudBrowser.value.refresh()
    toast.success('已切换存储桶')
  }
}

const onClipboardCopy = (files, mode) => {
  clipboard.value = { op: 'copy', files, sourceMode: mode }
  toast.success(`已复制 ${files.length} 个文件到剪贴板`)
}

const onClipboardCut = (files, mode) => {
  clipboard.value = { op: 'cut', files, sourceMode: mode }
  toast.warning(`已剪切 ${files.length} 个文件`)
}

const onPaste = async (targetPath, targetMode) => {
  if (!clipboard.value.files.length) return

  const { op, files, sourceMode } = clipboard.value

  if (sourceMode !== targetMode) {
    toast.warning('暂不支持跨端粘贴，请使用同步任务功能')
    return
  }

  try {
    const api = targetMode === 'local' ? fileApi.local : provideCloudApi()
    const ids = files.map(f => f.id).join(',')

    if (op === 'copy') {
      await api.copy({
        [targetMode === 'local' ? 'paths' : 'file_ids']: targetMode === 'local' ? files.map(f => f.path) : ids,
        [targetMode === 'local' ? 'targetDir' : 'pid']: targetPath,
        files
      })
      toast.success('复制成功')
    } else {
      await api.move({
        [targetMode === 'local' ? 'paths' : 'file_ids']: targetMode === 'local' ? files.map(f => f.path) : ids,
        [targetMode === 'local' ? 'targetDir' : 'to_cid']: targetPath,
        files
      })
      toast.success('移动成功')
      clipboard.value = { op: '', files: [], sourceMode: '' }
    }

    // Refresh browsers
    if (targetMode === 'local') {
      if (localBrowser.value) localBrowser.value.refresh()
    } else {
      if (cloudBrowser.value && cloudBrowser.value.refreshCloud) cloudBrowser.value.refreshCloud(true)
      else if (cloudBrowser.value) cloudBrowser.value.refresh()
    }

    if (op === 'cut') {
      if (sourceMode === 'local') {
        if (localBrowser.value) localBrowser.value.refresh()
      } else {
        if (cloudBrowser.value && cloudBrowser.value.refreshCloud) cloudBrowser.value.refreshCloud(true)
        else if (cloudBrowser.value) cloudBrowser.value.refresh()
      }
    }

  } catch (e) {
    toast.error('操作失败: ' + (e.message || '未知错误'))
  }
}

const onDragDrop = async (payload, target) => {
  const { files, sourceMode } = payload
  const { targetMode, targetId, targetPath } = target

  if (sourceMode !== targetMode) {
    toast.warning('暂不支持跨端拖拽，请使用同步任务功能')
    return
  }

  try {
    await confirmDialog(
      `确定移动 ${files.length} 个文件到目标位置吗?`,
      '确认移动',
      {
        confirmButtonText: '移动',
        cancelButtonText: '取消',
        type: 'info'
      }
    )

    const api = targetMode === 'local' ? fileApi.local : provideCloudApi()
    const ids = files.map(f => f.id).join(',')

    // For Baidu Pan, we must use the path as to_cid because its backend move API works on paths
    const destId = (targetMode === 'cloud' && storageType.value === 'baidu') ? (targetPath || targetId) : targetId

    await api.move({
      [targetMode === 'local' ? 'paths' : 'file_ids']: targetMode === 'local' ? files.map(f => f.path) : ids,
      [targetMode === 'local' ? 'targetDir' : 'to_cid']: destId,
      files
    })

    toast.success('移动成功')

    // Refresh both panes
    if (targetMode === 'local') {
      if (localBrowser.value) localBrowser.value.refresh()
    } else {
      if (cloudBrowser.value && cloudBrowser.value.refreshCloud) {
        cloudBrowser.value.refreshCloud(true)
      } else if (cloudBrowser.value) {
        cloudBrowser.value.refresh()
      }
    }

    if (sourceMode === 'local') {
      if (localBrowser.value) localBrowser.value.refresh()
    } else {
      if (cloudBrowser.value && cloudBrowser.value.refreshCloud) {
        cloudBrowser.value.refreshCloud(true)
      } else if (cloudBrowser.value) {
        cloudBrowser.value.refresh()
      }
    }

  } catch (e) {
    if (e !== 'cancel') toast.error('移动失败')
  }
}

const clipboardPreviewVisible = ref(false)

const showClipboardPreview = () => {
  clipboardPreviewVisible.value = true
}

const clearClipboard = () => {
  clipboard.value = { op: '', files: [], sourceMode: '' }
  toast.info('已清除剪贴板')
}

// Removed original onAccountChange and loadAccounts to avoid duplicates
// as they are replaced by new implementations above
// Keeping onMounted
// 顶栏刷新：账户列表 + 当前左右两侧目录（沿用 FileBrowser 暴露的 refresh）
usePageRefresh(() => Promise.all([
  loadAccounts(),
  localBrowser.value?.refresh?.(),
  cloudBrowser.value?.refresh?.()
]))

onMounted(() => {
  loadAccounts()
})
</script>

<style scoped>
.slide-up-enter-active,
.slide-up-leave-active {
  transition: all 0.2s ease;
}

.slide-up-enter-from,
.slide-up-leave-to {
  opacity: 0;
  transform: translateY(20px);
}
</style>
