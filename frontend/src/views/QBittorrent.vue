<template>
  <div class="page-container qbittorrent-page">
    <!-- Page Header with Hero Style -->
    <div class="page-header">
      <div class="header-text">
        <h1 class="display-hero">BT下载管理</h1>
        <span class="body-small">qBittorrent Manager</span>
      </div>
      <div class="header-actions">
        <el-select
          v-model="selectedAccountId"
          placeholder="选择账户"
          size="default"
          @change="handleAccountChange"
          style="width: 260px"
          :disabled="loading"
        >
          <template #prefix>
            <LucideIcon name="Server" size="16" />
          </template>
          <el-option
            v-for="acc in accounts"
            :key="acc.id"
            :label="getAccountDisplayLabel(acc)"
            :value="acc.id"
          />
        </el-select>
        <el-button type="primary" @click="showAddTorrentDialog" :disabled="!selectedAccount">
          <LucideIcon name="Plus" size="16" /> 添加任务
        </el-button>
        <el-button @click="refreshTorrents" :loading="loading" :disabled="!selectedAccount">
          <LucideIcon name="RefreshCw" size="16" /> 刷新
        </el-button>
        <el-button @click="settingsDrawerVisible = true">
          <LucideIcon name="Settings" size="16" /> 设置
        </el-button>
      </div>
    </div>

    <!-- Stats Grid -->
    <div class="stats-grid" v-if="selectedAccount">
      <div class="stat-card">
        <div class="stat-icon stat-icon-gray">
          <LucideIcon name="ArrowDown" size="20" />
        </div>
        <div class="stat-info">
          <div class="stat-label">下载速度</div>
          <div class="stat-value">{{ formatSpeed(transferInfo?.dl_info_speed) }}</div>
        </div>
      </div>
      <div class="stat-card">
        <div class="stat-icon stat-icon-gray">
          <LucideIcon name="ArrowUp" size="20" />
        </div>
        <div class="stat-info">
          <div class="stat-label">上传速度</div>
          <div class="stat-value">{{ formatSpeed(transferInfo?.up_info_speed) }}</div>
        </div>
      </div>
      <div class="stat-card" :class="{ 'stat-card-active': statusFilter === 'all' }" @click="statusFilter = 'all'">
        <div class="stat-icon stat-icon-gray">
          <LucideIcon name="Layers" size="20" />
        </div>
        <div class="stat-info">
          <div class="stat-label">任务总数</div>
          <div class="stat-value">{{ torrents.length }}</div>
        </div>
      </div>
      <div class="stat-card" :class="{ 'stat-card-active': statusFilter === 'completed' }" @click="statusFilter = 'completed'">
        <div class="stat-icon stat-icon-gray">
          <LucideIcon name="CheckCircle" size="20" />
        </div>
        <div class="stat-info">
          <div class="stat-label">已完成</div>
          <div class="stat-value">{{ completedCount }}</div>
        </div>
      </div>
    </div>

    <!-- Task List Card -->
    <div class="vercel-card task-list-card">
      <div class="filter-bar">
        <el-radio-group v-model="statusFilter" size="small">
          <el-radio-button label="all">全部</el-radio-button>
          <el-radio-button label="downloading">下载中</el-radio-button>
          <el-radio-button label="seeding">做种</el-radio-button>
          <el-radio-button label="queued">排队</el-radio-button>
          <el-radio-button label="paused">暂停</el-radio-button>
          <el-radio-button label="completed">完成</el-radio-button>
          <el-radio-button label="error">错误</el-radio-button>
        </el-radio-group>
        <div class="filter-right">
          <el-select v-model="categoryFilter" placeholder="分类筛选" clearable size="small" style="width: 140px;" v-if="categories.length > 0">
            <el-option v-for="cat in categories" :key="cat" :label="cat" :value="cat" />
          </el-select>
          <el-input
            v-model="searchKeyword"
            placeholder="搜索任务名称..."
            clearable
            size="small"
            style="width: 200px"
          >
            <template #prefix>
              <LucideIcon name="Search" size="14" />
            </template>
          </el-input>
        </div>
      </div>

      <el-table
        :data="filteredTorrents"
        style="width: 100%"
        v-loading="loading"
        :height="tableHeight"
      >
        <el-table-column prop="name" label="名称" min-width="300" show-overflow-tooltip>
          <template #default="{ row }">
            <div class="torrent-name-cell">
              <LucideIcon name="File" size="16" class="file-icon" />
              <span>{{ row.name }}</span>
            </div>
          </template>
        </el-table-column>
        <el-table-column prop="size" label="大小" width="100">
          <template #default="{ row }">{{ formatBytes(row.size) }}</template>
        </el-table-column>
        <el-table-column prop="progress" label="进度" width="180">
          <template #default="{ row }">
            <el-progress :percentage="Math.round(row.progress * 100)" :status="getProgressStatus(row)" :stroke-width="6" />
          </template>
        </el-table-column>
        <el-table-column prop="dlspeed" label="下载速度" width="120">
          <template #default="{ row }">
            <span :class="{ 'speed-active': row.dlspeed > 0 }">{{ formatSpeed(row.dlspeed) }}</span>
          </template>
        </el-table-column>
        <el-table-column prop="state" label="状态" width="110">
          <template #default="{ row }">
            <el-tag :type="getStateType(row.state)" size="small" effect="light">{{ getStateText(row.state) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="200" fixed="right" align="center">
          <template #default="{ row }">
            <div class="action-buttons">
              <el-button size="small" @click="showFilesDialog(row)" circle class="btn-icon-action">
                <LucideIcon name="File" size="14" />
              </el-button>
              <el-button size="small" @click="showRenameDialog(row)" circle class="btn-icon-action">
                <LucideIcon name="Pencil" size="14" />
              </el-button>
              <el-button 
                size="small" 
                @click="toggleTorrent(row)" 
                circle 
                :class="isPaused(row) ? 'btn-icon-success' : 'btn-icon-warning'"
              >
                <LucideIcon :name="isPaused(row) ? 'Play' : 'Pause'" size="14" />
              </el-button>
              <el-button size="small" @click="confirmDeleteTorrent(row)" circle class="btn-icon-delete">
                <LucideIcon name="Trash2" size="14" />
              </el-button>
            </div>
          </template>
        </el-table-column>
        <template #empty>
          <el-empty description="暂无下载任务" :image-size="100" />
        </template>
      </el-table>
    </div>

    <!-- ====== 高频弹窗（保留） ====== -->

    <!-- 添加任务弹窗 -->
    <el-dialog v-model="addTorrentDialogVisible" title="添加下载任务" width="680px" class="modern-dialog" destroy-on-close>
      <el-tabs v-model="addTorrentTab" type="card">
        <el-tab-pane label="链接" name="url">
          <el-form :model="addTorrentForm" label-width="110px">
            <el-form-item label="链接">
              <el-input v-model="addTorrentForm.url" type="textarea" :rows="3" placeholder="磁力链接、ed2k链接或种子URL" />
            </el-form-item>
          </el-form>
        </el-tab-pane>
        <el-tab-pane label="文件" name="file">
          <el-upload drag :auto-upload="false" :limit="1" :on-change="onTorrentFileSelected" :on-remove="onTorrentFileRemoved">
            <LucideIcon name="CloudUpload" size="24" />
            <div class="el-upload__text">拖拽种子文件到这里，或点击选择</div>
          </el-upload>
        </el-tab-pane>
      </el-tabs>
      <el-form :model="addTorrentForm" label-position="top" style="margin-top: 16px">
        <div class="form-row">
          <el-form-item label="保存路径" style="flex: 1">
            <el-input v-model="addTorrentForm.savePath" placeholder="留空使用默认路径" />
          </el-form-item>
          <el-form-item label="分类" style="flex: 0 0 160px">
            <el-select v-model="addTorrentForm.category" filterable allow-create default-first-option placeholder="可选" style="width: 100%">
              <el-option v-for="c in categories" :key="c" :label="c" :value="c" />
            </el-select>
          </el-form-item>
        </div>
        <div class="form-row">
          <el-form-item label="内容布局" style="flex: 1">
            <el-select v-model="addTorrentForm.contentLayout" placeholder="可选" style="width: 100%">
              <el-option label="原始(Original)" value="Original" />
              <el-option label="子文件夹(Subfolder)" value="Subfolder" />
              <el-option label="不建文件夹(NoSubfolder)" value="NoSubfolder" />
            </el-select>
          </el-form-item>
          <el-form-item label="标签" style="flex: 1">
            <el-input v-model="addTorrentForm.tags" placeholder="可选，多个标签用逗号分隔" />
          </el-form-item>
        </div>
        <div class="form-row">
          <el-form-item label="下载限速" style="flex: 1">
            <el-input-number v-model="addTorrentForm.dlLimitKib" :min="0" :max="10485760" controls-position="right" placeholder="不限制" style="width: 100%" />
          </el-form-item>
          <el-form-item label="上传限速" style="flex: 1">
            <el-input-number v-model="addTorrentForm.upLimitKib" :min="0" :max="10485760" controls-position="right" placeholder="不限制" style="width: 100%" />
          </el-form-item>
          <el-form-item label="做种比率" style="flex: 1">
            <el-input-number v-model="addTorrentForm.ratioLimit" :min="0" :max="999" :step="0.1" controls-position="right" placeholder="不限制" style="width: 100%" />
          </el-form-item>
          <el-form-item label="做种时间(分)" style="flex: 1">
            <el-input-number v-model="addTorrentForm.seedingTimeLimitMinutes" :min="0" :max="525600" controls-position="right" placeholder="不限制" style="width: 100%" />
          </el-form-item>
        </div>
        <div class="switch-row">
          <el-switch v-model="addTorrentForm.paused" active-text="暂停添加" inactive-text="立即下载" />
          <el-switch v-model="addTorrentForm.skipChecking" active-text="跳过校验" inactive-text="需要校验" />
          <el-switch v-model="addTorrentForm.sequentialDownload" active-text="顺序下载" inactive-text="同时下载" />
          <el-switch v-model="addTorrentForm.firstLastPiecePrio" active-text="首末优先" inactive-text="普通" />
        </div>
      </el-form>
      <template #footer>
        <el-button @click="addTorrentDialogVisible = false">取消</el-button>
        <el-button type="primary" @click="addTorrent" :loading="addingTorrent">添加</el-button>
      </template>
    </el-dialog>

    <!-- 文件列表弹窗 -->
    <el-dialog v-model="filesDialogVisible" title="文件列表" width="700px" class="modern-dialog">
      <el-table :data="torrentFiles" style="width: 100%" max-height="400">
        <el-table-column prop="name" label="文件名" min-width="300" show-overflow-tooltip />
        <el-table-column prop="size" label="大小" width="100">
          <template #default="{ row }">{{ formatBytes(row.size) }}</template>
        </el-table-column>
        <el-table-column prop="progress" label="进度" width="120">
          <template #default="{ row }">
            <el-progress :percentage="Math.round(row.progress * 100)" :stroke-width="4" />
          </template>
        </el-table-column>
        <el-table-column prop="priority" label="优先级" width="100">
          <template #default="{ row }">
            <el-tag :type="getPriorityType(row.priority)" size="small">{{ getPriorityText(row.priority) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="120" align="center">
          <template #default="{ row }">
            <el-button size="small" @click="toggleFileDownload(row)" plain>{{ row.priority === 0 ? '恢复下载' : '暂停下载' }}</el-button>
          </template>
        </el-table-column>
      </el-table>
    </el-dialog>

    <!-- 重命名弹窗 -->
    <el-dialog v-model="renameDialogVisible" title="重命名任务" width="520px" class="modern-dialog">
      <el-form label-width="110px">
        <el-form-item label="新名称">
          <el-input v-model="renameForm.name" placeholder="请输入新名称" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="renameDialogVisible = false">取消</el-button>
        <el-button type="primary" @click="submitRenameTorrent" :loading="renamingTorrent">保存</el-button>
      </template>
    </el-dialog>

    <!-- ====== 设置抽屉 ====== -->
    <el-drawer v-model="settingsDrawerVisible" title="设置" size="680px" direction="rtl" destroy-on-close>
      <el-tabs v-model="settingsTab" tab-position="left">
        <!-- 账户管理 -->
        <el-tab-pane label="账户管理" name="accounts">
          <div style="display: flex; justify-content: flex-end; margin-bottom: 16px">
            <el-button type="primary" size="small" @click="showAccountDialog()">
              <LucideIcon name="Plus" size="14" /> 添加账户
            </el-button>
          </div>
          <el-table :data="accounts" style="width: 100%" size="small">
            <el-table-column prop="name" label="名称" min-width="120" />
            <el-table-column prop="serverUrl" label="服务器" min-width="200" show-overflow-tooltip />
            <el-table-column prop="enabled" label="状态" width="80">
              <template #default="{ row }">
                <el-tag :type="row.enabled ? 'success' : 'info'" size="small">{{ row.enabled ? '启用' : '禁用' }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column label="操作" width="100" align="center">
              <template #default="{ row }">
                <el-button size="small" @click="showAccountDialog(row)" circle plain>
                  <LucideIcon name="Pencil" size="14" />
                </el-button>
              </template>
            </el-table-column>
          </el-table>

          <!-- 账户编辑内联 -->
          <el-dialog v-model="accountDialogVisible" :title="editingAccount?.id ? '编辑账户' : '添加账户'" width="520px" :close-on-click-modal="false" append-to-body destroy-on-close>
            <el-form :model="accountForm" label-position="top">
              <div class="form-row">
                <el-form-item label="名称" style="flex: 1">
                  <el-input v-model="accountForm.name" placeholder="如：主下载器" />
                </el-form-item>
                <el-form-item label="启用" style="flex: 0 0 100px">
                  <el-switch v-model="accountForm.enabled" active-text="启用" inactive-text="禁用" />
                </el-form-item>
              </div>
              <el-form-item label="服务器地址">
                <el-input v-model="accountForm.serverUrl" placeholder="如：http://192.168.1.1:8080" />
              </el-form-item>
              <div class="form-row">
                <el-form-item label="用户名" style="flex: 1">
                  <el-input v-model="accountForm.username" placeholder="qBittorrent用户名" />
                </el-form-item>
                <el-form-item label="密码" style="flex: 1">
                  <el-input v-model="accountForm.password" type="password" show-password placeholder="qBittorrent密码" />
                </el-form-item>
              </div>
              <el-form-item label="默认保存路径">
                <el-input v-model="accountForm.defaultSavePath" placeholder="如：/downloads" />
              </el-form-item>
              <el-form-item label="自动处理排除">
                <div style="display: flex; align-items: center; gap: 10px">
                  <el-switch v-model="accountForm.autoProcessExcluded" active-text="开启" inactive-text="关闭" />
                  <el-input-number v-if="accountForm.autoProcessExcluded" v-model="accountForm.processExcludedIntervalMinutes" :min="1" :max="10080" controls-position="right" style="width: 140px" />
                  <span v-if="accountForm.autoProcessExcluded" style="font-size: 13px; color: var(--gray-500)">分钟</span>
                </div>
              </el-form-item>
            </el-form>
            <template #footer>
              <el-button @click="accountDialogVisible = false">取消</el-button>
              <el-button type="primary" @click="saveAccount" :loading="savingAccount">保存</el-button>
            </template>
          </el-dialog>
        </el-tab-pane>

        <!-- 排除规则 -->
        <el-tab-pane label="排除规则" name="excluded">
          <div style="display: flex; align-items: center; gap: 8px; margin-bottom: 16px">
            <el-input v-model="newExcludedTerm" placeholder="输入排除关键词" style="width: 200px" @keyup.enter="addExcludedTerm" />
            <el-button type="primary" size="small" @click="addExcludedTerm" :disabled="!newExcludedTerm.trim()">添加</el-button>
            <div style="flex: 1"></div>
            <el-button size="small" @click="processExcluded" :disabled="!selectedAccount" :loading="processingExcluded" plain>执行排除</el-button>
            <el-button size="small" @click="exportExcludedTermsToFile" plain>导出</el-button>
            <el-button size="small" @click="triggerImportExcludedTerms" plain>导入</el-button>
          </div>
          <input ref="excludedImportInputRef" type="file" accept="application/json" style="display: none" @change="handleExcludedImportChange" />
          <el-table :data="excludedTerms" style="width: 100%" max-height="400" size="small">
            <el-table-column prop="term" label="关键词" />
            <el-table-column prop="description" label="描述" />
            <el-table-column label="操作" width="80" align="center">
              <template #default="{ row }">
                <el-button class="btn-danger-light" size="small" @click="removeExcludedTerm(row.id)" circle>
                  <LucideIcon name="Trash2" size="14" />
                </el-button>
              </template>
            </el-table-column>
          </el-table>
        </el-tab-pane>

        <!-- Emby联动 -->
        <el-tab-pane label="Emby联动" name="emby">
          <div style="margin-bottom: 16px">
            <h4 style="margin: 0 0 12px 0; color: var(--gray-900);">映射列表</h4>
            <el-table :data="embyMappings" style="width: 100%" max-height="240" size="small">
              <el-table-column prop="libraryName" label="媒体库" min-width="120" show-overflow-tooltip />
              <el-table-column prop="qbCategory" label="分类" min-width="100" show-overflow-tooltip />
              <el-table-column prop="downloadPath" label="下载路径" min-width="160" show-overflow-tooltip />
              <el-table-column prop="autoRefresh" label="刷新" width="60">
                <template #default="{ row }">
                  <el-tag size="small" :type="row.autoRefresh ? 'success' : 'info'">{{ row.autoRefresh ? '是' : '否' }}</el-tag>
                </template>
              </el-table-column>
              <el-table-column prop="syncDelete" label="联删" width="60">
                <template #default="{ row }">
                  <el-tag size="small" :type="row.syncDelete ? 'warning' : 'info'">{{ row.syncDelete ? '是' : '否' }}</el-tag>
                </template>
              </el-table-column>
              <el-table-column label="" width="60" align="center">
                <template #default="{ row }">
                  <el-button class="btn-danger-light" size="small" @click="deleteEmbyMapping(row.id)" circle>
                    <LucideIcon name="Trash2" size="14" />
                  </el-button>
                </template>
              </el-table-column>
            </el-table>
          </div>
          <h4 style="margin: 0 0 12px 0; color: var(--gray-900);">新增映射</h4>
          <el-form :model="embyMappingForm" label-width="80px" size="small">
            <el-form-item label="Emby账号">
              <el-select v-model="embyMappingForm.embyAccountId" filterable style="width: 100%" @change="handleEmbyAccountChange">
                <el-option v-for="a in embyAccounts" :key="a.id" :label="`${a.name} (${a.status || ''})`" :value="a.id" />
              </el-select>
            </el-form-item>
            <el-form-item label="Emby用户">
              <el-select v-model="embyMappingForm.userId" filterable style="width: 100%" @change="handleEmbyUserChange" :disabled="!embyMappingForm.embyAccountId">
                <el-option v-for="u in embyUsers" :key="u.id" :label="u.name || u.id" :value="u.id" />
              </el-select>
            </el-form-item>
            <el-form-item label="媒体库">
              <el-select v-model="embyMappingForm.libraryId" filterable style="width: 100%" :disabled="!embyMappingForm.userId" @change="handleLibraryChange">
                <el-option v-for="l in embyLibraries" :key="l.id" :label="l.name || l.id" :value="l.id" />
              </el-select>
            </el-form-item>
            <el-form-item label="分类">
              <el-select v-model="embyMappingForm.qbCategory" filterable allow-create default-first-option placeholder="可选" style="width: 100%">
                <el-option v-for="c in categories" :key="c" :label="c" :value="c" />
              </el-select>
            </el-form-item>
            <el-form-item label="下载路径">
              <el-input v-model="embyMappingForm.downloadPath" placeholder="例如：D:\\Downloads\\Movies" />
            </el-form-item>
            <div class="form-row" style="gap: 24px">
              <el-form-item label="完成刷新"><el-switch v-model="embyMappingForm.autoRefresh" /></el-form-item>
              <el-form-item label="联删种子"><el-switch v-model="embyMappingForm.syncDelete" /></el-form-item>
            </div>
          </el-form>
          <div style="display: flex; justify-content: flex-end; gap: 8px; margin-top: 12px">
            <el-button size="small" @click="resetEmbyMappingForm">重置</el-button>
            <el-button type="primary" size="small" @click="createEmbyMapping" :disabled="!selectedAccount">保存</el-button>
          </div>
        </el-tab-pane>

        <!-- 全局限速 -->
        <el-tab-pane label="全局限速" name="speed">
          <el-form label-width="130px">
            <el-form-item label="限速模式">
              <div style="display: flex; align-items: center; gap: 10px">
                <el-tag :type="transferLimits.speedLimitsMode === 1 ? 'success' : 'info'">
                  {{ transferLimits.speedLimitsMode === 1 ? '已开启' : '已关闭' }}
                </el-tag>
                <el-button size="small" @click="toggleGlobalSpeedMode">切换</el-button>
              </div>
            </el-form-item>
            <el-form-item label="下载限速(KiB/s)">
              <el-input-number v-model="globalSpeedForm.downloadLimitKib" :min="0" :max="10485760" style="width: 100%" />
            </el-form-item>
            <el-form-item label="上传限速(KiB/s)">
              <el-input-number v-model="globalSpeedForm.uploadLimitKib" :min="0" :max="10485760" style="width: 100%" />
            </el-form-item>
            <el-form-item>
              <el-button type="primary" @click="applyGlobalSpeedLimits">保存</el-button>
            </el-form-item>
          </el-form>
        </el-tab-pane>

        <!-- 全局设置 -->
        <el-tab-pane label="全局设置" name="preferences">
          <el-form v-loading="preferencesLoading" label-width="150px">
            <el-form-item label="启用队列">
              <el-switch v-model="preferencesForm.queueing_enabled" />
            </el-form-item>
            <el-form-item label="最大活动下载数">
              <el-input-number v-model="preferencesForm.max_active_downloads" :min="0" :max="999" />
            </el-form-item>
            <el-form-item label="最大活动上传数">
              <el-input-number v-model="preferencesForm.max_active_uploads" :min="0" :max="999" />
            </el-form-item>
            <el-form-item label="最大活动Torrent数">
              <el-input-number v-model="preferencesForm.max_active_torrents" :min="0" :max="999" />
            </el-form-item>
            <el-form-item label="做种比率限制">
              <el-switch v-model="preferencesForm.max_ratio_enabled" />
            </el-form-item>
            <el-form-item label="最大做种比率" v-if="preferencesForm.max_ratio_enabled">
              <el-input-number v-model="preferencesForm.max_ratio" :min="0" :max="999" :step="0.1" />
            </el-form-item>
            <el-form-item label="做种时间限制">
              <el-switch v-model="preferencesForm.max_seeding_time_enabled" />
            </el-form-item>
            <el-form-item label="最大做种时间(分)" v-if="preferencesForm.max_seeding_time_enabled">
              <el-input-number v-model="preferencesForm.max_seeding_time" :min="0" :max="525600" />
            </el-form-item>
            <el-form-item>
              <el-button type="primary" @click="savePreferences" :loading="preferencesSaving">保存</el-button>
            </el-form-item>
          </el-form>
        </el-tab-pane>

        <!-- qB日志 -->
        <el-tab-pane label="qB日志" name="logs">
          <div style="display: flex; align-items: center; gap: 10px; flex-wrap: wrap; margin-bottom: 10px">
            <el-switch v-model="qbLogAutoRefresh" active-text="自动刷新" inactive-text="手动" />
            <el-checkbox v-model="qbLogLevels.normal">普通</el-checkbox>
            <el-checkbox v-model="qbLogLevels.info">信息</el-checkbox>
            <el-checkbox v-model="qbLogLevels.warning">警告</el-checkbox>
            <el-checkbox v-model="qbLogLevels.critical">严重</el-checkbox>
            <el-button size="small" @click="fetchQbLogs" :loading="qbLogLoading">拉取</el-button>
            <el-button size="small" @click="clearQbLogs" plain>清空</el-button>
          </div>
          <el-table :data="qbLogs" style="width: 100%" height="420" v-loading="qbLogLoading" size="small">
            <el-table-column prop="timestamp" label="时间" width="170" />
            <el-table-column prop="type" label="级别" width="70">
              <template #default="{ row }">
                <el-tag :type="getLogTypeTag(row.type)" size="small">{{ getLogTypeText(row.type) }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column prop="message" label="内容" min-width="300" show-overflow-tooltip />
          </el-table>
        </el-tab-pane>
      </el-tabs>
    </el-drawer>
  </div>
</template>

<script setup>
import { ref, onMounted, onUnmounted, computed, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import LucideIcon from '@/components/LucideIcon'
import { Client } from '@stomp/stompjs'
import {
  getQBAccounts, createQBAccount, updateQBAccount, deleteQBAccount, testQBConnection,
  getTorrents, getTorrentFiles, addTorrent as apiAddTorrent, addTorrentAdvanced as apiAddTorrentAdvanced, addTorrentFromFile as apiAddTorrentFromFile, deleteTorrent,
  pauseTorrent, resumeTorrent, renameTorrent as apiRenameTorrent, setFilePriority,
  processExcludedTerms as apiProcessExcluded, getExcludedTerms, addExcludedTerm as apiAddExcludedTerm, deleteExcludedTerm,
  importExcludedTerms, exportExcludedTerms, getCategories,
  getTransferLimits, setGlobalDownloadLimit, setGlobalUploadLimit, toggleSpeedLimitsMode,
  getPreferences, setPreferences, getMainLog
} from '@/api/qbittorrentApi'
import { embyAccountsApi } from '@/api/embyAccounts'
import { embyToolsApi } from '@/api/embyTools'
import { getWsBaseUrl } from '@/utils/desktopRuntime'
import { embyLibraryMappingsApi } from '@/api/embyLibraryMappings'

const getAccountDisplayLabel = (acc) => {
  if (!acc) return ''
  const name = String(acc.name || '').trim()
  const url = String(acc.serverUrl || '').trim()
  if (name && url) return `${name} (${url})`
  return name || url
}

const accounts = ref([])
const selectedAccount = ref(null)
const selectedAccountId = ref(null)
const torrents = ref([])
const torrentFiles = ref([])
const excludedTerms = ref([])
const categories = ref([])
const transferInfo = ref(null)
const transferLimits = ref({ downloadLimit: null, uploadLimit: null, speedLimitsMode: null })
const globalSpeedForm = ref({ downloadLimitKib: 0, uploadLimitKib: 0 })
const loading = ref(false)
const savingAccount = ref(false)
const addingTorrent = ref(false)
const processingExcluded = ref(false)
const statusFilter = ref('all')
const categoryFilter = ref('')

const settingsDrawerVisible = ref(false)
const settingsTab = ref('accounts')
const searchKeyword = ref('')
const tableHeight = ref('calc(100vh - 420px)')

const accountDialogVisible = ref(false)
const addTorrentDialogVisible = ref(false)
const addTorrentTab = ref('url')
const filesDialogVisible = ref(false)
const renameDialogVisible = ref(false)
const renamingTorrent = ref(false)
const excludedImportInputRef = ref(null)
const embyAccounts = ref([])
const embyUsers = ref([])
const embyLibraries = ref([])
const embyMappings = ref([])
const embyMappingForm = ref({
  embyAccountId: null,
  userId: '',
  libraryId: '',
  libraryName: '',
  downloadPath: '',
  qbCategory: '',
  autoRefresh: true,
  syncDelete: true
})

const preferencesLoading = ref(false)
const preferencesSaving = ref(false)
const preferencesForm = ref({
  queueing_enabled: true,
  max_active_downloads: 3,
  max_active_uploads: 3,
  max_active_torrents: 5,
  max_ratio_enabled: false,
  max_ratio: 2,
  max_seeding_time_enabled: false,
  max_seeding_time: 60
})

const qbLogLoading = ref(false)
const qbLogAutoRefresh = ref(true)
const qbLogLevels = ref({ normal: true, info: true, warning: true, critical: true })
const qbLogLastKnownId = ref(0)
const qbLogs = ref([])
let qbLogTimer = null

const editingAccount = ref(null)
const accountForm = ref({
  name: '',
  serverUrl: '',
  username: '',
  password: '',
  defaultSavePath: '',
  enabled: true,
  autoProcessExcluded: false,
  processExcludedIntervalMinutes: 60
})

const addTorrentForm = ref({
  url: '',
  savePath: '',
  category: '',
  file: null,
  tags: '',
  paused: false,
  contentLayout: '',
  dlLimitKib: null,
  upLimitKib: null,
  ratioLimit: null,
  seedingTimeLimitMinutes: null,
  skipChecking: false,
  sequentialDownload: false,
  firstLastPiecePrio: false
})

const newExcludedTerm = ref('')
const currentTorrent = ref(null)
const renameTarget = ref(null)
const renameForm = ref({ name: '' })

let stompClient = null
let progressSubscription = null

const fetchAccounts = async () => {
  const res = await getQBAccounts()
  if (res.success) {
    accounts.value = res.data || []
    if (accounts.value.length > 0 && !selectedAccount.value) {
      selectAccount(accounts.value[0])
    }
  }
}

const selectAccount = (account) => {
  selectedAccount.value = account
  selectedAccountId.value = account.id
  loadCategories()
  loadTransferLimits()
  refreshTorrents()
}

const handleAccountChange = (val) => {
  const acc = accounts.value.find(a => a.id === val)
  if (acc) {
    selectAccount(acc)
  }
}

const loadEmbyAccounts = async () => {
  const res = await embyAccountsApi.list()
  if (res.success) {
    embyAccounts.value = res.data || []
  }
}

const loadEmbyMappings = async () => {
  if (!selectedAccount.value) return
  const res = await embyLibraryMappingsApi.list({ qbittorrentAccountId: selectedAccount.value.id })
  if (res.success) {
    embyMappings.value = res.data || []
  }
}

const resetEmbyMappingForm = () => {
  embyUsers.value = []
  embyLibraries.value = []
  embyMappingForm.value = {
    embyAccountId: null,
    userId: '',
    libraryId: '',
    libraryName: '',
    downloadPath: selectedAccount.value?.defaultSavePath || '',
    qbCategory: '',
    autoRefresh: true,
    syncDelete: true
  }
}

const handleEmbyAccountChange = async () => {
  embyMappingForm.value.userId = ''
  embyMappingForm.value.libraryId = ''
  embyMappingForm.value.libraryName = ''
  embyLibraries.value = []
  if (!embyMappingForm.value.embyAccountId) {
    embyUsers.value = []
    return
  }
  const res = await embyToolsApi.listUsers({ embyAccountId: embyMappingForm.value.embyAccountId })
  if (res.success) {
    embyUsers.value = res.data || []
  }
}

const handleEmbyUserChange = async () => {
  embyMappingForm.value.libraryId = ''
  embyMappingForm.value.libraryName = ''
  embyLibraries.value = []
  if (!embyMappingForm.value.embyAccountId || !embyMappingForm.value.userId) return
  const res = await embyToolsApi.listLibraries({
    embyAccountId: embyMappingForm.value.embyAccountId,
    userId: embyMappingForm.value.userId
  })
  if (res.success) {
    embyLibraries.value = res.data || []
  }
}

const handleLibraryChange = () => {
  const lib = (embyLibraries.value || []).find(l => l.id === embyMappingForm.value.libraryId)
  embyMappingForm.value.libraryName = lib?.name || lib?.id || ''
}

const createEmbyMapping = async () => {
  if (!selectedAccount.value) return
  const f = embyMappingForm.value
  if (!f.embyAccountId || !f.libraryId || !f.libraryName) {
    ElMessage.warning('请完善映射信息')
    return
  }
  if (!String(f.qbCategory || '').trim() && !String(f.downloadPath || '').trim()) {
    ElMessage.warning('请填写分类或下载路径')
    return
  }
  const res = await embyLibraryMappingsApi.create({
    embyAccountId: f.embyAccountId,
    qbittorrentAccountId: selectedAccount.value.id,
    libraryId: f.libraryId,
    libraryName: f.libraryName,
    downloadPath: f.downloadPath,
    qbCategory: f.qbCategory,
    autoRefresh: f.autoRefresh,
    syncDelete: f.syncDelete
  })
  if (res.success) {
    ElMessage.success('保存成功')
    await loadEmbyMappings()
    resetEmbyMappingForm()
  } else {
    ElMessage.error(res.message || '保存失败')
  }
}

const deleteEmbyMapping = async (id) => {
  try {
    await ElMessageBox.confirm('确定删除该映射吗？', '确认删除', { type: 'warning' })
    const res = await embyLibraryMappingsApi.delete(id)
    if (res.success) {
      ElMessage.success('已删除')
      loadEmbyMappings()
    }
  } catch (e) {}
}

const loadCategories = async () => {
  if (!selectedAccount.value) return
  const res = await getCategories(selectedAccount.value.id)
  if (res.success) {
    categories.value = (res.data || []).filter(Boolean)
  }
}

const loadTransferLimits = async () => {
  if (!selectedAccount.value) return
  const res = await getTransferLimits(selectedAccount.value.id)
  if (res.success) {
    transferLimits.value = {
      downloadLimit: res.data?.downloadLimit ?? null,
      uploadLimit: res.data?.uploadLimit ?? null,
      speedLimitsMode: res.data?.speedLimitsMode ?? null
    }
  }
}

const toggleGlobalSpeedMode = async () => {
  if (!selectedAccount.value) return
  const res = await toggleSpeedLimitsMode(selectedAccount.value.id)
  if (res.success) {
    await loadTransferLimits()
    ElMessage.success('已切换')
  } else {
    ElMessage.error(res.message || '切换失败')
  }
}

const applyGlobalSpeedLimits = async () => {
  if (!selectedAccount.value) return
  const accountId = selectedAccount.value.id
  const dl = Math.max(0, Number(globalSpeedForm.value.downloadLimitKib || 0)) * 1024
  const ul = Math.max(0, Number(globalSpeedForm.value.uploadLimitKib || 0)) * 1024
  const r1 = await setGlobalDownloadLimit(accountId, dl)
  if (!r1.success) {
    ElMessage.error(r1.message || '设置下载限速失败')
    return
  }
  const r2 = await setGlobalUploadLimit(accountId, ul)
  if (!r2.success) {
    ElMessage.error(r2.message || '设置上传限速失败')
    return
  }
  ElMessage.success('已保存')
  await loadTransferLimits()
}

const loadPreferencesData = async () => {
  if (!selectedAccount.value) return
  preferencesLoading.value = true
  try {
    const res = await getPreferences(selectedAccount.value.id)
    if (res.success) {
      const d = res.data || {}
      preferencesForm.value = {
        ...preferencesForm.value,
        queueing_enabled: d.queueing_enabled ?? preferencesForm.value.queueing_enabled,
        max_active_downloads: d.max_active_downloads ?? preferencesForm.value.max_active_downloads,
        max_active_uploads: d.max_active_uploads ?? preferencesForm.value.max_active_uploads,
        max_active_torrents: d.max_active_torrents ?? preferencesForm.value.max_active_torrents,
        max_ratio_enabled: d.max_ratio_enabled ?? preferencesForm.value.max_ratio_enabled,
        max_ratio: d.max_ratio ?? preferencesForm.value.max_ratio,
        max_seeding_time_enabled: d.max_seeding_time_enabled ?? preferencesForm.value.max_seeding_time_enabled,
        max_seeding_time: d.max_seeding_time ?? preferencesForm.value.max_seeding_time
      }
    } else {
      ElMessage.error(res.message || '获取设置失败')
    }
  } finally {
    preferencesLoading.value = false
  }
}

const savePreferences = async () => {
  if (!selectedAccount.value) return
  preferencesSaving.value = true
  try {
    const payload = { ...preferencesForm.value }
    const res = await setPreferences(selectedAccount.value.id, payload)
    if (res.success) {
      ElMessage.success('保存成功')
    } else {
      ElMessage.error(res.message || '保存失败')
    }
  } finally {
    preferencesSaving.value = false
  }
}

const clearQbLogs = () => {
  qbLogs.value = []
  qbLogLastKnownId.value = 0
}

const startQbLogPolling = () => {
  stopQbLogPolling()
  qbLogTimer = setInterval(() => {
    if (!settingsDrawerVisible.value) return
    if (!qbLogAutoRefresh.value) return
    fetchQbLogs()
  }, 2000)
}

const stopQbLogPolling = () => {
  if (qbLogTimer) {
    clearInterval(qbLogTimer)
    qbLogTimer = null
  }
}

const fetchQbLogs = async () => {
  if (!selectedAccount.value) return
  qbLogLoading.value = true
  try {
    const res = await getMainLog(selectedAccount.value.id, {
      lastKnownId: qbLogLastKnownId.value,
      normal: qbLogLevels.value.normal,
      info: qbLogLevels.value.info,
      warning: qbLogLevels.value.warning,
      critical: qbLogLevels.value.critical
    })
    if (res.success) {
      const items = Array.isArray(res.data) ? res.data : []
      if (items.length) {
        qbLogs.value.push(...items)
        const maxId = items.reduce((m, it) => Math.max(m, Number(it.id || 0)), qbLogLastKnownId.value)
        qbLogLastKnownId.value = maxId
        if (qbLogs.value.length > 2000) {
          qbLogs.value.splice(0, qbLogs.value.length - 2000)
        }
      }
    } else {
      ElMessage.error(res.message || '拉取日志失败')
    }
  } finally {
    qbLogLoading.value = false
  }
}

const getLogTypeText = (t) => {
  const v = Number(t)
  if (v === 1) return 'N'
  if (v === 2) return 'I'
  if (v === 4) return 'W'
  if (v === 8) return 'C'
  return String(t ?? '')
}

const getLogTypeTag = (t) => {
  const v = Number(t)
  if (v === 8) return 'danger'
  if (v === 4) return 'warning'
  if (v === 2) return 'info'
  return ''
}

const refreshTorrents = async () => {
  if (!selectedAccount.value) return
  loading.value = true
  try {
    const res = await getTorrents(selectedAccount.value.id)
    if (res.success) {
      torrents.value = res.data || []
    }
  } finally {
    loading.value = false
  }
}

const showAccountDialog = (account = null) => {
  editingAccount.value = account
  if (account) {
    accountForm.value = { ...account, password: '' }
  } else {
    accountForm.value = {
      name: '',
      serverUrl: '',
      username: '',
      password: '',
      defaultSavePath: '',
      enabled: true,
      autoProcessExcluded: false,
      processExcludedIntervalMinutes: 60
    }
  }
  accountDialogVisible.value = true
}

const saveAccount = async () => {
  savingAccount.value = true
  try {
    const res = editingAccount.value?.id
      ? await updateQBAccount(editingAccount.value.id, accountForm.value)
      : await createQBAccount(accountForm.value)
    if (res.success) {
      ElMessage.success('保存成功')
      accountDialogVisible.value = false
      await fetchAccounts()
    } else {
      ElMessage.error(res.message || '保存失败')
    }
  } finally {
    savingAccount.value = false
  }
}

const showAddTorrentDialog = () => {
  addTorrentForm.value = {
    url: '',
    savePath: selectedAccount.value?.defaultSavePath || '',
    category: '',
    file: null,
    tags: '',
    paused: false,
    contentLayout: '',
    dlLimitKib: null,
    upLimitKib: null,
    ratioLimit: null,
    seedingTimeLimitMinutes: null,
    skipChecking: false,
    sequentialDownload: false,
    firstLastPiecePrio: false
  }
  addTorrentTab.value = 'url'
  addTorrentDialogVisible.value = true
}

const onTorrentFileSelected = (uploadFile) => {
  const raw = uploadFile?.raw || uploadFile
  addTorrentForm.value.file = raw || null
}

const onTorrentFileRemoved = () => {
  addTorrentForm.value.file = null
}

const addTorrent = async () => {
  if (!selectedAccount.value) return
  const isUrlMode = addTorrentTab.value === 'url'
  if (isUrlMode && !addTorrentForm.value.url.trim()) {
    ElMessage.warning('请输入下载链接')
    return
  }
  if (!isUrlMode && !addTorrentForm.value.file) {
    ElMessage.warning('请选择种子文件')
    return
  }
  addingTorrent.value = true
  try {
    const base = {
      savePath: addTorrentForm.value.savePath,
      category: addTorrentForm.value.category,
      tags: addTorrentForm.value.tags,
      paused: addTorrentForm.value.paused,
      contentLayout: addTorrentForm.value.contentLayout,
      dlLimit: addTorrentForm.value.dlLimitKib != null ? Math.max(0, Number(addTorrentForm.value.dlLimitKib)) * 1024 : undefined,
      upLimit: addTorrentForm.value.upLimitKib != null ? Math.max(0, Number(addTorrentForm.value.upLimitKib)) * 1024 : undefined,
      ratioLimit: addTorrentForm.value.ratioLimit != null ? Number(addTorrentForm.value.ratioLimit) : undefined,
      seedingTimeLimit: addTorrentForm.value.seedingTimeLimitMinutes != null ? Math.max(0, Number(addTorrentForm.value.seedingTimeLimitMinutes)) : undefined,
      skipChecking: addTorrentForm.value.skipChecking,
      sequentialDownload: addTorrentForm.value.sequentialDownload,
      firstLastPiecePrio: addTorrentForm.value.firstLastPiecePrio
    }
    const accountId = selectedAccount.value.id
    const res = isUrlMode
      ? await apiAddTorrentAdvanced(accountId, { ...base, urls: addTorrentForm.value.url })
      : await apiAddTorrentFromFile(accountId, addTorrentForm.value.file, base)

    if (res.success) {
      ElMessage.success('添加成功')
      addTorrentDialogVisible.value = false
      refreshTorrents()
    } else {
      ElMessage.error(res.message || '添加失败')
    }
  } finally {
    addingTorrent.value = false
  }
}

const toggleTorrent = async (torrent) => {
  const state = String(torrent?.state || '')
  const isPaused = state.startsWith('paused') || state.startsWith('stopped')
  const res = isPaused
    ? await resumeTorrent(selectedAccount.value.id, torrent.hash)
    : await pauseTorrent(selectedAccount.value.id, torrent.hash)
  if (res.success && res.data) {
    ElMessage.success(isPaused ? '已恢复' : '已暂停')
    refreshTorrents()
  }
}

const confirmDeleteTorrent = (torrent) => {
  ElMessageBox.confirm('确定要删除这个任务吗？', '确认删除', {
    type: 'warning',
    showCloseButton: false
  }).then(async () => {
    const res = await deleteTorrent(selectedAccount.value.id, torrent.hash, false)
    if (res.success) {
      ElMessage.success('删除成功')
      refreshTorrents()
    }
  }).catch(() => {})
}

const showFilesDialog = async (torrent) => {
  currentTorrent.value = torrent
  const res = await getTorrentFiles(selectedAccount.value.id, torrent.hash)
  if (res.success) {
    torrentFiles.value = res.data || []
    filesDialogVisible.value = true
  }
}

const toggleFileDownload = async (file) => {
  if (!selectedAccount.value || !currentTorrent.value) return
  const newPriority = file.priority === 0 ? 1 : 0
  const res = await setFilePriority(selectedAccount.value.id, currentTorrent.value.hash, [file.index], newPriority)
  if (res.success && res.data) {
    file.priority = newPriority
    ElMessage.success(newPriority === 0 ? '已暂停' : '已恢复')
  } else {
    ElMessage.error(res.message || '操作失败')
  }
}

const showRenameDialog = (torrent) => {
  renameTarget.value = torrent
  renameForm.value = { name: torrent?.name || '' }
  renameDialogVisible.value = true
}

const submitRenameTorrent = async () => {
  if (!selectedAccount.value || !renameTarget.value) return
  const name = String(renameForm.value?.name || '').trim()
  if (!name) {
    ElMessage.warning('请输入新名称')
    return
  }
  renamingTorrent.value = true
  try {
    const res = await apiRenameTorrent(selectedAccount.value.id, renameTarget.value.hash, name)
    if (res.success && res.data) {
      ElMessage.success('保存成功')
      renameDialogVisible.value = false
      refreshTorrents()
    } else {
      ElMessage.error(res.message || '保存失败')
    }
  } finally {
    renamingTorrent.value = false
  }
}

const addExcludedTerm = async () => {
  if (!newExcludedTerm.value.trim() || !selectedAccount.value) return
  const res = await apiAddExcludedTerm(selectedAccount.value.id, {
    term: newExcludedTerm.value.trim(),
    description: ''
  })
  if (res.success) {
    excludedTerms.value.push(res.data)
    newExcludedTerm.value = ''
  }
}

const removeExcludedTerm = async (termId) => {
  const res = await deleteExcludedTerm(termId)
  if (res.success) {
    excludedTerms.value = excludedTerms.value.filter(t => t.id !== termId)
  }
}

const exportExcludedTermsToFile = async () => {
  if (!selectedAccount.value) return
  const res = await exportExcludedTerms(selectedAccount.value.id)
  if (!res.success) {
    ElMessage.error(res.message || '导出失败')
    return
  }
  const json = JSON.stringify(res.data || [], null, 2)
  const blob = new Blob([json], { type: 'application/json' })
  const url = URL.createObjectURL(blob)
  const a = document.createElement('a')
  a.href = url
  a.download = `qb_excluded_terms_${selectedAccount.value.id}.json`
  a.click()
  URL.revokeObjectURL(url)
}

const triggerImportExcludedTerms = () => {
  if (!excludedImportInputRef.value) return
  excludedImportInputRef.value.value = ''
  excludedImportInputRef.value.click()
}

const handleExcludedImportChange = async (event) => {
  const file = event?.target?.files?.[0]
  if (!file || !selectedAccount.value) return
  try {
    const text = await file.text()
    const items = JSON.parse(text)
    if (!Array.isArray(items)) {
      ElMessage.error('文件格式无效')
      return
    }
    const res = await importExcludedTerms(selectedAccount.value.id, items)
    if (!res.success) {
      ElMessage.error(res.message || '导入失败')
      return
    }
    ElMessage.success('导入成功')
    const latest = await getExcludedTerms(selectedAccount.value.id)
    if (latest.success) excludedTerms.value = latest.data || []
  } catch (e) {
    ElMessage.error('导入失败')
  }
}

const processExcluded = async () => {
  processingExcluded.value = true
  try {
    await apiProcessExcluded(selectedAccount.value.id)
    ElMessage.success('处理完成')
    refreshTorrents()
  } finally {
    processingExcluded.value = false
  }
}

const connectWebSocket = () => {
  stompClient = new Client({
    brokerURL: getWsBaseUrl(),
    reconnectDelay: 5000
  })
  stompClient.onConnect = () => {
    progressSubscription = stompClient.subscribe('/topic/qbittorrent-progress', (message) => {
      const data = JSON.parse(message.body)
      if (selectedAccount.value && data.accountId === selectedAccount.value.id) {
        torrents.value = data.torrents || []
        transferInfo.value = data.transferInfo
        if (Array.isArray(data.categories)) {
          categories.value = data.categories.filter(Boolean)
        }
      }
    })
  }
  stompClient.activate()
}

const disconnectWebSocket = () => {
  if (progressSubscription) {
    progressSubscription.unsubscribe()
  }
  if (stompClient) {
    stompClient.deactivate()
  }
}

const formatBytes = (bytes) => {
  const b = Number(bytes || 0)
  if (!b) return '0 B'
  const units = ['B', 'KB', 'MB', 'GB', 'TB']
  let v = b
  let i = 0
  while (v >= 1024 && i < units.length - 1) {
    v /= 1024
    i++
  }
  return `${v.toFixed(i === 0 ? 0 : 2)} ${units[i]}`
}

const formatSpeed = (bytesPerSec) => {
  return formatBytes(bytesPerSec) + '/s'
}

const getStateType = (state) => {
  const types = {
    downloading: 'primary',
    uploading: 'success',
    stalledDL: 'warning',
    stalledUP: 'info',
    pausedDL: 'info',
    pausedUP: 'info',
    stoppedDL: 'info',
    stoppedUP: 'info',
    error: 'danger',
    missingFiles: 'danger'
  }
  return types[state] || 'info'
}

const getStateText = (state) => {
  const texts = {
    downloading: '下载中',
    uploading: '上传中',
    stalledDL: '等待下载',
    stalledUP: '等待上传',
    pausedDL: '已暂停',
    pausedUP: '已暂停(完成)',
    stoppedDL: '已停止',
    stoppedUP: '已停止(完成)',
    error: '错误',
    missingFiles: '文件丢失'
  }
  return texts[state] || state
}

const getProgressStatus = (torrent) => {
  if (torrent.progress >= 1) return 'success'
  if (torrent.state === 'error' || torrent.state === 'missingFiles') return 'exception'
  return ''
}

const getPriorityType = (priority) => {
  if (priority === 0) return 'danger'
  if (priority === 1) return 'info'
  if (priority >= 6) return 'success'
  return 'warning'
}

const getPriorityText = (priority) => {
  if (priority === 0) return '不下载'
  if (priority === 1) return '正常'
  if (priority >= 6) return '高优先级'
  return '优先级 ' + priority
}

const getStateGroup = (torrent) => {
  const state = String(torrent?.state || '').trim()
  const p = Number(torrent?.progress || 0)
  if (state === 'error' || state === 'missingFiles') return 'error'
  if (state.startsWith('paused') || state.startsWith('stopped')) return p >= 1 ? 'completed' : 'paused'
  if (state.startsWith('queued')) return 'queued'
  if (state.includes('downloading') || state.endsWith('DL') || state.includes('metaDL') || state.includes('forcedDL') || state.includes('stalledDL')) return 'downloading'
  if (state.includes('uploading') || state.endsWith('UP') || state.includes('forcedUP') || state.includes('stalledUP')) return 'seeding'
  if (p >= 1) return 'completed'
  return 'other'
}

const filteredTorrents = computed(() => {
  let result = torrents.value
  if (statusFilter.value !== 'all') {
    result = result.filter(t => getStateGroup(t) === statusFilter.value)
  }
  if (categoryFilter.value) {
    result = result.filter(t => t.category === categoryFilter.value)
  }
  if (searchKeyword.value) {
    const kw = searchKeyword.value.toLowerCase()
    result = result.filter(t => t.name?.toLowerCase().includes(kw))
  }
  return result
})

const completedCount = computed(() => {
  return torrents.value.filter(t => getStateGroup(t) === 'completed').length
})

const isPaused = (row) => {
  const state = String(row?.state || '')
  return state.startsWith('paused') || state.startsWith('stopped')
}

watch(settingsTab, async (tab) => {
  if (tab === 'excluded' && selectedAccount.value) {
    const res = await getExcludedTerms(selectedAccount.value.id)
    if (res.success) excludedTerms.value = res.data || []
  } else if (tab === 'emby' && selectedAccount.value) {
    await Promise.all([loadEmbyAccounts(), loadEmbyMappings()])
    resetEmbyMappingForm()
  } else if (tab === 'speed' && selectedAccount.value) {
    await loadTransferLimits()
    globalSpeedForm.value = {
      downloadLimitKib: transferLimits.value.downloadLimit != null ? Math.round(Number(transferLimits.value.downloadLimit) / 1024) : 0,
      uploadLimitKib: transferLimits.value.uploadLimit != null ? Math.round(Number(transferLimits.value.uploadLimit) / 1024) : 0
    }
  } else if (tab === 'preferences' && selectedAccount.value) {
    await loadPreferencesData()
  } else if (tab === 'logs' && selectedAccount.value) {
    qbLogs.value = []
    qbLogLastKnownId.value = 0
    await fetchQbLogs()
    startQbLogPolling()
  }
})

watch(settingsDrawerVisible, (visible) => {
  if (!visible) {
    stopQbLogPolling()
  }
})

onMounted(() => {
  fetchAccounts()
  connectWebSocket()
})

onUnmounted(() => {
  disconnectWebSocket()
  stopQbLogPolling()
})
</script>

<style lang="scss" scoped>
.qbittorrent-page {
  .page-header {
    display: flex;
    justify-content: space-between;
    align-items: center;
    margin-bottom: var(--space-8);
    flex-wrap: wrap;
    gap: var(--space-4);
    
    .header-text {
      .display-hero {
        margin: 0 0 var(--space-2) 0;
      }
    }
    
    .header-actions {
      display: flex;
      align-items: center;
      flex-wrap: wrap;
      gap: var(--space-2);
    }
  }
}

.stat-card {
  cursor: pointer;
  transition: all var(--transition-fast);
  
  &:hover {
    transform: translateY(-2px);
  }
  
  &.stat-card-active {
    box-shadow: 0 0 0 2px var(--gray-400), var(--shadow-card);
  }
  
  // Gray icon style for Vercel Design System
  .stat-icon-gray {
    background: var(--gray-100);
    color: var(--gray-600);
  }
}

.task-list-card {
  padding: var(--space-4);
  
  .filter-bar {
    display: flex;
    justify-content: space-between;
    align-items: center;
    margin-bottom: var(--space-4);
    gap: var(--space-3);
    flex-wrap: wrap;
    padding: var(--space-3) var(--space-4);
    background: var(--gray-50);
    border-radius: var(--radius-md);

    .filter-right {
      display: flex;
      align-items: center;
      gap: var(--space-2);
    }
  }

  .torrent-name-cell {
    display: flex;
    align-items: center;
    gap: var(--space-2);

    .file-icon {
      color: var(--gray-500);
      flex-shrink: 0;
    }
  }

  .speed-active {
    color: var(--color-success);
    font-weight: 500;
  }

  .action-buttons {
    display: flex;
    align-items: center;
    justify-content: center;
    gap: 8px;
    
    .el-button {
      transition: all var(--transition-fast);
      
      &:hover {
        transform: scale(1.1);
      }
    }
  }
}

// Action buttons - light style
.btn-icon-action {
  background: var(--pure-white) !important;
  border: 1px solid var(--gray-100) !important;
  color: var(--gray-500) !important;
  transition: all var(--transition-fast) !important;
  
  &:hover {
    background: var(--gray-50) !important;
    border-color: var(--gray-300) !important;
    color: var(--gray-900) !important;
    transform: scale(1.1);
  }
  
  &:active {
    transform: scale(0.95);
  }
}

.btn-icon-success {
  background: var(--pure-white) !important;
  border: 1px solid var(--gray-100) !important;
  color: var(--gray-500) !important;
  transition: all var(--transition-fast) !important;
  
  &:hover {
    background: var(--color-success-light) !important;
    border-color: var(--color-success) !important;
    color: var(--color-success) !important;
    transform: scale(1.1);
  }
  
  &:active {
    transform: scale(0.95);
  }
}

.btn-icon-warning {
  background: var(--pure-white) !important;
  border: 1px solid var(--gray-100) !important;
  color: var(--gray-500) !important;
  transition: all var(--transition-fast) !important;
  
  &:hover {
    background: var(--color-warning-light) !important;
    border-color: var(--color-warning) !important;
    color: var(--color-warning) !important;
    transform: scale(1.1);
  }
  
  &:active {
    transform: scale(0.95);
  }
}

.btn-icon-delete {
  background: var(--pure-white) !important;
  border: 1px solid var(--gray-100) !important;
  color: var(--gray-500) !important;
  transition: all var(--transition-fast) !important;
  
  &:hover {
    background: var(--color-error-light) !important;
    border-color: var(--color-error) !important;
    color: var(--color-error) !important;
    transform: scale(1.1);
  }
  
  &:active {
    transform: scale(0.95);
  }
}

// Fix el-radio-button styles to look like tabs
:deep(.el-radio-group) {
  .el-radio-button {
    &__inner {
      background: var(--pure-white);
      border-color: var(--gray-100);
      color: var(--gray-600);
      font-weight: 500;
      padding: 8px 16px;
      transition: all var(--transition-fast);
      
      &:hover {
        color: var(--link-blue);
        border-color: var(--link-blue);
      }
    }
    
    &:first-child &__inner {
      border-radius: var(--radius-sm) 0 0 var(--radius-sm);
    }
    
    &:last-child &__inner {
      border-radius: 0 var(--radius-sm) var(--radius-sm) 0;
    }
    
    &.is-active &__inner {
      background: var(--gray-900) !important;
      border-color: var(--gray-900) !important;
      color: var(--pure-white) !important;
      box-shadow: none !important;
    }
  }
}

.form-row {
  display: flex;
  gap: var(--space-4);

  @media (max-width: 640px) {
    flex-direction: column;
  }
}

.switch-row {
  display: flex;
  gap: var(--space-6);
  flex-wrap: wrap;
  padding-top: var(--space-2);
}

@media (max-width: 768px) {
  .qbittorrent-page {
    .page-header {
      .header-actions {
        width: 100%;
      }
    }
  }
}
</style>
