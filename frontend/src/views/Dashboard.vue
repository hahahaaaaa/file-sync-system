<template>
  <div class="space-y-6">
    <!-- Header Section -->
    <div class="flex items-center justify-between max-md:flex-col max-md:items-stretch max-md:gap-3">
      <div>
        <h1 class="text-2xl font-semibold tracking-heading text-gray-900 max-md:text-lg">{{ greeting }}，这里的每一刻都在同步</h1>
        <div class="mt-1 flex items-center gap-3 max-md:flex-wrap max-md:gap-1">
          <span class="text-sm text-gray-500">{{ currentDate }}</span>
          <span class="rounded-pill bg-gray-50 px-2.5 py-0.5 text-xs text-gray-500 shadow-border-light">{{ systemInfo.os }} · Java {{ systemInfo.javaVersion }} · {{ systemInfo.uptime }}</span>
        </div>
      </div>
      <GButton type="primary" icon="RefreshCw" :loading="loading" class="max-md:h-11 max-md:w-full" @click="refreshAll">刷新数据</GButton>
    </div>

    <!-- Stats Grid -->
    <div class="grid grid-cols-2 gap-4 md:grid-cols-3 xl:grid-cols-6 max-md:gap-2 max-md:[&>.g-card]:p-2 max-md:[&>.g-card]:gap-2 max-md:[&_.whitespace-nowrap]:whitespace-normal max-md:[overflow-wrap:anywhere]">
      <div class="g-card flex items-center gap-3 p-4">
        <div class="flex h-10 w-10 shrink-0 items-center justify-center rounded-md bg-gray-100 text-gray-600">
          <LucideIcon name="ArrowUpDown" size="22" />
        </div>
        <div class="flex min-w-0 flex-col">
          <span class="mb-0.5 whitespace-nowrap text-[13px] text-gray-500">总同步流量</span>
          <span class="whitespace-nowrap text-lg font-semibold text-gray-900">{{ formatFileSize(stats.totalBytes) }}</span>
        </div>
      </div>

      <div class="g-card flex items-center gap-3 p-4">
        <div class="flex h-10 w-10 shrink-0 items-center justify-center rounded-md bg-gray-100 text-gray-600">
          <LucideIcon name="Activity" size="22" />
        </div>
        <div class="flex min-w-0 flex-col">
          <span class="mb-0.5 whitespace-nowrap text-[13px] text-gray-500">运行中任务</span>
          <span class="whitespace-nowrap text-lg font-semibold text-gray-900">{{ activeTasksCount }}</span>
        </div>
      </div>

      <div class="g-card flex items-center gap-3 p-4">
        <div class="flex h-10 w-10 shrink-0 items-center justify-center rounded-md bg-gray-100 text-gray-600">
          <LucideIcon name="Files" size="22" />
        </div>
        <div class="flex min-w-0 flex-col">
          <span class="mb-0.5 whitespace-nowrap text-[13px] text-gray-500">今日同步文件</span>
          <span class="whitespace-nowrap text-lg font-semibold text-gray-900">{{ todayFileCount }}</span>
        </div>
      </div>

      <div class="g-card flex items-center gap-3 p-4">
        <div class="flex h-10 w-10 shrink-0 items-center justify-center rounded-md bg-gray-100 text-gray-600">
          <LucideIcon name="Layers" size="22" />
        </div>
        <div class="flex min-w-0 flex-col">
          <span class="mb-0.5 whitespace-nowrap text-[13px] text-gray-500">全部任务</span>
          <span class="whitespace-nowrap text-lg font-semibold text-gray-900">{{ allTasks.length }}</span>
        </div>
      </div>

      <div class="g-card flex items-center gap-3 p-4">
        <div
          class="flex h-10 w-10 shrink-0 items-center justify-center rounded-md"
          :class="rateLimitStatus?.rateLimited ? 'bg-danger-light text-danger-text' : 'bg-gray-100 text-gray-600'"
        >
          <LucideIcon name="Shield" size="22" />
        </div>
        <div class="flex min-w-0 flex-col">
          <span class="mb-0.5 whitespace-nowrap text-[13px] text-gray-500">系统状态</span>
          <span class="whitespace-nowrap text-lg font-semibold text-gray-900" :class="{ 'text-warning-text': rateLimitStatus?.rateLimited }">
            {{ rateLimitStatus?.rateLimited ? '风控限制中' : '运行正常' }}
          </span>
        </div>
      </div>

      <div class="g-card flex items-center gap-3 p-4">
        <div
          class="flex h-10 w-10 shrink-0 items-center justify-center rounded-md"
          :class="cloud115IssueStatus?.blocked ? 'bg-danger-light text-danger-text' : 'bg-gray-100 text-gray-600'"
        >
          <LucideIcon name="Cloud" size="22" />
        </div>
        <div class="flex min-w-0 flex-col">
          <span class="mb-0.5 whitespace-nowrap text-[13px] text-gray-500">115网盘状态</span>
          <span class="whitespace-nowrap text-lg font-semibold text-gray-900" :class="{ 'text-danger-text': cloud115IssueStatus?.blocked }">
            {{ cloud115IssueStatus?.blocked ? '需要验证' : '连接正常' }}
          </span>
        </div>
      </div>

      <div class="g-card flex items-center gap-3 p-4">
        <div
          class="flex h-10 w-10 shrink-0 items-center justify-center rounded-md"
          :class="onlineClientCount > 0 ? 'bg-gray-100 text-gray-600' : 'bg-danger-light text-danger-text'"
        >
          <LucideIcon name="MonitorCog" size="22" />
        </div>
        <div class="flex min-w-0 flex-col">
          <span class="mb-0.5 whitespace-nowrap text-[13px] text-gray-500">Windows客户端</span>
          <span class="whitespace-nowrap text-lg font-semibold text-gray-900">{{ onlineClientCount }}/{{ clientDevices.length }} 在线</span>
        </div>
      </div>
    </div>

    <!-- Main Content Grid -->
    <div class="grid grid-cols-1 items-stretch gap-5 lg:grid-cols-2">
      <!-- Left Column: All Tasks -->
      <div class="flex min-h-0 flex-col">
        <div class="g-card flex flex-1 flex-col overflow-hidden">
          <div class="flex items-center justify-between px-5 py-4 shadow-[0_1px_0_0_rgba(0,0,0,0.08)]">
            <h3 class="flex items-center gap-2 text-base font-semibold text-gray-900">
              <LucideIcon name="ListTodo" size="20" class="text-gray-500" />
              全部任务
            </h3>
            <span class="text-[13px] text-gray-500">共 {{ visibleTasks.length }} 个</span>
          </div>
          <div class="flex flex-wrap gap-1 px-4 py-2">
            <button v-for="item in taskFilters" :key="item.key" type="button"
              class="rounded px-3 py-2 text-xs max-md:min-h-11"
              :aria-pressed="taskFilter === item.key"
              :class="taskFilter === item.key ? 'bg-gray-900 text-white' : 'text-gray-600 hover:bg-gray-100'"
              @click="taskFilter = item.key">{{ item.label }} {{ item.count }}</button>
          </div>
          <div class="max-h-[540px] flex-1 overflow-auto">
            <div v-if="visibleTasks.length > 0" class="divide-y divide-gray-100">
              <div
                v-for="task in visibleTasks"
                :key="`${task._type}-${task.id}`"
                class="flex items-center justify-between gap-2 px-5 py-3 transition-colors hover:bg-gray-50"
              >
                <div class="flex min-w-0 flex-1 items-center gap-3">
                  <div
                    class="h-2 w-2 shrink-0 rounded-full"
                    :class="{ running: 'dot-running bg-success', idle: 'bg-gray-500', disabled: 'bg-gray-100', error: 'bg-danger' }[getTaskDotClass(task)]"
                  ></div>
                  <div class="flex min-w-0 flex-col">
                    <button v-if="isNovelTask(task)" type="button" class="truncate text-left text-sm font-medium text-gray-900 hover:underline"
                      :title="task.taskName" @click="openNovelTasks(task)">{{ task.taskName }}</button>
                    <span v-else class="truncate text-sm font-medium text-gray-900">{{ task.name || task.taskName }}</span>
                    <span v-if="!isNovelTask(task) || task.meta" class="mt-0.5 text-xs text-gray-500">{{ getTaskMetaText(task) }}</span>
                  </div>
                </div>
                <div class="flex shrink-0 items-center gap-1.5">
                  <GTag :type="{ primary: 'blue', warning: 'warning', danger: 'danger', info: 'info' }[getTaskTypeTagType(task._type)] || 'info'">{{ getTaskTypeLabel(task._type) }}</GTag>
                  <GTag :type="{ info: 'info', danger: 'danger', success: 'success' }[getTaskTagType(task)] || 'info'">{{ getTaskStatusLabel(task) }}</GTag>
                </div>
              </div>
            </div>
            <div v-else class="px-5 py-10 text-center text-sm text-gray-500">暂无任务</div>
          </div>
        </div>
      </div>

      <!-- Right Column: Running Tasks -->
      <div class="flex min-h-0 flex-col">
        <div class="g-card flex flex-1 flex-col overflow-hidden">
          <div class="flex items-center justify-between px-5 py-4 shadow-[0_1px_0_0_rgba(0,0,0,0.08)]">
            <h3 class="flex items-center gap-2 text-base font-semibold text-gray-900">
              <LucideIcon name="PlayCircle" size="20" class="text-gray-500" />
              正在运行
            </h3>
            <GTag v-if="activeTasksCount > 0" type="success">{{ activeTasksCount }} 个运行中</GTag>
            <GTag v-else>暂无运行任务</GTag>
          </div>

          <div class="flex-1 overflow-auto p-5">
            <!-- Rate Limit Warning -->
            <div v-if="rateLimitStatus?.rateLimited" class="mb-4 flex items-start gap-3 rounded-md bg-warning-light p-3">
              <LucideIcon name="AlertTriangle" size="20" class="mt-0.5 shrink-0 text-warning-text" />
              <div class="min-w-0 flex-1">
                <div class="text-sm font-semibold text-warning-text">API 请求频率限制中</div>
                <div class="mt-0.5 text-[13px] leading-snug text-warning-text">等待 {{ rateLimitStatus.remainingSeconds }} 秒后继续，队列 {{ rateLimitStatus.pendingCount }} 个请求。</div>
              </div>
              <GButton size="small" class="shrink-0" @click="clearRateLimit">清除</GButton>
            </div>

            <!-- 115 Issue Warning -->
            <div v-if="cloud115IssueStatus?.blocked" class="mb-4 flex items-start gap-3 rounded-md bg-danger-light p-3">
              <LucideIcon name="ShieldAlert" size="20" class="mt-0.5 shrink-0 text-danger-text" />
              <div class="min-w-0 flex-1">
                <div class="text-sm font-semibold text-danger-text">115网盘需要安全验证</div>
                <div class="mt-0.5 text-[13px] leading-snug text-danger-text">请在手机App完成验证后点击恢复同步。</div>
              </div>
              <GButton size="small" class="shrink-0" @click="clearCloud115Issue">已验证</GButton>
            </div>

            <!-- Running Task List -->
            <div v-if="runningTasks.length > 0" class="flex flex-col gap-4">
              <div
                v-for="task in runningTasks"
                :key="`${task._type}-${task.taskId}`"
                class="rounded-md bg-gray-50 p-4 shadow-border-light transition-shadow hover:shadow-card"
              >
                <div class="mb-3 flex items-center justify-between">
                  <div class="mr-2 flex min-w-0 flex-1 items-center gap-1.5">
                    <GTag class="shrink-0" :type="{ primary: 'blue', warning: 'warning', danger: 'danger', info: 'info' }[getTaskTypeTagType(task._type)] || 'info'">{{ getRunningTypeLabel(task._type) }}</GTag>
                    <button v-if="isNovelTask(task)" type="button" class="truncate text-left text-[15px] font-semibold text-gray-900 hover:underline"
                      :title="task.taskName" @click="openNovelTasks(task)">{{ task.taskName }}</button>
                    <span v-else class="truncate text-[15px] font-semibold text-gray-900">{{ task.taskName }}</span>
                  </div>
                  <GTag class="shrink-0" :type="{ primary: 'blue', warning: 'warning', danger: 'danger', success: 'success', info: 'info' }[getStatusType(task.status)] || 'info'">{{ getPhaseLabel(task.phase) }}</GTag>
                </div>

                <div class="mb-3 flex items-center gap-3">
                  <div class="min-w-0 flex-1">
                    <GProgress
                      :percentage="Number(task.progressPercent || 0)"
                      :status="getProgressStatus(task.status)"
                      :show-text="false"
                    />
                  </div>
                  <span class="w-14 shrink-0 text-right text-sm font-semibold text-link">{{ Number(task.progressPercent || 0).toFixed(1) }}%</span>
                </div>

                <div class="flex items-center justify-between text-[13px] text-gray-500">
                  <div class="flex max-w-[55%] items-center gap-1.5">
                    <span class="shrink-0 text-gray-500">{{ isNovelTask(task) ? '当前采集' : '当前文件' }}</span>
                    <span class="truncate text-gray-600" :title="task.currentFile">{{ task.currentFile || '--' }}</span>
                  </div>
                  <div class="flex shrink-0 gap-2">
                    <span v-if="task.fetchPhase" class="flex items-center gap-1 rounded-sm bg-gray-100 px-2 py-0.5 text-xs">{{ task.fetchPhase }}</span>
                    <span v-if="task.transferSpeed > 0" class="flex items-center gap-1 rounded-sm bg-info-light px-2 py-0.5 text-xs text-link">
                      <LucideIcon name="Zap" size="12" /> {{ formatSpeed(task.transferSpeed) }}
                    </span>
                    <span v-if="task.totalBytes > 0" class="flex items-center gap-1 rounded-sm bg-gray-100 px-2 py-0.5 text-xs">
                      {{ formatFileSize(task.transferredBytes) }} / {{ formatFileSize(task.totalBytes) }}
                    </span>
                  </div>
                </div>
              </div>
            </div>

            <div v-else class="flex flex-col items-center justify-center py-10 text-gray-500">
              <div class="mb-4 flex h-20 w-20 items-center justify-center rounded-full bg-gray-100 text-gray-500">
                <LucideIcon name="CheckCircle" size="48" />
              </div>
              <p class="m-0 text-sm">暂无运行中的任务</p>
            </div>
          </div>
        </div>
      </div>
    </div>

    <!-- Windows 客户端 -->
    <div class="g-card overflow-hidden">
      <div class="flex items-center justify-between px-5 py-4 shadow-[0_1px_0_0_rgba(0,0,0,0.08)]">
        <h3 class="flex items-center gap-2 text-base font-semibold text-gray-900">
          <LucideIcon name="MonitorCog" size="20" class="text-gray-500" />
          Windows 客户端
        </h3>
        <GTag>{{ clientTransfers.length }} 个传输记录</GTag>
      </div>
      <div>
        <div v-if="clientDevices.length > 0" class="divide-y divide-gray-100">
          <div
            v-for="client in clientDevices"
            :key="client.clientId"
            class="flex items-center justify-between gap-3 px-5 py-3 transition-colors hover:bg-gray-50"
          >
            <div class="flex min-w-0 items-center gap-3">
              <div class="h-2 w-2 shrink-0 rounded-full" :class="client.online ? 'dot-running bg-success' : 'bg-gray-500'"></div>
              <div class="flex min-w-0 flex-col">
                <span class="truncate text-sm font-medium text-gray-900">{{ client.name || client.hostname || client.clientId }}</span>
                <span class="mt-0.5 text-xs text-gray-500">{{ client.os || '-' }} {{ client.arch || '' }} · {{ client.version || '-' }} · {{ formatTime(client.lastHeartbeatAt) }}</span>
              </div>
            </div>
            <GTag class="shrink-0" :type="client.online ? 'success' : 'info'">{{ client.online ? '在线' : '离线' }}</GTag>
          </div>
        </div>
        <div v-else class="px-5 py-10 text-center text-sm text-gray-500">暂无客户端设备</div>
      </div>
    </div>

    <!-- 网盘空间监控 -->
    <div class="g-card overflow-hidden">
      <div class="flex items-center justify-between px-5 py-4 shadow-[0_1px_0_0_rgba(0,0,0,0.08)]">
        <h3 class="flex items-center gap-2 text-base font-semibold text-gray-900">
          <LucideIcon name="HardDrive" size="20" class="text-gray-500" />
          网盘空间
        </h3>
        <GButton size="small" icon="RefreshCw" :loading="spaceInfoLoading" @click="fetchSpaceInfo">刷新</GButton>
      </div>
      <div class="p-5">
        <GTable
          v-if="spaceInfoList.length > 0"
          card-on-mobile
          :data="spaceInfoList"
          :columns="[
            { key: 'provider', label: '网盘类型', width: '100px', slot: 'provider', cardPriority: 'primary' },
            { key: 'accountId', label: '账户名', slot: 'account' },
            { key: 'usage', label: '使用情况', width: '200px', slot: 'usage' },
            { key: 'used', label: '已用', width: '100px', align: 'right', slot: 'used' },
            { key: 'total', label: '总量', width: '100px', align: 'right', slot: 'total' },
            { key: 'free', label: '可用', width: '100px', align: 'right', slot: 'free' }
          ]"
          row-key="key"
        >
          <template #cell-provider="{ row }">
            <GTag :type="{ success: 'success', primary: 'blue', warning: 'warning', info: 'info' }[getProviderTagType(row.provider)] || 'info'">{{ row.accountName || getProviderLabel(row.provider) }}</GTag>
          </template>
          <template #cell-account="{ row }">
            <span class="font-medium text-gray-700">{{ row.accountId || '默认账号' }}</span>
          </template>
          <template #cell-usage="{ row }">
            <div v-if="row.available && row.total > 0" class="flex items-center gap-2">
              <div class="w-[120px] shrink-0">
                <GProgress
                  :percentage="Math.round(row.usagePercent)"
                  :status="row.usagePercent >= 90 ? 'exception' : (row.usagePercent >= 70 ? '' : 'success')"
                  :show-text="false"
                />
              </div>
              <span class="min-w-[35px] text-xs text-gray-500">{{ Math.round(row.usagePercent) }}%</span>
            </div>
            <span v-else-if="row.warning" class="text-xs text-gray-500">{{ row.warning }}</span>
            <span v-else class="text-gray-400">--</span>
          </template>
          <template #cell-used="{ row }">
            <span v-if="row.available" class="font-medium text-danger-text">{{ formatFileSize(row.used) }}</span>
            <span v-else>--</span>
          </template>
          <template #cell-total="{ row }">
            <span v-if="row.available && row.total > 0" class="font-medium text-gray-700">{{ formatFileSize(row.total) }}</span>
            <span v-else>--</span>
          </template>
          <template #cell-free="{ row }">
            <span v-if="row.available && row.free > 0" class="font-medium text-success-text">{{ formatFileSize(row.free) }}</span>
            <span v-else>--</span>
          </template>
        </GTable>
        <div v-else class="py-8 text-center">
          <p class="mb-3 mt-0 text-sm text-gray-500">暂无空间信息</p>
          <GButton type="primary" size="small" @click="fetchSpaceInfo">获取空间信息</GButton>
        </div>
      </div>
    </div>

    <!-- 同步统计图表 -->
    <div class="g-card overflow-hidden">
      <div class="flex items-center justify-between px-5 py-4 shadow-[0_1px_0_0_rgba(0,0,0,0.08)]">
        <h3 class="flex items-center gap-2 text-base font-semibold text-gray-900">
          <LucideIcon name="BarChart3" size="20" class="text-gray-500" />
          同步统计
        </h3>
        <GRadioGroup v-model="statsGranularity" @change="handleStatsGranularityChange">
          <GRadio value="day" label="日" />
          <GRadio value="week" label="周" />
          <GRadio value="month" label="月" />
        </GRadioGroup>
      </div>
      <div class="p-5">
        <div class="h-[200px]">
          <div v-if="syncStatsData.length > 0" class="flex h-full items-end justify-around gap-2 py-5">
            <div v-for="item in syncStatsData" :key="item.period" class="flex min-w-[40px] max-w-[80px] flex-1 flex-col items-center">
              <div class="flex h-[140px] w-full items-end justify-center gap-0.5">
                <div
                  class="min-h-[2px] w-3 rounded-t-sm bg-success transition-[height] duration-300"
                  :style="{ height: getBarHeight(item.uploadBytes) }"
                  :title="`上传: ${formatFileSize(item.uploadBytes)}`"
                ></div>
                <div
                  class="min-h-[2px] w-3 rounded-t-sm bg-link transition-[height] duration-300"
                  :style="{ height: getBarHeight(item.downloadBytes) }"
                  :title="`下载: ${formatFileSize(item.downloadBytes)}`"
                ></div>
              </div>
              <div class="mt-2 whitespace-nowrap text-xs text-gray-500">{{ formatChartDate(item.period) }}</div>
              <div class="mt-0.5 text-[10px] text-gray-400">{{ formatFileSize(item.uploadBytes + item.downloadBytes) }}</div>
            </div>
          </div>
          <div v-else class="flex h-full items-center justify-center">
            <GEmpty class="py-0" description="暂无统计数据" />
          </div>
        </div>

        <div v-if="overallStats">
          <div class="my-4 h-px bg-gray-100"></div>
          <div class="grid grid-cols-2 gap-6 md:grid-cols-4">
            <div class="rounded bg-gray-50 p-3 text-center">
              <div class="mb-1 text-xl font-semibold text-gray-900">{{ overallStats.totalUploads || 0 }}</div>
              <div class="text-xs text-gray-500">上传任务</div>
            </div>
            <div class="rounded bg-gray-50 p-3 text-center">
              <div class="mb-1 text-xl font-semibold text-gray-900">{{ overallStats.totalDownloads || 0 }}</div>
              <div class="text-xs text-gray-500">下载任务</div>
            </div>
            <div class="rounded bg-gray-50 p-3 text-center">
              <div class="mb-1 text-xl font-semibold text-gray-900">{{ formatFileSize(overallStats.totalUploadBytes || 0) }}</div>
              <div class="text-xs text-gray-500">总上传</div>
            </div>
            <div class="rounded bg-gray-50 p-3 text-center">
              <div class="mb-1 text-xl font-semibold text-gray-900">{{ formatFileSize(overallStats.totalDownloadBytes || 0) }}</div>
              <div class="text-xs text-gray-500">总下载</div>
            </div>
          </div>
        </div>
      </div>
    </div>

    <!-- WebDAV 服务端引导卡片 -->
    <div class="g-card overflow-hidden">
      <div class="flex items-center justify-between px-5 py-4 shadow-[0_1px_0_0_rgba(0,0,0,0.08)]">
        <h3 class="flex items-center gap-2 text-base font-semibold text-gray-900">
          <LucideIcon name="HardDrive" size="20" class="text-gray-500" />
          WebDAV 服务端
        </h3>
        <GTag>本地挂载</GTag>
      </div>
      <div class="p-5">
        <p class="mb-3 mt-0 text-sm leading-relaxed text-gray-600">通过 WebDAV 协议将云端文件挂载到本地，像操作本地文件一样管理云端内容。</p>
        <div class="flex items-center gap-2 rounded bg-gray-100 px-3 py-2.5">
          <code class="flex-1 break-all font-mono text-[13px] text-gray-700">http://{{ serverHost }}:{{ serverPort }}/webdav/</code>
          <button type="button" class="shrink-0 text-gray-500 transition-colors hover:text-gray-900" @click="copyWebDavUrl">
            <LucideIcon name="Copy" size="14" />
          </button>
        </div>

        <div class="my-4 h-px bg-gray-100"></div>

        <div class="space-y-2">
          <div class="group flex cursor-pointer items-center gap-3 rounded p-3 transition-colors hover:bg-gray-50" @click="showWebDavGuide('windows')">
            <div class="flex h-10 w-10 shrink-0 items-center justify-center rounded-md bg-info-light text-link">
              <LucideIcon name="Monitor" size="20" />
            </div>
            <div class="flex min-w-0 flex-1 flex-col">
              <span class="text-[15px] font-semibold text-gray-900">Windows</span>
              <span class="mt-0.5 text-xs text-gray-500">映射网络驱动器</span>
            </div>
            <LucideIcon name="ChevronRight" size="16" class="shrink-0 text-gray-400 transition-all group-hover:translate-x-1 group-hover:text-gray-700" />
          </div>

          <div class="group flex cursor-pointer items-center gap-3 rounded p-3 transition-colors hover:bg-gray-50" @click="showWebDavGuide('macos')">
            <div class="flex h-10 w-10 shrink-0 items-center justify-center rounded-md bg-gray-100 text-gray-700">
              <LucideIcon name="Laptop" size="20" />
            </div>
            <div class="flex min-w-0 flex-1 flex-col">
              <span class="text-[15px] font-semibold text-gray-900">macOS</span>
              <span class="mt-0.5 text-xs text-gray-500">Finder 连接</span>
            </div>
            <LucideIcon name="ChevronRight" size="16" class="shrink-0 text-gray-400 transition-all group-hover:translate-x-1 group-hover:text-gray-700" />
          </div>

          <div class="group flex cursor-pointer items-center gap-3 rounded p-3 transition-colors hover:bg-gray-50" @click="showWebDavGuide('rclone')">
            <div class="flex h-10 w-10 shrink-0 items-center justify-center rounded-md bg-success-light text-success-text">
              <LucideIcon name="Terminal" size="20" />
            </div>
            <div class="flex min-w-0 flex-1 flex-col">
              <span class="text-[15px] font-semibold text-gray-900">rclone</span>
              <span class="mt-0.5 text-xs text-gray-500">命令行挂载</span>
            </div>
            <LucideIcon name="ChevronRight" size="16" class="shrink-0 text-gray-400 transition-all group-hover:translate-x-1 group-hover:text-gray-700" />
          </div>
        </div>
      </div>
    </div>

    <!-- WebDAV 使用指南弹窗 -->
    <GDialog v-model="webdavGuideVisible" :title="webdavGuideTitle" width="600px">
      <!-- Windows 指南 -->
      <div v-if="webdavGuideType === 'windows'">
        <h4 class="mb-3 mt-0 text-[15px] font-semibold text-gray-900">方法一：图形界面映射</h4>
        <ol class="mb-4 mt-0 list-decimal space-y-2 pl-5">
          <li class="text-sm leading-relaxed text-gray-700">打开"此电脑"，点击顶部菜单"计算机" → "映射网络驱动器"</li>
          <li class="text-sm leading-relaxed text-gray-700">在文件夹栏输入：<code class="rounded-sm bg-gray-100 px-1.5 py-0.5 font-mono text-[13px] text-gray-900">http://{{ serverHost }}:{{ serverPort }}/webdav/</code></li>
          <li class="text-sm leading-relaxed text-gray-700">勾选"使用其他凭据连接"</li>
          <li class="text-sm leading-relaxed text-gray-700">输入用户名和密码（在系统环境变量中配置）</li>
          <li class="text-sm leading-relaxed text-gray-700">点击"完成"即可挂载</li>
        </ol>

        <h4 class="mb-3 mt-5 text-[15px] font-semibold text-gray-900">方法二：命令行快速挂载</h4>
        <div class="relative my-3 rounded-md bg-gray-900 p-4">
          <pre class="m-0 whitespace-pre-wrap break-all pr-10 font-mono text-[13px] leading-normal text-gray-300">net use Z: http://{{ serverHost }}:{{ serverPort }}/webdav/ /user:{{ webdavUsername }} {{ webdavPassword }}</pre>
          <button type="button" class="absolute right-2 top-2 text-gray-400 transition-colors hover:text-white" @click="copyCode('windows-cmd')">
            <LucideIcon name="Copy" size="14" />
          </button>
        </div>
      </div>

      <!-- macOS 指南 -->
      <div v-if="webdavGuideType === 'macos'">
        <h4 class="mb-3 mt-0 text-[15px] font-semibold text-gray-900">方法一：Finder 连接</h4>
        <ol class="mb-4 mt-0 list-decimal space-y-2 pl-5">
          <li class="text-sm leading-relaxed text-gray-700">打开 Finder，点击顶部菜单"前往" → "连接服务器"</li>
          <li class="text-sm leading-relaxed text-gray-700">输入服务器地址：<code class="rounded-sm bg-gray-100 px-1.5 py-0.5 font-mono text-[13px] text-gray-900">http://{{ serverHost }}:{{ serverPort }}/webdav/</code></li>
          <li class="text-sm leading-relaxed text-gray-700">点击"连接"</li>
          <li class="text-sm leading-relaxed text-gray-700">选择"注册用户"，输入用户名和密码</li>
          <li class="text-sm leading-relaxed text-gray-700">点击"连接"即可挂载</li>
        </ol>

        <h4 class="mb-3 mt-5 text-[15px] font-semibold text-gray-900">方法二：命令行挂载</h4>
        <div class="relative my-3 rounded-md bg-gray-900 p-4">
          <pre class="m-0 whitespace-pre-wrap break-all pr-10 font-mono text-[13px] leading-normal text-gray-300">mount_webdav -i http://{{ serverHost }}:{{ serverPort }}/webdav/ ~/WebDAV</pre>
          <button type="button" class="absolute right-2 top-2 text-gray-400 transition-colors hover:text-white" @click="copyCode('macos-cmd')">
            <LucideIcon name="Copy" size="14" />
          </button>
        </div>
      </div>

      <!-- rclone 指南 -->
      <div v-if="webdavGuideType === 'rclone'">
        <h4 class="mb-3 mt-0 text-[15px] font-semibold text-gray-900">配置 rclone</h4>
        <div class="relative my-3 rounded-md bg-gray-900 p-4">
          <pre class="m-0 whitespace-pre-wrap break-all pr-10 font-mono text-[13px] leading-normal text-gray-300">rclone config create webdav webdav url=http://{{ serverHost }}:{{ serverPort }}/webdav/ user={{ webdavUsername }} pass={{ webdavPassword }}</pre>
          <button type="button" class="absolute right-2 top-2 text-gray-400 transition-colors hover:text-white" @click="copyCode('rclone-config')">
            <LucideIcon name="Copy" size="14" />
          </button>
        </div>

        <h4 class="mb-3 mt-5 text-[15px] font-semibold text-gray-900">挂载到本地目录</h4>
        <div class="relative my-3 rounded-md bg-gray-900 p-4">
          <pre class="m-0 whitespace-pre-wrap break-all pr-10 font-mono text-[13px] leading-normal text-gray-300"># Linux/macOS
rclone mount webdav: /mnt/webdav --daemon

# Windows
rclone mount webdav: Z: --vfs-cache-mode full</pre>
          <button type="button" class="absolute right-2 top-2 text-gray-400 transition-colors hover:text-white" @click="copyCode('rclone-mount')">
            <LucideIcon name="Copy" size="14" />
          </button>
        </div>

        <h4 class="mb-3 mt-5 text-[15px] font-semibold text-gray-900">列出文件测试</h4>
        <div class="relative my-3 rounded-md bg-gray-900 p-4">
          <pre class="m-0 whitespace-pre-wrap break-all pr-10 font-mono text-[13px] leading-normal text-gray-300">rclone ls webdav:</pre>
          <button type="button" class="absolute right-2 top-2 text-gray-400 transition-colors hover:text-white" @click="copyCode('rclone-ls')">
            <LucideIcon name="Copy" size="14" />
          </button>
        </div>
      </div>
    </GDialog>
  </div>
</template>

<script setup>
import { ref, onMounted, onUnmounted, computed, nextTick } from 'vue'
import { useRouter } from 'vue-router'
import { toast } from '@/utils/toast'
import { GButton, GTag, GProgress, GEmpty, GDialog, GTable, GRadioGroup, GRadio } from '@/components/ui'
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
import { usePageRefresh } from '@/composables/usePageRefresh'
import { useNovelDashboardTasks } from '@/composables/useNovelDashboardTasks'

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
const fileTasks = ref([])
const fileProgress = ref([])
const { rows: novelTasks, refresh: refreshNovelTasks } = useNovelDashboardTasks()
const allTasks = computed(() => [...fileTasks.value, ...novelTasks.value])
const runningTasks = computed(() => [...fileProgress.value, ...novelTasks.value.filter(t => t.status === 'RUNNING')])
const activeTasksCount = computed(() => runningTasks.value.length)
const taskFilter = ref('all')
const isNovelTask = task => ['crawler', 'comic', 'follow'].includes(task._type)
const taskFilters = computed(() => [
  { key: 'all', label: '全部', count: allTasks.value.length },
  { key: 'file', label: '文件', count: fileTasks.value.length },
  { key: 'crawler', label: '小说采集', count: novelTasks.value.filter(t => t._type === 'crawler').length },
  { key: 'comic', label: '漫画采集', count: novelTasks.value.filter(t => t._type === 'comic').length },
  { key: 'follow', label: '追更', count: novelTasks.value.filter(t => t._type === 'follow').length }
])
const visibleTasks = computed(() => {
  if (taskFilter.value === 'all') return allTasks.value
  if (taskFilter.value === 'file') return fileTasks.value
  return novelTasks.value.filter(t => t._type === taskFilter.value)
})
const openNovelTasks = task => router.push({
  name: 'NovelCrawler', query: { tab: task._type === 'follow' ? 'follow' : 'tasks' }
})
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
  toast.success('已复制到剪贴板')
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
  toast.success('已复制到剪贴板')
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
    fileTasks.value = [...syncTasks, ...strmTasks, ...dupTasks]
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
    fileProgress.value = [...syncRunning, ...strmRunning, ...strmProbeRunning, ...clientRunning]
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
    toast.success('请求已发送')
    fetchSystemStatus()
  } catch (e) { toast.error('操作失败') }
}

const clearCloud115Issue = async () => {
  try {
    await syncApi.clearCloud115Issue()
    toast.success('请求已发送')
    fetchSystemStatus()
  } catch (e) { toast.error('操作失败') }
}

const captureMainScroll = () => {
  const main = document.querySelector('main')
  if (!main) return null
  return {
    top: main.scrollTop,
    distanceFromBottom: main.scrollHeight - main.scrollTop - main.clientHeight
  }
}

const restoreMainScroll = (snapshot) => {
  if (!snapshot) return
  const main = document.querySelector('main')
  if (!main) return

  if (snapshot.distanceFromBottom <= 16) {
    main.scrollTop = main.scrollHeight
  } else {
    main.scrollTop = Math.min(snapshot.top, Math.max(0, main.scrollHeight - main.clientHeight))
  }
}

const handleStatsGranularityChange = async () => {
  const snapshot = captureMainScroll()
  await fetchSyncStats()
  await nextTick()
  restoreMainScroll(snapshot)
}

// 同步统计方法
const fetchSyncStats = async () => {
  try {
    const [statsRes, overallRes] = await Promise.all([
      syncApi.getSyncStats(null, statsGranularity.value),
      syncApi.getOverallStats()
    ])
    if (statsRes.success) {
      syncStatsData.value = statsRes.data?.timeSeries || []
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
  if (statsGranularity.value === 'month') {
    return `${dateStr.slice(5)}月`
  }
  if (statsGranularity.value === 'week') {
    return `第${dateStr.slice(5)}周`
  }
  return dayjs(dateStr).format('MM-DD')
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
    refreshNovelTasks(),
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
  if (isNovelTask(task)) return ({ RUNNING: 'running', FAILED: 'error', DISABLED: 'disabled' })[task.status] || 'idle'
  if (task.enabled === false || task.status === 'DISABLED') return 'disabled'
  if (task.status === 'ERROR' || task.status === 'FAILED') return 'error'
  const isRunning = fileProgress.value.some(r =>
    r.taskId === task.id || r.taskName === (task.name || task.taskName)
  )
  if (isRunning) return 'running'
  return 'idle'
}

const getTaskTagType = (task) => {
  if (isNovelTask(task)) return ({ RUNNING: 'success', FAILED: 'danger', SUCCESS: 'success' })[task.status] || 'info'
  if (task.enabled === false || task.status === 'DISABLED') return 'info'
  if (task.status === 'ERROR' || task.status === 'FAILED') return 'danger'
  const isRunning = fileProgress.value.some(r =>
    r.taskId === task.id || r.taskName === (task.name || task.taskName)
  )
  if (isRunning) return 'success'
  return ''
}

const getTaskStatusLabel = (task) => {
  if (isNovelTask(task)) return task.statusText
  if (task.enabled === false || task.status === 'DISABLED') return '已禁用'
  if (task.status === 'ERROR' || task.status === 'FAILED') return '错误'
  const isRunning = fileProgress.value.some(r =>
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
  if (isNovelTask(task)) return task.meta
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
  if (type === 'crawler') return '小说采集'
  if (type === 'comic') return '漫画采集'
  if (type === 'follow') return '追更任务'
  if (type === 'sync')  return '文件同步'
  if (type === 'strm')  return '视频Strm'
  if (type === 'dup')   return '文件排重'
  return ''
}

const getTaskTypeTagType = (type) => {
  if (type === 'crawler' || type === 'comic') return 'primary'
  if (type === 'follow') return 'warning'
  if (type === 'sync')  return 'primary'
  if (type === 'strm')  return 'warning'
  if (type === 'dup')   return 'danger'
  if (type === 'client-transfer') return 'primary'
  return 'info'
}

const getRunningTypeLabel = (type) => {
  if (['crawler', 'comic', 'follow'].includes(type)) return getTaskTypeLabel(type)
  if (type === 'sync')       return '文件同步'
  if (type === 'strm')       return '视频Strm'
  if (type === 'strm-probe') return '视频探针'
  if (type === 'client-transfer') return '客户端传输'
  if (type === 'dup')        return '文件排重'
  return ''
}

// Lifecycle
// 顶栏刷新：重新拉一遍概览数据（轮询之外的手动触发）
usePageRefresh(() => refreshAll())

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

<style scoped>
@keyframes dash-pulse {
  0%, 100% { box-shadow: 0 0 0 3px rgba(34, 197, 94, 0.2); }
  50% { box-shadow: 0 0 0 5px rgba(34, 197, 94, 0.1); }
}
.dot-running {
  animation: dash-pulse 1.5s infinite;
}
</style>
