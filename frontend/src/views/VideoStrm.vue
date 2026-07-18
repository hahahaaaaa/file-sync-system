<template>
  <div class="video-strm-page page-container">
    <!-- STRM 任务卡片 -->
    <div class="vercel-card section-card">
      <div class="vercel-card-header">
        <h3 class="card-title">STRM 任务</h3>
        <div class="header-actions">
          <el-button type="primary" @click="openCreateDialog">
            <LucideIcon name="Plus" size="16" />新建任务
          </el-button>
          <el-button @click="fetchAll">
            <LucideIcon name="RefreshCw" size="16" />刷新
          </el-button>
          <el-button @click="openSchedulerStatus">调度状态</el-button>
        </div>
      </div>

      <div class="vercel-card-body">
        <!-- 风控警告 -->
        <div v-if="rateLimitStatus && rateLimitStatus.rateLimited" class="vercel-alert vercel-alert-warning" style="margin-bottom: 16px;">
          <LucideIcon name="AlertTriangle" size="18" style="color: #d97706; flex-shrink: 0;" />
          <div style="flex: 1;">
            <div style="font-weight: 600; color: #92400e; margin-bottom: 4px;">
              API风控中 - 剩余等待 {{ rateLimitStatus.remainingSeconds }} 秒
            </div>
            <div style="display: flex; align-items: center; gap: 12px; flex-wrap: wrap;">
              <span style="color: #b45309; font-size: 0.875rem;">待处理请求: {{ rateLimitStatus.pendingCount }} 个</span>
              <div style="display: flex; gap: 8px;">
                <el-button size="small" class="btn-warning-light" @click="clearRateLimit">手动清除风控</el-button>
                <el-button size="small" @click="clearPendingQueue">清除队列</el-button>
              </div>
            </div>
          </div>
        </div>

        <!-- 运行中进度 -->
        <div v-if="runningProgress" class="running-progress vercel-card" :class="runningProgress.status">
          <div class="progress-header">
            <div class="progress-title">
              <LucideIcon v-if="runningProgress.status === 'FAILED'" name="AlertCircle" size="18" class="status-icon error" />
              <LucideIcon v-else-if="runningProgress.status === 'COMPLETED'" name="CheckCircle" size="18" class="status-icon success" />
              <LucideIcon v-else-if="runningProgress.status === 'PAUSED'" name="Pause" size="18" class="status-icon paused" />
              <LucideIcon v-else name="RefreshCw" size="18" class="status-icon running" />
              <span>{{ runningProgress.taskName }} - {{ getPhaseLabel(runningProgress.phase) }}</span>
            </div>
            <div class="progress-right">
              <span class="progress-value">
                <span v-if="runningProgress.phase === 'SCANNING'">已发现 {{ runningProgress.scannedFiles || 0 }} 个视频</span>
                <span v-else>{{ runningProgress.processedFiles }}/{{ runningProgress.totalFiles }}</span>
              </span>
              <span class="progress-actions" v-if="runningProgress.status === 'RUNNING' || runningProgress.status === 'PAUSED'">
                <el-button v-if="runningProgress.status === 'RUNNING'" size="small" class="btn-warning-light" @click="pauseRunning" :disabled="cloud115Blocked">
                  暂停
                </el-button>
                <el-button v-else size="small" type="success" @click="resumeRunning" :disabled="cloud115Blocked">
                  继续
                </el-button>
              </span>
            </div>
          </div>
          <el-progress
            :percentage="runningProgress.progressPercent || 0"
            :status="getProgressStatus(runningProgress.status)"
            :stroke-width="12"
            :text-inside="true"
          />
          <div class="progress-detail">
            <span v-if="runningProgress.phase === 'PROBING'">
              探测：可播 {{ runningProgress.probePlayable || 0 }}，不可播 {{ runningProgress.probeUnplayable || 0 }}（{{ runningProgress.probeThreads || 10 }} 线程）
            </span>
            <span v-else-if="runningProgress.phase === 'REFRESHING_URL'">
              刷新：成功 {{ runningProgress.refreshOk || 0 }}，失败 {{ runningProgress.refreshFailed || 0 }}（{{ runningProgress.refreshThreads || 1 }} 线程）
            </span>
            <span v-if="runningProgress.currentFile">当前: {{ runningProgress.currentFile }}</span>
            <span v-if="runningProgress.errorMessage" style="color: var(--color-error);">错误: {{ runningProgress.errorMessage }}</span>
          </div>
        </div>

        <!-- 115账号异常警告 -->
        <el-alert
          v-if="cloud115Blocked"
          type="error"
          show-icon
          :closable="false"
          style="margin-bottom: 16px;"
          title="115账号异常：已暂停/跳过所有需要115接口的操作，请在手机App完成验证后在系统设置页解除"
        />

        <!-- 任务表格 -->
        <el-table
          :data="tasks"
          style="width: 100%"
          highlight-current-row
          @current-change="onCurrentTaskChange"
          class="vercel-table"
        >
          <el-table-column prop="id" label="ID" width="60" />
          <el-table-column prop="taskName" label="任务名" min-width="140" />
          <el-table-column label="云账号" min-width="120">
            <template #default="{ row }">
              <el-tag v-if="row.cloudAccountId === null || row.cloudAccountId === 0 || row.cloudAccountId === '0'" size="small" type="info" effect="plain" style="margin-right: 6px;">默认</el-tag>
              <el-tag v-else-if="row.cloudAccountProvider === 'CLOUD115'" size="small" type="info" effect="plain" style="margin-right: 6px;">115</el-tag>
              <el-tag v-else size="small" type="warning" effect="plain" style="margin-right: 6px;">OSS</el-tag>
              <span class="truncate">{{ row.cloudAccountDisplayName || '未知' }}</span>
            </template>
          </el-table-column>
          <el-table-column prop="rootPath" label="根目录" min-width="160" show-overflow-tooltip />
          <el-table-column prop="outputBasePath" label="输出目录" min-width="180" show-overflow-tooltip />
          <el-table-column prop="enabled" label="启用" width="70" align="center">
            <template #default="{ row }">
              <el-tag :type="row.enabled ? 'success' : 'info'" size="small" effect="plain">{{ row.enabled ? '是' : '否' }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column prop="probeEnabled" label="探测" width="70" align="center">
            <template #default="{ row }">
              <el-tag :type="row.probeEnabled ? 'success' : 'info'" size="small" effect="plain">{{ row.probeEnabled ? '开' : '关' }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column prop="probeIntervalMinutes" label="间隔(分)" width="90" align="center" />
          <el-table-column label="上次探测" width="160">
            <template #default="{ row }">
              {{ formatTime(row.probeLastRunAt) }}
            </template>
          </el-table-column>
          <el-table-column label="Cron" min-width="120">
            <template #default="{ row }">
              {{ describeCron(row.cronExpression) }}
            </template>
          </el-table-column>
          <el-table-column label="操作" width="200" fixed="right">
            <template #default="{ row }">
              <div class="action-buttons">
                <el-button size="small" @click="openEditDialog(row)">编辑</el-button>
                <el-button size="small" type="success" @click="runOnce(row)" :disabled="cloud115Blocked">立即执行</el-button>
                <el-dropdown @command="(cmd) => handleCommand(cmd, row)">
                  <el-button size="small" link class="more-btn">
                    <LucideIcon name="MoreVertical" size="18" />
                  </el-button>
                  <template #dropdown>
                    <el-dropdown-menu>
                      <el-dropdown-item command="probe" :disabled="cloud115Blocked || !row.probeEnabled">立即探测</el-dropdown-item>
                      <el-dropdown-item command="refreshEmby" :disabled="!row.embyRefreshEnabled">刷新Emby</el-dropdown-item>
                      <el-dropdown-item command="delete" divided style="color: var(--color-error)">删除</el-dropdown-item>
                    </el-dropdown-menu>
                  </template>
                </el-dropdown>
              </div>
            </template>
          </el-table-column>
        </el-table>

        <!-- 执行结果 -->
        <div v-if="runResult" class="run-result">
          <el-descriptions title="最近一次执行结果" :column="4" border>
            <el-descriptions-item label="扫描">{{ runResult.scannedCount }}</el-descriptions-item>
            <el-descriptions-item label="生成">{{ runResult.generatedCount }}</el-descriptions-item>
            <el-descriptions-item label="刷新URL">{{ runResult.refreshedCount }}</el-descriptions-item>
            <el-descriptions-item label="移动">{{ runResult.movedCount }}</el-descriptions-item>
            <el-descriptions-item label="删STRM">{{ runResult.deletedStrmCount }}</el-descriptions-item>
            <el-descriptions-item label="删云端">{{ runResult.deletedCloudCount }}</el-descriptions-item>
            <el-descriptions-item label="跳过">{{ runResult.skippedCount }}</el-descriptions-item>
            <el-descriptions-item label="失败">{{ runResult.failedCount }}</el-descriptions-item>
            <el-descriptions-item label="耗时(ms)">{{ runResult.durationMs }}</el-descriptions-item>
          </el-descriptions>
        </div>
      </div>
    </div>

    <!-- 映射列表卡片 -->
    <div class="vercel-card section-card" style="margin-top: 24px;">
      <div class="vercel-card-header">
        <h3 class="card-title">映射列表</h3>
        <div class="header-actions">
          <el-select v-model="mappingStatus" placeholder="状态" clearable style="width: 120px" @change="handleMappingSearch">
            <el-option label="ACTIVE" value="ACTIVE" />
            <el-option label="DELETED" value="DELETED" />
            <el-option label="FAILED" value="FAILED" />
          </el-select>
          <el-input 
            v-model="mappingKeyword" 
            placeholder="搜索ID、视频名或路径" 
            clearable 
            style="width: 260px" 
            @keyup.enter="handleMappingSearch"
            class="search-input"
          >
            <template #prefix>
              <LucideIcon name="Search" size="16" />
            </template>
          </el-input>
          <el-button @click="handleMappingSearch" :disabled="!currentTask">查询</el-button>
        </div>
      </div>

      <div class="vercel-card-body">
        <!-- 未选择任务提示 -->
        <div v-if="!currentTask" class="empty-tip">
          <LucideIcon name="Info" size="18" style="color: var(--gray-400);" />
          <span>请先选择一个任务查看映射</span>
        </div>

        <!-- 映射表格 -->
        <el-table v-else :data="mappings" style="width: 100%" class="vercel-table">
          <el-table-column prop="id" label="ID" width="90" sortable>
            <template #default="{ row }">
              <el-tooltip content="点击复制重定向URL" placement="top">
                <el-button 
                  link 
                  type="primary" 
                  size="small"
                  @click="copyRedirectUrl(row.id)"
                  style="font-family: monospace; font-weight: 600;"
                >
                  {{ row.id }}
                </el-button>
              </el-tooltip>
            </template>
          </el-table-column>
          <el-table-column prop="videoName" label="视频名" min-width="180" />
          <el-table-column prop="strmPath" label="STRM路径" min-width="240" show-overflow-tooltip />
          <el-table-column prop="status" label="状态" width="100">
            <template #default="{ row }">
              <el-tag :type="getStatusType(row.status)" size="small" effect="plain">{{ row.status }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column label="最后生成" min-width="150">
            <template #default="{ row }">
              {{ formatTime(row.lastGeneratedAt) }}
            </template>
          </el-table-column>
          <el-table-column prop="lastError" label="错误" min-width="160" show-overflow-tooltip />
          <el-table-column label="操作" width="260" fixed="right">
            <template #default="{ row }">
              <div class="action-buttons">
                <el-button size="small" type="success" @click="regenerate(row)">重新生成</el-button>
                <el-button size="small" @click="deleteStrm(row)">删STRM</el-button>
                <el-button size="small" class="btn-danger-light" @click="deleteMapping(row)">解除映射</el-button>
              </div>
            </template>
          </el-table-column>
        </el-table>

        <!-- 分页 -->
        <div v-if="currentTask" class="pagination-wrapper">
          <el-pagination
            v-model:current-page="mappingPage"
            v-model:page-size="mappingPageSize"
            :page-sizes="[10, 20, 50, 100]"
            :total="mappingTotal"
            layout="total, sizes, prev, pager, next, jumper"
            @size-change="onMappingPageSizeChange"
            @current-change="onMappingPageChange"
          />
        </div>
      </div>
    </div>

    <!-- 创建/编辑对话框 -->
    <el-dialog 
      v-model="taskDialogVisible" 
      :title="taskDialogTitle" 
      width="720px" 
      :close-on-click-modal="false"
      class="modern-form-dialog"
      destroy-on-close
    >
      <el-form :model="taskForm" label-position="top" ref="taskFormRef">
        <el-tabs v-model="activeTab" class="dialog-tabs">
          <!-- 1. 基础设置 -->
          <el-tab-pane label="基础设置" name="basic">
            <div class="form-section">
              <div class="form-section__title">基本信息</div>
              <div class="form-grid">
                <el-form-item label="任务名" prop="taskName">
                  <el-input v-model="taskForm.taskName" placeholder="请输入任务名称" />
                </el-form-item>
                <el-form-item label="启用任务">
                  <el-switch v-model="taskForm.enabled" active-text="启用" inactive-text="禁用" />
                </el-form-item>
              </div>
            </div>

            <div class="form-section">
              <div class="form-section__title">路径配置</div>
              <div class="form-row">
                <el-form-item label="账号类型" style="flex: 0 0 140px;">
                  <el-select v-model="taskForm.cloudAccountType" style="width: 100%">
                    <el-option label="115网盘" value="CLOUD115" />
                    <el-option label="对象存储" value="OBJECT_STORAGE" />
                  </el-select>
                </el-form-item>
                <el-form-item label="选择账号" style="flex: 1;">
                  <CloudAccountSelect
                    v-model="taskForm.cloudAccountId"
                    :account-type="taskForm.cloudAccountType"
                    placeholder="请选择存储账号"
                    :show-default-option="taskForm.cloudAccountType === 'CLOUD115'"
                  />
                </el-form-item>
              </div>

              <el-form-item label="根目录" prop="rootPath">
                <CloudPathSelector
                  v-model="taskForm.rootDirectories"
                  :account-type="taskForm.cloudAccountType"
                  :account-id="taskForm.cloudAccountId"
                  :multiple="true"
                  placeholder="例如：/Media/Movies"
                  dialog-title="选择云端目录（支持多选）"
                  selected-label="已选择目录"
                />
              </el-form-item>

              <el-form-item label="输出目录" prop="outputBasePath" class="form-item-with-button">
                <el-input v-model="taskForm.outputBasePath" placeholder="本地存储STRM文件的绝对路径" class="input-with-button">
                  <template #append>
                    <el-button @click="showLocalDirBrowser">
                      <LucideIcon name="FolderOpen" size="16" />
                    </el-button>
                  </template>
                </el-input>
              </el-form-item>
            </div>
          </el-tab-pane>

          <!-- 2. 生成策略 -->
          <el-tab-pane label="生成策略" name="strategy">
            <div class="form-section">
              <div class="form-section__title">生成配置</div>
              <div class="form-grid">
                <el-form-item label="生成模式">
                  <div class="custom-selector-group">
                    <div class="selector-item" :class="{ active: taskForm.generateMode === 'FULL' }" @click="taskForm.generateMode = 'FULL'">全量生成</div>
                    <div class="selector-item" :class="{ active: taskForm.generateMode === 'SEPARATE' }" @click="taskForm.generateMode = 'SEPARATE'">单独生成</div>
                  </div>
                  <div class="form-tip">
                    <span v-if="taskForm.generateMode === 'FULL'">获取播放地址并生成可播放的 STRM 文件（直链模式）</span>
                    <span v-else>预填充后端播放地址，播放时 302 重定向获取真实地址（推荐）</span>
                  </div>
                </el-form-item>

                <el-form-item label="后端播放地址" v-if="taskForm.generateMode === 'SEPARATE' || taskForm.redirectEnabled">
                  <el-input 
                    v-model="taskForm.redirectBaseUrl" 
                    placeholder="例如：http://192.168.1.100:8080（留空使用全局配置）"
                    class="input-with-tip"
                  />
                  <div class="form-tip">
                    STRM 文件将填充：此地址 + /api/strm/redirect/{mappingId}
                    <br/>
                    播放时通过 302 重定向获取真实播放地址，避免 URL 过期
                    <br/>
                    留空则使用系统全局配置
                  </div>
                </el-form-item>

                <el-form-item label="刷新模式">
                  <div class="custom-selector-group">
                    <div class="selector-item" :class="{ active: taskForm.refreshMode === 'FAILED_ONLY' }" @click="taskForm.refreshMode = 'FAILED_ONLY'">只刷新失败的</div>
                    <div class="selector-item" :class="{ active: taskForm.refreshMode === 'SCHEDULED' }" @click="taskForm.refreshMode = 'SCHEDULED'">定时刷新</div>
                  </div>
                  <div class="form-tip">{{ taskForm.refreshMode === 'FAILED_ONLY' ? '播放失败时通过Webhook刷新' : '通过自动探测定时刷新' }}</div>
                </el-form-item>
              </div>

              <div class="form-row" style="margin-top: 16px;">
                <el-form-item label="递归生成" style="flex: 1;">
                  <div class="switch-with-tip">
                    <el-switch v-model="taskForm.recursive" active-text="启用" inactive-text="关闭" />
                    <div class="form-tip">{{ taskForm.recursive ? '递归处理子目录' : '仅处理根目录文件' }}</div>
                  </div>
                </el-form-item>

                <el-form-item label="STRM重定向" style="flex: 1;">
                  <div class="switch-with-tip">
                    <el-switch v-model="taskForm.redirectEnabled" active-text="启用" inactive-text="关闭" />
                    <div class="form-tip">使用302重定向，STRM永不过期（推荐开启）</div>
                  </div>
                </el-form-item>
              </div>

              <div class="form-row" style="margin-top: 16px;">
                <el-form-item label="并发线程" style="flex: 0 0 140px;">
                  <el-input-number v-model="taskForm.concurrency" :min="1" :max="20" style="width: 100%;" controls-position="right" />
                  <div class="form-tip">同时获取播放地址的线程数</div>
                </el-form-item>
              </div>
            </div>

            <div class="form-section">
              <div class="form-section__title">高级选项</div>
              <div class="form-grid">
                <el-form-item label="自动探测">
                  <div class="switch-with-tip">
                    <el-switch v-model="taskForm.probeEnabled" active-text="启用" inactive-text="关闭" />
                    <div class="form-tip">定时探测STRM是否可播放</div>
                  </div>
                </el-form-item>

                <el-form-item v-if="taskForm.probeEnabled" label="探测间隔">
                  <el-input-number v-model="taskForm.probeIntervalMinutes" :min="5" :max="720" style="width: 100%;" controls-position="right" />
                  <div class="form-tip">建议30分钟</div>
                </el-form-item>
              </div>
            </div>
          </el-tab-pane>

          <!-- 3. Webhook -->
          <el-tab-pane label="Webhook" name="webhook">
            <div class="form-section">
              <div class="form-section__title">Webhook 配置</div>
              <el-form-item label="启用 Webhook">
                <el-switch v-model="taskForm.webhookEnabled" active-text="启用" inactive-text="关闭" />
                <div class="form-tip" style="margin-top: 8px;">启用 Webhook 回调来刷新播放地址</div>
              </el-form-item>

              <div v-if="taskForm.webhookEnabled">
                <div class="form-grid" style="margin-top: 16px;">
                  <el-form-item label="播放失败判定">
                    <el-input-number v-model="taskForm.playbackFailedSeconds" :min="1" :max="60" style="width: 100%;" controls-position="right" />
                    <div class="form-tip">播放时间小于此秒数判定为失败（默认5秒）</div>
                  </el-form-item>

                  <el-form-item label="URL 过期时间">
                    <el-input-number v-model="taskForm.urlExpiryHours" :min="1" :max="1440" style="width: 100%;" controls-position="right" />
                    <div class="form-tip">生成的播放链接有效期（小时）</div>
                  </el-form-item>
                </div>

                <div v-if="webhookUrls.emby" style="margin-top: 16px;">
                  <div style="font-size: 13px; font-weight: 500; color: var(--gray-600); margin-bottom: 12px;">Webhook 地址</div>
                  <div class="webhook-url-item">
                    <span style="display: inline-block; width: 60px; font-size: 13px;">Emby</span>
                    <el-input :model-value="webhookUrls.emby" readonly size="small" style="flex: 1;">
                      <template #append>
                        <el-button size="small" @click="copyWebhookUrl(webhookUrls.emby)">复制</el-button>
                      </template>
                    </el-input>
                  </div>
                  <div class="webhook-url-item" style="margin-top: 8px;">
                    <span style="display: inline-block; width: 60px; font-size: 13px;">Jellyfin</span>
                    <el-input :model-value="webhookUrls.jellyfin" readonly size="small" style="flex: 1;">
                      <template #append>
                        <el-button size="small" @click="copyWebhookUrl(webhookUrls.jellyfin)">复制</el-button>
                      </template>
                    </el-input>
                  </div>
                </div>
              </div>
            </div>
          </el-tab-pane>

          <!-- 4. 高级设置 -->
          <el-tab-pane label="高级设置" name="advanced">
            <div class="form-section">
              <div class="form-section__title">定时任务</div>
              <el-form-item label="执行频率">
                <CronScheduler
                  v-model="taskForm.cronExpression"
                  v-model:frequency="taskForm.scheduleFrequency"
                  compact
                  show-interval
                  :default-expanded="false"
                />
              </el-form-item>
            </div>

            <div class="form-section">
              <div class="form-section__title">其他选项</div>
              <div class="form-grid">
                <el-form-item label="删除联动">
                  <el-switch v-model="taskForm.deleteLinkEnabled" active-text="启用" inactive-text="关闭" />
                  <div class="form-tip" style="margin-top: 8px;">删除 STRM 时同步删除云端视频（慎用）</div>
                </el-form-item>
                <el-form-item label="实时检测">
                  <el-switch v-model="taskForm.realTimeWatchEnabled" active-text="启用" inactive-text="关闭" />
                  <div class="form-tip" style="margin-top: 8px;">监控输出目录文件变化</div>
                </el-form-item>
              </div>
            </div>
          </el-tab-pane>

          <!-- 5. Emby集成 -->
          <el-tab-pane label="Emby集成" name="emby">
            <div class="form-section">
              <div class="form-section__title">Emby刷新配置</div>
              <div class="form-grid">
                <el-form-item label="启用刷新">
                  <el-switch v-model="taskForm.embyRefreshEnabled" active-text="启用" inactive-text="关闭" />
                </el-form-item>

                <el-form-item label="Emby账号">
                  <el-select v-model="taskForm.embyAccountId" style="width: 100%" clearable filterable :loading="loadingEmbyAccounts">
                    <el-option v-for="a in embyAccounts" :key="a.id" :label="a.name" :value="a.id" />
                  </el-select>
                </el-form-item>
              </div>

              <el-form-item label="刷新模式" style="margin-top: 16px;">
                <div class="custom-selector-group">
                  <div class="selector-item" :class="{ active: taskForm.embyRefreshMode === 'LIBRARY' }" @click="taskForm.embyRefreshMode = 'LIBRARY'">全库刷新</div>
                  <div class="selector-item" :class="{ active: taskForm.embyRefreshMode === 'LIBRARIES' }" @click="taskForm.embyRefreshMode = 'LIBRARIES'">指定媒体库</div>
                </div>
              </el-form-item>

              <div v-if="taskForm.embyRefreshMode === 'LIBRARIES'" class="library-config" style="margin-top: 16px;">
                <div class="form-row">
                  <el-form-item label="Emby用户" style="flex: 1;">
                    <el-select v-model="taskForm.embyUserId" style="width: 100%" :loading="loadingEmbyUsers" @change="loadEmbyLibraries">
                      <el-option v-for="u in embyUsers" :key="u.id" :label="u.name || u.id" :value="u.id" />
                    </el-select>
                  </el-form-item>

                  <el-form-item label="媒体库选择" style="flex: 1;">
                    <el-select v-model="embyLibraryIdList" multiple filterable style="width: 100%" :loading="loadingEmbyLibraries">
                      <el-option v-for="l in embyLibraries" :key="l.id" :label="l.name || l.id" :value="l.id" />
                    </el-select>
                  </el-form-item>
                </div>
              </div>

              <div class="emby-actions" style="margin-top: 24px; display: flex; gap: 12px;">
                <el-button @click="testEmby" :disabled="!taskForm.embyAccountId" type="primary" plain>
                  <LucideIcon name="CheckCircle" size="16" style="margin-right: 6px;" />测试连接
                </el-button>
                <el-button @click="loadEmbyUsers" :disabled="!taskForm.embyAccountId" :loading="loadingEmbyUsers || loadingEmbyLibraries">
                  <LucideIcon name="RefreshCw" size="16" style="margin-right: 6px;" />加载媒体库
                </el-button>
              </div>
            </div>
          </el-tab-pane>
        </el-tabs>
      </el-form>

      <template #footer>
        <el-button @click="taskDialogVisible = false" size="large">取消</el-button>
        <el-button type="primary" @click="saveTask" size="large">保存</el-button>
      </template>
    </el-dialog>

    <!-- 本地目录浏览对话框 -->
    <el-dialog v-model="localDirBrowserVisible" title="选择本地目录" width="600px" class="vercel-dialog">
      <div class="cloud-dir-browser">
        <div class="dir-breadcrumb">
          <div class="current-path">
            <LucideIcon name="FolderOpen" size="16" />
            {{ currentLocalPath || '根目录' }}
          </div>
          <el-button size="small" @click="goUpLocalDir" :disabled="!currentLocalPath">
            <LucideIcon name="ArrowUp" size="14" /> 上一级
          </el-button>
        </div>
        <div class="dir-list" v-loading="loadingLocalDirs">
          <div v-for="dir in localDirectories" :key="dir.path" class="dir-item"
               :class="{ selected: selectedLocalDir === dir.path }" 
               @click="selectLocalDir(dir)" 
               @dblclick="enterLocalDir(dir)">
            <LucideIcon name="FolderOpen" size="18" style="color: #f59e0b;" />
            <span class="dir-name">{{ dir.name }}</span>
          </div>
          <el-empty v-if="localDirectories.length === 0 && !loadingLocalDirs" description="没有子目录" :image-size="60" />
        </div>
        <div class="selected-path" v-if="selectedLocalDir">
          已选择: {{ selectedLocalDir }}
        </div>
      </div>
      <template #footer>
        <el-button @click="localDirBrowserVisible = false">取消</el-button>
        <el-button type="primary" @click="confirmLocalDirSelection" :disabled="!selectedLocalDir">确定</el-button>
      </template>
    </el-dialog>

    <!-- 调度状态抽屉 -->
    <el-drawer v-model="schedulerDrawerVisible" title="调度状态" size="720px" class="vercel-drawer">
      <el-alert v-if="schedulerStatus?.quartz?.error" type="error" :closable="false" :title="schedulerStatus.quartz.error" />
      <el-descriptions v-if="schedulerStatus?.quartz" :column="2" border style="margin-bottom: 16px;">
        <el-descriptions-item label="Scheduler">{{ schedulerStatus.quartz.schedulerName }}</el-descriptions-item>
        <el-descriptions-item label="InstanceId">{{ schedulerStatus.quartz.schedulerInstanceId }}</el-descriptions-item>
        <el-descriptions-item label="Started">{{ String(schedulerStatus.quartz.started) }}</el-descriptions-item>
        <el-descriptions-item label="Standby">{{ String(schedulerStatus.quartz.standbyMode) }}</el-descriptions-item>
      </el-descriptions>
      <el-descriptions v-if="schedulerStatus?.counts" :column="3" border style="margin-bottom: 16px;">
        <el-descriptions-item label="Sync 启用/已调度">{{ schedulerStatus.counts.syncEnabled }}/{{ schedulerStatus.counts.syncScheduled }}</el-descriptions-item>
        <el-descriptions-item label="STRM 启用/已调度">{{ schedulerStatus.counts.videoStrmEnabled }}/{{ schedulerStatus.counts.videoStrmScheduled }}</el-descriptions-item>
        <el-descriptions-item label="排重 启用/已调度">{{ schedulerStatus.counts.duplicateEnabled }}/{{ schedulerStatus.counts.duplicateScheduled }}</el-descriptions-item>
      </el-descriptions>

      <el-table :data="schedulerStatus?.triggers || []" size="small" style="width: 100%" v-loading="schedulerLoading" class="vercel-table">
        <el-table-column prop="jobGroup" label="Job组" width="120" />
        <el-table-column prop="jobKey" label="Job" width="160" show-overflow-tooltip />
        <el-table-column prop="triggerGroup" label="Trigger组" width="120" />
        <el-table-column prop="triggerKey" label="Trigger" width="160" show-overflow-tooltip />
        <el-table-column prop="state" label="状态" width="100" />
        <el-table-column prop="nextFireTime" label="下次" width="160">
          <template #default="{ row }">
            {{ formatTime(row.nextFireTime) }}
          </template>
        </el-table-column>
        <el-table-column prop="previousFireTime" label="上次" width="160">
          <template #default="{ row }">
            {{ formatTime(row.previousFireTime) }}
          </template>
        </el-table-column>
        <el-table-column prop="cron" label="Cron" min-width="160" show-overflow-tooltip />
      </el-table>
    </el-drawer>
  </div>
</template>

<script setup>
import { onMounted, onUnmounted, ref, reactive, computed, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import dayjs from 'dayjs'
import LucideIcon from '@/components/LucideIcon'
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
import CronScheduler from '@/components/common/CronScheduler/CronScheduler.vue'
import { guessFrequencyFromCron, describeCron } from '@/utils/cron'
import { useCloudAccountCacheStore } from '@/stores/cloudAccountCache'
import { getBackendBaseUrl } from '@/utils/desktopRuntime'

const cloudAccountCache = useCloudAccountCacheStore()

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
      ElMessage.error(res.message || '获取调度状态失败')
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
    ElMessage.success('已复制到剪贴板')
  } catch (e) {
    ElMessage.error('复制失败')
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
    ElMessage.error('启用任务时必须设置执行频率或Cron表达式')
    return
  }
  if (payload.id) {
    await videoStrmApi.updateTask(payload.id, payload)
  } else {
    await videoStrmApi.createTask(payload)
  }
  ElMessage.success('保存成功')
  taskDialogVisible.value = false
  await fetchTasks()
}

const deleteTask = async (row) => {
  await ElMessageBox.confirm(`确定删除任务 "${row.taskName}" 吗？`, '提示', { type: 'warning' })
  await videoStrmApi.deleteTask(row.id)
  ElMessage.success('已删除')
  if (currentTask.value?.id === row.id) {
    currentTask.value = null
    mappings.value = []
  }
  await fetchTasks()
}

const showRateLimitAwareError = (message, fallback) => {
  const msg = message || ''
  if (msg.includes('风控') || msg.includes('队列')) {
    ElMessage.warning(message || fallback)
    return
  }
  ElMessage.error(message || fallback)
}

const runOnce = async (row) => {
  try {
    runResult.value = null
    const res = await videoStrmApi.runTaskAsync(row.id, { operator: 'manual' })
    if (res.success) {
      ElMessage.success(res.message || '已启动')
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
      ElMessage.success(res.message || '已启动探测')
      await fetchTasks()
      startProbeProgressPolling(row.id)
      return
    }
    showRateLimitAwareError(res.message, '启动探测失败')
  } catch (e) {
    showRateLimitAwareError(e?.message, '启动探测失败')
  }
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
      ElMessage.success(res.message || '已暂停')
    } else {
      ElMessage.error(res?.message || '暂停失败')
    }
  } catch (e) {
    ElMessage.error(e?.message || '暂停失败')
  }
}

const resumeRunning = async () => {
  if (!runningProgress.value?.taskId) return
  try {
    const res = await videoStrmApi.resumeTask(runningProgress.value.taskId)
    if (res?.success) {
      runningProgress.value = res.data || runningProgress.value
      ElMessage.success(res.message || '已继续')
    } else {
      ElMessage.error(res?.message || '继续失败')
    }
  } catch (e) {
    ElMessage.error(e?.message || '继续失败')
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
  ElMessage.success('已触发刷新')
}

const testEmby = async () => {
  const res = await embyApi.test({ embyAccountId: String(taskForm.value.embyAccountId || '') })
  if (res?.data) {
    ElMessage.success('连接成功')
    await loadEmbyUsers()
  } else {
    ElMessage.error('连接失败')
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
  ElMessage.success('已触发重新生成')
  await fetchMappings()
}

const copyRedirectUrl = async (mappingId) => {
  const baseUrl = getBackendBaseUrl()
  const redirectUrl = `${baseUrl}/api/strm/redirect/${mappingId}`
  try {
    await navigator.clipboard.writeText(redirectUrl)
    ElMessage.success(`已复制重定向URL`)
  } catch (e) {
    ElMessage.error('复制失败')
  }
}

const deleteMapping = async (row) => {
  await ElMessageBox.confirm('确定解除映射吗？解除后不会再自动生成该条STRM。', '提示', { type: 'warning' })
  await videoStrmApi.deleteMapping(row.id)
  ElMessage.success('已解除')
  await fetchMappings()
}

const deleteStrm = async (row) => {
  await ElMessageBox.confirm('确定删除STRM文件吗？若任务开启删除联动，删除后可能会触发云端删除。', '提示', { type: 'warning' })
  await videoStrmApi.deleteStrm(row.id)
  ElMessage.success('已删除STRM')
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
        ElMessage.error('获取目录失败')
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
</script>

<style lang="scss" scoped>
.video-strm-page {
  padding: var(--space-6);
  max-width: 1400px;
  margin: 0 auto;
  
  @media (max-width: 768px) {
    padding: var(--space-4);
  }
}

.section-card {
  margin-bottom: var(--space-6);
}

.card-title {
  font-size: 1rem;
  font-weight: 600;
  color: var(--gray-900);
  letter-spacing: -0.3px;
}

.header-actions {
  display: flex;
  align-items: center;
  gap: var(--space-2);
  flex-wrap: wrap;
  
  @media (max-width: 768px) {
    .el-button:not(:first-child) {
      display: none;
    }
  }
}

.action-buttons {
  display: flex;
  align-items: center;
  gap: var(--space-2);
  flex-wrap: wrap;
}

.more-btn {
  padding: 4px 8px;
  color: var(--gray-500);
  transform: rotate(90deg);
  
  &:hover {
    color: var(--gray-900);
  }
}

.empty-tip {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: var(--space-2);
  padding: var(--space-8);
  color: var(--gray-500);
  background: var(--gray-50);
  border-radius: var(--radius-md);
  border: 1px dashed var(--gray-100);
}

.run-result {
  margin-top: var(--space-6);
  padding-top: var(--space-6);
  border-top: var(--shadow-border);
}

.pagination-wrapper {
  margin-top: var(--space-4);
  display: flex;
  justify-content: flex-end;
}

// Running Progress
.running-progress {
  background: var(--pure-white);
  border-radius: var(--radius-md);
  padding: var(--space-4);
  margin-bottom: var(--space-4);
  border-left: 3px solid var(--link-blue);
  box-shadow: var(--shadow-card);
  
  &.FAILED {
    border-left-color: var(--color-error);
    background: var(--color-error-light);
  }
  
  &.COMPLETED {
    border-left-color: var(--color-success);
    background: var(--color-success-light);
  }
  
  &.PAUSED {
    border-left-color: var(--color-warning);
    background: var(--color-warning-light);
  }
}

.progress-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: var(--space-3);
  flex-wrap: wrap;
  gap: var(--space-2);
}

.progress-title {
  display: flex;
  align-items: center;
  gap: var(--space-2);
  font-weight: 600;
  color: var(--gray-900);
  
  .status-icon {
    &.running {
      color: var(--link-blue);
      animation: rotate 2s linear infinite;
    }
    &.error { color: var(--color-error); }
    &.success { color: var(--color-success); }
    &.paused { color: var(--color-warning); }
  }
}

.progress-right {
  display: flex;
  align-items: center;
  gap: var(--space-3);
}

.progress-value {
  font-size: 0.875rem;
  color: var(--gray-600);
  font-weight: 500;
}

.progress-actions {
  display: flex;
  gap: var(--space-2);
}

.progress-detail {
  display: flex;
  flex-wrap: wrap;
  gap: var(--space-3);
  margin-top: var(--space-3);
  font-size: 0.8125rem;
  color: var(--gray-600);
  
  span {
    background: var(--pure-white);
    padding: var(--space-1) var(--space-2);
    border-radius: var(--radius-sm);
    border: var(--shadow-border);
  }
}

@keyframes rotate {
  from { transform: rotate(0deg); }
  to { transform: rotate(360deg); }
}

// Form styles
.form-section {
  margin-bottom: var(--space-6);
  
  &__title {
    font-size: 0.875rem;
    font-weight: 600;
    color: var(--gray-900);
    margin-bottom: var(--space-4);
    padding-bottom: var(--space-2);
    border-bottom: var(--shadow-border);
  }
}

.form-grid {
  display: grid;
  grid-template-columns: repeat(2, 1fr);
  gap: var(--space-5);
  
  @media (max-width: 640px) {
    grid-template-columns: 1fr;
  }
  
  .el-form-item {
    margin-bottom: 0;
  }
}

.form-row {
  display: flex;
  gap: var(--space-4);
  align-items: flex-start;
  
  .el-form-item {
    flex: 1;
    margin-bottom: 0;
  }
  
  @media (max-width: 640px) {
    flex-direction: column;
    gap: var(--space-4);
  }
}

.form-tip {
  font-size: 0.75rem;
  color: var(--gray-500);
  margin-top: var(--space-1);
  line-height: 1.5;
  
  &.inline-tip {
    margin-left: var(--space-3);
    margin-top: 0;
    display: inline-block;
  }
}

.switch-with-tip {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
}

.input-with-button {
  :deep(.el-input-group__append) {
    padding: 0;
    background: var(--gray-50);
    
    .el-button {
      border: none;
      border-radius: 0 var(--radius-sm) var(--radius-sm) 0;
      margin: 0;
      height: 100%;
      padding: 0 var(--space-4);
      color: var(--gray-500);
      
      &:hover {
        color: var(--link-blue);
        background: var(--gray-100);
      }
    }
  }
}

.form-item-with-button {
  margin-bottom: var(--space-6);
}

// Custom selector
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

// Library config
.library-config {
  background: var(--gray-50);
  border-radius: var(--radius-md);
  padding: var(--space-4);
  border: var(--shadow-border);
}

// Webhook URL item
.webhook-url-item {
  display: flex;
  align-items: center;
  gap: var(--space-3);
}

// Cloud directory browser
.cloud-dir-browser {
  border: var(--shadow-border);
  border-radius: var(--radius-md);
  overflow: hidden;
  
  .dir-breadcrumb {
    display: flex;
    justify-content: space-between;
    align-items: center;
    padding: var(--space-3) var(--space-4);
    background: var(--gray-50);
    border-bottom: var(--shadow-border);
    
    .current-path {
      display: flex;
      align-items: center;
      gap: var(--space-2);
      flex: 1;
      font-size: 0.875rem;
      color: var(--gray-600);
      white-space: nowrap;
      overflow: hidden;
      text-overflow: ellipsis;
    }
  }
  
  .dir-list {
    max-height: 300px;
    overflow-y: auto;
    min-height: 150px;
    
    .dir-item {
      display: flex;
      align-items: center;
      gap: var(--space-2);
      padding: var(--space-3) var(--space-4);
      border-bottom: var(--shadow-border);
      cursor: pointer;
      transition: all var(--transition-fast);
      
      &:hover {
        background: var(--gray-50);
      }
      
      &.selected {
        background: var(--badge-blue-bg);
      }
      
      &:last-child {
        border-bottom: none;
      }
      
      .dir-name {
        flex: 1;
        font-size: 0.875rem;
      }
    }
  }
  
  .selected-path {
    padding: var(--space-3) var(--space-4);
    background: var(--gray-50);
    border-top: var(--shadow-border);
    color: var(--gray-600);
    font-size: 0.8125rem;
    font-weight: 500;
  }
}

// Emby actions
.emby-actions {
  .el-button {
    display: inline-flex;
    align-items: center;
  }
}

// Search input
.search-input {
  :deep(.el-input__wrapper) {
    padding-left: var(--space-3);
  }
}
</style>
