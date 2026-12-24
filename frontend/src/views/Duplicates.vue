<template>
  <div class="space-y-6">
    <!-- 任务列表视图 -->
    <div v-if="!selectedTask" class="space-y-6">
      <div class="flex items-center justify-between gap-4 flex-wrap">
        <div>
          <h1 class="text-2xl font-semibold tracking-heading text-gray-900">文件排重管理</h1>
          <p class="mt-1 text-sm text-gray-500">查找并管理重复文件，释放存储空间</p>
        </div>
        <div class="flex items-center gap-2">
          <GButton type="primary" icon="Plus" @click="showCreateTaskDialog">新建任务</GButton>
          <GButton icon="Search" :disabled="isScanning || cloud115Blocked" @click="showQuickScanDialog">快速扫描</GButton>
        </div>
      </div>

      <div class="g-card p-5">
        <div class="mb-4">
          <span class="text-base font-semibold tracking-tight16 text-gray-900">任务列表</span>
        </div>

        <GAlert
          v-if="rateLimitStatus && rateLimitStatus.rateLimited"
          type="warning"
          class="mb-3"
          :title="`⚠️ API风控中 - 剩余等待 ${rateLimitStatus.remainingSeconds} 秒`"
        >
          <div class="mt-2 flex items-center gap-3 flex-wrap">
            <span>待处理请求: {{ rateLimitStatus.pendingCount }} 个</span>
            <GButton size="small" @click="clearRateLimit">手动清除风控</GButton>
            <GButton size="small" @click="clearPendingQueue">清除队列</GButton>
          </div>
        </GAlert>

        <GAlert
          v-if="cloud115Blocked"
          type="error"
          class="mb-3"
          title="115账号异常：已暂停/跳过所有需要115接口的操作，请在手机App完成验证后在系统设置页解除"
        />

        <!-- Mobile Task List -->
        <div v-if="isMobile" class="space-y-3">
          <div v-for="task in tasks" :key="task.id" class="g-card p-4 cursor-pointer" @click="selectTask(task)">
            <div class="flex items-center justify-between mb-2">
              <span class="text-base font-semibold text-gray-900">{{ task.taskName }}</span>
              <GTag :type="getStatusType(task.status) === 'primary' ? 'blue' : getStatusType(task.status)">{{ task.status }}</GTag>
            </div>
            <div>
              <div class="flex items-center justify-between gap-3 py-2 shadow-[0_1px_0_0_rgba(0,0,0,0.06)]">
                <span class="text-[13px] text-gray-500 shrink-0">范围:</span>
                <span class="text-[13px] font-medium text-gray-900 text-right truncate">{{ getScanScope(task) }}</span>
              </div>
              <div class="flex items-center justify-between gap-3 py-2 shadow-[0_1px_0_0_rgba(0,0,0,0.06)]">
                <span class="text-[13px] text-gray-500 shrink-0">重复:</span>
                <span class="text-[13px] font-medium text-gray-900 text-right">{{ task.duplicateGroups || 0 }} 组 / {{ task.duplicateFiles || 0 }} 文件</span>
              </div>
              <div class="flex items-center justify-between gap-3 py-2">
                <span class="text-[13px] text-gray-500 shrink-0">运行:</span>
                <span class="text-[13px] font-medium text-gray-900 text-right">{{ formatTime(task.lastRunTime) }}</span>
              </div>
            </div>
            <div class="flex items-center gap-2 mt-3 pt-3 shadow-[0_-1px_0_0_rgba(0,0,0,0.06)] flex-wrap max-md:gap-3">
              <GButton
                size="small"
                type="primary"
                class="max-md:h-11 max-md:flex-1"
                :disabled="isScanning || cloud115Blocked"
                :loading="task.status === 'SCANNING'"
                @click.stop="onTaskMobilePrimary(task)"
              >{{ task.status === 'PAUSED' ? '恢复' : (task.status === 'SCANNING' || task.status === 'ANALYZING' ? '暂停' : '运行') }}</GButton>
              <GDropdown
                placement="bottom-end"
                :items="taskMobileActions(task)"
                @command="(cmd) => onTaskMobileCommand(cmd, task)"
              >
                <template #trigger>
                  <GButton size="small" icon="MoreVertical" class="max-md:h-11 max-md:w-11" aria-label="更多任务操作" />
                </template>
              </GDropdown>
            </div>
          </div>

          <GEmpty v-if="tasks.length === 0" description="暂无排重任务">
            <span class="flex flex-col items-center gap-3">
              <span>暂无排重任务</span>
              <GButton type="primary" @click="showCreateTaskDialog">创建第一个任务</GButton>
            </span>
          </GEmpty>
        </div>

        <!-- 任务列表表格 (Desktop) -->
        <div v-else class="overflow-x-auto rounded-md shadow-border-light">
          <table class="w-full border-collapse">
            <thead>
              <tr class="bg-gray-50 shadow-[0_1px_0_0_rgba(0,0,0,0.08)]">
                <th class="px-3 py-2.5 text-left text-[11px] uppercase tracking-wider font-semibold text-gray-500 whitespace-nowrap">任务名称</th>
                <th class="px-3 py-2.5 text-left text-[11px] uppercase tracking-wider font-semibold text-gray-500 whitespace-nowrap w-[100px]">状态</th>
                <th class="px-3 py-2.5 text-left text-[11px] uppercase tracking-wider font-semibold text-gray-500 whitespace-nowrap">扫描范围</th>
                <th class="px-3 py-2.5 text-left text-[11px] uppercase tracking-wider font-semibold text-gray-500 whitespace-nowrap">云账号</th>
                <th class="px-3 py-2.5 text-left text-[11px] uppercase tracking-wider font-semibold text-gray-500 whitespace-nowrap">文件类型</th>
                <th class="px-3 py-2.5 text-center text-[11px] uppercase tracking-wider font-semibold text-gray-500 whitespace-nowrap w-[100px]">重复组数</th>
                <th class="px-3 py-2.5 text-center text-[11px] uppercase tracking-wider font-semibold text-gray-500 whitespace-nowrap w-[100px]">重复文件</th>
                <th class="px-3 py-2.5 text-left text-[11px] uppercase tracking-wider font-semibold text-gray-500 whitespace-nowrap w-[180px]">上次运行</th>
                <th class="px-3 py-2.5 text-center text-[11px] uppercase tracking-wider font-semibold text-gray-500 whitespace-nowrap w-[80px]">定时</th>
                <th class="px-3 py-2.5 text-left text-[11px] uppercase tracking-wider font-semibold text-gray-500 whitespace-nowrap w-[220px]">操作</th>
              </tr>
            </thead>
            <tbody class="divide-y divide-gray-100">
              <tr v-for="row in tasks" :key="row.id" class="hover:bg-gray-50 transition-colors cursor-pointer" @click="selectTask(row)">
                <td class="px-3 py-2.5 text-sm text-gray-600">
                  <span class="text-link font-medium hover:underline">{{ row.taskName }}</span>
                </td>
                <td class="px-3 py-2.5 text-sm text-gray-600">
                  <GTag :type="getStatusType(row.status) === 'primary' ? 'blue' : getStatusType(row.status)">{{ getStatusLabel(row.status) }}</GTag>
                </td>
                <td class="px-3 py-2.5 text-sm text-gray-600">{{ getScanScope(row) }}</td>
                <td class="px-3 py-2.5 text-sm text-gray-600">
                  <span v-if="row.cloudAccountType" class="inline-flex items-center gap-1.5">
                    <GTag>{{ row.cloudAccountType === 'OBJECT_STORAGE' ? (row.cloudAccountProvider || 'OBJECT_STORAGE') : row.cloudAccountType }}</GTag>
                    <span>{{ row.cloudAccountDisplayName || row.cloudAccountId || '默认账号' }}</span>
                  </span>
                  <span v-else>-</span>
                </td>
                <td class="px-3 py-2.5 text-sm text-gray-600">{{ getTaskTypeSummary(row) }}</td>
                <td class="px-3 py-2.5 text-sm text-gray-600 text-center">{{ row.duplicateGroups || 0 }}</td>
                <td class="px-3 py-2.5 text-sm text-gray-600 text-center">{{ row.duplicateFiles || 0 }}</td>
                <td class="px-3 py-2.5 text-sm text-gray-600 whitespace-nowrap">{{ formatTime(row.lastRunTime) }}</td>
                <td class="px-3 py-2.5 text-sm text-gray-600 text-center">
                  <span class="inline-flex" @click.stop>
                    <GSwitch v-model="row.scheduleEnabled" @change="toggleSchedule(row)" />
                  </span>
                </td>
                <td class="px-3 py-2.5 text-sm text-gray-600">
                  <div class="flex items-center gap-1 flex-wrap">
                    <GButton size="small" @click.stop="handleTaskAction('edit', row)">编辑</GButton>
                    <GButton v-if="row.status === 'PAUSED'" size="small" type="primary" :disabled="cloud115Blocked" @click.stop="resumeTask(row)">继续</GButton>
                    <GButton v-if="row.status === 'SCANNING' || row.status === 'ANALYZING'" size="small" @click.stop="pauseTask(row)">暂停</GButton>
                    <GButton
                      v-if="row.status !== 'SCANNING' && row.status !== 'ANALYZING' && row.status !== 'PAUSED'"
                      size="small"
                      type="primary"
                      :disabled="isScanning || cloud115Blocked"
                      :loading="row.status === 'SCANNING'"
                      @click.stop="runTask(row)"
                    >运行</GButton>
                    <span class="inline-flex" @click.stop>
                      <GDropdown :items="[{ label: '删除任务', command: 'delete' }]" placement="bottom-end" @command="handleTaskAction($event, row)">
                        <template #trigger>
                          <button type="button" class="flex items-center justify-center w-8 h-8 rounded text-gray-500 hover:bg-gray-100 hover:text-gray-900 transition-colors">
                            <LucideIcon name="MoreVertical" size="16" />
                          </button>
                        </template>
                      </GDropdown>
                    </span>
                  </div>
                </td>
              </tr>
              <tr v-if="tasks.length === 0">
                <td colspan="10" class="py-6">
                  <GEmpty description="暂无数据" />
                </td>
              </tr>
            </tbody>
          </table>
        </div>
      </div>
    </div>

    <!-- 任务详情视图（二级页面） -->
    <div v-else class="space-y-4">
      <div class="space-y-3">
        <div class="flex items-center gap-3 min-w-0">
          <GButton type="text" icon="ChevronLeft" @click="selectedTask = null">返回</GButton>
          <div class="flex items-center gap-2 min-w-0">
            <h2 class="text-xl font-semibold tracking-heading text-gray-900 truncate">{{ selectedTask.taskName }}</h2>
            <GTag :type="getStatusType(selectedTask.status) === 'primary' ? 'blue' : getStatusType(selectedTask.status)">{{ getStatusLabel(selectedTask.status) }}</GTag>
          </div>
        </div>
        <div class="flex flex-wrap items-center gap-3">
          <GCheckbox :model-value="isAllSelected" :indeterminate="isIndeterminate" label="全选" @change="toggleSelectAll" />
          <GDropdown
            :items="[
              { label: '保留本地文件', command: 'keepLocal' },
              { label: '保留云端文件', command: 'keepCloud' },
              { label: '保留推荐文件', command: 'keepRecommended' }
            ]"
            @command="handleSmartSelect"
          >
            <template #trigger><GButton icon="ChevronDown">快速选择</GButton></template>
          </GDropdown>
          <GInput v-model="searchKeyword" placeholder="搜索文件名或番号" clearable class="w-full md:w-[240px]" />
          <GButton type="primary" icon="RefreshCw" :disabled="isScanning" @click="runTask(selectedTask)">重新扫描</GButton>
          <GButton type="danger" :disabled="selectedGroups.length === 0" @click="batchProcess">批量删除 ({{ selectedGroups.length }})</GButton>
          <GButton :disabled="selectedGroups.length === 0" @click="batchAddToWhitelist">批量加白名单 ({{ selectedGroups.length }})</GButton>
          <GButton :disabled="selectedGroups.length === 0" @click="batchAddToBlacklist">批量加黑名单 ({{ selectedGroups.length }})</GButton>
          <GDropdown :items="[{ label: '清空所有记录', command: 'clear' }]" placement="bottom-end" @command="clearAllGroups">
            <template #trigger><GButton icon="ChevronDown">更多操作</GButton></template>
          </GDropdown>
        </div>
      </div>

      <!-- 扫描进度 -->
      <div v-if="progress && progress.status !== 'COMPLETED'" class="g-card p-5">
        <div class="flex items-center justify-between mb-3">
          <span class="text-sm font-medium text-gray-700">扫描进度: {{ progress.scannedFiles }}/{{ progress.totalFiles }}</span>
          <GTag :type="getStatusType(progress.status) === 'primary' ? 'blue' : getStatusType(progress.status)">{{ progress.status }}</GTag>
        </div>
        <GProgress :percentage="progress.progressPercent" />
        <div class="flex items-center gap-6 mt-3 text-[13px] text-gray-500 flex-wrap">
          <span class="flex items-center gap-1.5"><span class="w-1.5 h-1.5 rounded-full bg-link shrink-0" />当前阶段: {{ progress.currentPhase || progress.status }}</span>
          <span class="flex items-center gap-1.5"><span class="w-1.5 h-1.5 rounded-full bg-link shrink-0" />发现重复组: {{ progress.duplicateGroups }}</span>
          <span class="flex items-center gap-1.5"><span class="w-1.5 h-1.5 rounded-full bg-link shrink-0" />重复文件: {{ progress.duplicateFiles }}</span>
        </div>
      </div>

      <!-- 重复文件组列表 -->
      <div v-for="group in filteredGroups" :key="group.id" class="g-card" :class="{ 'ring-1 ring-link': group.selected }">
        <div class="flex items-center justify-between gap-3 px-5 py-4 shadow-[0_1px_0_0_rgba(0,0,0,0.08)] flex-wrap">
          <GCheckbox v-model="group.selected">
            <span class="flex items-center gap-2 flex-wrap">
              <GTag>{{ group.duplicateType }}</GTag>
              <span class="font-medium text-gray-900">{{ group.baseCode || '同名/同大小文件' }}</span>
              <span class="text-[13px] text-gray-500">({{ group.fileCount }}个文件)</span>
            </span>
          </GCheckbox>
          <div class="flex items-center gap-2">
            <GButton size="small" type="primary" @click="processGroup(group)">保留选中</GButton>
            <GDropdown
              placement="bottom-end"
              :items="[
                { label: '整组白名单', command: 'whitelist' },
                { label: '全部删除', command: 'delete', danger: true, divided: true }
              ]"
              @command="(cmd) => onGroupCommand(cmd, group)"
            >
              <template #trigger>
                <GButton size="small" icon="MoreVertical" aria-label="更多分组操作" />
              </template>
            </GDropdown>
          </div>
        </div>

        <div class="px-5">
          <div
            v-for="file in group.files"
            :key="file.id"
            class="flex items-center justify-between gap-3 py-3 shadow-[0_1px_0_0_rgba(0,0,0,0.06)] last:shadow-none transition-colors hover:bg-gray-50"
            :class="[
              file.recommended ? 'bg-success-light/30' : '',
              file.source === 'LOCAL' ? 'border-l-2 border-warning pl-3' : (file.recommended ? 'border-l-2 border-success pl-3' : '')
            ]"
          >
            <div class="flex items-start gap-2 min-w-0 flex-1 cursor-pointer select-none" @click="group.selectedKeepId = file.fileId">
              <span
                class="flex items-center justify-center w-4 h-4 mt-0.5 rounded-pill shrink-0 transition-colors duration-150"
                :class="group.selectedKeepId === file.fileId ? 'bg-link' : 'bg-white shadow-border-light'"
              >
                <span v-if="group.selectedKeepId === file.fileId" class="w-1.5 h-1.5 rounded-pill bg-white" />
              </span>
              <div class="min-w-0 flex-1">
                <div class="flex items-center gap-1.5 text-sm font-medium text-gray-900 flex-wrap">
                  <LucideIcon v-if="file.recommended" name="CheckCircle" size="16" class="text-success-text shrink-0" />
                  <GTag v-if="file.source === 'LOCAL'" type="warning">本地</GTag>
                  <GTag v-else type="success">云端</GTag>
                  <span class="break-all">{{ file.fileName }}</span>
                </div>
                <div class="flex items-center gap-4 mt-1 text-xs text-gray-500 flex-wrap">
                  <span>大小: {{ formatSize(file.fileSize) }}</span>
                  <span v-if="file.baseCode">番号: {{ file.baseCode }}</span>
                  <span v-if="file.source === 'LOCAL' && file.localPath" class="text-gray-400 truncate max-w-[400px]">路径: {{ file.localPath }}</span>
                  <span v-else-if="file.source !== 'LOCAL' && file.filePath" class="text-gray-400 truncate max-w-[400px]">路径: {{ file.filePath }}</span>
                  <span v-if="file.recommended" class="text-success-text font-semibold text-[11px] uppercase">推荐保留</span>
                </div>
              </div>
            </div>
            <div class="flex items-center gap-1 shrink-0">
              <GButton size="small" type="text" icon="CheckCircle" @click.stop="addToWhitelist(file)">加入白名单</GButton>
              <GButton size="small" type="text" icon="Ban" class="!text-danger-text" @click.stop="addToBlacklist(file, group)">加入黑名单</GButton>
            </div>
          </div>
        </div>
      </div>

      <GEmpty v-if="filteredGroups.length === 0 && !isScanning" description="暂无重复文件">
        <span class="flex flex-col items-center gap-3">
          <span>暂无重复文件</span>
          <GButton type="primary" @click="runTask(selectedTask)">开始扫描</GButton>
        </span>
      </GEmpty>

      <!-- 移动端批量动作条：危险操作置主操作，复用现有批量 handler -->
      <GSelectionBar
        v-model="selectedGroups"
        :count-label="`已选 ${selectedGroups.length} 组`"
        :primary="{ label: `批量删除 (${selectedGroups.length})`, command: 'delete', danger: true }"
        :secondary="{ label: `批量加白名单 (${selectedGroups.length})`, command: 'whitelist' }"
        :more="[{ label: `批量加黑名单 (${selectedGroups.length})`, command: 'blacklist' }]"
        @command="onSelectionCommand"
        @cancel="clearGroupSelection"
      />
    </div>

    <!-- 创建/编辑任务对话框 - Modern Design -->
    <TaskEditorDialog
      v-model="taskDialogVisible"
      kind="Duplicates"
      :title="editingTask ? '编辑任务' : '新建排重任务'"
      :editing="!!editingTask"
      :form="taskForm"
      :submit="saveTask"
      :manual-only="desktopClient && (scanType === 'local' || scanType === 'both')"
      @schedule="Object.assign(taskForm, $event)"
    >
      <GTabs v-model="activeTab" :tabs="[{ label: '扫描设置', name: 'scan' }, { label: '高级设置', name: 'advanced' }]">
        <!-- 1. 扫描设置 -->
        <div v-if="activeTab === 'scan'" class="space-y-6">
          <!-- 基本信息 -->
          <section>
            <h3 class="g-form-section-title">基本信息</h3>
            <div class="g-form-grid">
              <div>
                <label class="g-label">任务名称 <span class="text-danger">*</span></label>
                <GInput v-model="taskForm.taskName" placeholder="请输入任务名称" />
              </div>
              <div>
                <label class="g-label">扫描范围</label>
                <div class="flex gap-2 flex-wrap">
                  <button type="button" class="px-3 h-8 rounded text-[13px] transition-colors select-none" :class="scanType === 'all' ? 'bg-gray-900 text-white font-medium' : 'bg-white text-gray-600 shadow-border-light hover:text-link'" @click="scanType = 'all'">全局</button>
                  <button type="button" class="px-3 h-8 rounded text-[13px] transition-colors select-none" :class="scanType === 'cloud' ? 'bg-gray-900 text-white font-medium' : 'bg-white text-gray-600 shadow-border-light hover:text-link'" @click="scanType = 'cloud'">云端</button>
                  <button type="button" class="px-3 h-8 rounded text-[13px] transition-colors select-none" :class="scanType === 'local' ? 'bg-gray-900 text-white font-medium' : 'bg-white text-gray-600 shadow-border-light hover:text-link'" @click="scanType = 'local'">本地</button>
                  <button type="button" class="px-3 h-8 rounded text-[13px] transition-colors select-none" :class="scanType === 'both' ? 'bg-gray-900 text-white font-medium' : 'bg-white text-gray-600 shadow-border-light hover:text-link'" @click="scanType = 'both'">混合</button>
                </div>
              </div>
            </div>
          </section>

          <!-- 云账号配置 -->
          <section v-if="scanType === 'cloud' || scanType === 'both' || scanType === 'all'">
            <h3 class="g-form-section-title">云账号配置</h3>
            <div class="flex gap-3 flex-wrap">
              <div class="shrink-0 w-[140px]">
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
              <div v-if="taskForm.cloudAccountType" class="flex-1 min-w-[200px]">
                <label class="g-label">选择账号</label>
                <CloudAccountSelect
                  v-model="taskForm.cloudAccountId"
                  :account-type="taskForm.cloudAccountType"
                  placeholder="选择账号（留空使用默认账号）"
                  clearable
                />
              </div>
            </div>
          </section>

          <!-- 目录配置 -->
          <section v-if="scanType !== 'all'">
            <h3 class="g-form-section-title">目录配置</h3>
            <div class="space-y-4">
              <div v-if="scanType === 'cloud' || scanType === 'both'">
                <label class="g-label">云端目录</label>
                <CloudPathSelector
                  v-model="taskForm.cloudDirectories"
                  :account-type="taskForm.cloudAccountType"
                  :account-id="taskForm.cloudAccountId"
                  :multiple="true"
                  placeholder="点击浏览选择云端目录"
                  dialog-title="选择云端目录（支持多选）"
                  selected-label="已选择目录"
                />
              </div>

              <div v-if="scanType === 'local' || scanType === 'both'">
                <label class="g-label">本地目录</label>
                <div class="flex gap-2">
                  <GInput v-model="localDirInput" placeholder="输入本地目录路径" class="flex-1" @enter="addLocalDir" />
                  <GButton icon="FolderOpen" @click="showLocalDirBrowser" />
                </div>
                <div v-if="taskForm.localDirectories.length > 0" class="mt-2 flex flex-wrap gap-1.5">
                  <span
                    v-for="(dir, index) in taskForm.localDirectories"
                    :key="index"
                    class="inline-flex items-center gap-1 rounded-pill bg-gray-50 text-gray-600 text-xs font-medium px-2 py-0.5"
                  >
                    {{ dir }}
                    <button type="button" class="flex items-center justify-center w-4 h-4 rounded-pill text-gray-400 hover:text-gray-900 hover:bg-gray-100 transition-colors" @click="removeLocalDir(index)">
                      <LucideIcon name="X" size="12" />
                    </button>
                  </span>
                </div>
              </div>
            </div>
          </section>
        </div>

        <!-- 2. 高级设置 -->
        <div v-else-if="activeTab === 'advanced'" class="space-y-6">
          <!-- 排重策略 -->
          <section>
            <h3 class="g-form-section-title">排重策略</h3>
            <div class="space-y-4">
              <div>
                <label class="g-label">匹配方式</label>
                <div class="flex gap-2 flex-wrap">
                  <button type="button" class="px-3 h-8 rounded text-[13px] transition-colors select-none" :class="taskForm.checkByCode ? 'bg-gray-900 text-white font-medium' : 'bg-white text-gray-600 shadow-border-light hover:text-link'" @click="taskForm.checkByCode = !taskForm.checkByCode">番号基础码</button>
                  <button type="button" class="px-3 h-8 rounded text-[13px] transition-colors select-none" :class="taskForm.checkBySize ? 'bg-gray-900 text-white font-medium' : 'bg-white text-gray-600 shadow-border-light hover:text-link'" @click="taskForm.checkBySize = !taskForm.checkBySize">文件大小</button>
                  <button type="button" class="px-3 h-8 rounded text-[13px] transition-colors select-none" :class="taskForm.checkByName ? 'bg-gray-900 text-white font-medium' : 'bg-white text-gray-600 shadow-border-light hover:text-link'" @click="taskForm.checkByName = !taskForm.checkByName">文件名</button>
                </div>
              </div>

              <div>
                <label class="g-label">自定义规则</label>
                <GTextarea v-model="taskForm.customRegex" :rows="2" placeholder="每行一条正则表达式（如: ([A-Z]+-\d+) ）" />
                <p class="mt-1 text-xs text-gray-400">按正则匹配文件名提取关键字作为排重依据</p>
              </div>

              <div>
                <label class="g-label">获取文件详情</label>
                <div class="flex items-center gap-2">
                  <GSwitch v-model="taskForm.fetchFileDetails" />
                  <span class="text-sm text-gray-500">{{ taskForm.fetchFileDetails ? '启用' : '禁用' }}</span>
                </div>
                <p class="mt-1 text-xs text-gray-400">关闭可减少 API 调用次数，但可能影响目录解析准确性</p>
              </div>
            </div>
          </section>

          <!-- 文件筛选 -->
          <section>
            <h3 class="g-form-section-title">文件筛选</h3>
            <div class="g-form-grid">
              <div v-if="taskForm.cloudAccountType === 'CLOUD115' && scanType !== 'local'">
                <label class="g-label">文件类型</label>
                <GSelect
                  v-model="taskForm.includeTypes"
                  multiple
                  placeholder="选择文件类型"
                  :options="[
                    { label: '视频', value: 'video' },
                    { label: '图片', value: 'image' },
                    { label: '音乐', value: 'music' },
                    { label: '文档', value: 'doc' },
                    { label: '压缩包', value: 'zip' },
                    { label: '应用', value: 'app' },
                    { label: '书籍', value: 'book' }
                  ]"
                />
              </div>

              <div>
                <label class="g-label">文件后缀</label>
                <div class="space-y-2">
                  <GInput
                    v-model="suffixInput"
                    placeholder="输入扩展名并回车"
                    clearable
                    @enter="() => { const v = String(suffixInput ?? '').trim(); if (v && !taskForm.includeSuffixes.includes(v)) taskForm.includeSuffixes.push(v); suffixInput = '' }"
                  />
                  <div class="flex flex-wrap gap-1.5">
                    <button
                      v-for="opt in ['mkv', 'mp4', 'jpg', 'png', 'zip', 'rar', 'pdf', 'doc', 'docx', 'xls', 'xlsx']"
                      :key="opt"
                      type="button"
                      class="px-2.5 h-7 rounded text-xs transition-colors select-none"
                      :class="taskForm.includeSuffixes.includes(opt) ? 'bg-gray-900 text-white font-medium' : 'bg-white text-gray-600 shadow-border-light hover:text-link'"
                      @click="taskForm.includeSuffixes.includes(opt) ? taskForm.includeSuffixes.splice(taskForm.includeSuffixes.indexOf(opt), 1) : taskForm.includeSuffixes.push(opt)"
                    >{{ opt }}</button>
                  </div>
                  <div v-if="taskForm.includeSuffixes.length > 0" class="flex flex-wrap gap-1.5">
                    <span
                      v-for="(suffix, index) in taskForm.includeSuffixes"
                      :key="suffix + index"
                      class="inline-flex items-center gap-1 rounded-pill bg-gray-50 text-gray-600 text-xs font-medium px-2 py-0.5"
                    >
                      {{ suffix }}
                      <button type="button" class="flex items-center justify-center w-4 h-4 rounded-pill text-gray-400 hover:text-gray-900 hover:bg-gray-100 transition-colors" @click="taskForm.includeSuffixes.splice(index, 1)">
                        <LucideIcon name="X" size="12" />
                      </button>
                    </span>
                  </div>
                </div>
              </div>
            </div>
          </section>

        </div>
      </GTabs>
    </TaskEditorDialog>

    <!-- 快速扫描对话框 -->
    <GDialog v-model="quickScanDialogVisible" title="快速扫描" width="480px">
      <div>
        <label class="g-label">扫描类型</label>
        <GRadioGroup v-model="quickScanType">
          <GRadio value="all" label="全局扫描" />
          <GRadio value="cloud" label="云端目录" />
          <GRadio value="local" label="本地目录" />
        </GRadioGroup>
      </div>
      <template #footer>
        <GButton @click="quickScanDialogVisible = false">取消</GButton>
        <GButton type="primary" :loading="isScanning" @click="startQuickScan">开始扫描</GButton>
      </template>
    </GDialog>

    <!-- 本地目录浏览对话框 -->
    <GDialog v-model="localDirBrowserVisible" title="选择本地目录" width="600px">
      <div>
        <div class="flex items-center justify-between gap-2 mb-3">
          <div class="flex items-center flex-wrap gap-1 text-sm min-w-0">
            <button type="button" class="flex items-center gap-1 text-gray-500 hover:text-link transition-colors cursor-pointer" @click="navigateToLocalDir(null)">
              <LucideIcon name="Server" size="14" /> 本地根目录
            </button>
            <template v-for="(item, index) in localBrowsePath" :key="item.path">
              <span class="text-gray-300 select-none">/</span>
              <button type="button" class="text-gray-500 hover:text-link transition-colors cursor-pointer" @click="navigateToLocalDir(item.path, index)">{{ item.name || item.path }}</button>
            </template>
          </div>
          <GButton size="small" icon="RefreshCw" :loading="loadingLocalBrowseDirs" @click="loadLocalDirectories(currentLocalBrowsePath)" />
        </div>
        <div class="relative min-h-[240px] max-h-[320px] overflow-y-auto rounded-md shadow-border-light p-1">
          <div
            v-if="localBrowsePath.length > 0"
            class="flex items-center gap-2 px-3 py-2 text-sm rounded cursor-pointer bg-gray-50 hover:bg-gray-100 transition-colors"
            @mousedown.prevent
            @click="navigateToLocalDir(localBrowsePath.length > 1 ? localBrowsePath[localBrowsePath.length - 2].path : null)"
          >
            <LucideIcon name="ArrowLeft" size="16" class="text-gray-500" />
            <span>返回上一级</span>
          </div>
          <div
            v-for="dir in localBrowseDirectories"
            :key="dir.path"
            class="flex items-center gap-2 px-3 py-2 text-sm rounded cursor-pointer transition-colors"
            :class="selectedLocalBrowseDir === dir.path ? 'bg-gray-100' : 'hover:bg-gray-50'"
            @mousedown.prevent
            @click="selectLocalDir(dir)"
            @dblclick.prevent="enterLocalDir(dir)"
          >
            <LucideIcon name="FolderOpen" size="18" class="text-gray-500 shrink-0" />
            <span class="truncate">{{ dir.name || dir.path }}</span>
          </div>
          <GEmpty v-if="localBrowseDirectories.length === 0 && !loadingLocalBrowseDirs" description="此目录下没有子目录" />
          <div v-if="loadingLocalBrowseDirs" class="absolute inset-0 z-10 flex items-center justify-center bg-white/70">
            <GSpin text="加载中..." />
          </div>
        </div>
        <div v-if="selectedLocalBrowseDir" class="mt-3 text-xs text-gray-500 truncate">已选择: {{ selectedLocalBrowseDir }}</div>
      </div>
      <template #footer>
        <GButton @click="localDirBrowserVisible = false">取消</GButton>
        <GButton type="primary" :disabled="!selectedLocalBrowseDir" @click="confirmLocalDirSelection">确定</GButton>
      </template>
    </GDialog>
  </div>
</template>

<script setup>
import { ref, reactive, computed, watch, onMounted, onUnmounted } from 'vue'
import { toast } from '@/utils/toast'
import { confirmDialog } from '@/utils/confirm'
import {
  GButton, GInput, GTextarea, GSelect, GSwitch, GCheckbox, GRadio, GRadioGroup,
  GDialog, GTag, GProgress, GAlert, GEmpty, GSpin, GTabs, GDropdown
} from '@/components/ui'
import GSelectionBar from '@/components/ui/GSelectionBar.vue'
import { useIsMobile } from '@/composables/useIsMobile'
import LucideIcon from '@/components/LucideIcon'
import CloudAccountSelect from '@/components/common/AccountSelector/CloudAccountSelect.vue'
import CloudPathSelector from '@/components/common/PathSelector/CloudPathSelector.vue'
import TaskEditorDialog from '@/components/common/TaskEditorDialog.vue'
import { useTaskCreation } from '@/composables/useTaskCreation'
import { duplicateApi } from '@/api/duplicate'
import { cacheApi } from '@/api/cache'
import { fileApi } from '@/api/files'
import { syncApi } from '@/api/sync'
import { getWsBaseUrl, isDesktopClient } from '@/utils/desktopRuntime'
import { Client } from '@stomp/stompjs'
import { useCloudAccountCacheStore } from '@/stores/cloudAccountCache'
import { usePageRefresh } from '@/composables/usePageRefresh'

const cloudAccountCache = useCloudAccountCacheStore()
const desktopClient = isDesktopClient()

// 状态
const tasks = ref([])
const selectedTask = ref(null)
const groups = ref([])
const progress = ref(null)
const isScanning = ref(false)
const searchKeyword = ref('')
const lastProgressStatus = ref('')  // 记录上次进度状态
const rateLimitStatus = ref(null)
let rateLimitPollingTimer = null
const cloud115IssueStatus = ref({ blocked: false, captchaUrl: '' })
const cloud115Blocked = computed(() => !!cloud115IssueStatus.value?.blocked)
let cloud115IssuePollTimer = null


// 对话框
const taskDialogVisible = ref(false)
const quickScanDialogVisible = ref(false)
const editingTask = ref(null)
const scanType = ref('all')
const quickScanType = ref('all')
const localDirInput = ref('')
const activeTab = ref('scan')
// 文件后缀输入框内容（替代原 el-select allow-create 的输入态，仅 UI 层使用）
const suffixInput = ref('')

// 云端目录名称缓存（使用 store 跨页面共享，避免重复请求）
const cloudDirNameMap = computed(() => cloudAccountCache.cloudDirNameMap)

// 本地目录浏览（用于排重任务选择本地目录，交互与同步任务一致）
const localDirBrowserVisible = ref(false)
const localBrowseDirectories = ref([])
const localBrowsePath = ref([])
const currentLocalBrowsePath = ref('')
const loadingLocalBrowseDirs = ref(false)
const selectedLocalBrowseDir = ref('')

// 表单
const taskForm = reactive({
  taskName: '',
  description: '',
  cloudDirectories: [],
  cloudAccountType: 'CLOUD115',
  cloudAccountId: '',
  localDirectories: [],
  includeTypes: [],
  includeSuffixes: [],
  checkByCode: true,
  checkBySize: true,
  checkByName: false,
  customRegex: '',
  fetchFileDetails: true, // 是否获取文件详情（调用API获取file_id等详细信息）
  scheduleEnabled: false,
  cronExpression: '',
  executionMode: desktopClient ? 'CLIENT' : 'SERVER'
})

// 定时模式计算属性，实现 hourly/custom 与 HOURLY/CUSTOM 之间的双向映射
const scheduleMode = computed({
  get: () => {
    // 从后端数据映射：如果有 cronExpression 但不是每小时格式，则为 custom
    if (taskForm.cronExpression && taskForm.cronExpression !== '0 0 * * * ?') {
      return 'CUSTOM'
    }
    return 'HOURLY'
  },
  set: (val) => {
    // CronScheduler 使用 HOURLY/CUSTOM，保存到后端前转换为每小时或空字符串
    if (val === 'HOURLY') {
      taskForm.cronExpression = '' // 后端默认每小时
    }
    // CUSTOM 保持现有 cronExpression
  }
})

let pollingTimer = null
let stompClient = null

// 排重组选中项：GSelectionBar 的 v-model 直接写回 group.selected，保持单一数据源
const selectedGroups = computed({
  get: () => groups.value.filter(g => g.selected),
  set: (rows) => {
    const ids = new Set(rows.map(g => g.id))
    groups.value.forEach(g => { g.selected = ids.has(g.id) })
  }
})
const clearGroupSelection = () => {
  groups.value.forEach(g => { g.selected = false })
}

// 卡片上的行内入口与批量条共用页面现有 handler；危险操作沿用各自的 GConfirm。
const onSelectionCommand = (command) => {
  if (command === 'delete') batchProcess()
  else if (command === 'whitelist') batchAddToWhitelist()
  else if (command === 'blacklist') batchAddToBlacklist()
}
const onTaskMobilePrimary = (task) => {
  if (task.status === 'PAUSED') resumeTask(task)
  else if (task.status === 'SCANNING' || task.status === 'ANALYZING') pauseTask(task)
  else runTask(task)
}
const taskMobileActions = (task) => {
  const items = [
    { label: '编辑', command: 'edit' },
    { label: '删除', command: 'delete', danger: true, divided: true }
  ]
  if (task.status === 'PAUSED') items.unshift({ label: '恢复', command: 'resume' })
  if (task.status === 'SCANNING' || task.status === 'ANALYZING') items.unshift({ label: '暂停', command: 'pause' })
  return items
}
const onTaskMobileCommand = (command, task) => {
  if (command === 'resume') resumeTask(task)
  else if (command === 'pause') pauseTask(task)
  else handleTaskAction(command, task)
}
const onGroupCommand = (command, group) => {
  if (command === 'whitelist') addGroupToWhitelist(group)
  else if (command === 'delete') deleteAllInGroup(group)
}

// 筛选变化后清空选中，避免出现「选的是上一批组」的误触（交互规范 §3.3）。
watch(searchKeyword, () => clearGroupSelection())

// 排重策略 - 数组格式用于 checkbox-group
const duplicateStrategies = computed({
  get: () => {
    const strategies = []
    if (taskForm.checkByCode) strategies.push('code')
    if (taskForm.checkBySize) strategies.push('size')
    if (taskForm.checkByName) strategies.push('name')
    return strategies
  },
  set: (val) => {
    taskForm.checkByCode = val.includes('code')
    taskForm.checkBySize = val.includes('size')
    taskForm.checkByName = val.includes('name')
  }
})

const filteredGroups = computed(() => {
  if (!searchKeyword.value) return groups.value
  const keyword = searchKeyword.value.toLowerCase()
  return groups.value.filter(g => 
    g.baseCode?.toLowerCase().includes(keyword) ||
    g.files?.some(f => f.fileName?.toLowerCase().includes(keyword))
  )
})

const isAllSelected = computed(() =>
  filteredGroups.value.length > 0 && filteredGroups.value.every(group => group.selected)
)
const isIndeterminate = computed(() => {
  const selectedCount = filteredGroups.value.filter(group => group.selected).length
  const totalCount = filteredGroups.value.length
  return selectedCount > 0 && selectedCount < totalCount
})

const toggleSelectAll = (val) => {
  filteredGroups.value.forEach(group => {
    group.selected = val
  })
}

const handleSmartSelect = (command) => {
  let count = 0
  filteredGroups.value.forEach(group => {
    let targetFileId = null
    
    if (command === 'keepLocal') {
      const localFile = group.files.find(f => f.source === 'LOCAL')
      if (localFile) targetFileId = localFile.fileId
    } else if (command === 'keepCloud') {
      const cloudFile = group.files.find(f => f.source !== 'LOCAL')
      if (cloudFile) targetFileId = cloudFile.fileId
    } else if (command === 'keepRecommended') {
      targetFileId = group.recommendedKeepFileId
    }
    
    if (targetFileId) {
      group.selectedKeepId = targetFileId
      group.selected = true
      count++
    }
  })
  
  if (count > 0) {
    toast.success(`已自动选择 ${count} 组`)
  } else {
    toast.warning('未找到符合条件的组')
  }
}

// 工具方法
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
  return new Date(time).toLocaleString()
}

const getStatusType = (status) => {
  switch (status) {
    case 'SCANNING':
    case 'ANALYZING':
      return 'primary'
    case 'PAUSED':
      return 'warning'
    case 'COMPLETED':
    case 'IDLE':
      return 'success'
    case 'ERROR':
      return 'danger'
    default:
      return 'info'
  }
}

const getStatusLabel = (status) => {
  const map = { SCANNING: '扫描中', ANALYZING: '分析中', PAUSED: '已暂停', COMPLETED: '已完成', IDLE: '空闲', ERROR: '错误' }
  return map[status] || status
}

const normalizeCloudDir = (dir) => {
  if (!dir) return null
  if (typeof dir === 'string') {
    // 如果是字符串，可能是 ID 或路径
    // 以 / 开头的是路径，否则是 ID
    if (dir.startsWith('/')) {
      return { id: '', path: dir }
    }
    return { id: dir, path: '' }
  }
  if (typeof dir === 'object') {
    // 优先使用 id 和 path 字段
    const id = dir.id && !dir.id.startsWith('/') ? dir.id : (dir.fid || dir.directoryId || dir.file_id || dir.fileId)
    const path = dir.path && dir.path !== 'null' ? dir.path : (dir.directoryPath || dir.dirPath || dir.fullPath || dir.name || dir.fn)
    // 如果 id 看起来像路径（以/开头），则把它当作 path
    if (id && id.startsWith('/')) {
      return { id: '', path: id }
    }
    return { id: id || '', path: path || '' }
  }
  return { id: String(dir), path: '' }
}

const getCloudDirId = (dir) => normalizeCloudDir(dir)?.id || ''
const getCloudDirPath = (dir) => normalizeCloudDir(dir)?.path || ''
const normalizeCloudDirList = (list) => (list || []).map(normalizeCloudDir).filter(d => d && (d.id || d.path))

const makeCloudDirCacheKey = (dirId, cloudAccountType, cloudAccountId) => {
  return `${cloudAccountType || ''}:${cloudAccountId || ''}:${dirId || ''}`
}

const getCloudDirName = (dir, cloudAccountType, cloudAccountId) => {
  const ref = normalizeCloudDir(dir)
  if (!ref) return ''
  // 优先使用 path 字段（但不是字符串 "null"）
  if (ref.path && ref.path !== 'null') return ref.path
  // 如果只有 id，尝试从缓存中获取名称
  const key = makeCloudDirCacheKey(ref.id, cloudAccountType, cloudAccountId)
  if (ref.id && cloudDirNameMap.value[key]) return cloudDirNameMap.value[key]
  if (ref.id && cloudDirNameMap.value[ref.id]) return cloudDirNameMap.value[ref.id]
  // 如果 id 是路径格式，直接返回
  if (ref.id && ref.id.startsWith('/')) return ref.id
  return ref.id || ref.path || ''
}

const getScanScope = (task) => {
  const hasCloud = task.cloudDirectories && task.cloudDirectories.length > 0
  const hasLocal = task.localDirectories && task.localDirectories.length > 0
  if (hasCloud && hasLocal) {
    const cloudNames = task.cloudDirectories.map(d => getCloudDirName(d, task.cloudAccountType, task.cloudAccountId))
    const cloudText = cloudNames.length > 3 
      ? `${cloudNames.slice(0, 3).join(', ')} 等 ${cloudNames.length} 个目录`
      : cloudNames.join(', ')
    const localText = task.localDirectories.length > 3
      ? `${task.localDirectories.slice(0, 3).join(', ')} 等 ${task.localDirectories.length} 个目录`
      : task.localDirectories.join(', ')
    return `云端: ${cloudText}; 本地: ${localText}`
  }
  if (hasCloud) {
    const names = task.cloudDirectories.map(d => getCloudDirName(d, task.cloudAccountType, task.cloudAccountId))
    if (names.length > 3) {
      return `云端: ${names.slice(0, 3).join(', ')} 等 ${names.length} 个目录`
    }
    return `云端: ${names.join(', ')}`
  }
  if (hasLocal) {
    return `本地: ${task.localDirectories.join(', ')}`
  }
  return `全局扫描`
}

const getTaskTypeSummary = (task) => {
  const typeMap = { video: '视频', image: '图片', music: '音乐', doc: '文档', zip: '压缩包', app: '应用', book: '书籍' }
  const types = (task.includeTypes || []).map(k => typeMap[k] || k)
  const suffixes = task.includeSuffixes || []
  const typeText = types.length > 0 ? types.join('、') : '视频'
  const suffixText = suffixes.length > 0 ? ` (后缀: ${suffixes.join(', ')})` : ''
  return typeText + suffixText
}

// 数据获取
const fetchTasks = async () => {
  try {
    const res = await duplicateApi.getTasks()
    if (res.success) {
      tasks.value = (res.data || []).map(t => ({
        ...t,
        cloudDirectories: normalizeCloudDirList(t.cloudDirectories)
      }))
      tasks.value.forEach(task => {
        if (task.cloudDirectories && task.cloudDirectories.length > 0) {
          loadCloudDirNames(task.cloudDirectories, task.cloudAccountType, task.cloudAccountId)
        }
      })
    }
  } catch (error) {
    console.error('获取任务失败', error)
  }
}

const fetchGroups = async (taskId = null) => {
  try {
    // 如果有选中的任务，获取该任务的重复组；否则获取所有待处理的重复组
    const id = taskId || (selectedTask.value ? selectedTask.value.id : null)
    const res = await duplicateApi.getPendingGroups(id)
    if (res.success) {
      groups.value = (res.data || []).map(g => ({
        ...g,
        selected: g.hasBlacklistedFile === true || g.files?.some(file => file.blacklisted),
        selectedKeepId: g.recommendedKeepFileId
      }))
      console.log('获取到重复组:', groups.value.length)
    }
  } catch (error) {
    console.error('获取重复组失败', error)
  }
}

const fetchProgress = async () => {
  try {
    const res = await duplicateApi.getProgress()
    if (res.success) {
      progress.value = res.data
      // 只有当状态从非完成变为完成时才刷新，避免重复刷新
      if (res.data?.status === 'COMPLETED' && lastProgressStatus.value !== 'COMPLETED') {
        isScanning.value = false
        fetchGroups()
        fetchTasks()
      }
      lastProgressStatus.value = res.data?.status || ''
    }
    
    const statusRes = await duplicateApi.isScanning()
    if (statusRes.success) {
      isScanning.value = statusRes.data
    }
  } catch (error) {
    console.error('获取进度失败', error)
  }
}

const getOperationTypeLabel = (type) => {
  const labels = {
    'DELETE_LOCAL': '删除本地',
    'DELETE_CLOUD': '删除云端',
    'WHITELIST': '加入白名单',
    'IGNORE': '忽略处理'
  }
  return labels[type] || type
}

const getOperationTypeColor = (type) => {
  switch (type) {
    case 'DELETE_LOCAL':
    case 'DELETE_CLOUD':
      return 'danger'
    case 'WHITELIST':
      return 'success'
    default:
      return 'info'
  }
}

// 账号类型变化时重置账号选择
watch(() => taskForm.cloudAccountType, () => {
  taskForm.cloudAccountId = ''
})

// 任务操作
const selectTask = (task) => {
  selectedTask.value = task
  fetchGroups()
}

const showCreateTaskDialog = () => {
  editingTask.value = null
  Object.assign(taskForm, {
    taskName: '',
    description: '',
    cloudDirectories: [],
    localDirectories: [],
    includeTypes: [],
    includeSuffixes: [],
    checkByCode: true,
    checkBySize: true,
    checkByName: false,
    customRegex: '',
    fetchFileDetails: true,
    scheduleEnabled: false,
    cronExpression: '',
    cloudAccountType: 'CLOUD115',
    cloudAccountId: '',
    executionMode: desktopClient ? 'CLIENT' : 'SERVER'
  })
  scanType.value = 'all'
  taskDialogVisible.value = true
}

const showQuickScanDialog = () => {
  quickScanDialogVisible.value = true
}

const saveTask = async () => {
  if (!taskForm.taskName) {
    toast.warning('请输入任务名称')
    return
  }
  
  // 如果本地目录输入框有内容，自动添加
  if ((scanType.value === 'local' || scanType.value === 'both') && localDirInput.value.trim()) {
    addLocalDir()
  }
  
  try {
    const taskData = { ...taskForm }
    if (desktopClient && (scanType.value === 'local' || scanType.value === 'both')) {
      taskData.executionMode = 'CLIENT'
      taskData.scheduleEnabled = false
    } else {
      taskData.executionMode = 'SERVER'
    }
    
    // 根据扫描类型清理数据
    if (scanType.value === 'all') {
      taskData.cloudDirectories = []
      taskData.localDirectories = []
    } else if (scanType.value === 'cloud') {
      taskData.localDirectories = []
    } else if (scanType.value === 'local') {
      taskData.cloudDirectories = []
    }
    // scanType === 'both' 时保留两者
    
    // 定时模式处理：HOURLY 时清空 cron 表达式以使用默认每小时
    if (taskData.scheduleEnabled) {
      if (scheduleMode.value === 'HOURLY') {
        taskData.cronExpression = ''
      }
    } else {
      taskData.cronExpression = ''
    }
    
    if (editingTask.value) {
      // 等待云端目录名称加载完成
      if (taskData.cloudDirectories && taskData.cloudDirectories.length > 0) {
        // 先加载目录名称
        await loadCloudDirNames(taskData.cloudDirectories, taskData.cloudAccountType, taskData.cloudAccountId)
        // 更新 cloudDirectories 为正确的格式
        taskData.cloudDirectories = taskData.cloudDirectories.map(d => {
          const ref = normalizeCloudDir(d)
          // 从缓存中获取正确的 id 和 path
          const key = makeCloudDirCacheKey(ref.id, taskData.cloudAccountType, taskData.cloudAccountId)
          const name = cloudDirNameMap.value[key] || cloudDirNameMap.value[ref.id] || ref.path
          return {
            id: ref.id,
            path: name && name !== ref.id ? name : ref.path
          }
        }).filter(d => d.id || d.path)
      }

      await duplicateApi.updateTask(editingTask.value.id, taskData)
      toast.success('任务已更新')
    } else {
      // 创建新任务时，也确保格式正确
      if (taskData.cloudDirectories && taskData.cloudDirectories.length > 0) {
        await loadCloudDirNames(taskData.cloudDirectories, taskData.cloudAccountType, taskData.cloudAccountId)
        taskData.cloudDirectories = taskData.cloudDirectories.map(d => {
          const ref = normalizeCloudDir(d)
          const key = makeCloudDirCacheKey(ref.id, taskData.cloudAccountType, taskData.cloudAccountId)
          const name = cloudDirNameMap.value[key] || cloudDirNameMap.value[ref.id] || ref.path
          return {
            id: ref.id,
            path: name && name !== ref.id ? name : ref.path
          }
        }).filter(d => d.id || d.path)
      }
      await duplicateApi.createTask(taskData)
      toast.success('任务已创建')
    }
    
    taskDialogVisible.value = false
    fetchTasks()
  } catch (error) {
    console.error('保存任务失败', error)
  }
}

const runTask = async (task) => {
  try {
    if (!(task.executionMode === 'CLIENT' && desktopClient) && rateLimitStatus.value?.rateLimited) {
      toast.warning(`API风控中，请等待 ${rateLimitStatus.value.remainingSeconds || 0} 秒或手动清除风控`)
      return
    }
    const res = task.executionMode === 'CLIENT' && desktopClient
      ? await duplicateApi.runLocalTask(task)
      : await duplicateApi.runTask(task.id)
    if (res.success) {
      if (task.executionMode === 'CLIENT' && desktopClient) {
        applyLocalDuplicateResult(task, res.data)
      } else {
        isScanning.value = true
      }
      toast.success(res.message || '任务已启动')
      await fetchTasks()
    } else {
      toast.error(res.message || '启动失败')
      await fetchTasks()
    }
  } catch (error) {
    console.error('启动任务失败', error)
  }
}

const applyLocalDuplicateResult = (task, data) => {
  const mappedGroups = (data?.groups || []).map(g => ({
    ...g,
    selected: g.hasBlacklistedFile === true || g.files?.some(file => file.blacklisted),
    selectedKeepId: g.recommendedKeepFileId,
    files: g.files || []
  }))
  groups.value = mappedGroups
  selectedTask.value = {
    ...task,
    totalFiles: data?.totalFiles || 0,
    scannedFiles: data?.scannedFiles || 0,
    duplicateGroups: data?.duplicateGroups || mappedGroups.length,
    duplicateFiles: data?.duplicateFiles || mappedGroups.reduce((sum, group) => sum + (group.fileCount || 0), 0),
    status: 'COMPLETED'
  }
  progress.value = {
    status: 'COMPLETED',
    scannedFiles: data?.scannedFiles || 0,
    totalFiles: data?.totalFiles || 0,
    duplicateGroups: data?.duplicateGroups || mappedGroups.length,
    duplicateFiles: data?.duplicateFiles || 0,
    progressPercent: 100,
    currentPhase: '本机扫描完成'
  }
  isScanning.value = false
}

const pauseTask = async (task) => {
  try {
    const res = await duplicateApi.pauseTask(task.id)
    if (res.success) {
      toast.success(res.message || '任务已暂停')
      await fetchTasks()
    } else {
      toast.error(res.message || '暂停失败')
    }
  } catch (error) {
    console.error('暂停任务失败', error)
  }
}

const resumeTask = async (task) => {
  try {
    const res = await duplicateApi.resumeTask(task.id)
    if (res.success) {
      toast.success(res.message || '任务已恢复')
      await fetchTasks()
    } else {
      toast.error(res.message || '恢复失败')
    }
  } catch (error) {
    console.error('恢复任务失败', error)
  }
}

const toggleSchedule = async (task) => {
  try {
    if (task.executionMode === 'CLIENT' && desktopClient && task.scheduleEnabled) {
      task.scheduleEnabled = false
      toast.warning('Windows 客户端本机排重暂不支持后端定时调度')
      return
    }
    await duplicateApi.toggleSchedule(task.id, task.scheduleEnabled)
    toast.success(task.scheduleEnabled ? '定时任务已启用' : '定时任务已禁用')
  } catch (error) {
    console.error('切换定时任务失败', error)
    task.scheduleEnabled = !task.scheduleEnabled
  }
}

const handleTaskAction = async (action, task) => {
  if (action === 'edit') {
  editingTask.value = task
  Object.assign(taskForm, {
    taskName: task.taskName,
    description: task.description,
    cloudDirectories: normalizeCloudDirList(task.cloudDirectories),
    localDirectories: [...(task.localDirectories || [])],
    includeTypes: [...(task.includeTypes || [])],
    includeSuffixes: [...(task.includeSuffixes || [])],
    checkByCode: task.checkByCode,
    checkBySize: task.checkBySize,
    checkByName: task.checkByName,
    customRegex: task.customRegex,
    fetchFileDetails: task.fetchFileDetails !== undefined ? task.fetchFileDetails : true,
    scheduleEnabled: task.scheduleEnabled,
    cronExpression: task.cronExpression,
    cloudAccountType: task.cloudAccountType || 'CLOUD115',
    cloudAccountId: task.cloudAccountId || '',
    executionMode: task.executionMode || 'SERVER'
  })
  
    if ((task.cloudDirectories?.length || 0) > 0 && (task.localDirectories?.length || 0) > 0) {
      scanType.value = 'both'
      loadCloudDirNames(task.cloudDirectories, task.cloudAccountType, task.cloudAccountId)
    } else if ((task.cloudDirectories?.length || 0) > 0) {
      scanType.value = 'cloud'
      // 编辑模式触发网盘API名称补全请求，确保显示完整路径
      loadCloudDirNames(task.cloudDirectories, task.cloudAccountType, task.cloudAccountId)
    } else if ((task.localDirectories?.length || 0) > 0) {
      scanType.value = 'local'
    } else {
      scanType.value = 'all'
    }
    taskDialogVisible.value = true
  } else if (action === 'delete') {
    await confirmDialog('确定删除此任务及其所有扫描记录？', '删除任务', { type: 'warning' })
    await duplicateApi.deleteTask(task.id)
    toast.success('任务已删除')
    fetchTasks()
  }
}

const startQuickScan = async () => {
  try {
    const res = await duplicateApi.startScan(null)
    if (res.success) {
      isScanning.value = true
      quickScanDialogVisible.value = false
      toast.success(res.message || '扫描已启动')
    } else {
      toast.error(res.message || '启动扫描失败')
      await fetchTasks()
    }
  } catch (error) {
    console.error('启动扫描失败', error)
  }
}

const emitDuplicatesChanged = () => {
  try {
    window.dispatchEvent(new CustomEvent('duplicates-changed'))
  } catch (e) {
  }
}

const processGroup = async (group) => {
  const keepFileId = group.selectedKeepId
  if (!keepFileId) {
    toast.warning('请选择要保留的文件')
    return
  }
  
  const deleteFileIds = group.files
    .filter(f => f.fileId !== keepFileId)
    .map(f => f.fileId)
  
  try {
    await confirmDialog(
      `将保留 1 个文件，删除 ${deleteFileIds.length} 个文件，确认处理？`,
      '确认处理',
      { type: 'warning' }
    )
    
    let res
    if (selectedTask.value?.executionMode === 'CLIENT' && desktopClient) {
      const localDeleteIds = deleteFileIds.filter(id => String(id).startsWith('local:'))
      if (localDeleteIds.length === 0) {
        toast.warning('客户端混合排重暂不直接删除云端文件，请在云端文件管理中处理')
        return
      }
      res = await duplicateApi.processLocalGroup([keepFileId], localDeleteIds)
    } else {
      res = await duplicateApi.processGroup(group.id, [keepFileId], deleteFileIds)
    }
    if (res.success) {
      toast.success('处理成功')
      if (selectedTask.value?.executionMode === 'CLIENT' && desktopClient) {
        const deleted = new Set(deleteFileIds.filter(id => String(id).startsWith('local:')))
        groups.value = groups.value
          .map(item => item.id === group.id
            ? { ...item, files: (item.files || []).filter(file => !deleted.has(file.fileId)) }
            : item)
          .filter(item => (item.files || []).length > 1)
      } else {
        await fetchGroups()
        await fetchTasks()
      }
      emitDuplicatesChanged()
    }
  } catch (error) {
    if (error !== 'cancel') {
      console.error('处理失败', error)
    }
  }
}

const deleteAllInGroup = async (group) => {
  try {
    await confirmDialog(
      `确定删除该重复组中的所有 ${group.fileCount} 个文件？此操作不可恢复！`,
      '警告',
      { type: 'warning' }
    )
    
    const deleteFileIds = (group.files || []).map(f => f.fileId).filter(Boolean)
    let res
    if (selectedTask.value?.executionMode === 'CLIENT' && desktopClient) {
      const localDeleteIds = deleteFileIds.filter(id => String(id).startsWith('local:'))
      if (localDeleteIds.length === 0) {
        toast.warning('客户端混合排重暂不直接删除云端文件，请在云端文件管理中处理')
        return
      }
      res = await duplicateApi.processLocalGroup([], localDeleteIds)
    } else {
      res = await duplicateApi.deleteAllFilesInGroup(group.id)
    }
    if (res.success) {
      toast.success('已删除该组所有文件')
      if (selectedTask.value?.executionMode === 'CLIENT' && desktopClient) {
        const deleted = new Set(deleteFileIds.filter(id => String(id).startsWith('local:')))
        groups.value = groups.value
          .map(item => item.id === group.id
            ? { ...item, files: (item.files || []).filter(file => !deleted.has(file.fileId)) }
            : item)
          .filter(item => (item.files || []).length > 1)
      } else {
        await fetchGroups()
        await fetchTasks()
      }
      emitDuplicatesChanged()
    }
  } catch (error) {
    if (error !== 'cancel') {
      console.error('删除失败', error)
    }
  }
}

const batchProcess = async () => {
  const allDeleteFileIds = []
  selectedGroups.value.forEach(group => {
    const keepFileId = group.selectedKeepId
    group.files.forEach(f => {
      if (f.fileId !== keepFileId) allDeleteFileIds.push(f.fileId)
    })
  })
  try {
    await confirmDialog(
      `将删除 ${allDeleteFileIds.length} 个文件（跨组），确认继续？`,
      '批量删除',
      { type: 'warning' }
    )
    let res
    if (selectedTask.value?.executionMode === 'CLIENT' && desktopClient) {
      const localDeleteIds = allDeleteFileIds.filter(id => String(id).startsWith('local:'))
      if (localDeleteIds.length === 0) {
        toast.warning('客户端混合排重暂不直接删除云端文件，请在云端文件管理中处理')
        return
      }
      res = await duplicateApi.processLocalGroup([], localDeleteIds)
    } else {
      res = await duplicateApi.batchDeleteSelected(allDeleteFileIds)
    }
    if (res.success) {
      toast.success('批量删除成功')
      if (selectedTask.value?.executionMode === 'CLIENT' && desktopClient) {
        const deleteSet = new Set(allDeleteFileIds.filter(id => String(id).startsWith('local:')))
        groups.value = groups.value
          .map(group => ({
            ...group,
            files: (group.files || []).filter(file => !deleteSet.has(file.fileId))
          }))
          .filter(group => (group.files || []).length > 1)
      } else {
        await fetchGroups()
        await fetchTasks()
      }
      emitDuplicatesChanged()
    }
  } catch (error) {
    if (error !== 'cancel') {
      console.error('批量删除失败', error)
    }
  }
}

const clearAllGroups = async () => {
  try {
    await confirmDialog('确定清空所有重复组记录？（不会删除文件）', '清空记录', { type: 'warning' })
    await duplicateApi.clearAllGroups(selectedTask.value?.id)
    toast.success('已清空所有记录')
    await fetchGroups()
    await fetchTasks()
    emitDuplicatesChanged()
  } catch (error) {
    if (error !== 'cancel') {
      console.error('清空失败', error)
    }
  }
}

const addToWhitelist = async (file) => {
  try {
    await duplicateApi.addToWhitelist(file.fileId, null, file.fileName, '手动添加')
    toast.success('已添加到白名单')
    const savedSelection = saveSelectionState()
    await fetchGroups()
    restoreSelectionState(savedSelection)
    await fetchTasks()
    emitDuplicatesChanged()
  } catch (error) {
    console.error('添加白名单失败', error)
  }
}

const addToBlacklist = async (file, group) => {
  try {
    await duplicateApi.addToBlacklist(file.fileId, file.pickCode, file.fileName, '排重页面手动添加')
    file.blacklisted = true
    group.selected = true
    toast.success('已添加到黑名单')
    const savedSelection = saveSelectionState()
    await fetchGroups()
    restoreSelectionState(savedSelection)
    await fetchTasks()
    emitDuplicatesChanged()
  } catch (error) {
    console.error('添加黑名单失败', error)
  }
}

const batchAddToBlacklist = async () => {
  const groupsToProcess = selectedGroups.value
  if (groupsToProcess.length === 0) return
  try {
    await confirmDialog(
      `确认将所选 ${groupsToProcess.length} 个重复组的所有文件全部加入黑名单？`,
      '批量加黑名单',
      { type: 'warning' }
    )
    const items = []
    for (const group of groupsToProcess) {
      const files = group?.files || []
      for (const f of files) {
        if (f?.fileId) {
          items.push({
            fileId: f.fileId,
            pickCode: f.pickCode,
            fileName: f.fileName,
            reason: '排重页面批量添加'
          })
        }
      }
    }
    if (items.length === 0) {
      toast.warning('没有有效的文件可添加')
      return
    }
    const responses = await duplicateApi.batchAddToBlacklist(items)
    if (responses.every(response => response?.success !== false)) {
      toast.success(`已添加到黑名单：${items.length} 个文件`)
      const savedSelection = saveSelectionState()
      await fetchGroups()
      restoreSelectionState(savedSelection)
      await fetchTasks()
      emitDuplicatesChanged()
    } else {
      toast.error(res?.message || '添加黑名单失败')
    }
  } catch (error) {
    if (error !== 'cancel') {
      console.error('批量加黑名单失败', error)
    }
  }
}

const addGroupToWhitelist = async (group) => {
  const files = group?.files || []
  if (files.length === 0) return
  try {
    await confirmDialog(
      `确认将该重复组的 ${files.length} 个文件全部加入白名单？`,
      '整组白名单',
      { type: 'warning' }
    )
    let ok = 0
    let failed = 0
    const reason = `手动添加(重复组): ${group.baseCode || group.groupKey || group.id}`
    for (const f of files) {
      if (!f?.fileId) {
        failed++
        continue
      }
      try {
        const res = await duplicateApi.addToWhitelist(f.fileId, null, f.fileName, reason)
        if (res?.success) ok++
        else failed++
      } catch (e) {
        failed++
      }
    }
    if (ok > 0) {
      toast.success(`已添加到白名单：${ok} 个${failed ? ('，失败 ' + failed + ' 个') : ''}`)
      const savedSelection = saveSelectionState()
      await fetchGroups()
      restoreSelectionState(savedSelection)
      await fetchTasks()
      emitDuplicatesChanged()
    } else {
      toast.error('添加白名单失败')
    }
  } catch (error) {
    if (error !== 'cancel') {
      console.error('整组白名单失败', error)
    }
  }
}

const batchAddToWhitelist = async () => {
  const groupsToProcess = selectedGroups.value
  if (groupsToProcess.length === 0) return
  try {
    await confirmDialog(
      `确认将所选 ${groupsToProcess.length} 个重复组的所有文件全部加入白名单？`,
      '批量加白名单',
      { type: 'warning' }
    )
    let ok = 0
    let failed = 0
    const reason = '手动添加(批量操作)'
    for (const group of groupsToProcess) {
      const files = group?.files || []
      for (const f of files) {
        if (!f?.fileId) {
          failed++
          continue
        }
        try {
          const res = await duplicateApi.addToWhitelist(f.fileId, null, f.fileName, reason)
          if (res?.success) ok++
          else failed++
        } catch (e) {
          failed++
        }
      }
    }
    if (ok > 0) {
      toast.success(`已添加到白名单：${ok} 个${failed ? ('，失败 ' + failed + ' 个') : ''}`)
      const savedSelection = saveSelectionState()
      await fetchGroups()
      restoreSelectionState(savedSelection)
      await fetchTasks()
      emitDuplicatesChanged()
    } else {
      toast.error('添加白名单失败')
    }
  } catch (error) {
    if (error !== 'cancel') {
      console.error('批量加白名单失败', error)
    }
  }
}

const saveSelectionState = () => {
  const state = new Map()
  groups.value.forEach(g => {
    if (g.id !== undefined) {
      state.set(g.id, { selected: g.selected, selectedKeepId: g.selectedKeepId })
    }
  })
  return state
}

const restoreSelectionState = (state) => {
  if (!state || state.size === 0) return
  groups.value.forEach(g => {
    if (g.id !== undefined && state.has(g.id)) {
      const saved = state.get(g.id)
      g.selected = saved.selected
      g.selectedKeepId = saved.selectedKeepId
    }
  })
}

const addLocalDir = () => {
  const normalized = normalizeLocalDir(localDirInput.value)
  if (!normalized) return
  if (taskForm.localDirectories.includes(normalized)) {
    toast.info('该本地目录已添加')
    localDirInput.value = ''
    return
  }
  taskForm.localDirectories.push(normalized)
  localDirInput.value = ''
}

const normalizeLocalDir = (input) => {
  if (!input) return ''
  let p = String(input).trim()
  if (!p) return ''
  p = p.replace(/[\\/]+$/g, '')
  if (/^[a-zA-Z]:$/.test(p)) p = p + '\\'
  if (/^[a-zA-Z]:\\$/.test(p)) return p.toUpperCase()
  if (p === '/') return '/'
  return p
}

const showLocalDirBrowser = () => {
  selectedLocalBrowseDir.value = ''
  localBrowsePath.value = []
  loadLocalDirectories('')
  localDirBrowserVisible.value = true
}

const loadLocalDirectories = async (path) => {
  try {
    loadingLocalBrowseDirs.value = true
    currentLocalBrowsePath.value = path
    const res = await fileApi.local.list({ path: path || 'root' })
    if (res.success) {
      const list = Array.isArray(res.data) ? res.data : (res.data?.data || [])
      localBrowseDirectories.value = list.filter(item => item.isDir)
    } else {
      toast.error(res.message || '获取本地目录失败')
    }
  } catch (error) {
    console.error('获取本地目录失败', error)
    toast.error('获取本地目录失败')
  } finally {
    loadingLocalBrowseDirs.value = false
  }
}

const enterLocalDir = (dir) => {
  localBrowsePath.value.push({ path: dir.path, name: dir.name })
  loadLocalDirectories(dir.path)
}

const navigateToLocalDir = (path, index) => {
  if (!path) {
    localBrowsePath.value = []
    loadLocalDirectories('')
    return
  }
  if (typeof index === 'number') {
    localBrowsePath.value = localBrowsePath.value.slice(0, index + 1)
  }
  loadLocalDirectories(path)
}

const selectLocalDir = (dir) => {
  selectedLocalBrowseDir.value = dir.path
}

const confirmLocalDirSelection = () => {
  if (!selectedLocalBrowseDir.value) return
  localDirInput.value = selectedLocalBrowseDir.value
  localDirBrowserVisible.value = false
  addLocalDir()
}


const removeLocalDir = (index) => {
  taskForm.localDirectories.splice(index, 1)
}

// 加载云端目录名称
const loadCloudDirNames = async (dirs, cloudAccountType, cloudAccountId) => {
  const dirList = (dirs || []).map(d => normalizeCloudDir(d)).filter(d => d && (d.id || d.path))

  // 处理有 path 无 id 的情况，先获取 ID
  const needResolve = dirList.filter(d => !d.id && d.path)
  for (const dir of needResolve) {
    const k = makeCloudDirCacheKey(dir.path, cloudAccountType, cloudAccountId)
    // 命中缓存则跳过
    if (cloudAccountCache.getDirName(k)) continue
    try {
      const res = await cacheApi.getDirectoryInfo(dir.path, cloudAccountType, cloudAccountId)
      if (res.success && res.data && res.data.file_id) {
        dir.id = res.data.file_id
        cloudAccountCache.setDirName(k, res.data.path || res.data.name || dir.path)
        cloudAccountCache.setDirName(makeCloudDirCacheKey(dir.id, cloudAccountType, cloudAccountId), res.data.path || dir.path)
      } else {
        cloudAccountCache.setDirName(k, dir.path)
      }
    } catch (e) {
      console.warn('解析路径失败:', dir.path, e)
      cloudAccountCache.setDirName(k, dir.path)
    }
  }

  // 现在处理有 id 的情况
  const ids = dirList.map(d => d.id).filter(Boolean)
  const missingIds = [...new Set(ids.filter(id => {
    const k = makeCloudDirCacheKey(id, cloudAccountType, cloudAccountId)
    const cached = cloudAccountCache.getDirName(k)
    return !cached || cached === id
  }))]
  if (missingIds.length === 0) return

  // 并行请求，但限制并发数（简单的分批处理）
  const batchSize = 5
  for (let i = 0; i < missingIds.length; i += batchSize) {
    const batch = missingIds.slice(i, i + batchSize)
    await Promise.all(batch.map(async (dirId) => {
      const k = makeCloudDirCacheKey(dirId, cloudAccountType, cloudAccountId)
      try {
        const res = await cacheApi.getDirectoryInfo(dirId, cloudAccountType, cloudAccountId)
        if (res.success && res.data) {
          cloudAccountCache.setDirName(k, res.data.path || res.data.name || res.data.fn || dirId)
        } else {
          // 获取失败或无数据，保留 ID 作为名称，避免重复请求
          cloudAccountCache.setDirName(k, dirId)
        }
      } catch (e) {
        console.warn('获取目录名称失败:', dirId)
        cloudAccountCache.setDirName(k, dirId) // 失败也标记，避免死循环请求
      }
    }))
  }
}

const isMobile = useIsMobile()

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

// 顶栏刷新：排重任务列表
usePageRefresh(() => fetchTasks())

onMounted(() => {
  console.log('Duplicates view mounted')
  fetchTasks()
  startRateLimitPolling()
  const poll = async () => {
    try {
      const res = await syncApi.getCloud115IssueStatus()
      if (res.success) cloud115IssueStatus.value = res.data || { blocked: false }
    } catch (e) {
    }
  }
  poll()
  if (cloud115IssuePollTimer) clearInterval(cloud115IssuePollTimer)
  cloud115IssuePollTimer = setInterval(poll, 5000)
  fetchProgress()
  pollingTimer = setInterval(fetchProgress, 3000)
  connectWs()
})

onUnmounted(() => {
  stopRateLimitPolling()
  if (cloud115IssuePollTimer) {
    clearInterval(cloud115IssuePollTimer)
    cloud115IssuePollTimer = null
  }
  if (pollingTimer) {
    clearInterval(pollingTimer)
  }
  if (stompClient) {
    try { stompClient.deactivate() } catch (e) {}
    stompClient = null
  }
})

const connectWs = () => {
  stompClient = new Client({
    brokerURL: getWsBaseUrl(),
    reconnectDelay: 2000
  })
  stompClient.onConnect = () => {
    stompClient.subscribe('/topic/duplicate-progress', (msg) => {
      try {
        const data = JSON.parse(msg.body)
        progress.value = data
        isScanning.value = data.status === 'SCANNING' || data.status === 'ANALYZING'
        if (data.taskId) {
          const idx = tasks.value.findIndex(t => t.id === data.taskId)
          if (idx >= 0) {
            const s = data.status === 'COMPLETED' ? 'IDLE' : (data.status === 'PAUSED' ? 'PAUSED' : 'SCANNING')
            tasks.value[idx].status = s
          }
        } else {
          if (data.status === 'COMPLETED') {
            fetchTasks()
          }
        }
      } catch (e) {}
    })
  }
  stompClient.activate()
}
useTaskCreation('Duplicates', showCreateTaskDialog, () => taskForm)
</script>
