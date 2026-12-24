<template>
  <div class="space-y-6">
    <!-- Page Header -->
    <div class="flex flex-wrap items-center justify-between gap-4 max-md:flex-col max-md:items-stretch">
      <div>
        <h1 class="text-2xl font-semibold tracking-heading text-gray-900">云下载任务</h1>
        <p class="text-sm text-gray-500 mt-1">115网盘离线任务管理与BT下载</p>
      </div>
      <div class="flex items-center gap-2 max-md:w-full">
        <GButton icon="RefreshCw" :disabled="cloud115Blocked" @click="fetchQuota(true)">刷新配额</GButton>
      </div>
    </div>

    <!-- Alerts -->
    <GAlert
      v-if="rateLimitStatus && rateLimitStatus.rateLimited"
      type="warning"
      :title="`⚠️ API风控中 - 剩余等待 ${rateLimitStatus.remainingSeconds} 秒`"
    >
      <div class="mt-1 flex flex-wrap items-center gap-3">
        <span>待处理请求: {{ rateLimitStatus.pendingCount }} 个</span>
        <GButton size="small" @click="clearRateLimit">手动清除风控</GButton>
        <GButton size="small" @click="clearPendingQueue">清除队列</GButton>
      </div>
    </GAlert>

    <GAlert
      v-if="cloud115Blocked"
      type="error"
      title="115账号异常：已暂停/跳过所有需要115接口的操作，请在手机App完成验证后在系统设置页解除"
    />

    <!-- Quota Info -->
    <div v-if="quotaInfo" class="g-card p-5">
      <div class="flex items-center justify-between mb-4">
        <h3 class="text-base font-semibold text-gray-900">离线配额信息</h3>
        <GTag :type="quotaInfo.state ? 'success' : 'danger'">{{ quotaInfo.state ? '正常' : '异常' }}</GTag>
      </div>
      <div class="grid grid-cols-[repeat(auto-fill,minmax(300px,1fr))] gap-5 max-md:grid-cols-1">
        <div v-for="(item, index) in quotaList" :key="index">
          <div class="text-sm font-medium text-gray-900 mb-2">{{ item.name }}</div>
          <div class="relative h-[18px] bg-gray-100 rounded-pill overflow-hidden">
            <div
              class="h-full rounded-pill transition-all duration-300"
              :class="{ exception: 'bg-ship', warning: 'bg-warning', success: 'bg-success' }[getProgressStatus(item)] || 'bg-success'"
              :style="{ width: calculatePercentage(item) + '%' }"
            ></div>
            <span
              class="absolute inset-0 flex items-center justify-center text-[11px] font-medium"
              :class="calculatePercentage(item) > 45 ? 'text-white' : 'text-gray-600'"
            >剩{{ item.surplus }}/总{{ item.count }}个</span>
          </div>
          <div class="flex justify-between text-xs text-gray-500 mt-1">
            <span v-if="item.expire_info && item.expire_info.length > 0">
              近期过期: {{ item.expire_info[0].surplus }}
            </span>
          </div>
        </div>
      </div>
    </div>

    <!-- Add Task Section -->
    <div class="g-card p-5">
      <GTabs v-model="activeTab" :tabs="[{ label: '链接下载', name: 'url' }, { label: 'BT种子下载', name: 'bt' }]">
        <!-- URL Download -->
        <div v-if="activeTab === 'url'" class="space-y-4">
          <div>
            <label class="g-label">下载链接 (支持HTTP/FTP/磁力链/电驴，每行一个)</label>
            <GTextarea
              v-model="urlForm.urls"
              :rows="6"
              placeholder="例如:&#10;magnet:?xt=urn:btih:xxxx&#10;https://example.com/file.zip"
            />
          </div>
          <div>
            <label class="g-label">保存目录</label>
            <div class="flex gap-2">
              <input
                :value="selectedDirPath"
                readonly
                placeholder="默认保存到云下载目录"
                class="flex-1 h-9 px-3 text-sm bg-gray-50 text-gray-900 placeholder:text-gray-400 rounded shadow-border-light cursor-pointer"
                @click="showDirBrowser"
              />
              <GButton @click="showDirBrowser">选择目录</GButton>
            </div>
          </div>
          <div class="flex flex-wrap items-center gap-3">
            <GButton type="primary" :loading="submitting" @click="submitUrlTask">提交任务</GButton>
            <GButton @click="urlForm.urls = ''">清空</GButton>
            <span v-if="totalQuota > 0" class="text-sm text-gray-500">
              本月配额：剩{{ totalSurplus }}/总{{ totalQuota }}个
            </span>
          </div>
        </div>

        <!-- BT Download -->
        <div v-else>
          <!-- Step 1: Upload Torrent -->
          <div v-if="btStep === 'upload'">
            <label
              class="flex flex-col items-center justify-center w-full px-4 py-10 rounded-lg bg-gray-50 border-2 border-dashed border-gray-100 cursor-pointer text-center transition-colors hover:border-link hover:bg-link/[0.02]"
              @dragover.prevent
              @drop.prevent="handleTorrentFileChange({ raw: $event.dataTransfer.files[0] })"
            >
              <input
                type="file"
                accept=".torrent"
                class="hidden"
                @change="handleTorrentFileChange({ raw: $event.target.files[0] }); $event.target.value = ''"
              />
              <LucideIcon name="FileUp" :size="40" class="text-gray-400 mb-3" />
              <span class="text-base text-gray-600">
                <span class="desktop-only-hint">拖拽 .torrent 文件到此处 或 </span><span class="text-link">点击选择</span>
              </span>
              <span class="text-sm text-gray-400 mt-2">支持解析种子文件并选择性下载</span>
            </label>
          </div>

          <!-- Step 2: Parse Result -->
          <div v-else-if="btStep === 'parse'">
            <div v-if="parsedTorrentInfo" class="bg-gray-50 rounded-md p-4 mb-5">
              <div class="grid grid-cols-[repeat(auto-fill,minmax(200px,1fr))] gap-4">
                <div class="flex flex-col gap-1">
                  <span class="text-xs font-medium text-gray-500 uppercase tracking-wider">种子名称</span>
                  <span class="text-sm font-medium text-gray-900 truncate">{{ parsedTorrentInfo.torrent_name }}</span>
                </div>
                <div class="flex flex-col gap-1">
                  <span class="text-xs font-medium text-gray-500 uppercase tracking-wider">Info Hash</span>
                  <span class="text-sm font-medium text-gray-900 font-mono break-all">{{ parsedTorrentInfo.info_hash }}</span>
                </div>
                <div class="flex flex-col gap-1">
                  <span class="text-xs font-medium text-gray-500 uppercase tracking-wider">文件数</span>
                  <span class="text-sm font-medium text-gray-900">{{ parsedTorrentInfo.file_count }} 个</span>
                </div>
                <div class="flex flex-col gap-1">
                  <span class="text-xs font-medium text-gray-500 uppercase tracking-wider">总大小</span>
                  <span class="text-sm font-medium text-gray-900">{{ formatSize(parsedTorrentInfo.file_size) }}</span>
                </div>
              </div>
            </div>

            <div v-if="torrentFileList.length > 0">
              <div class="flex items-center justify-between mb-3">
                <span class="text-base font-semibold text-gray-900">文件列表</span>
                <GCheckbox v-model="selectAllFiles" @change="toggleSelectAll">
                  全选 ({{ selectedFileIndices.length }}/{{ torrentFileList.length }})
                </GCheckbox>
              </div>
              <div class="max-h-[360px] overflow-y-auto rounded-md shadow-border-light p-2">
                <div
                  v-for="(file, index) in torrentFileList"
                  :key="index"
                  class="px-3 py-2 rounded-sm transition-colors hover:bg-gray-50"
                  :class="{ 'bg-link/[0.04]': selectedFileIndices.includes(index) }"
                >
                  <GCheckbox v-model="file.selected" class="w-full" @change="updateSelection">
                    <div class="flex items-center justify-between gap-3 w-full">
                      <span class="flex-1 text-sm text-gray-900 truncate">{{ file.path }}</span>
                      <span class="text-xs text-gray-500 font-medium whitespace-nowrap">{{ formatSize(file.size) }}</span>
                    </div>
                  </GCheckbox>
                </div>
              </div>
            </div>

            <div class="mt-5 space-y-4">
              <div>
                <label class="g-label">保存目录</label>
                <div class="flex gap-2">
                  <input
                    :value="selectedDirPath"
                    readonly
                    placeholder="默认保存到云下载目录"
                    class="flex-1 h-9 px-3 text-sm bg-gray-50 text-gray-900 placeholder:text-gray-400 rounded shadow-border-light cursor-pointer"
                    @click="showDirBrowser"
                  />
                  <GButton @click="showDirBrowser">选择目录</GButton>
                </div>
              </div>
              <div class="flex flex-wrap gap-3">
                <GButton
                  type="primary"
                  :loading="submitting"
                  :disabled="cloud115Blocked || selectedFileIndices.length === 0"
                  @click="submitBtTask"
                >
                  提交BT任务 ({{ selectedFileIndices.length }} 个文件)
                </GButton>
                <GButton @click="resetBtWorkflow">重新选择种子</GButton>
              </div>
            </div>
          </div>
        </div>
      </GTabs>
    </div>

    <!-- Cached Failed URL List -->
    <div class="g-card p-5">
      <div class="flex flex-wrap items-center justify-between gap-3 mb-4">
        <div class="flex items-center gap-3">
          <h3 class="text-base font-semibold text-gray-900">待重提链接</h3>
          <span v-if="cacheTotal > 0" class="text-sm text-gray-500">共 {{ cacheTotal }} 条</span>
        </div>
        <div class="flex items-center gap-2">
          <GButton size="small" icon="RefreshCw" :loading="cacheLoading" @click="fetchCachedUrls" />
          <GButton
            size="small"
            type="primary"
            icon="RotateCw"
            :loading="retryingCache"
            :disabled="cloud115Blocked || cacheItems.length === 0"
            @click="retryAllCachedUrls"
          >全部重提</GButton>
        </div>
      </div>
      <GTable
        card-on-mobile
        :data="cacheItems"
        :columns="[
          { key: 'url', label: '链接', slot: 'url', cardPriority: 'primary' },
          { key: 'status', label: '状态', width: '100px', slot: 'status' },
          { key: 'savePath', label: '保存目录', slot: 'savePath' },
          { key: 'retryCount', label: '重试', width: '80px' },
          { key: 'lastError', label: '失败原因', slot: 'lastError' },
          { key: 'updatedTime', label: '更新时间', width: '160px', slot: 'updatedTime' },
          { key: 'ops', label: '操作', width: '150px', slot: 'ops' }
        ]"
        :loading="cacheLoading"
        empty-text="暂无待重提链接"
      >
        <template #cell-url="{ row }">
          <div class="flex items-center gap-2 min-w-0">
            <LucideIcon name="Link" :size="16" class="text-gray-500 shrink-0" />
            <span class="truncate" :title="row.url">{{ row.url }}</span>
          </div>
        </template>
        <template #cell-status="{ row }">
          <GTag :type="{ PENDING: 'blue', FAILED: 'danger', SUBMITTED: 'success', CANCELLED: 'info' }[row.status] || 'info'">
            {{ getCacheStatusText(row.status) }}
          </GTag>
        </template>
        <template #cell-savePath="{ row }">
          <span class="block truncate text-gray-500" :title="row.savePath">{{ row.savePath || '默认目录' }}</span>
        </template>
        <template #cell-lastError="{ row }">
          <span class="block truncate text-gray-500" :title="row.lastError">{{ row.lastError || '-' }}</span>
        </template>
        <template #cell-updatedTime="{ row }">
          <span class="text-gray-500">{{ formatDate(row.updatedTime) }}</span>
        </template>
        <template #cell-ops="{ row }">
          <div class="flex items-center gap-2">
            <GButton
              size="small"
              icon="RotateCw"
              class="max-md:h-11 max-md:w-11"
              :loading="retryingCacheId === row.id"
              :disabled="cloud115Blocked"
              @click="retryCachedUrl(row)"
            />
            <button
              type="button"
              class="w-8 h-8 max-md:w-11 max-md:h-11 inline-flex items-center justify-center rounded bg-white shadow-border-light text-gray-500 hover:bg-danger-light hover:text-danger-text transition-colors"
              @click="cancelCachedUrl(row)"
            >
              <LucideIcon name="X" :size="14" />
            </button>
          </div>
        </template>
      </GTable>
      <div v-if="cacheTotal > cachePageSize" class="pt-4 flex justify-end">
        <GPagination
          v-model="cachePage"
          v-model:page-size="cachePageSize"
          :total="cacheTotal"
          layout="prev, pager, next"
          @change="fetchCachedUrls"
        />
      </div>
    </div>

    <!-- Task List -->
    <div class="g-card p-5">
      <div class="flex flex-wrap items-center justify-between gap-3 mb-4">
        <div class="flex items-center gap-3">
          <h3 class="text-base font-semibold text-gray-900">任务列表</h3>
          <span v-if="taskTotal > 0" class="text-sm text-gray-500">共 {{ taskTotal }} 个任务</span>
        </div>
        <div class="flex items-center gap-2">
          <GButton size="small" icon="RefreshCw" :loading="tasksLoading" @click="fetchTasks" />
          <GDropdown
            :items="[
              { label: '清空已完成', command: '0' },
              { label: '清空全部', command: '1', divided: true },
              { label: '清空失败', command: '2' },
              { label: '清空进行中', command: '3' },
              { label: '清空已完成并删除源文件', command: '4' },
              { label: '清空全部并删除源文件', command: '5' }
            ]"
            placement="bottom-end"
            @command="handleClearCommand"
          >
            <template #trigger>
              <GButton size="small" icon="Trash2" :disabled="cloud115Blocked || tasks.length === 0">清空</GButton>
            </template>
          </GDropdown>
        </div>
      </div>
      <GTable
        card-on-mobile
        :data="tasks"
        :columns="[
          { key: 'name', label: '任务名称', slot: 'name', cardPriority: 'primary' },
          { key: 'status', label: '状态', width: '110px', slot: 'status' },
          { key: 'progress', label: '进度', width: '160px', slot: 'progress' },
          { key: 'size', label: '大小', width: '100px', slot: 'size' },
          { key: 'add_time', label: '添加时间', width: '150px', slot: 'add_time' },
          { key: 'ops', label: '操作', width: '120px', slot: 'ops' }
        ]"
        :loading="tasksLoading"
        empty-text="暂无任务"
      >
        <template #cell-name="{ row }">
          <div class="flex items-center gap-2 min-w-0">
            <LucideIcon v-if="row.status === 1" name="Download" :size="16" class="text-link shrink-0" />
            <LucideIcon v-else-if="row.status === 2" name="CheckCircle2" :size="16" class="text-success shrink-0" />
            <LucideIcon v-else-if="row.status === -1" name="XCircle" :size="16" class="text-danger-text shrink-0" />
            <LucideIcon v-else name="Clock" :size="16" class="text-gray-400 shrink-0" />
            <span class="truncate" :title="row.name">{{ row.name }}</span>
          </div>
        </template>
        <template #cell-status="{ row }">
          <GTag :type="{ '-1': 'danger', '0': 'blue', '1': 'blue', '2': 'success' }[String(row.status)] || 'info'">
            {{ getStatusText(row.status) }}
          </GTag>
        </template>
        <template #cell-progress="{ row }">
          <GProgress v-if="row.status === 1" :percentage="row.percentDone || 0" />
          <span v-else class="text-gray-400">-</span>
        </template>
        <template #cell-size="{ row }">
          <span class="text-gray-500">{{ formatSize(row.size) }}</span>
        </template>
        <template #cell-add_time="{ row }">
          <span class="text-gray-500">{{ formatDate(row.add_time * 1000) }}</span>
        </template>
        <template #cell-ops="{ row }">
          <GDropdown
            :items="[
              { label: '仅删除任务', command: 'task_only' },
              { label: '删除任务及源文件', command: 'with_source', divided: true }
            ]"
            placement="bottom-end"
            @command="(cmd) => handleTaskAction(row, cmd)"
          >
            <template #trigger>
              <GButton size="small" icon="Trash2" :disabled="cloud115Blocked">删除</GButton>
            </template>
          </GDropdown>
        </template>
      </GTable>
      <div v-if="taskPageCount > 1" class="pt-4 flex justify-end">
        <GPagination
          v-model="taskPage"
          :total="taskPageCount * 20"
          layout="prev, pager, next"
          @change="fetchTasks"
        />
      </div>
    </div>

    <!-- Directory Browser Dialog -->
    <GDialog v-model="dirBrowserVisible" title="选择保存目录" width="600px">
      <div class="rounded-md shadow-border-light">
        <div class="flex items-center justify-between gap-2 px-4 py-3 bg-gray-50 rounded-t-md shadow-[0_1px_0_0_rgba(0,0,0,0.08)]">
          <div class="flex flex-wrap items-center gap-1 text-sm min-w-0">
            <button
              type="button"
              class="inline-flex items-center gap-1 text-gray-600 hover:text-link transition-colors"
              @click="navigateToDir('0')"
            >
              <LucideIcon name="Home" :size="14" /> 根目录
            </button>
            <template v-for="(item, index) in currentPathStack" :key="item.id">
              <span class="text-gray-400">/</span>
              <button
                type="button"
                class="text-gray-600 hover:text-link transition-colors truncate"
                @click="navigateToDir(item.id, index)"
              >{{ item.name }}</button>
            </template>
          </div>
          <GButton size="small" icon="RefreshCw" :loading="loadingDirs" @click="loadDirectories(currentParentId)" />
        </div>
        <div class="relative max-h-[300px] min-h-[150px] overflow-y-auto p-2">
          <div v-if="loadingDirs" class="absolute inset-0 z-10 flex items-center justify-center bg-white/70">
            <GSpin />
          </div>
          <div
            v-for="dir in currentDirs"
            :key="dir.fid"
            class="flex items-center gap-2 px-4 py-3 rounded-sm cursor-pointer transition-colors hover:bg-gray-50"
            :class="{ 'bg-link/[0.08]': selectedDirId === dir.fid }"
            @click="selectDir(dir)"
            @dblclick="enterDir(dir)"
          >
            <LucideIcon name="FolderOpen" :size="18" class="text-gray-500 shrink-0" />
            <span class="flex-1 text-gray-900 truncate">{{ dir.fn }}</span>
          </div>
          <GEmpty v-if="currentDirs.length === 0 && !loadingDirs" description="没有子目录" />
        </div>
      </div>
      <template #footer>
        <GButton @click="dirBrowserVisible = false">取消</GButton>
        <GButton type="primary" :disabled="!selectedDirId" @click="confirmDirSelection">确定</GButton>
      </template>
    </GDialog>
  </div>
</template>

<script setup>
import { ref, reactive, onMounted, onUnmounted, computed, watch } from 'vue'
import { toast } from '@/utils/toast'
import { confirmDialog } from '@/utils/confirm'
import {
  GAlert, GButton, GCheckbox, GDialog, GDropdown, GEmpty, GPagination, GProgress,
  GSpin, GTable, GTabs, GTag, GTextarea
} from '@/components/ui'
import LucideIcon from '@/components/LucideIcon'
import { offlineApi } from '@/api/offline'
import { cacheApi } from '@/api/cache'
import { syncApi } from '@/api/sync'
import { formatSize, formatDate } from '@/utils/format'
import { usePageRefresh } from '@/composables/usePageRefresh'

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
// 顶栏刷新：额度 + 任务 + 缓存地址
usePageRefresh(() => Promise.all([fetchQuota(), fetchTasks(), fetchCachedUrls()]))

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
    await confirmDialog(
      `确定要${actionText} "${row.name}" 吗？`,
      '删除确认',
      { confirmButtonText: '删除', cancelButtonText: '取消', type: 'warning' }
    )
    const res = await offlineApi.deleteTask(row.info_hash, delSourceFile)
    if (res.success && res.data && res.data.state) {
      toast.success('删除成功')
      fetchTasks()
    } else {
      toast.error(res.data?.message || '删除失败')
    }
  } catch (e) {
    if (e !== 'cancel') {
      console.error('删除任务失败', e)
      toast.error('删除失败')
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
    await confirmDialog(
      `确定要${labels[flag]}吗？此操作不可恢复。`,
      '清空确认',
      { confirmButtonText: '确定', cancelButtonText: '取消', type: 'warning' }
    )
    const res = await offlineApi.clearTasks(flag)
    if (res.success && res.data && res.data.state) {
      toast.success('清空成功')
      fetchTasks()
      fetchQuota(true)
    } else {
      toast.error(res.data?.message || '清空失败')
    }
  } catch (e) {
    if (e !== 'cancel') {
      console.error('清空任务失败', e)
      toast.error('清空失败')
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
      toast.success('重提成功')
      fetchCachedUrls()
      fetchTasks()
      fetchQuota(true)
    } else {
      toast.warning('重提未成功，链接仍保留在缓存中')
      fetchCachedUrls()
    }
  } catch (error) {
    toast.error('重提失败: ' + error.message)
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
        toast.warning(`已提交 ${submitted} 条，失败 ${failed} 条`)
      } else {
        toast.success(`已提交 ${submitted} 条`)
      }
      fetchCachedUrls()
      fetchTasks()
      fetchQuota(true)
    }
  } catch (error) {
    toast.error('批量重提失败: ' + error.message)
  } finally {
    retryingCache.value = false
  }
}

const cancelCachedUrl = async (row) => {
  try {
    await confirmDialog(
      '确定要移除这条待重提链接吗？',
      '移除确认',
      { confirmButtonText: '移除', cancelButtonText: '取消', type: 'warning' }
    )
    const res = await offlineApi.cancelCachedUrl(row.id)
    if (res.success) {
      toast.success('已移除')
      fetchCachedUrls()
    }
  } catch (e) {
    if (e !== 'cancel') {
      console.error('移除缓存链接失败', e)
      toast.error('移除失败')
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
    toast.success('风控状态已清除')
    fetchRateLimitStatus()
  } catch (error) {}
}

const clearPendingQueue = async () => {
  try {
    const res = await syncApi.clearPendingQueue()
    if (res.success) {
      toast.success(res.message)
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
    toast.warning('请输入下载链接')
    return
  }
  submitting.value = true
  try {
    const validUrls = urlForm.urls.split('\n').map(u => u.trim()).filter(u => u).join('\n')
    const res = await offlineApi.addTaskUrls(validUrls, selectedDirId.value)
    if (res.success && res.data && res.data.state) {
      toast.success('链接任务添加成功')
      urlForm.urls = ''
      fetchQuota(true)
      fetchTasks()
      fetchCachedUrls()
    } else if (res.success && res.data && res.data.cachedCount > 0) {
      toast.warning(res.data.message || `任务添加失败，已缓存 ${res.data.cachedCount} 条链接`)
      if (res.data.submittedCount > 0) {
        fetchQuota(true)
        fetchTasks()
      }
      fetchCachedUrls()
    } else {
      toast.error(res.data?.message || '任务添加失败')
    }
  } catch (e) {
    toast.error('请求失败: ' + e.message)
  } finally {
    submitting.value = false
  }
}

// ===== BT Workflow =====
const handleTorrentFileChange = async (file) => {
  const rawFile = file.raw
  if (!rawFile) return
  if (!rawFile.name.toLowerCase().endsWith('.torrent')) {
    toast.warning('请上传 .torrent 文件')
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
        toast.success('种子解析成功')
      } else {
        toast.error(parseResult?.message || '解析种子失败')
      }
    } else {
      toast.error(res.message || '上传并解析种子失败')
    }
  } catch (e) {
    toast.error('上传并解析种子失败: ' + e.message)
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
    toast.warning('请至少选择一个文件')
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
      toast.success('BT任务添加成功')
      resetBtWorkflow()
      fetchTasks()
      fetchQuota(true)
    } else {
      toast.error(res.data?.message || '任务添加失败')
    }
  } catch (e) {
    toast.error('请求失败: ' + e.message)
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
