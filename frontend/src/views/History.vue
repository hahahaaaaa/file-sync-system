<template>
  <div class="history page-container">
    <!-- Page Header -->
    <div class="page-header">
      <div class="header-left">
        <h1 class="display-hero">历史记录</h1>
        <p class="body-small" style="color: var(--gray-500); margin-top: var(--space-2);">查看所有同步、排重、云下载等操作记录</p>
      </div>
      <el-button class="hidden-sm-and-up mobile-toggle" type="primary" @click="showMobileFilters = !showMobileFilters">
        <LucideIcon name="Filter" size="16" /> 筛选
      </el-button>
    </div>

    <!-- Mobile Filters -->
    <div v-if="showMobileFilters" class="mobile-filters hidden-sm-and-up vercel-card">
      <div class="filter-grid">
        <el-select v-model="sourceFilter" placeholder="记录类型" clearable @change="fetchHistory">
          <el-option label="全部记录" :value="null" />
          <el-option label="文件同步" value="SYNC" />
          <el-option label="文件排重" value="DUPLICATE" />
          <el-option label="云下载" value="CLOUD" />
          <el-option label="STRM" value="VIDEO_STRM" />
          <el-option label="Emby" value="EMBY" />
          <el-option label="文件管理" value="FILEMGMT" />
          <el-option label="回收站" value="RECYCLE_BIN" />
          <el-option label="小说采集" value="NOVEL_CRAWL" />
          <el-option label="Reader推送" value="READER_SYNC" />
          <el-option label="Windows客户端" value="CLIENT" />
        </el-select>
        <el-select v-model="selectedTaskId" placeholder="选择任务" clearable>
          <el-option v-for="task in tasks" :key="task.id" :label="task.taskName" :value="task.id" />
        </el-select>
        <el-select v-model="selectedOperationType" placeholder="操作类型" clearable>
          <el-option
            v-for="opt in availableOperationTypes"
            :key="opt.value"
            :label="opt.label"
            :value="opt.value"
          />
        </el-select>
        <el-select v-model="selectedStatus" placeholder="状态" clearable>
          <el-option label="成功" value="SUCCESS" />
          <el-option label="失败" value="FAILED" />
          <el-option label="跳过" value="SKIPPED" />
        </el-select>
      </div>
      <div class="filter-buttons">
        <el-button type="primary" @click="fetchHistory">
          <LucideIcon name="Search" size="14" />查询
        </el-button>
        <el-button @click="handleRefresh" :loading="refreshing">
          <LucideIcon name="RefreshCw" size="14" />刷新
        </el-button>
        <el-button class="btn-danger-light" @click="clearHistory">
          <LucideIcon name="Trash2" size="14" />清空
        </el-button>
      </div>
    </div>

    <!-- Desktop Filter Bar -->
    <div class="filter-bar hidden-xs-only vercel-card">
      <div class="filter-group">
        <el-select 
          v-model="sourceFilter" 
          placeholder="记录类型" 
          clearable 
          style="width: 140px"
          @change="fetchHistory"
        >
          <el-option label="全部记录" :value="null" />
          <el-option label="文件同步" value="SYNC" />
          <el-option label="文件排重" value="DUPLICATE" />
          <el-option label="云下载" value="CLOUD" />
          <el-option label="STRM" value="VIDEO_STRM" />
          <el-option label="Emby" value="EMBY" />
          <el-option label="文件管理" value="FILEMGMT" />
          <el-option label="小说采集" value="NOVEL_CRAWL" />
          <el-option label="Reader推送" value="READER_SYNC" />
          <el-option label="Windows客户端" value="CLIENT" />
        </el-select>
        <el-select v-model="selectedTaskId" placeholder="选择任务" clearable style="width: 180px">
          <el-option v-for="task in tasks" :key="task.id" :label="task.taskName" :value="task.id" />
        </el-select>
        <el-select v-model="selectedOperationType" placeholder="操作类型" clearable style="width: 140px">
          <el-option 
            v-for="opt in availableOperationTypes" 
            :key="opt.value" 
            :label="opt.label" 
            :value="opt.value" 
          />
        </el-select>
        <el-select v-model="selectedStatus" placeholder="状态" clearable style="width: 100px">
          <el-option label="成功" value="SUCCESS" />
          <el-option label="失败" value="FAILED" />
          <el-option label="跳过" value="SKIPPED" />
        </el-select>
        <el-date-picker
          v-model="dateRange"
          type="daterange"
          range-separator="至"
          start-placeholder="开始日期"
          end-placeholder="结束日期"
          style="width: 240px"
        />
      </div>
      <div class="filter-actions">
        <el-button type="primary" @click="fetchHistory">
          <LucideIcon name="Search" size="14" />查询
        </el-button>
        <el-button @click="handleRefresh" :loading="refreshing">
          <LucideIcon name="RefreshCw" size="14" />刷新
        </el-button>
        <el-button type="success" @click="exportCsv">
          <LucideIcon name="Download" size="14" />导出CSV
        </el-button>
        <el-button type="danger" @click="clearHistory">
          <LucideIcon name="Trash2" size="14" />清空
        </el-button>
      </div>
    </div>

    <!-- 统计信息 -->
    <div class="stats-grid" v-if="selectedTaskId && stats">
      <div class="stat-card">
        <div class="stat-icon stat-icon-green">
          <LucideIcon name="CheckCircle" size="20" />
        </div>
        <div class="stat-info">
          <div class="stat-label">成功</div>
          <div class="stat-value" style="color: var(--color-success)">{{ stats.successCount }}</div>
        </div>
      </div>
      <div class="stat-card">
        <div class="stat-icon stat-icon-red">
          <LucideIcon name="XCircle" size="20" />
        </div>
        <div class="stat-info">
          <div class="stat-label">失败</div>
          <div class="stat-value" style="color: var(--color-error)">{{ stats.failedCount }}</div>
        </div>
      </div>
      <div class="stat-card">
        <div class="stat-icon stat-icon-blue">
          <LucideIcon name="SkipForward" size="20" />
        </div>
        <div class="stat-info">
          <div class="stat-label">跳过</div>
          <div class="stat-value" style="color: var(--gray-500)">{{ stats.skippedCount }}</div>
        </div>
      </div>
    </div>

    <!-- Mobile History List -->
    <div class="mobile-history-list hidden-sm-and-up">
      <div v-for="row in historyList" :key="row.id" class="history-card vercel-card">
        <div class="card-header-mobile">
          <span class="file-name">{{ row.fileName }}</span>
          <el-tag :type="row.status === 'SUCCESS' ? 'success' : (row.status === 'FAILED' ? 'danger' : 'info')" size="small">
            {{ row.status }}
          </el-tag>
        </div>
        <div class="card-content-mobile">
          <div class="info-row">
            <span class="label">操作</span>
            <el-tag :type="getOperationTypeColor(row.operationType)" size="small">{{ getOperationTypeLabel(row.operationType) }}</el-tag>
          </div>
          <div class="info-row">
            <span class="label">来源</span>
            <el-tag :type="getSourceTagType(row.source)" size="small">
              {{ getSourceLabel(row.source) }}
            </el-tag>
          </div>
          <div class="info-row">
            <span class="label">大小</span>
            <span class="value">{{ formatSize(row.fileSize) }}</span>
          </div>
          <div class="info-row">
            <span class="label">时间</span>
            <span class="value">{{ formatTime(row.operationTime) }}</span>
          </div>
          <div v-if="row.errorMessage" class="error-msg">{{ formatExecutionInfo(row.errorMessage) }}</div>
        </div>
      </div>
    </div>

    <!-- 历史记录表格 (Desktop) -->
    <div class="table-container hidden-xs-only vercel-card">
      <el-table :data="historyList" stripe style="width: 100%">
        <el-table-column label="类型" width="100">
          <template #default="{ row }">
            <el-tag :type="getSourceTagType(row.source)">
              {{ getSourceLabel(row.source) }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="fileName" label="文件名" min-width="200" show-overflow-tooltip />
        <el-table-column prop="provider" label="云厂商" width="140">
          <template #default="{ row }">{{ getProviderLabel(row.provider) }}</template>
        </el-table-column>
        <el-table-column prop="cloudAccountId" label="账号" width="120">
          <template #default="{ row }">{{ getAccountName(row.cloudAccountId) }}</template>
        </el-table-column>
        <el-table-column prop="operationType" label="操作类型" width="120">
          <template #default="{ row }">
            <el-tag :type="getOperationTypeColor(row.operationType)">
              {{ getOperationTypeLabel(row.operationType) }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="localPath" label="本地路径" min-width="150" show-overflow-tooltip />
        <el-table-column prop="cloudPath" label="云端路径" min-width="150" show-overflow-tooltip />
        <el-table-column prop="fileSize" label="大小" width="100">
          <template #default="{ row }">{{ formatSize(row.fileSize) }}</template>
        </el-table-column>
        <el-table-column prop="status" label="状态" width="100">
          <template #default="{ row }">
            <el-tag :type="row.status === 'SUCCESS' ? 'success' : (row.status === 'FAILED' ? 'danger' : 'info')">
              {{ row.status }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="errorMessage" label="执行信息" min-width="150" show-overflow-tooltip>
          <template #default="{ row }">
            {{ formatExecutionInfo(row.errorMessage) }}
          </template>
        </el-table-column>
        <el-table-column prop="operationTime" label="操作时间" width="180">
          <template #default="{ row }">
            {{ formatTime(row.operationTime) }}
          </template>
        </el-table-column>
        <el-table-column prop="durationMs" label="耗时(ms)" width="100" />
      </el-table>
      
      <div class="pagination">
        <el-pagination
          v-model:current-page="currentPage"
          v-model:page-size="pageSize"
          :page-sizes="[10, 20, 50, 100]"
          :total="totalItems"
          layout="total, sizes, prev, pager, next, jumper"
          @size-change="fetchHistory"
          @current-change="fetchHistory"
        />
      </div>
    </div>
  </div>
</template>

<script setup>
import { ref, onMounted, watch, computed } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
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

const tasks = ref([])
const sourceFilter = ref(null)
const selectedTaskId = ref(null)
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

const getSourceLabel = (source) => {
  if (source?.startsWith('CLIENT')) return '客户端'
  if (source === 'SYNC') return '同步'
  if (source === 'CLOUD' || source === 'CLOUD_DOWNLOAD') return '云下载'
  if (source === 'FILEMGMT') return '文件管理'
  if (source === 'RECYCLE_BIN') return '回收站'
  if (source === 'VIDEO_STRM') return 'STRM'
  if (source === 'EMBY') return 'Emby'
  if (source === 'NOVEL_CRAWL') return '小说采集'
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
  try {
    // 根据来源类型加载不同的任务列表
    if (sourceFilter.value === 'DUPLICATE') {
      const res = await duplicateApi.getTasks()
      if (res.success) {
        tasks.value = (res.data || []).map(t => ({ ...t, _source: 'DUPLICATE' }))
      }
    } else if (sourceFilter.value === 'VIDEO_STRM') {
      const res = await videoStrmApi.listTasks()
      if (res.success) {
        tasks.value = (res.data || []).map(t => ({ ...t, _source: 'VIDEO_STRM' }))
      } else if (res?.data) {
        tasks.value = (res.data || []).map(t => ({ ...t, _source: 'VIDEO_STRM' }))
      }
    } else if (sourceFilter.value === 'EMBY') {
      const res = await embyAccountsApi.list()
      if (res.success) {
        tasks.value = (res.data || []).map(a => ({ id: a.id, taskName: a.name, _source: 'EMBY' }))
      }
    } else if (sourceFilter.value === 'CLIENT') {
      if (!clientDevices.value.length) {
        await fetchClientDevices()
      }
      tasks.value = clientDevices.value.map(client => ({
        id: client.clientId,
        taskName: `${client.name || client.hostname || client.clientId}${client.online ? '（在线）' : ''}`,
        _source: 'CLIENT'
      }))
    } else if (sourceFilter.value === 'RECYCLE_BIN' || sourceFilter.value === 'NOVEL_CRAWL' || sourceFilter.value === 'READER_SYNC') {
      // 回收站、小说采集、Reader推送没有关联任务
      tasks.value = []
    } else if (sourceFilter.value) {
      // SYNC / CLOUD / FILEMGMT
      const res = await syncApi.getTasks()
      if (res.success) {
        tasks.value = (res.data || []).map(t => ({ ...t, _source: 'SYNC' }))
      }
    } else {
      // 全部记录：加载所有类型的任务
      const allTasks = []
      try {
        const syncRes = await syncApi.getTasks()
        if (syncRes.success && syncRes.data) {
          allTasks.push(...syncRes.data.map(t => ({ ...t, taskName: `[同步] ${t.taskName}` })))
        }
      } catch (e) { console.error('加载同步任务失败', e) }
      try {
        const dupRes = await duplicateApi.getTasks()
        if (dupRes.success && dupRes.data) {
          allTasks.push(...dupRes.data.map(t => ({ ...t, taskName: `[排重] ${t.taskName}` })))
        }
      } catch (e) { console.error('加载排重任务失败', e) }
      try {
        const strmRes = await videoStrmApi.listTasks()
        if (strmRes.success && strmRes.data) {
          allTasks.push(...strmRes.data.map(t => ({ ...t, taskName: `[STRM] ${t.taskName}` })))
        }
      } catch (e) { console.error('加载STRM任务失败', e) }
      try {
        const embyRes = await embyAccountsApi.list()
        if (embyRes.success && embyRes.data) {
          allTasks.push(...embyRes.data.map(a => ({ id: a.id, taskName: `[Emby] ${a.name}` })))
        }
      } catch (e) { console.error('加载Emby账号失败', e) }
      tasks.value = allTasks
    }
  } catch (error) {
    console.error('获取任务列表失败', error)
  }
}

const fetchHistory = async () => {
  try {
    if (sourceFilter.value === 'CLIENT') {
      if (!clientDevices.value.length) {
        await fetchClientDevices()
      }
      const clients = selectedTaskId.value
        ? clientDevices.value.filter(client => client.clientId === selectedTaskId.value)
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
      totalItems.value = rows.length
      const start = (currentPage.value - 1) * pageSize.value
      historyList.value = rows.slice(start, start + pageSize.value)
      return
    }
    // 使用统一接口获取合并后的历史记录（包含同步和排重）
    // 注意：这里复用了之前的逻辑，但是使用了新的 Unified 接口
    // 如果没有选择筛选条件，默认会查出所有类型
  const res = await historyApi.getUnifiedHistory(
      sourceFilter.value,
      selectedTaskId.value || null,
      selectedOperationType.value || null,
      selectedStatus.value || null,
      currentPage.value - 1, 
      pageSize.value
    )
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
    ElMessage.success('刷新成功')
  } finally {
    refreshing.value = false
  }
}

const fetchStats = async () => {
  if (!selectedTaskId.value) {
    stats.value = null
    return
  }
  try {
    const res = await historyApi.getUnifiedStats(
      sourceFilter.value,
      selectedTaskId.value,
      selectedOperationType.value
    )
    if (res.success) {
      stats.value = res.data
    }
  } catch (error) {
    console.error('获取统计失败', error)
  }
}

const exportCsv = async () => {
  try {
    const res = await historyApi.exportCsv(
      sourceFilter.value, 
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
        ElMessage.error(json?.message || '导出失败')
      } catch (e) {
        ElMessage.error('导出失败')
      }
      return
    }

    const blob = data instanceof Blob ? data : new Blob([data], { type: 'text/csv;charset=utf-8;' })
    const link = document.createElement('a')
    link.href = URL.createObjectURL(blob)
    link.download = `sync_history_${new Date().toISOString().slice(0, 10)}.csv`
    link.click()
    ElMessage.success('导出成功')
  } catch (error) {
    console.error('导出失败', error)
    ElMessage.error('导出失败')
  }
}

const clearHistory = async () => {
  try {
    await ElMessageBox.confirm('确定要清空所有历史记录吗？该操作不可恢复。', '确认清空', { type: 'warning' })
    const res = await historyApi.clearAll()
    if (res && res.success === false) {
      ElMessage.error(res.message || '清空失败')
      return
    }
    selectedTaskId.value = null
    stats.value = null
    currentPage.value = 1
    await fetchHistory()
    ElMessage.success('已清空历史记录')
  } catch (e) {
    if (e !== 'cancel') ElMessage.error(e?.message || '清空失败')
  }
}

watch(selectedTaskId, () => {
  currentPage.value = 1
  fetchHistory()
  fetchStats()
})

// 当切换记录类型时，重新加载任务列表并清空已选任务
watch(sourceFilter, async () => {
  selectedTaskId.value = null
  await fetchTasks()
  currentPage.value = 1
  fetchHistory()
})
watch([selectedOperationType, selectedStatus], () => {
  currentPage.value = 1
  fetchHistory()
})

onMounted(() => {
  fetchClientDevices()
  fetchAccounts()
  fetchTasks()
  fetchHistory()
})
</script>

<style lang="scss" scoped>
.history {
  .page-header {
    display: flex;
    justify-content: space-between;
    align-items: flex-start;
    margin-bottom: var(--space-6);
    flex-wrap: wrap;
    gap: var(--space-4);
    
    .header-left {
      flex: 1;
      min-width: 0;
    }
  }
  
  .filter-bar {
    display: flex;
    justify-content: space-between;
    align-items: center;
    padding: var(--space-4) var(--space-5);
    margin-bottom: var(--space-6);
    flex-wrap: wrap;
    gap: var(--space-4);
    
    .filter-group {
      display: flex;
      align-items: center;
      gap: var(--space-3);
      flex-wrap: wrap;
    }
    
    .filter-actions {
      display: flex;
      align-items: center;
      gap: var(--space-2);
    }
  }
  
  .stats-grid {
    display: grid;
    grid-template-columns: repeat(3, 1fr);
    gap: var(--space-4);
    margin-bottom: var(--space-6);
    
    @media (max-width: 768px) {
      grid-template-columns: 1fr;
    }
  }
  
  .table-container {
    padding: 0;
    overflow: hidden;
    
    :deep(.el-table) {
      border-radius: 0;
      
      .el-table__inner-wrapper::before {
        display: none;
      }
    }
  }
  
  .pagination {
    display: flex;
    justify-content: flex-end;
    padding: var(--space-4) var(--space-5);
    border-top: var(--shadow-border);
  }
  
  // Mobile Filters
  .mobile-filters {
    display: none;
    padding: var(--space-4);
    margin-bottom: var(--space-4);
    
    .filter-grid {
      display: grid;
      grid-template-columns: repeat(2, 1fr);
      gap: var(--space-3);
      margin-bottom: var(--space-4);
    }
    
    .filter-buttons {
      display: flex;
      gap: var(--space-2);
      
      .el-button {
        flex: 1;
      }
    }
  }
  
  // Mobile History List
  .mobile-history-list {
    display: none;
    flex-direction: column;
    gap: var(--space-3);
    
    .history-card {
      padding: var(--space-4);
      
      .card-header-mobile {
        display: flex;
        justify-content: space-between;
        align-items: center;
        margin-bottom: var(--space-3);
        padding-bottom: var(--space-3);
        border-bottom: var(--shadow-border);
        
        .file-name {
          font-weight: 600;
          color: var(--gray-900);
          font-size: 0.875rem;
          word-break: break-all;
          flex: 1;
          margin-right: var(--space-2);
        }
      }
      
      .card-content-mobile {
        .info-row {
          display: flex;
          justify-content: space-between;
          align-items: center;
          margin-bottom: var(--space-2);
          font-size: 0.8125rem;
          
          .label { 
            color: var(--gray-500); 
          }
          .value { 
            color: var(--gray-600); 
          }
        }
        
        .error-msg {
          margin-top: var(--space-2);
          padding: var(--space-2) var(--space-3);
          color: var(--color-error);
          font-size: 0.75rem;
          background: var(--color-error-light);
          border-radius: var(--radius-sm);
        }
      }
    }
  }
  
  // Mobile Responsive
  @media (max-width: 768px) {
    .hidden-xs-only {
      display: none !important;
    }
    
    .mobile-toggle {
      display: inline-flex;
    }
    
    .mobile-filters {
      display: block;
    }
    
    .mobile-history-list {
      display: flex;
    }
    
    .stats-grid {
      grid-template-columns: 1fr;
      
      .el-col {
        width: 100% !important;
        margin-bottom: var(--space-2);
      }
    }
  }
  
  @media (min-width: 769px) {
    .hidden-sm-and-up {
      display: none !important;
    }
  }
}
</style>
