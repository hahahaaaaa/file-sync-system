<template>
  <div class="space-y-6">
    <!-- Page Header -->
    <div class="flex items-start justify-between gap-4 flex-wrap">
      <div>
        <h1 class="text-2xl font-semibold tracking-heading text-gray-900">同步任务管理</h1>
        <p class="text-sm text-gray-500 mt-1">管理本地与云端的文件同步任务</p>
      </div>
      <div class="flex flex-wrap items-center gap-3 max-md:gap-2 max-md:[&_button]:px-2">
        <GButton icon="Activity" @click="openSchedulerStatus">调度状态</GButton>
        <GButton icon="FileStack" @click="showTemplateManager">模板管理</GButton>
        <GDropdown
          placement="bottom-end"
          :items="[
            { label: '新建任务', command: 'create' },
            { label: '从模板创建', command: 'fromTemplate' },
            { label: '导入配置', command: 'import', divided: true }
          ]"
          @command="handleTaskAction"
        >
          <template #trigger>
            <GButton type="primary" icon="Plus">
              新建任务
              <LucideIcon name="ChevronDown" :size="14" />
            </GButton>
          </template>
        </GDropdown>
      </div>
    </div>

    <!-- 并发控制栏（弱化显示） -->
    <div v-if="concurrencyStatus" class="g-card px-4 py-3">
      <div class="flex items-center gap-3 flex-wrap">
        <span class="flex items-center gap-1.5 text-sm text-gray-500">
          <LucideIcon name="Gauge" :size="14" />
          并发控制
        </span>
        <span class="text-sm font-medium font-mono text-gray-900">{{ concurrencyStatus.currentRunning }}/{{ concurrencyStatus.maxConcurrent }}</span>
        <div class="w-40">
          <GSlider
            v-model="concurrencyConfig.maxConcurrentTasks"
            :min="1"
            :max="10"
            :step="1"
            @change="updateConcurrency"
          />
        </div>
        <span v-if="concurrencyStatus.pendingCount > 0" class="text-xs text-gray-400">
          (等待 {{ concurrencyStatus.pendingCount }})
        </span>
      </div>
    </div>

    <!-- 任务列表 -->
    <div class="g-card p-5 space-y-4">
      <!-- 风控状态提示 -->
      <GAlert
        v-if="rateLimitStatus && rateLimitStatus.rateLimited"
        type="warning"
        :title="`API风控中 - 剩余等待 ${rateLimitStatus.remainingSeconds} 秒`"
      >
        <div class="flex items-center gap-3 flex-wrap mt-1">
          <span>待处理请求: {{ rateLimitStatus.pendingCount }} 个</span>
          <GButton size="small" type="danger" @click="clearRateLimit">手动清除风控</GButton>
          <GButton size="small" @click="clearPendingQueue">清除队列</GButton>
        </div>
      </GAlert>

      <GAlert v-if="cloud115Blocked" type="error" title="115账号异常">
        已暂停/跳过所有需要115接口的操作，请在手机App完成验证后在系统设置页解除
      </GAlert>

      <!-- 运行中任务进度展示 -->
      <div v-if="runningProgress" class="rounded-md bg-gray-50 p-4 space-y-3">
        <div class="flex items-center justify-between gap-4">
          <div class="flex items-center gap-2 min-w-0 text-sm font-medium text-gray-900">
            <LucideIcon v-if="runningProgress.status === 'PAUSED'" name="PauseCircle" :size="20" class="text-warning-text shrink-0" />
            <LucideIcon v-else-if="runningProgress.status === 'ERROR' || runningProgress.status === 'FAILED'" name="XCircle" :size="20" class="text-danger-text shrink-0" />
            <LucideIcon v-else name="Loader2" :size="20" class="text-link shrink-0 animate-spin" />
            <span class="truncate">{{ runningProgress.taskName }} - {{ getPhaseLabel(runningProgress.phase) }}</span>
          </div>
          <span class="text-xs text-gray-500 font-mono shrink-0">
            <template v-if="runningProgress.phase === 'DOWNLOADING' || runningProgress.phase === 'UPLOADING'">
              <template v-if="runningProgress.totalBytes > 0">{{ formatFileSize(runningProgress.transferredBytes) }} / {{ formatFileSize(runningProgress.totalBytes) }}</template>
              <template v-else>{{ runningProgress.processedFiles }}/{{ runningProgress.totalFiles }}</template>
            </template>
            <template v-else>{{ runningProgress.processedFiles }}/{{ runningProgress.totalFiles }}</template>
          </span>
        </div>
        <div class="flex items-center gap-3">
          <div class="flex-1">
            <GProgress
              :percentage="runningProgress.progressPercent || 0"
              :status="getProgressStatus(runningProgress.status)"
              :show-text="false"
            />
          </div>
          <span class="text-xs text-gray-500 font-mono shrink-0 w-12 text-right">{{ Number(runningProgress.progressPercent || 0).toFixed(1) }}%</span>
        </div>
        <div class="flex items-center gap-1.5 flex-wrap">
          <GTag v-if="runningProgress.currentFile" type="info">当前: {{ runningProgress.currentFile }}</GTag>
          <GTag v-if="runningProgress.phase === 'FETCHING_DETAILS'" type="info">获取文件信息: {{ runningProgress.fetchedDetails }}/{{ runningProgress.totalToFetch }}</GTag>
          <GTag v-if="runningProgress.fetchPhase" type="info">{{ runningProgress.fetchPhase }}</GTag>
          <GTag v-if="runningProgress.phase === 'DOWNLOADING' && runningProgress.activeDownloads > 0" type="info">并行下载: {{ runningProgress.activeDownloads }}/{{ runningProgress.downloadThreads }}</GTag>
          <GTag v-if="runningProgress.totalFiles > 0" type="info">文件进度: {{ runningProgress.processedFiles }}/{{ runningProgress.totalFiles }}</GTag>
          <GTag v-if="runningProgress.totalBytes > 0" type="info">总大小: {{ formatFileSize(runningProgress.totalBytes) }}</GTag>
          <GTag v-if="runningProgress.transferredBytes > 0" type="info">已传输: {{ formatFileSize(runningProgress.transferredBytes) }}</GTag>
          <GTag v-if="runningProgress.transferSpeed > 0" type="info">速度: {{ formatSpeed(runningProgress.transferSpeed) }}</GTag>
          <GTag v-if="runningProgress.estimatedTime && runningProgress.estimatedTime !== '--'" type="info">剩余: {{ runningProgress.estimatedTime }}</GTag>
        </div>
        <!-- 下载文件概览 -->
        <div v-if="runningProgress.fileProgresses?.length || runningProgress.totalFiles > runningProgress.processedFiles" class="rounded-md bg-white shadow-border-light">
          <button type="button" class="w-full flex items-center gap-2 px-3 py-2 text-sm cursor-pointer" @click="toggleFileOverview">
            <span class="font-medium text-gray-900">下载文件概览</span>
            <span class="flex-1 text-xs text-gray-500 text-left">共 {{ runningProgress.totalFiles }} 个文件，已完成 {{ runningProgress.processedFiles }} 个</span>
            <LucideIcon :name="showFileOverview ? 'ChevronUp' : 'ChevronDown'" :size="16" class="text-gray-400" />
          </button>
          <div v-show="showFileOverview" class="max-h-60 overflow-y-auto px-3 pb-3 space-y-2">
            <div v-for="file in runningProgress.fileProgresses" :key="file.fileName">
              <div class="flex items-center justify-between gap-2 text-xs">
                <span class="truncate text-gray-900" :title="file.fileName">{{ truncate(file.fileName, 40) }}</span>
                <span class="shrink-0 text-gray-500 font-mono">{{ formatFileSize(file.transferredBytes) }} / {{ formatFileSize(file.fileSize) }}</span>
              </div>
              <div class="flex items-center gap-2 mt-1">
                <div class="flex-1">
                  <GProgress :percentage="Math.min(100, Math.round(file.percent || 0))" :show-text="false" />
                </div>
                <span class="text-xs text-gray-500 font-mono w-10 text-right shrink-0">{{ Math.min(100, Math.round(file.percent || 0)) }}%</span>
              </div>
            </div>
          </div>
        </div>
      </div>

      <!-- 桌面端任务表格 -->
      <div class="max-md:hidden overflow-x-auto rounded-md shadow-border-light bg-white">
        <table class="w-full border-collapse min-w-[1080px]">
          <thead>
            <tr class="bg-gray-50 shadow-[0_1px_0_0_rgba(0,0,0,0.08)]">
              <th class="px-3 py-2.5 text-left text-[11px] uppercase tracking-wider font-semibold text-gray-500 whitespace-nowrap">任务名称</th>
              <th class="px-3 py-2.5 text-left text-[11px] uppercase tracking-wider font-semibold text-gray-500 whitespace-nowrap">本地路径</th>
              <th class="px-3 py-2.5 text-left text-[11px] uppercase tracking-wider font-semibold text-gray-500 whitespace-nowrap">云端路径</th>
              <th class="px-3 py-2.5 text-left text-[11px] uppercase tracking-wider font-semibold text-gray-500 whitespace-nowrap">账号</th>
              <th class="px-3 py-2.5 text-left text-[11px] uppercase tracking-wider font-semibold text-gray-500 whitespace-nowrap">同步方向</th>
              <th class="px-3 py-2.5 text-left text-[11px] uppercase tracking-wider font-semibold text-gray-500 whitespace-nowrap">冲突策略</th>
              <th class="px-3 py-2.5 text-left text-[11px] uppercase tracking-wider font-semibold text-gray-500 whitespace-nowrap">频率</th>
              <th class="px-3 py-2.5 text-left text-[11px] uppercase tracking-wider font-semibold text-gray-500 whitespace-nowrap">状态</th>
              <th class="px-3 py-2.5 text-left text-[11px] uppercase tracking-wider font-semibold text-gray-500 whitespace-nowrap">启用</th>
              <th class="px-3 py-2.5 text-left text-[11px] uppercase tracking-wider font-semibold text-gray-500 whitespace-nowrap">操作</th>
            </tr>
          </thead>
          <tbody class="divide-y divide-gray-100">
            <tr v-for="row in tasks" :key="row.id" class="hover:bg-gray-50 transition-colors">
              <td class="px-3 py-2.5 text-sm text-gray-900 font-medium max-w-[180px]">
                <span class="block truncate" :title="row.taskName">{{ row.taskName }}</span>
              </td>
              <td class="px-3 py-2.5 text-sm text-gray-600 max-w-[200px]">
                <span class="block truncate" :title="row.localPath">{{ row.localPath }}</span>
              </td>
              <td class="px-3 py-2.5 text-sm text-gray-600 max-w-[200px]">
                <span class="block truncate" :title="row.cloudPath">{{ row.cloudPath }}</span>
              </td>
              <td class="px-3 py-2.5 text-sm text-gray-600 max-w-[160px]">
                <span class="block truncate" :title="getTaskAccountText(row)">{{ getTaskAccountText(row) }}</span>
              </td>
              <td class="px-3 py-2.5 text-sm">
                <GTag type="info">{{ getSyncDirectionLabel(row.syncDirection) }}</GTag>
              </td>
              <td class="px-3 py-2.5">
                <GSelect
                  v-model="row.conflictStrategy"
                  :options="conflictStrategyOptions"
                  size="small"
                  class="w-[150px]"
                  @change="updateConflictStrategy(row)"
                />
              </td>
              <td class="px-3 py-2.5 text-sm text-gray-600 whitespace-nowrap">{{ getSyncFrequencyLabel(row.syncFrequency) }}</td>
              <td class="px-3 py-2.5 text-sm">
                <GTag :type="getStatusType(getEffectiveStatus(row)) === 'primary' ? 'blue' : getStatusType(getEffectiveStatus(row))">{{ getStatusLabel(getEffectiveStatus(row)) }}</GTag>
              </td>
              <td class="px-3 py-2.5">
                <GSwitch v-model="row.enabled" @change="toggleTask(row)" />
              </td>
              <td class="px-3 py-2.5">
                <div class="flex items-center gap-1.5 flex-wrap">
                  <button
                    type="button"
                    class="inline-flex items-center h-7 px-2.5 rounded text-xs font-medium bg-white text-gray-900 shadow-border-light hover:bg-gray-50 transition-colors cursor-pointer disabled:opacity-50 disabled:cursor-not-allowed"
                    :disabled="getEffectiveStatus(row) === 'RUNNING' || getEffectiveStatus(row) === 'PAUSED'"
                    @click="editTask(row)"
                  >编辑</button>

                  <!-- 运行中：暂停 + 停止 -->
                  <button
                    v-if="getEffectiveStatus(row) === 'RUNNING'"
                    type="button"
                    class="inline-flex items-center h-7 px-2.5 rounded text-xs font-medium bg-warning-light text-warning-text hover:opacity-80 transition-opacity cursor-pointer"
                    @click="pauseTask(row)"
                  >暂停</button>

                  <!-- 暂停中：继续 + 停止 -->
                  <button
                    v-if="getEffectiveStatus(row) === 'PAUSED'"
                    type="button"
                    class="inline-flex items-center h-7 px-2.5 rounded text-xs font-medium bg-success-light text-success-text hover:opacity-80 transition-opacity cursor-pointer disabled:opacity-50 disabled:cursor-not-allowed"
                    :disabled="cloud115Blocked"
                    @click="startTask(row)"
                  >继续</button>

                  <!-- 停止按钮（运行或暂停时显示） -->
                  <button
                    v-if="getEffectiveStatus(row) === 'RUNNING' || getEffectiveStatus(row) === 'PAUSED'"
                    type="button"
                    class="inline-flex items-center h-7 px-2.5 rounded text-xs font-medium bg-danger-light text-danger-text hover:opacity-80 transition-opacity cursor-pointer"
                    @click="stopTask(row)"
                  >停止</button>

                  <!-- 空闲时：运行按钮 -->
                  <button
                    v-if="getEffectiveStatus(row) !== 'RUNNING' && getEffectiveStatus(row) !== 'PAUSED'"
                    type="button"
                    class="inline-flex items-center h-7 px-2.5 rounded text-xs font-medium bg-success-light text-success-text hover:opacity-80 transition-opacity cursor-pointer disabled:opacity-50 disabled:cursor-not-allowed"
                    :disabled="cloud115Blocked"
                    @click="startTask(row)"
                  >运行</button>

                  <GDropdown
                    placement="bottom-end"
                    :items="[
                      { label: '同步预览', command: 'preview' },
                      { label: '生成模板', command: 'createTemplate' },
                      { label: '导出配置', command: 'export' },
                      { label: '任务黑名单', command: 'taskBlacklist' },
                      { label: '删除任务', command: 'delete', divided: true }
                    ]"
                    @command="(cmd) => handleDropdownCommand(cmd, row)"
                  >
                    <template #trigger>
                      <GButton type="text" size="small" icon="MoreVertical" />
                    </template>
                  </GDropdown>
                </div>
              </td>
            </tr>
            <tr v-if="!tasks.length">
              <td colspan="10">
                <GEmpty description="暂无数据" />
              </td>
            </tr>
          </tbody>
        </table>
      </div>

      <!-- Mobile Card List -->
      <div class="md:hidden space-y-3">
        <div v-for="task in tasks" :key="task.id" class="rounded-md shadow-border-light bg-white p-4 space-y-3">
          <div class="flex items-center justify-between gap-2">
            <div class="text-sm font-semibold text-gray-900 truncate">{{ task.taskName }}</div>
            <GSwitch v-model="task.enabled" @change="toggleTask(task)" />
          </div>
          <div class="space-y-1.5 text-sm">
            <div class="flex items-center gap-2">
              <span class="text-gray-400 w-10 shrink-0">状态:</span>
              <GTag :type="getStatusType(getEffectiveStatus(task)) === 'primary' ? 'blue' : getStatusType(getEffectiveStatus(task))">{{ getStatusLabel(getEffectiveStatus(task)) }}</GTag>
            </div>
            <div class="flex items-center gap-2">
              <span class="text-gray-400 w-10 shrink-0">方向:</span>
              <GTag type="info">{{ getSyncDirectionLabel(task.syncDirection) }}</GTag>
            </div>
            <div class="flex items-center gap-2">
              <span class="text-gray-400 w-10 shrink-0">冲突:</span>
              <GSelect
                v-model="task.conflictStrategy"
                :options="conflictStrategyOptions"
                size="small"
                class="w-[150px]"
                @change="updateConflictStrategy(task)"
              />
            </div>
            <div class="flex gap-2">
              <span class="text-gray-400 w-10 shrink-0">本地:</span>
              <span class="text-gray-600 break-all">{{ task.localPath }}</span>
            </div>
            <div class="flex gap-2">
              <span class="text-gray-400 w-10 shrink-0">云端:</span>
              <span class="text-gray-600 break-all">{{ task.cloudPath }}</span>
            </div>
            <div class="flex gap-2">
              <span class="text-gray-400 w-10 shrink-0">账号:</span>
              <span class="text-gray-600">{{ getTaskAccountText(task) }}</span>
            </div>
          </div>
          <div class="flex items-center gap-1.5 flex-wrap pt-1">
            <button
              v-if="getEffectiveStatus(task) !== 'RUNNING' && getEffectiveStatus(task) !== 'PAUSED'"
              type="button"
              class="inline-flex items-center gap-1 h-7 px-2.5 rounded text-xs font-medium bg-success-light text-success-text hover:opacity-80 transition-opacity cursor-pointer"
              @click="startTask(task)"
            >
              <LucideIcon name="Play" :size="14" /> 启动
            </button>
            <button
              v-if="getEffectiveStatus(task) === 'PAUSED'"
              type="button"
              class="inline-flex items-center gap-1 h-7 px-2.5 rounded text-xs font-medium bg-success-light text-success-text hover:opacity-80 transition-opacity cursor-pointer"
              @click="startTask(task)"
            >
              <LucideIcon name="Play" :size="14" /> 恢复
            </button>
            <button
              v-if="getEffectiveStatus(task) === 'RUNNING'"
              type="button"
              class="inline-flex items-center gap-1 h-7 px-2.5 rounded text-xs font-medium bg-warning-light text-warning-text hover:opacity-80 transition-opacity cursor-pointer"
              @click="pauseTask(task)"
            >
              <LucideIcon name="Pause" :size="14" /> 暂停
            </button>
            <button
              v-if="getEffectiveStatus(task) === 'RUNNING' || getEffectiveStatus(task) === 'PAUSED'"
              type="button"
              class="inline-flex items-center gap-1 h-7 px-2.5 rounded text-xs font-medium bg-danger-light text-danger-text hover:opacity-80 transition-opacity cursor-pointer"
              @click="stopTask(task)"
            >
              <LucideIcon name="Square" :size="14" /> 停止
            </button>
            <button
              type="button"
              class="inline-flex items-center gap-1 h-7 px-2.5 rounded text-xs font-medium bg-white text-gray-900 shadow-border-light hover:bg-gray-50 transition-colors cursor-pointer disabled:opacity-50 disabled:cursor-not-allowed"
              :disabled="getEffectiveStatus(task) === 'RUNNING' || getEffectiveStatus(task) === 'PAUSED'"
              @click="editTask(task)"
            >
              <LucideIcon name="Pencil" :size="14" /> 编辑
            </button>
            <button
              type="button"
              class="inline-flex items-center gap-1 h-7 px-2.5 rounded text-xs font-medium bg-danger-light text-danger-text hover:opacity-80 transition-opacity cursor-pointer disabled:opacity-50 disabled:cursor-not-allowed"
              :disabled="getEffectiveStatus(task) === 'RUNNING' || getEffectiveStatus(task) === 'PAUSED'"
              @click="deleteTask(task)"
            >
              <LucideIcon name="Trash2" :size="14" /> 删除
            </button>
          </div>
        </div>
      </div>
    </div>

    <!-- 创建/编辑对话框 -->
    <TaskEditorDialog
      v-model="dialogVisible"
      kind="Sync"
      :title="isEdit ? '编辑任务' : '新建任务'"
      :editing="isEdit"
      :form="taskForm"
      :submit="submitForm"
      @schedule="Object.assign(taskForm, $event)"
    >
      <GTabs
        v-model="activeTab"
        :tabs="[
          { label: '基础设置', name: 'basic' },
          { label: '过滤规则', name: 'filters' },
          ...(taskForm.cloudAccountType === 'CLOUD115' && taskForm.syncDirection !== 'UPLOAD_ONLY' ? [{ label: '115 同步', name: 'cloud115' }] : []),
          { label: '高级设置', name: 'advanced' }
        ]"
      >
        <!-- 1. 基础设置 -->
        <div v-show="activeTab === 'basic'" class="space-y-4">
          <div class="rounded-md bg-gray-50 p-4">
            <div class="g-form-section-title">基本信息</div>
            <div class="g-form-grid">
              <div>
                <label class="g-label">任务名称 <span class="text-danger-text">*</span></label>
                <GInput v-model="taskForm.taskName" placeholder="请输入任务名称" />
                <p v-if="formErrors.taskName" class="mt-1 text-xs text-danger-text">{{ formErrors.taskName }}</p>
              </div>
              <div>
                <label class="g-label">启用任务</label>
                <div class="flex items-center gap-2 h-9">
                  <GSwitch v-model="taskForm.enabled" />
                  <span class="text-sm text-gray-600">{{ taskForm.enabled ? '启用' : '禁用' }}</span>
                </div>
              </div>
            </div>
          </div>

          <div class="rounded-md bg-gray-50 p-4 space-y-4">
            <div class="g-form-section-title">路径配置</div>
            <div>
              <label class="g-label">本地路径 <span class="text-danger-text">*</span></label>
              <LocalPathSelector
                v-model="taskForm.localPath"
                placeholder="如: C:/sync-files/videos"
                dialog-title="选择本地目录"
              />
              <p v-if="formErrors.localPath" class="mt-1 text-xs text-danger-text">{{ formErrors.localPath }}</p>
            </div>

            <div class="flex gap-4">
              <div class="w-[140px] shrink-0">
                <label class="g-label">账号类型</label>
                <GSelect
                  v-model="taskForm.cloudAccountType"
                  :options="[
                    { label: '115网盘', value: 'CLOUD115' },
                    { label: '百度网盘', value: 'BAIDU_PAN' },
                    { label: '对象存储', value: 'OBJECT_STORAGE' }
                  ]"
                />
              </div>
              <div class="flex-1 min-w-0">
                <label class="g-label">选择账号</label>
                <CloudAccountSelect
                  v-model="taskForm.cloudAccountId"
                  :account-type="taskForm.cloudAccountType"
                  :placeholder="taskForm.cloudAccountType === 'OBJECT_STORAGE' ? '请选择对象存储账号' : '默认账号（可选）'"
                  clearable
                />
              </div>
            </div>

            <div>
              <label class="g-label">云端路径</label>
              <CloudPathSelector
                v-model="taskForm.cloudDirectories"
                :account-type="taskForm.cloudAccountType"
                :account-id="selectedCloudAccountIdParam"
                :multiple="true"
                :placeholder="isObjectStorageSelected ? '对象存储 Key 前缀，如：projectA/folder' : '如：/apps/appName/folder 或点击浏览选择'"
                dialog-title="选择云端目录（支持多选）"
                selected-label="已选择目录"
              />
            </div>
          </div>

          <div class="rounded-md bg-gray-50 p-4">
            <div class="g-form-section-title">同步设置</div>
            <div>
              <label class="g-label">同步方向 <span class="text-danger-text">*</span></label>
              <div class="flex rounded-md bg-gray-100 p-0.5 gap-0.5">
                <button
                  type="button"
                  class="flex-1 h-8 px-2 text-[13px] font-medium rounded transition-colors cursor-pointer"
                  :class="taskForm.syncDirection === 'UPLOAD_ONLY' ? 'bg-white text-gray-900 shadow-border' : 'text-gray-500 hover:text-gray-900'"
                  @click="taskForm.syncDirection = 'UPLOAD_ONLY'"
                >仅上传</button>
                <button
                  type="button"
                  class="flex-1 h-8 px-2 text-[13px] font-medium rounded transition-colors cursor-pointer"
                  :class="taskForm.syncDirection === 'DOWNLOAD_ONLY' ? 'bg-white text-gray-900 shadow-border' : 'text-gray-500 hover:text-gray-900'"
                  @click="taskForm.syncDirection = 'DOWNLOAD_ONLY'"
                >仅下载</button>
                <button
                  type="button"
                  class="flex-1 h-8 px-2 text-[13px] font-medium rounded transition-colors cursor-pointer"
                  :class="taskForm.syncDirection === 'BIDIRECTIONAL' ? 'bg-white text-gray-900 shadow-border' : 'text-gray-500 hover:text-gray-900'"
                  @click="taskForm.syncDirection = 'BIDIRECTIONAL'"
                >双向同步</button>
              </div>
            </div>
          </div>
        </div>

        <!-- 2. 过滤规则 -->
        <div v-show="activeTab === 'filters'" class="space-y-4">
          <div class="rounded-md bg-gray-50 p-4 space-y-4">
            <div class="g-form-section-title">文件过滤</div>

            <div v-if="taskForm.syncDirection !== 'DOWNLOAD_ONLY'" class="g-form-grid">
              <div>
                <label class="g-label">最大文件大小</label>
                <GInputNumber v-model="taskForm.maxFileSize" :min="0" :max="102400" />
                <p class="mt-1 text-xs text-gray-400">MB，不同步超过此大小的文件</p>
              </div>
              <div>
                <label class="g-label">最小文件大小</label>
                <GInputNumber v-model="taskForm.minFileSize" :min="0" :max="10240" />
                <p class="mt-1 text-xs text-gray-400">KB，小于此大小的文件将被忽略</p>
              </div>
            </div>

            <div>
              <label class="g-label">过滤方式</label>
              <div class="flex rounded-md bg-gray-100 p-0.5 gap-0.5">
                <button
                  type="button"
                  class="flex-1 h-8 px-2 text-[13px] font-medium rounded transition-colors cursor-pointer"
                  :class="taskForm.filterMode === 'exclude' ? 'bg-white text-gray-900 shadow-border' : 'text-gray-500 hover:text-gray-900'"
                  @click="() => { taskForm.filterMode = 'exclude'; initTreeSelection(); }"
                >排除模式</button>
                <button
                  type="button"
                  class="flex-1 h-8 px-2 text-[13px] font-medium rounded transition-colors cursor-pointer"
                  :class="taskForm.filterMode === 'include' ? 'bg-white text-gray-900 shadow-border' : 'text-gray-500 hover:text-gray-900'"
                  @click="() => { taskForm.filterMode = 'include'; initTreeSelection(); }"
                >包含模式</button>
              </div>
              <p class="mt-1 text-xs text-gray-400">{{ taskForm.filterMode === 'exclude' ? '勾选后将不同步这些文件类型' : '勾选后仅同步这些文件类型（不勾选=不过滤）' }}</p>
            </div>

            <div class="rounded-md bg-white shadow-border-light p-2 max-h-[240px] overflow-y-auto">
              <div v-for="cat in fileTypeTreeView" :key="cat.id">
                <div class="flex items-center gap-1.5 px-1 py-1 rounded hover:bg-gray-50">
                  <button
                    type="button"
                    class="w-4 h-4 shrink-0 flex items-center justify-center text-gray-400 hover:text-gray-900 cursor-pointer"
                    @click="toggleFileTypeExpand(cat.id)"
                  >
                    <LucideIcon :name="cat.expanded ? 'ChevronDown' : 'ChevronRight'" :size="14" />
                  </button>
                  <GCheckbox
                    :model-value="cat.checked"
                    :indeterminate="cat.half"
                    @update:model-value="toggleFileTypeCategory(cat.id)"
                  />
                  <span class="text-sm text-gray-900">{{ cat.label }}</span>
                  <GTag type="info">{{ cat.count }}</GTag>
                </div>
                <div v-show="cat.expanded" class="ml-7 grid grid-cols-2 sm:grid-cols-3 gap-x-2">
                  <div v-for="leaf in cat.children" :key="leaf.id" class="flex items-center gap-1.5 px-1 py-1 rounded hover:bg-gray-50">
                    <GCheckbox
                      :model-value="leaf.checked"
                      @update:model-value="toggleFileTypeLeaf(leaf.id)"
                    />
                    <span class="text-[13px] text-gray-600">{{ leaf.label }}</span>
                  </div>
                </div>
              </div>
            </div>

            <div v-if="taskForm.filterMode === 'exclude'">
              <label class="g-label">排除扩展名</label>
              <GInput v-model="excludeCustomExtensionsStr" placeholder="用逗号分隔，如: tmp, ds_store" />
              <p class="mt-1 text-xs text-gray-400">添加上述列表中未包含的扩展名（将不同步）</p>
            </div>
            <div v-else>
              <label class="g-label">自定义扩展名</label>
              <GInput v-model="customExtensionsStr" placeholder="用逗号分隔，如: rmvb, flv, wmv" />
              <p class="mt-1 text-xs text-gray-400">添加上述列表中未包含的文件类型</p>
            </div>
          </div>

          <div class="rounded-md bg-gray-50 p-4">
            <div class="g-form-section-title">特定文件选择</div>
            <div>
              <div v-if="taskForm.specificFiles && taskForm.specificFiles.length > 0" class="flex items-center justify-between gap-3 rounded-md bg-white shadow-border-light px-3 py-2">
                <div class="flex items-center gap-2 text-sm text-gray-900">
                  <LucideIcon name="File" :size="20" class="text-link" />
                  <span>已选择 <strong class="font-semibold">{{ taskForm.specificFiles.length }}</strong> 个项目</span>
                </div>
                <div class="flex items-center gap-3">
                  <button type="button" class="text-sm text-link hover:text-link-hover cursor-pointer" @click="showSelectedFiles = !showSelectedFiles">
                    {{ showSelectedFiles ? '隐藏列表' : '查看列表' }}
                  </button>
                  <span class="w-px h-4 bg-gray-200"></span>
                  <button type="button" class="text-sm text-danger-text hover:opacity-80 cursor-pointer" @click="taskForm.specificFiles = []">清空选择</button>
                </div>
              </div>
              <div v-else class="flex items-center gap-2 py-2 text-sm text-gray-400">
                <LucideIcon name="Info" :size="20" />
                <span>未指定文件，将同步整个目录</span>
              </div>

              <div class="mt-3">
                <GButton icon="FolderOpen" @click="openResourceSelector" :disabled="!canOpenResourceSelector">
                  {{ getResourceSelectorBtnText() }}
                </GButton>
              </div>

              <div v-show="showSelectedFiles && taskForm.specificFiles && taskForm.specificFiles.length > 0" class="mt-3 max-h-[120px] overflow-y-auto">
                <div class="flex flex-wrap gap-1.5">
                  <span
                    v-for="(file, idx) in taskForm.specificFiles"
                    :key="idx"
                    class="inline-flex items-center gap-1 rounded-pill bg-white shadow-border-light text-gray-600 text-xs pl-2 pr-1 py-0.5"
                  >
                    {{ file }}
                    <button type="button" class="flex items-center justify-center w-4 h-4 rounded-pill text-gray-400 hover:text-gray-900 hover:bg-gray-100 cursor-pointer" @click="removeFile(idx)">
                      <LucideIcon name="X" :size="12" />
                    </button>
                  </span>
                </div>
              </div>
            </div>
          </div>
        </div>

        <!-- 3. 115 同步 -->
        <div
          v-if="taskForm.cloudAccountType === 'CLOUD115' && taskForm.syncDirection !== 'UPLOAD_ONLY'"
          v-show="activeTab === 'cloud115'"
          class="space-y-4"
        >
          <div class="rounded-md bg-gray-50 p-4 space-y-4">
            <div class="g-form-section-title">115 分类轮换同步</div>
            <p class="text-xs text-gray-500 leading-relaxed">启用后，系统会自动同步指定分类的最新文件，并删除本地超出保留范围的旧文件，始终保持总量一致。</p>

            <div>
              <label class="g-label">启用分类轮换</label>
              <div class="flex items-center gap-2">
                <GSwitch v-model="taskForm.categoryFilterEnabled" />
                <span class="text-sm text-gray-600">{{ taskForm.categoryFilterEnabled ? '启用' : '关闭' }}</span>
              </div>
              <p class="mt-1 text-xs text-gray-400">仅支持递归下载模式，文件夹打包模式会自动降级</p>
            </div>

            <template v-if="taskForm.categoryFilterEnabled">
              <div class="g-form-grid">
                <div>
                  <label class="g-label">文件分类</label>
                  <GSelect
                    v-model="taskForm.categoryCode"
                    :options="[
                      { label: '文档', value: '1' },
                      { label: '图片', value: '2' },
                      { label: '音乐', value: '3' },
                      { label: '视频', value: '4' },
                      { label: '压缩包', value: '5' },
                      { label: '应用', value: '6' },
                      { label: '书籍', value: '7' }
                    ]"
                  />
                </div>

                <div>
                  <label class="g-label">限制类型</label>
                  <div class="flex rounded-md bg-gray-100 p-0.5 gap-0.5">
                    <button
                      type="button"
                      class="flex-1 h-8 px-2 text-[13px] font-medium rounded transition-colors cursor-pointer"
                      :class="taskForm.categoryFilterType === 'COUNT' ? 'bg-white text-gray-900 shadow-border' : 'text-gray-500 hover:text-gray-900'"
                      @click="taskForm.categoryFilterType = 'COUNT'"
                    >按数量</button>
                    <button
                      type="button"
                      class="flex-1 h-8 px-2 text-[13px] font-medium rounded transition-colors cursor-pointer"
                      :class="taskForm.categoryFilterType === 'SIZE' ? 'bg-white text-gray-900 shadow-border' : 'text-gray-500 hover:text-gray-900'"
                      @click="taskForm.categoryFilterType = 'SIZE'"
                    >按容量</button>
                  </div>
                </div>

                <div>
                  <label class="g-label">{{ taskForm.categoryFilterType === 'COUNT' ? '保留数量' : '保留容量' }}</label>
                  <GInputNumber v-model="taskForm.categoryLimitValue" :min="1" />
                  <p class="mt-1 text-xs text-gray-400">{{ taskForm.categoryFilterType === 'COUNT' ? '个' : 'GB' }}</p>
                </div>

                <div>
                  <label class="g-label">排序字段</label>
                  <GSelect
                    v-model="taskForm.categorySortField"
                    :options="[
                      { label: '更新时间', value: 'user_utime' },
                      { label: '文件名', value: 'file_name' },
                      { label: '文件大小', value: 'file_size' }
                    ]"
                  />
                </div>

                <div>
                  <label class="g-label">排序方向</label>
                  <div class="flex rounded-md bg-gray-100 p-0.5 gap-0.5">
                    <button
                      type="button"
                      class="flex-1 h-8 px-2 text-[13px] font-medium rounded transition-colors cursor-pointer"
                      :class="!taskForm.categorySortAsc ? 'bg-white text-gray-900 shadow-border' : 'text-gray-500 hover:text-gray-900'"
                      @click="taskForm.categorySortAsc = false"
                    >降序（最新/最大在前）</button>
                    <button
                      type="button"
                      class="flex-1 h-8 px-2 text-[13px] font-medium rounded transition-colors cursor-pointer"
                      :class="taskForm.categorySortAsc ? 'bg-white text-gray-900 shadow-border' : 'text-gray-500 hover:text-gray-900'"
                      @click="taskForm.categorySortAsc = true"
                    >升序（最旧/最小在前）</button>
                  </div>
                </div>
              </div>

              <GAlert type="warning">
                双向同步模式下启用分类轮换时，本地独有的文件将<strong>不会上传</strong>到云端，系统会以云端文件列表为准进行同步。
              </GAlert>

              <div>
                <label class="g-label">SHA1 校验</label>
                <div class="flex items-center gap-2">
                  <GSwitch v-model="taskForm.hashCompareEnabled" />
                  <span class="text-sm text-gray-600">{{ taskForm.hashCompareEnabled ? '启用' : '关闭' }}</span>
                </div>
                <p class="mt-1 text-xs text-gray-400">默认按文件名和大小跳过已存在文件，启用后再比对 SHA1</p>
              </div>
            </template>
          </div>
        </div>

        <!-- 4. 高级设置 -->
        <div v-show="activeTab === 'advanced'" class="space-y-4">

          <div class="rounded-md bg-gray-50 p-4 space-y-2">
            <div class="g-form-section-title">冲突处理</div>
            <div>
              <label class="g-label">冲突策略</label>
              <div class="flex rounded-md bg-gray-100 p-0.5 gap-0.5">
                <button
                  type="button"
                  class="flex-1 h-8 px-2 text-[13px] font-medium rounded transition-colors cursor-pointer"
                  :class="taskForm.conflictStrategy === 'AUTO_RENAME' ? 'bg-white text-gray-900 shadow-border' : 'text-gray-500 hover:text-gray-900'"
                  @click="taskForm.conflictStrategy = 'AUTO_RENAME'"
                >自动重命名</button>
                <button
                  type="button"
                  class="flex-1 h-8 px-2 text-[13px] font-medium rounded transition-colors cursor-pointer"
                  :class="taskForm.conflictStrategy === 'OVERWRITE_CLOUD' ? 'bg-white text-gray-900 shadow-border' : 'text-gray-500 hover:text-gray-900'"
                  @click="taskForm.conflictStrategy = 'OVERWRITE_CLOUD'"
                >覆盖远程</button>
                <button
                  type="button"
                  class="flex-1 h-8 px-2 text-[13px] font-medium rounded transition-colors cursor-pointer"
                  :class="taskForm.conflictStrategy === 'KEEP_CLOUD' ? 'bg-white text-gray-900 shadow-border' : 'text-gray-500 hover:text-gray-900'"
                  @click="taskForm.conflictStrategy = 'KEEP_CLOUD'"
                >保留远程</button>
              </div>
            </div>
            <p class="text-xs text-gray-500 leading-relaxed pb-2">{{ getConflictStrategyDesc(taskForm.conflictStrategy) }}</p>
          </div>

          <div class="rounded-md bg-gray-50 p-4 space-y-4">
            <div class="g-form-section-title">传输设置</div>

            <div v-if="taskForm.syncDirection !== 'DOWNLOAD_ONLY'" class="g-form-grid">
              <div>
                <label class="g-label">上传速度限制</label>
                <GInputNumber v-model="taskForm.uploadSpeedLimit" :min="0" :max="102400" />
                <p class="mt-1 text-xs text-gray-400">KB/s，限制单个文件的上传速度</p>
              </div>
              <div>
                <label class="g-label">实时同步</label>
                <div class="flex items-center gap-2">
                  <GSwitch v-model="taskForm.realTimeSync" />
                  <span class="text-sm text-gray-600">{{ taskForm.realTimeSync ? '启用' : '关闭' }}</span>
                </div>
                <p class="mt-1 text-xs text-gray-400">监控本地文件变化，立即同步到云端</p>
              </div>
            </div>

            <div v-if="taskForm.syncDirection !== 'UPLOAD_ONLY'">
              <div class="flex gap-4">
                <div class="flex-1 min-w-0">
                  <label class="g-label">下载方式</label>
                  <div class="flex rounded-md bg-gray-100 p-0.5 gap-0.5">
                    <button
                      type="button"
                      class="flex-1 h-8 px-2 text-[13px] font-medium rounded transition-colors cursor-pointer"
                      :class="taskForm.downloadMode === 'FOLDER_PACK' ? 'bg-white text-gray-900 shadow-border' : 'text-gray-500 hover:text-gray-900'"
                      @click="taskForm.downloadMode = 'FOLDER_PACK'"
                    >文件夹打包</button>
                    <button
                      type="button"
                      class="flex-1 h-8 px-2 text-[13px] font-medium rounded transition-colors cursor-pointer"
                      :class="taskForm.downloadMode === 'RECURSIVE_FILES' ? 'bg-white text-gray-900 shadow-border' : 'text-gray-500 hover:text-gray-900'"
                      @click="taskForm.downloadMode = 'RECURSIVE_FILES'"
                    >递归下载</button>
                  </div>
                </div>
                <div v-if="taskForm.downloadMode === 'RECURSIVE_FILES'" class="w-[140px] shrink-0">
                  <label class="g-label">下载线程数</label>
                  <GInputNumber v-model="taskForm.downloadThreads" :min="1" :max="10" />
                  <p class="mt-1 text-xs text-gray-400">建议 1-5</p>
                </div>
              </div>
              <p class="mt-2 text-xs text-gray-500 leading-relaxed">{{ taskForm.downloadMode === 'FOLDER_PACK' ? '速度快，但不支持增量同步' : '支持跳过本地已存在文件，实现增量同步' }}</p>
            </div>
          </div>

          <div class="rounded-md bg-gray-50 p-4">
            <div class="g-form-section-title">删除同步</div>
            <div class="g-form-grid">
              <div>
                <label class="g-label">删除同步</label>
                <div class="flex items-center gap-2">
                  <GSwitch v-model="taskForm.deleteSyncEnabled" />
                  <span class="text-sm text-gray-600">{{ taskForm.deleteSyncEnabled ? '启用' : '关闭' }}</span>
                </div>
                <p class="mt-1 text-xs text-gray-400">本地删除的文件会同步删除云端</p>
              </div>
              <div v-if="taskForm.deleteSyncEnabled">
                <label class="g-label">保留云端版本</label>
                <div class="flex items-center gap-2">
                  <GSwitch v-model="taskForm.keepCloudOnLocalDelete" />
                  <span class="text-sm text-gray-600">{{ taskForm.keepCloudOnLocalDelete ? '保留' : '删除' }}</span>
                </div>
                <p class="mt-1 text-xs text-gray-400">本地删除时是否保留云端文件</p>
              </div>
            </div>
          </div>
        </div>
      </GTabs>
    </TaskEditorDialog>

    <!-- 资源选择对话框 -->
    <GDialog v-model="resourceSelectorVisible" :title="resourceSelectorTitle" width="760px">
      <div class="space-y-4">
        <GAlert type="info">根目录：{{ resourceSelectorRoot || '未设置' }}</GAlert>

        <div class="flex items-center justify-between gap-3 flex-wrap">
          <div class="flex items-center gap-2">
            <GSwitch v-model="includeChildrenByDefault" />
            <span class="text-sm text-gray-600">{{ includeChildrenByDefault ? '勾选文件夹默认包含子项' : '勾选文件夹不联动' }}</span>
          </div>
          <div class="flex items-center gap-2">
            <GButton size="small" @click="selectAllResources">全选</GButton>
            <GButton size="small" @click="invertLoadedResources">反选</GButton>
            <GButton size="small" @click="clearResourceSelection">清除选择</GButton>
          </div>
        </div>

        <div class="relative rounded-md bg-white shadow-border-light min-h-[300px] max-h-[400px] overflow-y-auto p-1">
          <div
            v-for="node in resourceTreeView"
            :key="node.key"
            class="flex items-center gap-1.5 py-1 pr-2 rounded hover:bg-gray-50"
            :style="{ paddingLeft: (node.depth * 18 + 4) + 'px' }"
            @click="!node.data.leaf && toggleResourceExpand(node)"
          >
            <span class="w-4 h-4 shrink-0 flex items-center justify-center text-gray-400">
              <LucideIcon v-if="node.loading" name="Loader2" :size="14" class="animate-spin" />
              <LucideIcon v-else-if="!node.data.leaf" :name="node.expanded ? 'ChevronDown' : 'ChevronRight'" :size="14" />
            </span>
            <span @click.stop>
              <GCheckbox
                :model-value="node.checked"
                :indeterminate="node.half"
                @update:model-value="toggleResourceCheck(node)"
              />
            </span>
            <LucideIcon v-if="node.data.isDir" name="FolderOpen" :size="16" class="text-warning shrink-0" />
            <LucideIcon v-else name="File" :size="16" class="text-gray-400 shrink-0" />
            <span class="text-sm text-gray-900 truncate" :title="node.data.label">{{ node.data.label }}</span>
            <span v-if="!node.data.isDir && node.data.size != null" class="ml-auto text-xs text-gray-400 font-mono shrink-0">{{ formatFileSize(node.data.size) }}</span>
          </div>
          <div v-if="loadingResourceTree" class="absolute inset-0 z-10 flex items-center justify-center bg-white/70">
            <GSpin text="加载中..." />
          </div>
        </div>

        <div class="text-sm text-gray-500">
          <span v-if="selectionStatsLoading">统计中…</span>
          <span v-else>已选文件：<strong class="font-semibold text-gray-900">{{ selectionStats.fileCount }}</strong>，总大小：<strong class="font-semibold text-gray-900">{{ formatFileSize(selectionStats.totalBytes) }}</strong></span>
        </div>
      </div>
      <template #footer>
        <GButton @click="resourceSelectorVisible = false">取消</GButton>
        <GButton type="primary" @click="confirmResourceSelection">确定</GButton>
      </template>
    </GDialog>

    <!-- 文件选择对话框 -->
    <GDialog v-model="fileSelectorVisible" title="选择云端文件" width="760px">
      <div class="space-y-4">
        <GAlert type="info">当前目录: {{ taskForm.cloudPath || '未设置' }}</GAlert>
        <div class="relative min-h-[300px]">
          <div v-if="availableFiles.length === 0" class="text-center py-[60px] text-sm text-gray-400">
            该目录下没有文件
          </div>
          <div v-else class="flex flex-col">
            <label v-for="file in availableFiles" :key="file.fid" class="flex items-center gap-2 py-2 cursor-pointer">
              <input
                type="checkbox"
                class="accent-link"
                :checked="selectedFilesTemp.includes(file.fn)"
                @change="$event.target.checked ? selectedFilesTemp.push(file.fn) : selectedFilesTemp.splice(selectedFilesTemp.indexOf(file.fn), 1)"
              />
              <span class="flex-1 text-sm text-gray-900">{{ file.fn }}</span>
              <span class="text-xs text-gray-400">{{ formatFileSize(file.fs) }}</span>
            </label>
          </div>
          <div v-if="loadingFiles" class="absolute inset-0 z-10 flex items-center justify-center bg-white/70">
            <GSpin text="加载中..." />
          </div>
        </div>
        <div v-if="availableFiles.length > 0" class="flex items-center gap-2 pt-3 shadow-[0_-1px_0_0_rgba(0,0,0,0.08)]">
          <GButton size="small" @click="selectedFilesTemp = availableFiles.map(f => f.fn)">全选</GButton>
          <GButton size="small" @click="selectedFilesTemp = []">清空</GButton>
          <span class="ml-2 text-sm text-gray-500">已选择 {{ selectedFilesTemp.length }} / {{ availableFiles.length }}</span>
        </div>
      </div>
      <template #footer>
        <GButton @click="fileSelectorVisible = false">取消</GButton>
        <GButton type="primary" @click="confirmFileSelection">确定 ({{ selectedFilesTemp.length }})</GButton>
      </template>
    </GDialog>

    <!-- 同步预览对话框 -->
    <GDialog v-model="previewDialogVisible" title="同步预览" width="760px">
      <div class="relative space-y-4">
        <div v-if="previewData" class="grid grid-cols-2 md:grid-cols-4 gap-4">
          <div class="rounded-md bg-gray-50 p-4 text-center">
            <div class="text-2xl font-semibold text-success-text">{{ previewData.stats?.uploadCount || 0 }}</div>
            <div class="text-xs text-gray-500 mt-1">待上传</div>
            <div class="text-xs text-gray-400 mt-0.5" v-if="previewData.stats?.uploadBytes">{{ formatFileSize(previewData.stats.uploadBytes) }}</div>
          </div>
          <div class="rounded-md bg-gray-50 p-4 text-center">
            <div class="text-2xl font-semibold text-link">{{ previewData.stats?.downloadCount || 0 }}</div>
            <div class="text-xs text-gray-500 mt-1">待下载</div>
            <div class="text-xs text-gray-400 mt-0.5" v-if="previewData.stats?.downloadBytes">{{ formatFileSize(previewData.stats.downloadBytes) }}</div>
          </div>
          <div class="rounded-md bg-gray-50 p-4 text-center">
            <div class="text-2xl font-semibold text-danger-text">{{ previewData.stats?.deleteCount || 0 }}</div>
            <div class="text-xs text-gray-500 mt-1">待删除</div>
            <div class="text-xs text-gray-400 mt-0.5" v-if="previewData.stats?.deleteBytes">{{ formatFileSize(previewData.stats.deleteBytes) }}</div>
          </div>
          <div class="rounded-md bg-gray-50 p-4 text-center">
            <div class="text-2xl font-semibold text-gray-500">{{ previewData.stats?.skipCount || 0 }}</div>
            <div class="text-xs text-gray-500 mt-1">跳过</div>
          </div>
        </div>

        <GTabs
          v-if="previewData"
          v-model="previewTab"
          :tabs="[
            { label: `待上传 (${previewData.toUpload?.length || 0})`, name: 'upload' },
            { label: `待下载 (${previewData.toDownload?.length || 0})`, name: 'download' },
            { label: `待删除 (${previewData.toDelete?.length || 0})`, name: 'delete' },
            { label: `跳过 (${previewData.toSkip?.length || 0})`, name: 'skip' }
          ]"
        >
          <div v-show="previewTab === 'upload'" class="max-h-[300px] overflow-y-auto">
            <GTable
              :data="previewData.toUpload || []"
              :columns="[
                { key: 'fileName', label: '文件名', slot: 'fileName' },
                { key: 'filePath', label: '路径', slot: 'filePath' },
                { key: 'fileSize', label: '大小', width: '100px', slot: 'fileSize' }
              ]"
            >
              <template #cell-fileName="{ row }"><span class="block max-w-[220px] truncate" :title="row.fileName">{{ row.fileName }}</span></template>
              <template #cell-filePath="{ row }"><span class="block max-w-[280px] truncate" :title="row.filePath">{{ row.filePath }}</span></template>
              <template #cell-fileSize="{ row }">{{ formatFileSize(row.fileSize) }}</template>
            </GTable>
          </div>
          <div v-show="previewTab === 'download'" class="max-h-[300px] overflow-y-auto">
            <GTable
              :data="previewData.toDownload || []"
              :columns="[
                { key: 'fileName', label: '文件名', slot: 'fileName' },
                { key: 'filePath', label: '路径', slot: 'filePath' },
                { key: 'fileSize', label: '大小', width: '100px', slot: 'fileSize' }
              ]"
            >
              <template #cell-fileName="{ row }"><span class="block max-w-[220px] truncate" :title="row.fileName">{{ row.fileName }}</span></template>
              <template #cell-filePath="{ row }"><span class="block max-w-[280px] truncate" :title="row.filePath">{{ row.filePath }}</span></template>
              <template #cell-fileSize="{ row }">{{ formatFileSize(row.fileSize) }}</template>
            </GTable>
          </div>
          <div v-show="previewTab === 'delete'" class="max-h-[300px] overflow-y-auto">
            <GTable
              :data="previewData.toDelete || []"
              :columns="[
                { key: 'fileName', label: '文件名', slot: 'fileName' },
                { key: 'filePath', label: '路径', slot: 'filePath' }
              ]"
            >
              <template #cell-fileName="{ row }"><span class="block max-w-[220px] truncate" :title="row.fileName">{{ row.fileName }}</span></template>
              <template #cell-filePath="{ row }"><span class="block max-w-[280px] truncate" :title="row.filePath">{{ row.filePath }}</span></template>
            </GTable>
          </div>
          <div v-show="previewTab === 'skip'" class="max-h-[300px] overflow-y-auto">
            <GTable
              :data="previewData.toSkip || []"
              :columns="[
                { key: 'fileName', label: '文件名', slot: 'fileName' },
                { key: 'filePath', label: '路径', slot: 'filePath' },
                { key: 'reason', label: '原因' }
              ]"
            >
              <template #cell-fileName="{ row }"><span class="block max-w-[220px] truncate" :title="row.fileName">{{ row.fileName }}</span></template>
              <template #cell-filePath="{ row }"><span class="block max-w-[280px] truncate" :title="row.filePath">{{ row.filePath }}</span></template>
            </GTable>
          </div>
        </GTabs>

        <div v-if="previewLoading" class="absolute inset-0 z-10 flex items-center justify-center bg-white/70">
          <GSpin text="加载中..." />
        </div>
      </div>
    </GDialog>

    <!-- 任务黑名单对话框 -->
    <GDialog v-model="taskBlacklistDialogVisible" title="任务黑名单" width="760px">
      <div class="space-y-4">
        <div class="flex items-center gap-2">
          <div class="w-[300px]">
            <GInput
              v-model="taskBlacklistKeyword"
              placeholder="搜索文件名、番号..."
              clearable
              @enter="fetchTaskBlacklist"
            />
          </div>
          <GButton icon="Search" @click="fetchTaskBlacklist" />
        </div>
        <div class="max-h-[400px] overflow-y-auto">
          <GTable
            :data="taskBlacklistData"
            :columns="[
              { key: 'fileName', label: '文件名', slot: 'fileName' },
              { key: 'baseCode', label: '番号', width: '120px', slot: 'baseCode' },
              { key: 'reason', label: '原因' },
              { key: 'createdAt', label: '添加时间', width: '160px', slot: 'createdAt' },
              { key: 'ops', label: '操作', width: '70px', align: 'center', slot: 'ops' }
            ]"
            row-key="id"
            :loading="taskBlacklistLoading"
          >
            <template #cell-fileName="{ row }">
              <div class="flex items-center gap-1.5">
                <LucideIcon name="File" :size="16" class="text-gray-400 shrink-0" />
                <span class="truncate" :title="row.fileName">{{ row.fileName }}</span>
              </div>
            </template>
            <template #cell-baseCode="{ row }">
              <GTag v-if="row.baseCode" type="info">{{ row.baseCode }}</GTag>
            </template>
            <template #cell-createdAt="{ row }">{{ formatDate(row.createdAt) }}</template>
            <template #cell-ops="{ row }">
              <button
                type="button"
                class="inline-flex items-center justify-center w-7 h-7 rounded-pill text-gray-400 hover:text-danger-text hover:bg-danger-light transition-colors cursor-pointer"
                @click="removeFromTaskBlacklist(row.id)"
              >
                <LucideIcon name="X" :size="14" />
              </button>
            </template>
          </GTable>
        </div>
      </div>
    </GDialog>

    <!-- 调度状态抽屉 -->
    <GDrawer v-model="schedulerDrawerVisible" title="调度状态" size="720px">
      <GAlert v-if="schedulerStatus?.quartz?.error" type="error" class="mb-4">{{ schedulerStatus.quartz.error }}</GAlert>

      <div v-if="schedulerStatus?.quartz" class="rounded-md shadow-border-light p-4 mb-3">
        <dl class="grid grid-cols-2 gap-x-6 gap-y-3">
          <div>
            <dt class="text-xs text-gray-500">调度器名称</dt>
            <dd class="text-sm text-gray-900 mt-0.5 break-all">{{ schedulerStatus.quartz.schedulerName }}</dd>
          </div>
          <div>
            <dt class="text-xs text-gray-500">实例ID</dt>
            <dd class="text-sm text-gray-900 mt-0.5 break-all">{{ schedulerStatus.quartz.schedulerInstanceId }}</dd>
          </div>
          <div>
            <dt class="text-xs text-gray-500">已启动</dt>
            <dd class="text-sm text-gray-900 mt-0.5">{{ schedulerStatus.quartz.started ? '是' : '否' }}</dd>
          </div>
          <div>
            <dt class="text-xs text-gray-500">待机模式</dt>
            <dd class="text-sm text-gray-900 mt-0.5">{{ schedulerStatus.quartz.standbyMode ? '是' : '否' }}</dd>
          </div>
        </dl>
      </div>

      <div v-if="schedulerStatus?.counts" class="rounded-md shadow-border-light p-4 mb-3">
        <dl class="grid grid-cols-3 gap-x-6 gap-y-3">
          <div>
            <dt class="text-xs text-gray-500">同步 启用/已调度</dt>
            <dd class="text-sm text-gray-900 mt-0.5">{{ schedulerStatus.counts.syncEnabled }}/{{ schedulerStatus.counts.syncScheduled }}</dd>
          </div>
          <div>
            <dt class="text-xs text-gray-500">STRM(视频) 启用/已调度</dt>
            <dd class="text-sm text-gray-900 mt-0.5">{{ schedulerStatus.counts.videoStrmEnabled }}/{{ schedulerStatus.counts.videoStrmScheduled }}</dd>
          </div>
          <div>
            <dt class="text-xs text-gray-500">排重 启用/已调度</dt>
            <dd class="text-sm text-gray-900 mt-0.5">{{ schedulerStatus.counts.duplicateEnabled }}/{{ schedulerStatus.counts.duplicateScheduled }}</dd>
          </div>
        </dl>
      </div>

      <GTable
        :data="schedulerStatus?.triggers || []"
        :columns="[
          { key: 'jobGroup', label: '任务组', width: '140px' },
          { key: 'jobKey', label: '任务', width: '180px' },
          { key: 'triggerGroup', label: '触发器组', width: '140px' },
          { key: 'triggerKey', label: '触发器', width: '180px' },
          { key: 'state', label: '状态', width: '100px', slot: 'state' },
          { key: 'nextFireTime', label: '下次执行', width: '190px' },
          { key: 'previousFireTime', label: '上次执行', width: '190px' },
          { key: 'cron', label: 'Cron表达式' }
        ]"
        :loading="schedulerLoading"
      >
        <template #cell-state="{ row }">
          <GTag :type="getTriggerStateType(row.state)">{{ getTriggerStateLabel(row.state) }}</GTag>
        </template>
      </GTable>
    </GDrawer>

    <!-- 模板管理对话框 -->
    <GDialog v-model="templateManagerVisible" title="同步模板管理" width="760px">
      <div class="space-y-4">
        <div class="flex items-center gap-2">
          <div class="w-[300px]">
            <GInput
              v-model="templateSearchKeyword"
              placeholder="搜索模板名称..."
              clearable
              @enter="fetchTemplates"
            />
          </div>
          <GButton icon="Search" @click="fetchTemplates" />
        </div>

        <GTable
          :data="templateList"
          :columns="[
            { key: 'name', label: '模板名称', slot: 'name' },
            { key: 'description', label: '描述', slot: 'description' },
            { key: 'variables', label: '变量', slot: 'variables' },
            { key: 'createdAt', label: '创建时间', width: '170px', slot: 'createdAt' },
            { key: 'ops', label: '操作', width: '200px', slot: 'ops' }
          ]"
          row-key="id"
          :loading="templateLoading"
        >
          <template #cell-name="{ row }"><span class="block max-w-[200px] truncate" :title="row.name">{{ row.name }}</span></template>
          <template #cell-description="{ row }"><span class="block max-w-[240px] truncate" :title="row.description">{{ row.description }}</span></template>
          <template #cell-variables="{ row }">
            <GTag v-for="v in row.variables" :key="v" type="info" class="mr-1">{{ v }}</GTag>
          </template>
          <template #cell-createdAt="{ row }">{{ formatDate(row.createdAt) }}</template>
          <template #cell-ops="{ row }">
            <div class="flex items-center gap-1.5">
              <GButton size="small" icon="Plus" @click="createTaskFromTemplate(row)">创建任务</GButton>
              <button
                type="button"
                class="inline-flex items-center justify-center w-7 h-7 rounded text-danger-text hover:bg-danger-light transition-colors cursor-pointer"
                @click="deleteTemplateConfirm(row)"
              >
                <LucideIcon name="Trash2" :size="14" />
              </button>
            </div>
          </template>
        </GTable>
      </div>
    </GDialog>

    <!-- 从模板创建任务对话框 -->
    <GDialog v-model="createFromTemplateVisible" title="从模板创建任务" width="600px">
      <div class="space-y-4">
        <div>
          <label class="g-label">选择模板 <span class="text-danger-text">*</span></label>
          <GSelect
            v-model="selectedTemplateId"
            :options="templateList.map(t => ({ label: t.name, value: t.id }))"
            @change="onTemplateSelect"
          />
        </div>

        <div v-if="selectedTemplate?.variables?.length > 0" class="space-y-3">
          <h4 class="text-sm font-semibold text-gray-900">模板变量</h4>
          <div v-for="v in selectedTemplate.variables" :key="v">
            <label class="g-label">{{ v }}</label>
            <GInput v-model="templateVariables[v]" :placeholder="`请输入 ${v}`" />
          </div>
        </div>
      </div>
      <template #footer>
        <GButton @click="createFromTemplateVisible = false">取消</GButton>
        <GButton type="primary" @click="submitCreateFromTemplate" :loading="creatingFromTemplate">
          创建任务
        </GButton>
      </template>
    </GDialog>

    <!-- 导入配置对话框 -->
    <GDialog v-model="importDialogVisible" title="导入同步任务配置" width="480px">
      <div>
        <div
          class="flex flex-col items-center justify-center rounded-md border border-dashed px-4 py-8 cursor-pointer transition-colors"
          :class="importDragOver ? 'border-link bg-info-light' : 'border-gray-200 hover:border-gray-400'"
          @click="importInputRef?.click()"
          @dragover.prevent="importDragOver = true"
          @dragleave.prevent="importDragOver = false"
          @drop.prevent="importDragOver = false; onImportFileSelected($event.dataTransfer?.files?.[0])"
        >
          <LucideIcon name="UploadCloud" :size="24" class="text-gray-400" />
          <p class="mt-2 text-sm text-gray-600">拖拽配置文件到这里，或点击选择</p>
          <p class="mt-1 text-xs text-gray-400">支持导入单个任务或批量任务的 JSON 配置文件</p>
        </div>
        <input
          ref="importInputRef"
          type="file"
          accept=".json"
          class="hidden"
          @change="onImportFileSelected($event.target.files?.[0]); $event.target.value = ''"
        />
        <div v-if="importFile" class="mt-3 flex items-center gap-2 rounded-md shadow-border-light px-3 py-2 text-sm text-gray-900">
          <LucideIcon name="File" :size="14" class="text-gray-400 shrink-0" />
          <span class="flex-1 truncate" :title="importFile.name">{{ importFile.name }}</span>
          <button
            type="button"
            class="shrink-0 flex items-center justify-center w-5 h-5 rounded text-gray-400 hover:text-gray-900 hover:bg-gray-50 transition-colors cursor-pointer"
            aria-label="移除导入文件"
            @click="onImportFileRemoved"
          >
            <LucideIcon name="X" :size="12" />
          </button>
        </div>
      </div>
      <template #footer>
        <GButton @click="importDialogVisible = false">取消</GButton>
        <GButton type="primary" @click="submitImport" :loading="importing" :disabled="!importFile">
          导入
        </GButton>
      </template>
    </GDialog>
  </div>
</template>

<script setup>
import { ref, reactive, computed, watch, onMounted, onUnmounted, nextTick } from 'vue'
import { toast } from '@/utils/toast'
import { confirmDialog } from '@/utils/confirm'
import { GButton, GInput, GSelect, GInputNumber, GSwitch, GCheckbox, GSlider, GDialog, GDrawer, GTag, GProgress, GAlert, GSpin, GTabs, GTable, GDropdown, GEmpty } from '@/components/ui'
import LucideIcon from '@/components/LucideIcon'
import CloudAccountSelect from '@/components/common/AccountSelector/CloudAccountSelect.vue'
import CloudPathSelector from '@/components/common/PathSelector/CloudPathSelector.vue'
import LocalPathSelector from '@/components/common/LocalPathSelector/LocalPathSelector.vue'
import TaskEditorDialog from '@/components/common/TaskEditorDialog.vue'
import { useTaskCreation } from '@/composables/useTaskCreation'
import { syncApi } from '@/api/sync'
import { schedulerApi } from '@/api/scheduler'
import { formatDate } from '@/utils/format'
import { useIsMobile } from '@/composables/useIsMobile'
import { cacheApi } from '@/api/cache'
import { fileApi } from '@/api/files'
import { objectStorageApi } from '@/api/objectStorage'
import { baiduPanFileApi } from '@/api/baiduPan'
import { useCloudAccountCacheStore } from '@/stores/cloudAccountCache'
import { isDesktopClient } from '@/utils/desktopRuntime'
import { isWindowsPath, stripWindowsVerbatimPrefix } from '@/utils/path'
import { usePageRefresh } from '@/composables/usePageRefresh'

const cloudAccountCache = useCloudAccountCacheStore()
const desktopClient = isDesktopClient()

const tasks = ref([])
// 「选择云端文件」弹窗的本地状态：打开时列目录、勾选后再写回 form.specificFiles。
const fileSelectorVisible = ref(false)
const loadingFiles = ref(false)
const availableFiles = ref([])
const selectedFilesTemp = ref([])
// 云账号列表直接从 store 读取（带缓存）
const cloud115AccountsForList = computed(() => cloudAccountCache.cloud115Accounts)
const baiduAccountsForList = computed(() => cloudAccountCache.baiduAccounts)
const objectStorageAccountsForList = computed(() => cloudAccountCache.ossAccounts)
const dialogVisible = ref(false)
const isEdit = ref(false)
const submitting = ref(false)
const formRef = ref(null)
const activeTab = ref('basic')
const customExtensionsStr = ref('')
const excludeCustomExtensionsStr = ref('')
const activeCategory = ref('video')
const fileTypeTreeRef = ref(null)

const schedulerDrawerVisible = ref(false)
const schedulerLoading = ref(false)
const schedulerStatus = ref(null)

// 并发控制
const concurrencyStatus = ref(null)
const concurrencyConfig = ref({ maxConcurrentTasks: 5 })

const getTriggerStateLabel = (state) => {
  const map = {
    'NONE': '无',
    'NORMAL': '正常',
    'PAUSED': '暂停',
    'COMPLETE': '完成',
    'ERROR': '错误',
    'BLOCKED': '阻塞'
  }
  return map[state] || state
}

const getTriggerStateType = (state) => {
  const map = {
    'NORMAL': 'success',
    'PAUSED': 'warning',
    'ERROR': 'danger',
    'BLOCKED': 'danger',
    'COMPLETE': 'info'
  }
  return map[state] || ''
}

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

const conflictStrategyOptions = [
  { value: 'AUTO_RENAME', label: '自动重命名（默认）', desc: '本地重命名为“冲突副本 YYYY-MM-DD”，并下载远程最新版，保留两份文件。' },
  { value: 'OVERWRITE_CLOUD', label: '覆盖远程', desc: '忽略远程变更，强制上传本地版本覆盖远程，并更新ETag记录。' },
  { value: 'KEEP_CLOUD', label: '保留远程', desc: '放弃本地修改，下载远程最新版覆盖本地，并更新ETag记录。' }
]

const getConflictStrategyDesc = (value) => {
  const found = conflictStrategyOptions.find(o => o.value === value)
  return found ? found.desc : ''
}

// 进度相关
const runningProgress = ref(null)
const showFileOverview = ref(false)
let progressPollingTimer = null
let progressPollingTaskId = null
const terminalProgressStatuses = new Set(['COMPLETED', 'ERROR', 'FAILED', 'CANCELLED'])

const clearRunningProgress = (taskId = null) => {
  if (taskId === null || runningProgress.value?.taskId === taskId) {
    runningProgress.value = null
    showFileOverview.value = false
  }
}

// 风控状态
const rateLimitStatus = ref(null)
let rateLimitPollingTimer = null

// 115账号异常
const cloud115IssueStatus = ref({ blocked: false, captchaUrl: '' })
const cloud115Blocked = computed(() => !!cloud115IssueStatus.value?.blocked)
let cloud115IssuePollTimer = null



const taskForm = reactive({
  id: null,
  taskName: '',
  localPath: '',
  cloudDirectories: [],
  cloudAccountType: 'CLOUD115',
  cloudAccountId: '',
  syncDirection: 'BIDIRECTIONAL',
  syncFrequency: 'DAILY',
  cronExpression: '',
  deleteSyncEnabled: true,
  keepCloudOnLocalDelete: false,
  enabled: true,
  filterMode: 'exclude',
  fileTypeFilter: [],
  excludeFileTypeFilter: [],
  downloadThreads: 3,
  downloadMode: 'RECURSIVE_FILES',
  realTimeSync: false,
  executionMode: desktopClient ? 'CLIENT' : 'SERVER',
  conflictStrategy: 'AUTO_RENAME',
  hashCompareEnabled: false,
  maxFileSize: null,
  uploadSpeedLimit: null,
  specificFiles: [],
  categoryFilterEnabled: false,
  categoryCode: '4',
  categoryFilterType: 'COUNT',
  categoryLimitValue: 20,
  categorySortField: 'user_utime',
  categorySortAsc: false
})

const selectedCloudAccountIdParam = computed(() => {
  if (!taskForm.cloudAccountId) return null
  const n = Number(taskForm.cloudAccountId)
  return Number.isFinite(n) ? n : null
})

const isObjectStorageSelected = computed(() => taskForm.cloudAccountType === 'OBJECT_STORAGE')

// 账号类型变化时重置账号选择
watch(() => taskForm.cloudAccountType, () => {
  taskForm.cloudAccountId = ''
})

// 资源选择器状态
const resourceSelectorVisible = ref(false)
const resourceSelectorMode = ref('LOCAL')
const resourceSelectorRoot = ref('')
const includeChildrenByDefault = ref(true)
const loadingResourceTree = ref(false)
const resourceTreeRef = ref(null)
const resourceTreeData = ref([])
const resourceTreeProps = { label: 'label', children: 'children', isLeaf: 'leaf' }
const selectorPreselectedRules = ref(new Set())
const selectorWholeDirectory = ref(false)
const selectionStats = ref({ totalBytes: 0, fileCount: 0 })
const selectionStatsLoading = ref(false)
let selectionStatsTimer = null

const resourceSelectorTitle = computed(() => resourceSelectorMode.value === 'LOCAL' ? '选择本地内容' : '选择云端内容')

const canOpenResourceSelector = computed(() => {
  if (taskForm.syncDirection === 'DOWNLOAD_ONLY') return taskForm.cloudDirectories && taskForm.cloudDirectories.length > 0
  return !!taskForm.localPath
})

const getResourceSelectorBtnText = () => {
  if (taskForm.syncDirection === 'DOWNLOAD_ONLY') return '选择云端内容'
  return '选择本地内容'
}

const openResourceSelector = () => {
  if (taskForm.syncDirection === 'DOWNLOAD_ONLY') {
    resourceSelectorMode.value = 'CLOUD'
    resourceSelectorRoot.value = taskForm.cloudDirectories[0] || ''
  } else {
    resourceSelectorMode.value = 'LOCAL'
    resourceSelectorRoot.value = taskForm.localPath
  }

  selectorPreselectedRules.value = new Set(taskForm.specificFiles || [])
  selectorWholeDirectory.value = (taskForm.specificFiles || []).length === 0

  resourceTreeData.value = [
    {
      key: '__root__',
      label: resourceSelectorRoot.value || '未设置',
      isDir: true,
      leaf: false,
      relativePath: '',
      absPath: resourceSelectorMode.value === 'LOCAL' ? resourceSelectorRoot.value : null,
      cloudPath: resourceSelectorMode.value === 'CLOUD' ? resourceSelectorRoot.value : null
    }
  ]

  resourceSelectorVisible.value = true
  nextTick(() => {
    if (resourceTreeRef.value) resourceTreeRef.value.setCheckedKeys([])
    scheduleSelectionStats()
  })
}

const normalizeJoinPath = (base, name) => {
  const b = (base || '').replace(/\\+/g, '/')
  const n = (name || '').replace(/\\+/g, '/')
  if (!b) return n
  if (!n) return b
  return (b.endsWith('/') ? b : b + '/') + (n.startsWith('/') ? n.slice(1) : n)
}

const loadResourceTreeNode = async (node, resolve) => {
  const parent = node?.data
  if (!parent) {
    resolve([])
    return
  }

  try {
    loadingResourceTree.value = true
    let children = []

    if (resourceSelectorMode.value === 'LOCAL') {
      const res = await fileApi.local.list({ path: parent.absPath || resourceSelectorRoot.value })
      if (!res.success) {
        toast.error(res.message || '获取本地内容失败')
        resolve([])
        return
      }
      const list = Array.isArray(res.data) ? res.data : (res.data?.data || [])
      children = list.map(it => {
        const name = it.name
        const isDir = !!it.isDir
        const rel = parent.relativePath ? `${parent.relativePath}/${name}` : name
        return {
          key: rel,
          label: name,
          isDir,
          leaf: !isDir,
          size: isDir ? null : (it.size ?? null),
          relativePath: rel,
          absPath: it.path
        }
      })
    } else {
      const currentCloudPath = parent.cloudPath || resourceSelectorRoot.value
      const res = await syncApi.getFolderFiles(currentCloudPath, selectedCloudAccountIdParam.value)
      if (!res.success) {
        toast.error(res.message || '获取云端内容失败')
        resolve([])
        return
      }
      children = (res.data || []).map(it => {
        const name = it.fn
        const isDir = it.fc !== '1'
        const rel = parent.relativePath ? `${parent.relativePath}/${name}` : name
        const size = isDir ? null : (it.fs ?? null)

        let nextCloudPath = null
        if (selectedCloudAccountIdParam.value === -1 && it.path) {
          nextCloudPath = it.path
        } else if (isObjectStorageSelected.value) {
          nextCloudPath = it.fid
        } else {
          nextCloudPath = normalizeJoinPath(currentCloudPath, name)
        }

        return {
          key: rel,
          label: name,
          isDir,
          leaf: !isDir,
          size,
          relativePath: rel,
          cloudPath: nextCloudPath
        }
      })
    }

    children = (children || []).sort((a, b) => (a.isDir === b.isDir ? a.label.localeCompare(b.label) : (a.isDir ? -1 : 1)))
    resolve(children)
    nextTick(() => applyPreselection(children))
  } catch (e) {
    console.error('加载树节点失败', e)
    resolve([])
  } finally {
    loadingResourceTree.value = false
  }
}

const applyPreselection = (nodes) => {
  if (!resourceTreeRef.value) return
  const rules = selectorPreselectedRules.value || new Set()
  for (const n of nodes || []) {
    const exact = n.relativePath
    const dirRule = n.isDir ? `${n.relativePath}/` : null
    if (rules.has(exact) || (dirRule && rules.has(dirRule))) {
      resourceTreeRef.value.setChecked(n.key, true, false)
    }
  }
}

const compressSelectionRules = (rules) => {
  const normalized = (rules || [])
    .map(r => (r || '').replace(/\\+/g, '/').replace(/^\/+/, ''))
    .filter(Boolean)
  const sorted = normalized.sort((a, b) => a.length - b.length)
  const kept = []
  for (const r of sorted) {
    const covered = kept.some(k => k.endsWith('/') && r.startsWith(k))
    if (!covered) kept.push(r)
  }
  return kept
}

const getCurrentSelectionRules = () => {
  if (selectorWholeDirectory.value) return []
  if (!resourceTreeRef.value) return []
  const nodes = resourceTreeRef.value.getCheckedNodes(false, false) || []
  const rules = []
  for (const n of nodes) {
    if (!n || !n.relativePath) continue
    if (n.isDir) rules.push(`${n.relativePath}/`)
    else rules.push(n.relativePath)
  }
  return compressSelectionRules(rules)
}

const handleResourceTreeCheck = () => {
  selectorWholeDirectory.value = false
  scheduleSelectionStats()
}

const buildSelectionStatsPayload = () => {
  const specificFiles = getCurrentSelectionRules()
  const includeTypes = taskForm.filterMode === 'include' ? (taskForm.fileTypeFilter || []) : []
  const excludeTypes = taskForm.filterMode === 'exclude' ? (taskForm.excludeFileTypeFilter || []) : []
  const includeExt = taskForm.filterMode === 'include' && customExtensionsStr.value
    ? customExtensionsStr.value.split(',').map(s => s.trim()).filter(Boolean)
    : []
  const excludeExt = taskForm.filterMode === 'exclude' && excludeCustomExtensionsStr.value
    ? excludeCustomExtensionsStr.value.split(',').map(s => s.trim()).filter(Boolean)
    : []
  return {
    mode: resourceSelectorMode.value,
    localPath: resourceSelectorMode.value === 'LOCAL' ? resourceSelectorRoot.value : null,
    cloudPath: resourceSelectorMode.value === 'CLOUD' ? resourceSelectorRoot.value : null,
    cloudAccountId: resourceSelectorMode.value === 'CLOUD' ? (selectedCloudAccountIdParam.value ?? null) : null,
    specificFiles,
    fileTypeFilter: includeTypes,
    customExtensions: includeExt,
    excludeFileTypeFilter: excludeTypes,
    excludeCustomExtensions: excludeExt,
    maxFileSize: taskForm.maxFileSize ?? null,
    minFileSize: taskForm.minFileSize ?? null
  }
}

const scheduleSelectionStats = () => {
  if (selectionStatsTimer) clearTimeout(selectionStatsTimer)
  selectionStatsTimer = setTimeout(async () => {
    try {
      selectionStatsLoading.value = true
      const res = await syncApi.getSelectionStats(buildSelectionStatsPayload())
      if (res.success) {
        selectionStats.value = {
          totalBytes: Number(res.data?.totalBytes || 0),
          fileCount: Number(res.data?.fileCount || 0)
        }
      }
    } finally {
      selectionStatsLoading.value = false
    }
  }, 500)
}

const selectAllResources = () => {
  selectorWholeDirectory.value = true
  if (resourceTreeRef.value) resourceTreeRef.value.setCheckedKeys([])
  scheduleSelectionStats()
}

const clearResourceSelection = () => {
  selectorWholeDirectory.value = true
  if (resourceTreeRef.value) resourceTreeRef.value.setCheckedKeys([])
  scheduleSelectionStats()
}

const flattenLoadedKeys = (nodes, out = []) => {
  for (const n of nodes || []) {
    if (n && n.key && n.key !== '__root__') out.push(n.key)
    if (n && n.children && n.children.length) flattenLoadedKeys(n.children, out)
  }
  return out
}

const invertLoadedResources = () => {
  selectorWholeDirectory.value = false
  if (!resourceTreeRef.value) return
  const loadedKeys = flattenLoadedKeys(resourceTreeData.value, [])
  const current = new Set(resourceTreeRef.value.getCheckedKeys(false) || [])
  const next = loadedKeys.filter(k => !current.has(k))
  resourceTreeRef.value.setCheckedKeys(next)
  scheduleSelectionStats()
}

const confirmResourceSelection = () => {
  const rules = getCurrentSelectionRules()
  taskForm.specificFiles = rules
  resourceSelectorVisible.value = false
  if (rules.length === 0) {
    toast.success('将同步整个目录')
  } else {
    toast.success(`已选择 ${rules.length} 个规则`)
  }
}

// 检测操作系统
const isWindows = computed(() => {
  return navigator.platform.toLowerCase().includes('win')
})

const formRules = {
  taskName: [{ required: true, message: '请输入任务名称', trigger: 'blur' }],
  localPath: [{ required: true, message: '请输入本地路径', trigger: 'blur' }],
  cloudDirectories: [{ required: true, message: '请选择云端路径', trigger: 'change' }],
  syncDirection: [{ required: true, message: '请选择同步方向', trigger: 'change' }],
  syncFrequency: [{ required: true, message: '请选择同步频率', trigger: 'change' }]
}

const getSyncDirectionLabel = (dir) => {
  const labels = { UPLOAD_ONLY: '仅上传', DOWNLOAD_ONLY: '仅下载', BIDIRECTIONAL: '双向同步' }
  return labels[dir] || dir
}

const getSyncFrequencyLabel = (freq) => {
  const labels = { 
    INTERVAL: '每分钟',
    HOURLY: '每小时', 
    DAILY: '每天', 
    WEEKLY: '每周',
    MONTHLY: '每月',
    CUSTOM: '自定义' 
  }
  return labels[freq] || freq
}

const getStatusType = (status) => {
  const types = { PENDING: 'info', RUNNING: 'primary', PAUSED: 'warning', COMPLETED: 'success', FAILED: 'danger', CANCELLED: 'warning' }
  return types[status] || 'info'
}

const getStatusLabel = (status) => {
  const labels = { 
    PENDING: '等待中', 
    RUNNING: '运行中', 
    PAUSED: '已暂停',
    COMPLETED: '已完成', 
    FAILED: '失败', 
    CANCELLED: '已取消' 
  }
  return labels[status] || status
}

const getPhaseLabel = (phase) => {
  const labels = {
    'SCANNING': '扫描文件中',
    'SYNCING': '同步中',
    'UPLOADING': '上传中',
    'DOWNLOADING': '下载中',
    'DELETING': '删除中',
    'FETCHING_DETAILS': '获取文件信息',
    'COMPLETED': '已完成',
    'PAUSED': '已暂停',
    'ERROR': '出错'
  }
  return labels[phase] || phase || '处理中'
}

 const getProgressStatus = (status) => {
   if (status === 'COMPLETED') return 'success'
   if (status === 'ERROR' || status === 'FAILED') return 'exception'
   if (status === 'PAUSED') return 'warning'
   if (status === 'CANCELLED') return 'exception'
   return ''
 }

const formatSpeed = (bytesPerSecond) => {
  if (!bytesPerSecond) return '--'
  const units = ['B/s', 'KB/s', 'MB/s', 'GB/s']
  let index = 0
  let speed = bytesPerSecond
  while (speed >= 1024 && index < units.length - 1) {
    speed /= 1024
    index++
  }
  return `${speed.toFixed(2)} ${units[index]}`
}

const formatFileSize = (bytes) => {
  if (!bytes) return '--'
  const units = ['B', 'KB', 'MB', 'GB', 'TB']
  let index = 0
  let size = bytes
  while (size >= 1024 && index < units.length - 1) {
    size /= 1024
    index++
  }
  return `${size.toFixed(2)} ${units[index]}`
}

const truncate = (text, maxLength) => {
  if (!text) return ''
  if (text.length <= maxLength) return text
  return text.substring(0, maxLength - 3) + '...'
}

const normalizeTaskCloudType = (task) => {
  if (task?.cloudAccountType) return task.cloudAccountType
  const id = task?.cloudAccountId
  if (id == null || id === 0 || id === '0') return 'CLOUD115'
  if (id === -1 || id === '-1') return 'BAIDU_PAN'
  return 'OBJECT_STORAGE'
}

const isClientExecutionTask = (task) => {
  return String(task?.executionMode || '').toUpperCase() === 'CLIENT'
    || (desktopClient && isWindowsPath(task?.localPath))
}

const getTaskAccountText = (task) => {
  const type = normalizeTaskCloudType(task)
  const id = task?.cloudAccountId
  if (type === 'OBJECT_STORAGE') {
    if (!id) return '对象存储：未选择'
    const acc = objectStorageAccountsForList.value.find(a => String(a.id) === String(id))
    const name = acc ? (acc.name || String(acc.id)) : String(id)
    return `对象存储：${name}`
  }
  if (!id || id === -1) return type === 'BAIDU_PAN' ? '百度：默认账号' : '115：默认账号'
  const list = type === 'BAIDU_PAN' ? baiduAccountsForList.value : cloud115AccountsForList.value
  const token = list.find(a => String(a.id) === String(id))
  const name = token ? (token.accountName || token.accountId || String(token.id)) : String(id)
  return type === 'BAIDU_PAN' ? `百度：${name}` : `115：${name}`
}

const fetchTasks = async () => {
  try {
    const res = await syncApi.getTasks()
    if (res.success) {
      tasks.value = (res.data || []).map(task => ({
        ...task,
        localPath: stripWindowsVerbatimPrefix(task.localPath)
      }))
      await syncDesktopManagedTasks()
    }
  } catch (error) {
    console.error('获取任务失败', error)
  }
}

const shouldManageOnDesktop = (task) => {
  return desktopClient && isClientExecutionTask(task) && task?.enabled !== false
}

const syncDesktopManagedTask = async (task) => {
  if (!desktopClient || !task?.id || !isClientExecutionTask(task)) return
  try {
    if (task.enabled === false) {
      await syncApi.unwatchClientSync(task.id)
    } else {
      await syncApi.watchClientSync(task)
    }
  } catch (error) {
    console.error('同步 Windows 客户端任务托管状态失败', error)
  }
}

const syncDesktopManagedTasks = async () => {
  if (!desktopClient) return
  try {
    const managedRes = await syncApi.listClientManagedSyncTasks()
    const managedIds = new Set((managedRes.data || []).map(id => Number(id)))
    const desiredIds = new Set()
    for (const task of tasks.value) {
      if (shouldManageOnDesktop(task)) {
        desiredIds.add(Number(task.id))
        await syncApi.watchClientSync(task)
      }
    }
    for (const id of managedIds) {
      if (!desiredIds.has(Number(id))) {
        await syncApi.unwatchClientSync(id)
      }
    }
  } catch (error) {
    console.error('同步 Windows 客户端托管任务列表失败', error)
  }
}

const fetchCloudAccounts = async () => {
  // 使用 store 缓存，TTL 5分钟内不重复请求
  await cloudAccountCache.fetchAll()
}

const updateConflictStrategy = async (task) => {
  try {
    await syncApi.updateConflictStrategy(task.id, task.conflictStrategy)
    toast.success('冲突策略已更新（运行时生效）')
  } catch (error) {
    toast.error('更新冲突策略失败')
    throw error
  }
}

const showCreateDialog = () => {
  isEdit.value = false
  resetForm()
  activeTab.value = 'basic'
  dialogVisible.value = true
  initTreeSelection()
}

const editTask = (task) => {
  isEdit.value = true
  activeTab.value = 'basic'
  Object.assign(taskForm, task)
  taskForm.localPath = stripWindowsVerbatimPrefix(task.localPath)
  
  // Infer cloudAccountType if missing
  if (!task.cloudAccountType) {
      if (task.cloudAccountId == null || task.cloudAccountId === 0 || task.cloudAccountId === '0') {
          taskForm.cloudAccountType = 'CLOUD115'
      } else if (task.cloudAccountId === -1 || task.cloudAccountId === '-1') {
          taskForm.cloudAccountType = 'BAIDU_PAN'
      } else {
          // Check if it is a known 115 account
          const is115 = cloud115AccountsForList.value.some(a => String(a.id) === String(task.cloudAccountId))
          if (is115) {
              taskForm.cloudAccountType = 'CLOUD115'
          } else {
              taskForm.cloudAccountType = 'OBJECT_STORAGE'
          }
      }
  } else {
      taskForm.cloudAccountType = task.cloudAccountType
  }
  
  if (taskForm.cloudAccountType === 'OBJECT_STORAGE') {
    taskForm.cloudAccountId = task?.cloudAccountId == null ? '' : String(task.cloudAccountId)
  } else {
    taskForm.cloudAccountId = task?.cloudAccountId == null || task.cloudAccountId === -1 ? '' : String(task.cloudAccountId)
  }
  taskForm.fileTypeFilter = task.fileTypeFilter ? task.fileTypeFilter.split(',').filter(s => s) : []
  taskForm.excludeFileTypeFilter = task.excludeFileTypeFilter ? task.excludeFileTypeFilter.split(',').filter(s => s) : []
  // 将 cloudPath 转换为 cloudDirectories 数组
  taskForm.cloudDirectories = task.cloudPath ? [task.cloudPath] : []
  taskForm.downloadThreads = task.downloadThreads || 3
  taskForm.downloadMode = task.downloadMode || 'RECURSIVE_FILES'
  taskForm.realTimeSync = task.realTimeSync || false
  taskForm.executionMode = isClientExecutionTask(task) ? 'CLIENT' : (task.executionMode || (desktopClient ? 'CLIENT' : 'SERVER'))
  taskForm.maxFileSize = task.maxFileSize || null
  taskForm.minFileSize = task.minFileSize || null
  taskForm.uploadSpeedLimit = task.uploadSpeedLimit || null
  taskForm.specificFiles = task.specificFiles ? task.specificFiles.split(',') : []
  taskForm.hashCompareEnabled = task.hashCompareEnabled || false
  taskForm.categoryFilterEnabled = task.categoryFilterEnabled || false
  taskForm.categoryCode = task.categoryCode || '4'
  taskForm.categoryFilterType = task.categoryFilterType || 'COUNT'
  taskForm.categoryLimitValue = task.categoryLimitValue || 20
  taskForm.categorySortField = task.categorySortField || 'user_utime'
  taskForm.categorySortAsc = task.categorySortAsc || false
  customExtensionsStr.value = task.customExtensions || ''
  excludeCustomExtensionsStr.value = task.excludeCustomExtensions || ''
  taskForm.filterMode = (taskForm.excludeFileTypeFilter.length > 0 || !!excludeCustomExtensionsStr.value)
    ? 'exclude'
    : ((taskForm.fileTypeFilter.length > 0 || !!customExtensionsStr.value) ? 'include' : 'exclude')
  dialogVisible.value = true
  initTreeSelection()
}

const resetForm = () => {
  taskForm.id = null
  taskForm.taskName = ''
  taskForm.localPath = ''
  taskForm.cloudDirectories = []
  taskForm.cloudAccountType = 'CLOUD115'
  taskForm.cloudAccountId = ''
  taskForm.syncDirection = 'BIDIRECTIONAL'
  taskForm.syncFrequency = 'DAILY'
  taskForm.cronExpression = ''
  taskForm.deleteSyncEnabled = true
  taskForm.keepCloudOnLocalDelete = false
  taskForm.enabled = true
  taskForm.filterMode = 'exclude'
  taskForm.fileTypeFilter = []
  taskForm.excludeFileTypeFilter = []
  taskForm.downloadThreads = 3
  taskForm.downloadMode = 'RECURSIVE_FILES'
      taskForm.realTimeSync = false
      taskForm.executionMode = desktopClient ? 'CLIENT' : 'SERVER'
      taskForm.conflictStrategy = 'AUTO_RENAME'
      taskForm.hashCompareEnabled = false
      taskForm.maxFileSize = null
      taskForm.minFileSize = null
      taskForm.uploadSpeedLimit = null
      taskForm.specificFiles = []
      taskForm.categoryFilterEnabled = false
      taskForm.categoryCode = '4'
      taskForm.categoryFilterType = 'COUNT'
      taskForm.categoryLimitValue = 20
      taskForm.categorySortField = 'user_utime'
      taskForm.categorySortAsc = false
  customExtensionsStr.value = ''
  excludeCustomExtensionsStr.value = ''
}

const submitForm = async () => {
  try {
    await formRef.value.validate()
    submitting.value = true
    
    const includeTypes = taskForm.filterMode === 'include' ? (taskForm.fileTypeFilter || []) : []
    const excludeTypes = taskForm.filterMode === 'exclude' ? (taskForm.excludeFileTypeFilter || []) : []
    const includeExt = taskForm.filterMode === 'include' && customExtensionsStr.value
      ? customExtensionsStr.value.split(',').map(s => s.trim()).filter(Boolean)
      : []
    const excludeExt = taskForm.filterMode === 'exclude' && excludeCustomExtensionsStr.value
      ? excludeCustomExtensionsStr.value.split(',').map(s => s.trim()).filter(Boolean)
      : []

    let cloudAccountId = null
    if (taskForm.cloudAccountType === 'OBJECT_STORAGE') {
      if (!taskForm.cloudAccountId) {
        toast.warning('请选择对象存储账号')
        return
      }
      const n = Number(taskForm.cloudAccountId)
      if (!Number.isFinite(n)) {
        toast.warning('对象存储账号 ID 无效')
        return
      }
      cloudAccountId = n
    } else if (taskForm.cloudAccountId) {
      const n = Number(taskForm.cloudAccountId)
      cloudAccountId = Number.isFinite(n) ? n : null
    }

    // 将 cloudDirectories 转换为 cloudPath（后端暂不支持多目录）
    const cloudPath = taskForm.cloudDirectories && taskForm.cloudDirectories.length > 0
      ? taskForm.cloudDirectories[0]
      : null

    const { filterMode, cloudDirectories, ...rest } = taskForm
    const data = {
      ...rest,
      localPath: stripWindowsVerbatimPrefix(taskForm.localPath),
      cloudPath,
      cloudAccountId,
      cloudAccountType: taskForm.cloudAccountType,
      executionMode: desktopClient && isWindowsPath(taskForm.localPath)
        ? 'CLIENT'
        : (taskForm.executionMode || (desktopClient ? 'CLIENT' : 'SERVER')),
      fileTypeFilter: includeTypes,
      customExtensions: includeExt,
      excludeFileTypeFilter: excludeTypes,
      excludeCustomExtensions: excludeExt,
      specificFiles: taskForm.specificFiles || []
    }
    
    let savedTask = null
    if (isEdit.value) {
      const res = await syncApi.updateTask(taskForm.id, data)
      savedTask = res.data || { ...data, id: taskForm.id }
      toast.success('更新成功')
    } else {
      const res = await syncApi.createTask(data)
      savedTask = res.data || data
      toast.success('创建成功')
    }
    if (savedTask) {
      await syncDesktopManagedTask(savedTask)
    }
    
    dialogVisible.value = false
    await fetchTasks()
  } catch (error) {
    console.error('提交失败', error)
  } finally {
    submitting.value = false
  }
}

const deleteTask = async (task) => {
  try {
    await confirmDialog('确定要删除该任务吗？', '确认删除', { type: 'warning' })
    if (isClientExecutionTask(task) && desktopClient) {
      await syncApi.unwatchClientSync(task.id)
    }
    await syncApi.deleteTask(task.id)
    toast.success('删除成功')
    await fetchTasks()
  } catch (error) {
    if (error !== 'cancel') {
      console.error('删除失败', error)
    }
  }
}

const handleDropdownCommand = async (cmd, row) => {
  if (cmd === 'delete') {
    deleteTask(row)
  } else if (cmd === 'preview') {
    await previewTask(row)
  } else if (cmd === 'createTemplate') {
    await createTemplateFromTask(row)
  } else if (cmd === 'export') {
    exportTaskConfig(row)
  } else if (cmd === 'taskBlacklist') {
    openTaskBlacklist(row)
  }
}

const showRateLimitAwareError = (message, fallback) => {
  const msg = message || ''
  if (msg.includes('已加入队列') || msg.includes('风控') || msg.includes('队列')) {
    toast.warning(message || fallback)
    return
  }
  toast.error(message || fallback)
}

const startTask = async (task) => {
  try {
    const clientTask = isClientExecutionTask(task) && desktopClient
    if (clientTask) {
      if (getEffectiveStatus(task) === 'PAUSED') {
        const resumed = await syncApi.resumeClientSync(task.id)
        if (resumed.success) {
          runningProgress.value = resumed.data || runningProgress.value || {
            taskId: task.id,
            taskName: task.taskName,
            status: 'RUNNING',
            phase: 'SYNCING',
            processedFiles: 0,
            totalFiles: 0,
            progressPercent: 0
          }
          task.status = 'RUNNING'
          startProgressPolling(task.id)
          toast.success(resumed.message || '任务已恢复')
          return
        }
      }
      await syncDesktopManagedTask(task)
      runningProgress.value = {
        taskId: task.id,
        taskName: task.taskName,
        status: 'RUNNING',
        phase: 'SCANNING',
        processedFiles: 0,
        totalFiles: 0,
        progressPercent: 0,
        currentFile: '客户端同步准备中'
      }
      task.status = 'RUNNING'
      startProgressPolling(task.id)
      syncApi.startClientSync(task).then(res => {
        if (res.success) {
          runningProgress.value = res.data?.progress || runningProgress.value
          fetchTasks()
        } else {
          showRateLimitAwareError(res.message, '启动失败')
          fetchTasks()
        }
      }).catch(error => {
        console.error('客户端同步失败', error)
        if (runningProgress.value?.taskId === task.id) {
          runningProgress.value.status = 'FAILED'
          runningProgress.value.phase = 'ERROR'
          runningProgress.value.currentFile = error?.message || String(error)
        }
      })
      return
    }

    const res = await syncApi.startSync(task.id)
    if (res.success) {
      toast.success(res.message || '任务已启动')
      runningProgress.value = {
        taskId: task.id,
        taskName: task.taskName,
        status: 'RUNNING',
        phase: 'SCANNING',
        processedFiles: 0,
        totalFiles: 0,
        progressPercent: 0
      }
      fetchTasks()
      startProgressPolling(task.id)
    } else {
      showRateLimitAwareError(res.message, '启动失败')
      fetchTasks()
    }
  } catch (error) {
    console.error('启动失败', error)
  }
}

const stopTask = async (task) => {
  try {
    if (isClientExecutionTask(task) && desktopClient) {
      await syncApi.stopClientSync(task.id)
    } else {
      await syncApi.stopSync(task.id)
    }
    toast.success('任务已停止')
    stopProgressPolling(task.id)
    task.status = 'CANCELLED'
    clearRunningProgress(task.id)
    fetchTasks()
  } catch (error) {
    console.error('停止失败', error)
  }
}

const pauseTask = async (task) => {
  try {
    if (isClientExecutionTask(task) && desktopClient) {
      await syncApi.pauseClientSync(task.id)
    } else {
      await syncApi.pauseSync(task.id)
    }
    toast.success('任务已暂停')
    task.status = 'PAUSED'
    if (runningProgress.value && runningProgress.value.taskId === task.id) {
      runningProgress.value.status = 'PAUSED'
    }
    fetchTasks()
  } catch (error) {
    console.error('暂停失败', error)
  }
}

const toggleFileOverview = () => {
  showFileOverview.value = !showFileOverview.value
}

// 进度轮询
const startProgressPolling = (taskId) => {
  stopProgressPolling()
  progressPollingTaskId = taskId
  fetchProgress(taskId)
  progressPollingTimer = setInterval(() => {
    fetchProgress(taskId)
  }, 1000)
}

const stopProgressPolling = (taskId = null) => {
  if (taskId !== null && progressPollingTaskId !== null && progressPollingTaskId !== taskId) {
    return
  }
  if (progressPollingTimer) {
    clearInterval(progressPollingTimer)
    progressPollingTimer = null
  }
  progressPollingTaskId = null
}

const fetchProgress = async (taskId) => {
  try {
    const task = tasks.value.find(t => t.id === taskId)
    const res = isClientExecutionTask(task) && desktopClient
      ? await syncApi.getClientProgress(taskId)
      : await syncApi.getProgress(taskId)
    if (res.success && res.data) {
      runningProgress.value = res.data
      
      // 如果任务完成、失败或已取消，停止轮询
      if (terminalProgressStatuses.has(res.data.status)) {
        stopProgressPolling(taskId)
        fetchTasks()
        if (res.data.status === 'CANCELLED') {
          clearRunningProgress(taskId)
        } else {
          // 3秒后清除进度显示
          setTimeout(() => {
            clearRunningProgress(taskId)
          }, 3000)
        }
      }
    } else if (res.success) {
      // 后端启动是异步的，进度对象可能晚于启动响应创建；保持轮询等待下一次进度。
      return
    }
  } catch (error) {
    console.error('获取进度失败', error)
  }
}

// 行内状态优先采用实时进度的状态（避免DB写入受约束影响导致按钮不显示）
const getEffectiveStatus = (row) => {
  if (runningProgress.value && runningProgress.value.taskId === row.id) {
    return runningProgress.value.status || row.status
  }
  return row.status
}

const toggleTask = async (task) => {
  try {
    // 只更新enabled字段，避免传递完整对象导致的JSON解析问题
    const updateData = {
      taskName: task.taskName,
      localPath: stripWindowsVerbatimPrefix(task.localPath),
      cloudPath: task.cloudPath,
      cloudAccountId: task.cloudAccountId,
      cloudAccountType: task.cloudAccountType || normalizeTaskCloudType(task),
      executionMode: isClientExecutionTask(task) ? 'CLIENT' : (task.executionMode || (desktopClient ? 'CLIENT' : 'SERVER')),
      syncDirection: task.syncDirection,
      syncFrequency: task.syncFrequency,
      cronExpression: task.cronExpression || '',
      deleteSyncEnabled: task.deleteSyncEnabled,
      keepCloudOnLocalDelete: task.keepCloudOnLocalDelete,
      enabled: task.enabled,
      fileTypeFilter: task.fileTypeFilter ? (typeof task.fileTypeFilter === 'string' ? task.fileTypeFilter.split(',').filter(s => s) : task.fileTypeFilter) : [],
      customExtensions: task.customExtensions ? (typeof task.customExtensions === 'string' ? task.customExtensions.split(',').filter(s => s) : task.customExtensions) : [],
      excludeFileTypeFilter: task.excludeFileTypeFilter ? (typeof task.excludeFileTypeFilter === 'string' ? task.excludeFileTypeFilter.split(',').filter(s => s) : task.excludeFileTypeFilter) : [],
      excludeCustomExtensions: task.excludeCustomExtensions ? (typeof task.excludeCustomExtensions === 'string' ? task.excludeCustomExtensions.split(',').filter(s => s) : task.excludeCustomExtensions) : [],
      downloadThreads: task.downloadThreads || 3,
      downloadMode: task.downloadMode || 'RECURSIVE_FILES',
      realTimeSync: task.realTimeSync || false,
      conflictStrategy: task.conflictStrategy || 'AUTO_RENAME',
      maxFileSize: task.maxFileSize || null,
      minFileSize: task.minFileSize || null,
      uploadSpeedLimit: task.uploadSpeedLimit || null,
      specificFiles: task.specificFiles ? (typeof task.specificFiles === 'string' ? task.specificFiles.split(',').filter(s => s) : task.specificFiles) : [],
      includePatterns: task.includePatterns ? (typeof task.includePatterns === 'string' ? task.includePatterns.split(',').filter(s => s) : task.includePatterns) : [],
      excludePatterns: task.excludePatterns ? (typeof task.excludePatterns === 'string' ? task.excludePatterns.split(',').filter(s => s) : task.excludePatterns) : [],
      hashCompareEnabled: task.hashCompareEnabled || false,
      categoryFilterEnabled: task.categoryFilterEnabled || false,
      categoryCode: task.categoryCode || '4',
      categoryFilterType: task.categoryFilterType || 'COUNT',
      categoryLimitValue: task.categoryLimitValue || 20,
      categorySortField: task.categorySortField || 'user_utime',
      categorySortAsc: task.categorySortAsc || false
    }
    await syncApi.updateTask(task.id, updateData)
    await syncDesktopManagedTask({ ...task, ...updateData })
    toast.success(task.enabled ? '任务已启用' : '任务已禁用')
  } catch (error) {
    console.error('更新失败', error)
    task.enabled = !task.enabled
  }
}

// 文件类型分类定义
const fileTypeCategories = {
  video: ['mp4', 'avi', 'mkv', 'mov', 'wmv', 'flv', 'rmvb', 'ts', 'webm', 'strm'],
  image: ['jpg', 'jpeg', 'png', 'gif', 'bmp', 'webp'],
  document: ['pdf', 'doc', 'docx', 'xls', 'xlsx', 'ppt', 'pptx', 'txt'],
  archive: ['zip', 'rar', '7z', 'tar', 'gz'],
  audio: ['mp3', 'wav', 'flac', 'aac', 'ogg']
}

const getCategoryLabel = (category) => {
  const labels = {
    video: '视频',
    image: '图片',
    document: '文档',
    archive: '压缩包',
    audio: '音频'
  }
  return labels[category] || ''
}

const fileTypeTreeData = computed(() => {
  return Object.entries(fileTypeCategories).map(([key, types]) => ({
    id: key,
    label: getCategoryLabel(key),
    isCategory: true,
    children: types.map(type => ({
      id: type,
      label: type.toUpperCase(),
      isCategory: false
    }))
  }))
})

const handleTreeCheck = () => {
  if (!fileTypeTreeRef.value) return
  const checkedKeys = fileTypeTreeRef.value.getCheckedKeys(true) // true only returns leaf keys
  if (taskForm.filterMode === 'exclude') {
    taskForm.excludeFileTypeFilter = checkedKeys
    return
  }
  const allLeafKeys = Object.values(fileTypeCategories).flat()
  if (checkedKeys.length === allLeafKeys.length) {
    taskForm.fileTypeFilter = []
  } else {
    taskForm.fileTypeFilter = checkedKeys
  }
}

const initTreeSelection = () => {
  nextTick(() => {
    if (!fileTypeTreeRef.value) return
    if (taskForm.filterMode === 'exclude') {
      fileTypeTreeRef.value.setCheckedKeys(taskForm.excludeFileTypeFilter || [])
      return
    }
    if (!taskForm.fileTypeFilter || taskForm.fileTypeFilter.length === 0) {
      const allTypes = Object.values(fileTypeCategories).flat()
      fileTypeTreeRef.value.setCheckedKeys(allTypes)
      return
    }
    fileTypeTreeRef.value.setCheckedKeys(taskForm.fileTypeFilter)
  })
}

// 云端目录浏览方法
// 全站唯一移动端判定口径（≤768px），不再自建 resize 监听
const isMobile = useIsMobile()

// 顶栏刷新：任务列表 + 运行状态
usePageRefresh(() => Promise.all([fetchTasks(), checkRunningTasks()]))

onMounted(async () => {
  // 1. 先获取任务列表
  await fetchTasks()
  await fetchCloudAccounts()
  // 2. 无论列表结果如何，都去查一遍是否有正在执行的后台进程
  await checkRunningTasks()
  // 3. 启动风控状态轮询
  startRateLimitPolling()
  await fetchCloud115IssueStatus()
  if (cloud115IssuePollTimer) clearInterval(cloud115IssuePollTimer)
  cloud115IssuePollTimer = setInterval(fetchCloud115IssueStatus, 5000)
  // 4. 获取并发控制状态
  await fetchConcurrencyStatus()
})

onUnmounted(() => {
  stopProgressPolling()
  stopRateLimitPolling()
  if (cloud115IssuePollTimer) {
    clearInterval(cloud115IssuePollTimer)
    cloud115IssuePollTimer = null
  }
})

const fetchCloud115IssueStatus = async () => {
  try {
    const res = await syncApi.getCloud115IssueStatus()
    if (res.success) cloud115IssueStatus.value = res.data || { blocked: false }
  } catch (e) {
  }
}

// 并发控制方法
const fetchConcurrencyStatus = async () => {
  try {
    const res = await syncApi.getConcurrencyStatus()
    if (res.success) {
      concurrencyStatus.value = res.data
      concurrencyConfig.value.maxConcurrentTasks = res.data.maxConcurrent || 5
    }
  } catch (error) {
    console.error('获取并发状态失败', error)
  }
}

const updateConcurrency = async () => {
  try {
    const res = await syncApi.updateConcurrencyConfig(concurrencyConfig.value.maxConcurrentTasks)
    if (res.success) {
      toast.success('并发配置已更新')
      await fetchConcurrencyStatus()
    } else {
      toast.error(res.message || '更新失败')
    }
  } catch (error) {
    console.error('更新并发配置失败', error)
    toast.error('更新失败')
  }
}

// 检查运行中的任务
// 优化后的检查运行中任务逻辑
const checkRunningTasks = async (retryCount = 0) => {
  try {
    // 1. 优先直接从“运行中进度”接口获取，这是最可靠的实时数据源
    const progressRes = desktopClient
      ? await syncApi.getAllClientRunningProgress()
      : await syncApi.getAllRunningProgress()
    
    if (progressRes.success && progressRes.data && progressRes.data.length > 0) {
      // 找到第一个正在运行的任务（通常一个时间点只有一个活动任务）
      const firstProgress = progressRes.data[0]
      
      // 只有当任务状态确实是 RUNNING 时才开启轮询
      if (firstProgress.status === 'RUNNING') {
        runningProgress.value = firstProgress
        startProgressPolling(firstProgress.taskId)
        console.log('成功捕获运行中任务:', firstProgress.taskId)
        return // 捕获成功，直接返回
      }
    }
    
    // 2. 如果上述接口没拿到，再从任务列表状态中兜底检查
    if (tasks.value.length > 0) {
      const runningTask = tasks.value.find(t => t.status === 'RUNNING')
      if (runningTask) {
        startProgressPolling(runningTask.id)
        return
      }
    }

    // 3. 重试机制 (最多重试3次)
    if (retryCount < 3) {
      setTimeout(() => {
        checkRunningTasks(retryCount + 1)
      }, 1000)
    }
  } catch (error) {
    console.error('检查运行中任务失败', error)
  }
}

// 风控状态轮询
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

// 文件选择相关方法
const showFileSelector = async () => {
  if (!taskForm.cloudPath) {
    toast.warning('请先设置云端路径')
    return
  }
  
  try {
    loadingFiles.value = true
    fileSelectorVisible.value = true
    selectedFilesTemp.value = [...(taskForm.specificFiles || [])]
    
    const res = await syncApi.getFolderFiles(taskForm.cloudPath, selectedCloudAccountIdParam.value)
    if (res.success) {
      availableFiles.value = (res.data || []).filter(f => String(f.fc) === '1')
    } else {
      toast.error(res.message || '获取文件列表失败')
    }
  } catch (error) {
    console.error('获取文件列表失败', error)
    toast.error('获取文件列表失败')
  } finally {
    loadingFiles.value = false
  }
}

const confirmFileSelection = () => {
  taskForm.specificFiles = [...selectedFilesTemp.value]
  fileSelectorVisible.value = false
  toast.success(`已选择 ${taskForm.specificFiles.length} 个文件`)
}

const removeFile = (index) => {
  taskForm.specificFiles.splice(index, 1)
}

// 同步预览相关
const previewDialogVisible = ref(false)
const previewData = ref(null)
const previewLoading = ref(false)

const previewTask = async (task) => {
  previewLoading.value = true
  previewDialogVisible.value = true
  try {
    const res = isClientExecutionTask(task) && desktopClient
      ? await syncApi.previewClientSync(task)
      : await syncApi.previewSync(task.id)
    if (res.success) {
      previewData.value = res.data
    } else {
      toast.error(res.message || '预览失败')
      previewDialogVisible.value = false
    }
  } catch (error) {
    console.error('预览失败', error)
    toast.error('预览失败')
    previewDialogVisible.value = false
  } finally {
    previewLoading.value = false
  }
}

// 模板相关
const createTemplateFromTask = async (task) => {
  try {
    const { templatesApi } = await import('@/api/templates')
    const res = await templatesApi.createTemplateFromTask(task.id)
    if (res.success) {
      toast.success('模板创建成功')
    } else {
      toast.error(res.message || '创建模板失败')
    }
  } catch (error) {
    console.error('创建模板失败', error)
    toast.error('创建模板失败')
  }
}

// 导出任务配置
const exportTaskConfig = async (task) => {
  try {
    const res = await syncApi.exportTask(task.id)
    if (res) {
      const blob = new Blob([res], { type: 'application/json' })
      const url = URL.createObjectURL(blob)
      const a = document.createElement('a')
      a.href = url
      a.download = `task-${task.id}-config.json`
      a.click()
      URL.revokeObjectURL(url)
      toast.success('配置导出成功')
    }
  } catch (error) {
    console.error('导出失败', error)
    toast.error('导出失败')
  }
}

// 模板管理相关
const templateManagerVisible = ref(false)
const templateList = ref([])
const templateLoading = ref(false)
const templateSearchKeyword = ref('')
const createFromTemplateVisible = ref(false)
const selectedTemplateId = ref(null)
const selectedTemplate = ref(null)
const templateVariables = ref({})
const creatingFromTemplate = ref(false)

const showTemplateManager = async () => {
  templateManagerVisible.value = true
  await fetchTemplates()
}

const fetchTemplates = async () => {
  templateLoading.value = true
  try {
    const { templatesApi } = await import('@/api/templates')
    const res = await templatesApi.getTemplates()
    if (res.success) {
      templateList.value = res.data || []
    } else {
      toast.error(res.message || '获取模板列表失败')
    }
  } catch (error) {
    console.error('获取模板列表失败', error)
    toast.error('获取模板列表失败')
  } finally {
    templateLoading.value = false
  }
}

const deleteTemplateConfirm = async (template) => {
  try {
    await confirmDialog(`确定删除模板 "${template.name}" 吗？`, '确认删除', {
      type: 'warning'
    })
    const { templatesApi } = await import('@/api/templates')
    const res = await templatesApi.deleteTemplate(template.id)
    if (res.success) {
      toast.success('模板删除成功')
      await fetchTemplates()
    } else {
      toast.error(res.message || '删除失败')
    }
  } catch (e) {
    // 用户取消
  }
}

const createTaskFromTemplate = (template) => {
  selectedTemplateId.value = template.id
  selectedTemplate.value = template
  templateVariables.value = {}
  createFromTemplateVisible.value = true
}

const onTemplateSelect = (id) => {
  const template = templateList.value.find(t => t.id === id)
  selectedTemplate.value = template
  templateVariables.value = {}
}

const submitCreateFromTemplate = async () => {
  if (!selectedTemplateId.value) {
    toast.warning('请选择模板')
    return
  }
  creatingFromTemplate.value = true
  try {
    const { templatesApi } = await import('@/api/templates')
    const res = await templatesApi.createTaskFromTemplate(selectedTemplateId.value, templateVariables.value)
    if (res.success) {
      toast.success('任务创建成功')
      createFromTemplateVisible.value = false
      await fetchTasks()
    } else {
      toast.error(res.message || '创建任务失败')
    }
  } catch (error) {
    console.error('创建任务失败', error)
    toast.error('创建任务失败')
  } finally {
    creatingFromTemplate.value = false
  }
}

// 导入配置相关
const importDialogVisible = ref(false)
const importFile = ref(null)
const importing = ref(false)

const showImportDialog = () => {
  importFile.value = null
  importDialogVisible.value = true
}

const onImportFileSelected = (uploadFile) => {
  const raw = uploadFile?.raw || uploadFile
  importFile.value = raw || null
}

const onImportFileRemoved = () => {
  importFile.value = null
}

const submitImport = async () => {
  if (!importFile.value) {
    toast.warning('请选择配置文件')
    return
  }
  importing.value = true
  try {
    const text = await importFile.value.text()
    const config = JSON.parse(text)
    const res = await syncApi.importTasks(config)
    if (res.success) {
      toast.success('配置导入成功')
      importDialogVisible.value = false
      await fetchTasks()
    } else {
      toast.error(res.message || '导入失败')
    }
  } catch (error) {
    console.error('导入失败', error)
    toast.error('导入失败：' + error.message)
  } finally {
    importing.value = false
  }
}

// 头部下拉菜单处理
const handleTaskAction = (command) => {
  switch (command) {
    case 'create':
      showCreateDialog()
      break
    case 'fromTemplate':
      showCreateFromTemplateDialog()
      break
    case 'import':
      showImportDialog()
      break
  }
}

const showCreateFromTemplateDialog = async () => {
  selectedTemplateId.value = null
  selectedTemplate.value = null
  templateVariables.value = {}
  await fetchTemplates()
  createFromTemplateVisible.value = true
}

// 任务黑名单相关
const taskBlacklistDialogVisible = ref(false)
const taskBlacklistTaskId = ref(null)
const taskBlacklistData = ref([])
const taskBlacklistKeyword = ref('')
const taskBlacklistLoading = ref(false)

const openTaskBlacklist = async (task) => {
  taskBlacklistTaskId.value = task.id
  taskBlacklistDialogVisible.value = true
  await fetchTaskBlacklist()
}

const fetchTaskBlacklist = async () => {
  if (!taskBlacklistTaskId.value) return
  taskBlacklistLoading.value = true
  try {
    const res = await syncApi.getTaskBlacklist(
      taskBlacklistTaskId.value,
      taskBlacklistKeyword.value || undefined
    )
    if (res.success) {
      taskBlacklistData.value = res.data || []
    }
  } catch (error) {
    console.error('获取任务黑名单失败', error)
  } finally {
    taskBlacklistLoading.value = false
  }
}

const removeFromTaskBlacklist = async (id) => {
  try {
    await confirmDialog('确定从黑名单中移除该文件？', '确认', { type: 'warning' })
    const res = await syncApi.removeFromFilterList(id)
    if (res.success) {
      toast.success('移除成功')
      await fetchTaskBlacklist()
    }
  } catch (error) {
    if (error !== 'cancel') {
      console.error('移除失败', error)
    }
  }
}


/* =====================================================
   UI 迁移粘合层：el-form / el-tree 的等价实现
   （以下代码仅替代 Element 组件行为，业务逻辑未改动）
   ===================================================== */

// ---- el-form 校验等价实现（规则与 formRules 中已注册的字段一致）----
const formErrors = reactive({})
formRef.value = {
  validate: async () => {
    const errors = {}
    if (!taskForm.taskName) errors.taskName = '请输入任务名称'
    if (!taskForm.localPath) errors.localPath = '请输入本地路径'
    if (!taskForm.syncDirection) errors.syncDirection = '请选择同步方向'
    if (!taskForm.syncFrequency) errors.syncFrequency = '请选择同步频率'
    Object.keys(formErrors).forEach(k => delete formErrors[k])
    Object.assign(formErrors, errors)
    if (Object.keys(errors).length > 0) throw errors
    return true
  }
}

// ---- 文件类型树（el-tree 等价实现，复用原 fileTypeTreeData / handleTreeCheck）----
const fileTypeCheckedKeys = ref(new Set())
const fileTypeExpandedKeys = ref(new Set())

const fileTypeTreeView = computed(() => {
  return (fileTypeTreeData.value || []).map(cat => {
    const children = (cat.children || []).map(leaf => ({
      id: leaf.id,
      label: leaf.label,
      checked: fileTypeCheckedKeys.value.has(leaf.id)
    }))
    const checkedCount = children.filter(c => c.checked).length
    return {
      id: cat.id,
      label: cat.label,
      count: children.length,
      expanded: fileTypeExpandedKeys.value.has(cat.id),
      checked: children.length > 0 && checkedCount === children.length,
      half: checkedCount > 0 && checkedCount < children.length,
      children
    }
  })
})

const toggleFileTypeExpand = (id) => {
  const next = new Set(fileTypeExpandedKeys.value)
  if (next.has(id)) next.delete(id)
  else next.add(id)
  fileTypeExpandedKeys.value = next
}

const toggleFileTypeLeaf = (id) => {
  const next = new Set(fileTypeCheckedKeys.value)
  if (next.has(id)) next.delete(id)
  else next.add(id)
  fileTypeCheckedKeys.value = next
  handleTreeCheck()
}

const toggleFileTypeCategory = (catId) => {
  const cat = (fileTypeTreeData.value || []).find(c => c.id === catId)
  if (!cat) return
  const leafIds = (cat.children || []).map(l => l.id)
  const allChecked = leafIds.length > 0 && leafIds.every(id => fileTypeCheckedKeys.value.has(id))
  const next = new Set(fileTypeCheckedKeys.value)
  if (allChecked) leafIds.forEach(id => next.delete(id))
  else leafIds.forEach(id => next.add(id))
  fileTypeCheckedKeys.value = next
  handleTreeCheck()
}

fileTypeTreeRef.value = {
  getCheckedKeys: () => Array.from(fileTypeCheckedKeys.value),
  setCheckedKeys: (keys = []) => {
    fileTypeCheckedKeys.value = new Set(keys || [])
  }
}

// ---- 资源选择树（el-tree lazy 等价实现，复用原 loadResourceTreeNode / handleResourceTreeCheck）----
const resourceTreeState = ref([])
const resourceNodeMap = new Map()

const wrapResourceNode = (data, depth) => {
  const node = reactive({
    data,
    key: data.key,
    depth,
    expanded: false,
    loading: false,
    loaded: false,
    checked: false,
    half: false,
    children: []
  })
  resourceNodeMap.set(data.key, node)
  return node
}

watch(resourceTreeData, (list) => {
  resourceNodeMap.clear()
  resourceTreeState.value = (list || []).map(d => wrapResourceNode(d, 0))
})

const resourceTreeView = computed(() => {
  const out = []
  const walk = (nodes) => {
    for (const n of nodes) {
      out.push(n)
      if (n.expanded && n.children.length) walk(n.children)
    }
  }
  walk(resourceTreeState.value)
  return out
})

const isResourceStrict = () => !includeChildrenByDefault.value

const cascadeResourceChildren = (node, checked) => {
  for (const c of node.children) {
    c.checked = checked
    c.half = false
    cascadeResourceChildren(c, checked)
  }
}

const updateResourceAncestors = (node) => {
  const findChain = (nodes, target, chain) => {
    for (const n of nodes) {
      if (n === target) return chain
      const found = findChain(n.children, target, [...chain, n])
      if (found) return found
    }
    return null
  }
  const chain = findChain(resourceTreeState.value, node, []) || []
  for (let i = chain.length - 1; i >= 0; i--) {
    const p = chain[i]
    const total = p.children.length
    const checkedCount = p.children.filter(c => c.checked).length
    const halfCount = p.children.filter(c => c.half).length
    p.checked = total > 0 && checkedCount === total
    p.half = !p.checked && (checkedCount > 0 || halfCount > 0)
  }
}

const setResourceNodeChecked = (node, checked, deep) => {
  node.checked = checked
  node.half = false
  if (deep && !isResourceStrict()) cascadeResourceChildren(node, checked)
  if (!isResourceStrict()) updateResourceAncestors(node)
}

const toggleResourceCheck = (node) => {
  setResourceNodeChecked(node, !node.checked, true)
  handleResourceTreeCheck()
}

const toggleResourceExpand = (node) => {
  if (node.loading) return
  if (node.expanded) {
    node.expanded = false
    return
  }
  node.expanded = true
  if (node.loaded) return
  node.loading = true
  loadResourceTreeNode({ data: node.data }, (children) => {
    const list = children || []
    node.children = list.map(d => wrapResourceNode(d, node.depth + 1))
    node.loaded = true
    node.loading = false
    // 让原 flattenLoadedKeys 能遍历到已加载的子节点
    node.data.children = list
    if (node.checked && !isResourceStrict()) cascadeResourceChildren(node, true)
    updateResourceAncestors(node)
  })
}

resourceTreeRef.value = {
  setCheckedKeys: (keys = []) => {
    for (const n of resourceNodeMap.values()) {
      n.checked = false
      n.half = false
    }
    for (const key of keys || []) {
      const n = resourceNodeMap.get(key)
      if (n) setResourceNodeChecked(n, true, true)
    }
  },
  getCheckedKeys: (leafOnly = false) => {
    const out = []
    for (const n of resourceNodeMap.values()) {
      if (!n.checked) continue
      if (leafOnly && !(n.data && n.data.leaf)) continue
      out.push(n.key)
    }
    return out
  },
  getCheckedNodes: (leafOnly = false, includeHalf = false) => {
    const out = []
    for (const n of resourceNodeMap.values()) {
      const match = n.checked || (includeHalf && n.half)
      if (!match) continue
      if (leafOnly && !(n.data && n.data.leaf)) continue
      out.push(n.data)
    }
    return out
  },
  setChecked: (key, checked, deep = true) => {
    const n = resourceNodeMap.get(key)
    if (n) setResourceNodeChecked(n, checked, deep)
  }
}

// ---- 预览对话框 tab 状态（原 el-tabs 内部状态）----
const previewTab = ref('upload')

// ---- 导入配置拖拽状态与文件输入（原 el-upload）----
const importDragOver = ref(false)
const importInputRef = ref(null)
useTaskCreation('Sync', showCreateDialog, () => taskForm)
</script>
