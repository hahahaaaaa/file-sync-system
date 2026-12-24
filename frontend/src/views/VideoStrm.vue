<template>
  <div class="space-y-6">
    <!-- 页头 -->
    <div>
      <h1 class="text-2xl font-semibold tracking-heading text-gray-900">视频STRM</h1>
      <p class="text-sm text-gray-500 mt-1">定时扫描网盘视频并生成 STRM 文件</p>
    </div>

    <!-- STRM 任务卡片 -->
    <div class="g-card p-5 space-y-4">
      <div class="flex items-center justify-between flex-wrap gap-3">
        <h3 class="text-base font-semibold tracking-tight16 text-gray-900">STRM 任务</h3>
        <div class="flex items-center gap-2 flex-wrap">
          <GButton type="primary" icon="Plus" @click="openCreateDialog">新建任务</GButton>
          <GButton icon="RefreshCw" @click="fetchAll">刷新</GButton>
          <GButton @click="openSchedulerStatus">调度状态</GButton>
        </div>
      </div>

      <!-- 风控警告 -->
      <GAlert
        v-if="rateLimitStatus && rateLimitStatus.rateLimited"
        type="warning"
        :title="`API风控中 - 剩余等待 ${rateLimitStatus.remainingSeconds} 秒`"
      >
        <div class="flex items-center gap-3 flex-wrap mt-1">
          <span class="text-sm">待处理请求: {{ rateLimitStatus.pendingCount }} 个</span>
          <div class="flex gap-2">
            <GButton size="small" @click="clearRateLimit">手动清除风控</GButton>
            <GButton size="small" @click="clearPendingQueue">清除队列</GButton>
          </div>
        </div>
      </GAlert>

      <!-- 运行中进度 -->
      <div
        v-if="runningProgress"
        class="rounded-md p-4 bg-white shadow-card border-l-[3px]"
        :class="{
          'border-l-ship bg-danger-light': runningProgress.status === 'FAILED',
          'border-l-success bg-success-light': runningProgress.status === 'COMPLETED',
          'border-l-warning bg-warning-light': runningProgress.status === 'PAUSED',
          'border-l-link': !['FAILED', 'COMPLETED', 'PAUSED'].includes(runningProgress.status)
        }"
      >
        <div class="flex items-center justify-between flex-wrap gap-2 mb-3">
          <div class="flex items-center gap-2 font-semibold text-gray-900">
            <AlertCircle v-if="runningProgress.status === 'FAILED'" :size="18" class="text-danger-text shrink-0" />
            <CheckCircle v-else-if="runningProgress.status === 'COMPLETED'" :size="18" class="text-success-text shrink-0" />
            <Pause v-else-if="runningProgress.status === 'PAUSED'" :size="18" class="text-warning-text shrink-0" />
            <RefreshCw v-else :size="18" class="text-link animate-spin shrink-0" />
            <span>{{ runningProgress.taskName }} - {{ getPhaseLabel(runningProgress.phase) }}</span>
          </div>
          <div class="flex items-center gap-3">
            <span class="text-sm text-gray-600 font-medium">
              <span v-if="runningProgress.phase === 'SCANNING'">已发现 {{ runningProgress.scannedFiles || 0 }} 个视频</span>
              <span v-else>{{ runningProgress.processedFiles }}/{{ runningProgress.totalFiles }}</span>
            </span>
            <div class="flex gap-2" v-if="runningProgress.status === 'RUNNING' || runningProgress.status === 'PAUSED'">
              <GButton v-if="runningProgress.status === 'RUNNING'" size="small" @click="pauseRunning" :disabled="cloud115Blocked">暂停</GButton>
              <GButton v-else size="small" type="primary" @click="resumeRunning" :disabled="cloud115Blocked">继续</GButton>
            </div>
          </div>
        </div>
        <GProgress
          :percentage="runningProgress.progressPercent || 0"
          :status="getProgressStatus(runningProgress.status)"
        />
        <div class="flex flex-wrap gap-3 mt-3 text-[13px] text-gray-600">
          <span v-if="runningProgress.phase === 'PROBING'" class="bg-white px-2 py-1 rounded-sm shadow-border">
            探测：可播 {{ runningProgress.probePlayable || 0 }}，不可播 {{ runningProgress.probeUnplayable || 0 }}（{{ runningProgress.probeThreads || 10 }} 线程）
          </span>
          <span v-else-if="runningProgress.phase === 'REFRESHING_URL'" class="bg-white px-2 py-1 rounded-sm shadow-border">
            刷新：成功 {{ runningProgress.refreshOk || 0 }}，失败 {{ runningProgress.refreshFailed || 0 }}（{{ runningProgress.refreshThreads || 1 }} 线程）
          </span>
          <span v-if="runningProgress.currentFile" class="bg-white px-2 py-1 rounded-sm shadow-border">当前: {{ runningProgress.currentFile }}</span>
          <span v-if="runningProgress.errorMessage" class="bg-white px-2 py-1 rounded-sm shadow-border text-danger-text">错误: {{ runningProgress.errorMessage }}</span>
        </div>
      </div>

      <!-- 115账号异常警告 -->
      <GAlert
        v-if="cloud115Blocked"
        type="error"
        title="115账号异常：已暂停/跳过所有需要115接口的操作，请在手机App完成验证后在系统设置页解除"
      />

      <!-- 任务表格（行点击选中当前任务，GTable 无行点击能力，手写） -->
      <div v-if="!isMobile" class="relative overflow-x-auto rounded-md bg-white shadow-border-light">
        <table class="w-full border-collapse">
          <thead>
            <tr class="bg-gray-50 shadow-[0_1px_0_0_rgba(0,0,0,0.08)]">
              <th class="px-3 py-2.5 text-left text-[11px] uppercase tracking-wider font-semibold text-gray-500 whitespace-nowrap">ID</th>
              <th class="px-3 py-2.5 text-left text-[11px] uppercase tracking-wider font-semibold text-gray-500 whitespace-nowrap">任务名</th>
              <th class="px-3 py-2.5 text-left text-[11px] uppercase tracking-wider font-semibold text-gray-500 whitespace-nowrap">云账号</th>
              <th class="px-3 py-2.5 text-left text-[11px] uppercase tracking-wider font-semibold text-gray-500 whitespace-nowrap">根目录</th>
              <th class="px-3 py-2.5 text-left text-[11px] uppercase tracking-wider font-semibold text-gray-500 whitespace-nowrap">输出目录</th>
              <th class="px-3 py-2.5 text-center text-[11px] uppercase tracking-wider font-semibold text-gray-500 whitespace-nowrap">启用</th>
              <th class="px-3 py-2.5 text-center text-[11px] uppercase tracking-wider font-semibold text-gray-500 whitespace-nowrap">探测</th>
              <th class="px-3 py-2.5 text-center text-[11px] uppercase tracking-wider font-semibold text-gray-500 whitespace-nowrap">间隔(分)</th>
              <th class="px-3 py-2.5 text-left text-[11px] uppercase tracking-wider font-semibold text-gray-500 whitespace-nowrap">上次探测</th>
              <th class="px-3 py-2.5 text-left text-[11px] uppercase tracking-wider font-semibold text-gray-500 whitespace-nowrap">Cron</th>
              <th class="px-3 py-2.5 text-left text-[11px] uppercase tracking-wider font-semibold text-gray-500 whitespace-nowrap">操作</th>
            </tr>
          </thead>
          <tbody class="divide-y divide-gray-100">
            <tr
              v-for="row in tasks"
              :key="row.id"
              class="cursor-pointer transition-colors"
              :class="currentTask?.id === row.id ? 'bg-info-light/60 hover:bg-info-light' : 'hover:bg-gray-50'"
              @click="onCurrentTaskChange(row)"
            >
              <td class="px-3 py-2.5 text-sm text-gray-600">{{ row.id }}</td>
              <td class="px-3 py-2.5 text-sm text-gray-900 font-medium whitespace-nowrap">{{ row.taskName }}</td>
              <td class="px-3 py-2.5 text-sm text-gray-600">
                <div class="flex items-center gap-1.5">
                  <GTag v-if="row.cloudAccountId === null || row.cloudAccountId === 0 || row.cloudAccountId === '0'" type="info">默认</GTag>
                  <GTag v-else-if="row.cloudAccountProvider === 'CLOUD115'" type="info">115</GTag>
                  <GTag v-else type="warning">OSS</GTag>
                  <span class="truncate">{{ row.cloudAccountDisplayName || '未知' }}</span>
                </div>
              </td>
              <td class="px-3 py-2.5 text-sm text-gray-600 max-w-[200px] truncate" :title="row.rootPath">{{ row.rootPath }}</td>
              <td class="px-3 py-2.5 text-sm text-gray-600 max-w-[220px] truncate" :title="row.outputBasePath">{{ row.outputBasePath }}</td>
              <td class="px-3 py-2.5 text-sm text-center">
                <GTag :type="row.enabled ? 'success' : 'info'">{{ row.enabled ? '是' : '否' }}</GTag>
              </td>
              <td class="px-3 py-2.5 text-sm text-center">
                <GTag :type="row.probeEnabled ? 'success' : 'info'">{{ row.probeEnabled ? '开' : '关' }}</GTag>
              </td>
              <td class="px-3 py-2.5 text-sm text-gray-600 text-center">{{ row.probeIntervalMinutes }}</td>
              <td class="px-3 py-2.5 text-sm text-gray-600 whitespace-nowrap">{{ formatTime(row.probeLastRunAt) }}</td>
              <td class="px-3 py-2.5 text-sm text-gray-600 whitespace-nowrap">{{ describeCron(row.cronExpression) }}</td>
              <td class="px-3 py-2.5 text-sm" @click.stop>
                <div class="flex items-center gap-2 flex-wrap">
                  <GButton size="small" @click="openEditDialog(row)">编辑</GButton>
                  <GButton size="small" @click="runOnce(row)" :disabled="cloud115Blocked">立即执行</GButton>
                  <GDropdown
                    placement="bottom-end"
                    :items="[
                      { label: '立即探测', command: 'probe', disabled: cloud115Blocked || !row.probeEnabled },
                      { label: '刷新Emby', command: 'refreshEmby', disabled: !row.embyRefreshEnabled },
                      { label: '删除', command: 'delete', divided: true }
                    ]"
                    @command="(cmd) => handleCommand(cmd, row)"
                  >
                    <template #trigger>
                      <button
                        type="button"
                        class="flex items-center justify-center w-8 h-8 rounded text-gray-500 hover:text-gray-900 hover:bg-gray-100 transition-colors"
                      >
                        <MoreVertical :size="16" />
                      </button>
                    </template>
                  </GDropdown>
                </div>
              </td>
            </tr>
            <tr v-if="tasks.length === 0">
              <td colspan="11">
                <GEmpty description="暂无数据" />
              </td>
            </tr>
          </tbody>
        </table>
      </div>

      <!-- ≤768：11 列宽表转卡片，一条记录一屏读完 -->
      <div v-else class="flex flex-col gap-3">
        <div
          v-for="row in tasks"
          :key="row.id"
          class="rounded-md shadow-border-light bg-white p-3 min-w-0 cursor-pointer"
          :class="{ 'ring-1 ring-link': currentTask?.id === row.id }"
          @click="onCurrentTaskChange(row)"
        >
          <div class="flex items-start justify-between gap-2 mb-1">
            <span class="min-w-0 break-words text-base font-semibold text-gray-900 tracking-tight16">{{ row.taskName }}</span>
            <span class="shrink-0 font-mono text-xs text-gray-400">#{{ row.id }}</span>
          </div>
          <div class="text-sm text-gray-600 flex items-start justify-between gap-2">
            <span class="text-gray-400 shrink-0">云账号</span>
            <span class="min-w-0 break-words text-right">{{ row.cloudAccountDisplayName || '未知' }}</span>
          </div>
          <div class="text-sm text-gray-600 flex items-start justify-between gap-2">
            <span class="text-gray-400 shrink-0">根目录</span>
            <span class="min-w-0 break-words text-right">{{ row.rootPath || '—' }}</span>
          </div>
          <div class="text-sm text-gray-600 flex items-start justify-between gap-2">
            <span class="text-gray-400 shrink-0">输出目录</span>
            <span class="min-w-0 break-words text-right">{{ row.outputBasePath || '—' }}</span>
          </div>
          <div class="text-sm text-gray-600 flex items-start justify-between gap-2">
            <span class="text-gray-400 shrink-0">启用 / 探测</span>
            <span class="min-w-0 break-words text-right">
              <GTag :type="row.enabled ? 'success' : 'info'">{{ row.enabled ? '启用' : '停用' }}</GTag>
              <GTag :type="row.probeEnabled ? 'success' : 'info'" class="ml-1">{{ row.probeEnabled ? '探测开' : '探测关' }}</GTag>
            </span>
          </div>
          <div class="text-sm text-gray-600 flex items-start justify-between gap-2">
            <span class="text-gray-400 shrink-0">间隔 / Cron</span>
            <span class="min-w-0 break-words text-right">{{ row.probeIntervalMinutes }} 分 · {{ describeCron(row.cronExpression) }}</span>
          </div>
          <div class="text-sm text-gray-600 flex items-start justify-between gap-2">
            <span class="text-gray-400 shrink-0">上次探测</span>
            <span class="min-w-0 break-words text-right">{{ formatTime(row.probeLastRunAt) }}</span>
          </div>
          <div class="mt-2 flex flex-wrap items-center gap-2 pt-2 shadow-[0_-1px_0_0_rgba(0,0,0,0.08)]" @click.stop>
            <GButton size="small" type="primary" class="max-md:h-11 max-md:flex-1" @click="openEditDialog(row)">编辑</GButton>
            <GDropdown
              placement="bottom-end"
              :items="[
                { label: '立即执行', command: 'run', disabled: cloud115Blocked },
                { label: '立即探测', command: 'probe', disabled: cloud115Blocked || !row.probeEnabled },
                { label: '刷新Emby', command: 'refreshEmby', disabled: !row.embyRefreshEnabled },
                { label: '删除', command: 'delete', danger: true, divided: true }
              ]"
              @command="(cmd) => handleCommand(cmd, row)"
            >
              <template #trigger>
                <GButton size="small" icon="MoreVertical" class="max-md:h-11 max-md:w-11" aria-label="更多任务操作" />
              </template>
            </GDropdown>
          </div>
        </div>
        <GEmpty v-if="!tasks.length" description="暂无数据" />
      </div>

      <!-- 执行结果 -->
      <div v-if="runResult" class="pt-6 shadow-[0_-1px_0_0_rgba(0,0,0,0.08)]">
        <h4 class="text-sm font-semibold text-gray-900 mb-3">最近一次执行结果</h4>
        <div class="grid grid-cols-2 sm:grid-cols-3 xl:grid-cols-4 gap-px bg-gray-100 rounded-md overflow-hidden shadow-border-light">
          <div class="bg-white px-3 py-2.5">
            <div class="text-xs text-gray-500">扫描</div>
            <div class="text-sm font-medium text-gray-900">{{ runResult.scannedCount }}</div>
          </div>
          <div class="bg-white px-3 py-2.5">
            <div class="text-xs text-gray-500">生成</div>
            <div class="text-sm font-medium text-gray-900">{{ runResult.generatedCount }}</div>
          </div>
          <div class="bg-white px-3 py-2.5">
            <div class="text-xs text-gray-500">刷新URL</div>
            <div class="text-sm font-medium text-gray-900">{{ runResult.refreshedCount }}</div>
          </div>
          <div class="bg-white px-3 py-2.5">
            <div class="text-xs text-gray-500">移动</div>
            <div class="text-sm font-medium text-gray-900">{{ runResult.movedCount }}</div>
          </div>
          <div class="bg-white px-3 py-2.5">
            <div class="text-xs text-gray-500">删STRM</div>
            <div class="text-sm font-medium text-gray-900">{{ runResult.deletedStrmCount }}</div>
          </div>
          <div class="bg-white px-3 py-2.5">
            <div class="text-xs text-gray-500">删云端</div>
            <div class="text-sm font-medium text-gray-900">{{ runResult.deletedCloudCount }}</div>
          </div>
          <div class="bg-white px-3 py-2.5">
            <div class="text-xs text-gray-500">跳过</div>
            <div class="text-sm font-medium text-gray-900">{{ runResult.skippedCount }}</div>
          </div>
          <div class="bg-white px-3 py-2.5">
            <div class="text-xs text-gray-500">失败</div>
            <div class="text-sm font-medium text-gray-900">{{ runResult.failedCount }}</div>
          </div>
          <div class="bg-white px-3 py-2.5">
            <div class="text-xs text-gray-500">耗时(ms)</div>
            <div class="text-sm font-medium text-gray-900">{{ runResult.durationMs }}</div>
          </div>
        </div>
      </div>
    </div>

    <!-- 映射列表卡片 -->
    <div class="g-card p-5 space-y-4">
      <div class="flex items-center justify-between flex-wrap gap-3">
        <h3 class="text-base font-semibold tracking-tight16 text-gray-900">映射列表</h3>
        <div class="flex items-center gap-2 flex-wrap">
          <GSelect
            v-model="mappingStatus"
            placeholder="状态"
            clearable
            class="w-full sm:w-[120px]"
            :options="[
              { label: 'ACTIVE', value: 'ACTIVE' },
              { label: 'DELETED', value: 'DELETED' },
              { label: 'FAILED', value: 'FAILED' }
            ]"
            @change="handleMappingSearch"
          />
          <div class="relative w-full sm:w-[260px] [&_input]:pl-8">
            <Search :size="14" class="absolute left-3 top-1/2 -translate-y-1/2 text-gray-400 pointer-events-none z-10" />
            <GInput
              v-model="mappingKeyword"
              placeholder="搜索ID、视频名或路径"
              clearable
              @enter="handleMappingSearch"
            />
          </div>
          <GButton @click="handleMappingSearch" :disabled="!currentTask">查询</GButton>
        </div>
      </div>

      <!-- 未选择任务提示 -->
      <div
        v-if="!currentTask"
        class="flex items-center justify-center gap-2 py-12 text-sm text-gray-500 bg-gray-50 rounded-md border border-dashed border-gray-200"
      >
        <Info :size="18" class="text-gray-400" />
        <span>请先选择一个任务查看映射</span>
      </div>

      <!-- 映射表格 -->
      <GTable
        v-else
        :data="mappings"
        :columns="[
          { key: 'id', label: 'ID', width: '90px', sortable: true, slot: 'id' },
          { key: 'videoName', label: '视频名' },
          { key: 'strmPath', label: 'STRM路径', slot: 'strmPath' },
          { key: 'status', label: '状态', width: '100px', slot: 'status' },
          { key: 'lastGeneratedAt', label: '最后生成', width: '170px', slot: 'lastGeneratedAt' },
          { key: 'lastError', label: '错误', slot: 'lastError' },
          { key: 'ops', label: '操作', width: '200px', slot: 'ops', stickyRight: true }
        ]"
        row-key="id"
        @sort-change="({ order }) => { if (order) mappings.sort((a, b) => (order === 'asc' ? a.id - b.id : b.id - a.id)) }"
      >
        <template #cell-id="{ row }">
          <button
            type="button"
            class="font-mono text-[13px] font-semibold text-link hover:text-link-hover"
            title="点击复制重定向URL"
            @click="copyRedirectUrl(row.id)"
          >
            {{ row.id }}
          </button>
        </template>
        <template #cell-strmPath="{ row }">
          <span class="block max-w-[280px] truncate" :title="row.strmPath">{{ row.strmPath }}</span>
        </template>
        <template #cell-status="{ row }">
          <GTag :type="getStatusType(row.status)">{{ row.status }}</GTag>
        </template>
        <template #cell-lastGeneratedAt="{ row }">
          {{ formatTime(row.lastGeneratedAt) }}
        </template>
        <template #cell-lastError="{ row }">
          <span class="block max-w-[200px] truncate" :title="row.lastError">{{ row.lastError }}</span>
        </template>
        <template #cell-ops="{ row }">
          <div v-if="isMobile" class="flex items-center gap-2 flex-wrap">
            <GButton size="small" type="primary" class="max-md:h-11" @click="regenerate(row)">重新生成</GButton>
            <GDropdown
              placement="bottom-end"
              :items="[
                { label: '删STRM', command: 'strm' },
                { label: '解除映射', command: 'mapping', danger: true, divided: true }
              ]"
              @command="(cmd) => onMappingMobileCommand(cmd, row)"
            >
              <template #trigger>
                <GButton size="small" icon="MoreVertical" class="max-md:h-11 max-md:w-11" aria-label="更多映射操作" />
              </template>
            </GDropdown>
          </div>
          <div v-else class="flex items-center gap-2 flex-wrap">
            <GButton size="small" @click="regenerate(row)">重新生成</GButton>
            <GButton size="small" @click="deleteStrm(row)">删STRM</GButton>
            <GButton size="small" type="danger" @click="deleteMapping(row)">解除映射</GButton>
          </div>
        </template>
      </GTable>

      <!-- 分页 -->
      <div v-if="currentTask" class="flex items-center justify-end gap-3 flex-wrap">
        <GSelect
          v-model="mappingPageSize"
          size="small"
          class="w-[110px]"
          :options="[
            { label: '10 条/页', value: 10 },
            { label: '20 条/页', value: 20 },
            { label: '50 条/页', value: 50 },
            { label: '100 条/页', value: 100 }
          ]"
          @change="onMappingPageSizeChange"
        />
        <GPagination
          v-model="mappingPage"
          v-model:page-size="mappingPageSize"
          :total="mappingTotal"
          layout="total, prev, pager, next"
          @change="fetchMappings"
        />
      </div>
    </div>

    <!-- 创建/编辑对话框 -->
    <TaskEditorDialog
      v-model="taskDialogVisible"
      kind="VideoStrm"
      :title="taskDialogTitle"
      :editing="!!taskForm.id"
      :form="taskForm"
      :submit="saveTask"
      @schedule="Object.assign(taskForm, $event)"
    >
      <GTabs
        v-model="activeTab"
        :tabs="[
          { label: '基础设置', name: 'basic' },
          { label: '生成策略', name: 'strategy' },
          { label: 'Webhook', name: 'webhook' },
          { label: '高级设置', name: 'advanced' },
          { label: 'Emby集成', name: 'emby' }
        ]"
      >
        <!-- 1. 基础设置 -->
        <div v-show="activeTab === 'basic'" class="space-y-6">
          <div>
            <div class="g-form-section-title">基本信息</div>
            <div class="g-form-grid">
              <div>
                <label class="g-label">任务名</label>
                <GInput v-model="taskForm.taskName" placeholder="请输入任务名称" />
              </div>
              <div>
                <label class="g-label">启用任务</label>
                <div class="flex items-center h-9">
                  <GSwitch v-model="taskForm.enabled" />
                  <span class="ml-2 text-sm text-gray-500">{{ taskForm.enabled ? '启用' : '禁用' }}</span>
                </div>
              </div>
            </div>
          </div>

          <div>
            <div class="g-form-section-title">路径配置</div>
            <div class="flex gap-4 max-sm:flex-col">
              <div class="w-[140px] shrink-0 max-sm:w-full">
                <label class="g-label">账号类型</label>
                <GSelect
                  v-model="taskForm.cloudAccountType"
                  :options="[
                    { label: '115网盘', value: 'CLOUD115' },
                    { label: '对象存储', value: 'OBJECT_STORAGE' }
                  ]"
                />
              </div>
              <div class="flex-1">
                <label class="g-label">选择账号</label>
                <CloudAccountSelect
                  v-model="taskForm.cloudAccountId"
                  :account-type="taskForm.cloudAccountType"
                  placeholder="请选择存储账号"
                  :show-default-option="taskForm.cloudAccountType === 'CLOUD115'"
                />
              </div>
            </div>

            <div class="mt-4">
              <label class="g-label">根目录</label>
              <CloudPathSelector
                v-model="taskForm.rootDirectories"
                :account-type="taskForm.cloudAccountType"
                :account-id="taskForm.cloudAccountId"
                :multiple="true"
                placeholder="例如：/Media/Movies"
                dialog-title="选择云端目录（支持多选）"
                selected-label="已选择目录"
              />
            </div>

            <div class="mt-4">
              <label class="g-label">输出目录</label>
              <div class="flex gap-2">
                <GInput v-model="taskForm.outputBasePath" placeholder="本地存储STRM文件的绝对路径" class="flex-1" />
                <GButton icon="FolderOpen" @click="showLocalDirBrowser" />
              </div>
            </div>
          </div>
        </div>

        <!-- 2. 生成策略 -->
        <div v-show="activeTab === 'strategy'" class="space-y-6">
          <div>
            <div class="g-form-section-title">生成配置</div>
            <div class="g-form-grid">
              <div>
                <label class="g-label">生成模式</label>
                <div class="flex gap-2 flex-wrap">
                  <button
                    type="button"
                    class="px-3 py-1.5 rounded-sm text-sm transition-colors"
                    :class="taskForm.generateMode === 'FULL' ? 'bg-gray-900 text-white font-medium' : 'bg-white text-gray-600 shadow-border-light hover:bg-gray-50'"
                    @click="taskForm.generateMode = 'FULL'"
                  >全量生成</button>
                  <button
                    type="button"
                    class="px-3 py-1.5 rounded-sm text-sm transition-colors"
                    :class="taskForm.generateMode === 'SEPARATE' ? 'bg-gray-900 text-white font-medium' : 'bg-white text-gray-600 shadow-border-light hover:bg-gray-50'"
                    @click="taskForm.generateMode = 'SEPARATE'"
                  >单独生成</button>
                </div>
                <p class="text-xs text-gray-500 mt-1.5 leading-relaxed">
                  <span v-if="taskForm.generateMode === 'FULL'">获取播放地址并生成可播放的 STRM 文件（直链模式）</span>
                  <span v-else>预填充后端播放地址，播放时 302 重定向获取真实地址（推荐）</span>
                </p>
              </div>

              <div v-if="taskForm.generateMode === 'SEPARATE' || taskForm.redirectEnabled">
                <label class="g-label">后端播放地址</label>
                <GInput
                  v-model="taskForm.redirectBaseUrl"
                  placeholder="例如：http://proxy.example.com:8080（留空使用全局配置）"
                />
                <p class="text-xs text-gray-500 mt-1.5 leading-relaxed">
                  STRM 文件将填充：此地址 + /api/strm/redirect/{mappingId}
                  <br/>
                  播放时通过 302 重定向获取真实播放地址，避免 URL 过期
                  <br/>
                  留空则使用系统全局配置
                </p>
              </div>

              <div>
                <label class="g-label">刷新模式</label>
                <div class="flex gap-2 flex-wrap">
                  <button
                    type="button"
                    class="px-3 py-1.5 rounded-sm text-sm transition-colors"
                    :class="taskForm.refreshMode === 'FAILED_ONLY' ? 'bg-gray-900 text-white font-medium' : 'bg-white text-gray-600 shadow-border-light hover:bg-gray-50'"
                    @click="taskForm.refreshMode = 'FAILED_ONLY'"
                  >只刷新失败的</button>
                  <button
                    type="button"
                    class="px-3 py-1.5 rounded-sm text-sm transition-colors"
                    :class="taskForm.refreshMode === 'SCHEDULED' ? 'bg-gray-900 text-white font-medium' : 'bg-white text-gray-600 shadow-border-light hover:bg-gray-50'"
                    @click="taskForm.refreshMode = 'SCHEDULED'"
                  >定时刷新</button>
                </div>
                <p class="text-xs text-gray-500 mt-1.5 leading-relaxed">{{ taskForm.refreshMode === 'FAILED_ONLY' ? '播放失败时通过Webhook刷新' : '通过自动探测定时刷新' }}</p>
              </div>
            </div>

            <div class="flex gap-4 mt-4 max-sm:flex-col">
              <div class="flex-1">
                <label class="g-label">递归生成</label>
                <div class="flex flex-col items-start">
                  <div class="flex items-center h-9">
                    <GSwitch v-model="taskForm.recursive" />
                    <span class="ml-2 text-sm text-gray-500">{{ taskForm.recursive ? '启用' : '关闭' }}</span>
                  </div>
                  <p class="text-xs text-gray-500 mt-1 leading-relaxed">{{ taskForm.recursive ? '递归处理子目录' : '仅处理根目录文件' }}</p>
                </div>
              </div>

              <div class="flex-1">
                <label class="g-label">STRM重定向</label>
                <div class="flex flex-col items-start">
                  <div class="flex items-center h-9">
                    <GSwitch v-model="taskForm.redirectEnabled" />
                    <span class="ml-2 text-sm text-gray-500">{{ taskForm.redirectEnabled ? '启用' : '关闭' }}</span>
                  </div>
                  <p class="text-xs text-gray-500 mt-1 leading-relaxed">使用302重定向，STRM永不过期（推荐开启）</p>
                </div>
              </div>
            </div>

            <div class="flex gap-4 mt-4">
              <div class="w-[140px] shrink-0">
                <label class="g-label">并发线程</label>
                <GInputNumber v-model="taskForm.concurrency" :min="1" :max="20" />
                <p class="text-xs text-gray-500 mt-1 leading-relaxed">同时获取播放地址的线程数</p>
              </div>
            </div>
          </div>

          <div>
            <div class="g-form-section-title">高级选项</div>
            <div class="g-form-grid">
              <div>
                <label class="g-label">自动探测</label>
                <div class="flex flex-col items-start">
                  <div class="flex items-center h-9">
                    <GSwitch v-model="taskForm.probeEnabled" />
                    <span class="ml-2 text-sm text-gray-500">{{ taskForm.probeEnabled ? '启用' : '关闭' }}</span>
                  </div>
                  <p class="text-xs text-gray-500 mt-1 leading-relaxed">定时探测STRM是否可播放</p>
                </div>
              </div>

              <div v-if="taskForm.probeEnabled">
                <label class="g-label">探测间隔</label>
                <GInputNumber v-model="taskForm.probeIntervalMinutes" :min="5" :max="720" />
                <p class="text-xs text-gray-500 mt-1 leading-relaxed">建议30分钟</p>
              </div>
            </div>
          </div>
        </div>

        <!-- 3. Webhook -->
        <div v-show="activeTab === 'webhook'" class="space-y-6">
          <div>
            <div class="g-form-section-title">Webhook 配置</div>
            <div>
              <label class="g-label">启用 Webhook</label>
              <div class="flex items-center h-9">
                <GSwitch v-model="taskForm.webhookEnabled" />
                <span class="ml-2 text-sm text-gray-500">{{ taskForm.webhookEnabled ? '启用' : '关闭' }}</span>
              </div>
              <p class="text-xs text-gray-500 mt-1 leading-relaxed">启用 Webhook 回调来刷新播放地址</p>
            </div>

            <div v-if="taskForm.webhookEnabled">
              <div class="g-form-grid mt-4">
                <div>
                  <label class="g-label">播放失败判定</label>
                  <GInputNumber v-model="taskForm.playbackFailedSeconds" :min="1" :max="60" />
                  <p class="text-xs text-gray-500 mt-1 leading-relaxed">播放时间小于此秒数判定为失败（默认5秒）</p>
                </div>

                <div>
                  <label class="g-label">URL 过期时间</label>
                  <GInputNumber v-model="taskForm.urlExpiryHours" :min="1" :max="1440" />
                  <p class="text-xs text-gray-500 mt-1 leading-relaxed">生成的播放链接有效期（小时）</p>
                </div>
              </div>

              <div v-if="webhookUrls.emby" class="mt-4">
                <div class="text-[13px] font-medium text-gray-600 mb-3">Webhook 地址</div>
                <div class="flex items-center gap-3">
                  <span class="w-[60px] shrink-0 text-[13px] text-gray-600">Emby</span>
                  <input
                    :value="webhookUrls.emby"
                    readonly
                    class="flex-1 h-8 px-3 text-[13px] font-mono bg-gray-50 text-gray-600 rounded shadow-border-light outline-none"
                  />
                  <GButton size="small" @click="copyWebhookUrl(webhookUrls.emby)">复制</GButton>
                </div>
                <div class="flex items-center gap-3 mt-2">
                  <span class="w-[60px] shrink-0 text-[13px] text-gray-600">Jellyfin</span>
                  <input
                    :value="webhookUrls.jellyfin"
                    readonly
                    class="flex-1 h-8 px-3 text-[13px] font-mono bg-gray-50 text-gray-600 rounded shadow-border-light outline-none"
                  />
                  <GButton size="small" @click="copyWebhookUrl(webhookUrls.jellyfin)">复制</GButton>
                </div>
              </div>
            </div>
          </div>
        </div>

        <!-- 4. 高级设置 -->
        <div v-show="activeTab === 'advanced'" class="space-y-6">

          <div>
            <div class="g-form-section-title">其他选项</div>
            <div class="g-form-grid">
              <div>
                <label class="g-label">删除联动</label>
                <div class="flex items-center h-9">
                  <GSwitch v-model="taskForm.deleteLinkEnabled" />
                  <span class="ml-2 text-sm text-gray-500">{{ taskForm.deleteLinkEnabled ? '启用' : '关闭' }}</span>
                </div>
                <p class="text-xs text-gray-500 mt-1 leading-relaxed">删除 STRM 时同步删除云端视频（慎用）</p>
              </div>
              <div>
                <label class="g-label">实时检测</label>
                <div class="flex items-center h-9">
                  <GSwitch v-model="taskForm.realTimeWatchEnabled" />
                  <span class="ml-2 text-sm text-gray-500">{{ taskForm.realTimeWatchEnabled ? '启用' : '关闭' }}</span>
                </div>
                <p class="text-xs text-gray-500 mt-1 leading-relaxed">监控输出目录文件变化</p>
              </div>
            </div>
          </div>
        </div>

        <!-- 5. Emby集成 -->
        <div v-show="activeTab === 'emby'" class="space-y-6">
          <div>
            <div class="g-form-section-title">Emby刷新配置</div>
            <div class="g-form-grid">
              <div>
                <label class="g-label">启用刷新</label>
                <div class="flex items-center h-9">
                  <GSwitch v-model="taskForm.embyRefreshEnabled" />
                  <span class="ml-2 text-sm text-gray-500">{{ taskForm.embyRefreshEnabled ? '启用' : '关闭' }}</span>
                </div>
              </div>

              <div>
                <label class="g-label">Emby账号</label>
                <GSelect
                  v-model="taskForm.embyAccountId"
                  clearable
                  :options="embyAccounts.map((a) => ({ label: a.name, value: a.id }))"
                />
              </div>
            </div>

            <div class="mt-4">
              <label class="g-label">刷新模式</label>
              <div class="flex gap-2 flex-wrap">
                <button
                  type="button"
                  class="px-3 py-1.5 rounded-sm text-sm transition-colors"
                  :class="taskForm.embyRefreshMode === 'LIBRARY' ? 'bg-gray-900 text-white font-medium' : 'bg-white text-gray-600 shadow-border-light hover:bg-gray-50'"
                  @click="taskForm.embyRefreshMode = 'LIBRARY'"
                >全库刷新</button>
                <button
                  type="button"
                  class="px-3 py-1.5 rounded-sm text-sm transition-colors"
                  :class="taskForm.embyRefreshMode === 'LIBRARIES' ? 'bg-gray-900 text-white font-medium' : 'bg-white text-gray-600 shadow-border-light hover:bg-gray-50'"
                  @click="taskForm.embyRefreshMode = 'LIBRARIES'"
                >指定媒体库</button>
              </div>
            </div>

            <div v-if="taskForm.embyRefreshMode === 'LIBRARIES'" class="mt-4 bg-gray-50 rounded-md p-4 shadow-border">
              <div class="flex gap-4 max-sm:flex-col">
                <div class="flex-1">
                  <label class="g-label">Emby用户</label>
                  <GSelect
                    v-model="taskForm.embyUserId"
                    :options="embyUsers.map((u) => ({ label: u.name || u.id, value: u.id }))"
                    @change="loadEmbyLibraries"
                  />
                </div>

                <div class="flex-1">
                  <label class="g-label">媒体库选择</label>
                  <GSelect
                    v-model="embyLibraryIdList"
                    multiple
                    :options="embyLibraries.map((l) => ({ label: l.name || l.id, value: l.id }))"
                  />
                </div>
              </div>
            </div>

            <div class="mt-6 flex gap-3">
              <GButton icon="CheckCircle" @click="testEmby" :disabled="!taskForm.embyAccountId">测试连接</GButton>
              <GButton icon="RefreshCw" @click="loadEmbyUsers" :disabled="!taskForm.embyAccountId" :loading="loadingEmbyUsers || loadingEmbyLibraries">加载媒体库</GButton>
            </div>
          </div>
        </div>
      </GTabs>

    </TaskEditorDialog>

    <!-- 本地目录浏览对话框 -->
    <GDialog v-model="localDirBrowserVisible" title="选择本地目录" width="600px">
      <div class="rounded-md shadow-border overflow-hidden">
        <div class="flex items-center justify-between gap-3 px-4 py-3 bg-gray-50 shadow-[0_1px_0_0_rgba(0,0,0,0.08)]">
          <div class="flex items-center gap-2 flex-1 min-w-0 text-sm text-gray-600">
            <FolderOpen :size="16" class="shrink-0" />
            <span class="truncate">{{ currentLocalPath || '根目录' }}</span>
          </div>
          <GButton size="small" icon="ArrowUp" @click="goUpLocalDir" :disabled="!currentLocalPath">上一级</GButton>
        </div>
        <div class="relative max-h-[300px] min-h-[150px] overflow-y-auto">
          <div
            v-for="dir in localDirectories"
            :key="dir.path"
            class="flex items-center gap-2 px-4 py-3 cursor-pointer transition-colors shadow-[0_1px_0_0_rgba(0,0,0,0.08)]"
            :class="selectedLocalDir === dir.path ? 'bg-badge-blue-bg' : 'hover:bg-gray-50'"
            @click="selectLocalDir(dir)"
            @dblclick="enterLocalDir(dir)"
          >
            <FolderOpen :size="18" class="text-warning shrink-0" />
            <span class="flex-1 text-sm truncate">{{ dir.name }}</span>
          </div>
          <GEmpty v-if="localDirectories.length === 0 && !loadingLocalDirs" description="没有子目录" />
          <div v-if="loadingLocalDirs" class="absolute inset-0 z-10 flex items-center justify-center bg-white/70">
            <GSpin text="加载中..." />
          </div>
        </div>
        <div v-if="selectedLocalDir" class="px-4 py-3 bg-gray-50 text-[13px] font-medium text-gray-600 shadow-[0_-1px_0_0_rgba(0,0,0,0.08)]">
          已选择: {{ selectedLocalDir }}
        </div>
      </div>
      <template #footer>
        <GButton @click="localDirBrowserVisible = false">取消</GButton>
        <GButton type="primary" @click="confirmLocalDirSelection" :disabled="!selectedLocalDir">确定</GButton>
      </template>
    </GDialog>

    <!-- 调度状态抽屉 -->
    <GDrawer v-model="schedulerDrawerVisible" title="调度状态" size="720px">
      <div class="space-y-4">
        <GAlert v-if="schedulerStatus?.quartz?.error" type="error" :title="schedulerStatus.quartz.error" />

        <div v-if="schedulerStatus?.quartz" class="grid grid-cols-2 gap-px bg-gray-100 rounded-md overflow-hidden shadow-border-light">
          <div class="bg-white px-3 py-2.5">
            <div class="text-xs text-gray-500">Scheduler</div>
            <div class="text-sm font-medium text-gray-900 break-all">{{ schedulerStatus.quartz.schedulerName }}</div>
          </div>
          <div class="bg-white px-3 py-2.5">
            <div class="text-xs text-gray-500">InstanceId</div>
            <div class="text-sm font-medium text-gray-900 break-all">{{ schedulerStatus.quartz.schedulerInstanceId }}</div>
          </div>
          <div class="bg-white px-3 py-2.5">
            <div class="text-xs text-gray-500">Started</div>
            <div class="text-sm font-medium text-gray-900">{{ String(schedulerStatus.quartz.started) }}</div>
          </div>
          <div class="bg-white px-3 py-2.5">
            <div class="text-xs text-gray-500">Standby</div>
            <div class="text-sm font-medium text-gray-900">{{ String(schedulerStatus.quartz.standbyMode) }}</div>
          </div>
        </div>

        <div v-if="schedulerStatus?.counts" class="grid grid-cols-3 gap-px bg-gray-100 rounded-md overflow-hidden shadow-border-light">
          <div class="bg-white px-3 py-2.5">
            <div class="text-xs text-gray-500">Sync 启用/已调度</div>
            <div class="text-sm font-medium text-gray-900">{{ schedulerStatus.counts.syncEnabled }}/{{ schedulerStatus.counts.syncScheduled }}</div>
          </div>
          <div class="bg-white px-3 py-2.5">
            <div class="text-xs text-gray-500">STRM 启用/已调度</div>
            <div class="text-sm font-medium text-gray-900">{{ schedulerStatus.counts.videoStrmEnabled }}/{{ schedulerStatus.counts.videoStrmScheduled }}</div>
          </div>
          <div class="bg-white px-3 py-2.5">
            <div class="text-xs text-gray-500">排重 启用/已调度</div>
            <div class="text-sm font-medium text-gray-900">{{ schedulerStatus.counts.duplicateEnabled }}/{{ schedulerStatus.counts.duplicateScheduled }}</div>
          </div>
        </div>

        <GTable
          card-on-mobile
          :data="schedulerStatus?.triggers || []"
          :columns="[
            { key: 'jobGroup', label: 'Job组', width: '110px', cardPriority: 'hidden' },
            { key: 'jobKey', label: 'Job', slot: 'jobKey', cardPriority: 'primary' },
            { key: 'triggerGroup', label: 'Trigger组', width: '110px', cardPriority: 'hidden' },
            { key: 'triggerKey', label: 'Trigger', slot: 'triggerKey' },
            { key: 'state', label: '状态', width: '90px' },
            { key: 'nextFireTime', label: '下次', width: '160px', slot: 'nextFireTime' },
            { key: 'previousFireTime', label: '上次', width: '160px', slot: 'previousFireTime' },
            { key: 'cron', label: 'Cron', slot: 'cron' }
          ]"
          :loading="schedulerLoading"
        >
          <template #cell-jobKey="{ row }">
            <span class="block max-w-[150px] truncate" :title="row.jobKey">{{ row.jobKey }}</span>
          </template>
          <template #cell-triggerKey="{ row }">
            <span class="block max-w-[150px] truncate" :title="row.triggerKey">{{ row.triggerKey }}</span>
          </template>
          <template #cell-nextFireTime="{ row }">
            {{ formatTime(row.nextFireTime) }}
          </template>
          <template #cell-previousFireTime="{ row }">
            {{ formatTime(row.previousFireTime) }}
          </template>
          <template #cell-cron="{ row }">
            <span class="block max-w-[150px] truncate" :title="row.cron">{{ row.cron }}</span>
          </template>
        </GTable>
      </div>
    </GDrawer>
  </div>
</template>

<script setup>
import { onMounted, onUnmounted, ref, reactive, computed, watch } from 'vue'
import { toast } from '@/utils/toast'
import { confirmDialog } from '@/utils/confirm'
import {
  GAlert, GButton, GDialog, GDrawer, GDropdown, GEmpty, GInput, GInputNumber,
  GPagination, GProgress, GSelect, GSpin, GSwitch, GTable, GTabs, GTag
} from '@/components/ui'
import { useIsMobile } from '@/composables/useIsMobile'
import dayjs from 'dayjs'
import { AlertCircle, CheckCircle, FolderOpen, Info, MoreVertical, Pause, RefreshCw, Search } from 'lucide-vue-next'
import { videoStrmApi } from '@/api/videoStrm'
import { schedulerApi } from '@/api/scheduler'
import { cacheApi } from '@/api/cache'
import { objectStorageApi } from '@/api/objectStorage'
import { fileApi } from '@/api/files'
import { embyApi } from '@/api/emby'
import { embyAccountsApi } from '@/api/embyAccounts'
import { syncApi } from '@/api/sync'
import CloudAccountSelect from '@/components/common/AccountSelector/CloudAccountSelect.vue'
import CloudPathSelector from '@/components/common/PathSelector/CloudPathSelector.vue'
import TaskEditorDialog from '@/components/common/TaskEditorDialog.vue'
import { useTaskCreation } from '@/composables/useTaskCreation'
import { guessFrequencyFromCron, describeCron } from '@/utils/cron'
import { useCloudAccountCacheStore } from '@/stores/cloudAccountCache'
import { getBackendBaseUrl } from '@/utils/desktopRuntime'
import { usePageRefresh } from '@/composables/usePageRefresh'

const cloudAccountCache = useCloudAccountCacheStore()

const isMobile = useIsMobile()

const tasks = ref([])
const accounts = ref([])
const cloudAccounts = computed(() => cloudAccountCache.ossAccounts)
const accountGroups = ref([])
const currentTask = ref(null)
const runResult = ref(null)
const runningProgress = ref(null)
const rateLimitStatus = ref(null)
let rateLimitPollingTimer = null
const cloud115IssueStatus = ref({ blocked: false, captchaUrl: '' })
const cloud115Blocked = computed(() => !!cloud115IssueStatus.value?.blocked)
let cloud115IssuePollTimer = null

const schedulerDrawerVisible = ref(false)
const schedulerLoading = ref(false)
const schedulerStatus = ref(null)

const openSchedulerStatus = async () => {
  schedulerDrawerVisible.value = true
  try {
    schedulerLoading.value = true
    const res = await schedulerApi.status()
    if (res.success) {
      schedulerStatus.value = res.data || null
    } else {
      toast.error(res.message || '获取调度状态失败')
    }
  } finally {
    schedulerLoading.value = false
  }
}
let progressPollingTimer = null
let probeProgressPollingTimer = null

const mappings = ref([])
const mappingStatus = ref('')
const mappingKeyword = ref('')
const mappingPage = ref(1)
const mappingPageSize = ref(20)
const mappingTotal = ref(0)

const taskDialogVisible = ref(false)
const taskDialogTitle = ref('新建任务')
const activeTab = ref('basic')
const taskFormRef = ref(null)

const taskForm = ref({
  id: null,
  taskName: '',
  cloudAccountType: 'CLOUD115',
  cloudAccountId: '0',
  rootDirectories: [],
  outputBasePath: '',
  recursive: true,
  concurrency: 5,
  scheduleFrequency: 'DAILY',
  cronExpression: '0 0 2 * * ?',
  enabled: false,
  deleteLinkEnabled: false,
  realTimeWatchEnabled: true,
  urlExpiryHours: 240,
  probeEnabled: false,
  probeIntervalMinutes: 30,
  embyRefreshEnabled: false,
  embyAccountId: null,
  embyServerUrl: '',
  embyApiKey: '',
  embyRefreshMode: 'LIBRARY',
  embyLibraryIds: '',
  embyUserId: '',
  generateMode: 'FULL',
  refreshMode: 'FAILED_ONLY',
  refreshCronExpression: '',
  playbackFailedSeconds: 5,
  webhookEnabled: false,
  redirectEnabled: true,
  redirectBaseUrl: ''
})

const webhookUrls = ref({
  emby: '',
  jellyfin: ''
})

const embyAccounts = ref([])
const embyUsers = ref([])
const embyLibraries = ref([])
const loadingEmbyUsers = ref(false)
const loadingEmbyLibraries = ref(false)
const loadingEmbyAccounts = ref(false)

const formatTime = (time) => {
  if (!time) return '-'
  return dayjs(time).format('YYYY-MM-DD HH:mm:ss')
}

const getStatusType = (status) => {
  const map = {
    'ACTIVE': 'success',
    'DELETED': 'info',
    'FAILED': 'danger'
  }
  return map[status] || 'info'
}

const embyLibraryIdList = computed({
  get: () => {
    const raw = String(taskForm.value.embyLibraryIds || '').trim()
    if (!raw) return []
    if (raw.startsWith('[') && raw.endsWith(']')) {
      return raw
        .slice(1, -1)
        .replace(/["']/g, '')
        .split(/[,;\s]+/)
        .map(s => s.trim())
        .filter(Boolean)
    }
    return raw
      .split(/[,;\s]+/)
      .map(s => s.trim())
      .filter(Boolean)
  },
  set: (arr) => {
    taskForm.value.embyLibraryIds = Array.isArray(arr) ? arr.join(',') : ''
  }
})

watch(() => taskForm.value.cloudAccountType, () => {
  taskForm.value.cloudAccountId = taskForm.value.cloudAccountType === 'CLOUD115' ? '0' : ''
})

const fetchCloudAccounts = async () => {
  await cloudAccountCache.fetchOssAccounts()
}

const fetchTasks = async () => {
  const res = await videoStrmApi.listTasks()
  tasks.value = res?.data || []
}

const fetchMappings = async () => {
  if (!currentTask.value) return
  const params = {
    taskId: currentTask.value.id,
    page: mappingPage.value - 1,
    size: mappingPageSize.value
  }
  if (mappingStatus.value) params.status = mappingStatus.value
  if (mappingKeyword.value) params.keyword = mappingKeyword.value
  const res = await videoStrmApi.listMappings(params)
  if (res?.success && res?.data) {
    mappings.value = res.data.content || []
    mappingTotal.value = res.data.totalElements || 0
  } else if (res?.data) {
    mappings.value = res.data.content || []
    mappingTotal.value = res.data.totalElements || 0
  } else {
    mappings.value = []
    mappingTotal.value = 0
  }
}

const fetchAll = async () => {
  await fetchCloudAccounts()
  await Promise.all([fetchTasks(), fetchEmbyAccounts()])
  await fetchMappings()
}

const fetchEmbyAccounts = async () => {
  try {
    loadingEmbyAccounts.value = true
    const res = await embyAccountsApi.list({ enabled: true })
    if (res?.success) {
      embyAccounts.value = res.data || []
    }
  } finally {
    loadingEmbyAccounts.value = false
  }
}

const onCurrentTaskChange = async (row) => {
  currentTask.value = row
  runResult.value = null
  mappingPage.value = 1
  await fetchMappings()
}

const openCreateDialog = () => {
  fetchEmbyAccounts()
  taskDialogTitle.value = '新建任务'
  activeTab.value = 'basic'
  taskForm.value = {
    id: null,
    taskName: '',
    cloudAccountType: 'CLOUD115',
    cloudAccountId: '0',
    rootPath: '',
    outputBasePath: '',
    recursive: true,
    concurrency: 5,
    scheduleFrequency: 'DAILY',
    cronExpression: '0 0 2 * * ?',
    enabled: false,
    deleteLinkEnabled: false,
    realTimeWatchEnabled: true,
    urlExpiryHours: 240,
    probeEnabled: false,
    probeIntervalMinutes: 30,
    embyRefreshEnabled: false,
    embyAccountId: null,
    embyServerUrl: '',
    embyApiKey: '',
    embyRefreshMode: 'LIBRARY',
    embyLibraryIds: '',
    embyUserId: '',
    generateMode: 'FULL',
    refreshMode: 'FAILED_ONLY',
    refreshCronExpression: '',
    playbackFailedSeconds: 5,
    webhookEnabled: false,
    redirectEnabled: true,
    redirectBaseUrl: ''
  }
  webhookUrls.value = { emby: '', jellyfin: '' }
  loadWebhookUrls()
  taskDialogVisible.value = true
}

const openEditDialog = (row) => {
  fetchEmbyAccounts()
  taskDialogTitle.value = `编辑任务 #${row.id}`
  activeTab.value = 'basic'
  taskForm.value = { ...row }
  if (row.rootPath) {
    taskForm.value.rootDirectories = [row.rootPath]
  } else {
    taskForm.value.rootDirectories = []
  }
  if (!taskForm.value.urlExpiryHours && taskForm.value.urlExpiryDays) {
    taskForm.value.urlExpiryHours = taskForm.value.urlExpiryDays * 24
  }
  if (!taskForm.value.cloudAccountId) taskForm.value.cloudAccountId = '0'
  if (!taskForm.value.cloudAccountType) {
    taskForm.value.cloudAccountType = 'CLOUD115'
  }
  if (!taskForm.value.embyRefreshMode) taskForm.value.embyRefreshMode = 'LIBRARY'
  taskForm.value.scheduleFrequency = guessFrequencyFromCron(taskForm.value.cronExpression)
  if (!taskForm.value.embyUserId) taskForm.value.embyUserId = ''
  if (!taskForm.value.generateMode) taskForm.value.generateMode = 'FULL'
  if (!taskForm.value.refreshMode) taskForm.value.refreshMode = 'FAILED_ONLY'
  if (taskForm.value.playbackFailedSeconds == null) taskForm.value.playbackFailedSeconds = 5
  if (taskForm.value.webhookEnabled == null) taskForm.value.webhookEnabled = false
  if (!taskForm.value.redirectBaseUrl) taskForm.value.redirectBaseUrl = ''
  taskDialogVisible.value = true
  loadWebhookUrls(row.id)
}

const loadWebhookUrls = async (taskId) => {
  try {
    const res = await videoStrmApi.getWebhookUrl(taskId)
    if (res.success && res.data) {
      webhookUrls.value = res.data
    } else {
      webhookUrls.value = { emby: '', jellyfin: '' }
    }
  } catch (e) {
    webhookUrls.value = { emby: '', jellyfin: '' }
  }
}

const copyWebhookUrl = async (url) => {
  try {
    await navigator.clipboard.writeText(url)
    toast.success('已复制到剪贴板')
  } catch (e) {
    toast.error('复制失败')
  }
}

const saveTask = async () => {
  const payload = { ...taskForm.value }
  if (payload.rootDirectories && payload.rootDirectories.length > 0) {
    payload.rootPath = payload.rootDirectories[0]
  }
  delete payload.rootDirectories
  delete payload.embyUserId
  delete payload.urlExpiryDays
  if (payload.embyAccountId) {
    payload.embyServerUrl = null
    payload.embyApiKey = null
  }
  if (payload.cloudAccountId === '0' || payload.cloudAccountId === 0) {
    payload.cloudAccountId = null
  }
  if (payload.enabled && (!payload.cronExpression || String(payload.cronExpression).trim() === '')) {
    toast.error('启用任务时必须设置执行频率或Cron表达式')
    return
  }
  if (payload.id) {
    await videoStrmApi.updateTask(payload.id, payload)
  } else {
    await videoStrmApi.createTask(payload)
  }
  toast.success('保存成功')
  taskDialogVisible.value = false
  await fetchTasks()
}

const deleteTask = async (row) => {
  await confirmDialog(`确定删除任务 "${row.taskName}" 吗？`, '提示', { type: 'warning' })
  await videoStrmApi.deleteTask(row.id)
  toast.success('已删除')
  if (currentTask.value?.id === row.id) {
    currentTask.value = null
    mappings.value = []
  }
  await fetchTasks()
}

const showRateLimitAwareError = (message, fallback) => {
  const msg = message || ''
  if (msg.includes('风控') || msg.includes('队列')) {
    toast.warning(message || fallback)
    return
  }
  toast.error(message || fallback)
}

const runOnce = async (row) => {
  try {
    runResult.value = null
    const res = await videoStrmApi.runTaskAsync(row.id, { operator: 'manual' })
    if (res.success) {
      toast.success(res.message || '已启动')
      startProgressPolling(row.id)
      return
    }
    showRateLimitAwareError(res.message, '启动失败')
  } catch (e) {
    showRateLimitAwareError(e?.message, '启动失败')
  }
}

const runProbe = async (row) => {
  try {
    const res = await videoStrmApi.runProbeAsync(row.id, { operator: 'manual', refreshConcurrency: row.concurrency })
    if (res.success) {
      toast.success(res.message || '已启动探测')
      await fetchTasks()
      startProbeProgressPolling(row.id)
      return
    }
    showRateLimitAwareError(res.message, '启动探测失败')
  } catch (e) {
    showRateLimitAwareError(e?.message, '启动探测失败')
  }
}

const onMappingMobileCommand = (command, row) => {
  if (command === 'strm') deleteStrm(row)
  else if (command === 'mapping') deleteMapping(row)
}

const handleCommand = (command, row) => {
  switch (command) {
    case 'probe':
      runProbe(row)
      break
    case 'refreshEmby':
      refreshEmby(row)
      break
    case 'delete':
      deleteTask(row)
      break
  }
}

const getPhaseLabel = (phase) => {
  const labels = {
    SCANNING: '扫描中',
    FILTERING: '分析中',
    GENERATING: '生成中',
    PROBING: '校验中',
    REFRESHING_URL: '刷新地址中',
    COMPLETED: '完成',
    FAILED: '失败'
  }
  return labels[phase] || phase || '处理中'
}

const getProgressStatus = (status) => {
  if (status === 'COMPLETED') return 'success'
  if (status === 'FAILED') return 'exception'
  if (status === 'PAUSED') return 'warning'
  return ''
}

const pauseRunning = async () => {
  if (!runningProgress.value?.taskId) return
  try {
    const res = await videoStrmApi.pauseTask(runningProgress.value.taskId)
    if (res?.success) {
      runningProgress.value = res.data || runningProgress.value
      toast.success(res.message || '已暂停')
    } else {
      toast.error(res?.message || '暂停失败')
    }
  } catch (e) {
    toast.error(e?.message || '暂停失败')
  }
}

const resumeRunning = async () => {
  if (!runningProgress.value?.taskId) return
  try {
    const res = await videoStrmApi.resumeTask(runningProgress.value.taskId)
    if (res?.success) {
      runningProgress.value = res.data || runningProgress.value
      toast.success(res.message || '已继续')
    } else {
      toast.error(res?.message || '继续失败')
    }
  } catch (e) {
    toast.error(e?.message || '继续失败')
  }
}

const startProgressPolling = (taskId) => {
  stopProgressPolling()
  fetchProgress(taskId)
  progressPollingTimer = setInterval(() => {
    fetchProgress(taskId)
  }, 1000)
}

const stopProgressPolling = () => {
  if (progressPollingTimer) {
    clearInterval(progressPollingTimer)
    progressPollingTimer = null
  }
}

const startProbeProgressPolling = (taskId) => {
  stopProbeProgressPolling()
  fetchProbeProgress(taskId)
  probeProgressPollingTimer = setInterval(() => {
    fetchProbeProgress(taskId)
  }, 1000)
}

const stopProbeProgressPolling = () => {
  if (probeProgressPollingTimer) {
    clearInterval(probeProgressPollingTimer)
    probeProgressPollingTimer = null
  }
}

const fetchProgress = async (taskId) => {
  try {
    const res = await videoStrmApi.getProgress(taskId)
    if (res.success && res.data) {
      runningProgress.value = res.data
      if (res.data.status === 'COMPLETED' || res.data.status === 'FAILED') {
        stopProgressPolling()
        if (res.data.summary) {
          runResult.value = res.data.summary
        }
        await fetchTasks()
        if (currentTask.value?.id === taskId) {
          await fetchMappings()
        }
        setTimeout(() => {
          runningProgress.value = null
        }, 3000)
      }
    }
  } catch (error) {
  }
}

const fetchProbeProgress = async (taskId) => {
  try {
    const res = await videoStrmApi.getProbeProgress(taskId)
    if (res.success && res.data) {
      runningProgress.value = res.data
      if (res.data.status === 'COMPLETED' || res.data.status === 'FAILED') {
        stopProbeProgressPolling()
        await fetchTasks()
        if (currentTask.value?.id === taskId) {
          await fetchMappings()
        }
        setTimeout(() => {
          runningProgress.value = null
        }, 3000)
      }
    }
  } catch (error) {
  }
}

const checkRunningTasks = async () => {
  try {
    const res = await videoStrmApi.getAllRunningProgress()
    if (res.success && res.data && res.data.length > 0) {
      const first = res.data[0]
      if (first.status === 'RUNNING' || first.status === 'PAUSED') {
        runningProgress.value = first
        startProgressPolling(first.taskId)
        return
      }
    }

    const res2 = await videoStrmApi.getAllRunningProbeProgress()
    if (res2.success && res2.data && res2.data.length > 0) {
      const first = res2.data[0]
      if (first.status === 'RUNNING' || first.status === 'PAUSED') {
        runningProgress.value = first
        startProbeProgressPolling(first.taskId)
      }
    }
  } catch (e) {
  }
}

const refreshEmby = async (row) => {
  await videoStrmApi.refreshEmby({ taskId: row.id, operator: 'manual' })
  toast.success('已触发刷新')
}

const testEmby = async () => {
  const res = await embyApi.test({ embyAccountId: String(taskForm.value.embyAccountId || '') })
  if (res?.data) {
    toast.success('连接成功')
    await loadEmbyUsers()
  } else {
    toast.error('连接失败')
  }
}

const loadEmbyUsers = async () => {
  if (!taskForm.value.embyAccountId) return
  try {
    loadingEmbyUsers.value = true
    const res = await embyApi.listUsers({ embyAccountId: taskForm.value.embyAccountId })
    if (res.success) {
      embyUsers.value = res.data || []
      if (!taskForm.value.embyUserId && embyUsers.value.length > 0) {
        taskForm.value.embyUserId = embyUsers.value[0].id
      }
      await loadEmbyLibraries()
    }
  } finally {
    loadingEmbyUsers.value = false
  }
}

const loadEmbyLibraries = async () => {
  if (!taskForm.value.embyAccountId || !taskForm.value.embyUserId) return
  try {
    loadingEmbyLibraries.value = true
    const res = await embyApi.listLibraries({
      embyAccountId: taskForm.value.embyAccountId,
      userId: taskForm.value.embyUserId
    })
    if (res.success) {
      embyLibraries.value = res.data || []
    }
  } finally {
    loadingEmbyLibraries.value = false
  }
}

const regenerate = async (row) => {
  await videoStrmApi.regenerateMapping(row.id, { operator: 'manual' })
  toast.success('已触发重新生成')
  await fetchMappings()
}

const copyRedirectUrl = async (mappingId) => {
  const baseUrl = getBackendBaseUrl()
  const redirectUrl = `${baseUrl}/api/strm/redirect/${mappingId}`
  try {
    await navigator.clipboard.writeText(redirectUrl)
    toast.success(`已复制重定向URL`)
  } catch (e) {
    toast.error('复制失败')
  }
}

const deleteMapping = async (row) => {
  await confirmDialog('确定解除映射吗？解除后不会再自动生成该条STRM。', '提示', { type: 'warning' })
  await videoStrmApi.deleteMapping(row.id)
  toast.success('已解除')
  await fetchMappings()
}

const deleteStrm = async (row) => {
  await confirmDialog('确定删除STRM文件吗？若任务开启删除联动，删除后可能会触发云端删除。', '提示', { type: 'warning' })
  await videoStrmApi.deleteStrm(row.id)
  toast.success('已删除STRM')
  await fetchMappings()
}

const handleMappingSearch = async () => {
  if (!currentTask.value) return
  mappingPage.value = 1
  await fetchMappings()
}

const onMappingPageChange = async (page) => {
  mappingPage.value = page
  await fetchMappings()
}

const onMappingPageSizeChange = async (size) => {
  mappingPageSize.value = size
  mappingPage.value = 1
  await fetchMappings()
}

const localDirBrowserVisible = ref(false)
const localDirectories = ref([])
const loadingLocalDirs = ref(false)
const selectedLocalDir = ref('')
const currentLocalPath = ref('')

const showLocalDirBrowser = () => {
  selectedLocalDir.value = ''
  const initialPath = taskForm.value.outputBasePath || ''
  loadLocalDirectories(initialPath)
  localDirBrowserVisible.value = true
}

const loadLocalDirectories = async (path) => {
  try {
    loadingLocalDirs.value = true
    const pathToSend = (path === 'root' || !path) ? '' : path
    currentLocalPath.value = pathToSend
    
    const res = await fileApi.local.list({ path: pathToSend })
    if (res.success && res.data && res.data.data) {
       localDirectories.value = res.data.data.filter(item => item.isDir)
    } else {
       if (pathToSend) {
         loadLocalDirectories('')
       } else {
         localDirectories.value = []
       }
    }
  } catch (error) {
    if (path) {
        loadLocalDirectories('')
    } else {
        toast.error('获取目录失败')
    }
  } finally {
    loadingLocalDirs.value = false
  }
}

const enterLocalDir = (dir) => {
  loadLocalDirectories(dir.path)
}

const selectLocalDir = (dir) => {
  selectedLocalDir.value = dir.path
}

const goUpLocalDir = () => {
    if (!currentLocalPath.value) return
    
    const path = currentLocalPath.value
    const lastSep = Math.max(path.lastIndexOf('/'), path.lastIndexOf('\\'))
    
    if (lastSep <= 0) { 
        loadLocalDirectories('') 
    } else {
        const parent = path.substring(0, lastSep)
        loadLocalDirectories(parent || '') 
    }
}

const confirmLocalDirSelection = () => {
    if (selectedLocalDir.value) {
        taskForm.value.outputBasePath = selectedLocalDir.value
    }
    localDirBrowserVisible.value = false
}

// 顶栏刷新：STRM 任务与账号
usePageRefresh(() => fetchAll())

onMounted(async () => {
  await fetchAll()
  await checkRunningTasks()
  startRateLimitPolling()
  const poll = async () => {
    try {
      const res = await syncApi.getCloud115IssueStatus()
      if (res.success) cloud115IssueStatus.value = res.data || { blocked: false }
    } catch (e) {
    }
  }
  await poll()
  if (cloud115IssuePollTimer) clearInterval(cloud115IssuePollTimer)
  cloud115IssuePollTimer = setInterval(poll, 5000)
})

onUnmounted(() => {
  stopProgressPolling()
  stopProbeProgressPolling()
  stopRateLimitPolling()
  if (cloud115IssuePollTimer) {
    clearInterval(cloud115IssuePollTimer)
    cloud115IssuePollTimer = null
  }
})

const fetchRateLimitStatus = async () => {
  try {
    const res = await syncApi.getRateLimitStatus()
    if (res.success) {
      rateLimitStatus.value = res.data
    }
  } catch (error) {
    console.error('获取风控状态失败', error)
  }
}

const clearRateLimit = async () => {
  try {
    await syncApi.clearRateLimit()
    toast.success('风控状态已清除')
    fetchRateLimitStatus()
  } catch (error) {
    console.error('清除风控失败', error)
  }
}

const clearPendingQueue = async () => {
  try {
    const res = await syncApi.clearPendingQueue()
    if (res.success) {
      toast.success(res.message)
      fetchRateLimitStatus()
    }
  } catch (error) {
    console.error('清除队列失败', error)
  }
}

const startRateLimitPolling = () => {
  fetchRateLimitStatus()
  rateLimitPollingTimer = setInterval(fetchRateLimitStatus, 1000)
}

const stopRateLimitPolling = () => {
  if (rateLimitPollingTimer) {
    clearInterval(rateLimitPollingTimer)
    rateLimitPollingTimer = null
  }
}
useTaskCreation('VideoStrm', openCreateDialog, () => taskForm.value)
</script>
