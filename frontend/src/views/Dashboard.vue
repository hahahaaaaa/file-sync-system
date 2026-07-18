<template>
  <div class="page-container dashboard-container">
    <!-- Header Section -->
    <div class="dashboard-header">
      <div class="header-content">
        <h1 class="display-hero">{{ greeting }}，这里的每一刻都在同步</h1>
        <div class="date-row">
          <span class="date-text">{{ currentDate }}</span>
          <span class="system-mini-info">{{ systemInfo.os }} · Java {{ systemInfo.javaVersion }} · {{ systemInfo.uptime }}</span>
        </div>
      </div>
      <div class="header-actions">
        <el-button type="primary" class="refresh-btn" @click="refreshAll" :loading="loading">
          <LucideIcon name="RefreshCw" size="16" />
          <span>刷新数据</span>
        </el-button>
      </div>
    </div>

    <!-- Stats Grid -->
    <div class="stats-grid">
      <div class="vercel-card stat-card">
        <div class="stat-icon muted">
          <LucideIcon name="ArrowUpDown" size="22" />
        </div>
        <div class="stat-info">
          <span class="stat-label">总同步流量</span>
          <span class="stat-value">{{ formatFileSize(stats.totalBytes) }}</span>
        </div>
      </div>

      <div class="vercel-card stat-card">
        <div class="stat-icon muted">
          <LucideIcon name="Activity" size="22" />
        </div>
        <div class="stat-info">
          <span class="stat-label">运行中任务</span>
          <span class="stat-value">{{ activeTasksCount }}</span>
        </div>
      </div>

      <div class="vercel-card stat-card">
        <div class="stat-icon muted">
          <LucideIcon name="Files" size="22" />
        </div>
        <div class="stat-info">
          <span class="stat-label">今日同步文件</span>
          <span class="stat-value">{{ todayFileCount }}</span>
        </div>
      </div>

      <div class="vercel-card stat-card">
        <div class="stat-icon muted">
          <LucideIcon name="Layers" size="22" />
        </div>
        <div class="stat-info">
          <span class="stat-label">全部任务</span>
          <span class="stat-value">{{ allTasks.length }}</span>
        </div>
      </div>

      <div class="vercel-card stat-card">
        <div class="stat-icon" :class="rateLimitStatus?.rateLimited ? 'error' : 'muted'">
          <LucideIcon name="Shield" size="22" />
        </div>
        <div class="stat-info">
          <span class="stat-label">系统状态</span>
          <span class="stat-value" :class="{ 'text-warning': rateLimitStatus?.rateLimited }">
            {{ rateLimitStatus?.rateLimited ? '风控限制中' : '运行正常' }}
          </span>
        </div>
      </div>

      <div class="vercel-card stat-card">
        <div class="stat-icon" :class="cloud115IssueStatus?.blocked ? 'error' : 'muted'">
          <LucideIcon name="Cloud" size="22" />
        </div>
        <div class="stat-info">
          <span class="stat-label">115网盘状态</span>
          <span class="stat-value" :class="{ 'text-error': cloud115IssueStatus?.blocked }">
            {{ cloud115IssueStatus?.blocked ? '需要验证' : '连接正常' }}
          </span>
        </div>
      </div>

      <div class="vercel-card stat-card">
        <div class="stat-icon" :class="onlineClientCount > 0 ? 'muted' : 'error'">
          <LucideIcon name="MonitorCog" size="22" />
        </div>
        <div class="stat-info">
          <span class="stat-label">Windows客户端</span>
          <span class="stat-value">{{ onlineClientCount }}/{{ clientDevices.length }} 在线</span>
        </div>
      </div>
    </div>

    <!-- Main Content Grid -->
    <div class="main-content-grid">
      <!-- Left Column: All Tasks -->
      <div class="content-column">
        <div class="vercel-card section-card">
          <div class="card-header">
            <h3 class="card-title">
              <LucideIcon name="ListTodo" size="20" class="title-icon" />
              全部任务
            </h3>
            <span class="task-total-badge">共 {{ allTasks.length }} 个</span>
          </div>
          <div class="card-body padding-0">
            <div v-if="allTasks.length > 0" class="task-list">
              <div v-for="task in allTasks" :key="`${task._type}-${task.id}`" class="task-list-item">
                <div class="task-left">
                  <div class="task-status-dot" :class="getTaskDotClass(task)"></div>
                  <div class="task-text">
                    <span class="task-name">{{ task.name || task.taskName }}</span>
                    <span class="task-meta">{{ getTaskMetaText(task) }}</span>
                  </div>
                </div>
                <div class="task-right">
                  <el-tag size="small" :type="getTaskTypeTagType(task._type)" effect="plain" class="type-tag">{{ getTaskTypeLabel(task._type) }}</el-tag>
                  <el-tag size="small" :type="getTaskTagType(task)" effect="light">{{ getTaskStatusLabel(task) }}</el-tag>
                </div>
              </div>
            </div>
            <div v-else class="empty-list">暂无任务</div>
          </div>
        </div>
      </div>

      <!-- Right Column: Running Tasks -->
      <div class="content-column">
        <div class="vercel-card section-card">
          <div class="card-header">
            <h3 class="card-title">
              <LucideIcon name="PlayCircle" size="20" class="title-icon" />
              正在运行
            </h3>
            <el-tag v-if="activeTasksCount > 0" type="success" effect="light" round>{{ activeTasksCount }} 个运行中</el-tag>
            <el-tag v-else type="info" effect="plain" round>暂无运行任务</el-tag>
          </div>

          <div class="card-body">
            <!-- Rate Limit Warning -->
            <div v-if="rateLimitStatus?.rateLimited" class="vercel-alert vercel-alert-warning">
              <div class="alert-icon"><LucideIcon name="AlertTriangle" size="20" /></div>
              <div class="alert-content">
                <div class="alert-title">API 请求频率限制中</div>
                <div class="alert-desc">等待 {{ rateLimitStatus.remainingSeconds }} 秒后继续，队列 {{ rateLimitStatus.pendingCount }} 个请求。</div>
              </div>
              <el-button size="small" class="btn-warning-light" @click="clearRateLimit">清除</el-button>
            </div>

            <!-- 115 Issue Warning -->
            <div v-if="cloud115IssueStatus?.blocked" class="vercel-alert vercel-alert-error">
              <div class="alert-icon"><LucideIcon name="ShieldAlert" size="20" /></div>
              <div class="alert-content">
                <div class="alert-title">115网盘需要安全验证</div>
                <div class="alert-desc">请在手机App完成验证后点击恢复同步。</div>
              </div>
              <el-button size="small" class="btn-danger-light" @click="clearCloud115Issue">已验证</el-button>
            </div>

            <!-- Running Task List -->
            <div v-if="runningTasks.length > 0" class="running-tasks-list">
              <div v-for="task in runningTasks" :key="`${task._type}-${task.taskId}`" class="task-progress-item vercel-card">
                <div class="task-info-row">
                  <div class="task-name-group">
                    <el-tag size="small" :type="getTaskTypeTagType(task._type)" effect="plain" class="type-tag-sm">{{ getRunningTypeLabel(task._type) }}</el-tag>
                    <span class="task-name">{{ task.taskName }}</span>
                  </div>
                  <el-tag size="small" :type="getStatusType(task.status)">{{ getPhaseLabel(task.phase) }}</el-tag>
                </div>

                <div class="vercel-progress progress-bar-wrapper">
                  <el-progress
                    :percentage="Number(task.progressPercent || 0)"
                    :status="getProgressStatus(task.status)"
                    :stroke-width="8"
                    :show-text="false"
                    striped
                    striped-flow
                  />
                  <span class="progress-text">{{ Number(task.progressPercent || 0).toFixed(1) }}%</span>
                </div>

                <div class="task-meta-row">
                  <div class="meta-item">
                    <span class="label">当前文件:</span>
                    <span class="value filename" :title="task.currentFile">{{ task.currentFile || '--' }}</span>
                  </div>
                  <div class="meta-stats">
                    <span v-if="task.fetchPhase" class="stat-pill">{{ task.fetchPhase }}</span>
                    <span v-if="task.transferSpeed > 0" class="stat-pill speed">
                      <LucideIcon name="Zap" size="12" /> {{ formatSpeed(task.transferSpeed) }}
                    </span>
                    <span v-if="task.totalBytes > 0" class="stat-pill">
                      {{ formatFileSize(task.transferredBytes) }} / {{ formatFileSize(task.totalBytes) }}
                    </span>
                  </div>
                </div>
              </div>
            </div>

            <div v-else class="empty-state">
              <div class="empty-icon-wrapper">
                <LucideIcon name="CheckCircle" size="48" />
              </div>
              <p>所有任务已完成，系统待机中</p>
            </div>
          </div>
        </div>
      </div>
    </div>

    <div class="client-section">
      <div class="vercel-card section-card">
        <div class="card-header">
          <h3 class="card-title">
            <LucideIcon name="MonitorCog" size="20" class="title-icon" />
            Windows 客户端
          </h3>
          <el-tag size="small" type="info">{{ clientTransfers.length }} 个传输记录</el-tag>
        </div>
        <div class="card-body padding-0">
          <div v-if="clientDevices.length > 0" class="client-list">
            <div v-for="client in clientDevices" :key="client.clientId" class="client-list-item">
              <div class="client-main">
                <div class="task-status-dot" :class="client.online ? 'running' : 'idle'"></div>
                <div class="task-text">
                  <span class="task-name">{{ client.name || client.hostname || client.clientId }}</span>
                  <span class="task-meta">{{ client.os || '-' }} {{ client.arch || '' }} · {{ client.version || '-' }} · {{ formatTime(client.lastHeartbeatAt) }}</span>
                </div>
              </div>
              <el-tag size="small" :type="client.online ? 'success' : 'info'" effect="light">{{ client.online ? '在线' : '离线' }}</el-tag>
            </div>
          </div>
          <div v-else class="empty-list">暂无客户端设备</div>
        </div>
      </div>
    </div>

    <!-- 网盘空间监控 -->
    <div class="space-info-section">
      <div class="vercel-card section-card">
        <div class="card-header">
          <h3 class="card-title">
            <LucideIcon name="HardDrive" size="20" class="title-icon" />
            网盘空间
          </h3>
          <div class="header-actions">
            <el-button size="small" @click="fetchSpaceInfo" :loading="spaceInfoLoading" class="btn-secondary">
              <LucideIcon name="RefreshCw" size="14" />
              刷新
            </el-button>
          </div>
        </div>
        <div class="card-body">
          <div v-if="spaceInfoList.length > 0" class="space-info-list">
            <el-table :data="spaceInfoList" size="small" class="space-info-table">
              <el-table-column label="网盘类型" width="100">
                <template #default="{ row }">
                  <el-tag :type="getProviderTagType(row.provider)" size="small">{{ row.accountName || getProviderLabel(row.provider) }}</el-tag>
                </template>
              </el-table-column>
              <el-table-column label="账户名" min-width="120">
                <template #default="{ row }">
                  <span class="account-name">{{ row.accountId || '默认账号' }}</span>
                </template>
              </el-table-column>
              <el-table-column label="使用情况" width="200">
                <template #default="{ row }">
                  <div v-if="row.available && row.total > 0" class="space-progress-inline">
                    <el-progress 
                      :percentage="Math.round(row.usagePercent)" 
                      :color="getSpaceProgressColor(row.usagePercent)"
                      :stroke-width="6"
                      style="width: 120px"
                    />
                    <span class="usage-text">{{ Math.round(row.usagePercent) }}%</span>
                  </div>
                  <span v-else-if="row.warning" class="warning-text">{{ row.warning }}</span>
                  <span v-else class="no-data">--</span>
                </template>
              </el-table-column>
              <el-table-column label="已用" width="100" align="right">
                <template #default="{ row }">
                  <span v-if="row.available" class="size-used">{{ formatFileSize(row.used) }}</span>
                  <span v-else>--</span>
                </template>
              </el-table-column>
              <el-table-column label="总量" width="100" align="right">
                <template #default="{ row }">
                  <span v-if="row.available && row.total > 0" class="size-total">{{ formatFileSize(row.total) }}</span>
                  <span v-else>--</span>
                </template>
              </el-table-column>
              <el-table-column label="可用" width="100" align="right">
                <template #default="{ row }">
                  <span v-if="row.available && row.free > 0" class="size-free">{{ formatFileSize(row.free) }}</span>
                  <span v-else>--</span>
                </template>
              </el-table-column>
            </el-table>
          </div>
          <el-empty v-else description="暂无空间信息" :image-size="60">
            <el-button type="primary" size="small" @click="fetchSpaceInfo">获取空间信息</el-button>
          </el-empty>
        </div>
      </div>
    </div>

    <!-- 同步统计图表 -->
    <div class="stats-chart-section">
      <div class="vercel-card section-card">
        <div class="card-header">
          <h3 class="card-title">
            <LucideIcon name="BarChart3" size="20" class="title-icon" />
            同步统计
          </h3>
          <div class="chart-controls">
            <el-radio-group v-model="statsGranularity" size="small" @change="fetchSyncStats">
              <el-radio-button label="day">日</el-radio-button>
              <el-radio-button label="week">周</el-radio-button>
              <el-radio-button label="month">月</el-radio-button>
            </el-radio-group>
          </div>
        </div>
        <div class="card-body">
          <div v-if="syncStatsData.length > 0" class="stats-chart">
            <div v-for="item in syncStatsData" :key="item.date" class="chart-bar-item">
              <div class="bar-wrapper">
                <div class="bar-upload" :style="{ height: getBarHeight(item.uploadBytes) }" :title="`上传: ${formatFileSize(item.uploadBytes)}`"></div>
                <div class="bar-download" :style="{ height: getBarHeight(item.downloadBytes) }" :title="`下载: ${formatFileSize(item.downloadBytes)}`"></div>
              </div>
              <div class="bar-label">{{ formatChartDate(item.date) }}</div>
              <div class="bar-value">{{ formatFileSize(item.uploadBytes + item.downloadBytes) }}</div>
            </div>
          </div>
          <el-empty v-else description="暂无统计数据" :image-size="80" />
          
          <div v-if="overallStats" class="overall-stats">
            <el-divider />
            <el-row :gutter="24">
              <el-col :span="6">
                <div class="overall-stat-item">
                  <div class="stat-number">{{ overallStats.totalUploadTasks || 0 }}</div>
                  <div class="stat-label">上传任务</div>
                </div>
              </el-col>
              <el-col :span="6">
                <div class="overall-stat-item">
                  <div class="stat-number">{{ overallStats.totalDownloadTasks || 0 }}</div>
                  <div class="stat-label">下载任务</div>
                </div>
              </el-col>
              <el-col :span="6">
                <div class="overall-stat-item">
                  <div class="stat-number">{{ formatFileSize(overallStats.totalUploadedBytes || 0) }}</div>
                  <div class="stat-label">总上传</div>
                </div>
              </el-col>
              <el-col :span="6">
                <div class="overall-stat-item">
                  <div class="stat-number">{{ formatFileSize(overallStats.totalDownloadedBytes || 0) }}</div>
                  <div class="stat-label">总下载</div>
                </div>
              </el-col>
            </el-row>
          </div>
        </div>
      </div>

      <!-- WebDAV 服务端引导卡片 -->
      <div class="content-column">
        <div class="vercel-card section-card webdav-guide-card">
          <div class="card-header">
            <h3 class="card-title">
              <LucideIcon name="HardDrive" size="20" class="title-icon" />
              WebDAV 服务端
            </h3>
            <el-tag size="small" type="info">本地挂载</el-tag>
          </div>
          <div class="card-body">
            <div class="webdav-intro">
              <p class="webdav-desc">通过 WebDAV 协议将云端文件挂载到本地，像操作本地文件一样管理云端内容。</p>
              <div class="webdav-url">
                <code>http://{{ serverHost }}:{{ serverPort }}/webdav/</code>
                <el-button size="small" text @click="copyWebDavUrl">
                  <LucideIcon name="Copy" size="14" />
                </el-button>
              </div>
            </div>
            
            <el-divider />
            
            <div class="webdav-methods">
              <div class="method-item" @click="showWebDavGuide('windows')">
                <div class="method-icon windows">
                  <LucideIcon name="Monitor" size="20" />
                </div>
                <div class="method-info">
                  <span class="method-name">Windows</span>
                  <span class="method-desc">映射网络驱动器</span>
                </div>
                <LucideIcon name="ChevronRight" size="16" class="method-arrow" />
              </div>
              
              <div class="method-item" @click="showWebDavGuide('macos')">
                <div class="method-icon macos">
                  <LucideIcon name="Laptop" size="20" />
                </div>
                <div class="method-info">
                  <span class="method-name">macOS</span>
                  <span class="method-desc">Finder 连接</span>
                </div>
                <LucideIcon name="ChevronRight" size="16" class="method-arrow" />
              </div>
              
              <div class="method-item" @click="showWebDavGuide('rclone')">
                <div class="method-icon rclone">
                  <LucideIcon name="Terminal" size="20" />
                </div>
                <div class="method-info">
                  <span class="method-name">rclone</span>
                  <span class="method-desc">命令行挂载</span>
                </div>
                <LucideIcon name="ChevronRight" size="16" class="method-arrow" />
              </div>
            </div>
          </div>
        </div>
      </div>
    </div>

    <!-- WebDAV 使用指南弹窗 -->
    <el-dialog
      v-model="webdavGuideVisible"
      :title="webdavGuideTitle"
      width="600px"
      class="vercel-dialog"
    >
      <div class="webdav-guide-content">
        <!-- Windows 指南 -->
        <div v-if="webdavGuideType === 'windows'" class="guide-section">
          <h4>方法一：图形界面映射</h4>
          <ol class="guide-steps">
            <li>打开"此电脑"，点击顶部菜单"计算机" → "映射网络驱动器"</li>
            <li>在文件夹栏输入：<code>http://{{ serverHost }}:{{ serverPort }}/webdav/</code></li>
            <li>勾选"使用其他凭据连接"</li>
            <li>输入用户名和密码（在系统环境变量中配置）</li>
            <li>点击"完成"即可挂载</li>
          </ol>
          
          <h4>方法二：命令行快速挂载</h4>
          <div class="code-block">
            <pre>net use Z: http://{{ serverHost }}:{{ serverPort }}/webdav/ /user:{{ webdavUsername }} {{ webdavPassword }}</pre>
            <el-button size="small" text @click="copyCode('windows-cmd')">
              <LucideIcon name="Copy" size="14" />
            </el-button>
          </div>
        </div>

        <!-- macOS 指南 -->
        <div v-if="webdavGuideType === 'macos'" class="guide-section">
          <h4>方法一：Finder 连接</h4>
          <ol class="guide-steps">
            <li>打开 Finder，点击顶部菜单"前往" → "连接服务器"</li>
            <li>输入服务器地址：<code>http://{{ serverHost }}:{{ serverPort }}/webdav/</code></li>
            <li>点击"连接"</li>
            <li>选择"注册用户"，输入用户名和密码</li>
            <li>点击"连接"即可挂载</li>
          </ol>
          
          <h4>方法二：命令行挂载</h4>
          <div class="code-block">
            <pre>mount_webdav -i http://{{ serverHost }}:{{ serverPort }}/webdav/ ~/WebDAV</pre>
            <el-button size="small" text @click="copyCode('macos-cmd')">
              <LucideIcon name="Copy" size="14" />
            </el-button>
          </div>
        </div>

        <!-- rclone 指南 -->
        <div v-if="webdavGuideType === 'rclone'" class="guide-section">
          <h4>配置 rclone</h4>
          <div class="code-block">
            <pre>rclone config create webdav webdav url=http://{{ serverHost }}:{{ serverPort }}/webdav/ user={{ webdavUsername }} pass={{ webdavPassword }}</pre>
            <el-button size="small" text @click="copyCode('rclone-config')">
              <LucideIcon name="Copy" size="14" />
            </el-button>
          </div>
          
          <h4>挂载到本地目录</h4>
          <div class="code-block">
            <pre># Linux/macOS
rclone mount webdav: /mnt/webdav --daemon

# Windows
rclone mount webdav: Z: --vfs-cache-mode full</pre>
            <el-button size="small" text @click="copyCode('rclone-mount')">
              <LucideIcon name="Copy" size="14" />
            </el-button>
          </div>
          
          <h4>列出文件测试</h4>
          <div class="code-block">
            <pre>rclone ls webdav:</pre>
            <el-button size="small" text @click="copyCode('rclone-ls')">
              <LucideIcon name="Copy" size="14" />
            </el-button>
          </div>
        </div>
      </div>
    </el-dialog>
  </div>
</template>

<script setup>
import { ref, onMounted, onUnmounted, computed } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import LucideIcon from '@/components/LucideIcon'
import { syncApi } from '@/api/sync'
import { videoStrmApi } from '@/api/videoStrm'
import { duplicateApi } from '@/api/duplicate'
import { historyApi } from '@/api/history'
import { clientApi } from '@/api/clients'
import dayjs from 'dayjs'
import { formatSize as formatFileSize } from '@/utils/format'
import { CronExpressionParser } from 'cron-parser'
import { getBackendBaseUrl } from '@/utils/desktopRuntime'

const router = useRouter()
const loading = ref(false)
const currentDate = ref(dayjs().format('YYYY年MM月DD日 dddd'))
const greeting = computed(() => {
  const hour = dayjs().hour()
  if (hour < 6) return '夜深了'
  if (hour < 9) return '早上好'
  if (hour < 12) return '上午好'
  if (hour < 14) return '中午好'
  if (hour < 18) return '下午好'
  return '晚上好'
})

// Data Refs
const stats = ref({ totalBytes: 0 })
const activeTasksCount = ref(0)
const runningTasks = ref([])   // 合并三类运行中进度
const allTasks = ref([])       // 合并三类任务列表
const todayFileCount = ref(0)
const rateLimitStatus = ref(null)
const cloud115IssueStatus = ref(null)
const clientDevices = ref([])
const clientTransfers = ref([])
const onlineClientCount = computed(() => clientDevices.value.filter(client => client.online).length)
const systemInfo = ref({
  os: 'Windows 11',
  javaVersion: '17.0.17',
  uptime: '运行中'
})

// 同步统计
const statsGranularity = ref('day')
const syncStatsData = ref([])
const overallStats = ref(null)
const maxBytesInStats = computed(() => {
  let max = 0
  syncStatsData.value.forEach(item => {
    const total = (item.uploadBytes || 0) + (item.downloadBytes || 0)
    if (total > max) max = total
  })
  return max || 1
})

// 网盘空间监控
const spaceInfoList = ref([])
const spaceInfoLoading = ref(false)

// WebDAV 服务端
const backendUrl = new URL(getBackendBaseUrl())
const serverHost = ref(backendUrl.hostname)
const serverPort = ref(backendUrl.port || (backendUrl.protocol === 'https:' ? '443' : '80'))
const webdavUsername = ref('admin')
const webdavPassword = ref('')
const webdavGuideVisible = ref(false)
const webdavGuideType = ref('windows')
const webdavGuideTitle = computed(() => {
  const titles = { windows: 'Windows 挂载指南', macos: 'macOS 挂载指南', rclone: 'rclone 挂载指南' }
  return titles[webdavGuideType.value] || 'WebDAV 使用指南'
})

const showWebDavGuide = (type) => {
  webdavGuideType.value = type
  webdavGuideVisible.value = true
}

const copyWebDavUrl = () => {
  const url = `http://${serverHost.value}:${serverPort.value}/webdav/`
  navigator.clipboard.writeText(url)
  ElMessage.success('已复制到剪贴板')
}

const copyCode = (type) => {
  const codes = {
    'windows-cmd': `net use Z: http://${serverHost.value}:${serverPort.value}/webdav/ /user:${webdavUsername.value} ${webdavPassword.value}`,
    'macos-cmd': `mount_webdav -i http://${serverHost.value}:${serverPort.value}/webdav/ ~/WebDAV`,
    'rclone-config': `rclone config create webdav webdav url=http://${serverHost.value}:${serverPort.value}/webdav/ user=${webdavUsername.value} pass=${webdavPassword.value}`,
    'rclone-mount': `# Linux/macOS
rclone mount webdav: /mnt/webdav --daemon

# Windows
rclone mount webdav: Z: --vfs-cache-mode full`,
    'rclone-ls': 'rclone ls webdav:'
  }
  const code = codes[type] || ''
  navigator.clipboard.writeText(code)
  ElMessage.success('已复制到剪贴板')
}

let pollingTimer = null

// Fetch Methods
const fetchStats = async () => {
  try {
    const res = await syncApi.getTotalSyncedBytes()
    if (res.success) stats.value.totalBytes = res.data || 0
  } catch (e) { console.error(e) }
}

const fetchAllTasks = async () => {
  try {
    const [syncRes, strmRes, dupRes] = await Promise.all([
      syncApi.getTasks().catch(() => ({ success: false })),
      videoStrmApi.listTasks().catch(() => ({ success: false })),
      duplicateApi.getTasks().catch(() => ({ success: false }))
    ])
    const syncTasks = (syncRes.success ? syncRes.data || [] : []).map(t => ({ ...t, _type: 'sync' }))
    const strmTasks = (strmRes.success ? strmRes.data || [] : []).map(t => ({ ...t, _type: 'strm' }))
    const dupTasks  = (dupRes.success  ? dupRes.data  || [] : []).map(t => ({ ...t, _type: 'dup'  }))
    allTasks.value = [...syncTasks, ...strmTasks, ...dupTasks]
  } catch (e) { console.error(e) }
}

const fetchRunningTasks = async () => {
  try {
    const [syncRes, strmRes, strmProbeRes] = await Promise.all([
      syncApi.getAllRunningProgress().catch(() => ({ success: false })),
      videoStrmApi.getAllRunningProgress().catch(() => ({ success: false })),
      videoStrmApi.getAllRunningProbeProgress().catch(() => ({ success: false }))
    ])
    const syncRunning      = (syncRes.success      ? syncRes.data      || [] : []).map(t => ({ ...t, _type: 'sync' }))
    const strmRunning      = (strmRes.success      ? strmRes.data      || [] : []).map(t => ({ ...t, _type: 'strm', taskName: t.taskName || t.name }))
    const strmProbeRunning = (strmProbeRes.success ? strmProbeRes.data || [] : []).map(t => ({ ...t, _type: 'strm-probe', taskName: (t.taskName || t.name) + ' (探针)' }))
    const clientRunning = clientTransfers.value
      .filter(item => ['RUNNING', 'QUEUED', 'PAUSED', 'PAUSING'].includes(item.status))
      .map(item => ({
        ...item,
        _type: 'client-transfer',
        taskId: item.transferId,
        taskName: item.fileName || '客户端传输',
        phase: item.status,
        status: item.status === 'FAILED' ? 'ERROR' : item.status,
        currentFile: item.localPath || item.remotePath,
        progressPercent: item.totalBytes > 0 ? (Number(item.transferredBytes || 0) * 100 / Number(item.totalBytes)) : 0,
        transferSpeed: item.speedBytesPerSec || 0,
        totalBytes: item.totalBytes || 0,
        transferredBytes: item.transferredBytes || 0
      }))
    runningTasks.value = [...syncRunning, ...strmRunning, ...strmProbeRunning, ...clientRunning]
    activeTasksCount.value = runningTasks.value.length
  } catch (e) { console.error(e) }
}

const fetchClientStatus = async () => {
  try {
    const res = await clientApi.list()
    if (res.success) {
      clientDevices.value = res.data || []
      const progressResults = await Promise.all(
        clientDevices.value.map(client => clientApi.transferProgress(client.clientId).catch(() => ({ success: false })))
      )
      clientTransfers.value = progressResults.flatMap(res => (res.success && res.data) ? res.data : [])
    }
  } catch (e) { console.error(e) }
}

const fetchTodayStats = async () => {
  try {
    const res = await historyApi.getUnifiedStats('SYNC')
    if (res.success) todayFileCount.value = res.data?.todayCount ?? res.data?.total ?? 0
  } catch (e) { console.error(e) }
}

const fetchSystemStatus = async () => {
  try {
    const [rateRes, cloudRes] = await Promise.all([
      syncApi.getRateLimitStatus(),
      syncApi.getCloud115IssueStatus()
    ])
    if (rateRes.success) rateLimitStatus.value = rateRes.data
    if (cloudRes.success) cloud115IssueStatus.value = cloudRes.data
  } catch (e) { console.error(e) }
}

const clearRateLimit = async () => {
  try {
    await syncApi.clearRateLimit()
    ElMessage.success('请求已发送')
    fetchSystemStatus()
  } catch (e) { ElMessage.error('操作失败') }
}

const clearCloud115Issue = async () => {
  try {
    await syncApi.clearCloud115Issue()
    ElMessage.success('请求已发送')
    fetchSystemStatus()
  } catch (e) { ElMessage.error('操作失败') }
}

// 同步统计方法
const fetchSyncStats = async () => {
  try {
    const [statsRes, overallRes] = await Promise.all([
      syncApi.getSyncStats(null, statsGranularity.value),
      syncApi.getOverallStats()
    ])
    if (statsRes.success) {
      syncStatsData.value = statsRes.data || []
    }
    if (overallRes.success) {
      overallStats.value = overallRes.data
    }
  } catch (e) { console.error('获取同步统计失败', e) }
}

const getBarHeight = (bytes) => {
  if (!bytes || maxBytesInStats.value === 0) return '0%'
  const height = (bytes / maxBytesInStats.value) * 100
  return `${Math.max(height, 5)}%` // 最小高度 5%
}

const formatChartDate = (dateStr) => {
  if (!dateStr) return ''
  const date = dayjs(dateStr)
  if (statsGranularity.value === 'month') {
    return date.format('MM月')
  }
  return date.format('MM-DD')
}

// 网盘空间监控方法
const fetchSpaceInfo = async () => {
  spaceInfoLoading.value = true
  try {
    const { spaceInfoApi } = await import('@/api/spaceInfo')
    const res = await spaceInfoApi.getAllSpaceInfo()
    if (res.success) {
      const list = (res.data || []).map(item => ({
        key: `${item.provider}-${item.accountId}`,
        provider: item.provider,
        accountId: item.accountId,
        accountName: item.accountName,
        used: item.usedBytes || 0,
        total: item.totalBytes || 0,
        free: item.availableBytes || 0,
        usagePercent: item.usagePercent || 0,
        available: item.available !== false,
        warning: item.warning
      }))
      spaceInfoList.value = list
    }
  } catch (error) {
    console.error('获取空间信息失败', error)
  } finally {
    spaceInfoLoading.value = false
  }
}

const getProviderTagType = (provider) => {
  const types = {
    'CLOUD115': 'success',
    'BAIDU_PAN': 'primary',
    'ALIYUN_OSS': 'warning',
    'TENCENT_COS': 'warning',
    'AWS_S3': 'warning',
    'WEBDAV': 'info'
  }
  return types[provider] || 'info'
}

const getProviderLabel = (provider) => {
  const labels = {
    'CLOUD115': '115网盘',
    'BAIDU_PAN': '百度网盘',
    'ALIYUN_OSS': '阿里云OSS',
    'TENCENT_COS': '腾讯云COS',
    'AWS_S3': 'AWS S3',
    'WEBDAV': 'WebDAV'
  }
  return labels[provider] || provider
}

const getSpaceProgressColor = (percent) => {
  if (percent >= 90) return '#ef4444'
  if (percent >= 70) return '#f59e0b'
  return '#10b981'
}

const refreshAll = async () => {
  loading.value = true
  await Promise.all([
    fetchStats(),
    fetchAllTasks(),
    fetchClientStatus(),
    fetchSpaceInfo(),
    fetchTodayStats(),
    fetchSystemStatus(),
    fetchSyncStats()
  ])
  await fetchRunningTasks()
  loading.value = false
}

// Formatters
const formatSpeed = (bytesPerSecond) => {
  if (!bytesPerSecond) return '0 B/s'
  return `${formatFileSize(bytesPerSecond)}/s`
}

const formatTime = (time) => {
  if (!time) return '未心跳'
  return dayjs(time).format('MM-DD HH:mm:ss')
}

const getStatusType = (status) => {
  const map = { RUNNING: 'primary', PAUSED: 'warning', ERROR: 'danger', COMPLETED: 'success' }
  return map[status] || 'info'
}

const getProgressStatus = (status) => {
  if (status === 'ERROR' || status === 'FAILED') return 'exception'
  if (status === 'COMPLETED') return 'success'
  if (status === 'PAUSED') return 'warning'
  return ''
}

const getPhaseLabel = (phase) => {
  const map = {
    SCANNING: '扫描中', SYNCING: '同步中', UPLOADING: '上传中',
    DOWNLOADING: '下载中', DELETING: '删除中', FETCHING_DETAILS: '获取信息'
  }
  return map[phase] || phase || '处理中'
}

const getTaskDotClass = (task) => {
  if (task.enabled === false || task.status === 'DISABLED') return 'disabled'
  if (task.status === 'ERROR' || task.status === 'FAILED') return 'error'
  const isRunning = runningTasks.value.some(r =>
    r.taskId === task.id || r.taskName === (task.name || task.taskName)
  )
  if (isRunning) return 'running'
  return 'idle'
}

const getTaskTagType = (task) => {
  if (task.enabled === false || task.status === 'DISABLED') return 'info'
  if (task.status === 'ERROR' || task.status === 'FAILED') return 'danger'
  const isRunning = runningTasks.value.some(r =>
    r.taskId === task.id || r.taskName === (task.name || task.taskName)
  )
  if (isRunning) return 'success'
  return ''
}

const getTaskStatusLabel = (task) => {
  if (task.enabled === false || task.status === 'DISABLED') return '已禁用'
  if (task.status === 'ERROR' || task.status === 'FAILED') return '错误'
  const isRunning = runningTasks.value.some(r =>
    r.taskId === task.id || r.taskName === (task.name || task.taskName)
  )
  if (isRunning) return '运行中'
  return '待机'
}

const parseCron = (cron) => {
  if (!cron) return null
  const parts = cron.trim().split(/\s+/)
  // 支持 5位 (标准 cron) 和 6位 (Quartz: 秒 分 时 日 月 周)
  let s, m, h, dom, mon, dow
  if (parts.length === 6) {
    [s, m, h, dom, mon, dow] = parts
  } else if (parts.length === 5) {
    s = '0'; [m, h, dom, mon, dow] = parts
  } else {
    return null
  }
  const isAny = v => v === '*' || v === '?'
  // 每分钟
  if (m === '*' && isAny(h)) return '每分钟'
  // 每 N 分钟
  const everyMin = m.match(/^\*\/(\d+)$/)
  if (everyMin && isAny(h)) return `每 ${everyMin[1]} 分钟`
  // 每小时
  if (isAny(m) === false && !m.includes('/') && isAny(h)) {
    const min = parseInt(m)
    if (!isNaN(min)) return `每小时 ${min} 分`
  }
  // 每 N 小时
  const everyHour = h.match(/^\*\/(\d+)$/)
  if (everyHour) return `每 ${everyHour[1]} 小时`
  // 固定时间 每天
  if (!h.includes('*') && !h.includes('/') && !m.includes('*') && (isAny(dom) || isAny(dow))) {
    return `每天 ${h.padStart(2,'0')}:${m.padStart(2,'0')}`
  }
  // 每天固定时间 dom=*
  if (isAny(dom) && isAny(dow) && !h.includes('*')) {
    return `每天 ${h.padStart(2,'0')}:${m.padStart(2,'0')}`
  }
  // 每月某日
  if (!isAny(dom) && !dom.includes('*') && !dom.includes('/')) {
    const dayNum = parseInt(dom)
    if (!isNaN(dayNum)) return `每月 ${dayNum} 日 ${h.padStart(2,'0')}:${m.padStart(2,'0')}`
  }
  // 每周
  const weekMap = { '0':'日','1':'一','2':'二','3':'三','4':'四','5':'五','6':'六','7':'日' }
  if (!isAny(dow) && !dow.includes('*') && !dow.includes('/')) {
    const days = dow.split(',').map(d => weekMap[d] || d).join('、')
    return `每周${days} ${h.padStart(2,'0')}:${m.padStart(2,'0')}`
  }
  return null
}

const getNextRunTime = (cron) => {
  if (!cron) return null
  try {
    // Quartz 6位去掉秒字段转为标准5位
    const parts = cron.trim().split(/\s+/)
    const expr = parts.length === 6 ? parts.slice(1).join(' ') : cron
    const interval = CronExpressionParser.parse(expr)
    const next = interval.next().toDate()
    const diff = dayjs(next).diff(dayjs(), 'minute')
    if (diff < 60) return `${diff} 分钟后`
    if (diff < 1440) return `${Math.floor(diff / 60)} 小时后`
    return dayjs(next).format('MM-DD HH:mm')
  } catch (e) {
    return null
  }
}

const getTaskMetaText = (task) => {
  const parts = []
  const isPaused = task.status === 'PAUSED' || task.enabled === false || task.status === 'DISABLED'

  if (isPaused) {
    parts.push(task.enabled === false || task.status === 'DISABLED' ? '已禁用' : '已暂停')
  }

  if (task.lastRunTime) parts.push(`上次运行: ${dayjs(task.lastRunTime).format('MM-DD HH:mm')}`)

  // 排重任务有独立的 scheduleEnabled 字段，为 false 时不展示定时计划
  const scheduleActive = task._type !== 'dup' || task.scheduleEnabled === true

  if (task.cronExpression && scheduleActive) {
    const readable = parseCron(task.cronExpression)
    if (readable) parts.push(`计划运行: ${readable}`)
    if (!isPaused) {
      const next = getNextRunTime(task.cronExpression)
      if (next) parts.push(`下次运行: ${next}`)
    }
    if (!readable) parts.push(`计划: ${task.cronExpression}`)
  }

  if (parts.length === 0) parts.push('手动触发')

  return parts.join(' · ')
}

const getTaskTypeLabel = (type) => {
  if (type === 'sync')  return '文件同步'
  if (type === 'strm')  return '视频Strm'
  if (type === 'dup')   return '文件排重'
  return ''
}

const getTaskTypeTagType = (type) => {
  if (type === 'sync')  return 'primary'
  if (type === 'strm')  return 'warning'
  if (type === 'dup')   return 'danger'
  if (type === 'client-transfer') return 'primary'
  return 'info'
}

const getRunningTypeLabel = (type) => {
  if (type === 'sync')       return '文件同步'
  if (type === 'strm')       return '视频Strm'
  if (type === 'strm-probe') return '视频探针'
  if (type === 'client-transfer') return '客户端传输'
  if (type === 'dup')        return '文件排重'
  return ''
}

// Lifecycle
onMounted(() => {
  refreshAll()
  pollingTimer = setInterval(() => {
    fetchRunningTasks()
    fetchClientStatus()
    fetchSystemStatus()
  }, 3000)
})

onUnmounted(() => {
  if (pollingTimer) clearInterval(pollingTimer)
})
</script>

<style lang="scss" scoped>
.dashboard-container {
  padding: var(--space-5) var(--space-4);
}

// Header
.dashboard-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: var(--space-6);

  .display-hero {
    font-size: 2rem;
    font-weight: 700;
    color: var(--gray-900);
    letter-spacing: -0.02em;
    line-height: 1.2;
    margin: 0 0 var(--space-1) 0;
  }

  .date-row {
    display: flex;
    align-items: center;
    gap: var(--space-3);
  }

  .date-text {
    color: var(--gray-600);
    font-size: 0.875rem;
  }

  .system-mini-info {
    color: var(--gray-500);
    font-size: 0.75rem;
    padding: 2px 10px;
    background: var(--gray-50);
    border-radius: 12px;
    border: var(--shadow-border);
  }

  .refresh-btn {
    border-radius: var(--radius-sm);
    display: flex;
    align-items: center;
    gap: 6px;
  }
}

// Stats Grid - Vercel Design System responsive grid
.stats-grid {
  display: grid;
  grid-template-columns: repeat(6, 1fr);
  gap: var(--space-4);
  margin-bottom: var(--space-6);

  @media (max-width: 1280px) {
    grid-template-columns: repeat(3, 1fr);
  }

  @media (max-width: 768px) {
    grid-template-columns: repeat(2, 1fr);
  }

  @media (max-width: 480px) {
    grid-template-columns: 1fr;
  }
}

.stat-card {
  display: flex;
  align-items: center;
  gap: var(--space-3);
  padding: var(--space-4);
  transition: transform 0.2s ease, box-shadow 0.2s ease;

  &:hover {
    transform: translateY(-2px);
    box-shadow: var(--shadow-card);
  }

  .stat-icon {
    width: 40px;
    height: 40px;
    border-radius: var(--radius-md);
    display: flex;
    align-items: center;
    justify-content: center;
    flex-shrink: 0;
    background: var(--gray-100);
    color: var(--gray-600);
    transition: all 0.2s ease;

    // Muted style (default)
    &.muted {
      background: var(--gray-100);
      color: var(--gray-600);
    }

    // Error state
    &.error {
      background: rgba(239, 68, 68, 0.1);
      color: #ef4444;
    }
  }

  .stat-info {
    display: flex;
    flex-direction: column;
    min-width: 0;

    .stat-label {
      font-size: 0.8rem;
      color: var(--gray-500);
      margin-bottom: 2px;
      white-space: nowrap;
    }

    .stat-value {
      font-size: 1.15rem;
      font-weight: 600;
      color: var(--gray-900);
      white-space: nowrap;

      &.text-warning { color: #d97706; }
      &.text-error { color: #dc2626; }
    }
  }
}

// Main Content Grid
.main-content-grid {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: var(--space-5);
  align-items: stretch;

  @media (max-width: 1024px) {
    grid-template-columns: 1fr;
  }
}

.content-column {
  display: flex;
  flex-direction: column;
  min-height: 0;
}

.section-card {
  overflow: hidden;
  display: flex;
  flex-direction: column;
  flex: 1;

  .card-header {
    padding: var(--space-4) var(--space-5);
    border-bottom: 1px solid var(--gray-100);
    display: flex;
    justify-content: space-between;
    align-items: center;

    .card-title {
      font-size: 1rem;
      font-weight: 600;
      color: var(--gray-900);
      margin: 0;
      display: flex;
      align-items: center;
      gap: var(--space-2);

      .title-icon { color: var(--gray-500); }
    }
  }

  .card-body {
    padding: var(--space-5);
    flex: 1;
    overflow: auto;

    &.padding-0 {
      padding: 0;
    }
  }
}

// All Tasks List
.task-total-badge {
  font-size: 0.8rem;
  color: var(--gray-500);
}

.task-list {
  display: flex;
  flex-direction: column;
}

.task-list-item {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: var(--space-3) var(--space-5);
  border-bottom: 1px solid var(--gray-100);
  transition: background 0.15s ease;
  gap: var(--space-2);

  &:last-child { border-bottom: none; }
  &:hover { background: var(--gray-50); }

  .task-left {
    display: flex;
    align-items: center;
    gap: var(--space-3);
    min-width: 0;
    flex: 1;
  }

  .task-right {
    display: flex;
    align-items: center;
    gap: 6px;
    flex-shrink: 0;
  }

  .type-tag {
    font-size: 0.7rem;
  }

  .task-status-dot {
    width: 8px;
    height: 8px;
    border-radius: 50%;
    flex-shrink: 0;

    &.running {
      background: #22c55e;
      box-shadow: 0 0 0 3px rgba(34, 197, 94, 0.2);
      animation: pulse 1.5s infinite;
    }
    &.idle { background: var(--gray-500); }
    &.disabled { background: var(--gray-100); }
    &.error { background: #ef4444; }
  }

  .task-text {
    display: flex;
    flex-direction: column;
    min-width: 0;

    .task-name {
      font-size: 0.9rem;
      font-weight: 500;
      color: var(--gray-900);
      white-space: nowrap;
      overflow: hidden;
      text-overflow: ellipsis;
    }

    .task-meta {
      font-size: 0.75rem;
      color: var(--gray-500);
      margin-top: 2px;
    }
  }
}

@keyframes pulse {
  0%, 100% { box-shadow: 0 0 0 3px rgba(34, 197, 94, 0.2); }
  50% { box-shadow: 0 0 0 5px rgba(34, 197, 94, 0.1); }
}

// Vercel Alerts
.vercel-alert {
  display: flex;
  align-items: flex-start;
  gap: var(--space-3);
  padding: var(--space-3) var(--space-4);
  border-radius: var(--radius-sm);
  margin-bottom: var(--space-4);
  border: 1px solid transparent;

  &.vercel-alert-warning {
    background: #fffbeb;
    border-color: #fcd34d;
    .alert-icon { color: #d97706; }
    .alert-title { color: #92400e; }
    .alert-desc { color: #b45309; }
  }

  &.vercel-alert-error {
    background: #fef2f2;
    border-color: #fca5a5;
    .alert-icon { color: #dc2626; }
    .alert-title { color: #991b1b; }
    .alert-desc { color: #b91c1c; }
  }

  .alert-content {
    flex: 1;
    .alert-title { font-weight: 600; font-size: 0.9rem; margin-bottom: 2px; }
    .alert-desc { font-size: 0.82rem; line-height: 1.4; }
  }
}

// Running Tasks
.running-tasks-list {
  display: flex;
  flex-direction: column;
  gap: var(--space-4);
}

.task-progress-item {
  padding: var(--space-4);
  background: var(--gray-50);
  transition: transform 0.2s ease, box-shadow 0.2s ease;

  &:hover {
    transform: translateY(-1px);
    box-shadow: var(--shadow-card);
  }

  .task-info-row {
    display: flex;
    justify-content: space-between;
    align-items: center;
    margin-bottom: var(--space-3);

    > .el-tag {
      flex-shrink: 0;
      margin-left: var(--space-2);
    }

    .task-name-group {
      display: flex;
      align-items: center;
      gap: 6px;
      min-width: 0;
      flex: 1;
      margin-right: var(--space-2);

      .type-tag-sm { flex-shrink: 0; font-size: 0.7rem; }

      .task-name {
        font-weight: 600;
        color: var(--gray-900);
        font-size: 0.95rem;
        white-space: nowrap;
        overflow: hidden;
        text-overflow: ellipsis;
      }
    }
  }

  // Vercel Progress Bar
  .vercel-progress {
    display: flex;
    align-items: center;
    gap: var(--space-3);
    margin-bottom: var(--space-3);

    :deep(.el-progress) { 
      flex: 1;
      
      .el-progress-bar__outer {
        background-color: var(--gray-100);
        border-radius: 4px;
      }
      
      .el-progress-bar__inner {
        border-radius: 4px;
        background: linear-gradient(90deg, var(--link-blue), #3898ff);
      }
    }

    .progress-text {
      font-size: 0.875rem;
      font-weight: 600;
      color: var(--link-blue);
      width: 56px;
      text-align: right;
      flex-shrink: 0;
    }
  }

  .task-meta-row {
    display: flex;
    justify-content: space-between;
    align-items: center;
    font-size: 0.8rem;
    color: var(--gray-500);

    .meta-item {
      display: flex;
      align-items: center;
      gap: 6px;
      max-width: 55%;

      .label { color: var(--gray-500); }

      .filename {
        color: var(--gray-600);
        white-space: nowrap;
        overflow: hidden;
        text-overflow: ellipsis;
      }
    }

    .meta-stats {
      display: flex;
      gap: var(--space-2);

      .stat-pill {
        background: var(--gray-100);
        padding: 2px 8px;
        border-radius: 4px;
        display: flex;
        align-items: center;
        gap: 4px;
        font-size: 0.75rem;

        &.speed { 
          background: rgba(0, 114, 245, 0.1); 
          color: var(--link-blue); 
        }
      }
    }
  }
}

// Empty States
.empty-state {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  padding: var(--space-10) 0;
  color: var(--gray-500);

  .empty-icon-wrapper {
    width: 80px;
    height: 80px;
    background: var(--gray-100);
    border-radius: 50%;
    display: flex;
    align-items: center;
    justify-content: center;
    margin-bottom: var(--space-4);
    color: var(--gray-500);
  }

  p {
    margin: 0;
    font-size: 0.875rem;
  }
}

.empty-list {
  text-align: center;
  padding: var(--space-10) var(--space-5);
  color: var(--gray-500);
  font-size: 0.875rem;
}

// 网盘空间监控样式
.space-info-section {
  margin-top: 24px;
  
  .space-info-table {
    .account-name {
      font-weight: 500;
      color: var(--gray-700);
    }
    
    .provider-with-account {
      display: flex;
      align-items: center;
      gap: 8px;
      
      .account-name-inline {
        font-size: 0.875rem;
        color: var(--gray-700);
        font-weight: 500;
      }
    }
    
    .space-progress-inline {
      display: flex;
      align-items: center;
      gap: 8px;
      
      .usage-text {
        font-size: 0.75rem;
        color: var(--gray-500);
        min-width: 35px;
      }
    }
    
    .warning-text {
      font-size: 0.75rem;
      color: var(--gray-500);
    }
    
    .no-data {
      color: var(--gray-400);
    }
    
    .size-used {
      color: var(--color-error);
      font-weight: 500;
    }
    
    .size-total {
      color: var(--gray-700);
      font-weight: 500;
    }
    
    .size-free {
      color: var(--color-success);
      font-weight: 500;
    }
  }
}

.client-section {
  margin-top: 24px;
}

.client-list {
  display: flex;
  flex-direction: column;
}

.client-list-item {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-3);
  padding: var(--space-3) var(--space-5);
  border-bottom: 1px solid var(--gray-100);

  &:last-child {
    border-bottom: none;
  }

  .client-main {
    display: flex;
    align-items: center;
    gap: var(--space-3);
    min-width: 0;
  }
}

// 同步统计图表样式
.stats-chart-section {
  margin-top: 24px;
  
  .chart-controls {
    margin-left: auto;
  }
  
  .stats-chart {
    display: flex;
    align-items: flex-end;
    justify-content: space-around;
    height: 200px;
    padding: 20px 0;
    gap: 8px;
    
    .chart-bar-item {
      flex: 1;
      display: flex;
      flex-direction: column;
      align-items: center;
      min-width: 40px;
      max-width: 80px;
      
      .bar-wrapper {
        display: flex;
        align-items: flex-end;
        justify-content: center;
        gap: 2px;
        height: 140px;
        width: 100%;
        
        .bar-upload {
          width: 12px;
          background: linear-gradient(to top, #10b981, #34d399);
          border-radius: 2px 2px 0 0;
          transition: height 0.3s ease;
          min-height: 2px;
        }
        
        .bar-download {
          width: 12px;
          background: linear-gradient(to top, #3b82f6, #60a5fa);
          border-radius: 2px 2px 0 0;
          transition: height 0.3s ease;
          min-height: 2px;
        }
      }
      
      .bar-label {
        font-size: 0.75rem;
        color: var(--gray-500);
        margin-top: 8px;
        white-space: nowrap;
      }
      
      .bar-value {
        font-size: 0.625rem;
        color: var(--gray-400);
        margin-top: 2px;
      }
    }
  }
  
  .overall-stats {
    padding: 0 16px 16px;
    
    .overall-stat-item {
      text-align: center;
      padding: 12px;
      background: var(--gray-50);
      border-radius: var(--radius-sm);
      
      .stat-number {
        font-size: 1.25rem;
        font-weight: 700;
        color: var(--gray-900);
        margin-bottom: 4px;
      }
      
      .stat-label {
        font-size: 0.75rem;
        color: var(--gray-500);
      }
    }
  }
}

// WebDAV 引导卡片样式
.webdav-guide-card {
  margin-top: var(--space-4);
  .webdav-intro {
    .webdav-desc {
      font-size: 0.875rem;
      color: var(--gray-600);
      margin: 0 0 12px 0;
      line-height: 1.5;
    }
    
    .webdav-url {
      display: flex;
      align-items: center;
      gap: 8px;
      padding: 10px 12px;
      background: var(--gray-100);
      border-radius: var(--radius-sm);
      
      code {
        flex: 1;
        font-family: monospace;
        font-size: 0.8125rem;
        color: var(--gray-700);
        word-break: break-all;
      }
      
      .el-button {
        flex-shrink: 0;
      }
    }
  }
  
  .webdav-methods {
    .method-item {
      display: flex;
      align-items: center;
      gap: 12px;
      padding: 12px;
      border-radius: var(--radius-sm);
      cursor: pointer;
      transition: all var(--transition-fast);
      margin-bottom: 8px;
      
      &:last-child {
        margin-bottom: 0;
      }
      
      &:hover {
        background: var(--gray-50);
        
        .method-arrow {
          transform: translateX(4px);
          color: var(--gray-700);
        }
      }
      
      .method-icon {
        width: 40px;
        height: 40px;
        border-radius: var(--radius-md);
        display: flex;
        align-items: center;
        justify-content: center;
        
        &.windows {
          background: rgba(0, 120, 212, 0.1);
          color: #0078D4;
        }
        
        &.macos {
          background: rgba(0, 0, 0, 0.08);
          color: #333;
        }
        
        &.rclone {
          background: rgba(102, 187, 106, 0.1);
          color: #66BB6A;
        }
      }
      
      .method-info {
        flex: 1;
        display: flex;
        flex-direction: column;
        
        .method-name {
          font-size: 0.9375rem;
          font-weight: 600;
          color: var(--gray-900);
        }
        
        .method-desc {
          font-size: 0.75rem;
          color: var(--gray-500);
          margin-top: 2px;
        }
      }
      
      .method-arrow {
        color: var(--gray-400);
        transition: all var(--transition-fast);
      }
    }
  }
}

// WebDAV 指南弹窗样式
.webdav-guide-content {
  .guide-section {
    h4 {
      font-size: 0.9375rem;
      font-weight: 600;
      color: var(--gray-900);
      margin: 20px 0 12px 0;
      
      &:first-child {
        margin-top: 0;
      }
    }
    
    .guide-steps {
      padding-left: 20px;
      margin: 0 0 16px 0;
      
      li {
        font-size: 0.875rem;
        color: var(--gray-700);
        line-height: 1.6;
        margin-bottom: 8px;
        
        code {
          background: var(--gray-100);
          padding: 2px 6px;
          border-radius: 4px;
          font-family: monospace;
          font-size: 0.8125rem;
          color: var(--gray-900);
        }
      }
    }
    
    .code-block {
      position: relative;
      background: var(--gray-900);
      border-radius: var(--radius-md);
      padding: 16px;
      margin: 12px 0;
      
      pre {
        margin: 0;
        color: var(--gray-300);
        font-family: monospace;
        font-size: 0.8125rem;
        line-height: 1.5;
        white-space: pre-wrap;
        word-break: break-all;
        padding-right: 40px;
      }
      
      .el-button {
        position: absolute;
        top: 8px;
        right: 8px;
        color: var(--gray-400);
        
        &:hover {
          color: var(--pure-white);
        }
      }
    }
  }
}
</style>
