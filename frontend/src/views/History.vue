<template>
  <div class="space-y-6">
    <!-- Page Header -->
    <div class="flex items-start justify-between flex-wrap gap-4">
      <div class="flex-1 min-w-0">
        <h1 class="text-2xl font-semibold tracking-heading text-gray-900">历史记录</h1>
        <p class="text-sm text-gray-500 mt-2">查看所有同步、排重、云下载等操作记录</p>
      </div>
      <GButton class="md:hidden" type="primary" icon="Filter" @click="showMobileFilters = !showMobileFilters">筛选</GButton>
    </div>

    <!-- Mobile Filters -->
    <div v-if="showMobileFilters" class="md:hidden g-card p-4">
      <div class="grid grid-cols-2 gap-3 mb-4">
        <GSelect
          v-model="sourceFilter"
          placeholder="记录类型"
          clearable
          :options="[
            { label: '全部记录', value: null },
            { label: '文件同步', value: 'SYNC' },
            { label: '文件排重', value: 'DUPLICATE' },
            { label: '云下载', value: 'CLOUD' },
            { label: 'STRM', value: 'VIDEO_STRM' },
            { label: 'Emby', value: 'EMBY' },
            { label: '文件管理', value: 'FILEMGMT' },
            { label: '回收站', value: 'RECYCLE_BIN' },
            { label: '小说采集', value: 'NOVEL_CRAWL' },
            { label: '小说阅读', value: 'NOVEL_READ' },
            { label: 'Reader推送', value: 'READER_SYNC' },
            { label: 'Windows客户端', value: 'CLIENT' }
          ]"
        />
        <GSelect
          v-model="selectedTaskKey"
          placeholder="选择任务"
          clearable
          :options="tasks.map(t => ({ label: t.taskName, value: t._key, key: t._key }))"
          @change="handleTaskChange"
        />
        <GSelect
          v-model="selectedOperationType"
          placeholder="操作类型"
          clearable
          :options="availableOperationTypes"
        />
        <GSelect
          v-model="selectedStatus"
          placeholder="状态"
          clearable
          :options="[
            { label: '成功', value: 'SUCCESS' },
            { label: '失败', value: 'FAILED' },
            { label: '跳过', value: 'SKIPPED' }
          ]"
        />
      </div>
      <div class="flex gap-2">
        <GButton class="flex-1" type="primary" icon="Search" @click="fetchHistory">查询</GButton>
        <GButton class="flex-1" icon="RefreshCw" :loading="refreshing" @click="handleRefresh">刷新</GButton>
        <GButton class="flex-1" type="danger" icon="Trash2" @click="clearHistory">清空</GButton>
      </div>
    </div>

    <!-- Desktop Filter Bar -->
    <div class="hidden md:flex g-card px-5 py-4 items-center justify-between flex-wrap gap-4">
      <div class="flex items-center gap-3 flex-wrap">
        <div class="w-[140px]">
          <GSelect
            v-model="sourceFilter"
            placeholder="记录类型"
            clearable
            :options="[
              { label: '全部记录', value: null },
              { label: '文件同步', value: 'SYNC' },
              { label: '文件排重', value: 'DUPLICATE' },
              { label: '云下载', value: 'CLOUD' },
              { label: 'STRM', value: 'VIDEO_STRM' },
              { label: 'Emby', value: 'EMBY' },
              { label: '文件管理', value: 'FILEMGMT' },
              { label: '回收站', value: 'RECYCLE_BIN' },
              { label: '小说采集', value: 'NOVEL_CRAWL' },
              { label: '小说阅读', value: 'NOVEL_READ' },
              { label: 'Reader推送', value: 'READER_SYNC' },
              { label: 'Windows客户端', value: 'CLIENT' }
            ]"
          />
        </div>
        <div class="w-[180px]">
          <GSelect
            v-model="selectedTaskKey"
            placeholder="选择任务"
            clearable
            :options="tasks.map(t => ({ label: t.taskName, value: t._key, key: t._key }))"
            @change="handleTaskChange"
          />
        </div>
        <div class="w-[140px]">
          <GSelect
            v-model="selectedOperationType"
            placeholder="操作类型"
            clearable
            :options="availableOperationTypes"
          />
        </div>
        <div class="w-[100px]">
          <GSelect
            v-model="selectedStatus"
            placeholder="状态"
            clearable
            :options="[
              { label: '成功', value: 'SUCCESS' },
              { label: '失败', value: 'FAILED' },
              { label: '跳过', value: 'SKIPPED' }
            ]"
          />
        </div>
        <div class="flex items-center gap-1.5">
          <div class="w-[140px]">
            <GInput
              type="date"
              :model-value="dateRange?.[0] || ''"
              @update:model-value="dateRange = [$event, dateRange?.[1] || '']"
            />
          </div>
          <span class="text-sm text-gray-400">至</span>
          <div class="w-[140px]">
            <GInput
              type="date"
              :model-value="dateRange?.[1] || ''"
              @update:model-value="dateRange = [dateRange?.[0] || '', $event]"
            />
          </div>
        </div>
      </div>
      <div class="flex items-center gap-2">
        <GButton type="primary" icon="Search" @click="fetchHistory">查询</GButton>
        <GButton icon="RefreshCw" :loading="refreshing" @click="handleRefresh">刷新</GButton>
        <GButton icon="Download" @click="exportCsv">导出CSV</GButton>
        <GButton type="danger" icon="Trash2" @click="clearHistory">清空</GButton>
      </div>
    </div>

    <!-- 统计信息 -->
    <div class="grid grid-cols-1 sm:grid-cols-3 gap-4" v-if="selectedTaskId && stats">
      <div class="g-card p-4 flex items-center gap-3">
        <div class="w-10 h-10 rounded-md bg-success-light text-success-text flex items-center justify-center shrink-0">
          <LucideIcon name="CheckCircle" :size="20" />
        </div>
        <div>
          <div class="text-xs text-gray-500">成功</div>
          <div class="text-xl font-semibold tracking-tight16 text-success-text">{{ stats.successCount }}</div>
        </div>
      </div>
      <div class="g-card p-4 flex items-center gap-3">
        <div class="w-10 h-10 rounded-md bg-danger-light text-danger-text flex items-center justify-center shrink-0">
          <LucideIcon name="XCircle" :size="20" />
        </div>
        <div>
          <div class="text-xs text-gray-500">失败</div>
          <div class="text-xl font-semibold tracking-tight16 text-danger-text">{{ stats.failedCount }}</div>
        </div>
      </div>
      <div class="g-card p-4 flex items-center gap-3">
        <div class="w-10 h-10 rounded-md bg-badge-blue-bg text-badge-blue-text flex items-center justify-center shrink-0">
          <LucideIcon name="SkipForward" :size="20" />
        </div>
        <div>
          <div class="text-xs text-gray-500">跳过</div>
          <div class="text-xl font-semibold tracking-tight16 text-gray-500">{{ stats.skippedCount }}</div>
        </div>
      </div>
    </div>

    <!-- Mobile History List -->
    <div class="md:hidden space-y-3">
      <div v-for="row in historyList" :key="row.id" class="g-card p-4">
        <div class="flex justify-between items-center mb-3 pb-3 shadow-[0_1px_0_0_rgba(0,0,0,0.08)]">
          <span class="font-semibold text-gray-900 text-sm break-all flex-1 mr-2">{{ row.fileName }}</span>
          <GTag :type="row.status === 'SUCCESS' ? 'success' : (row.status === 'FAILED' ? 'danger' : 'info')">
            {{ row.status }}
          </GTag>
        </div>
        <div>
          <div class="flex justify-between items-center mb-2 text-[13px]">
            <span class="text-gray-500">操作</span>
            <GTag :type="getOperationTypeColor(row.operationType) === 'primary' ? 'blue' : getOperationTypeColor(row.operationType)">{{ getOperationTypeLabel(row.operationType) }}</GTag>
          </div>
          <div class="flex justify-between items-center mb-2 text-[13px]">
            <span class="text-gray-500">来源</span>
            <GTag :type="getSourceTagType(row.source) === 'primary' ? 'blue' : getSourceTagType(row.source)">
              {{ getSourceLabel(row.source) }}
            </GTag>
          </div>
          <div class="flex justify-between items-center mb-2 text-[13px]">
            <span class="text-gray-500">大小</span>
            <span class="text-gray-600">{{ formatSizeCell(row) }}</span>
          </div>
          <div class="flex justify-between items-center mb-2 text-[13px]">
            <span class="text-gray-500">时间</span>
            <span class="text-gray-600">{{ formatTime(row.operationTime) }}</span>
          </div>
          <div v-if="row.errorMessage" class="mt-2 px-3 py-2 text-danger-text text-xs bg-danger-light rounded-sm">{{ formatExecutionInfo(row.errorMessage) }}</div>
        </div>
      </div>
    </div>

    <!-- 历史记录表格 (Desktop) -->
    <div class="hidden md:block g-card overflow-hidden">
      <div class="overflow-x-auto">
        <table class="w-full border-collapse">
          <thead>
            <tr class="bg-gray-50 shadow-[0_1px_0_0_rgba(0,0,0,0.08)]">
              <th class="px-3 py-2.5 text-[11px] uppercase tracking-wider font-semibold text-gray-500 text-left whitespace-nowrap w-[100px]">类型</th>
              <th class="px-3 py-2.5 text-[11px] uppercase tracking-wider font-semibold text-gray-500 text-left whitespace-nowrap">文件名</th>
              <th class="px-3 py-2.5 text-[11px] uppercase tracking-wider font-semibold text-gray-500 text-left whitespace-nowrap w-[140px]">云厂商</th>
              <th class="px-3 py-2.5 text-[11px] uppercase tracking-wider font-semibold text-gray-500 text-left whitespace-nowrap w-[120px]">账号</th>
              <th class="px-3 py-2.5 text-[11px] uppercase tracking-wider font-semibold text-gray-500 text-left whitespace-nowrap w-[120px]">操作类型</th>
              <th class="px-3 py-2.5 text-[11px] uppercase tracking-wider font-semibold text-gray-500 text-left whitespace-nowrap">本地路径</th>
              <th class="px-3 py-2.5 text-[11px] uppercase tracking-wider font-semibold text-gray-500 text-left whitespace-nowrap">云端路径</th>
              <th class="px-3 py-2.5 text-[11px] uppercase tracking-wider font-semibold text-gray-500 text-left whitespace-nowrap w-[100px]">大小</th>
              <th class="px-3 py-2.5 text-[11px] uppercase tracking-wider font-semibold text-gray-500 text-left whitespace-nowrap w-[100px]">状态</th>
              <th class="px-3 py-2.5 text-[11px] uppercase tracking-wider font-semibold text-gray-500 text-left whitespace-nowrap">执行信息</th>
              <th class="px-3 py-2.5 text-[11px] uppercase tracking-wider font-semibold text-gray-500 text-left whitespace-nowrap w-[180px]">操作时间</th>
              <th class="px-3 py-2.5 text-[11px] uppercase tracking-wider font-semibold text-gray-500 text-left whitespace-nowrap w-[100px]">耗时(ms)</th>
            </tr>
          </thead>
          <tbody>
            <tr v-if="!historyList.length">
              <td colspan="12">
                <GEmpty description="暂无数据" />
              </td>
            </tr>
            <tr
              v-for="row in historyList"
              :key="row.id"
              class="hover:bg-gray-50 transition-colors shadow-[0_1px_0_0_rgba(0,0,0,0.08)]"
            >
              <td class="px-3 py-2.5">
                <GTag :type="getSourceTagType(row.source) === 'primary' ? 'blue' : getSourceTagType(row.source)">
                  {{ getSourceLabel(row.source) }}
                </GTag>
              </td>
              <td class="px-3 py-2.5 text-sm text-gray-600">
                <span class="block max-w-[220px] truncate" :title="row.fileName">{{ row.fileName }}</span>
              </td>
              <td class="px-3 py-2.5 text-sm text-gray-600">{{ getProviderLabel(row.provider) }}</td>
              <td class="px-3 py-2.5 text-sm text-gray-600">{{ getAccountName(row.cloudAccountId) }}</td>
              <td class="px-3 py-2.5">
                <GTag :type="getOperationTypeColor(row.operationType) === 'primary' ? 'blue' : getOperationTypeColor(row.operationType)">
                  {{ getOperationTypeLabel(row.operationType) }}
                </GTag>
              </td>
              <td class="px-3 py-2.5 text-sm text-gray-600">
                <span class="block max-w-[180px] truncate" :title="row.localPath">{{ row.localPath }}</span>
              </td>
              <td class="px-3 py-2.5 text-sm text-gray-600">
                <span class="block max-w-[180px] truncate" :title="row.cloudPath">{{ row.cloudPath }}</span>
              </td>
              <td class="px-3 py-2.5 text-sm text-gray-600 whitespace-nowrap">{{ formatSizeCell(row) }}</td>
              <td class="px-3 py-2.5">
                <GTag :type="row.status === 'SUCCESS' ? 'success' : (row.status === 'FAILED' ? 'danger' : 'info')">
                  {{ row.status }}
                </GTag>
              </td>
              <td class="px-3 py-2.5 text-sm text-gray-600">
                <span class="block max-w-[180px] truncate" :title="formatExecutionInfo(row.errorMessage)">{{ formatExecutionInfo(row.errorMessage) }}</span>
              </td>
              <td class="px-3 py-2.5 text-sm text-gray-600 whitespace-nowrap">{{ formatTime(row.operationTime) }}</td>
              <td class="px-3 py-2.5 text-sm text-gray-600">{{ row.durationMs }}</td>
            </tr>
          </tbody>
        </table>
      </div>

      <div class="flex items-center justify-end gap-3 flex-wrap px-5 py-4 shadow-[0_-1px_0_0_rgba(0,0,0,0.08)]">
        <div class="w-28">
          <GSelect
            v-model="pageSize"
            size="small"
            :options="[
              { label: '10 条/页', value: 10 },
              { label: '20 条/页', value: 20 },
              { label: '50 条/页', value: 50 },
              { label: '100 条/页', value: 100 }
            ]"
          />
        </div>
        <GPagination
          v-model="currentPage"
          v-model:page-size="pageSize"
          :total="totalItems"
          layout="total, prev, pager, next"
          @change="fetchHistory"
        />
        <div class="flex items-center gap-1 text-sm text-gray-500">
          跳至
          <div class="w-14">
            <GInput
              size="small"
              @enter="(p) => { const n = parseInt(p); if (n > 0) { currentPage = Math.min(n, Math.max(1, Math.ceil(totalItems / pageSize))); fetchHistory() } }"
            />
          </div>
          页
        </div>
      </div>
    </div>
  </div>
</template>

<script setup>
import { ref, onMounted, watch, computed } from 'vue'
import { toast } from '@/utils/toast'
import { confirmDialog } from '@/utils/confirm'
import { GButton, GEmpty, GInput, GPagination, GSelect, GTag } from '@/components/ui'
import dayjs from 'dayjs'
import { historyApi } from '@/api/history'
import { clientApi } from '@/api/clients'
import { syncApi } from '@/api/sync'
import { duplicateApi } from '@/api/duplicate'
import { videoStrmApi } from '@/api/videoStrm'
import { embyAccountsApi } from '@/api/embyAccounts'
import { authApi } from '@/api/auth'
import { cloudAccountsApi } from '@/api/cloudAccounts'
import LucideIcon from '@/components/LucideIcon'
import { usePageRefresh } from '@/composables/usePageRefresh'

const tasks = ref([])
const sourceFilter = ref(null)
const selectedTaskKey = ref(null)
const selectedTaskId = ref(null)
const selectedTaskSource = ref(null)
const selectedOperationType = ref(null)
const selectedStatus = ref(null)
const dateRange = ref(null)
const historyList = ref([])
const stats = ref(null)
const currentPage = ref(1)
const pageSize = ref(20)
const totalItems = ref(0)
const refreshing = ref(false)
const showMobileFilters = ref(false)
const accountMap = ref({}) // cloudAccountId -> accountName
const clientDevices = ref([])
let tasksRequestSeq = 0
let historyRequestSeq = 0
let statsRequestSeq = 0

const makeTask = (task, source, taskName = task.taskName) => ({
  ...task,
  taskName,
  _source: source,
  // 任务 ID 在不同历史表中可能重复，筛选值必须包含来源。
  _key: `${source}:${String(task.id)}`
})

const getAccountName = (cloudAccountId) => {
  if (!cloudAccountId) return '-'
  return accountMap.value[cloudAccountId] || cloudAccountId
}

const getProviderLabel = (provider) => {
  if (!provider) return '-'
  const labels = {
    'CLOUD115': '115网盘',
    '115': '115网盘',
    'BAIDU_PAN': '百度网盘',
    'ALIYUN_OSS': '阿里云OSS',
    'TENCENT_COS': '腾讯云COS',
    'AWS_S3': 'AWS S3',
    'EMBY': 'Emby',
  }
  return labels[provider] || provider
}

const fetchAccounts = async () => {
  try {
    const map = {}
    // 加载OAuth账户 (115网盘、百度网盘等)
    const oauthRes = await authApi.getAccounts()
    if (oauthRes.success && oauthRes.data) {
      for (const token of oauthRes.data) {
        if (token.id) {
          map[token.id] = token.accountName || token.accountId || token.id
        }
      }
    }
    // 加载云存储账户 (阿里云OSS、腾讯COS、AWS S3等)
    const cloudRes = await cloudAccountsApi.list()
    if (cloudRes.success && cloudRes.data) {
      for (const acc of cloudRes.data) {
        if (acc.id) {
          map[acc.id] = acc.name || acc.id
        }
      }
    }
    accountMap.value = map
  } catch (error) {
    console.error('获取账户列表失败', error)
  }
}

// 小说采集/阅读记录的 fileSize 实际是字数，按「字」展示，别显示成 4.88 KB
const formatSizeCell = (row) => {
  if (row?.source === 'NOVEL_CRAWL' || row?.source === 'NOVEL_READ') {
    const words = Number(row.fileSize)
    return Number.isFinite(words) && words > 0 ? `${words.toLocaleString('zh-CN')} 字` : '-'
  }
  return formatSize(row.fileSize)
}

const getSourceLabel = (source) => {
  if (source?.startsWith('CLIENT')) return '客户端'
  if (source === 'SYNC') return '同步'
  if (source === 'CLOUD' || source === 'CLOUD_DOWNLOAD') return '云下载'
  if (source === 'FILEMGMT') return '文件管理'
  if (source === 'RECYCLE_BIN') return '回收站'
  if (source === 'VIDEO_STRM') return 'STRM'
  if (source === 'EMBY') return 'Emby'
  if (source === 'NOVEL_CRAWL') return '小说采集'
  if (source === 'NOVEL_READ') return '小说阅读'
  if (source === 'READER_SYNC') return 'Reader推送'
  return '排重'
}

const getSourceTagType = (source) => {
  if (source?.startsWith('CLIENT')) return 'primary'
  if (source === 'SYNC') return 'primary'
  if (source === 'CLOUD' || source === 'CLOUD_DOWNLOAD') return 'success'
  if (source === 'FILEMGMT') return 'warning'
  if (source === 'RECYCLE_BIN') return 'danger'
  if (source === 'EMBY') return 'info'
  if (source === 'NOVEL_CRAWL') return 'primary'
  if (source === 'NOVEL_READ') return 'success'
  if (source === 'READER_SYNC') return 'success'
  return 'info'
}

const availableOperationTypes = computed(() => {
  const allTypes = [
    // SYNC & FILEMGMT 共有
    { label: '上传', value: 'UPLOAD', groups: ['SYNC', 'FILEMGMT'] },
    { label: '下载', value: 'DOWNLOAD', groups: ['SYNC', 'FILEMGMT'] },
    { label: '删除本地', value: 'DELETE_LOCAL', groups: ['SYNC', 'FILEMGMT', 'DUPLICATE'] },
    { label: '删除云端', value: 'DELETE_CLOUD', groups: ['SYNC', 'FILEMGMT', 'DUPLICATE', 'VIDEO_STRM'] },
    { label: '重命名', value: 'RENAME', groups: ['SYNC', 'FILEMGMT'] },
    { label: '移动', value: 'MOVE', groups: ['SYNC', 'FILEMGMT'] },
    { label: '复制', value: 'COPY', groups: ['SYNC', 'FILEMGMT'] },
    { label: '跳过', value: 'SKIP', groups: ['SYNC', 'FILEMGMT'] },
    { label: '还原回收站', value: 'RECYCLE_BIN_REVERT', groups: ['FILEMGMT', 'RECYCLE_BIN'] },
    { label: '删除/清空回收站', value: 'RECYCLE_BIN_DELETE', groups: ['FILEMGMT', 'RECYCLE_BIN'] },

    // CLOUD 独有
    { label: '云下载', value: 'CLOUD_DOWNLOAD', groups: ['CLOUD', 'SYNC'] },

    // SYNC 独有
    { label: '冲突-自动重命名', value: 'CONFLICT_AUTO_RENAME', groups: ['SYNC'] },
    { label: '冲突-覆盖远程', value: 'CONFLICT_OVERWRITE_CLOUD', groups: ['SYNC'] },
    { label: '冲突-保留远程', value: 'CONFLICT_KEEP_CLOUD', groups: ['SYNC'] },
    { label: '调度启动', value: 'SCHEDULE', groups: ['SYNC', 'DUPLICATE', 'VIDEO_STRM'] },
    { label: '调度停止', value: 'UNSCHEDULE', groups: ['SYNC', 'DUPLICATE', 'VIDEO_STRM'] },
    { label: '定时触发', value: 'TRIGGER', groups: ['SYNC', 'DUPLICATE', 'VIDEO_STRM'] },
    { label: '账号异常暂停', value: 'ACCOUNT_ISSUE_PAUSE', groups: ['SYNC', 'FILEMGMT', 'CLOUD', 'DUPLICATE', 'VIDEO_STRM'] },

    // DUPLICATE 独有
    { label: '加入白名单', value: 'WHITELIST', groups: ['DUPLICATE'] },
    { label: '忽略', value: 'IGNORE', groups: ['DUPLICATE'] },

    // VIDEO_STRM 独有
    { label: '扫描', value: 'SCAN', groups: ['VIDEO_STRM'] },
    { label: '生成STRM', value: 'GENERATE', groups: ['VIDEO_STRM'] },
    { label: '刷新URL', value: 'REFRESH_URL', groups: ['VIDEO_STRM'] },
    { label: '移动STRM', value: 'MOVE_STRM', groups: ['VIDEO_STRM'] },
    { label: '重命名STRM', value: 'RENAME_STRM', groups: ['VIDEO_STRM'] },
    { label: '删除STRM', value: 'DELETE_STRM', groups: ['VIDEO_STRM'] },
    { label: '探测执行', value: 'PROBE', groups: ['VIDEO_STRM'] },

    // EMBY 独有
    { label: '刷新Emby', value: 'EMBY_REFRESH', groups: ['EMBY', 'VIDEO_STRM'] },
    { label: '刷新Emby(全库)', value: 'EMBY_REFRESH_LIBRARY', groups: ['EMBY'] },
    { label: '刷新Emby(单项)', value: 'EMBY_REFRESH_ITEM', groups: ['EMBY'] },
    { label: '删除Emby项目', value: 'EMBY_DELETE_ITEM', groups: ['EMBY'] },
    { label: '指定名称刮削', value: 'EMBY_SCRAPE_APPLY', groups: ['EMBY'] },

    // NOVEL_CRAWL 独有
    { label: '抓取文章', value: 'CRAWL_ARTICLE', groups: ['NOVEL_CRAWL'] },
    { label: '抓取章节', value: 'CRAWL_CHAPTER', groups: ['NOVEL_CRAWL'] },
    { label: '跳过未更新', value: 'CRAWL_SKIP_UNCHANGED', groups: ['NOVEL_CRAWL'] },
    { label: '抓取失败', value: 'CRAWL_FAILED', groups: ['NOVEL_CRAWL'] },

    // NOVEL_READ 独有
    { label: '阅读章节', value: 'READ_CHAPTER', groups: ['NOVEL_READ'] },

    // READER_SYNC 独有
    { label: '自动推送', value: 'AUTO_PUSH', groups: ['READER_SYNC'] },
    { label: '手动推送', value: 'MANUAL_PUSH', groups: ['READER_SYNC'] },
    { label: '重试推送', value: 'RETRY_PUSH', groups: ['READER_SYNC'] }
  ]

  if (!sourceFilter.value) {
    return allTypes
  }

  return allTypes.filter(t => t.groups.includes(sourceFilter.value))
})

const getOperationTypeLabel = (type) => {
  const labels = {
    UPLOAD: '上传',
    DOWNLOAD: '下载',
    CLOUD_DOWNLOAD: '云下载',
    RENAME: '重命名',
    MOVE: '移动',
    COPY: '复制',
    DELETE_LOCAL: '删除本地',
    DELETE_CLOUD: '删除云端',
    SKIP: '跳过',
    CONFLICT_AUTO_RENAME: '冲突-自动重命名',
    CONFLICT_OVERWRITE_CLOUD: '冲突-覆盖远程',
    CONFLICT_KEEP_CLOUD: '冲突-保留远程',
    // 排重相关
    WHITELIST: '加白名单',
    IGNORE: '忽略',
    // STRM相关
    SCAN: '扫描',
    GENERATE: '生成STRM',
    REFRESH_URL: '刷新URL',
    MOVE_STRM: '移动STRM',
    RENAME_STRM: '重命名STRM',
    DELETE_STRM: '删除STRM',
    // Emby相关
    EMBY_REFRESH: '刷新Emby',
    EMBY_REFRESH_LIBRARY: '刷新Emby(全库)',
    EMBY_REFRESH_ITEM: '刷新Emby(媒体库/单项)',
    EMBY_DELETE_ITEM: '删除Emby项目',
    EMBY_SCRAPE_APPLY: '指定名称刮削',
    // 调度相关
    SCHEDULE: '调度启动',
    UNSCHEDULE: '调度停止',
    TRIGGER: '定时触发',
    PROBE: '探测执行',
    ACCOUNT_ISSUE_PAUSE: '账号异常暂停',
    RECYCLE_BIN_REVERT: '还原回收站',
    RECYCLE_BIN_DELETE: '删除/清空回收站',
    // 小说采集相关
    CRAWL_ARTICLE: '抓取文章',
    CRAWL_CHAPTER: '抓取章节',
    CRAWL_SKIP_UNCHANGED: '跳过未更新',
    CRAWL_FAILED: '抓取失败',
    // Reader推送相关
    AUTO_PUSH: '自动推送',
    MANUAL_PUSH: '手动推送',
    RETRY_PUSH: '重试推送'
  }
  return labels[type] || type
}

const getOperationTypeColor = (type) => {
  const colors = {
    UPLOAD: 'primary',
    DOWNLOAD: 'success',
    CLOUD_DOWNLOAD: 'success',
    RENAME: 'warning',
    MOVE: 'warning',
    COPY: 'warning',
    DELETE_LOCAL: 'warning',
    DELETE_CLOUD: 'danger',
    SKIP: 'info',
    CONFLICT_AUTO_RENAME: 'warning',
    CONFLICT_OVERWRITE_CLOUD: 'danger',
    CONFLICT_KEEP_CLOUD: 'success',
    // 排重相关
    WHITELIST: 'success',
    IGNORE: 'info',
    // STRM相关
    SCAN: 'primary',
    GENERATE: 'primary',
    REFRESH_URL: 'success',
    MOVE_STRM: 'warning',
    RENAME_STRM: 'warning',
    DELETE_STRM: 'danger',
    // Emby相关
    EMBY_REFRESH: 'success',
    EMBY_REFRESH_LIBRARY: 'success',
    EMBY_REFRESH_ITEM: 'success',
    EMBY_DELETE_ITEM: 'danger',
    EMBY_SCRAPE_APPLY: 'warning',
    // 小说采集相关
    CRAWL_ARTICLE: 'success',
    CRAWL_CHAPTER: 'primary',
    CRAWL_SKIP_UNCHANGED: 'info',
    CRAWL_FAILED: 'danger',
    // Reader推送相关
    AUTO_PUSH: 'primary',
    MANUAL_PUSH: 'success',
    RETRY_PUSH: 'warning',
    // 调度相关
    SCHEDULE: 'success',
    UNSCHEDULE: 'info',
    TRIGGER: 'primary',
    PROBE: 'primary',
    ACCOUNT_ISSUE_PAUSE: 'danger',
    RECYCLE_BIN_REVERT: 'success',
    RECYCLE_BIN_DELETE: 'danger'
  }
  return colors[type] || 'info'
}

const formatExecutionInfo = (msg) => {
  if (!msg) return ''

  const raw = String(msg)

  const kv = raw.split(',').map(s => s.trim()).filter(Boolean)
  const allKv = kv.every(part => part.includes('='))
  if (allKv && kv.length > 0) {
    const mapKey = (k) => {
      if (k === 'checked') return '已检查'
      if (k === 'ok') return '可播放'
      if (k === 'refreshed') return '已刷新'
      if (k === 'failed') return '失败'
      if (k === 'probeThreads') return '探测线程'
      if (k === 'refreshThreads') return '刷新线程'
      if (k === 'probeDone') return '探测完成'
      if (k === 'playable') return '可播放'
      if (k === 'unplayable') return '不可播放'
      if (k === 'refreshDone') return '刷新完成'
      if (k === 'refreshOk') return '刷新成功'
      if (k === 'refreshFailed') return '刷新失败'
      if (k === 'nextSyncTime') return '下次同步时间'
      if (k === 'nextFireTime') return '下次触发时间'
      if (k === 'searchTerm') return '关键词'
      if (k === 'captchaUrl') return '验证链接'
      if (k === 'code') return '错误码'
      return k
    }
    return kv.map(part => {
      const idx = part.indexOf('=')
      const k = part.slice(0, idx).trim()
      const v = part.slice(idx + 1).trim()
      return `${mapKey(k)}=${v}`
    }).join('，')
  }

  let t = raw
  t = t.replaceAll('probe: unplayable, refreshed', '探测：不可播放，已刷新URL')
  t = t.replaceAll('probe refresh failed:', '探测刷新失败：')
  t = t.replaceAll('probe failed:', '探测失败：')
  t = t.replaceAll('unplayable', '不可播放')
  t = t.replaceAll('refreshed', '已刷新')
  t = t.replaceAll('searchTerm=', '关键词=')
  t = t.replaceAll('nextSyncTime=', '下次同步时间=')
  t = t.replaceAll('nextFireTime=', '下次触发时间=')
  return t
}

const formatSize = (bytes) => {
  if (!bytes) return '0 B'
  const units = ['B', 'KB', 'MB', 'GB']
  let index = 0
  let size = bytes
  while (size >= 1024 && index < units.length - 1) {
    size /= 1024
    index++
  }
  return `${size.toFixed(2)} ${units[index]}`
}

const formatTime = (time) => {
  if (!time) return '-'
  return dayjs(time).format('YYYY-MM-DD HH:mm:ss')
}

const fetchTasks = async () => {
  const requestSeq = ++tasksRequestSeq
  try {
    // 根据来源类型加载不同的任务列表
    if (sourceFilter.value === 'DUPLICATE') {
      const res = await duplicateApi.getTasks()
      if (res.success) {
        if (requestSeq === tasksRequestSeq) tasks.value = (res.data || []).map(t => makeTask(t, 'DUPLICATE'))
      }
    } else if (sourceFilter.value === 'VIDEO_STRM') {
      const res = await videoStrmApi.listTasks()
      if (res.success) {
        if (requestSeq === tasksRequestSeq) tasks.value = (res.data || []).map(t => makeTask(t, 'VIDEO_STRM'))
      } else if (res?.data) {
        if (requestSeq === tasksRequestSeq) tasks.value = (res.data || []).map(t => makeTask(t, 'VIDEO_STRM'))
      }
    } else if (sourceFilter.value === 'EMBY') {
      const res = await embyAccountsApi.list()
      if (res.success) {
        if (requestSeq === tasksRequestSeq) tasks.value = (res.data || []).map(a => makeTask({ id: a.id }, 'EMBY', a.name))
      }
    } else if (sourceFilter.value === 'CLIENT') {
      if (!clientDevices.value.length) {
        await fetchClientDevices()
      }
      if (requestSeq === tasksRequestSeq) tasks.value = clientDevices.value.map(client => makeTask({ id: client.clientId }, 'CLIENT',
        `${client.name || client.hostname || client.clientId}${client.online ? '（在线）' : ''}`))
    } else if (sourceFilter.value === 'RECYCLE_BIN' || sourceFilter.value === 'NOVEL_CRAWL' || sourceFilter.value === 'READER_SYNC') {
      // 回收站、小说采集、Reader推送没有关联任务
      if (requestSeq === tasksRequestSeq) tasks.value = []
    } else if (sourceFilter.value) {
      // SYNC / CLOUD / FILEMGMT
      const res = await syncApi.getTasks()
      if (res.success) {
        if (requestSeq === tasksRequestSeq) tasks.value = (res.data || []).map(t => makeTask(t, 'SYNC'))
      }
    } else {
      // 全部记录：加载所有类型的任务
      const allTasks = []
      try {
        const syncRes = await syncApi.getTasks()
        if (syncRes.success && syncRes.data) {
          allTasks.push(...syncRes.data.map(t => makeTask(t, 'SYNC', `[同步] ${t.taskName}`)))
        }
      } catch (e) { console.error('加载同步任务失败', e) }
      try {
        const dupRes = await duplicateApi.getTasks()
        if (dupRes.success && dupRes.data) {
          allTasks.push(...dupRes.data.map(t => makeTask(t, 'DUPLICATE', `[排重] ${t.taskName}`)))
        }
      } catch (e) { console.error('加载排重任务失败', e) }
      try {
        const strmRes = await videoStrmApi.listTasks()
        if (strmRes.success && strmRes.data) {
          allTasks.push(...strmRes.data.map(t => makeTask(t, 'VIDEO_STRM', `[STRM] ${t.taskName}`)))
        }
      } catch (e) { console.error('加载STRM任务失败', e) }
      try {
        const embyRes = await embyAccountsApi.list()
        if (embyRes.success && embyRes.data) {
          allTasks.push(...embyRes.data.map(a => makeTask({ id: a.id }, 'EMBY', `[Emby] ${a.name}`)))
        }
      } catch (e) { console.error('加载Emby账号失败', e) }
      if (requestSeq === tasksRequestSeq) tasks.value = allTasks
    }
  } catch (error) {
    console.error('获取任务列表失败', error)
  }
}

const handleTaskChange = (taskKey) => {
  const task = tasks.value.find(item => item._key === taskKey)
  selectedTaskKey.value = taskKey || null
  selectedTaskId.value = task?.id ?? null
  selectedTaskSource.value = task?._source ?? null
  currentPage.value = 1
  fetchHistory()
  fetchStats()
}

const fetchHistory = async () => {
  const requestSeq = ++historyRequestSeq
  const querySource = sourceFilter.value || selectedTaskSource.value
  const queryTaskId = selectedTaskId.value || null
  try {
    if (querySource === 'CLIENT') {
      if (!clientDevices.value.length) {
        await fetchClientDevices()
      }
      const clients = queryTaskId
        ? clientDevices.value.filter(client => client.clientId === queryTaskId)
        : clientDevices.value
      const results = await Promise.all(clients.map(client => historyApi.getClientHistory(client.clientId).catch(() => ({ success: false }))))
      let rows = results.flatMap((res, index) => {
        if (!res.success) return []
        const client = clients[index]
        return (res.data || []).map(item => ({
          ...item,
          id: `client-${client.clientId}-${item.id}`,
          source: item.source || 'CLIENT',
          provider: 'WINDOWS_CLIENT',
          cloudAccountId: client.name || client.hostname || client.clientId,
          operationTime: item.operationTime
        }))
      })
      if (selectedOperationType.value) {
        rows = rows.filter(row => row.operationType === selectedOperationType.value)
      }
      if (selectedStatus.value) {
        rows = rows.filter(row => row.status === selectedStatus.value)
      }
      rows.sort((a, b) => new Date(b.operationTime).getTime() - new Date(a.operationTime).getTime())
      if (requestSeq !== historyRequestSeq) return
      totalItems.value = rows.length
      const start = (currentPage.value - 1) * pageSize.value
      historyList.value = rows.slice(start, start + pageSize.value)
      return
    }
    // 使用统一接口获取合并后的历史记录（包含同步和排重）
    // 注意：这里复用了之前的逻辑，但是使用了新的 Unified 接口
    // 如果没有选择筛选条件，默认会查出所有类型
  const res = await historyApi.getUnifiedHistory(
      querySource,
      queryTaskId,
      selectedOperationType.value || null,
      selectedStatus.value || null,
      currentPage.value - 1,
      pageSize.value
    )
    if (requestSeq !== historyRequestSeq) return
    if (res.success && res.data) {
      historyList.value = res.data.content || []
      totalItems.value = res.data.totalElements || 0
    }
  } catch (error) {
    console.error('获取历史记录失败', error)
  }
}

const fetchClientDevices = async () => {
  try {
    const res = await clientApi.list()
    if (res.success) {
      clientDevices.value = res.data || []
    }
  } catch (error) {
    console.error('获取客户端设备失败', error)
  }
}

const handleRefresh = async () => {
  refreshing.value = true
  try {
    await fetchHistory()
    if (selectedTaskId.value) {
        await fetchStats()
    }
    toast.success('刷新成功')
  } finally {
    refreshing.value = false
  }
}

const fetchStats = async () => {
  const requestSeq = ++statsRequestSeq
  if (!selectedTaskId.value) {
    stats.value = null
    return
  }
  try {
    const res = await historyApi.getUnifiedStats(
      sourceFilter.value || selectedTaskSource.value,
      selectedTaskId.value,
      selectedOperationType.value
    )
    if (requestSeq === statsRequestSeq && res.success) {
      stats.value = res.data
    }
  } catch (error) {
    console.error('获取统计失败', error)
  }
}

const exportCsv = async () => {
  try {
    const res = await historyApi.exportCsv(
      sourceFilter.value || selectedTaskSource.value,
      selectedTaskId.value,
      selectedOperationType.value,
      selectedStatus.value
    )
    const contentType = (res?.headers?.['content-type'] || '').toLowerCase()
    const data = res?.data
    if (contentType.includes('application/json')) {
      const text = await data.text()
      try {
        const json = JSON.parse(text)
        toast.error(json?.message || '导出失败')
      } catch (e) {
        toast.error('导出失败')
      }
      return
    }

    const blob = data instanceof Blob ? data : new Blob([data], { type: 'text/csv;charset=utf-8;' })
    const link = document.createElement('a')
    link.href = URL.createObjectURL(blob)
    link.download = `sync_history_${new Date().toISOString().slice(0, 10)}.csv`
    link.click()
    toast.success('导出成功')
  } catch (error) {
    console.error('导出失败', error)
    toast.error('导出失败')
  }
}

const clearHistory = async () => {
  try {
    await confirmDialog('确定要清空所有历史记录吗？该操作不可恢复。', '确认清空', { type: 'warning' })
    const res = await historyApi.clearAll()
    if (res && res.success === false) {
      toast.error(res.message || '清空失败')
      return
    }
    selectedTaskKey.value = null
    selectedTaskId.value = null
    selectedTaskSource.value = null
    stats.value = null
    currentPage.value = 1
    await fetchHistory()
    toast.success('已清空历史记录')
  } catch (e) {
    if (e !== 'cancel') toast.error(e?.message || '清空失败')
  }
}

// 当切换记录类型时，重新加载任务列表并清空已选任务
watch(sourceFilter, async () => {
  selectedTaskKey.value = null
  selectedTaskId.value = null
  selectedTaskSource.value = null
  await fetchTasks()
  currentPage.value = 1
  fetchHistory()
})
watch([selectedOperationType, selectedStatus], () => {
  currentPage.value = 1
  fetchHistory()
})

// 顶栏刷新：设备/账户/任务/记录一起重查
usePageRefresh(() => Promise.all([fetchClientDevices(), fetchAccounts(), fetchTasks(), fetchHistory()]))

onMounted(() => {
  fetchClientDevices()
  fetchAccounts()
  fetchTasks()
  fetchHistory()
})
</script>
