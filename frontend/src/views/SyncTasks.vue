<template>
  <div class="sync-tasks page-container">
    <!-- Page Header -->
    <div class="page-header">
      <div class="page-title-section">
        <h1 class="display-hero">同步任务管理</h1>
        <p class="page-subtitle">管理本地与云端的文件同步任务</p>
      </div>
      <div class="page-actions">
        <el-button class="btn-secondary" @click="openSchedulerStatus">
          <LucideIcon name="Activity" size="16" />调度状态
        </el-button>
        <el-button class="btn-secondary" @click="showTemplateManager">
          <LucideIcon name="FileStack" size="16" />模板管理
        </el-button>
        <el-dropdown @command="handleTaskAction" placement="bottom-end">
          <el-button type="primary" class="btn-primary">
            <LucideIcon name="Plus" size="16" />新建任务
            <LucideIcon name="ChevronDown" size="14" style="margin-left: 4px;" />
          </el-button>
          <template #dropdown>
            <el-dropdown-menu>
              <el-dropdown-item command="create">
                <LucideIcon name="Plus" size="14" style="margin-right: 6px;" />新建任务
              </el-dropdown-item>
              <el-dropdown-item command="fromTemplate">
                <LucideIcon name="FileCode" size="14" style="margin-right: 6px;" />从模板创建
              </el-dropdown-item>
              <el-dropdown-item command="import" divided>
                <LucideIcon name="Upload" size="14" style="margin-right: 6px;" />导入配置
              </el-dropdown-item>
            </el-dropdown-menu>
          </template>
        </el-dropdown>
      </div>
    </div>

    <!-- 并发控制栏（弱化显示） -->
    <div class="concurrency-bar">
      <div class="concurrency-info" v-if="concurrencyStatus">
        <span class="concurrency-label">
          <LucideIcon name="Gauge" size="14" />
          并发控制
        </span>
        <span class="concurrency-value">{{ concurrencyStatus.currentRunning }}/{{ concurrencyStatus.maxConcurrent }}</span>
        <el-slider
          v-model="concurrencyConfig.maxConcurrentTasks"
          :min="1"
          :max="10"
          :step="1"
          size="small"
          class="concurrency-slider"
          @change="updateConcurrency"
        />
        <span class="concurrency-waiting" v-if="concurrencyStatus.pendingCount > 0">
          (等待 {{ concurrencyStatus.pendingCount }})
        </span>
      </div>
    </div>

    <!-- 任务列表 -->
    <div class="vercel-card section-card">
      <!-- 风控状态提示 -->
      <div v-if="rateLimitStatus && rateLimitStatus.rateLimited" class="vercel-alert vercel-alert--warning rate-limit-warning">
        <div class="vercel-alert__icon">
          <LucideIcon name="AlertTriangle" size="18" />
        </div>
        <div class="vercel-alert__content">
          <div class="vercel-alert__title">API风控中 - 剩余等待 {{ rateLimitStatus.remainingSeconds }} 秒</div>
          <div class="vercel-alert__description">
            <div class="rate-limit-actions">
              <span>待处理请求: {{ rateLimitStatus.pendingCount }} 个</span>
              <el-button size="small" class="btn-warning" @click="clearRateLimit">手动清除风控</el-button>
              <el-button size="small" class="btn-secondary" @click="clearPendingQueue">清除队列</el-button>
            </div>
          </div>
        </div>
      </div>

      <div v-if="cloud115Blocked" class="vercel-alert vercel-alert--error rate-limit-warning">
        <div class="vercel-alert__icon">
          <LucideIcon name="AlertCircle" size="18" />
        </div>
        <div class="vercel-alert__content">
          <div class="vercel-alert__title">115账号异常</div>
          <div class="vercel-alert__description">已暂停/跳过所有需要115接口的操作，请在手机App完成验证后在系统设置页解除</div>
        </div>
      </div>
      
      <!-- 运行中任务进度展示 -->
      <div v-if="runningProgress" class="running-progress vercel-progress" :class="runningProgress.status.toLowerCase()">
        <div class="vercel-progress__header">
          <div class="vercel-progress__title">
            <LucideIcon v-if="runningProgress.status === 'PAUSED'" name="PauseCircle" size="20" class="status-icon paused" />
            <LucideIcon v-else-if="runningProgress.status === 'ERROR' || runningProgress.status === 'FAILED'" name="XCircle" size="20" class="status-icon error" />
            <LucideIcon v-else name="Loader2" size="20" class="status-icon running" />
            <span>{{ runningProgress.taskName }} - {{ getPhaseLabel(runningProgress.phase) }}</span>
          </div>
          <span class="vercel-progress__value">
            <template v-if="runningProgress.phase === 'DOWNLOADING' || runningProgress.phase === 'UPLOADING'">
              <template v-if="runningProgress.totalBytes > 0">{{ formatFileSize(runningProgress.transferredBytes) }} / {{ formatFileSize(runningProgress.totalBytes) }}</template>
              <template v-else>{{ runningProgress.processedFiles }}/{{ runningProgress.totalFiles }}</template>
            </template>
            <template v-else>{{ runningProgress.processedFiles }}/{{ runningProgress.totalFiles }}</template>
          </span>
        </div>
        <div class="vercel-progress__bar">
          <el-progress 
            :percentage="runningProgress.progressPercent || 0" 
            :status="getProgressStatus(runningProgress.status)" 
            :stroke-width="10"
            :show-text="false"
            class="vercel-progress__inner"
          />
          <span class="vercel-progress__percent">{{ Number(runningProgress.progressPercent || 0).toFixed(1) }}%</span>
        </div>
        <div class="vercel-progress__detail">
          <span v-if="runningProgress.currentFile" class="vercel-tag">当前: {{ runningProgress.currentFile }}</span>
          <span v-if="runningProgress.phase === 'FETCHING_DETAILS'" class="vercel-tag">获取文件信息: {{ runningProgress.fetchedDetails }}/{{ runningProgress.totalToFetch }}</span>
          <span v-if="runningProgress.fetchPhase" class="vercel-tag">{{ runningProgress.fetchPhase }}</span>
          <span v-if="runningProgress.phase === 'DOWNLOADING' && runningProgress.activeDownloads > 0" class="vercel-tag">并行下载: {{ runningProgress.activeDownloads }}/{{ runningProgress.downloadThreads }}</span>
          <span v-if="runningProgress.totalFiles > 0" class="vercel-tag">文件进度: {{ runningProgress.processedFiles }}/{{ runningProgress.totalFiles }}</span>
          <span v-if="runningProgress.totalBytes > 0" class="vercel-tag">总大小: {{ formatFileSize(runningProgress.totalBytes) }}</span>
          <span v-if="runningProgress.transferredBytes > 0" class="vercel-tag">已传输: {{ formatFileSize(runningProgress.transferredBytes) }}</span>
          <span v-if="runningProgress.transferSpeed > 0" class="vercel-tag">速度: {{ formatSpeed(runningProgress.transferSpeed) }}</span>
          <span v-if="runningProgress.estimatedTime && runningProgress.estimatedTime !== '--'" class="vercel-tag">剩余: {{ runningProgress.estimatedTime }}</span>
        </div>
        <!-- 下载文件概览 -->
        <div v-if="runningProgress.fileProgresses?.length || runningProgress.totalFiles > runningProgress.processedFiles" class="file-progress-overview">
          <div class="overview-header" @click="toggleFileOverview">
            <span class="overview-title">下载文件概览</span>
            <span class="overview-count">共 {{ runningProgress.totalFiles }} 个文件，已完成 {{ runningProgress.processedFiles }} 个</span>
            <LucideIcon :name="showFileOverview ? 'ChevronUp' : 'ChevronDown'" size="16" />
          </div>
          <div v-show="showFileOverview" class="file-progress-list">
            <div v-for="file in runningProgress.fileProgresses" :key="file.fileName" class="file-progress-item">
              <div class="file-progress-meta">
                <span class="file-name" :title="file.fileName">{{ truncate(file.fileName, 40) }}</span>
                <span class="file-size">{{ formatFileSize(file.transferredBytes) }} / {{ formatFileSize(file.fileSize) }}</span>
              </div>
              <div class="file-progress-bar">
                <el-progress :percentage="Math.min(100, Math.round(file.percent || 0))" :stroke-width="4" :show-text="false" />
                <span class="file-percent">{{ Math.min(100, Math.round(file.percent || 0)) }}%</span>
              </div>
            </div>
          </div>
        </div>
      </div>
      
      <el-table :data="tasks" style="width: 100%" class="vercel-table task-table hidden-xs-only">
        <el-table-column prop="taskName" label="任务名称" min-width="150" />
        <el-table-column prop="localPath" label="本地路径" min-width="180" show-overflow-tooltip />
        <el-table-column prop="cloudPath" label="云端路径" min-width="180" show-overflow-tooltip />
        <el-table-column label="账号" width="180" show-overflow-tooltip>
          <template #default="{ row }">{{ getTaskAccountText(row) }}</template>
        </el-table-column>
        <el-table-column prop="syncDirection" label="同步方向" width="120">
          <template #default="{ row }">
            <el-tag>{{ getSyncDirectionLabel(row.syncDirection) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="冲突策略" width="160">
          <template #default="{ row }">
            <el-select v-model="row.conflictStrategy" size="small" style="width: 130px;" @change="updateConflictStrategy(row)">
              <el-option v-for="opt in conflictStrategyOptions" :key="opt.value" :label="opt.label" :value="opt.value" />
            </el-select>
          </template>
        </el-table-column>
        <el-table-column prop="syncFrequency" label="频率" width="100">
          <template #default="{ row }">{{ getSyncFrequencyLabel(row.syncFrequency) }}</template>
        </el-table-column>
        <el-table-column prop="status" label="状态" width="100">
          <template #default="{ row }">
            <el-tag :type="getStatusType(getEffectiveStatus(row))">{{ getStatusLabel(getEffectiveStatus(row)) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="enabled" label="启用" width="80">
          <template #default="{ row }">
            <el-switch v-model="row.enabled" @change="toggleTask(row)" />
          </template>
        </el-table-column>
        <el-table-column label="操作" width="200" fixed="right">
          <template #default="{ row }">
            <el-button size="small" @click="editTask(row)" :disabled="getEffectiveStatus(row) === 'RUNNING' || getEffectiveStatus(row) === 'PAUSED'">编辑</el-button>

            <!-- 运行中：暂停 + 停止 -->
            <el-button
              v-if="getEffectiveStatus(row) === 'RUNNING'"
              size="small"
              class="btn-warning-light"
              @click="pauseTask(row)"
            >暂停</el-button>

            <!-- 暂停中：继续 + 停止 -->
            <el-button
              v-if="getEffectiveStatus(row) === 'PAUSED'"
              size="small"
              type="success"
              @click="startTask(row)"
              :disabled="cloud115Blocked"
            >继续</el-button>

            <!-- 停止按钮（运行或暂停时显示） -->
            <el-button
              v-if="getEffectiveStatus(row) === 'RUNNING' || getEffectiveStatus(row) === 'PAUSED'"
              size="small"
              class="btn-danger-light"
              @click="stopTask(row)"
            >停止</el-button>

            <!-- 空闲时：运行按钮 -->
            <el-button
              v-if="getEffectiveStatus(row) !== 'RUNNING' && getEffectiveStatus(row) !== 'PAUSED'"
              size="small"
              type="success"
              @click="startTask(row)"
              :disabled="cloud115Blocked"
            >运行</el-button>

            <el-dropdown style="margin-left: 8px" @command="(cmd) => handleDropdownCommand(cmd, row)">
              <el-button size="small" link style="font-size: 16px; color: var(--el-text-color-regular);">
                <LucideIcon name="MoreVertical" size="18" />
              </el-button>
              <template #dropdown>
                <el-dropdown-menu>
                  <el-dropdown-item command="preview">
                    <LucideIcon name="Eye" size="14" style="margin-right: 6px;" />同步预览
                  </el-dropdown-item>
                  <el-dropdown-item command="createTemplate">
                    <LucideIcon name="FilePlus" size="14" style="margin-right: 6px;" />生成模板
                  </el-dropdown-item>
                  <el-dropdown-item command="export">
                    <LucideIcon name="Download" size="14" style="margin-right: 6px;" />导出配置
                  </el-dropdown-item>
                  <el-dropdown-item command="taskBlacklist">
                    <LucideIcon name="Ban" size="14" style="margin-right: 6px;" />任务黑名单
                  </el-dropdown-item>
                  <el-dropdown-item command="delete" style="color: var(--el-color-danger)">
                    <LucideIcon name="Trash2" size="14" style="margin-right: 6px;" />删除任务
                  </el-dropdown-item>
                </el-dropdown-menu>
              </template>
            </el-dropdown>
          </template>
        </el-table-column>
      </el-table>

      <!-- Mobile Card List -->
      <div class="mobile-task-list hidden-sm-and-up">
          <div v-for="task in tasks" :key="task.id" class="mobile-task-card vercel-card vercel-card--flat">
              <div class="card-header-mobile">
                  <div class="task-title">{{ task.taskName }}</div>
                  <el-switch v-model="task.enabled" @change="toggleTask(task)" size="small" />
              </div>
              <div class="card-content-mobile">
                  <div class="info-row">
                      <span class="label">状态:</span>
                      <el-tag :type="getStatusType(getEffectiveStatus(task))" size="small">{{ getStatusLabel(getEffectiveStatus(task)) }}</el-tag>
                  </div>
                  <div class="info-row">
                      <span class="label">方向:</span>
                      <el-tag size="small">{{ getSyncDirectionLabel(task.syncDirection) }}</el-tag>
                  </div>
                  <div class="info-row">
                      <span class="label">冲突:</span>
                      <el-select v-model="task.conflictStrategy" size="small" style="width: 130px;" @change="updateConflictStrategy(task)">
                        <el-option v-for="opt in conflictStrategyOptions" :key="opt.value" :label="opt.label" :value="opt.value" />
                      </el-select>
                  </div>
                   <div class="info-row">
                      <span class="label">本地:</span>
                      <span class="value">{{ task.localPath }}</span>
                  </div>
                  <div class="info-row">
                      <span class="label">云端:</span>
                      <span class="value">{{ task.cloudPath }}</span>
                  </div>
                  <div class="info-row">
                      <span class="label">账号:</span>
                      <span class="value">{{ getTaskAccountText(task) }}</span>
                  </div>
              </div>
              <div class="card-actions-mobile">
              <el-button 
                v-if="getEffectiveStatus(task) !== 'RUNNING' && getEffectiveStatus(task) !== 'PAUSED'"
                size="small" 
                type="primary" 
                @click="startTask(task)"
              >
                <LucideIcon name="Play" size="14" /> 启动
              </el-button>
              <el-button 
                v-if="getEffectiveStatus(task) === 'PAUSED'"
                size="small" 
                type="success" 
                @click="startTask(task)"
              >
                <LucideIcon name="Play" size="14" /> 恢复
              </el-button>
              <el-button 
                v-if="getEffectiveStatus(task) === 'RUNNING'"
                size="small" 
                class="btn-warning-light" 
                @click="pauseTask(task)"
              >
                <LucideIcon name="Pause" size="14" /> 暂停
              </el-button>
              <el-button 
                v-if="getEffectiveStatus(task) === 'RUNNING' || getEffectiveStatus(task) === 'PAUSED'"
                size="small" 
                class="btn-danger-light" 
                @click="stopTask(task)"
              >
                <LucideIcon name="Square" size="14" /> 停止
              </el-button>
              <el-button size="small" @click="editTask(task)" :disabled="getEffectiveStatus(task) === 'RUNNING' || getEffectiveStatus(task) === 'PAUSED'">
                <LucideIcon name="Pencil" size="14" /> 编辑
              </el-button>
              <el-button size="small" class="btn-danger-light" @click="deleteTask(task)" :disabled="getEffectiveStatus(task) === 'RUNNING' || getEffectiveStatus(task) === 'PAUSED'">
                <LucideIcon name="Trash2" size="14" /> 删除
              </el-button>
              </div>
          </div>
      </div>
    </div>

    <!-- 创建/编辑对话框 - Vercel Design -->
    <el-dialog 
      v-model="dialogVisible" 
      :title="isEdit ? '编辑任务' : '新建任务'" 
      width="760px" 
      :close-on-click-modal="false"
      class="vercel-dialog"
      destroy-on-close
    >
      <el-form :model="taskForm" :rules="formRules" ref="formRef" label-position="top" class="vercel-form">
        <el-tabs v-model="activeTab" class="vercel-tabs">
          <!-- 1. 基础设置 -->
          <el-tab-pane label="基础设置" name="basic">
            <div class="form-section vercel-card vercel-card--flat">
              <div class="form-section__title">基本信息</div>
              <div class="form-grid">
                <el-form-item label="任务名称" prop="taskName">
                  <el-input v-model="taskForm.taskName" placeholder="请输入任务名称" />
                </el-form-item>
                <el-form-item label="启用任务">
                  <el-switch v-model="taskForm.enabled" active-text="启用" inactive-text="禁用" />
                </el-form-item>
              </div>
            </div>
            
            <div class="form-section vercel-card vercel-card--flat">
              <div class="form-section__title">路径配置</div>
              <el-form-item label="本地路径" prop="localPath">
                <LocalPathSelector
                  v-model="taskForm.localPath"
                  placeholder="如: C:/sync-files/videos"
                  dialog-title="选择本地目录"
                />
              </el-form-item>
              
              <div class="form-row">
                <el-form-item label="账号类型" style="flex: 0 0 140px;">
                  <el-select v-model="taskForm.cloudAccountType" style="width: 100%">
                    <el-option label="115网盘" value="CLOUD115" />
                    <el-option label="百度网盘" value="BAIDU_PAN" />
                    <el-option label="对象存储" value="OBJECT_STORAGE" />
                  </el-select>
                </el-form-item>
                <el-form-item label="选择账号" style="flex: 1;">
                  <CloudAccountSelect
                    v-model="taskForm.cloudAccountId"
                    :account-type="taskForm.cloudAccountType"
                    :placeholder="taskForm.cloudAccountType === 'OBJECT_STORAGE' ? '请选择对象存储账号' : '默认账号（可选）'"
                    clearable
                  />
                </el-form-item>
              </div>
              
              <el-form-item label="云端路径" prop="cloudPath">
                <CloudPathSelector
                  v-model="taskForm.cloudDirectories"
                  :account-type="taskForm.cloudAccountType"
                  :account-id="selectedCloudAccountIdParam"
                  :multiple="true"
                  :placeholder="isObjectStorageSelected ? '对象存储 Key 前缀，如：projectA/folder' : '如：/apps/appName/folder 或点击浏览选择'"
                  dialog-title="选择云端目录（支持多选）"
                  selected-label="已选择目录"
                />
              </el-form-item>
            </div>
            
            <div class="form-section vercel-card vercel-card--flat">
              <div class="form-section__title">同步设置</div>
              <el-form-item label="同步方向" prop="syncDirection">
                <div class="custom-selector-group">
                  <div class="selector-item" :class="{ active: taskForm.syncDirection === 'UPLOAD_ONLY' }" @click="taskForm.syncDirection = 'UPLOAD_ONLY'">仅上传</div>
                  <div class="selector-item" :class="{ active: taskForm.syncDirection === 'DOWNLOAD_ONLY' }" @click="taskForm.syncDirection = 'DOWNLOAD_ONLY'">仅下载</div>
                  <div class="selector-item" :class="{ active: taskForm.syncDirection === 'BIDIRECTIONAL' }" @click="taskForm.syncDirection = 'BIDIRECTIONAL'">双向同步</div>
                </div>
              </el-form-item>
            </div>
          </el-tab-pane>

          <!-- 2. 过滤规则 -->
          <el-tab-pane label="过滤规则" name="filters">
            <div class="form-section vercel-card vercel-card--flat">
              <div class="form-section__title">文件过滤</div>
              
              <div class="form-grid" v-if="taskForm.syncDirection !== 'DOWNLOAD_ONLY'">
                <el-form-item label="最大文件大小">
                  <el-input-number v-model="taskForm.maxFileSize" :min="0" :max="102400" placeholder="不限制" style="width: 100%;" controls-position="right" />
                  <div class="form-tip">MB，不同步超过此大小的文件</div>
                </el-form-item>
                <el-form-item label="最小文件大小">
                  <el-input-number v-model="taskForm.minFileSize" :min="0" :max="10240" placeholder="不限制" style="width: 100%;" controls-position="right" />
                  <div class="form-tip">KB，小于此大小的文件将被忽略</div>
                </el-form-item>
              </div>

              <el-form-item label="过滤方式" style="margin-top: 16px;">
                <div class="custom-selector-group">
                  <div class="selector-item" :class="{ active: taskForm.filterMode === 'exclude' }" @click="() => { taskForm.filterMode = 'exclude'; initTreeSelection(); }">排除模式</div>
                  <div class="selector-item" :class="{ active: taskForm.filterMode === 'include' }" @click="() => { taskForm.filterMode = 'include'; initTreeSelection(); }">包含模式</div>
                </div>
                <div class="form-tip inline-tip">{{ taskForm.filterMode === 'exclude' ? '勾选后将不同步这些文件类型' : '勾选后仅同步这些文件类型（不勾选=不过滤）' }}</div>
              </el-form-item>

              <div class="file-type-tree-section">
                <el-tree
                  ref="fileTypeTreeRef"
                  :data="fileTypeTreeData"
                  show-checkbox
                  node-key="id"
                  :default-expand-all="false"
                  @check="handleTreeCheck"
                  class="compact-tree"
                >
                  <template #default="{ node, data }">
                    <span class="tree-node-label">
                      <span>{{ node.label }}</span>
                      <el-tag v-if="data.isCategory" size="small" type="info" effect="plain" style="margin-left: 8px;">{{ data.children.length }}</el-tag>
                    </span>
                  </template>
                </el-tree>
              </div>

              <el-form-item v-if="taskForm.filterMode === 'exclude'" label="排除扩展名" style="margin-top: 16px;">
                <el-input v-model="excludeCustomExtensionsStr" placeholder="用逗号分隔，如: tmp, ds_store" />
                <div class="form-tip">添加上述列表中未包含的扩展名（将不同步）</div>
              </el-form-item>
              <el-form-item v-else label="自定义扩展名" style="margin-top: 16px;">
                <el-input v-model="customExtensionsStr" placeholder="用逗号分隔，如: rmvb, flv, wmv" />
                <div class="form-tip">添加上述列表中未包含的文件类型</div>
              </el-form-item>
            </div>
            
            <div class="form-section vercel-card vercel-card--flat">
              <div class="form-section__title">特定文件选择</div>
              <div class="file-selector-modern">
                <div v-if="taskForm.specificFiles && taskForm.specificFiles.length > 0" class="selected-files-info">
                  <div class="info-main">
                    <LucideIcon name="File" size="20" style="color: var(--color-primary);" />
                    <span class="count">已选择 <strong>{{ taskForm.specificFiles.length }}</strong> 个项目</span>
                  </div>
                  <div class="info-actions">
                    <el-link type="primary" :underline="false" @click="showSelectedFiles = !showSelectedFiles">
                      {{ showSelectedFiles ? '隐藏列表' : '查看列表' }}
                    </el-link>
                    <el-divider direction="vertical" />
                    <el-link type="danger" :underline="false" @click="taskForm.specificFiles = []">清空选择</el-link>
                  </div>
                </div>
                <div v-else class="no-selection-modern">
                  <LucideIcon name="Info" size="24" style="color: var(--color-text-muted);" />
                  <span>未指定文件，将同步整个目录</span>
                </div>
                
                <el-button type="primary" plain @click="openResourceSelector" :disabled="!canOpenResourceSelector" style="margin-top: 12px;">
                  <LucideIcon name="FolderOpen" size="16" style="margin-right: 6px;" />
                  {{ getResourceSelectorBtnText() }}
                </el-button>
                
                <el-collapse-transition>
                  <div v-show="showSelectedFiles && taskForm.specificFiles && taskForm.specificFiles.length > 0" class="selected-files-tags">
                    <el-scrollbar max-height="120px">
                      <div class="tags-container">
                        <el-tag v-for="(file, idx) in taskForm.specificFiles" :key="idx" closable @close="removeFile(idx)" type="info" effect="plain">
                          {{ file }}
                        </el-tag>
                      </div>
                    </el-scrollbar>
                  </div>
                </el-collapse-transition>
              </div>
            </div>
          </el-tab-pane>

          <!-- 3. 115 同步 -->
          <el-tab-pane v-if="taskForm.cloudAccountType === 'CLOUD115' && taskForm.syncDirection !== 'UPLOAD_ONLY'" label="115 同步" name="cloud115">
            <div class="form-section vercel-card vercel-card--flat">
              <div class="form-section__title">115 分类轮换同步</div>
              <div class="form-tip-block" style="margin-bottom: 12px;">启用后，系统会自动同步指定分类的最新文件，并删除本地超出保留范围的旧文件，始终保持总量一致。</div>

              <el-form-item label="启用分类轮换">
                <div class="switch-with-tip">
                  <el-switch v-model="taskForm.categoryFilterEnabled" active-text="启用" inactive-text="关闭" />
                  <div class="form-tip">仅支持递归下载模式，文件夹打包模式会自动降级</div>
                </div>
              </el-form-item>

              <template v-if="taskForm.categoryFilterEnabled">
                <div class="form-grid">
                  <el-form-item label="文件分类">
                    <el-select v-model="taskForm.categoryCode" style="width: 100%;">
                      <el-option label="文档" value="1" />
                      <el-option label="图片" value="2" />
                      <el-option label="音乐" value="3" />
                      <el-option label="视频" value="4" />
                      <el-option label="压缩包" value="5" />
                      <el-option label="应用" value="6" />
                      <el-option label="书籍" value="7" />
                    </el-select>
                  </el-form-item>

                  <el-form-item label="限制类型">
                    <div class="custom-selector-group">
                      <div class="selector-item" :class="{ active: taskForm.categoryFilterType === 'COUNT' }" @click="taskForm.categoryFilterType = 'COUNT'">按数量</div>
                      <div class="selector-item" :class="{ active: taskForm.categoryFilterType === 'SIZE' }" @click="taskForm.categoryFilterType = 'SIZE'">按容量</div>
                    </div>
                  </el-form-item>

                  <el-form-item :label="taskForm.categoryFilterType === 'COUNT' ? '保留数量' : '保留容量'">
                    <el-input-number v-model="taskForm.categoryLimitValue" :min="1" style="width: 100%;" controls-position="right" />
                    <div class="form-tip">{{ taskForm.categoryFilterType === 'COUNT' ? '个' : 'GB' }}</div>
                  </el-form-item>

                  <el-form-item label="排序字段">
                    <el-select v-model="taskForm.categorySortField" style="width: 100%;">
                      <el-option label="更新时间" value="user_utime" />
                      <el-option label="文件名" value="file_name" />
                      <el-option label="文件大小" value="file_size" />
                    </el-select>
                  </el-form-item>

                  <el-form-item label="排序方向">
                    <div class="custom-selector-group">
                      <div class="selector-item" :class="{ active: !taskForm.categorySortAsc }" @click="taskForm.categorySortAsc = false">降序（最新/最大在前）</div>
                      <div class="selector-item" :class="{ active: taskForm.categorySortAsc }" @click="taskForm.categorySortAsc = true">升序（最旧/最小在前）</div>
                    </div>
                  </el-form-item>
                </div>

                <div class="vercel-alert vercel-alert--warning" style="margin-top: 12px;">
                  <div class="vercel-alert__icon"><LucideIcon name="AlertTriangle" size="18" /></div>
                  <div class="vercel-alert__content">
                    双向同步模式下启用分类轮换时，本地独有的文件将<strong>不会上传</strong>到云端，系统会以云端文件列表为准进行同步。
                  </div>
                </div>

                <el-form-item label="SHA1 校验" style="margin-top: 16px;">
                  <div class="switch-with-tip">
                    <el-switch v-model="taskForm.hashCompareEnabled" active-text="启用" inactive-text="关闭" />
                    <div class="form-tip">默认按文件名和大小跳过已存在文件，启用后再比对 SHA1</div>
                  </div>
                </el-form-item>
              </template>
            </div>
          </el-tab-pane>

          <!-- 4. 高级设置 -->
          <el-tab-pane label="高级设置" name="advanced">
            <div class="form-section vercel-card vercel-card--flat">
              <div class="form-section__title">定时任务</div>
              <el-form-item label="同步频率" prop="syncFrequency">
                <CronScheduler
                  v-model="taskForm.cronExpression"
                  v-model:frequency="taskForm.syncFrequency"
                  compact
                  show-interval
                  :default-expanded="false"
                />
              </el-form-item>
            </div>

            <div class="form-section vercel-card vercel-card--flat">
              <div class="form-section__title">冲突处理</div>
              <el-form-item label="冲突策略">
                <div class="custom-selector-group">
                  <div class="selector-item" :class="{ active: taskForm.conflictStrategy === 'AUTO_RENAME' }" @click="taskForm.conflictStrategy = 'AUTO_RENAME'">自动重命名</div>
                  <div class="selector-item" :class="{ active: taskForm.conflictStrategy === 'OVERWRITE_CLOUD' }" @click="taskForm.conflictStrategy = 'OVERWRITE_CLOUD'">覆盖远程</div>
                  <div class="selector-item" :class="{ active: taskForm.conflictStrategy === 'KEEP_CLOUD' }" @click="taskForm.conflictStrategy = 'KEEP_CLOUD'">保留远程</div>
                </div>
              </el-form-item>
              <div class="form-tip-block" style="margin-top: 8px; margin-bottom: 16px;">{{ getConflictStrategyDesc(taskForm.conflictStrategy) }}</div>
            </div>

            <div class="form-section vercel-card vercel-card--flat">
              <div class="form-section__title">传输设置</div>
              
              <div class="form-grid" v-if="taskForm.syncDirection !== 'DOWNLOAD_ONLY'">
                <el-form-item label="上传速度限制">
                  <el-input-number v-model="taskForm.uploadSpeedLimit" :min="0" :max="102400" placeholder="不限制" style="width: 100%;" controls-position="right" />
                  <div class="form-tip">KB/s，限制单个文件的上传速度</div>
                </el-form-item>
                <el-form-item label="实时同步">
                  <div class="switch-with-tip">
                    <el-switch v-model="taskForm.realTimeSync" active-text="启用" inactive-text="关闭" />
                    <div class="form-tip">监控本地文件变化，立即同步到云端</div>
                  </div>
                </el-form-item>
              </div>
              
              <div v-if="taskForm.syncDirection !== 'UPLOAD_ONLY'" style="margin-top: 16px;">
                <div class="form-row">
                  <el-form-item label="下载方式" style="flex: 1; margin-bottom: 0;">
                    <div class="custom-selector-group">
                      <div class="selector-item" :class="{ active: taskForm.downloadMode === 'FOLDER_PACK' }" @click="taskForm.downloadMode = 'FOLDER_PACK'">文件夹打包</div>
                      <div class="selector-item" :class="{ active: taskForm.downloadMode === 'RECURSIVE_FILES' }" @click="taskForm.downloadMode = 'RECURSIVE_FILES'">递归下载</div>
                    </div>
                  </el-form-item>
                  <el-form-item v-if="taskForm.downloadMode === 'RECURSIVE_FILES'" label="下载线程数" style="flex: 0 0 140px; margin-bottom: 0;">
                    <el-input-number v-model="taskForm.downloadThreads" :min="1" :max="10" style="width: 100%;" controls-position="right" />
                    <div class="form-tip">建议 1-5</div>
                  </el-form-item>
                </div>
                <div class="form-tip-block" style="margin-top: 8px;">{{ taskForm.downloadMode === 'FOLDER_PACK' ? '速度快，但不支持增量同步' : '支持跳过本地已存在文件，实现增量同步' }}</div>
              </div>
            </div>

            <div class="form-section vercel-card vercel-card--flat">
              <div class="form-section__title">删除同步</div>
              <div class="form-grid">
                <el-form-item label="删除同步">
                  <div class="switch-with-tip">
                    <el-switch v-model="taskForm.deleteSyncEnabled" active-text="启用" inactive-text="关闭" />
                    <div class="form-tip">本地删除的文件会同步删除云端</div>
                  </div>
                </el-form-item>
                <el-form-item v-if="taskForm.deleteSyncEnabled" label="保留云端版本">
                  <div class="switch-with-tip">
                    <el-switch v-model="taskForm.keepCloudOnLocalDelete" active-text="保留" inactive-text="删除" />
                    <div class="form-tip">本地删除时是否保留云端文件</div>
                  </div>
                </el-form-item>
              </div>
            </div>
          </el-tab-pane>
        </el-tabs>
      </el-form>
      <template #footer>
        <div class="dialog-footer">
          <el-button @click="dialogVisible = false" class="btn-secondary" size="large">取消</el-button>
          <el-button type="primary" @click="submitForm" :loading="submitting" class="btn-primary" size="large">
            {{ isEdit ? '保存修改' : '创建任务' }}
          </el-button>
        </div>
      </template>
    </el-dialog>
    
    <el-dialog v-model="resourceSelectorVisible" :title="resourceSelectorTitle" width="760px" class="vercel-dialog">
      <div class="resource-tree-dialog">
        <div class="vercel-alert vercel-alert--info" style="margin-bottom: 16px;">
          <div class="vercel-alert__icon"><LucideIcon name="Info" size="18" /></div>
          <div class="vercel-alert__content">根目录：{{ resourceSelectorRoot || '未设置' }}</div>
        </div>

        <div class="resource-tree-toolbar">
          <el-switch v-model="includeChildrenByDefault" active-text="勾选文件夹默认包含子项" inactive-text="勾选文件夹不联动" />
          <div class="toolbar-actions">
            <el-button size="small" @click="selectAllResources">全选</el-button>
            <el-button size="small" @click="invertLoadedResources">反选</el-button>
            <el-button size="small" @click="clearResourceSelection">清除选择</el-button>
          </div>
        </div>

        <div class="resource-tree-body" v-loading="loadingResourceTree">
          <el-tree
            ref="resourceTreeRef"
            :data="resourceTreeData"
            node-key="key"
            :props="resourceTreeProps"
            show-checkbox
            lazy
            :load="loadResourceTreeNode"
            :check-strictly="!includeChildrenByDefault"
            @check="handleResourceTreeCheck"
          >
            <template #default="{ data }">
              <div class="resource-tree-node">
                <LucideIcon v-if="data.isDir" name="FolderOpen" size="18" class="node-icon" style="color: #f59e0b;" />
                <LucideIcon v-else name="File" size="18" class="node-icon" style="color: #6b7280;" />
                <span class="node-name">{{ data.label }}</span>
                <span v-if="!data.isDir && data.size != null" class="node-size">{{ formatFileSize(data.size) }}</span>
              </div>
            </template>
          </el-tree>
        </div>

        <div class="resource-tree-stats">
          <span v-if="selectionStatsLoading" class="vercel-text-secondary">统计中…</span>
          <span v-else class="vercel-text-secondary">已选文件：<strong>{{ selectionStats.fileCount }}</strong>，总大小：<strong>{{ formatFileSize(selectionStats.totalBytes) }}</strong></span>
        </div>
      </div>
      <template #footer>
        <div class="dialog-footer">
          <el-button @click="resourceSelectorVisible = false" class="btn-secondary">取消</el-button>
          <el-button type="primary" @click="confirmResourceSelection" class="btn-primary">确定</el-button>
        </div>
      </template>
    </el-dialog>


    
    <!-- 文件选择对话框 -->
    <el-dialog v-model="fileSelectorVisible" title="选择云端文件" width="700px" class="vercel-dialog">
      <div class="file-selector-dialog">
        <div class="vercel-alert vercel-alert--info" style="margin-bottom: 16px;">
          <div class="vercel-alert__icon"><LucideIcon name="Info" size="18" /></div>
          <div class="vercel-alert__content">当前目录: {{ taskForm.cloudPath || '未设置' }}</div>
        </div>
        <div v-loading="loadingFiles" style="min-height: 300px;">
          <div v-if="availableFiles.length === 0" style="text-align: center; padding: 60px 0; color: #909399;">
            该目录下没有文件
          </div>
          <el-checkbox-group v-else v-model="selectedFilesTemp" style="display: flex; flex-direction: column;">
            <el-checkbox v-for="file in availableFiles" :key="file.fid" :label="file.fn" style="margin: 8px 0;">
              <div style="display: flex; align-items: center;">
                <span style="flex: 1;">{{ file.fn }}</span>
                <span style="color: #909399; font-size: 12px;">{{ formatFileSize(file.fs) }}</span>
              </div>
            </el-checkbox>
          </el-checkbox-group>
        </div>
        <div v-if="availableFiles.length > 0" style="margin-top: 16px; padding-top: 12px; border-top: 1px solid #ebeef5;">
          <el-button size="small" @click="selectedFilesTemp = availableFiles.map(f => f.fn)">全选</el-button>
          <el-button size="small" @click="selectedFilesTemp = []">清空</el-button>
          <span style="margin-left: 12px; color: #606266;">已选择 {{ selectedFilesTemp.length }} / {{ availableFiles.length }}</span>
        </div>
      </div>
      <template #footer>
        <el-button @click="fileSelectorVisible = false">取消</el-button>
        <el-button type="primary" @click="confirmFileSelection">确定 ({{ selectedFilesTemp.length }})</el-button>
      </template>
    </el-dialog>
    


    <!-- 同步预览对话框 -->
    <el-dialog
      v-model="previewDialogVisible"
      title="同步预览"
      width="800px"
      class="vercel-dialog"
    >
      <div v-loading="previewLoading" class="preview-content">
        <div v-if="previewData" class="preview-stats">
          <el-row :gutter="16">
            <el-col :span="6">
              <div class="stat-card">
                <div class="stat-value upload">{{ previewData.stats?.uploadCount || 0 }}</div>
                <div class="stat-label">待上传</div>
                <div class="stat-size" v-if="previewData.stats?.uploadBytes">{{ formatFileSize(previewData.stats.uploadBytes) }}</div>
              </div>
            </el-col>
            <el-col :span="6">
              <div class="stat-card">
                <div class="stat-value download">{{ previewData.stats?.downloadCount || 0 }}</div>
                <div class="stat-label">待下载</div>
                <div class="stat-size" v-if="previewData.stats?.downloadBytes">{{ formatFileSize(previewData.stats.downloadBytes) }}</div>
              </div>
            </el-col>
            <el-col :span="6">
              <div class="stat-card">
                <div class="stat-value delete">{{ previewData.stats?.deleteCount || 0 }}</div>
                <div class="stat-label">待删除</div>
                <div class="stat-size" v-if="previewData.stats?.deleteBytes">{{ formatFileSize(previewData.stats.deleteBytes) }}</div>
              </div>
            </el-col>
            <el-col :span="6">
              <div class="stat-card">
                <div class="stat-value skip">{{ previewData.stats?.skipCount || 0 }}</div>
                <div class="stat-label">跳过</div>
              </div>
            </el-col>
          </el-row>
        </div>

        <el-tabs v-if="previewData" class="preview-tabs">
          <el-tab-pane :label="`待上传 (${previewData.toUpload?.length || 0})`">
            <el-table :data="previewData.toUpload || []" height="300" size="small">
              <el-table-column prop="fileName" label="文件名" min-width="200" show-overflow-tooltip />
              <el-table-column prop="filePath" label="路径" min-width="250" show-overflow-tooltip />
              <el-table-column prop="fileSize" label="大小" width="100">
                <template #default="{ row }">{{ formatFileSize(row.fileSize) }}</template>
              </el-table-column>
            </el-table>
          </el-tab-pane>
          <el-tab-pane :label="`待下载 (${previewData.toDownload?.length || 0})`">
            <el-table :data="previewData.toDownload || []" height="300" size="small">
              <el-table-column prop="fileName" label="文件名" min-width="200" show-overflow-tooltip />
              <el-table-column prop="filePath" label="路径" min-width="250" show-overflow-tooltip />
              <el-table-column prop="fileSize" label="大小" width="100">
                <template #default="{ row }">{{ formatFileSize(row.fileSize) }}</template>
              </el-table-column>
            </el-table>
          </el-tab-pane>
          <el-tab-pane :label="`待删除 (${previewData.toDelete?.length || 0})`">
            <el-table :data="previewData.toDelete || []" height="300" size="small">
              <el-table-column prop="fileName" label="文件名" min-width="200" show-overflow-tooltip />
              <el-table-column prop="filePath" label="路径" min-width="250" show-overflow-tooltip />
            </el-table>
          </el-tab-pane>
          <el-tab-pane :label="`跳过 (${previewData.toSkip?.length || 0})`">
            <el-table :data="previewData.toSkip || []" height="300" size="small">
              <el-table-column prop="fileName" label="文件名" min-width="200" show-overflow-tooltip />
              <el-table-column prop="filePath" label="路径" min-width="250" show-overflow-tooltip />
              <el-table-column prop="reason" label="原因" min-width="150" />
            </el-table>
          </el-tab-pane>
        </el-tabs>
      </div>
    </el-dialog>

    <!-- 任务黑名单对话框 -->
    <el-dialog
      v-model="taskBlacklistDialogVisible"
      title="任务黑名单"
      width="700px"
      class="vercel-dialog"
    >
      <div class="task-blacklist-header">
        <el-input
          v-model="taskBlacklistKeyword"
          placeholder="搜索文件名、番号..."
          style="width: 300px"
          clearable
          @keyup.enter="fetchTaskBlacklist"
        >
          <template #append>
            <el-button @click="fetchTaskBlacklist">
              <LucideIcon name="Search" size="14" />
            </el-button>
          </template>
        </el-input>
      </div>
      <el-table
        v-loading="taskBlacklistLoading"
        :data="taskBlacklistData"
        height="400"
        size="small"
        class="vercel-table"
      >
        <el-table-column prop="fileName" label="文件名" min-width="200" show-overflow-tooltip>
          <template #default="{ row }">
            <div class="file-cell">
              <LucideIcon name="File" size="16" class="file-icon" />
              <span>{{ row.fileName }}</span>
            </div>
          </template>
        </el-table-column>
        <el-table-column prop="baseCode" label="番号" width="120">
          <template #default="{ row }">
            <el-tag v-if="row.baseCode" size="small" type="info">{{ row.baseCode }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="reason" label="原因" min-width="150" show-overflow-tooltip />
        <el-table-column prop="createdAt" label="添加时间" width="160">
          <template #default="{ row }">{{ formatDate(row.createdAt) }}</template>
        </el-table-column>
        <el-table-column label="操作" width="80" align="center">
          <template #default="{ row }">
            <el-button size="small" class="btn-icon-delete" @click="removeFromTaskBlacklist(row.id)" circle>
              <LucideIcon name="X" size="14" />
            </el-button>
          </template>
        </el-table-column>
      </el-table>
    </el-dialog>

    <el-drawer v-model="schedulerDrawerVisible" title="调度状态" size="720px" class="vercel-drawer">
      <div v-if="schedulerStatus?.quartz?.error" class="vercel-alert vercel-alert--error" style="margin-bottom: 16px;">
        <div class="vercel-alert__icon"><LucideIcon name="AlertCircle" size="18" /></div>
        <div class="vercel-alert__content">{{ schedulerStatus.quartz.error }}</div>
      </div>
      <el-descriptions v-if="schedulerStatus?.quartz" :column="2" border style="margin-bottom: 12px;">
        <el-descriptions-item label="调度器名称">{{ schedulerStatus.quartz.schedulerName }}</el-descriptions-item>
        <el-descriptions-item label="实例ID">{{ schedulerStatus.quartz.schedulerInstanceId }}</el-descriptions-item>
        <el-descriptions-item label="已启动">{{ schedulerStatus.quartz.started ? '是' : '否' }}</el-descriptions-item>
        <el-descriptions-item label="待机模式">{{ schedulerStatus.quartz.standbyMode ? '是' : '否' }}</el-descriptions-item>
      </el-descriptions>
      <el-descriptions v-if="schedulerStatus?.counts" :column="3" border style="margin-bottom: 12px;">
        <el-descriptions-item label="同步 启用/已调度">{{ schedulerStatus.counts.syncEnabled }}/{{ schedulerStatus.counts.syncScheduled }}</el-descriptions-item>
        <el-descriptions-item label="STRM(视频) 启用/已调度">{{ schedulerStatus.counts.videoStrmEnabled }}/{{ schedulerStatus.counts.videoStrmScheduled }}</el-descriptions-item>
        <el-descriptions-item label="排重 启用/已调度">{{ schedulerStatus.counts.duplicateEnabled }}/{{ schedulerStatus.counts.duplicateScheduled }}</el-descriptions-item>
      </el-descriptions>

      <el-table :data="schedulerStatus?.triggers || []" size="small" style="width: 100%" v-loading="schedulerLoading">
        <el-table-column prop="jobGroup" label="任务组" width="140" />
        <el-table-column prop="jobKey" label="任务" width="180" show-overflow-tooltip />
        <el-table-column prop="triggerGroup" label="触发器组" width="140" />
        <el-table-column prop="triggerKey" label="触发器" width="180" show-overflow-tooltip />
        <el-table-column prop="state" label="状态" width="110">
          <template #default="{ row }">
            <el-tag :type="getTriggerStateType(row.state)" size="small">{{ getTriggerStateLabel(row.state) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="nextFireTime" label="下次执行" width="190" />
        <el-table-column prop="previousFireTime" label="上次执行" width="190" />
        <el-table-column prop="cron" label="Cron表达式" min-width="180" show-overflow-tooltip />
      </el-table>
    </el-drawer>

    <!-- 模板管理对话框 -->
    <el-dialog
      v-model="templateManagerVisible"
      title="同步模板管理"
      width="900px"
      class="vercel-dialog"
    >
      <div class="template-manager">
        <div class="template-header">
          <el-input
            v-model="templateSearchKeyword"
            placeholder="搜索模板名称..."
            style="width: 300px"
            clearable
            @keyup.enter="fetchTemplates"
          >
            <template #append>
              <el-button @click="fetchTemplates">
                <LucideIcon name="Search" size="14" />
              </el-button>
            </template>
          </el-input>
        </div>
        
        <el-table :data="templateList" v-loading="templateLoading" size="small">
          <el-table-column prop="name" label="模板名称" min-width="200" show-overflow-tooltip />
          <el-table-column prop="description" label="描述" min-width="250" show-overflow-tooltip />
          <el-table-column label="变量" min-width="200">
            <template #default="{ row }">
              <el-tag v-for="v in row.variables" :key="v" size="small" style="margin-right: 4px;">{{ v }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column prop="createdAt" label="创建时间" width="170">
            <template #default="{ row }">{{ formatDate(row.createdAt) }}</template>
          </el-table-column>
          <el-table-column label="操作" width="200" fixed="right">
            <template #default="{ row }">
              <el-button size="small" @click="createTaskFromTemplate(row)">
                <LucideIcon name="Plus" size="14" />创建任务
              </el-button>
              <el-button size="small" class="btn-danger-light" @click="deleteTemplateConfirm(row)">
                <LucideIcon name="Trash2" size="14" />
              </el-button>
            </template>
          </el-table-column>
        </el-table>
      </div>
    </el-dialog>

    <!-- 从模板创建任务对话框 -->
    <el-dialog
      v-model="createFromTemplateVisible"
      title="从模板创建任务"
      width="600px"
      class="vercel-dialog"
    >
      <div class="create-from-template">
        <el-form label-position="top">
          <el-form-item label="选择模板" required>
            <el-select v-model="selectedTemplateId" style="width: 100%" @change="onTemplateSelect">
              <el-option
                v-for="t in templateList"
                :key="t.id"
                :label="t.name"
                :value="t.id"
              />
            </el-select>
          </el-form-item>
          
          <div v-if="selectedTemplate?.variables?.length > 0" class="template-variables">
            <h4>模板变量</h4>
            <el-form-item v-for="v in selectedTemplate.variables" :key="v" :label="v">
              <el-input v-model="templateVariables[v]" :placeholder="`请输入 ${v}`" />
            </el-form-item>
          </div>
        </el-form>
      </div>
      <template #footer>
        <el-button @click="createFromTemplateVisible = false">取消</el-button>
        <el-button type="primary" @click="submitCreateFromTemplate" :loading="creatingFromTemplate">
          创建任务
        </el-button>
      </template>
    </el-dialog>

    <!-- 导入配置对话框 -->
    <el-dialog
      v-model="importDialogVisible"
      title="导入同步任务配置"
      width="500px"
      class="vercel-dialog"
    >
      <div class="import-config">
        <el-upload
          drag
          :auto-upload="false"
          :limit="1"
          :on-change="onImportFileSelected"
          :on-remove="onImportFileRemoved"
          accept=".json"
        >
          <LucideIcon name="UploadCloud" size="24" />
          <div class="el-upload__text">拖拽配置文件到这里，或点击选择</div>
          <div class="el-upload__tip">支持导入单个任务或批量任务的 JSON 配置文件</div>
        </el-upload>
      </div>
      <template #footer>
        <el-button @click="importDialogVisible = false">取消</el-button>
        <el-button type="primary" @click="submitImport" :loading="importing" :disabled="!importFile">
          导入
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { ref, reactive, computed, watch, onMounted, onUnmounted, nextTick } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import LucideIcon from '@/components/LucideIcon'
import CloudAccountSelect from '@/components/common/AccountSelector/CloudAccountSelect.vue'
import CloudPathSelector from '@/components/common/PathSelector/CloudPathSelector.vue'
import LocalPathSelector from '@/components/common/LocalPathSelector/LocalPathSelector.vue'
import CronScheduler from '@/components/common/CronScheduler/CronScheduler.vue'
import { syncApi } from '@/api/sync'
import { schedulerApi } from '@/api/scheduler'
import { formatDate } from '@/utils/format'
import { cacheApi } from '@/api/cache'
import { fileApi } from '@/api/files'
import { objectStorageApi } from '@/api/objectStorage'
import { baiduPanFileApi } from '@/api/baiduPan'
import { useCloudAccountCacheStore } from '@/stores/cloudAccountCache'
import { isDesktopClient } from '@/utils/desktopRuntime'
import { isWindowsPath, stripWindowsVerbatimPrefix } from '@/utils/path'

const cloudAccountCache = useCloudAccountCacheStore()
const desktopClient = isDesktopClient()

const tasks = ref([])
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
      ElMessage.error(res.message || '获取调度状态失败')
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
        ElMessage.error(res.message || '获取本地内容失败')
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
        ElMessage.error(res.message || '获取云端内容失败')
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
    ElMessage.success('将同步整个目录')
  } else {
    ElMessage.success(`已选择 ${rules.length} 个规则`)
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
    ElMessage.success('冲突策略已更新（运行时生效）')
  } catch (error) {
    ElMessage.error('更新冲突策略失败')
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
        ElMessage.warning('请选择对象存储账号')
        return
      }
      const n = Number(taskForm.cloudAccountId)
      if (!Number.isFinite(n)) {
        ElMessage.warning('对象存储账号 ID 无效')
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
      ElMessage.success('更新成功')
    } else {
      const res = await syncApi.createTask(data)
      savedTask = res.data || data
      ElMessage.success('创建成功')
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
    await ElMessageBox.confirm('确定要删除该任务吗？', '确认删除', { type: 'warning' })
    if (isClientExecutionTask(task) && desktopClient) {
      await syncApi.unwatchClientSync(task.id)
    }
    await syncApi.deleteTask(task.id)
    ElMessage.success('删除成功')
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
    ElMessage.warning(message || fallback)
    return
  }
  ElMessage.error(message || fallback)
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
          ElMessage.success(resumed.message || '任务已恢复')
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
      ElMessage.success(res.message || '任务已启动')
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
    ElMessage.success('任务已停止')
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
    ElMessage.success('任务已暂停')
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
    ElMessage.success(task.enabled ? '任务已启用' : '任务已禁用')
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
const isMobile = ref(false)

onMounted(async () => {
  isMobile.value = window.innerWidth <= 768
  window.addEventListener('resize', () => {
      isMobile.value = window.innerWidth <= 768
  })
  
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
      ElMessage.success('并发配置已更新')
      await fetchConcurrencyStatus()
    } else {
      ElMessage.error(res.message || '更新失败')
    }
  } catch (error) {
    console.error('更新并发配置失败', error)
    ElMessage.error('更新失败')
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
    ElMessage.success('风控状态已清除')
    fetchRateLimitStatus()
  } catch (error) {
    console.error('清除风控失败', error)
  }
}

const clearPendingQueue = async () => {
  try {
    const res = await syncApi.clearPendingQueue()
    if (res.success) {
      ElMessage.success(res.message)
      fetchRateLimitStatus()
    }
  } catch (error) {
    console.error('清除队列失败', error)
  }
}

// 文件选择相关方法
const showFileSelector = async () => {
  if (!taskForm.cloudPath) {
    ElMessage.warning('请先设置云端路径')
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
      ElMessage.error(res.message || '获取文件列表失败')
    }
  } catch (error) {
    console.error('获取文件列表失败', error)
    ElMessage.error('获取文件列表失败')
  } finally {
    loadingFiles.value = false
  }
}

const confirmFileSelection = () => {
  taskForm.specificFiles = [...selectedFilesTemp.value]
  fileSelectorVisible.value = false
  ElMessage.success(`已选择 ${taskForm.specificFiles.length} 个文件`)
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
      ElMessage.error(res.message || '预览失败')
      previewDialogVisible.value = false
    }
  } catch (error) {
    console.error('预览失败', error)
    ElMessage.error('预览失败')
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
      ElMessage.success('模板创建成功')
    } else {
      ElMessage.error(res.message || '创建模板失败')
    }
  } catch (error) {
    console.error('创建模板失败', error)
    ElMessage.error('创建模板失败')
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
      ElMessage.success('配置导出成功')
    }
  } catch (error) {
    console.error('导出失败', error)
    ElMessage.error('导出失败')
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
      ElMessage.error(res.message || '获取模板列表失败')
    }
  } catch (error) {
    console.error('获取模板列表失败', error)
    ElMessage.error('获取模板列表失败')
  } finally {
    templateLoading.value = false
  }
}

const deleteTemplateConfirm = async (template) => {
  try {
    await ElMessageBox.confirm(`确定删除模板 "${template.name}" 吗？`, '确认删除', {
      type: 'warning'
    })
    const { templatesApi } = await import('@/api/templates')
    const res = await templatesApi.deleteTemplate(template.id)
    if (res.success) {
      ElMessage.success('模板删除成功')
      await fetchTemplates()
    } else {
      ElMessage.error(res.message || '删除失败')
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
    ElMessage.warning('请选择模板')
    return
  }
  creatingFromTemplate.value = true
  try {
    const { templatesApi } = await import('@/api/templates')
    const res = await templatesApi.createTaskFromTemplate(selectedTemplateId.value, templateVariables.value)
    if (res.success) {
      ElMessage.success('任务创建成功')
      createFromTemplateVisible.value = false
      await fetchTasks()
    } else {
      ElMessage.error(res.message || '创建任务失败')
    }
  } catch (error) {
    console.error('创建任务失败', error)
    ElMessage.error('创建任务失败')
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
    ElMessage.warning('请选择配置文件')
    return
  }
  importing.value = true
  try {
    const text = await importFile.value.text()
    const config = JSON.parse(text)
    const res = await syncApi.importTasks(config)
    if (res.success) {
      ElMessage.success('配置导入成功')
      importDialogVisible.value = false
      await fetchTasks()
    } else {
      ElMessage.error(res.message || '导入失败')
    }
  } catch (error) {
    console.error('导入失败', error)
    ElMessage.error('导入失败：' + error.message)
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
    await ElMessageBox.confirm('确定从黑名单中移除该文件？', '确认', { type: 'warning' })
    const res = await syncApi.removeFromFilterList(id)
    if (res.success) {
      ElMessage.success('移除成功')
      await fetchTaskBlacklist()
    }
  } catch (error) {
    if (error !== 'cancel') {
      console.error('移除失败', error)
    }
  }
}

</script>

<style lang="scss" scoped>
// Vercel Design System Styles
.sync-tasks {
  // Page Header
  .page-header {
    display: flex;
    justify-content: space-between;
    align-items: flex-start;
    margin-bottom: 24px;
    gap: 16px;

    @media (max-width: 768px) {
      flex-direction: column;
      gap: 16px;
    }

    .page-title-section {
      flex: 1;
    }

    .page-subtitle {
      color: var(--gray-500);
      font-size: 0.875rem;
      margin-top: 4px;
      margin-bottom: 0;
    }

    .page-actions {
      display: flex;
      gap: 12px;
      flex-shrink: 0;

      @media (max-width: 768px) {
        width: 100%;
        
        .el-button {
          flex: 1;
        }
      }
    }
  }

  // 并发控制栏（弱化显示）
  .concurrency-bar {
    margin-bottom: 16px;
    padding: 8px 16px;
    background: var(--gray-50);
    border-radius: var(--radius-sm);
    border: 1px solid var(--gray-100);
    
    .concurrency-info {
      display: flex;
      align-items: center;
      gap: 12px;
      flex-wrap: wrap;
      
      .concurrency-label {
        display: flex;
        align-items: center;
        gap: 4px;
        font-size: 0.75rem;
        color: var(--gray-500);
      }
      
      .concurrency-value {
        font-size: 0.75rem;
        font-weight: 600;
        color: var(--gray-700);
        font-family: monospace;
      }
      
      .concurrency-slider {
        width: 80px;
        
        :deep(.el-slider__runway) {
          margin: 8px 0;
        }
      }
      
      .concurrency-waiting {
        font-size: 0.75rem;
        color: var(--color-warning);
      }
    }
    
    @media (max-width: 768px) {
      padding: 8px 12px;
      
      .concurrency-info {
        gap: 8px;
      }
    }
  }

  // Section Card
  .section-card {
    padding: 24px;

    @media (max-width: 768px) {
      padding: 16px;
    }
  }

  // Rate Limit Warning
  .rate-limit-warning {
    margin-bottom: 20px;

    .rate-limit-actions {
      display: flex;
      align-items: center;
      gap: 16px;
      flex-wrap: wrap;
      margin-top: 8px;
    }
  }

  // Running Progress - Vercel Style
  .running-progress {
    margin-bottom: 24px;
    padding: 20px;
    border-radius: var(--radius-md);
    background: var(--pure-white);
    border: 1px solid var(--gray-100);
    box-shadow: var(--shadow-border);
    height: auto;
    overflow: visible;

    &.paused {
      border-left: 3px solid #f59e0b;
      background: linear-gradient(to right, rgba(245, 158, 11, 0.05), transparent);
    }

    &.error, &.failed {
      border-left: 3px solid #ef4444;
      background: linear-gradient(to right, rgba(239, 68, 68, 0.05), transparent);
    }

    &.running {
      border-left: 3px solid var(--link-blue);
      background: linear-gradient(to right, rgba(0, 114, 245, 0.05), transparent);
    }

    :deep(.vercel-progress__header) {
      display: flex;
      justify-content: space-between;
      align-items: center;
      margin-bottom: 12px;
    }

    :deep(.vercel-progress__title) {
      display: flex;
      align-items: center;
      gap: 10px;
      font-weight: 600;
      font-size: 0.9375rem;
      color: var(--gray-900);

      .status-icon {
        &.running {
          color: var(--link-blue);
          animation: spin 2s linear infinite;
        }
        &.paused {
          color: #f59e0b;
        }
        &.error {
          color: #ef4444;
        }
      }
    }

    :deep(.vercel-progress__value) {
      font-size: 0.875rem;
      color: var(--gray-500);
      font-weight: 500;
    }

    :deep(.vercel-progress__bar) {
      display: flex;
      align-items: center;
      gap: 12px;
    }

    :deep(.vercel-progress__inner) {
      flex: 1;
    }

    :deep(.vercel-progress__percent) {
      font-size: 0.875rem;
      font-weight: 600;
      color: var(--gray-600);
      min-width: 40px;
      text-align: right;
    }

    :deep(.vercel-progress__detail) {
      display: flex;
      flex-wrap: wrap;
      gap: 8px;
      margin-top: 16px;
    }

    :deep(.el-progress-bar__outer) {
      background-color: var(--gray-100);
      border-radius: 9999px;
    }

    :deep(.el-progress-bar__inner) {
      border-radius: 9999px;
      transition: width 0.3s ease;
    }

    .file-progress-overview {
      margin-top: 12px;
      padding: 10px 12px;
      background: var(--gray-50);
      border-radius: 8px;
      border: 1px solid var(--gray-100);

      .overview-header {
        display: flex;
        align-items: center;
        justify-content: space-between;
        cursor: pointer;
        user-select: none;

        .overview-title {
          font-size: 13px;
          font-weight: 600;
          color: var(--gray-700);
        }

        .overview-count {
          font-size: 12px;
          color: var(--gray-500);
          flex: 1;
          text-align: right;
          margin-right: 8px;
        }
      }
    }

    .file-progress-list {
      margin-top: 12px;
      padding-top: 12px;
      border-top: 1px solid var(--gray-100);
    }

    .file-progress-item {
      margin-bottom: 8px;

      &:last-child {
        margin-bottom: 0;
      }

      .file-progress-meta {
        display: flex;
        justify-content: space-between;
        align-items: center;
        font-size: 13px;
        color: var(--gray-600);
        margin-bottom: 4px;

        .file-name {
          max-width: 70%;
          overflow: hidden;
          text-overflow: ellipsis;
          white-space: nowrap;
          font-weight: 500;
        }

        .file-size {
          color: var(--gray-500);
          font-size: 12px;
          flex-shrink: 0;
        }
      }

      .file-progress-bar {
        display: flex;
        align-items: center;
        gap: 8px;

        :deep(.el-progress) {
          flex: 1;
        }

        .file-percent {
          font-size: 12px;
          color: var(--gray-500);
          min-width: 36px;
          text-align: right;
          font-weight: 500;
        }
      }
    }
  }

  @keyframes spin {
    from { transform: rotate(0deg); }
    to { transform: rotate(360deg); }
  }

  // Form Section Styles
  .form-grid {
    display: grid;
    grid-template-columns: repeat(2, 1fr);
    gap: 20px;

    @media (max-width: 640px) {
      grid-template-columns: 1fr;
    }

    .el-form-item {
      margin-bottom: 0;
    }
  }

  // Form Row Layout
  .form-row {
    display: flex;
    gap: 16px;
    align-items: flex-start;

    .el-form-item {
      flex: 1;
      margin-bottom: 0;
    }

    @media (max-width: 640px) {
      flex-direction: column;
      gap: 20px;
    }
  }

  // Form Tip
  .form-tip {
    font-size: 0.75rem;
    color: var(--gray-500);
    margin-top: 4px;
    line-height: 1.5;

    &.inline-tip {
      margin-left: 12px;
      margin-top: 0;
      display: inline-block;
    }
  }

  .switch-with-tip {
    display: flex;
    flex-direction: column;
    align-items: flex-start;
  }

  // Input with Button
  .input-with-button {
    .el-input-group__append {
      padding: 0;
      background: var(--gray-50);

      .el-button {
        border: none;
        border-radius: 0 var(--radius-sm) var(--radius-sm) 0;
        margin: 0;
        height: 100%;
        padding: 0 16px;
        color: var(--gray-500);

        &:hover {
          color: var(--link-blue);
          background: var(--gray-100);
        }
      }
    }
  }

  // File Type Tree Section
  .file-type-tree-section {
    background: var(--gray-50);
    border: 1px solid var(--gray-100);
    border-radius: var(--radius-sm);
    padding: 16px;
    margin-top: 12px;

    .compact-tree {
      background: transparent;

      .el-tree-node__content {
        height: 32px;
      }
    }

    .tree-node-label {
      display: flex;
      align-items: center;
    }
  }

  // File Selector Modern
  .file-selector-modern {
    background: var(--gray-50);
    border: 1px solid var(--gray-100);
    border-radius: var(--radius-sm);
    padding: 16px;

    .selected-files-info {
      display: flex;
      justify-content: space-between;
      align-items: center;
      flex-wrap: wrap;
      gap: 12px;

      .info-main {
        display: flex;
        align-items: center;
        gap: 10px;

        .count {
          color: var(--gray-600);
          font-size: 0.875rem;

          strong {
            color: var(--link-blue);
            font-weight: 600;
          }
        }
      }

      .info-actions {
        display: flex;
        align-items: center;
        gap: 8px;
      }
    }

    .no-selection-modern {
      display: flex;
      align-items: center;
      gap: 10px;
      color: var(--gray-500);
      font-size: 0.875rem;
    }

    .selected-files-tags {
      margin-top: 12px;
      padding-top: 12px;
      border-top: 1px dashed var(--gray-100);

      .tags-container {
        display: flex;
        flex-wrap: wrap;
        gap: 8px;
      }
    }
  }
  
  .file-type-filter-container {
    border: 1px solid var(--gray-100);
    border-radius: var(--radius-sm);
    overflow: hidden;
    
    .filter-header {
      display: flex;
      justify-content: space-between;
      align-items: center;
      padding: 10px 14px;
      background-color: var(--gray-50);
      border-bottom: 1px solid var(--gray-100);
      
      .status {
        font-size: 13px;
        color: var(--gray-600);
      }
      
      .global-actions {
        display: flex;
        gap: 8px;
      }
    }
    
    .filter-body {
      padding: 16px;
      
      .category-tabs {
        margin-bottom: 16px;
      }
      
      .category-content {
        min-height: 100px;
        background-color: var(--gray-50);
        border-radius: var(--radius-sm);
        padding: 16px;
        
        .el-checkbox-group {
          display: grid;
          grid-template-columns: repeat(auto-fill, minmax(80px, 1fr));
          gap: 8px;
          margin-bottom: 12px;
        }
        
        .category-actions {
          padding-top: 12px;
          border-top: 1px dashed var(--gray-100);
          display: flex;
          justify-content: flex-end;
          gap: 8px;
        }
      }
    }
  }
  
  .cloud-dir-browser {
    border: 1px solid var(--gray-100);
    border-radius: var(--radius-sm);
    
    .dir-breadcrumb {
      display: flex;
      justify-content: space-between;
      align-items: center;
      padding: 10px 14px;
      background-color: var(--gray-50);
      border-bottom: 1px solid var(--gray-100);
    }
    
    .dir-list {
      max-height: 300px;
      overflow-y: auto;
      min-height: 150px;
      
      .dir-item {
        display: flex;
        align-items: center;
        gap: 8px;
        padding: 10px 14px;
        border-bottom: 1px solid var(--gray-100);
        cursor: pointer;
        transition: background-color 0.2s;
        user-select: none;
        
        &:hover { background-color: var(--gray-50); }
        
        &.selected {
          background-color: rgba(0, 114, 245, 0.08);
        }
        
        &:last-child {
          border-bottom: none;
        }
        
        .dir-name {
          flex: 1;
          color: var(--gray-900);
        }
      }
    }
    
    .selected-path {
      padding: 10px 14px;
      background-color: var(--gray-50);
      border-top: 1px solid var(--gray-100);
      color: var(--gray-600);
      font-size: 13px;
      font-weight: 500;
    }
  }
  
  @keyframes rotate {
    from { transform: rotate(0deg); }
    to { transform: rotate(360deg); }
  }
  
  .file-selector {
    display: flex;
    flex-direction: column;
    gap: 8px;
    
    .selected-files-summary {
      display: flex;
      align-items: center;
      gap: 12px;
      padding: 10px 14px;
      background-color: var(--gray-50);
      border-radius: var(--radius-sm);
      
      .count {
        color: var(--gray-600);
        font-weight: 500;
      }
    }
    
    .no-selection {
      padding: 10px 14px;
      background-color: var(--gray-50);
      border-radius: var(--radius-sm);
      color: var(--gray-500);
    }
    
    .selected-files-list {
      padding: 12px;
      border: 1px solid var(--gray-100);
      border-radius: var(--radius-sm);
      background-color: var(--gray-50);
      max-height: 200px;
      overflow-y: auto;
    }
  }
  
  .resource-tree-dialog {
    .resource-tree-toolbar {
      display: flex;
      align-items: center;
      justify-content: space-between;
      margin-bottom: 16px;
      gap: 12px;
      flex-wrap: wrap;
      
      .toolbar-actions {
        display: flex;
        gap: 8px;
        flex-wrap: wrap;
      }
    }
    
    .resource-tree-body {
      height: 380px;
      overflow: auto;
      border: 1px solid var(--gray-100);
      border-radius: var(--radius-sm);
      padding: 12px;
      background: var(--pure-white);
    }
    
    .resource-tree-node {
      width: 100%;
      display: flex;
      align-items: center;
      gap: 8px;
      overflow: hidden;
      
      .node-icon {
        font-size: 16px;
        flex-shrink: 0;
      }
      
      .node-name {
        flex: 1;
        overflow: hidden;
        text-overflow: ellipsis;
        white-space: nowrap;
        color: var(--gray-900);
      }
      
      .node-size {
        color: var(--gray-500);
        font-size: 12px;
        min-width: 80px;
        text-align: right;
      }
    }
    
    .resource-tree-stats {
      margin-top: 12px;
      font-size: 13px;
      color: var(--gray-500);
      text-align: right;
    }
  }

  .file-selector-dialog {
    .el-checkbox {
      width: 100%;
      margin: 0;
      padding: 10px 14px;
      border-bottom: 1px solid var(--gray-100);
      
      &:hover {
        background-color: var(--gray-50);
      }
      
      &:last-child {
        border-bottom: none;
      }
    }
  }

  // Vercel Tabs
  :deep(.vercel-tabs) {
    .el-tabs__header {
      margin-bottom: 24px;
      border-bottom: 1px solid var(--gray-100);
    }
    
    .el-tabs__nav-wrap::after {
      display: none;
    }
    
    .el-tabs__active-bar {
      background-color: var(--gray-900);
      height: 2px;
    }
    
    .el-tabs__item {
      font-weight: 500;
      color: var(--gray-500);
      padding: 0 20px;
      height: 40px;
      line-height: 40px;
      
      &:hover {
        color: var(--gray-900);
      }
      
      &.is-active {
        color: var(--gray-900);
      }
    }
    
    .el-tabs__content {
      padding: 0;
    }
  }
  
  .tab-content {
    padding-right: 10px;
  }
  
  .local-path-selector {
    .section-title {
      font-size: 14px;
      font-weight: 500;
      color: #303133;
      margin-bottom: 12px;
    }
    
    .common-paths {
      padding: 16px;
      background-color: #f5f7fa;
      border-radius: 4px;
      
      .path-buttons {
        display: flex;
        flex-wrap: wrap;
        gap: 4px;
      }
    }
    
    .path-templates {
      padding: 16px;
      background-color: #fafafa;
      border-radius: 4px;
      border: 1px solid #ebeef5;
    }
  }

  /* Mobile Responsive */
  @media (max-width: 768px) {
    .hidden-xs-only {
        display: none !important;
    }
    
    .mobile-task-list {
        display: flex;
        flex-direction: column;
        gap: 16px;
    }
    
    .mobile-task-card {
        padding: 16px;
        
        .card-header-mobile {
            display: flex;
            justify-content: space-between;
            align-items: center;
            margin-bottom: 12px;
            padding-bottom: 12px;
            border-bottom: 1px solid var(--gray-100);
            
            .task-title {
                font-weight: 600;
                font-size: 1rem;
                color: var(--gray-900);
            }
        }
        
        .card-content-mobile {
            margin-bottom: 16px;
            
            .info-row {
                display: flex;
                margin-bottom: 10px;
                font-size: 0.8125rem;
                
                .label {
                    color: var(--gray-500);
                    width: 50px;
                    flex-shrink: 0;
                }
                
                .value {
                    color: var(--gray-600);
                    word-break: break-all;
                }
            }
        }
        
        .card-actions-mobile {
            display: flex;
            flex-wrap: wrap;
            gap: 8px;
            justify-content: flex-end;
            border-top: 1px solid var(--gray-100);
            padding-top: 12px;
        }
    }
  }
  
  @media (min-width: 769px) {
      .hidden-sm-and-up {
          display: none !important;
      }
  }
}
.size-limit-container {
  display: flex;
  align-items: center;
  gap: 8px;
  
  .unit {
    color: var(--gray-600);
  }
  
  .separator {
    color: var(--gray-100);
    margin: 0 4px;
  }
  
  .label {
    color: var(--gray-500);
    font-size: 13px;
  }
}

.file-filter-tree-container {
  border: 1px solid var(--gray-100);
  border-radius: var(--radius-sm);
  padding: 16px;
  background: var(--pure-white);
  
  .filter-tip {
    font-size: 13px;
    color: var(--gray-600);
    margin-bottom: 12px;
  }
  
  .tree-wrapper {
    max-height: 300px;
    overflow-y: auto;
    border: 1px solid var(--gray-100);
    border-radius: var(--radius-sm);
    padding: 12px;
    background-color: var(--pure-white);
  }
}

.custom-tree-node {
  display: flex;
  align-items: center;
  font-size: 13px;
  
  .count {
    margin-left: 4px;
    color: var(--gray-500);
    font-size: 12px;
  }
}

.form-tip {
  font-size: 0.75rem;
  color: var(--gray-500);
  margin-top: 4px;
  line-height: 1.5;
}

// Form tip block - 按钮下方的描述文字
.form-tip-block {
  font-size: 0.75rem;
  color: var(--gray-500);
  margin-top: 10px;
  line-height: 1.5;
  padding: 8px 12px;
  background: var(--gray-50);
  border-radius: 6px;
  border: 1px solid var(--gray-100);
}

// Form section title styling
.form-section__title {
  font-family: 'Plus Jakarta Sans', sans-serif;
  font-size: 0.875rem;
  font-weight: 600;
  color: var(--gray-900);
  text-transform: uppercase;
  letter-spacing: 0.5px;
  margin-bottom: 16px;
  display: flex;
  align-items: center;
  gap: 8px;

  &::before {
    content: '';
    width: 8px;
    height: 8px;
    background: var(--link-blue);
    border-radius: 2px;
  }
}

// Dialog footer
:deep(.dialog-footer) {
  display: flex;
  justify-content: flex-end;
  gap: 12px;
}

// Vercel Tag (for progress details)
:deep(.vercel-tag) {
  display: inline-flex;
  align-items: center;
  padding: 4px 10px;
  background-color: var(--gray-50);
  border: 1px solid var(--gray-100);
  border-radius: var(--radius-sm);
  font-size: 0.75rem;
  color: var(--gray-600);
  font-weight: 500;
}

// Text utilities
:deep(.vercel-text-secondary) {
  color: var(--gray-500);
}

// 同步预览对话框样式
.preview-content {
  .preview-stats {
    margin-bottom: 24px;
    
    .stat-card {
      text-align: center;
      padding: 16px;
      background: var(--gray-50);
      border-radius: var(--radius-md);
      border: 1px solid var(--gray-100);
      
      .stat-value {
        font-size: 1.75rem;
        font-weight: 700;
        margin-bottom: 4px;
        
        &.upload { color: var(--color-success); }
        &.download { color: var(--link-blue); }
        &.delete { color: var(--color-error); }
        &.skip { color: var(--gray-500); }
      }
      
      .stat-label {
        font-size: 0.875rem;
        color: var(--gray-600);
        font-weight: 500;
      }
      
      .stat-size {
        font-size: 0.75rem;
        color: var(--gray-500);
        margin-top: 4px;
      }
    }
  }
  
  .preview-tabs {
    :deep(.el-tabs__header) {
      margin-bottom: 16px;
    }
  }
}

// 任务黑名单对话框样式
.task-blacklist-header {
  margin-bottom: 16px;
  display: flex;
  justify-content: space-between;
  align-items: center;
}

// Custom selector styles (for scoped styles)
.custom-selector-group {
  display: flex;
  gap: var(--space-2);
  flex-wrap: wrap;
  
  .selector-item {
    padding: var(--space-2) var(--space-4);
    border-radius: var(--radius-sm);
    border: 1px solid var(--gray-100);
    cursor: pointer;
    transition: all var(--transition-fast);
    font-size: 0.875rem;
    color: var(--gray-600);
    background: var(--pure-white);
    
    &:hover {
      border-color: var(--link-blue);
      color: var(--link-blue);
      background: var(--gray-50);
    }
    
    &.active {
      background: var(--gray-900);
      color: var(--pure-white);
      border-color: var(--gray-900);
      font-weight: 500;
    }
  }
}

// 模板管理样式
.template-manager {
  .template-header {
    margin-bottom: 16px;
    display: flex;
    justify-content: space-between;
    align-items: center;
  }
}

// 从模板创建样式
.create-from-template {
  .template-variables {
    margin-top: 20px;
    padding-top: 20px;
    border-top: 1px solid var(--gray-100);
    
    h4 {
      margin: 0 0 16px 0;
      font-size: 0.875rem;
      color: var(--gray-700);
    }
  }
}

// 导入配置样式
.import-config {
  :deep(.el-upload) {
    width: 100%;
    
    .el-upload-dragger {
      width: 100%;
      height: 180px;
      display: flex;
      flex-direction: column;
      align-items: center;
      justify-content: center;
      background: var(--gray-50);
      border: 2px dashed var(--gray-200);
      border-radius: var(--radius-md);
      transition: all var(--transition-fast);
      
      &:hover {
        border-color: var(--link-blue);
        background: var(--gray-100);
      }
      
      .el-icon {
        font-size: 48px;
        color: var(--gray-400);
        margin-bottom: 16px;
      }
      
      .el-upload__text {
        color: var(--gray-600);
        font-size: 0.875rem;
      }
      
      .el-upload__tip {
        color: var(--gray-500);
        font-size: 0.75rem;
        margin-top: 8px;
      }
    }
  }
}

// 下拉菜单按钮样式
.page-actions {
  .el-dropdown {
    vertical-align: middle;
  }
}

</style>
