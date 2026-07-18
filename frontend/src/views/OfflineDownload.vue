<template>
  <div class="page-container offline-download">
    <!-- Page Header -->
    <div class="page-header">
      <div class="header-text">
        <h1 class="display-hero">云下载任务</h1>
        <span class="body-small">115网盘离线任务管理与BT下载</span>
      </div>
      <div class="header-actions">
        <el-button @click="fetchQuota(true)" :disabled="cloud115Blocked">
          <LucideIcon name="RefreshCw" size="16" /> 刷新配额
        </el-button>
      </div>
    </div>

    <!-- Alerts -->
    <el-alert
      v-if="rateLimitStatus && rateLimitStatus.rateLimited"
      type="warning"
      :closable="false"
      style="margin-bottom: var(--space-4);"
    >
      <template #title>
        <span>⚠️ API风控中 - 剩余等待 {{ rateLimitStatus.remainingSeconds }} 秒</span>
      </template>
      <template #default>
        <div class="rate-limit-actions" style="margin-top: var(--space-2); display: flex; align-items: center; gap: var(--space-3);">
          <span>待处理请求: {{ rateLimitStatus.pendingCount }} 个</span>
          <el-button size="small" class="btn-warning-light" @click="clearRateLimit">手动清除风控</el-button>
          <el-button size="small" @click="clearPendingQueue">清除队列</el-button>
        </div>
      </template>
    </el-alert>

    <el-alert
      v-if="cloud115Blocked"
      type="error"
      show-icon
      :closable="false"
      style="margin-bottom: var(--space-4);"
      title="115账号异常：已暂停/跳过所有需要115接口的操作，请在手机App完成验证后在系统设置页解除"
    />

    <!-- Quota Info -->
    <div class="quota-section" v-if="quotaInfo">
      <div class="vercel-card quota-card">
        <div class="vercel-card-header">
          <div class="card-title" style="font-size: 1rem;">离线配额信息</div>
          <el-tag :type="quotaInfo.state ? 'success' : 'danger'">{{ quotaInfo.state ? '正常' : '异常' }}</el-tag>
        </div>
        <div class="vercel-card-body">
          <div class="quota-list">
            <div class="quota-item" v-for="(item, index) in quotaList" :key="index">
              <div class="quota-name">{{ item.name }}</div>
              <el-progress 
                :percentage="calculatePercentage(item)" 
                :status="getProgressStatus(item)"
                :stroke-width="18"
                text-inside
              >
                <span>剩{{ item.surplus }}/总{{ item.count }}个</span>
              </el-progress>
              <div class="quota-detail">
                <span v-if="item.expire_info && item.expire_info.length > 0" class="expire-info">
                  近期过期: {{ item.expire_info[0].surplus }}
                </span>
              </div>
            </div>
          </div>
        </div>
      </div>
    </div>

    <!-- Add Task Section -->
    <div class="vercel-card task-card" style="margin-bottom: var(--space-6);">
      <el-tabs v-model="activeTab" class="task-tabs">
        <!-- URL Download -->
        <el-tab-pane label="链接下载" name="url">
          <el-form :model="urlForm" label-position="top">
            <el-form-item label="下载链接 (支持HTTP/FTP/磁力链/电驴，每行一个)">
              <el-input 
                v-model="urlForm.urls" 
                type="textarea" 
                :rows="6" 
                placeholder="例如:&#10;magnet:?xt=urn:btih:xxxx&#10;https://example.com/file.zip" 
              />
            </el-form-item>
            
            <el-form-item label="保存目录">
              <div class="dir-selector">
                <el-input v-model="selectedDirPath" readonly placeholder="默认保存到云下载目录" @click="showDirBrowser">
                  <template #append>
                    <el-button @click="showDirBrowser">选择目录</el-button>
                  </template>
                </el-input>
              </div>
            </el-form-item>
            
            <el-form-item>
              <div style="display: flex; align-items: center; gap: var(--space-3); flex-wrap: wrap;">
                <el-button type="primary" @click="submitUrlTask" :loading="submitting">
                  提交任务
                </el-button>
                <el-button @click="urlForm.urls = ''">清空</el-button>
                <span class="total-quota-info" v-if="totalQuota > 0">
                  本月配额：剩{{ totalSurplus }}/总{{ totalQuota }}个
                </span>
              </div>
            </el-form-item>
          </el-form>
        </el-tab-pane>

        <!-- BT Download -->
        <el-tab-pane label="BT种子下载" name="bt">
          <div class="bt-workflow">
            <!-- Step 1: Upload Torrent -->
            <div v-if="btStep === 'upload'" class="bt-upload-area">
              <el-upload
                class="torrent-uploader"
                drag
                action="#"
                :auto-upload="false"
                :on-change="handleTorrentFileChange"
                :limit="1"
                accept=".torrent"
              >
                <div class="upload-inner">
                  <LucideIcon name="FileUp" size="40" style="color: var(--gray-400); margin-bottom: var(--space-3);" />
                  <div class="body" style="color: var(--gray-600);">
                    拖拽 .torrent 文件到此处 或 <em style="color: var(--link-blue); font-style: normal;">点击选择</em>
                  </div>
                  <div class="body-small" style="color: var(--gray-400); margin-top: var(--space-2);">
                    支持解析种子文件并选择性下载
                  </div>
                </div>
              </el-upload>
            </div>

            <!-- Step 2: Parse Result -->
            <div v-else-if="btStep === 'parse'" class="bt-parse-result">
              <div v-if="parsedTorrentInfo" class="torrent-meta">
                <div class="meta-grid">
                  <div class="meta-item">
                    <span class="meta-label">种子名称</span>
                    <span class="meta-value truncate">{{ parsedTorrentInfo.torrent_name }}</span>
                  </div>
                  <div class="meta-item">
                    <span class="meta-label">Info Hash</span>
                    <span class="meta-value mono">{{ parsedTorrentInfo.info_hash }}</span>
                  </div>
                  <div class="meta-item">
                    <span class="meta-label">文件数</span>
                    <span class="meta-value">{{ parsedTorrentInfo.file_count }} 个</span>
                  </div>
                  <div class="meta-item">
                    <span class="meta-label">总大小</span>
                    <span class="meta-value">{{ formatSize(parsedTorrentInfo.file_size) }}</span>
                  </div>
                </div>
              </div>

              <div class="file-list-section" v-if="torrentFileList.length > 0">
                <div style="display: flex; align-items: center; justify-content: space-between; margin-bottom: var(--space-3);">
                  <span class="body" style="font-weight: 600; color: var(--gray-900);">文件列表</span>
                  <el-checkbox v-model="selectAllFiles" @change="toggleSelectAll">
                    全选 ({{ selectedFileIndices.length }}/{{ torrentFileList.length }})
                  </el-checkbox>
                </div>
                <div class="torrent-file-list">
                  <div 
                    v-for="(file, index) in torrentFileList" 
                    :key="index"
                    class="torrent-file-item"
                    :class="{ selected: selectedFileIndices.includes(index) }"
                  >
                    <el-checkbox v-model="file.selected" @change="updateSelection">
                      <div class="file-item-content">
                        <span class="file-name truncate">{{ file.path }}</span>
                        <span class="file-size">{{ formatSize(file.size) }}</span>
                      </div>
                    </el-checkbox>
                  </div>
                </div>
              </div>

              <div class="bt-actions" style="margin-top: var(--space-5);">
                <el-form :model="btForm" label-position="top">
                  <el-form-item label="保存目录">
                    <div class="dir-selector">
                      <el-input v-model="selectedDirPath" readonly placeholder="默认保存到云下载目录" @click="showDirBrowser">
                        <template #append>
                          <el-button @click="showDirBrowser">选择目录</el-button>
                        </template>
                      </el-input>
                    </div>
                  </el-form-item>
                  <el-form-item>
                    <div style="display: flex; gap: var(--space-3); flex-wrap: wrap;">
                      <el-button type="primary" @click="submitBtTask" :loading="submitting" :disabled="cloud115Blocked || selectedFileIndices.length === 0">
                        提交BT任务 ({{ selectedFileIndices.length }} 个文件)
                      </el-button>
                      <el-button @click="resetBtWorkflow">重新选择种子</el-button>
                    </div>
                  </el-form-item>
                </el-form>
              </div>
            </div>
          </div>
        </el-tab-pane>
      </el-tabs>
    </div>

    <!-- Cached Failed URL List -->
    <div class="vercel-card cache-list-card" style="margin-bottom: var(--space-6);">
      <div class="vercel-card-header">
        <div style="display: flex; align-items: center; gap: var(--space-3);">
          <div class="card-title" style="font-size: 1rem;">待重提链接</div>
          <span class="body-small" v-if="cacheTotal > 0">共 {{ cacheTotal }} 条</span>
        </div>
        <div style="display: flex; align-items: center; gap: var(--space-2);">
          <el-button size="small" :loading="cacheLoading" @click="fetchCachedUrls">
            <LucideIcon name="RefreshCw" size="14" />
          </el-button>
          <el-button size="small" type="primary" :loading="retryingCache" :disabled="cloud115Blocked || cacheItems.length === 0" @click="retryAllCachedUrls">
            <LucideIcon name="RotateCw" size="14" /> 全部重提
          </el-button>
        </div>
      </div>
      <div class="vercel-card-body" style="padding: 0;">
        <el-table :data="cacheItems" v-loading="cacheLoading" style="width: 100%" :empty-text="cacheLoading ? '加载中...' : '暂无待重提链接'">
          <el-table-column prop="url" label="链接" min-width="260" show-overflow-tooltip>
            <template #default="{ row }">
              <div style="display: flex; align-items: center; gap: var(--space-2);">
                <LucideIcon name="Link" size="16" style="color: var(--gray-500);" />
                <span class="truncate">{{ row.url }}</span>
              </div>
            </template>
          </el-table-column>
          <el-table-column label="状态" width="100">
            <template #default="{ row }">
              <span :class="['cache-status-badge', `cache-status-${row.status}`]">{{ getCacheStatusText(row.status) }}</span>
            </template>
          </el-table-column>
          <el-table-column label="保存目录" min-width="150" show-overflow-tooltip>
            <template #default="{ row }">
              <span class="body-small">{{ row.savePath || '默认目录' }}</span>
            </template>
          </el-table-column>
          <el-table-column prop="retryCount" label="重试" width="80" />
          <el-table-column label="失败原因" min-width="180" show-overflow-tooltip>
            <template #default="{ row }">
              <span class="body-small" style="color: var(--gray-500);">{{ row.lastError || '-' }}</span>
            </template>
          </el-table-column>
          <el-table-column label="更新时间" width="160">
            <template #default="{ row }">
              <span class="body-small">{{ formatDate(row.updatedTime) }}</span>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="150" fixed="right">
            <template #default="{ row }">
              <div style="display: flex; align-items: center; gap: var(--space-2);">
                <el-button size="small" :loading="retryingCacheId === row.id" :disabled="cloud115Blocked" @click="retryCachedUrl(row)">
                  <LucideIcon name="RotateCw" size="14" />
                </el-button>
                <el-button size="small" class="btn-action-delete" @click="cancelCachedUrl(row)">
                  <LucideIcon name="X" size="14" />
                </el-button>
              </div>
            </template>
          </el-table-column>
        </el-table>
        <div v-if="cacheTotal > cachePageSize" style="padding: var(--space-4); display: flex; justify-content: flex-end;">
          <el-pagination
            v-model:current-page="cachePage"
            :page-size="cachePageSize"
            :total="cacheTotal"
            layout="prev, pager, next"
            size="small"
            @current-change="fetchCachedUrls"
          />
        </div>
      </div>
    </div>

    <!-- Task List -->
    <div class="vercel-card task-list-card">
      <div class="vercel-card-header">
        <div style="display: flex; align-items: center; gap: var(--space-3);">
          <div class="card-title" style="font-size: 1rem;">任务列表</div>
          <span class="body-small" v-if="taskTotal > 0">共 {{ taskTotal }} 个任务</span>
        </div>
        <div style="display: flex; align-items: center; gap: var(--space-2);">
          <el-button size="small" :loading="tasksLoading" @click="fetchTasks">
            <LucideIcon name="RefreshCw" size="14" />
          </el-button>
          <el-dropdown @command="handleClearCommand" trigger="click">
            <el-button size="small" class="btn-action-clear" :disabled="cloud115Blocked || tasks.length === 0">
              <LucideIcon name="Trash2" size="14" /> 清空
            </el-button>
            <template #dropdown>
              <el-dropdown-menu>
                <el-dropdown-item command="0">清空已完成</el-dropdown-item>
                <el-dropdown-item command="1" divided>清空全部</el-dropdown-item>
                <el-dropdown-item command="2">清空失败</el-dropdown-item>
                <el-dropdown-item command="3">清空进行中</el-dropdown-item>
                <el-dropdown-item command="4">清空已完成并删除源文件</el-dropdown-item>
                <el-dropdown-item command="5">清空全部并删除源文件</el-dropdown-item>
              </el-dropdown-menu>
            </template>
          </el-dropdown>
        </div>
      </div>
      <div class="vercel-card-body" style="padding: 0;">
        <el-table :data="tasks" v-loading="tasksLoading" style="width: 100%" :empty-text="tasksLoading ? '加载中...' : '暂无任务'">
          <el-table-column prop="name" label="任务名称" min-width="200" show-overflow-tooltip>
            <template #default="{ row }">
              <div style="display: flex; align-items: center; gap: var(--space-2);">
                <LucideIcon v-if="row.status === 1" name="Download" size="16" style="color: var(--link-blue);" />
                <LucideIcon v-else-if="row.status === 2" name="CheckCircle2" size="16" style="color: var(--color-success);" />
                <LucideIcon v-else-if="row.status === -1" name="XCircle" size="16" style="color: var(--color-error);" />
                <LucideIcon v-else name="Clock" size="16" style="color: var(--gray-400);" />
                <span class="truncate">{{ row.name }}</span>
              </div>
            </template>
          </el-table-column>
          <el-table-column label="状态" width="110">
            <template #default="{ row }">
              <span :class="['status-badge', `status-${row.status}`]">{{ getStatusText(row.status) }}</span>
            </template>
          </el-table-column>
          <el-table-column label="进度" width="160">
            <template #default="{ row }">
              <div v-if="row.status === 1" class="progress-wrapper">
                <div class="vercel-progress">
                  <div class="vercel-progress-fill" :style="{ width: (row.percentDone || 0) + '%' }"></div>
                </div>
                <span class="progress-text">{{ row.percentDone || 0 }}%</span>
              </div>
              <span v-else class="body-small" style="color: var(--gray-400);">-</span>
            </template>
          </el-table-column>
          <el-table-column label="大小" width="100">
            <template #default="{ row }">
              <span class="body-small">{{ formatSize(row.size) }}</span>
            </template>
          </el-table-column>
          <el-table-column label="添加时间" width="150">
            <template #default="{ row }">
              <span class="body-small">{{ formatDate(row.add_time * 1000) }}</span>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="120" fixed="right">
            <template #default="{ row }">
              <el-dropdown trigger="click" @command="(cmd) => handleTaskAction(row, cmd)">
                <el-button size="small" class="btn-action-delete" :disabled="cloud115Blocked">
                  <LucideIcon name="Trash2" size="14" />
                  <span style="margin-left: 4px;">删除</span>
                </el-button>
                <template #dropdown>
                  <el-dropdown-menu>
                    <el-dropdown-item command="task_only">仅删除任务</el-dropdown-item>
                    <el-dropdown-item command="with_source" divided>删除任务及源文件</el-dropdown-item>
                  </el-dropdown-menu>
                </template>
              </el-dropdown>
            </template>
          </el-table-column>
        </el-table>
        <div v-if="taskPageCount > 1" style="padding: var(--space-4); display: flex; justify-content: flex-end;">
          <el-pagination
            v-model:current-page="taskPage"
            :page-count="taskPageCount"
            layout="prev, pager, next"
            size="small"
            @current-change="fetchTasks"
          />
        </div>
      </div>
    </div>

    <!-- Directory Browser Dialog -->
    <el-dialog v-model="dirBrowserVisible" title="选择保存目录" width="600px" class="modern-dialog">
      <div class="cloud-dir-browser">
        <div class="dir-breadcrumb">
          <el-breadcrumb separator="/">
            <el-breadcrumb-item @click="navigateToDir('0')" style="cursor: pointer">
              <LucideIcon name="Home" size="14" /> 根目录
            </el-breadcrumb-item>
            <el-breadcrumb-item v-for="(item, index) in currentPathStack" :key="item.id" 
                                @click="navigateToDir(item.id, index)" style="cursor: pointer">
              {{ item.name }}
            </el-breadcrumb-item>
          </el-breadcrumb>
          <el-button size="small" @click="loadDirectories(currentParentId)" :loading="loadingDirs">
            <LucideIcon name="RefreshCw" size="14" />
          </el-button>
        </div>
        <div class="dir-list" v-loading="loadingDirs">
          <div v-for="dir in currentDirs" :key="dir.fid" class="dir-item"
               :class="{ selected: selectedDirId === dir.fid }" 
               @click="selectDir(dir)" @dblclick="enterDir(dir)">
            <LucideIcon name="FolderOpen" size="18" />
            <span class="dir-name">{{ dir.fn }}</span>
          </div>
          <el-empty v-if="currentDirs.length === 0 && !loadingDirs" description="没有子目录" :image-size="60" />
        </div>
      </div>
      <template #footer>
        <el-button @click="dirBrowserVisible = false">取消</el-button>
        <el-button type="primary" @click="confirmDirSelection" :disabled="!selectedDirId">确定</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { ref, reactive, onMounted, onUnmounted, computed, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import LucideIcon from '@/components/LucideIcon'
import { offlineApi } from '@/api/offline'
import { cacheApi } from '@/api/cache'
import { syncApi } from '@/api/sync'
import { formatSize, formatDate } from '@/utils/format'

// ===== State =====
const quotaInfo = ref(null)
const activeTab = ref('url')
const submitting = ref(false)
const rateLimitStatus = ref(null)
const cloud115IssueStatus = ref({ blocked: false, captchaUrl: '' })
const cloud115Blocked = computed(() => !!cloud115IssueStatus.value?.blocked)

// Task list state
const tasks = ref([])
const taskPage = ref(1)
const taskPageCount = ref(0)
const taskTotal = ref(0)
const tasksLoading = ref(false)

// Cached failed URLs
const cacheItems = ref([])
const cachePage = ref(1)
const cachePageSize = ref(10)
const cacheTotal = ref(0)
const cacheLoading = ref(false)
const retryingCache = ref(false)
const retryingCacheId = ref(null)

// Forms
const urlForm = reactive({ urls: '' })

const btForm = reactive({
  infoHash: '',
  pickCode: '',
  torrentSha1: '',
  savePath: '',
  wpPathId: ''
})

// BT workflow
const btStep = ref('upload')
const parsedTorrentInfo = ref(null)
const torrentFileList = ref([])
const selectedFileIndices = ref([])
const selectAllFiles = ref(false)
const torrentUploadResult = ref(null)

// Directory browser
const dirBrowserVisible = ref(false)
const selectedDirId = ref('')
const selectedDirPath = ref('')
const currentParentId = ref('0')
const currentDirs = ref([])
const loadingDirs = ref(false)
const currentPathStack = ref([])
const dirNameCache = reactive({})

// ===== Computed =====
const quotaList = computed(() => {
  if (!quotaInfo.value || !quotaInfo.value.data) return []
  return quotaInfo.value.data.package || []
})

const totalQuota = computed(() => quotaList.value.reduce((acc, item) => acc + (item.count || 0), 0))
const totalSurplus = computed(() => quotaList.value.reduce((acc, item) => acc + (item.surplus || 0), 0))

// ===== Lifecycle =====
onMounted(() => {
  fetchQuota()
  fetchTasks()
  fetchCachedUrls()
  loadDirCache()
  // Initial one-time checks (no auto polling)
  fetchRateLimitStatus()
  syncApi.getCloud115IssueStatus().then(res => {
    if (res.success) cloud115IssueStatus.value = res.data || { blocked: false }
  }).catch(() => {})

  const lastDir = localStorage.getItem('last_offline_dir')
  if (lastDir) {
    try {
      const { id, path, name } = JSON.parse(lastDir)
      selectedDirId.value = id
      selectedDirPath.value = path
      btForm.wpPathId = id
      if (name) dirNameCache[id] = name
    } catch (e) {
      findDefaultCloudDownloadDir()
    }
  } else {
    findDefaultCloudDownloadDir()
  }
})

// No polling timers to clean up - manual refresh only

// ===== Task List Methods =====
const fetchTasks = async () => {
  tasksLoading.value = true
  try {
    const res = await offlineApi.getTaskList(taskPage.value)
    if (res.success && res.data && res.data.data) {
      const data = res.data.data
      tasks.value = data.tasks || []
      taskPageCount.value = data.page_count || 1
      taskTotal.value = data.count || 0
    }
  } catch (error) {
    console.error('获取任务列表失败', error)
  } finally {
    tasksLoading.value = false
  }
}

const getStatusText = (status) => {
  const map = {
    '-1': '失败',
    '0': '分配中',
    '1': '下载中',
    '2': '成功'
  }
  return map[String(status)] || '未知'
}

const handleTaskAction = async (row, command) => {
  if (command === 'task_only') {
    await deleteTask(row, 0)
  } else if (command === 'with_source') {
    await deleteTask(row, 1)
  }
}

const deleteTask = async (row, delSourceFile = 0) => {
  const actionText = delSourceFile === 1 ? '删除任务及源文件' : '删除任务'
  try {
    await ElMessageBox.confirm(
      `确定要${actionText} "${row.name}" 吗？`,
      '删除确认',
      { confirmButtonText: '删除', cancelButtonText: '取消', type: 'warning' }
    )
    const res = await offlineApi.deleteTask(row.info_hash, delSourceFile)
    if (res.success && res.data && res.data.state) {
      ElMessage.success('删除成功')
      fetchTasks()
    } else {
      ElMessage.error(res.data?.message || '删除失败')
    }
  } catch (e) {
    if (e !== 'cancel') {
      console.error('删除任务失败', e)
      ElMessage.error('删除失败')
    }
  }
}

const handleClearCommand = async (command) => {
  const flag = parseInt(command)
  const labels = {
    0: '清空已完成任务',
    1: '清空全部任务',
    2: '清空失败任务',
    3: '清空进行中任务',
    4: '清空已完成任务并删除源文件',
    5: '清空全部任务并删除源文件'
  }
  try {
    await ElMessageBox.confirm(
      `确定要${labels[flag]}吗？此操作不可恢复。`,
      '清空确认',
      { confirmButtonText: '确定', cancelButtonText: '取消', type: 'warning' }
    )
    const res = await offlineApi.clearTasks(flag)
    if (res.success && res.data && res.data.state) {
      ElMessage.success('清空成功')
      fetchTasks()
      fetchQuota(true)
    } else {
      ElMessage.error(res.data?.message || '清空失败')
    }
  } catch (e) {
    if (e !== 'cancel') {
      console.error('清空任务失败', e)
      ElMessage.error('清空失败')
    }
  }
}

// ===== Cached URL Methods =====
const fetchCachedUrls = async () => {
  cacheLoading.value = true
  try {
    const res = await offlineApi.getCachedUrls(cachePage.value - 1, cachePageSize.value)
    if (res.success && res.data) {
      cacheItems.value = res.data.content || []
      cacheTotal.value = res.data.totalElements || 0
    }
  } catch (error) {
    console.error('获取待重提链接失败', error)
  } finally {
    cacheLoading.value = false
  }
}

const getCacheStatusText = (status) => {
  const map = {
    PENDING: '待重提',
    FAILED: '重提失败',
    SUBMITTED: '已提交',
    CANCELLED: '已取消'
  }
  return map[status] || status || '未知'
}

const retryCachedUrl = async (row) => {
  retryingCacheId.value = row.id
  try {
    const res = await offlineApi.retryCachedUrl(row.id)
    if (res.success && res.data?.submittedCount > 0) {
      ElMessage.success('重提成功')
      fetchCachedUrls()
      fetchTasks()
      fetchQuota(true)
    } else {
      ElMessage.warning('重提未成功，链接仍保留在缓存中')
      fetchCachedUrls()
    }
  } catch (error) {
    ElMessage.error('重提失败: ' + error.message)
  } finally {
    retryingCacheId.value = null
  }
}

const retryAllCachedUrls = async () => {
  retryingCache.value = true
  try {
    const res = await offlineApi.retryAllCachedUrls()
    if (res.success) {
      const submitted = res.data?.submittedCount || 0
      const failed = res.data?.failedCount || 0
      if (failed > 0) {
        ElMessage.warning(`已提交 ${submitted} 条，失败 ${failed} 条`)
      } else {
        ElMessage.success(`已提交 ${submitted} 条`)
      }
      fetchCachedUrls()
      fetchTasks()
      fetchQuota(true)
    }
  } catch (error) {
    ElMessage.error('批量重提失败: ' + error.message)
  } finally {
    retryingCache.value = false
  }
}

const cancelCachedUrl = async (row) => {
  try {
    await ElMessageBox.confirm(
      '确定要移除这条待重提链接吗？',
      '移除确认',
      { confirmButtonText: '移除', cancelButtonText: '取消', type: 'warning' }
    )
    const res = await offlineApi.cancelCachedUrl(row.id)
    if (res.success) {
      ElMessage.success('已移除')
      fetchCachedUrls()
    }
  } catch (e) {
    if (e !== 'cancel') {
      console.error('移除缓存链接失败', e)
      ElMessage.error('移除失败')
    }
  }
}

// ===== Quota Methods =====
const fetchQuota = async (force = false) => {
  if (!force) {
    const cachedQuota = localStorage.getItem('115_offline_quota')
    if (cachedQuota) {
      try {
        const { data, time } = JSON.parse(cachedQuota)
        if (Date.now() - time < 10 * 60 * 1000) {
          quotaInfo.value = data
          return
        }
      } catch (e) {}
    }
  }
  try {
    const res = await offlineApi.getQuota()
    if (res.success) {
      quotaInfo.value = res.data
      localStorage.setItem('115_offline_quota', JSON.stringify({ data: res.data, time: Date.now() }))
    }
  } catch (error) {
    console.error('获取配额失败', error)
  }
}

const calculatePercentage = (item) => {
  if (!item.count) return 0
  return Math.min(100, Math.round((item.used / item.count) * 100))
}

const getProgressStatus = (item) => {
  const p = calculatePercentage(item)
  if (p > 90) return 'exception'
  if (p > 70) return 'warning'
  return 'success'
}

// ===== Rate Limit =====
const fetchRateLimitStatus = async () => {
  try {
    const res = await syncApi.getRateLimitStatus()
    if (res.success) rateLimitStatus.value = res.data
  } catch (error) {}
}

const clearRateLimit = async () => {
  try {
    await syncApi.clearRateLimit()
    ElMessage.success('风控状态已清除')
    fetchRateLimitStatus()
  } catch (error) {}
}

const clearPendingQueue = async () => {
  try {
    const res = await syncApi.clearPendingQueue()
    if (res.success) {
      ElMessage.success(res.message)
      fetchRateLimitStatus()
    }
  } catch (error) {}
}

// ===== Directory Methods =====
const loadDirCache = () => {
  const cache = localStorage.getItem('115_dir_cache')
  if (cache) {
    try { Object.assign(dirNameCache, JSON.parse(cache)) } catch (e) {}
  }
}

const saveDirCache = () => {
  localStorage.setItem('115_dir_cache', JSON.stringify(dirNameCache))
}

const findDefaultCloudDownloadDir = async () => {
  try {
    const res = await cacheApi.getCloudDirectories('0')
    if (res.success && res.data) {
      const target = res.data.find(d => d.fn === '云下载' || d.fn === 'Offline Download' || d.fn === '我的接收')
      if (target) {
        selectedDirId.value = target.fid
        selectedDirPath.value = '/' + target.fn
        btForm.wpPathId = target.fid
      } else {
        selectedDirId.value = '0'
        selectedDirPath.value = '/ (根目录)'
      }
    }
  } catch (e) {}
}

const showDirBrowser = () => {
  dirBrowserVisible.value = true
  currentParentId.value = '0'
  currentPathStack.value = []
  loadDirectories('0')
}

const loadDirectories = async (pid) => {
  loadingDirs.value = true
  try {
    const res = await cacheApi.getCloudDirectories(pid)
    if (res.success) {
      currentDirs.value = res.data || []
      res.data.forEach(d => { dirNameCache[d.fid] = d.fn })
      saveDirCache()
    }
  } finally {
    loadingDirs.value = false
  }
}

const selectDir = (dir) => { selectedDirId.value = dir.fid }

const enterDir = (dir) => {
  currentParentId.value = dir.fid
  currentPathStack.value.push({ id: dir.fid, name: dir.fn })
  loadDirectories(dir.fid)
}

const navigateToDir = (id, index) => {
  if (id === '0') {
    currentPathStack.value = []
  } else {
    currentPathStack.value = currentPathStack.value.slice(0, index + 1)
  }
  currentParentId.value = id
  loadDirectories(id)
}

const confirmDirSelection = () => {
  const path = currentPathStack.value.map(p => p.name).join('/')
  const name = dirNameCache[selectedDirId.value] || selectedDirId.value
  selectedDirPath.value = path ? `/${path}/${name}` : `/${name}`
  btForm.wpPathId = selectedDirId.value
  localStorage.setItem('last_offline_dir', JSON.stringify({
    id: selectedDirId.value, path: selectedDirPath.value, name
  }))
  dirBrowserVisible.value = false
}

// ===== URL Task =====
const submitUrlTask = async () => {
  if (!urlForm.urls.trim()) {
    ElMessage.warning('请输入下载链接')
    return
  }
  submitting.value = true
  try {
    const validUrls = urlForm.urls.split('\n').map(u => u.trim()).filter(u => u).join('\n')
    const res = await offlineApi.addTaskUrls(validUrls, selectedDirId.value)
    if (res.success && res.data && res.data.state) {
      ElMessage.success('链接任务添加成功')
      urlForm.urls = ''
      fetchQuota(true)
      fetchTasks()
      fetchCachedUrls()
    } else if (res.success && res.data && res.data.cachedCount > 0) {
      ElMessage.warning(res.data.message || `任务添加失败，已缓存 ${res.data.cachedCount} 条链接`)
      if (res.data.submittedCount > 0) {
        fetchQuota(true)
        fetchTasks()
      }
      fetchCachedUrls()
    } else {
      ElMessage.error(res.data?.message || '任务添加失败')
    }
  } catch (e) {
    ElMessage.error('请求失败: ' + e.message)
  } finally {
    submitting.value = false
  }
}

// ===== BT Workflow =====
const handleTorrentFileChange = async (file) => {
  const rawFile = file.raw
  if (!rawFile) return
  if (!rawFile.name.toLowerCase().endsWith('.torrent')) {
    ElMessage.warning('请上传 .torrent 文件')
    return
  }
  submitting.value = true
  try {
    const res = await offlineApi.uploadAndParseTorrent(rawFile)
    if (res.success) {
      torrentUploadResult.value = res.data
      const parseResult = res.data.parse_result
      if (parseResult && parseResult.data) {
        const data = parseResult.data
        parsedTorrentInfo.value = {
          torrent_name: data.torrent_name,
          info_hash: data.info_hash,
          file_count: data.file_count,
          file_size: data.file_size
        }
        const list = data.torrent_filelist || []
        torrentFileList.value = list.map((f, i) => ({
          ...f,
          index: i,
          selected: f.wanted === 1
        }))
        updateSelection()
        btStep.value = 'parse'
        btForm.infoHash = data.info_hash
        btForm.torrentSha1 = res.data.torrent_sha1
        btForm.pickCode = res.data.pick_code
        ElMessage.success('种子解析成功')
      } else {
        ElMessage.error(parseResult?.message || '解析种子失败')
      }
    } else {
      ElMessage.error(res.message || '上传并解析种子失败')
    }
  } catch (e) {
    ElMessage.error('上传并解析种子失败: ' + e.message)
  } finally {
    submitting.value = false
  }
}

const toggleSelectAll = (val) => {
  torrentFileList.value.forEach(f => { f.selected = val })
  updateSelection()
}

const updateSelection = () => {
  selectedFileIndices.value = torrentFileList.value
    .filter(f => f.selected)
    .map(f => f.index)
  selectAllFiles.value = torrentFileList.value.length > 0 && 
    torrentFileList.value.every(f => f.selected)
}

const submitBtTask = async () => {
  if (selectedFileIndices.value.length === 0) {
    ElMessage.warning('请至少选择一个文件')
    return
  }
  submitting.value = true
  try {
    // Build save_path from selected directory path relative to root
    // e.g. "/云下载/电影" -> "云下载/电影"
    let savePath = selectedDirPath.value.replace(/^\//, '').trim()
    if (!savePath || savePath.includes('根目录')) {
      savePath = '云下载'
    }
    const payload = {
      info_hash: btForm.infoHash,
      wanted: selectedFileIndices.value.join(','),
      save_path: savePath,
      torrent_sha1: btForm.torrentSha1,
      pick_code: btForm.pickCode
    }
    const res = await offlineApi.addTaskBt(payload)
    if (res.success && res.data && res.data.state) {
      ElMessage.success('BT任务添加成功')
      resetBtWorkflow()
      fetchTasks()
      fetchQuota(true)
    } else {
      ElMessage.error(res.data?.message || '任务添加失败')
    }
  } catch (e) {
    ElMessage.error('请求失败: ' + e.message)
  } finally {
    submitting.value = false
  }
}

const resetBtWorkflow = () => {
  btStep.value = 'upload'
  parsedTorrentInfo.value = null
  torrentFileList.value = []
  selectedFileIndices.value = []
  selectAllFiles.value = false
  torrentUploadResult.value = null
  btForm.infoHash = ''
  btForm.torrentSha1 = ''
  btForm.pickCode = ''
}
</script>

<style lang="scss" scoped>
.offline-download {
  .page-header {
    display: flex;
    justify-content: space-between;
    align-items: center;
    margin-bottom: var(--space-8);
    flex-wrap: wrap;
    gap: var(--space-4);
    
    .header-text {
      .display-hero {
        margin: 0 0 var(--space-2) 0;
      }
    }
    
    .header-actions {
      display: flex;
      align-items: center;
      gap: var(--space-2);
    }
  }

  .quota-section {
    margin-bottom: var(--space-6);
  }

  .quota-card {
    .quota-list {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(300px, 1fr));
      gap: var(--space-5);
      
      .quota-item {
        .quota-name {
          font-weight: 500;
          margin-bottom: var(--space-2);
          color: var(--gray-900);
        }
        .quota-detail {
          display: flex;
          justify-content: space-between;
          font-size: 0.75rem;
          color: var(--gray-500);
          margin-top: var(--space-1);
        }
      }
    }
  }

  // Action buttons styled per Geist design system
  .btn-action-clear {
    background: var(--pure-white) !important;
    color: var(--color-error) !important;
    box-shadow: 0px 0px 0px 1px rgba(255, 91, 79, 0.3), rgba(0,0,0,0.04) 0px 2px 2px !important;
    border: none !important;
    
    &:hover {
      background: var(--color-error) !important;
      color: var(--pure-white) !important;
      box-shadow: 0px 0px 0px 1px var(--color-error) !important;
    }
    
    &:disabled {
      background: var(--gray-50) !important;
      color: var(--gray-400) !important;
      box-shadow: 0px 0px 0px 1px var(--gray-100) !important;
    }
  }
  
  .btn-action-delete {
    background: var(--pure-white) !important;
    color: var(--gray-600) !important;
    box-shadow: var(--shadow-border-light) !important;
    border: none !important;
    
    &:hover {
      background: var(--color-error-light) !important;
      color: var(--color-error) !important;
      box-shadow: 0px 0px 0px 1px rgba(255, 91, 79, 0.2) !important;
    }
    
    &:disabled {
      background: var(--gray-50) !important;
      color: var(--gray-400) !important;
      box-shadow: 0px 0px 0px 1px var(--gray-100) !important;
    }
  }

  .cache-list-card {
    .cache-status-badge {
      display: inline-flex;
      align-items: center;
      padding: 2px 8px;
      border-radius: var(--radius-sm);
      font-size: 0.75rem;
      font-weight: 500;
      
      &.cache-status-PENDING {
        background: var(--color-info-light);
        color: var(--color-info);
      }
      &.cache-status-FAILED {
        background: var(--color-error-light);
        color: #c73f35;
      }
      &.cache-status-SUBMITTED {
        background: var(--color-success-light);
        color: #16a34a;
      }
      &.cache-status-CANCELLED {
        background: var(--gray-100);
        color: var(--gray-500);
      }
    }
  }

  .task-list-card {
    .status-badge {
      display: inline-flex;
      align-items: center;
      padding: 2px 8px;
      border-radius: var(--radius-sm);
      font-size: 0.75rem;
      font-weight: 500;
      
      &.status--1 {
        background: var(--color-error-light);
        color: #c73f35;
      }
      &.status-0 {
        background: var(--color-info-light);
        color: var(--color-info);
      }
      &.status-1 {
        background: var(--badge-blue-bg);
        color: var(--badge-blue-text);
      }
      &.status-2 {
        background: var(--color-success-light);
        color: #16a34a;
      }
    }
    
    .progress-wrapper {
      display: flex;
      align-items: center;
      gap: var(--space-2);
      
      .vercel-progress {
        flex: 1;
        min-width: 60px;
      }
      
      .progress-text {
        font-size: 0.75rem;
        font-weight: 600;
        color: var(--link-blue);
        min-width: 36px;
        text-align: right;
      }
    }
  }

  .task-card {
    padding: var(--space-4);
    
    .task-tabs {
      :deep(.el-tabs__header) {
        margin-bottom: var(--space-4);
      }
      
      :deep(.el-tab-pane) {
        padding: 0 var(--space-2);
      }
    }
    
    .dir-selector {
      width: 100%;
    }
    
    .total-quota-info {
      color: var(--gray-500);
      font-size: 0.875rem;
    }
  }

  .bt-workflow {
    .bt-upload-area {
      .torrent-uploader {
        :deep(.el-upload) {
          width: 100%;
        }
        :deep(.el-upload-dragger) {
          width: 100%;
          padding: var(--space-10);
          border: 2px dashed var(--gray-100);
          border-radius: var(--radius-lg);
          background: var(--gray-50);
          transition: all var(--transition-base);
          
          &:hover {
            border-color: var(--link-blue);
            background: rgba(0, 114, 245, 0.02);
          }
        }
        
        .upload-inner {
          text-align: center;
        }
      }
    }
    
    .bt-parse-result {
      .torrent-meta {
        background: var(--gray-50);
        border-radius: var(--radius-md);
        padding: var(--space-4);
        margin-bottom: var(--space-5);
        
        .meta-grid {
          display: grid;
          grid-template-columns: repeat(auto-fill, minmax(200px, 1fr));
          gap: var(--space-4);
          
          .meta-item {
            display: flex;
            flex-direction: column;
            gap: var(--space-1);
            
            .meta-label {
              font-size: 0.75rem;
              font-weight: 500;
              color: var(--gray-500);
              text-transform: uppercase;
              letter-spacing: 0.05em;
            }
            
            .meta-value {
              font-size: 0.875rem;
              font-weight: 500;
              color: var(--gray-900);
            }
          }
        }
      }
      
      .file-list-section {
        .torrent-file-list {
          max-height: 360px;
          overflow-y: auto;
          border: 1px solid var(--gray-100);
          border-radius: var(--radius-md);
          padding: var(--space-2);
          
          .torrent-file-item {
            padding: var(--space-2) var(--space-3);
            border-radius: var(--radius-sm);
            transition: background var(--transition-fast);
            
            &:hover {
              background: var(--gray-50);
            }
            
            &.selected {
              background: rgba(0, 114, 245, 0.04);
            }
            
            :deep(.el-checkbox) {
              width: 100%;
              
              .el-checkbox__label {
                width: 100%;
                padding-left: var(--space-2);
              }
            }
            
            .file-item-content {
              display: flex;
              align-items: center;
              justify-content: space-between;
              gap: var(--space-3);
              
              .file-name {
                font-size: 0.875rem;
                color: var(--gray-900);
                flex: 1;
              }
              
              .file-size {
                font-size: 0.75rem;
                color: var(--gray-500);
                font-weight: 500;
                white-space: nowrap;
              }
            }
          }
        }
      }
    }
  }

  .cloud-dir-browser {
    border: 1px solid var(--color-border-light);
    border-radius: var(--radius-md);
    
    .dir-breadcrumb {
      display: flex;
      justify-content: space-between;
      align-items: center;
      padding: var(--space-3) var(--space-4);
      background-color: var(--gray-50);
      border-bottom: 1px solid var(--color-border-light);
      border-radius: var(--radius-md) var(--radius-md) 0 0;
    }
    
    .dir-list {
      max-height: 300px;
      overflow-y: auto;
      min-height: 150px;
      padding: var(--space-2);
      
      .dir-item {
        display: flex;
        align-items: center;
        gap: var(--space-2);
        padding: var(--space-3) var(--space-4);
        border-radius: var(--radius-sm);
        cursor: pointer;
        transition: background-color var(--transition-fast);
        
        &:hover { 
          background-color: var(--gray-50); 
        }
        &.selected { 
          background-color: rgba(0, 114, 245, 0.08); 
        }
        
        .dir-name { 
          flex: 1; 
          color: var(--gray-900);
        }
      }
    }
  }
}

@media (max-width: 768px) {
  .offline-download {
    .page-header {
      flex-direction: column;
      align-items: flex-start;
      
      .header-actions {
        width: 100%;
      }
    }
    
    .quota-list {
      grid-template-columns: 1fr;
    }
    
    .meta-grid {
      grid-template-columns: 1fr 1fr;
    }
  }
}
</style>
