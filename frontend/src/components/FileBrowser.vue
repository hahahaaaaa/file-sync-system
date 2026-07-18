<template>
  <div class="file-browser vercel-card" 
       @dragover.prevent 
       @drop.prevent="onDropContainer">
    
    <!-- Modern Browser Header -->
    <div class="browser-header-modern">
      <!-- Breadcrumb Navigation -->
      <div class="breadcrumb-section">
        <el-button 
          class="home-btn vercel-btn-secondary" 
          :icon="HomeFilled" 
          @click="navigateToRoot"
          circle
          size="small"
        />
        <el-breadcrumb separator="/" class="breadcrumbs-modern hidden-xs-only">
          <el-breadcrumb-item v-for="(item, index) in pathSegments" :key="index">
            <span 
              class="crumb-link" 
              @click="navigateToIndex(index)"
              @dragover.prevent
              @drop.stop="onDropOnPath($event, item)"
            >
              {{ item.name }}
            </span>
          </el-breadcrumb-item>
        </el-breadcrumb>
        <div class="mobile-path hidden-sm-and-up">
          <el-icon class="path-icon"><Folder /></el-icon>
          <span class="path-name">{{ currentPathName }}</span>
        </div>
      </div>
      
      <!-- Action Buttons Bar -->
      <div class="actions-bar">
        <!-- View Mode Toggle -->
        <div class="action-group hidden-xs-only">
          <el-radio-group v-model="viewMode" size="default">
            <el-radio-button label="list">
              <el-icon><Menu /></el-icon>
            </el-radio-button>
            <el-radio-button label="grid">
              <el-icon><GridIcon /></el-icon>
            </el-radio-button>
          </el-radio-group>
        </div>

        <!-- Rename Actions -->
        <div class="action-group hidden-xs-only">
          <el-button 
            size="default" 
            @click="openRollbackDialog"
            class="vercel-btn-secondary"
          >
            <el-icon><RefreshLeft /></el-icon>
            <span>回滚</span>
          </el-button>
        </div>
        
        <!-- Mobile Actions Dropdown -->
        <el-dropdown class="hidden-sm-and-up" trigger="click">
          <el-button circle class="vercel-btn-secondary">
            <el-icon><More /></el-icon>
          </el-button>
          <template #dropdown>
            <el-dropdown-menu>
              <el-dropdown-item @click="openRollbackDialog">
                <el-icon><RefreshLeft /></el-icon>
                回滚重命名
              </el-dropdown-item>
              <el-dropdown-item v-if="mode === 'local'" @click="showMkdir">
                <el-icon><FolderAdd /></el-icon>
                新建文件夹
              </el-dropdown-item>
            </el-dropdown-menu>
          </template>
        </el-dropdown>
        
        <!-- Search Input -->
        <el-input 
          v-model="searchKeyword" 
          placeholder="搜索文件..." 
          clearable
          @keyup.enter="handleSearch"
          size="default"
          class="search-input-modern"
        >
          <template #prefix>
            <el-icon><Search /></el-icon>
          </template>
        </el-input>

        <div v-if="showCloudFilter" class="filter-group">
          <el-select
            v-model="filterType"
            clearable
            placeholder="类型"
            size="default"
            class="filter-select"
            @change="applyFilter"
          >
            <el-option
              v-for="opt in filterTypeOptions"
              :key="opt.value"
              :label="opt.label"
              :value="opt.value"
            />
          </el-select>
          <el-input
            v-model="filterSuffix"
            clearable
            placeholder="后缀，如: mkv,mp4"
            size="default"
            class="filter-input"
            @keyup.enter="applyFilter"
          />
          <el-button v-if="filterType || filterSuffix" text @click="clearFilter" class="vercel-btn-secondary">清除</el-button>
        </div>
        
        <!-- Utility Buttons -->
        <div class="utility-buttons">
          <el-button 
            :icon="Refresh" 
            circle 
            @click="mode === 'cloud' ? refreshCloud(true) : refresh()"
            class="utility-btn vercel-btn-secondary"
            title="刷新"
          />
          <el-button 
            v-if="mode === 'cloud'" 
            :icon="Upload" 
            circle 
            @click="triggerUpload"
            :loading="uploading"
            class="utility-btn vercel-btn-secondary"
            title="上传文件"
          />
          <el-button
            v-if="mode === 'local'"
            :icon="FolderAdd"
            circle
            @click="showMkdir"
            class="utility-btn vercel-btn-secondary hidden-xs-only"
            title="新建文件夹"
          />
          <el-button
            v-if="mode === 'local' && currentPath && currentPath !== 'root'"
            :icon="VideoPlay"
            circle
            @click="triggerAction('extract-videos-current')"
            class="utility-btn vercel-btn-secondary hidden-xs-only"
            title="提取当前目录视频文件"
          />
        </div>
      </div>
    </div>

    <input
      ref="uploadInputRef"
      type="file"
      multiple
      style="display: none"
      @change="handleUploadChange"
    />

    <!-- File List -->
    <div 
      class="table-container"
      ref="tableContainer"
      @mousedown="handleContainerMouseDown"
    >
      <template v-if="viewMode === 'list'">
        <el-table
          ref="fileTable"
          :data="fileList"
          style="width: 100%; height: 100%"
          v-loading="loading"
          @row-contextmenu="handleContextMenu"
          @row-dblclick="handleDoubleClick"
          @row-click="handleRowClick"
          @selection-change="handleSelectionChange"
          @sort-change="handleSortChange"
          row-key="id"
          height="100%"
          :row-class-name="tableRowClassName"
        >
          <el-table-column type="selection" width="40" />
          <el-table-column label="名称" min-width="200" prop="name" sortable="custom">
            <template #default="{ row }">
              <div class="file-name-cell" 
                   draggable="true"
                   @dragstart="onDragStart($event, row)"
                   @drop.stop="onDropOnRow($event, row)"
                   @click="handleFileClick(row)">
                <el-icon class="file-icon" :size="18">
                  <component :is="getFileIcon(row)" />
                </el-icon>
                <span v-if="!row.renaming" class="file-name-text">{{ row.name }}</span>
                <el-input 
                  v-else 
                  v-model="row.renameValue" 
                  size="small" 
                  ref="renameInput"
                  @blur="finishRename(row)" 
                  @keyup.enter="finishRename(row)"
                  @click.stop
                />
                <el-button v-if="row.isDir && isMobile" size="small" link type="primary" @click.stop="handleDoubleClick(row)" style="margin-left: auto;">
                    进入
                </el-button>
              </div>
            </template>
          </el-table-column>
          <el-table-column prop="size" label="大小" width="100" :formatter="formatSize" sortable="custom" />
          <el-table-column prop="updated" label="修改时间" width="160" :formatter="formatDate" sortable="custom" />
          <el-table-column label="操作" width="100">
            <template #default="{ row }">
              <!-- Actions removed as per request, moved to toolbar -->
            </template>
          </el-table-column>
        </el-table>
      </template>

      <template v-else>
        <div 
          class="grid-view-container" 
          v-loading="loading"
        >
          <div v-if="fileList.length === 0" class="empty-state">
            <el-empty description="暂无文件" :image-size="100" />
          </div>
          <div v-else class="file-grid">
            <div 
              v-for="file in fileList" 
              :key="file.id" 
              class="file-card"
              :class="{ 'is-selected': isSelected(file) }"
              @click.exact="handleGridClick(file, false, false)"
              @click.ctrl.exact="handleGridClick(file, true, false)"
              @click.shift.exact="handleGridClick(file, false, true)"
              @dblclick="handleDoubleClick(file)"
              @contextmenu.prevent="handleContextMenu(file, null, $event)"
              draggable="true"
              @dragstart="onDragStart($event, file)"
              @drop.stop="onDropOnRow($event, file)"
            >
              <div class="file-icon-wrapper">
                <el-icon class="file-icon"><component :is="getFileIcon(file)" /></el-icon>
              </div>
              <div class="file-info">
                <div class="file-name-wrapper">
                  <span v-if="!file.renaming" class="file-name" :title="file.name">{{ file.name }}</span>
                  <el-input 
                    v-else 
                    v-model="file.renameValue" 
                    size="small" 
                    ref="renameInput"
                    @blur="finishRename(file)" 
                    @keyup.enter="finishRename(file)"
                    @click.stop
                  />
                </div>
                <div class="file-meta" v-if="!file.isDir">
                  {{ formatSize(file) }}
                </div>
              </div>
              <div class="selection-check" v-if="isSelected(file)">
                <el-icon><Check /></el-icon>
              </div>
            </div>
          </div>
        </div>
      </template>
      
      <!-- Selection Box -->
      <div 
        v-show="selectionBox.visible"
        class="selection-box"
        :style="{
          left: selectionBox.left + 'px',
          top: selectionBox.top + 'px',
          width: selectionBox.width + 'px',
          height: selectionBox.height + 'px'
        }"
      ></div>
    </div>

    <!-- Pagination -->
    <div class="pagination-bar" v-if="totalFiles > 0">
      <el-pagination
        v-model:current-page="currentPage"
        v-model:page-size="pageSize"
        :page-sizes="[100, 200, 500, 1000]"
        :small="false"
        :background="true"
        layout="total, sizes, prev, pager, next, jumper"
        :total="totalFiles"
        @size-change="handleSizeChange"
        @current-change="handleCurrentChange"
      />
    </div>

    <!-- Context Menu -->
    <div v-show="contextMenuVisible" ref="contextMenuRef" :style="{ left: menuLeft + 'px', top: menuTop + 'px' }" class="context-menu vercel-card">
      <div class="menu-item" @click="triggerAction('batch-rename')">
        {{ selection.length > 1 ? '批量重命名' : '重命名' }}
      </div>
      <template v-if="selection.length <= 1">
        <div v-if="mode === 'cloud' && contextRow && !contextRow.isDir" class="menu-item" @click="triggerAction('download-one')">下载</div>
      </template>
      <div class="menu-item" @click="triggerAction('copy')">复制</div>
      <div class="menu-item" @click="triggerAction('cut')">剪切</div>
      <div class="menu-item" @click="triggerAction('move')">移动到...</div>
      <div class="menu-item" @click="triggerAction('paste')" :class="{ disabled: !canPaste }">粘贴</div>
      <div v-if="mode === 'local' && hasSelectedDir" class="menu-divider"></div>
      <div v-if="mode === 'local' && hasSelectedDir" class="menu-item" @click="triggerAction('extract-videos')">提取视频文件(选中目录)</div>
      <div v-if="mode === 'local' && currentPath && currentPath !== 'root'" class="menu-item" @click="triggerAction('extract-videos-current')">提取视频文件(当前目录)</div>
      <div class="menu-divider"></div>
      <div class="menu-item delete" @click="triggerAction('delete')">删除</div>
    </div>

    <!-- Move To Dialog -->
    <MoveDialog
      v-model="moveDialogVisible"
      :mode="props.mode"
      :custom-api="props.customApi"
      :files="selection.length ? selection : (contextRow ? [contextRow] : [])"
      @confirm="handleMoveConfirm"
    />

    <!-- 批量重命名对话框 -->
    <BatchRenameDialog
      v-model="batchRenameVisible"
      :mode="props.mode"
      :files="selection.length ? selection : (contextRow ? [contextRow] : [])"
      @confirm="handleBatchRenameConfirm"
    />
    <RollbackDialog
      v-model="rollbackDialogVisible"
      :mode="props.mode"
      @confirm="handleRollbackConfirm"
    />

    <!-- 提取视频文件对话框 -->
    <el-dialog v-model="extractVideoVisible" title="提取视频文件" width="480px" :close-on-click-modal="false" class="vercel-dialog">
      <div style="margin-bottom: 16px;">
        <p class="body-small" style="color: var(--gray-600);">将递归扫描以下目录中的所有视频文件，移动到该目录根层并重命名为所在文件夹名：</p>
        <el-tag style="margin-top: 8px; max-width: 100%; overflow: hidden; text-overflow: ellipsis;" :title="extractVideoPath" type="info">
          {{ extractVideoPath }}
        </el-tag>
      </div>
      <el-form label-width="120px">
        <el-form-item label="删除空目录">
          <el-switch v-model="extractDeleteEmptyDirs" />
          <span class="body-small" style="margin-left: 8px; color: var(--gray-500);">提取后自动删除变空的子目录</span>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="extractVideoVisible = false" class="vercel-btn-secondary">取消</el-button>
        <el-button type="primary" :loading="extractVideoLoading" @click="handleExtractVideos" class="vercel-btn-primary">开始提取</el-button>
      </template>
    </el-dialog>

    <!-- Download Progress Dialog (Removed - moved to global Download Manager) -->
  </div>
</template>

<script setup>
import { ref, computed, onMounted, nextTick } from 'vue'
import {
  HomeFilled, Folder, Document, Search, Refresh, FolderAdd,
  VideoPlay, Picture, Headset, More,
  RefreshLeft, Menu, Grid as GridIcon, Check, Upload
} from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { fileApi } from '@/api/files'
import { downloadManager } from '@/utils/downloadManager'
import { getApiBaseUrl, isDesktopClient, openDesktopDirectoryDialog } from '@/utils/desktopRuntime'
import dayjs from 'dayjs'
import { formatSize as _formatSize } from '@/utils/format'
import MoveDialog from '@/components/FileBrowser/MoveDialog.vue'
import BatchRenameDialog from '@/components/FileBrowser/BatchRenameDialog.vue'
import RollbackDialog from '@/components/FileBrowser/RollbackDialog.vue'

const props = defineProps({
  mode: { type: String, required: true }, // 'local' or 'cloud'
  customApi: { type: Object, default: null }, // Optional custom API provider
  clipboard: { type: Object, default: () => ({}) } // { op: 'copy'|'cut', files: [], sourceMode: '' }
})

const emit = defineEmits(['update:path', 'copy-files', 'move-files', 'clipboard-copy', 'clipboard-cut', 'paste-files', 'drag-drop'])

const loading = ref(false)
const fileList = ref([])
const currentPath = ref('') // ID for cloud, Path for local
const pathHistory = ref([]) // [{name: 'root', id: ''}, ...]
const searchKeyword = ref('')
const selection = ref([])
const viewMode = ref('grid') // 'list' or 'grid'
const filterType = ref('')
const filterSuffix = ref('')
const uploading = ref(false)
const uploadInputRef = ref(null)

// Pagination state
const totalFiles = ref(0)
const currentPage = ref(1)
const pageSize = ref(100)
const offset = computed(() => (currentPage.value - 1) * pageSize.value)
const loadingMore = ref(false)

// Sorting state
const sortField = ref('')
const sortOrder = ref('')

const batchRenameVisible = ref(false)

// Context Menu
const contextMenuVisible = ref(false)
const contextMenuRef = ref(null)
const menuLeft = ref(0)
const menuTop = ref(0)
const contextRow = ref(null)

// Move To Dialog
const moveDialogVisible = ref(false)
const moving = ref(false)

// 提取视频文件
const extractVideoVisible = ref(false)
const extractVideoPath = ref('')
const extractDeleteEmptyDirs = ref(true)
const extractVideoLoading = ref(false)
const lastExtractHistoryIds = ref([])

const hasSelectedDir = computed(() => {
  const files = selection.value.length ? selection.value : (contextRow.value ? [contextRow.value] : [])
  return files.some(f => f.isDir)
})

const canPaste = computed(() => props.clipboard && props.clipboard.files && props.clipboard.files.length > 0)

// Path logic
const pathSegments = computed(() => {
  if (props.mode === 'local') {
    if (!currentPath.value || currentPath.value === 'root') return [{ name: '此电脑', id: 'root' }]
    const parts = currentPath.value.split(/[/\\]/).filter(p => p)
    let paths = [{ name: '此电脑', id: 'root' }]
    let accum = ''
    // 检测是否为 Linux 绝对路径（以 / 开头）
    const isUnixAbsolute = currentPath.value.startsWith('/')
    if (isUnixAbsolute) {
      accum = ''
      // 添加根目录段（Linux）
      paths.push({ name: '根目录', id: '/' })
    }
    parts.forEach(p => {
      // Windows drive logic
      if (p.includes(':') && !accum) {
        accum = p + '\\' // Keep trailing slash for drive root
      } else if (isUnixAbsolute) {
        accum = accum + '/' + p
      } else {
        accum = accum ? (accum.endsWith('\\') ? accum + p : accum + '/' + p) : p
      }
      paths.push({ name: p, id: accum })
    })
    return paths
  } else {
    // Cloud path logic (needs breadcrumb info from API or maintain history)
    // 115 API doesn't return full path easily in list, but we can maintain history
    // For simplicity, we assume pathHistory is maintained manually on navigation
    return pathHistory.value.length ? pathHistory.value : [{ name: '根目录', id: '0' }]
  }
})

const currentPathName = computed(() => {
    const segments = pathSegments.value
    return segments.length > 0 ? segments[segments.length - 1].name : ''
})

const cloudKind = computed(() => props.customApi && props.customApi.__cloudKind ? props.customApi.__cloudKind : '115')
const showCloudFilter = computed(() => props.mode === 'cloud' && cloudKind.value !== 'oss')
const filterTypeOptions = computed(() => {
  if (cloudKind.value === 'baidu') {
    return [
      { label: '视频', value: 'video' },
      { label: '音频', value: 'audio' },
      { label: '图片', value: 'image' },
      { label: '文档', value: 'doc' },
      { label: '应用', value: 'app' },
      { label: '其他', value: 'other' },
      { label: '种子', value: 'torrent' }
    ]
  }
  return [
    { label: '文档', value: 'doc' },
    { label: '图片', value: 'image' },
    { label: '音乐', value: 'music' },
    { label: '视频', value: 'video' },
    { label: '压缩包', value: 'zip' },
    { label: '应用', value: 'app' },
    { label: '书籍', value: 'book' }
  ]
})

const map115Type = (value) => {
  const map = {
    doc: '1',
    image: '2',
    music: '3',
    video: '4',
    zip: '5',
    app: '6',
    book: '7'
  }
  return map[value] || undefined
}

const mapBaiduCategory = (value) => {
  const map = {
    video: '1',
    audio: '2',
    image: '3',
    doc: '4',
    app: '5',
    other: '6',
    torrent: '7'
  }
  return map[value] || undefined
}

const normalizeSuffix = (value) => {
  const raw = value || ''
  return raw
    .split(/[,\s，]+/)
    .map(s => s.trim().replace(/^\./, ''))
    .filter(Boolean)
    .join(',')
}

const applyFilter = () => {
  loadFiles(currentPath.value)
}

const clearFilter = () => {
  filterType.value = ''
  filterSuffix.value = ''
  loadFiles(currentPath.value)
}

// MoveDialog 子组件 confirm 事件处理
const handleMoveConfirm = async ({ files, targetPath }) => {
  moving.value = true
  try {
    const api = props.customApi || (props.mode === 'cloud' ? fileApi.cloud : fileApi.local)
    if (props.mode === 'local') {
      await api.move({ paths: files.map(f => f.path), targetDir: targetPath })
    } else {
      await api.move({ file_ids: files.map(f => f.id).join(','), to_cid: targetPath, files })
    }
    ElMessage.success('移动成功')
    moveDialogVisible.value = false
    if (props.mode === 'cloud') await refreshCloud(true); else refresh()
  } catch (e) {
    ElMessage.error('移动失败: ' + (e.message || '未知错误'))
  } finally {
    moving.value = false
  }
}

// Icons
const getFileIcon = (row) => {
  if (row.isDir || row.fc === '0') return Folder
  // Simple type check
  const name = row.name || row.fn
  if (!name) return Document
  const ext = name.split('.').pop().toLowerCase()
  if (['mp4', 'mkv', 'avi'].includes(ext)) return VideoPlay
  if (['jpg', 'png', 'gif'].includes(ext)) return Picture
  if (['mp3', 'flac'].includes(ext)) return Headset
  return Document
}

// Formatting
const formatSize = (row) => {
  const size = row.size || row.fs || 0
  return _formatSize(size)
}

const formatDate = (row) => {
  const time = row.updated || row.upt
  if (!time) return '-'
  // Cloud time is unix timestamp (seconds usually), local is ms
  const ts = props.mode === 'cloud' ? time * 1000 : time
  return dayjs(ts).format('YYYY-MM-DD HH:mm')
}

// Actions
const loadFiles = async (path, opts = {}) => {
  if (loading.value) return
  
  loading.value = true
  fileList.value = []

  try {
    const api = props.customApi || (props.mode === 'cloud' ? fileApi.cloud : fileApi.local)
    const force = !!opts.force
    
    // Use current path if not provided
    const targetPath = path !== undefined ? path : currentPath.value

    let res
    const currentLimit = pageSize.value
    const currentOffset = offset.value // computed
    
    // Sort params
    let orderParam = undefined
    let descParam = undefined
    
    if (sortField.value) {
      if (sortField.value === 'name') orderParam = 'file_name' // 115 convention
      else if (sortField.value === 'size') orderParam = 'file_size'
      else if (sortField.value === 'updated') orderParam = 'user_utime'
      
      if (sortOrder.value === 'desc') descParam = 1
      else if (sortOrder.value === 'asc') descParam = 0
    }
    
    if (props.mode === 'local') {
      const p = targetPath === 'root' ? '' : targetPath
      res = await api.list({ path: p, limit: currentLimit, offset: currentOffset })
    } else {
      const cid = targetPath || '0'
      if (cloudKind.value === 'baidu' && (filterType.value || filterSuffix.value)) {
        const parentPath = cid === '0' ? '/' : cid
        const ext = normalizeSuffix(filterSuffix.value) || undefined
        const category = filterType.value ? mapBaiduCategory(filterType.value) : '1,2,3,4,5,6,7'
        
        let baiduOrder = 'time'
        if (sortField.value === 'name') baiduOrder = 'name'
        else if (sortField.value === 'size') baiduOrder = 'size'
        
        res = await api.categorylist({ 
          category, 
          parent_path: parentPath, 
          recursion: 0, 
          ext, 
          start: currentOffset, 
          limit: currentLimit, 
          order: baiduOrder, 
          desc: descParam !== undefined ? descParam : 1 
        })
      } else {
        const typeParam = cloudKind.value !== 'oss' ? map115Type(filterType.value) : undefined
        const suffixParam = cloudKind.value !== 'oss' ? normalizeSuffix(filterSuffix.value) || undefined : undefined
        res = await api.list({ 
          cid, 
          limit: currentLimit, 
          offset: currentOffset, 
          type: typeParam, 
          suffix: suffixParam,
          order: orderParam,
          desc: descParam,
          force: force ? true : undefined
        })
      }
    }
    
    let list = []
    let total = 0
    
    if (res.data && Array.isArray(res.data.data)) {
        list = res.data.data
        total = res.data.total || 0
    } else if (Array.isArray(res.data)) {
        // Fallback
        list = res.data
        total = list.length 
    } else if (res.data && Array.isArray(res.data)) {
         // Direct array in data
         list = res.data
         total = list.length
    }

    const formattedList = list.map(f => ({ 
        ...f, 
        name: f.fn || f.name, // Support both 115(fn) and standard(name)
        id: f.fid || f.id || f.key || f.path, // Support 115(fid) and standard(id/key)
        isDir: f.isDir !== undefined ? f.isDir : (f.fc === '0'),
        size: f.fs !== undefined ? f.fs : f.size,
        updated: f.upt !== undefined ? f.upt : f.updated,
        pid: f.pid || f.parent_id || null,
        parent_id: f.pid || f.parent_id || null
    }))

    let sortedList = formattedList
    if (sortField.value && sortOrder.value) {
      const dirFirst = (a, b) => {
        if (!!a.isDir === !!b.isDir) return 0
        return a.isDir ? -1 : 1
      }
      const compare = (a, b) => {
        const d = dirFirst(a, b)
        if (d !== 0) return d
        if (sortField.value === 'name') {
          const an = String(a.name || '')
          const bn = String(b.name || '')
          return an.localeCompare(bn, 'zh-Hans-CN', { numeric: true, sensitivity: 'base' })
        }
        if (sortField.value === 'size') {
          const av = Number(a.size || 0)
          const bv = Number(b.size || 0)
          return av - bv
        }
        if (sortField.value === 'updated') {
          const av = Number(a.updated || 0)
          const bv = Number(b.updated || 0)
          return av - bv
        }
        return 0
      }
      sortedList = [...formattedList].sort((a, b) => {
        const r = compare(a, b)
        return sortOrder.value === 'desc' ? -r : r
      })
    }

    fileList.value = sortedList
    totalFiles.value = total

    // Only update path/history on initial load (when changing path)
    // If path argument is provided and different from current, we assume navigation
    if (path !== undefined && path !== currentPath.value) {
        if (props.mode === 'local') {
          currentPath.value = targetPath || 'root'
        } else {
          const cid = targetPath || '0'
          currentPath.value = cid
          
          // Update history if moving forward
          if (cid === '0' && (!pathHistory.value.length || pathHistory.value[0].id !== '0')) {
            pathHistory.value = [{ name: '根目录', id: '0' }]
          } else {
            if (!props.customApi) {
              try {
                const idx = pathHistory.value.findIndex(p => p.id === cid)
                if (idx >= 0) {
                   // history exists
                } else {
                   // push to history?
                }
              } catch (e) { }
            } else {
                const idx = pathHistory.value.findIndex(p => p.id === cid)
                if (idx === -1) {
                    let name = cid
                    if (name.endsWith('/')) name = name.slice(0, -1)
                    const parts = name.split('/')
                    name = parts[parts.length - 1] || cid
                    pathHistory.value.push({ name, id: cid })
                }
            }
          }
        }
        // Reset page on path change
        currentPage.value = 1
    }
  } catch (e) {
    console.error(e)
    ElMessage.error('加载失败')
  } finally {
    loading.value = false
    loadingMore.value = false
  }
}



const navigateToRoot = () => {
  loadFiles(props.mode === 'local' ? 'root' : '0')
  if (props.mode === 'cloud') pathHistory.value = [{ name: '根目录', id: '0' }]
}

const navigateToIndex = (index) => {
  if (props.mode === 'local') {
    const item = pathSegments.value[index]
    loadFiles(item.id)
  } else {
    // Cloud: truncate history
    const item = pathHistory.value[index]
    pathHistory.value = pathHistory.value.slice(0, index + 1)
    loadFiles(item.id)
  }
}



const refresh = () => loadFiles(currentPath.value)
const refreshCloud = async (force = false) => {
  await loadFiles(currentPath.value, { force })
}

const triggerUpload = () => {
  if (props.mode !== 'cloud') return
  if (cloudKind.value === 'oss' && props.customApi && props.customApi.__accountId == null) {
    ElMessage.warning('请先选择对象存储账号')
    return
  }
  if (uploadInputRef.value) {
    uploadInputRef.value.value = ''
    uploadInputRef.value.click()
  }
}

const handleUploadChange = async (event) => {
  const files = Array.from(event.target.files || [])
  if (!files.length) return
  uploading.value = true
  try {
    const api = props.customApi || fileApi.cloud
    const isOss = cloudKind.value === 'oss'
    const isBaidu = cloudKind.value === 'baidu'
    const base = currentPath.value && currentPath.value !== '0' ? currentPath.value : ''
    for (const file of files) {
      const task = downloadManager.addTask(file.name, file.size, 'upload')
      try {
        if (isOss) {
          const prefix = base ? (base.endsWith('/') ? base : base + '/') : ''
          const key = prefix + file.name
          await api.upload(file, key, {
            onUploadProgress: (evt) => {
              if (!evt) return
              const loaded = evt.loaded || 0
              const total = evt.total || file.size
              downloadManager.updateTask(task.id, loaded, total)
            }
          })
        } else if (isBaidu) {
          await api.upload(file, currentPath.value || '0', undefined, undefined, {
            onUploadProgress: (evt) => {
              if (!evt) return
              const loaded = evt.loaded || 0
              const total = evt.total || file.size
              downloadManager.updateTask(task.id, loaded, total)
            }
          })
        } else {
          await api.upload(file, currentPath.value || '0', undefined, undefined, {
            onUploadProgress: (evt) => {
              if (!evt) return
              const loaded = evt.loaded || 0
              const total = evt.total || file.size
              downloadManager.updateTask(task.id, loaded, total)
            }
          })
        }
        downloadManager.completeTask(task.id)
      } catch (err) {
        downloadManager.failTask(task.id, err?.message || '未知错误')
        throw err
      }
    }
    ElMessage.success('上传完成')
    if (props.mode === 'cloud') {
      await refreshCloud(true)
    }
  } catch (e) {
    ElMessage.error('上传失败: ' + (e.message || '未知错误'))
  } finally {
    uploading.value = false
  }
}

const handleSortChange = ({ prop, order }) => {
  sortField.value = prop
  // element-plus: 'ascending', 'descending', null
  if (order === 'ascending') {
    sortOrder.value = 'asc'
  } else if (order === 'descending') {
    sortOrder.value = 'desc'
  } else {
    sortField.value = ''
    sortOrder.value = ''
  }
  currentPage.value = 1 // Reset to first page on sort
  loadFiles(currentPath.value)
}

const handleSizeChange = (val) => {
  pageSize.value = val
  currentPage.value = 1
  loadFiles(currentPath.value)
}

const handleCurrentChange = (val) => {
  currentPage.value = val
  loadFiles(currentPath.value)
}

const rollbackDialogVisible = ref(false)

const openRollbackDialog = () => {
  rollbackDialogVisible.value = true
}

const handleRollbackConfirm = async ({ ids }) => {
  if (!ids || !ids.length) return
  try {
    const api = props.mode === 'cloud' ? fileApi.cloud : fileApi.local
    const res = await api.rollbackBatch(ids)
    const data = res.data || res
    ElMessage.success(`回滚完成：成功 ${data.success || 0} 个，失败 ${data.failed || 0} 个`)
    rollbackDialogVisible.value = false
    if (props.mode === 'cloud') await refreshCloud(true)
    else refresh()
  } catch (e) {
    ElMessage.error('回滚失败: ' + (e.message || '未知错误'))
  }
}

const handleSearch = async () => {
  if (!searchKeyword.value) {
    refresh()
    return
  }
  loading.value = true
  try {
    // Search implementation depends on backend support
    // Cloud supports search, local partly
    const api = props.customApi || (props.mode === 'cloud' ? fileApi.cloud : fileApi.local)
    // For local, if backend search not ready, we might just filter current list or show error
    // Assuming backend endpoint exists as defined in previous step
    const res = await api.search({ search_value: searchKeyword.value, cid: currentPath.value })
    if (res.data.data) {
        fileList.value = res.data.data.map(f => ({
            ...f,
            name: f.fn || f.name,
            id: f.fid || f.path,
            isDir: (f.fc === '0') || f.isDir,
            size: f.fs || f.size,
            updated: f.upt || f.updated
        }))
    } else {
        // Local search fallback if returns list directly
         fileList.value = res.data.map(f => ({ ...f, id: f.path }))
    }
  } catch (e) {
    ElMessage.error('搜索失败')
  } finally {
    loading.value = false
  }
}

// Rename
const triggerRename = (row) => {
  row.renaming = true
  row.renameValue = row.name
  nextTick(() => {
    // focus input
  })
}

const finishRename = async (row) => {
  if (!row.renaming) return
  row.renaming = false
  if (!row.renameValue || row.renameValue === row.name) return
  
  try {
    const api = props.customApi || (props.mode === 'cloud' ? fileApi.cloud : fileApi.local)
    if (props.mode === 'local') {
      await api.rename({ path: row.path, newName: row.renameValue })
    } else {
      await api.rename({ file_id: row.id, file_name: row.renameValue, parent_cid: currentPath.value, old_name: row.name })
    }
    ElMessage.success('重命名成功')
    if (props.mode === 'cloud') await refreshCloud(true); else refresh()
  } catch (e) {
    ElMessage.error('重命名失败')
  }
}

// Selection
const handleSelectionChange = (val) => {
  selection.value = val
}

const isSelected = (file) => {
  return selection.value.some(s => s.id === file.id)
}

const handleGridClick = (file, isCtrl, isShift) => {
  const index = fileList.value.findIndex(f => f.id === file.id)
  
  if (isShift && lastSelectedIndex.value !== -1) {
    const start = Math.min(lastSelectedIndex.value, index)
    const end = Math.max(lastSelectedIndex.value, index)
    
    if (!isCtrl) {
      selection.value = []
    }
    
    const newSelection = [...selection.value]
    for (let i = start; i <= end; i++) {
      const item = fileList.value[i]
      if (!newSelection.some(s => s.id === item.id)) {
        newSelection.push(item)
      }
    }
    selection.value = newSelection
  } else if (isCtrl) {
    const idx = selection.value.findIndex(s => s.id === file.id)
    if (idx !== -1) {
      selection.value.splice(idx, 1)
    } else {
      selection.value.push(file)
    }
    lastSelectedIndex.value = index
  } else {
    selection.value = [file]
    lastSelectedIndex.value = index
  }
}

// Context Menu
const handleContextMenu = (row, column, event) => {
  // 兼容 grid view 的 contextmenu (column is null)
  const e = event || column // if grid, 3rd arg is event
  if (e) e.preventDefault()
  
  contextRow.value = row
  // Select the row if not selected
  if (!selection.value.find(s => s.id === row.id)) {
    // If list view, table handles selection visually but we need to sync
    // For grid view, we must handle it
    if (viewMode.value === 'grid') {
        selection.value = [row]
    } else {
        // Table selection is handled by el-table usually
        // But right click on unselected row should select it
        fileTable.value.clearSelection()
        fileTable.value.toggleRowSelection(row, true)
    }
  }
  
  // 先显示菜单（在视口外），以便获取实际尺寸
  menuLeft.value = -9999
  menuTop.value = -9999
  contextMenuVisible.value = true
  
  nextTick(() => {
    // 获取菜单实际尺寸
    const menuElement = contextMenuRef.value
    if (!menuElement) return
    
    const menuRect = menuElement.getBoundingClientRect()
    const menuWidth = menuRect.width || 200
    const menuHeight = menuRect.height || 250
    const viewportWidth = window.innerWidth
    const viewportHeight = window.innerHeight
    
    // Grid view event target
    const clientX = e ? e.clientX : 0
    const clientY = e ? e.clientY : 0
    
    let left = clientX
    let top = clientY
    
    // 检查右边界，如果超出则向左调整
    if (left + menuWidth > viewportWidth) {
      left = viewportWidth - menuWidth - 10 // 留10px边距
    }
    
    // 检查底部边界，如果超出则向上调整
    if (top + menuHeight > viewportHeight) {
      top = viewportHeight - menuHeight - 10 // 留10px边距
    }
    
    // 确保不会超出左边界和上边界
    left = Math.max(10, left)
    top = Math.max(10, top)
    
    menuLeft.value = left
    menuTop.value = top
  })
  
  document.addEventListener('click', closeContextMenu)
}

const closeContextMenu = () => {
  contextMenuVisible.value = false
  document.removeEventListener('click', closeContextMenu)
}

// BatchRenameDialog 子组件 confirm 事件处理
const handleBatchRenameConfirm = async ({ items, mode }) => {
  try {
    if (!items.length) return
    if (mode === 'local') {
      for (const item of items) {
        await fileApi.local.rename({ path: item.path, newName: item.to })
      }
    } else {
      const payload = items.map(item => ({
        file_id: item.id,
        file_name: item.to,
        parent_cid: currentPath.value,
        old_name: item.from
      }))
      await fileApi.cloud.batchRename(payload)
    }
    batchRenameVisible.value = false
    ElMessage.success('批量重命名完成')
    if (props.mode === 'cloud') await refreshCloud(true)
    else refresh()
  } catch (e) {
    ElMessage.error(e?.message || '批量重命名失败')
  }
}

const triggerAction = (action) => {
  contextMenuVisible.value = false
  if (!contextRow.value && !selection.value.length) return
  
  const target = contextRow.value
  
  if (action === 'batch-rename') {
    // 统一使用批量重命名对话框，支持单个或多个文件
    batchRenameVisible.value = true
  } else if (action === 'download-one') {
    if (target) downloadSingle(target)
  } else if (action === 'move') {
    moveDialogVisible.value = true
  } else if (action === 'delete') {
    handleDelete()
  } else if (action === 'copy') {
    const files = selection.value.length ? selection.value : [target]
    emit('clipboard-copy', files, props.mode)
  } else if (action === 'cut') {
    const files = selection.value.length ? selection.value : [target]
    emit('clipboard-cut', files, props.mode)
  } else if (action === 'paste') {
    // Paste to current directory
    emit('paste-files', currentPath.value)
  } else if (action === 'extract-videos') {
    const files = selection.value.length ? selection.value : [target]
    const dir = files.find(f => f.isDir)
    if (dir) {
      extractVideoPath.value = dir.path
      extractDeleteEmptyDirs.value = true
      extractVideoVisible.value = true
    }
  } else if (action === 'extract-videos-current') {
    extractVideoPath.value = currentPath.value
    extractDeleteEmptyDirs.value = true
    extractVideoVisible.value = true
  }
}

const handleDelete = async () => {
  const files = selection.value.length ? selection.value : [contextRow.value]
  if (!files.length) return
  
  try {
    await ElMessageBox.confirm(`确定删除 ${files.length} 个文件吗?`, '提示', { type: 'warning' })
    const api = props.customApi || (props.mode === 'cloud' ? fileApi.cloud : fileApi.local)
    if (props.mode === 'local') {
      const res = await api.delete({ paths: files.map(f => f.path) })
      if (res && res.success === false) throw new Error(res.message || '删除失败')
    } else {
      const res = await api.delete({ file_ids: files.map(f => f.id).join(','), files })
      if (res && res.success === false) throw new Error(res.message || '删除失败')
    }
    ElMessage.success('删除成功')
    if (props.mode === 'cloud') await refreshCloud(true); else refresh()
  } catch (e) {
    if (e !== 'cancel') ElMessage.error(e?.message || '删除失败')
  }
}

const handleExtractVideos = async () => {
  if (!extractVideoPath.value) return
  extractVideoLoading.value = true
  try {
    const res = await fileApi.local.extractVideos({
      path: extractVideoPath.value,
      deleteEmptyDirs: extractDeleteEmptyDirs.value
    })
    extractVideoVisible.value = false
    const data = res.data || res
    lastExtractHistoryIds.value = data.historyIds || []
    const msg = `提取完成：找到 ${data.totalFound} 个视频，成功移动 ${data.movedCount} 个` +
      (data.skippedCount > 0 ? `，跳过 ${data.skippedCount} 个` : '') +
      (data.deletedDirs > 0 ? `，清理 ${data.deletedDirs} 个空目录` : '')

    if (data.movedCount > 0 && lastExtractHistoryIds.value.length > 0) {
      ElMessageBox.alert(msg, '提取视频文件', {
        confirmButtonText: '确定',
        type: 'success',
        dangerouslyUseHTMLString: true,
        showCancelButton: true,
        cancelButtonText: '撤销操作',
        distinguishCancelAndClose: true
      }).catch(action => {
        if (action === 'cancel') {
          handleRollbackExtract()
        }
      })
    } else {
      ElMessage.success(msg)
    }
    refresh()
  } catch (e) {
    ElMessage.error(e?.response?.data?.message || e?.message || '提取视频文件失败')
  } finally {
    extractVideoLoading.value = false
  }
}

const handleRollbackExtract = async () => {
  if (!lastExtractHistoryIds.value.length) return
  try {
    await ElMessageBox.confirm('确定要撤销本次提取操作吗？视频文件将被移回原位', '确认撤销', { type: 'warning' })
    const res = await fileApi.local.rollbackExtractVideos(lastExtractHistoryIds.value)
    const data = res.data || res
    ElMessage.success(`撤销完成：成功 ${data.success} 个，失败 ${data.failed} 个`)
    lastExtractHistoryIds.value = []
    refresh()
  } catch (e) {
    if (e !== 'cancel') ElMessage.error(e?.message || '撤销失败')
  }
}

const downloadSingle = async (row) => {
  if (!row || props.mode !== 'cloud' || row.isDir) return

  if (isDesktopClient()) {
    const targetDir = await openDesktopDirectoryDialog()
    if (!targetDir) return

    try {
      const api = props.customApi || fileApi.cloud
      const desktopOptions = {
        targetDir,
        fileName: row.name,
        conflictStrategy: 'AUTO_RENAME'
      }
      if (cloudKind.value === 'oss') {
        desktopOptions.accountId = props.customApi?.__accountId
      }
      await api.download(row.id, null, desktopOptions)
      ElMessage.success(`文件「${row.name}」已加入下载队列`)
    } catch (e) {
      ElMessage.error('下载失败: ' + (e.message || '未知错误'))
    }
    return
  }

  const BIG_FILE_THRESHOLD = 100 * 1024 * 1024 // 100MB

  // 大文件或未知大小文件走浏览器原生下载，避免 axios 50s 超时和内存溢出
  if (!row.size || row.size >= BIG_FILE_THRESHOLD) {
    const url = `${getApiBaseUrl()}/cloud/file/download?file_id=${encodeURIComponent(row.id)}`
    const link = document.createElement('a')
    link.href = url
    link.style.display = 'none'
    document.body.appendChild(link)
    link.click()
    document.body.removeChild(link)

    ElMessage.success({
      message: `文件「${row.name}」已开始下载`,
      duration: 3000
    })
    return
  }

  // 小文件走 axios blob，保留进度条体验
  const task = downloadManager.addTask(row.name, row.size || 0)

  try {
    const onProgress = (progressEvent) => {
      downloadManager.updateTask(task.id, progressEvent.loaded, progressEvent.total || row.size || 0)
    }

    const api = props.customApi || fileApi.cloud
    const res = await api.download(row.id, onProgress)

    // Check for blob error
    if (res.data && res.data.type === 'application/json') {
      const text = await res.data.text()
      try {
        const json = JSON.parse(text)
        downloadManager.failTask(task.id, json.message || '下载失败')
        ElMessage.error(json.message || '下载失败')
      } catch(e) {
        downloadManager.failTask(task.id, '下载失败')
        ElMessage.error('下载失败')
      }
      return
    }

    const blob = new Blob([res.data], { type: 'application/octet-stream' })
    const url = window.URL.createObjectURL(blob)
    const link = document.createElement('a')
    link.href = url

    // Try to extract filename from content-disposition
    let filename = row.name
    const disposition = res.headers['content-disposition']
    if (disposition) {
      if (disposition.includes("filename*=UTF-8''")) {
        try {
          filename = decodeURIComponent(disposition.split("filename*=UTF-8''")[1])
        } catch(e) {}
      } else if (disposition.includes('filename=')) {
        filename = disposition.split('filename=')[1].replace(/"/g, '')
      }
    }

    link.setAttribute('download', filename)
    document.body.appendChild(link)
    link.click()
    document.body.removeChild(link)
    window.URL.revokeObjectURL(url)

    downloadManager.completeTask(task.id)
    ElMessage.success({
      message: `文件「${row.name}」下载已开始`,
      duration: 3000
    })
  } catch (e) {
    downloadManager.failTask(task.id, e.message || '未知错误')
    ElMessage.error('下载失败: ' + (e.message || '未知错误'))
  }
}
const showMkdir = () => {
  ElMessageBox.prompt('请输入文件夹名称', '新建文件夹', {
    confirmButtonText: '确定',
    cancelButtonText: '取消'
  }).then(async ({ value }) => {
    if (value) {
      try {
        await fileApi.local.mkdir({ path: currentPath.value, name: value })
        refresh()
      } catch(e) {
        ElMessage.error('创建失败')
      }
    }
  })
}

// Drag & Drop
const fileTable = ref(null)
const tableContainer = ref(null)
const selectionBox = ref({
  visible: false,
  startX: 0,
  startY: 0,
  left: 0,
  top: 0,
  width: 0,
  height: 0,
  isCtrl: false
})
const lastSelectedIndex = ref(-1)

// Add class to rows for identification
const tableRowClassName = ({ row, rowIndex }) => {
  return 'file-row-' + rowIndex
}

const handleFileClick = (row) => {
    // 统一改为双击进入，移动端或桌面端点击文件本身只是选中
    // 如果需要进入目录，必须双击，或者点击移动端的"进入"按钮
}

const handleDoubleClick = (row) => {
  if (row.isDir) {
    const isBaidu = props.mode === 'cloud' && props.customApi && props.customApi.__cloudKind === 'baidu'
    const nextCid = isBaidu && row.path ? row.path : row.id
    if (props.mode === 'cloud') {
      pathHistory.value.push({ name: row.name, id: nextCid })
    }
    loadFiles(nextCid)
  }
}

const handleRowClick = (row, column, event) => {
  const index = fileList.value.findIndex(f => f.id === row.id)
  
  // Shift + Click Range Selection
  if (event.shiftKey && lastSelectedIndex.value !== -1) {
    const start = Math.min(lastSelectedIndex.value, index)
    const end = Math.max(lastSelectedIndex.value, index)
    
    if (!event.ctrlKey) {
        fileTable.value.clearSelection()
    }
    
    for (let i = start; i <= end; i++) {
      fileTable.value.toggleRowSelection(fileList.value[i], true)
    }
  } 
  // Ctrl + Click
  else if (event.ctrlKey) {
    fileTable.value.toggleRowSelection(row)
    lastSelectedIndex.value = index
  } 
  // Normal Click
  else {
    fileTable.value.clearSelection()
    fileTable.value.toggleRowSelection(row, true)
    lastSelectedIndex.value = index
  }
}

const handleContainerMouseDown = (event) => {
  if (event.button !== 0) return // Only left click
  
  // Ignore clicks on interactive elements
  if (event.target.closest('.file-name-cell') || 
      event.target.closest('.file-card') || 
      event.target.closest('.el-checkbox') || 
      event.target.closest('.el-input') || 
      event.target.closest('.el-table__header-wrapper') ||
      event.target.tagName === 'INPUT' ||
      event.target.tagName === 'BUTTON') {
      return
  }
  
  event.preventDefault()
  
  const containerRect = tableContainer.value.getBoundingClientRect()
  
  selectionBox.value.startX = event.clientX - containerRect.left
  selectionBox.value.startY = event.clientY - containerRect.top
  selectionBox.value.left = selectionBox.value.startX
  selectionBox.value.top = selectionBox.value.startY
  selectionBox.value.width = 0
  selectionBox.value.height = 0
  selectionBox.value.visible = true
  selectionBox.value.isCtrl = event.ctrlKey
  
  if (!event.ctrlKey && !event.shiftKey) {
     if (viewMode.value === 'list' && fileTable.value) {
        fileTable.value.clearSelection()
     } else {
        selection.value = []
     }
  }

  document.addEventListener('mousemove', handleMouseMove)
  document.addEventListener('mouseup', handleMouseUp)
}

const handleMouseMove = (event) => {
  if (!selectionBox.value.visible) return
  
  const containerRect = tableContainer.value.getBoundingClientRect()
  const currentX = event.clientX - containerRect.left
  const currentY = event.clientY - containerRect.top
  
  const width = currentX - selectionBox.value.startX
  const height = currentY - selectionBox.value.startY
  
  selectionBox.value.left = width < 0 ? currentX : selectionBox.value.startX
  selectionBox.value.top = height < 0 ? currentY : selectionBox.value.startY
  selectionBox.value.width = Math.abs(width)
  selectionBox.value.height = Math.abs(height)
  
  updateSelectionByBox()
}

const handleMouseUp = () => {
  selectionBox.value.visible = false
  document.removeEventListener('mousemove', handleMouseMove)
  document.removeEventListener('mouseup', handleMouseUp)
}

const updateSelectionByBox = () => {
  const container = tableContainer.value
  const isGrid = viewMode.value === 'grid'
  const rows = isGrid ? container.querySelectorAll('.file-card') : container.querySelectorAll('.el-table__row')
  const containerRect = container.getBoundingClientRect()
  
  // Box rect in viewport coordinates
  const absBox = {
      left: containerRect.left + selectionBox.value.left,
      top: containerRect.top + selectionBox.value.top,
      right: containerRect.left + selectionBox.value.left + selectionBox.value.width,
      bottom: containerRect.top + selectionBox.value.top + selectionBox.value.height
  }
  
  // Collect new selection
  const newSelection = []
  // If ctrl is pressed, we keep existing selection and toggle
  // But standard behavior for rubberband with ctrl is usually add to selection
  // Here we simplify: if ctrl, we add; if not, we replace.
  
  // Current selection map for quick lookup
  const currentSelMap = new Set(selection.value.map(s => s.id))
  
  rows.forEach((rowEl, index) => {
      const rowRect = rowEl.getBoundingClientRect()
      
      const isIntersecting = !(rowRect.right < absBox.left || 
                             rowRect.left > absBox.right || 
                             rowRect.bottom < absBox.top || 
                             rowRect.top > absBox.bottom)
                             
      const item = fileList.value[index]
      if (!item) return

      if (selectionBox.value.isCtrl) {
          if (isIntersecting) {
             // If intersecting and ctrl, toggle or add? Windows Explorer toggles.
             // Let's implement add for simplicity or toggle if we want full fidelity.
             // Actually, toggling during drag is tricky because it flickers.
             // Usually, initial state matters.
             // Let's just Add to selection.
             if (!currentSelMap.has(item.id)) {
                 newSelection.push(item)
             }
          }
      } else {
          if (isIntersecting) {
             newSelection.push(item)
          }
      }
  })
  
  if (selectionBox.value.isCtrl) {
      // Merge newSelection into selection.value
      newSelection.forEach(item => {
          if (!selection.value.some(s => s.id === item.id)) {
              selection.value.push(item)
          }
      })
  } else {
      // Replace
      // Only update if changed to avoid reactivity loop issues if any
      // But we are in a mousemove, so performance matters.
      // Vue 3 reactivity is fast enough.
      // But we need to keep previously selected items if they are still in box?
      // Yes, newSelection contains all items in box.
      selection.value = newSelection
  }
  
  // Sync with table if list view
  if (!isGrid && fileTable.value) {
      fileTable.value.clearSelection()
      selection.value.forEach(row => {
          fileTable.value.toggleRowSelection(row, true)
      })
  }
}

// Drag & Drop
const onDragStart = (event, row) => {
  // If row is in selection, drag all selected. Else drag row.
  const draggingFiles = selection.value.find(s => s.id === row.id) ? selection.value : [row]
  event.dataTransfer.setData('application/json', JSON.stringify({
    sourceMode: props.mode,
    files: draggingFiles
  }))
  event.dataTransfer.effectAllowed = 'copyMove'
}

const onDropOnRow = (event, targetRow) => {
  if (!targetRow.isDir) return // Can only drop into folder
  const data = event.dataTransfer.getData('application/json')
  if (data) {
    const payload = JSON.parse(data)
    
    // Check if dropping onto a subfolder within the current view
    if (payload.files && payload.files.length > 0) {
      const sourceFiles = payload.files
      const targetPath = targetRow.path
      const targetId = targetRow.id
      
      // Prevent dropping into itself or its own subfolder
      const isSelfDrop = sourceFiles.some(f => f.id === targetId || f.path === targetPath)
      if (isSelfDrop) {
        ElMessage.warning('不能将文件夹移动到自身或其子文件夹中')
        return
      }
      
      emit('drag-drop', payload, { 
        targetMode: props.mode, 
        targetId: targetId, 
        targetPath: targetPath 
      })
    }
  }
}

const onDropContainer = (event) => {
  // Drop on current directory
  const data = event.dataTransfer.getData('application/json')
  if (data) {
    const payload = JSON.parse(data)
    
    // If dropping in the same directory, ignore
    if (payload.sourceMode === props.mode) {
      const sourceIds = payload.files.map(f => f.id)
      const currentId = currentPath.value
      // This check is a bit complex depending on how local/cloud paths are structured
      // For now, let the backend handle or emit event for user to decide
    }
    
    emit('drag-drop', payload, { 
      targetMode: props.mode, 
      targetId: currentPath.value, 
      targetPath: currentPath.value 
    })
  }
}

const onDropOnPath = (event, targetPathItem) => {
  const data = event.dataTransfer.getData('application/json')
  if (data) {
    const payload = JSON.parse(data)
    emit('drag-drop', payload, { 
      targetMode: props.mode, 
      targetId: targetPathItem.id, 
      targetPath: targetPathItem.id // For local mode, id is path
    })
  }
}

// Expose refresh
defineExpose({ refresh, loadFiles, refreshCloud })

const isMobile = ref(false)

onMounted(() => {
  isMobile.value = window.innerWidth <= 768
  window.addEventListener('resize', () => {
      isMobile.value = window.innerWidth <= 768
  })
  loadFiles(props.mode === 'local' ? 'root' : '0')
})
</script>

<style scoped lang="scss">
.file-browser {
  display: flex;
  flex-direction: column;
  height: 100%;
  background: var(--pure-white);
  border-radius: var(--radius-lg);
  box-shadow: var(--shadow-card);
  overflow: hidden;
}

// =====================================================
// Modern Browser Header
// =====================================================
.browser-header-modern {
  display: flex;
  flex-direction: row;
  align-items: center;
  flex-wrap: wrap;
  gap: var(--space-2);
  padding: var(--space-3) var(--space-4);
  background: var(--gray-50);
  border-bottom: var(--shadow-border);
  
  // Breadcrumb Section
  .breadcrumb-section {
    display: flex;
    align-items: center;
    gap: var(--space-3);
    min-height: 32px;
    flex: 1;
    min-width: 200px;
    
    .home-btn {
      background: var(--pure-white);
      border: var(--shadow-border);
      color: var(--gray-900);
      transition: all var(--transition-fast);
      flex-shrink: 0;
      
      &:hover {
        background: var(--gray-900);
        color: var(--pure-white);
        border-color: var(--gray-900);
        transform: scale(1.05);
      }
    }
    
    .breadcrumbs-modern {
      flex: 1;
      min-width: 0;
      
      :deep(.el-breadcrumb__item) {
        .el-breadcrumb__inner {
          font-size: 0.875rem;
          color: var(--gray-500);
          font-weight: 500;
          transition: color var(--transition-fast);
        }
        
        &:last-child .el-breadcrumb__inner {
          color: var(--gray-900);
          font-weight: 600;
        }
      }
      
      .crumb-link {
        cursor: pointer;
        padding: var(--space-1) var(--space-2);
        border-radius: var(--radius-sm);
        transition: all var(--transition-fast);
        
        &:hover {
          color: var(--link-blue);
          background: rgba(0, 114, 245, 0.08);
        }
      }
    }
    
    .mobile-path {
      display: flex;
      align-items: center;
      gap: var(--space-2);
      flex: 1;
      min-width: 0;
      
      .path-icon {
        color: var(--link-blue);
        font-size: 1.125rem;
        flex-shrink: 0;
      }
      
      .path-name {
        font-size: 0.9375rem;
        font-weight: 600;
        color: var(--gray-900);
        overflow: hidden;
        text-overflow: ellipsis;
        white-space: nowrap;
      }
    }
  }
  
  // Actions Bar
  .actions-bar {
    display: flex;
    align-items: center;
    gap: var(--space-2);
    flex-wrap: wrap;
    width: auto;
    
    .filter-group {
      display: inline-flex;
      align-items: center;
      gap: var(--space-2);
    }
    
    .filter-select, .filter-input {
      max-width: 180px;
      :deep(.el-input__wrapper) {
        border-radius: var(--radius-md);
        background: var(--pure-white);
        box-shadow: var(--shadow-border);
        border: none;
        transition: all var(--transition-base);
        
        &:hover {
          box-shadow: var(--shadow-border), 0 0 0 1px var(--link-blue);
        }
        
        &.is-focus {
          box-shadow: 0 0 0 1px var(--link-blue), 0 0 0 3px rgba(0, 114, 245, 0.1);
        }
        
        .el-input__inner {
          font-size: 0.875rem;
          color: var(--gray-900);
        }
      }
    }
    
    .action-group {
      display: flex;
      gap: var(--space-2);
      
      .el-button {
        border-radius: var(--radius-sm);
        font-weight: 500;
        transition: all var(--transition-fast);
        
        &:hover {
          transform: translateY(-1px);
          box-shadow: var(--shadow-subtle);
        }
        
        .el-icon {
          margin-right: var(--space-1);
        }
      }
    }
    
    .search-input-modern {
      flex: 1;
      min-width: 200px;
      max-width: 320px;
      
      :deep(.el-input__wrapper) {
        border-radius: var(--radius-md);
        background: var(--pure-white);
        box-shadow: var(--shadow-border);
        border: none;
        transition: all var(--transition-base);
        
        &:hover {
          box-shadow: var(--shadow-border), 0 0 0 1px var(--link-blue);
        }
        
        &.is-focus {
          box-shadow: 0 0 0 1px var(--link-blue), 0 0 0 3px rgba(0, 114, 245, 0.1);
        }
        
        .el-input__prefix {
          color: var(--gray-500);
        }
        
        .el-input__inner {
          font-size: 0.875rem;
          color: var(--gray-900);
          
          &::placeholder {
            color: var(--gray-400);
          }
        }
      }
    }
    
    .utility-buttons {
      display: flex;
      gap: var(--space-2);
      
      .utility-btn {
        background: var(--pure-white);
        border: var(--shadow-border);
        color: var(--gray-600);
        transition: all var(--transition-fast);
        
        &:hover {
          background: var(--gray-900);
          color: var(--pure-white);
          border-color: var(--gray-900);
          transform: scale(1.05);
          box-shadow: var(--shadow-subtle);
        }
      }
    }
  }
}

.file-name-cell {
  display: flex;
  align-items: center;
  cursor: pointer;
  
  .file-name-text {
    color: var(--gray-900);
    font-weight: 500;
  }
}

.file-icon {
  margin-right: 8px;
  color: var(--color-warning);
}

.context-menu {
  position: fixed;
  background: var(--pure-white);
  border: var(--shadow-border);
  box-shadow: var(--shadow-elevated);
  border-radius: var(--radius-md);
  padding: var(--space-2) 0;
  z-index: 2000;
  min-width: 160px;
  max-width: 250px;
  opacity: 1;
  transform: scale(1);
  transition: opacity var(--transition-fast), transform var(--transition-fast);
}

.context-menu[style*="-9999"] {
  opacity: 0;
  pointer-events: none;
}

.menu-item {
  padding: 10px 20px;
  cursor: pointer;
  font-size: 14px;
  color: var(--gray-600);
  transition: all var(--transition-fast);
  white-space: nowrap;
  user-select: none;
}

.menu-item:hover:not(.disabled) {
  background: rgba(0, 114, 245, 0.08);
  color: var(--link-blue);
  padding-left: 24px;
}

.menu-item.disabled {
  color: var(--gray-400);
  cursor: not-allowed;
  opacity: 0.5;
}

.menu-item.disabled:hover {
  background: transparent;
  padding-left: 20px;
}

.menu-item.delete {
  color: var(--color-error);
}

.menu-item.delete:hover {
  background: var(--color-error-light);
  color: var(--color-error);
}

.menu-divider {
  height: 1px;
  background: var(--gray-100);
  margin: var(--space-1) var(--space-2);
}

.table-container {
  position: relative;
  flex: 1;
  width: 100%;
  overflow: hidden;
  user-select: none;
  background: var(--pure-white);
}

.selection-box {
    position: absolute;
    border: 1px solid var(--link-blue);
    background-color: rgba(0, 114, 245, 0.15);
    z-index: 9999;
    pointer-events: none;
    border-radius: var(--radius-sm);
  }
  
// =====================================================
// Grid View Styles
// =====================================================
.grid-view-container {
  height: 100%;
  overflow-y: auto;
  padding: var(--space-4);
  background: var(--pure-white);
  
  // Custom scrollbar
  &::-webkit-scrollbar {
    width: 8px;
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

  .file-grid {
    display: grid;
    grid-template-columns: repeat(auto-fill, minmax(140px, 1fr));
    gap: var(--space-4);
    align-content: start;
    padding-bottom: var(--space-5);
    
    .file-card {
      position: relative;
      display: flex;
      flex-direction: column;
      align-items: center;
      padding: var(--space-4);
      border: 1px solid transparent;
      border-radius: var(--radius-lg);
      cursor: pointer;
      transition: all var(--transition-fast);
      background: var(--pure-white);
      height: 160px;
      user-select: none;
      
      &:hover {
        background-color: var(--gray-50);
        box-shadow: var(--shadow-card);
        
        .file-info .file-name {
          color: var(--link-blue);
        }
      }
      
      &.is-selected {
        background-color: rgba(0, 114, 245, 0.08);
        border-color: var(--link-blue);
        
        .file-info .file-name {
          color: var(--link-blue);
          font-weight: 600;
        }
      }
      
      .file-icon-wrapper {
        width: 64px;
        height: 64px;
        margin-bottom: var(--space-3);
        display: flex;
        align-items: center;
        justify-content: center;
        transition: transform var(--transition-fast);
        flex-shrink: 0;
        
        .file-icon {
          font-size: 3.5rem;
          color: var(--gray-500);
        }
      }
      
      .file-info {
        width: 100%;
        text-align: center;
        flex: 1;
        display: flex;
        flex-direction: column;
        min-width: 0;
        
        .file-name-wrapper {
          width: 100%;
          margin-bottom: var(--space-1);
          display: flex;
          justify-content: center;
          align-items: flex-start;
          flex: 1;
        }
        
        .file-name {
          font-size: 0.9375rem;
          color: var(--gray-900);
          line-height: 1.4;
          overflow: hidden;
          text-overflow: ellipsis;
          display: -webkit-box;
          -webkit-line-clamp: 2;
          -webkit-box-orient: vertical;
        }
        
        .file-meta {
          font-size: 0.75rem;
          color: var(--gray-500);
          margin-top: auto;
        }
      }
      
      .selection-check {
        position: absolute;
        top: var(--space-2);
        right: var(--space-2);
        width: 20px;
        height: 20px;
        background: var(--link-blue);
        border-radius: var(--radius-full);
        display: flex;
        align-items: center;
        justify-content: center;
        color: var(--pure-white);
        font-size: 12px;
      }
    }
  }
}

// =====================================================
// Pagination Bar
// =====================================================
.pagination-bar {
  padding: var(--space-3) var(--space-4);
  background: var(--gray-50);
  border-top: var(--shadow-border);
  display: flex;
  justify-content: center;
}

// =====================================================
// Responsive Styles
// =====================================================
@media (max-width: 768px) {
  .browser-header-modern {
    padding: var(--space-2) var(--space-3);
    
    .actions-bar {
      width: 100%;
      
      .search-input-modern {
        max-width: none;
        order: -1;
        width: 100%;
      }
    }
  }
  
  .grid-view-container {
    padding: var(--space-3);
    
    .file-grid {
      grid-template-columns: repeat(auto-fill, minmax(100px, 1fr));
      gap: var(--space-2);
      
      .file-card {
        height: 130px;
        padding: var(--space-3);
        
        .file-icon-wrapper {
          width: 48px;
          height: 48px;
          margin-bottom: var(--space-2);
          
          .file-icon {
            font-size: 2.5rem;
          }
        }
        
        .file-info .file-name {
          font-size: 0.8125rem;
        }
      }
    }
  }
}

// Element Plus overrides for table
:deep(.el-table) {
  --el-table-border-color: var(--gray-100);
  
  .el-table__header-wrapper {
    th.el-table__cell {
      background: var(--gray-50);
      color: var(--gray-500);
      font-weight: 600;
      font-size: 0.6875rem;
      text-transform: uppercase;
      letter-spacing: 0.05em;
    }
  }
  
  .el-table__row {
    td.el-table__cell {
      color: var(--gray-600);
    }
    
    &:hover {
      td.el-table__cell {
        background-color: var(--gray-50) !important;
      }
    }
  }
  
  .el-table__row.is-selected {
    td.el-table__cell {
      background-color: rgba(0, 114, 245, 0.08) !important;
    }
  }
}

:deep(.el-radio-button__inner) {
  background: var(--pure-white);
  border-color: var(--gray-100);
  color: var(--gray-600);
  
  &:hover {
    color: var(--link-blue);
  }
}

:deep(.el-radio-button__original-radio:checked + .el-radio-button__inner) {
  background: var(--gray-900);
  border-color: var(--gray-900);
  color: var(--pure-white);
  box-shadow: none;
}

// Responsive visibility utilities
@media (max-width: 768px) {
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
