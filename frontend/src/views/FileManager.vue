<template>
  <div class="file-manager-vercel fade-in">
    <!-- Vercel Style Toolbar -->
    <div class="toolbar-vercel vercel-card">
      <div class="toolbar-left">
        <div class="view-mode-switcher">
          <div class="mode-toggle-group">
            <button 
              class="mode-toggle-btn" 
              :class="{ active: !dualPane }"
              @click="dualPane = false"
            >
              <LucideIcon name="FileText" size="16" />
              <span>单栏</span>
            </button>
            <button 
              class="mode-toggle-btn" 
              :class="{ active: dualPane }"
              @click="dualPane = true"
            >
              <LucideIcon name="LayoutGrid" size="16" />
              <span>双栏</span>
            </button>
          </div>
        </div>
        
        <div v-if="!dualPane" class="mode-selector">
          <el-radio-group v-model="singlePaneMode" size="default">
            <el-radio-button value="local">
              <LucideIcon name="Server" size="14" />
              <span class="hidden-xs-only">本地</span>
            </el-radio-button>
            <el-radio-button value="cloud">
              <LucideIcon name="Cloud" size="14" />
              <span class="hidden-xs-only">云端</span>
            </el-radio-button>
          </el-radio-group>
        </div>
      </div>
      
      <div class="toolbar-right" v-if="dualPane || singlePaneMode === 'cloud'">
        <div class="storage-selector">
          <el-select 
            v-model="storageType" 
            placeholder="存储类型" 
            size="default"
            @change="onStorageTypeChange"
            class="storage-type-select"
          >
            <el-option label="115网盘" value="115" />
            <el-option label="百度网盘" value="baidu" />
            <el-option label="对象存储" value="oss" />
          </el-select>

          <el-select 
            v-model="selectedAccount" 
            placeholder="选择账号" 
            size="default"
            @change="onAccountChange"
            class="account-selector"
            :loading="loadingAccounts"
          >
            <template #prefix>
              <LucideIcon name="User" size="16" />
            </template>
            <el-option 
              v-for="acc in currentAccounts" 
              :key="acc.id || acc.accountId" 
              :label="acc.name || acc.accountId" 
              :value="acc.id || acc.accountId"
            >
              <div class="account-option">
                <span class="account-name">{{ acc.name || acc.accountId }}</span>
                <div class="account-tags">
                  <span v-if="acc.provider" class="vercel-tag vercel-tag-info">{{ acc.provider }}</span>
                  <span v-if="acc.active" class="vercel-tag vercel-tag-success">默认</span>
                </div>
              </div>
            </el-option>
          </el-select>
          <div v-if="currentAccount && currentAccount.active" class="account-status-badge">
            <span class="vercel-tag vercel-tag-success">默认</span>
          </div>
        </div>
      </div>
    </div>

    <!-- File Panes Container -->
    <div class="panes-container" :class="{ 'dual-pane': dualPane, 'single-pane': !dualPane }">
      <!-- Local File Pane -->
      <div 
        class="file-pane vercel-card" 
        v-if="dualPane || singlePaneMode === 'local'"
        :class="{ 'pane-left': dualPane }"
      >
        <div class="pane-header-vercel">
          <div class="header-icon local-icon">
            <LucideIcon name="Server" size="20" />
          </div>
          <div class="header-text">
            <h3>本地文件</h3>
            <span class="header-subtitle">Local Files</span>
          </div>
          <div class="header-badge">
            <LucideIcon name="HardDrive" size="16" />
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
          class="browser-content"
        />
      </div>

      <!-- Cloud File Pane -->
      <div 
        class="file-pane vercel-card" 
        v-if="dualPane || singlePaneMode === 'cloud'"
        :class="{ 'pane-right': dualPane }"
      >
        <div class="pane-header-vercel">
          <div class="header-icon cloud-icon">
            <LucideIcon name="Cloud" size="20" />
          </div>
          <div class="header-text">
            <h3>云端文件</h3>
            <span class="header-subtitle">Cloud Storage</span>
          </div>
          <div class="header-badge">
            <LucideIcon name="Link" size="16" />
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
          class="browser-content"
        />
      </div>
    </div>

    <!-- Clipboard Status Bar -->
    <transition name="slide-up">
      <div v-if="clipboard.files.length > 0" class="clipboard-status vercel-card">
        <div class="status-icon" :class="clipboard.op">
          <LucideIcon v-if="clipboard.op === 'copy'" name="Copy" size="18" />
          <LucideIcon v-else name="Scissors" size="18" />
        </div>
        <div class="status-text">
          <span class="status-label">{{ clipboard.op === 'copy' ? '已复制' : '已剪切' }}</span>
          <span class="status-count">{{ clipboard.files.length }} 个文件</span>
        </div>
        <div class="status-actions">
          <button 
            class="vercel-btn vercel-btn-secondary"
            @click="showClipboardPreview"
          >
            <LucideIcon name="Eye" size="14" />
            预览
          </button>
          <button 
            class="vercel-btn vercel-btn-secondary"
            @click="clearClipboard"
          >
            <LucideIcon name="X" size="14" />
            清除
          </button>
        </div>
      </div>
    </transition>
  </div>
</template>

<script setup>
import { ref, onMounted, nextTick, computed } from 'vue'
import { useRouter } from 'vue-router'
import LucideIcon from '@/components/LucideIcon'
import { ElMessage, ElMessageBox } from 'element-plus'
import FileBrowser from '@/components/FileBrowser.vue'
import { fileApi } from '@/api/files'
import { authApi } from '@/api/auth'
import { cloudAccountsApi } from '@/api/cloudAccounts'
import { objectStorageApi } from '@/api/objectStorage'
import { baiduPanFileApi } from '@/api/baiduPan'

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

const onStorageTypeChange = () => {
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
  nextTick(() => {
      if (cloudBrowser.value) {
          cloudBrowser.value.loadFiles('0')
      }
  })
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
      if (cloudBrowser.value && cloudBrowser.value.refreshCloud) cloudBrowser.value.refreshCloud(true)
      else if (cloudBrowser.value) cloudBrowser.value.refresh()
      ElMessage.success('已切换账号')
    } catch (e) {
      ElMessage.error('切换账号失败')
    }
  } else if (storageType.value === 'baidu') {
    try {
      await authApi.setActiveAccount(val, 'BAIDU_PAN')
      if (cloudBrowser.value && cloudBrowser.value.refreshCloud) cloudBrowser.value.refreshCloud(true)
      else if (cloudBrowser.value) cloudBrowser.value.refresh()
      ElMessage.success('已切换账号')
    } catch (e) {
      ElMessage.error('切换账号失败')
    }
  } else {
    // For OSS, just refresh browser, the ID is used in API calls
    if (cloudBrowser.value && cloudBrowser.value.refreshCloud) cloudBrowser.value.refreshCloud(true)
    else if (cloudBrowser.value) cloudBrowser.value.refresh()
    ElMessage.success('已切换存储桶')
  }
}

const onClipboardCopy = (files, mode) => {
  clipboard.value = { op: 'copy', files, sourceMode: mode }
  ElMessage({
    message: `已复制 ${files.length} 个文件到剪贴板`,
    type: 'success',
    icon: CopyDocument
  })
}

const onClipboardCut = (files, mode) => {
  clipboard.value = { op: 'cut', files, sourceMode: mode }
  ElMessage({
    message: `已剪切 ${files.length} 个文件`,
    type: 'warning',
    icon: Scissor
  })
}

const onPaste = async (targetPath, targetMode) => {
  if (!clipboard.value.files.length) return
  
  const { op, files, sourceMode } = clipboard.value
  
  if (sourceMode !== targetMode) {
    ElMessage.warning('暂不支持跨端粘贴，请使用同步任务功能')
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
      ElMessage.success('复制成功')
    } else {
      await api.move({ 
        [targetMode === 'local' ? 'paths' : 'file_ids']: targetMode === 'local' ? files.map(f => f.path) : ids,
        [targetMode === 'local' ? 'targetDir' : 'to_cid']: targetPath,
        files
      })
      ElMessage.success('移动成功')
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
    ElMessage.error('操作失败: ' + (e.message || '未知错误'))
  }
}

const onDragDrop = async (payload, target) => {
  const { files, sourceMode } = payload
  const { targetMode, targetId, targetPath } = target
  
  if (sourceMode !== targetMode) {
    ElMessage.warning('暂不支持跨端拖拽，请使用同步任务功能')
    return
  }
  
  try {
    await ElMessageBox.confirm(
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
    
    ElMessage.success('移动成功')
    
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
    if (e !== 'cancel') ElMessage.error('移动失败')
  }
}

const showClipboardPreview = () => {
  const filesList = clipboard.value.files
    .map(f => `<div style="padding: 8px; border-bottom: 1px solid var(--gray-100); display: flex; align-items: center;">
      <span style="margin-right: 8px;">📄</span>
      <span style="word-break: break-all;">${f.name}</span>
    </div>`)
    .join('')
    
  ElMessageBox.alert(
    `<div style="max-height: 400px; overflow-y: auto; text-align: left;">${filesList}</div>`, 
    '剪贴板文件列表', 
    {
      confirmButtonText: '确定',
      dangerouslyUseHTMLString: true,
      customClass: 'clipboard-preview-box'
    }
  )
}

const clearClipboard = () => {
  clipboard.value = { op: '', files: [], sourceMode: '' }
  ElMessage.info('已清除剪贴板')
}

// Removed original onAccountChange and loadAccounts to avoid duplicates
// as they are replaced by new implementations above
// Keeping onMounted
onMounted(() => {
  loadAccounts()
})
</script>

<style lang="scss" scoped>
.file-manager-vercel {
  height: calc(100vh - 120px);
  display: flex;
  flex-direction: column;
  gap: var(--space-4);
  max-width: 1600px;
  margin: 0 auto;
  padding: var(--space-4);
  
  // Toolbar - Vercel Style
  .toolbar-vercel {
    padding: var(--space-3) var(--space-4);
    display: flex;
    justify-content: space-between;
    align-items: center;
    flex-wrap: wrap;
    gap: var(--space-3);
    min-height: auto;
    
    .toolbar-left {
      display: flex;
      align-items: center;
      gap: var(--space-4);
      flex: 1;
      min-width: 200px;
      
      .view-mode-switcher {
        .mode-toggle-group {
          display: flex;
          background: var(--gray-50);
          border-radius: var(--radius-md);
          padding: 4px;
          gap: 4px;
          box-shadow: var(--shadow-border);
          
          .mode-toggle-btn {
            display: flex;
            align-items: center;
            gap: var(--space-2);
            padding: var(--space-2) var(--space-3);
            background: transparent;
            border: none;
            border-radius: var(--radius-sm);
            font-size: 0.8125rem;
            font-weight: 500;
            color: var(--gray-500);
            cursor: pointer;
            transition: all var(--transition-fast);
            white-space: nowrap;
            
            &:hover {
              background: var(--pure-white);
              color: var(--gray-900);
            }
            
            &.active {
              background: var(--gray-900);
              color: var(--pure-white);
              box-shadow: var(--shadow-subtle);
            }
          }
        }
      }
      
      .mode-selector {
        :deep(.el-radio-group) {
          background: var(--gray-50);
          border-radius: var(--radius-md);
          padding: 4px;
          
          .el-radio-button {
            .el-radio-button__inner {
              border: none;
              background: transparent;
              border-radius: var(--radius-sm);
              padding: var(--space-2) var(--space-3);
              display: flex;
              align-items: center;
              gap: var(--space-2);
              font-weight: 500;
              font-size: 0.8125rem;
              transition: all var(--transition-fast);
              color: var(--gray-500);
              
              &:hover {
                background: var(--pure-white);
                color: var(--gray-900);
              }
            }
            
            &.is-active .el-radio-button__inner {
              background: var(--gray-900);
              color: var(--pure-white);
              box-shadow: var(--shadow-subtle);
            }
          }
        }
      }
    }
    
    .toolbar-right {
      .storage-selector {
        display: flex;
        align-items: center;
        gap: var(--space-3);
        flex-wrap: nowrap;
        
        .storage-type-select {
          width: 120px;
        }
        
        .account-selector {
          min-width: 180px;
          max-width: 260px;
        }
        
        .account-status-badge {
          display: flex;
          align-items: center;
        }
      }
    }
  }
  
  // File Panes Container
  .panes-container {
    flex: 1;
    display: grid;
    gap: var(--space-4);
    grid-template-columns: 1fr;
    overflow: hidden;
    
    &.dual-pane {
      grid-template-columns: 1fr 1fr;
    }
    
    .file-pane {
      display: flex;
      flex-direction: column;
      overflow: hidden;
      position: relative;
      
      .pane-header-vercel {
        padding: var(--space-3) var(--space-4);
        border-bottom: var(--shadow-border);
        display: flex;
        align-items: center;
        gap: var(--space-3);
        background: var(--gray-50);
        flex-shrink: 0;
        
        .header-icon {
          width: 36px;
          height: 36px;
          border-radius: var(--radius-md);
          display: flex;
          align-items: center;
          justify-content: center;
          color: white;
          flex-shrink: 0;
          
          &.local-icon {
            background: linear-gradient(135deg, var(--gray-900), var(--gray-600));
          }
          
          &.cloud-icon {
            background: linear-gradient(135deg, var(--gray-900), var(--gray-700));
          }
        }
        
        .header-text {
          flex: 1;
          
          h3 {
            font-size: 0.9375rem;
            font-weight: 600;
            margin: 0 0 2px 0;
            color: var(--gray-900);
            letter-spacing: -0.2px;
          }
          
          .header-subtitle {
            font-size: 0.6875rem;
            color: var(--gray-500);
            text-transform: uppercase;
            letter-spacing: 0.5px;
            font-weight: 500;
          }
        }
        
        .header-badge {
          width: 28px;
          height: 28px;
          background: var(--pure-white);
          border-radius: var(--radius-sm);
          display: flex;
          align-items: center;
          justify-content: center;
          color: var(--gray-500);
          box-shadow: var(--shadow-border);
        }
      }
      
      .browser-content {
        flex: 1;
        overflow: hidden;
      }
    }
  }
  
  // Clipboard Status Bar
  .clipboard-status {
    position: fixed;
    bottom: var(--space-6);
    right: var(--space-6);
    padding: var(--space-3) var(--space-4);
    display: flex;
    align-items: center;
    gap: var(--space-3);
    min-width: 300px;
    z-index: 1000;
    
    .status-icon {
      width: 36px;
      height: 36px;
      border-radius: var(--radius-md);
      display: flex;
      align-items: center;
      justify-content: center;
      color: white;
      flex-shrink: 0;
      
      &.copy {
        background: var(--gray-900);
      }
      
      &.cut {
        background: var(--color-warning);
      }
    }
    
    .status-text {
      flex: 1;
      
      .status-label {
        display: block;
        font-weight: 600;
        font-size: 0.8125rem;
        color: var(--gray-900);
        margin-bottom: 2px;
      }
      
      .status-count {
        display: block;
        font-size: 0.75rem;
        color: var(--gray-500);
      }
    }
    
    .status-actions {
      display: flex;
      gap: var(--space-2);
      
      .vercel-btn {
        height: 32px;
        padding: var(--space-1) var(--space-3);
        font-size: 0.8125rem;
      }
    }
  }
}

// Account Option Styling
.account-option {
  display: flex;
  justify-content: space-between;
  align-items: center;
  width: 100%;
  gap: var(--space-2);
  
  .account-name {
    font-weight: 500;
    font-size: 0.8125rem;
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
    flex: 1;
    color: var(--gray-900);
  }
  
  .account-tags {
    display: flex;
    gap: 4px;
    align-items: center;
    flex-shrink: 0;
  }
}

// Transitions
.slide-up-enter-active,
.slide-up-leave-active {
  transition: all var(--transition-base);
}

.slide-up-enter-from {
  opacity: 0;
  transform: translateY(20px);
}

.slide-up-leave-to {
  opacity: 0;
  transform: translateY(20px);
}

// Responsive Design
@media (max-width: 1024px) {
  .file-manager-vercel {
    .panes-container.dual-pane {
      grid-template-columns: 1fr;
      
      .file-pane.pane-right {
        margin-top: var(--space-4);
      }
    }
  }
}

@media (max-width: 768px) {
  .file-manager-vercel {
    height: calc(100vh - 80px);
    padding: var(--space-3);
    gap: var(--space-3);
    
    .toolbar-vercel {
      padding: var(--space-3);
      
      .toolbar-left,
      .toolbar-right {
        flex: 1 1 100%;
      }
      
      .storage-selector {
        width: 100%;
        flex-wrap: wrap;
        
        .storage-type-select,
        .account-selector {
          flex: 1;
          min-width: 120px;
        }
      }
    }
    
    .pane-header-vercel {
      padding: var(--space-3) !important;
      
      .header-icon {
        width: 32px !important;
        height: 32px !important;
      }
      
      .header-text h3 {
        font-size: 0.875rem !important;
      }
    }
    
    .clipboard-status {
      bottom: var(--space-4);
      right: var(--space-4);
      left: var(--space-4);
      min-width: auto;
    }
  }
  
  .hidden-xs-only {
    display: none !important;
  }
}

@media (min-width: 769px) {
  .hidden-sm-and-up {
    display: none !important;
  }
}
</style>
