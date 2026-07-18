<template>
  <div class="duplicates page-container">
    <!-- 任务列表视图 -->
    <div v-if="!selectedTask" class="task-list-view">
      <div class="display-hero">
        <div class="hero-content">
          <h1 class="hero-title">文件排重管理</h1>
          <p class="hero-subtitle">查找并管理重复文件，释放存储空间</p>
        </div>
        <div class="hero-actions">
          <el-button type="primary" @click="showCreateTaskDialog">
            <LucideIcon name="Plus" size="16" />新建任务
          </el-button>
          <el-button @click="showQuickScanDialog" :disabled="isScanning || cloud115Blocked">
            <LucideIcon name="Search" size="16" />快速扫描
          </el-button>
        </div>
      </div>

      <el-card class="vercel-card" shadow="never">
        <template #header>
          <div class="card-header-vercel">
            <span class="card-title">任务列表</span>
          </div>
        </template>

      <el-alert
        v-if="rateLimitStatus && rateLimitStatus.rateLimited"
        type="warning"
        :closable="false"
        style="margin-bottom: 12px;"
      >
        <template #title>
          <span>⚠️ API风控中 - 剩余等待 {{ rateLimitStatus.remainingSeconds }} 秒</span>
        </template>
        <template #default>
          <div class="rate-limit-actions" style="margin-top: 8px; display: flex; align-items: center; gap: 12px;">
            <span>待处理请求: {{ rateLimitStatus.pendingCount }} 个</span>
            <el-button size="small" class="btn-warning-light" @click="clearRateLimit">手动清除风控</el-button>
            <el-button size="small" @click="clearPendingQueue">清除队列</el-button>
          </div>
        </template>
      </el-alert>

      <el-alert
        v-if="cloud115Blocked"
        type="error"
        show-icon
        :closable="false"
        style="margin-bottom: 12px;"
        title="115账号异常：已暂停/跳过所有需要115接口的操作，请在手机App完成验证后在系统设置页解除"
      />

      <!-- Mobile Task List -->
      <div class="mobile-task-list hidden-sm-and-up">
        <div v-for="task in tasks" :key="task.id" class="mobile-task-card-vercel" @click="selectTask(task)">
           <div class="card-header-mobile">
               <span class="task-title">{{ task.taskName }}</span>
               <el-tag :type="getStatusType(task.status)" size="small">{{ task.status }}</el-tag>
           </div>
           <div class="card-content-mobile">
               <div class="info-row">
                   <span class="label">范围:</span>
                   <span class="value">{{ getScanScope(task) }}</span>
               </div>
               <div class="info-row">
                   <span class="label">重复:</span>
                   <span class="value">{{ task.duplicateGroups || 0 }} 组 / {{ task.duplicateFiles || 0 }} 文件</span>
               </div>
               <div class="info-row">
                   <span class="label">运行:</span>
                   <span class="value">{{ formatTime(task.lastRunTime) }}</span>
               </div>
           </div>
           <div class="card-actions-mobile">
              <el-button size="small" type="primary" @click.stop="runTask(task)" :disabled="isScanning || cloud115Blocked" :loading="task.status === 'SCANNING'">运行</el-button>
              <el-button v-if="task.status === 'PAUSED'" size="small" type="success" @click.stop="resumeTask(task)" :disabled="cloud115Blocked">恢复</el-button>
              <el-button v-if="task.status === 'SCANNING' || task.status === 'ANALYZING'" size="small" class="btn-warning-light" @click.stop="pauseTask(task)">暂停</el-button>
               <el-button size="small" @click.stop="handleTaskAction('edit', task)">编辑</el-button>
               <el-button size="small" class="btn-danger-light" @click.stop="handleTaskAction('delete', task)">删除</el-button>
           </div>
        </div>
        
        <el-empty v-if="tasks.length === 0" description="暂无排重任务" class="vercel-empty">
           <el-button type="primary" @click="showCreateTaskDialog">创建第一个任务</el-button>
        </el-empty>
      </div>

      <!-- 任务列表表格 (Desktop) -->
      <el-table :data="tasks" style="width: 100%" @row-click="selectTask" row-class-name="clickable-row" class="hidden-xs-only">
        <el-table-column prop="taskName" label="任务名称" min-width="150">
          <template #default="{ row }">
            <span class="task-name-link">{{ row.taskName }}</span>
          </template>
        </el-table-column>
        <el-table-column prop="status" label="状态" width="100">
          <template #default="{ row }">
            <el-tag :type="getStatusType(row.status)" size="small">{{ getStatusLabel(row.status) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="扫描范围" min-width="150">
          <template #default="{ row }">
            {{ getScanScope(row) }}
          </template>
        </el-table-column>
        <el-table-column label="云账号" min-width="140">
          <template #default="{ row }">
            <span v-if="row.cloudAccountType">
              <el-tag size="small" type="info" style="margin-right: 6px;">
                {{ row.cloudAccountType === 'OBJECT_STORAGE' ? (row.cloudAccountProvider || 'OBJECT_STORAGE') : row.cloudAccountType }}
              </el-tag>
              <span>{{ row.cloudAccountDisplayName || row.cloudAccountId || '默认账号' }}</span>
            </span>
            <span v-else>-</span>
          </template>
        </el-table-column>
        <el-table-column label="文件类型" min-width="120">
          <template #default="{ row }">
            {{ getTaskTypeSummary(row) }}
          </template>
        </el-table-column>
        <el-table-column prop="duplicateGroups" label="重复组数" width="100" align="center">
          <template #default="{ row }">
            {{ row.duplicateGroups || 0 }}
          </template>
        </el-table-column>
        <el-table-column prop="duplicateFiles" label="重复文件" width="100" align="center">
          <template #default="{ row }">
            {{ row.duplicateFiles || 0 }}
          </template>
        </el-table-column>
        <el-table-column prop="lastRunTime" label="上次运行" width="180">
          <template #default="{ row }">
            {{ formatTime(row.lastRunTime) }}
          </template>
        </el-table-column>
        <el-table-column label="定时" width="80" align="center">
          <template #default="{ row }">
            <el-switch v-model="row.scheduleEnabled" size="small" 
                       @change="toggleSchedule(row)" @click.stop />
          </template>
        </el-table-column>
        <el-table-column label="操作" width="220" fixed="right">
          <template #default="{ row }">
            <el-button size="small" @click.stop="handleTaskAction('edit', row)">编辑</el-button>
            <el-button v-if="row.status === 'PAUSED'" size="small" type="success" @click.stop="resumeTask(row)" :disabled="cloud115Blocked">继续</el-button>
            <el-button v-if="row.status === 'SCANNING' || row.status === 'ANALYZING'" size="small" class="btn-warning-light" @click.stop="pauseTask(row)">暂停</el-button>
            <el-button
              v-if="row.status !== 'SCANNING' && row.status !== 'ANALYZING' && row.status !== 'PAUSED'"
              size="small" type="success" @click.stop="runTask(row)"
              :disabled="isScanning || cloud115Blocked" :loading="row.status === 'SCANNING'"
            >运行</el-button>
            <el-dropdown @command="handleTaskAction($event, row)" @click.stop style="margin-left: 8px">
              <el-button size="small" link style="font-size: 16px; color: var(--el-text-color-regular);">
                <LucideIcon name="MoreVertical" size="16" />
              </el-button>
              <template #dropdown>
                <el-dropdown-menu>
                  <el-dropdown-item command="delete" style="color: var(--el-color-danger)">删除任务</el-dropdown-item>
                </el-dropdown-menu>
              </template>
            </el-dropdown>
          </template>
        </el-table-column>
      </el-table>
      </el-card>
    </div>

    <!-- 任务详情视图（二级页面） -->
    <div v-else class="task-detail-view">
      <div class="detail-header">
        <div class="detail-header-left">
          <el-button @click="selectedTask = null" text class="back-button">
            <LucideIcon name="ChevronLeft" size="16" />返回
          </el-button>
          <div class="detail-title-group">
            <h2 class="detail-title">{{ selectedTask.taskName }}</h2>
            <el-tag :type="getStatusType(selectedTask.status)" size="small" class="status-tag">{{ getStatusLabel(selectedTask.status) }}</el-tag>
          </div>
        </div>
        <div class="header-actions">
          <el-checkbox v-model="isAllSelected" @change="toggleSelectAll" :indeterminate="isIndeterminate" style="margin-right: 12px">全选</el-checkbox>
          <el-dropdown @command="handleSmartSelect" style="margin-right: 12px">
            <el-button>
              快速选择<LucideIcon name="ChevronDown" size="14" class="el-icon--right" />
            </el-button>
            <template #dropdown>
              <el-dropdown-menu>
                <el-dropdown-item command="keepLocal">保留本地文件</el-dropdown-item>
                <el-dropdown-item command="keepCloud">保留云端文件</el-dropdown-item>
                <el-dropdown-item command="keepRecommended">保留推荐文件</el-dropdown-item>
              </el-dropdown-menu>
            </template>
          </el-dropdown>
          <el-input v-model="searchKeyword" placeholder="搜索文件名或番号" style="width: 200px; margin-right: 12px" clearable />
          <el-button @click="runTask(selectedTask)" :disabled="isScanning" type="primary">
            <LucideIcon name="RefreshCw" size="16" />重新扫描
          </el-button>
          <el-button type="success" @click="batchProcess" :disabled="selectedGroups.length === 0">
            批量删除 ({{ selectedGroups.length }})
          </el-button>
          <el-button type="primary" plain @click="batchAddToWhitelist" :disabled="selectedGroups.length === 0">
            批量加白名单 ({{ selectedGroups.length }})
          </el-button>
          <el-button class="btn-danger-light" @click="batchAddToBlacklist" :disabled="selectedGroups.length === 0">
            批量加黑名单 ({{ selectedGroups.length }})
          </el-button>
          <el-dropdown>
            <el-button>
              更多操作<LucideIcon name="ChevronDown" size="14" class="el-icon--right" />
            </el-button>
            <template #dropdown>
              <el-dropdown-menu>
                <el-dropdown-item @click="clearAllGroups">清空所有记录</el-dropdown-item>
              </el-dropdown-menu>
            </template>
          </el-dropdown>
        </div>
      </div>

      <!-- 扫描进度 -->
      <el-card v-if="progress && progress.status !== 'COMPLETED'" class="vercel-card progress-card">
        <div class="progress-info">
          <div class="progress-header">
            <span>扫描进度: {{ progress.scannedFiles }}/{{ progress.totalFiles }}</span>
            <el-tag :type="getStatusType(progress.status)">{{ progress.status }}</el-tag>
          </div>
          <el-progress :percentage="progress.progressPercent" />
          <div class="progress-stats">
            <span>当前阶段: {{ progress.currentPhase || progress.status }}</span>
            <span>发现重复组: {{ progress.duplicateGroups }}</span>
            <span>重复文件: {{ progress.duplicateFiles }}</span>
          </div>
        </div>
      </el-card>

      <!-- 重复文件组列表 -->
      <el-card v-for="group in filteredGroups" :key="group.id" class="vercel-card duplicate-group">
        <template #header>
          <div class="group-header">
            <el-checkbox v-model="group.selected" @change="toggleGroupSelection(group)">
              <span class="group-title">
                <el-tag type="info">{{ group.duplicateType }}</el-tag>
                {{ group.baseCode || '同名/同大小文件' }}
                <span class="file-count">({{ group.fileCount }}个文件)</span>
              </span>
            </el-checkbox>
            <div class="group-actions">
              <el-button size="small" type="primary" @click="processGroup(group)">保留选中</el-button>
              <el-button size="small" type="primary" plain @click="addGroupToWhitelist(group)">整组白名单</el-button>
              <el-button size="small" class="btn-danger-light" @click="deleteAllInGroup(group)">全部删除</el-button>
            </div>
          </div>
        </template>
        
        <div class="file-list">
          <div v-for="file in group.files" :key="file.id" class="file-item" 
               :class="{ recommended: file.recommended, local: file.source === 'LOCAL' }">
            <el-radio v-model="group.selectedKeepId" :label="file.fileId">
              <div class="file-info">
                <div class="file-name">
                  <LucideIcon v-if="file.recommended" name="CheckCircle" size="16" style="color: #10b981;" />
                  <el-tag v-if="file.source === 'LOCAL'" size="small" type="warning">本地</el-tag>
                  <el-tag v-else size="small" type="success">云端</el-tag>
                  {{ file.fileName }}
                </div>
                <div class="file-meta">
                  <span>大小: {{ formatSize(file.fileSize) }}</span>
                  <span v-if="file.baseCode">番号: {{ file.baseCode }}</span>
                  <span v-if="file.source === 'LOCAL' && file.localPath" class="file-path">路径: {{ file.localPath }}</span>
                  <span v-else-if="file.source !== 'LOCAL' && file.filePath" class="file-path">路径: {{ file.filePath }}</span>
                  <span v-if="file.recommended" class="recommend-tag">推荐保留</span>
                </div>
              </div>
            </el-radio>
            <div class="file-actions">
              <el-button size="small" type="primary" text @click.stop="addToWhitelist(file)">
                <LucideIcon name="CheckCircle" size="16" />加入白名单
              </el-button>
              <el-button size="small" class="btn-danger-light" @click.stop="addToBlacklist(file)">
                <LucideIcon name="Ban" size="16" />加入黑名单
              </el-button>
            </div>
          </div>
        </div>
      </el-card>

      <el-empty v-if="filteredGroups.length === 0 && !isScanning" description="暂无重复文件" class="vercel-empty">
        <el-button type="primary" @click="runTask(selectedTask)">开始扫描</el-button>
      </el-empty>
    </div>

    <!-- 创建/编辑任务对话框 - Modern Design -->
    <el-dialog 
      v-model="taskDialogVisible" 
      :title="editingTask ? '编辑任务' : '新建排重任务'" 
      width="720px"
      height="80vh"
      :close-on-click-modal="false"
      class="modern-form-dialog"
      destroy-on-close
    >
        <el-form :model="taskForm" label-position="top" class="compact-form">
        <el-tabs v-model="activeTab" class="dialog-tabs">
          <!-- 1. 扫描设置 -->
          <el-tab-pane label="扫描设置" name="scan">
        <!-- 基本信息 -->
        <div class="form-section compact">
          <div class="form-section__title">基本信息</div>
          <div class="form-grid compact">
            <el-form-item label="任务名称" required class="compact-item">
              <el-input v-model="taskForm.taskName" placeholder="请输入任务名称" />
            </el-form-item>
            <el-form-item label="扫描范围" class="compact-item">
              <div class="custom-selector-group compact">
                <div class="selector-item" :class="{ active: scanType === 'all' }" @click="scanType = 'all'">全局</div>
                <div class="selector-item" :class="{ active: scanType === 'cloud' }" @click="scanType = 'cloud'">云端</div>
                <div class="selector-item" :class="{ active: scanType === 'local' }" @click="scanType = 'local'">本地</div>
                <div class="selector-item" :class="{ active: scanType === 'both' }" @click="scanType = 'both'">混合</div>
              </div>
            </el-form-item>
          </div>
        </div>

        <!-- 云账号配置 -->
        <div class="form-section compact" v-if="scanType === 'cloud' || scanType === 'both' || scanType === 'all'">
          <div class="form-section__title">云账号配置</div>
          <div class="form-row compact">
            <el-form-item label="账号类型" style="flex: 0 0 120px;" class="compact-item">
              <el-select v-model="taskForm.cloudAccountType" style="width: 100%">
                <el-option label="115网盘" value="CLOUD115" />
                <el-option label="百度网盘" value="BAIDU_PAN" />
                <el-option label="对象存储" value="OBJECT_STORAGE" />
              </el-select>
            </el-form-item>
            <el-form-item label="选择账号" v-if="taskForm.cloudAccountType" style="flex: 1;" class="compact-item">
              <CloudAccountSelect
                v-model="taskForm.cloudAccountId"
                :account-type="taskForm.cloudAccountType"
                placeholder="选择账号（留空使用默认账号）"
                clearable
              />
            </el-form-item>
          </div>
        </div>

        <!-- 目录配置 -->
        <div class="form-section compact" v-if="scanType !== 'all'">
          <div class="form-section__title">目录配置</div>
          
          <el-form-item v-if="scanType === 'cloud' || scanType === 'both'" label="云端目录" class="compact-item">
            <CloudPathSelector
              v-model="taskForm.cloudDirectories"
              :account-type="taskForm.cloudAccountType"
              :account-id="taskForm.cloudAccountId"
              :multiple="true"
              placeholder="点击浏览选择云端目录"
              dialog-title="选择云端目录（支持多选）"
              selected-label="已选择目录"
            />
          </el-form-item>
          
          <el-form-item v-if="scanType === 'local' || scanType === 'both'" label="本地目录" class="compact-item">
            <div class="dir-selector-modern compact">
              <el-input v-model="localDirInput" placeholder="输入本地目录路径" @keyup.enter="addLocalDir" class="input-with-button">
                <template #append>
                  <el-button @click="showLocalDirBrowser">
                    <LucideIcon name="FolderOpen" size="16" />
                  </el-button>
                </template>
              </el-input>
              <div class="selected-dirs-list compact" v-if="taskForm.localDirectories.length > 0">
                <div class="dirs-tags">
                  <el-tag v-for="(dir, index) in taskForm.localDirectories" :key="index" closable @close="removeLocalDir(index)" size="small">
                    {{ dir }}
                  </el-tag>
                </div>
              </div>
            </div>
          </el-form-item>
        </div>

          </el-tab-pane>

          <!-- 2. 高级设置 -->
          <el-tab-pane label="高级设置" name="advanced">
            <!-- 排重策略 -->
            <div class="form-section compact">
              <div class="form-section__title">排重策略</div>
              <el-form-item label="匹配方式" class="compact-item">
                <div class="custom-selector-group compact">
                  <div class="selector-item" :class="{ active: taskForm.checkByCode }" @click="taskForm.checkByCode = !taskForm.checkByCode">番号基础码</div>
                  <div class="selector-item" :class="{ active: taskForm.checkBySize }" @click="taskForm.checkBySize = !taskForm.checkBySize">文件大小</div>
                  <div class="selector-item" :class="{ active: taskForm.checkByName }" @click="taskForm.checkByName = !taskForm.checkByName">文件名</div>
                </div>
              </el-form-item>
              
              <el-form-item label="自定义规则" class="compact-item">
                <el-input v-model="taskForm.customRegex" type="textarea" :rows="2" placeholder="每行一条正则表达式（如: ([A-Z]+-\d+) ）" />
                <div class="form-tip">按正则匹配文件名提取关键字作为排重依据</div>
              </el-form-item>

              <el-form-item label="获取文件详情" class="compact-item">
                <el-switch v-model="taskForm.fetchFileDetails" active-text="启用" inactive-text="禁用" />
                <div class="form-tip">关闭可减少 API 调用次数，但可能影响目录解析准确性</div>
              </el-form-item>
            </div>

            <!-- 文件筛选 -->
            <div class="form-section compact">
              <div class="form-section__title">文件筛选</div>
              <div class="form-grid compact">
                <el-form-item label="文件类型" v-if="taskForm.cloudAccountType === 'CLOUD115' && scanType !== 'local'" class="compact-item">
                  <el-select v-model="taskForm.includeTypes" multiple placeholder="选择文件类型" style="width: 100%">
                    <el-option label="视频" value="video" />
                    <el-option label="图片" value="image" />
                    <el-option label="音乐" value="music" />
                    <el-option label="文档" value="doc" />
                    <el-option label="压缩包" value="zip" />
                    <el-option label="应用" value="app" />
                    <el-option label="书籍" value="book" />
                  </el-select>
                </el-form-item>
                
                <el-form-item label="文件后缀" class="compact-item">
                  <el-select v-model="taskForm.includeSuffixes" multiple filterable allow-create default-first-option :reserve-keyword="false" placeholder="输入扩展名并回车" style="width: 100%">
                    <el-option label="mkv" value="mkv" />
                    <el-option label="mp4" value="mp4" />
                    <el-option label="jpg" value="jpg" />
                    <el-option label="png" value="png" />
                    <el-option label="zip" value="zip" />
                    <el-option label="rar" value="rar" />
                    <el-option label="pdf" value="pdf" />
                    <el-option label="doc" value="doc" />
                    <el-option label="docx" value="docx" />
                    <el-option label="xls" value="xls" />
                    <el-option label="xlsx" value="xlsx" />
                  </el-select>
                </el-form-item>
              </div>
            </div>

            <!-- 定时任务 -->
            <div class="form-section compact">
              <div class="form-section__title">定时任务</div>
              <el-form-item class="compact-item">
                <CronScheduler
                  v-model="taskForm.cronExpression"
                  v-model:frequency="scheduleMode"
                  v-model:scheduleEnabled="taskForm.scheduleEnabled"
                  compact
                  show-switch
                  :show-interval="false"
                  :default-expanded="false"
                />
              </el-form-item>
            </div>
          </el-tab-pane>
        </el-tabs>
      </el-form>
      <template #footer>
        <el-button @click="taskDialogVisible = false" size="large">取消</el-button>
        <el-button type="primary" @click="saveTask" size="large">
          {{ editingTask ? '保存修改' : '创建任务' }}
        </el-button>
      </template>
    </el-dialog>

    <!-- 快速扫描对话框 -->
    <el-dialog v-model="quickScanDialogVisible" title="快速扫描" width="500px">
      <el-form label-width="100px">
        <el-form-item label="扫描类型">
          <el-radio-group v-model="quickScanType">
            <el-radio label="all">全局扫描</el-radio>
            <el-radio label="cloud">云端目录</el-radio>
            <el-radio label="local">本地目录</el-radio>
          </el-radio-group>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="quickScanDialogVisible = false">取消</el-button>
        <el-button type="primary" @click="startQuickScan" :loading="isScanning">开始扫描</el-button>
      </template>
    </el-dialog>

    <!-- 本地目录浏览对话框 -->
    <el-dialog v-model="localDirBrowserVisible" title="选择本地目录" width="600px">
      <div class="cloud-dir-browser">
        <div class="dir-breadcrumb">
          <el-breadcrumb separator="/">
            <el-breadcrumb-item @click="navigateToLocalDir(null)" style="cursor: pointer">
              <LucideIcon name="Server" size="14" /> 本地根目录
            </el-breadcrumb-item>
            <el-breadcrumb-item v-for="(item, index) in localBrowsePath" :key="item.path"
                                @click="navigateToLocalDir(item.path, index)" style="cursor: pointer">
              {{ item.name || item.path }}
            </el-breadcrumb-item>
          </el-breadcrumb>
          <el-button size="small" @click="loadLocalDirectories(currentLocalBrowsePath)" :loading="loadingLocalBrowseDirs">
            <LucideIcon name="RefreshCw" size="14" />
          </el-button>
        </div>
        <div class="dir-list" v-loading="loadingLocalBrowseDirs">
          <div v-if="localBrowsePath.length > 0" class="dir-item" @mousedown.prevent @click="navigateToLocalDir(localBrowsePath.length > 1 ? localBrowsePath[localBrowsePath.length - 2].path : null)" style="background-color: #fdf6ec;">
             <LucideIcon name="ArrowLeft" size="16" />
             <span class="dir-name">返回上一级</span>
          </div>
          <div v-for="dir in localBrowseDirectories" :key="dir.path" class="dir-item"
               :class="{ selected: selectedLocalBrowseDir === dir.path }"
               @mousedown.prevent
               @click="selectLocalDir(dir)"
               @dblclick.prevent="enterLocalDir(dir)">
            <LucideIcon name="FolderOpen" size="18" />
            <span class="dir-name">{{ dir.name || dir.path }}</span>
          </div>
          <el-empty v-if="localBrowseDirectories.length === 0 && !loadingLocalBrowseDirs" description="此目录下没有子目录" :image-size="60" />
        </div>
        <div class="selected-path" v-if="selectedLocalBrowseDir">
          已选择: {{ selectedLocalBrowseDir }}
        </div>
      </div>
      <template #footer>
        <el-button @click="localDirBrowserVisible = false">取消</el-button>
        <el-button type="primary" @click="confirmLocalDirSelection" :disabled="!selectedLocalBrowseDir">
          确定
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { ref, reactive, computed, watch, onMounted, onUnmounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import LucideIcon from '@/components/LucideIcon'
import CloudAccountSelect from '@/components/common/AccountSelector/CloudAccountSelect.vue'
import CloudPathSelector from '@/components/common/PathSelector/CloudPathSelector.vue'
import CronScheduler from '@/components/common/CronScheduler/CronScheduler.vue'
import { duplicateApi } from '@/api/duplicate'
import { cacheApi } from '@/api/cache'
import { fileApi } from '@/api/files'
import { syncApi } from '@/api/sync'
import { getWsBaseUrl, isDesktopClient } from '@/utils/desktopRuntime'
import { Client } from '@stomp/stompjs'
import { useCloudAccountCacheStore } from '@/stores/cloudAccountCache'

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

// 计算属性
const selectedGroups = computed(() => groups.value.filter(g => g.selected))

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

const isAllSelected = ref(false)
const isIndeterminate = computed(() => {
  const selectedCount = selectedGroups.value.length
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
  
  // 更新全选状态
  const total = filteredGroups.value.length
  const selected = filteredGroups.value.filter(g => g.selected).length
  isAllSelected.value = total > 0 && total === selected
  
  if (count > 0) {
    ElMessage.success(`已自动选择 ${count} 组`)
  } else {
    ElMessage.warning('未找到符合条件的组')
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
        selected: false,
        selectedKeepId: g.recommendedKeepFileId
      }))
      isAllSelected.value = false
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
    ElMessage.warning('请输入任务名称')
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
      ElMessage.success('任务已更新')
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
      ElMessage.success('任务已创建')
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
      ElMessage.warning(`API风控中，请等待 ${rateLimitStatus.value.remainingSeconds || 0} 秒或手动清除风控`)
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
      ElMessage.success(res.message || '任务已启动')
      await fetchTasks()
    } else {
      ElMessage.error(res.message || '启动失败')
      await fetchTasks()
    }
  } catch (error) {
    console.error('启动任务失败', error)
  }
}

const applyLocalDuplicateResult = (task, data) => {
  const mappedGroups = (data?.groups || []).map(g => ({
    ...g,
    selected: false,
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
  isAllSelected.value = false
}

const pauseTask = async (task) => {
  try {
    const res = await duplicateApi.pauseTask(task.id)
    if (res.success) {
      ElMessage.success(res.message || '任务已暂停')
      await fetchTasks()
    } else {
      ElMessage.error(res.message || '暂停失败')
    }
  } catch (error) {
    console.error('暂停任务失败', error)
  }
}

const resumeTask = async (task) => {
  try {
    const res = await duplicateApi.resumeTask(task.id)
    if (res.success) {
      ElMessage.success(res.message || '任务已恢复')
      await fetchTasks()
    } else {
      ElMessage.error(res.message || '恢复失败')
    }
  } catch (error) {
    console.error('恢复任务失败', error)
  }
}

const toggleSchedule = async (task) => {
  try {
    if (task.executionMode === 'CLIENT' && desktopClient && task.scheduleEnabled) {
      task.scheduleEnabled = false
      ElMessage.warning('Windows 客户端本机排重暂不支持后端定时调度')
      return
    }
    await duplicateApi.toggleSchedule(task.id, task.scheduleEnabled)
    ElMessage.success(task.scheduleEnabled ? '定时任务已启用' : '定时任务已禁用')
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
    await ElMessageBox.confirm('确定删除此任务及其所有扫描记录？', '删除任务', { type: 'warning' })
    await duplicateApi.deleteTask(task.id)
    ElMessage.success('任务已删除')
    fetchTasks()
  }
}

const startQuickScan = async () => {
  try {
    const res = await duplicateApi.startScan(null)
    if (res.success) {
      isScanning.value = true
      quickScanDialogVisible.value = false
      ElMessage.success(res.message || '扫描已启动')
    } else {
      ElMessage.error(res.message || '启动扫描失败')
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
    ElMessage.warning('请选择要保留的文件')
    return
  }
  
  const deleteFileIds = group.files
    .filter(f => f.fileId !== keepFileId)
    .map(f => f.fileId)
  
  try {
    await ElMessageBox.confirm(
      `将保留 1 个文件，删除 ${deleteFileIds.length} 个文件，确认处理？`,
      '确认处理',
      { type: 'warning' }
    )
    
    let res
    if (selectedTask.value?.executionMode === 'CLIENT' && desktopClient) {
      const localDeleteIds = deleteFileIds.filter(id => String(id).startsWith('local:'))
      if (localDeleteIds.length === 0) {
        ElMessage.warning('客户端混合排重暂不直接删除云端文件，请在云端文件管理中处理')
        return
      }
      res = await duplicateApi.processLocalGroup([keepFileId], localDeleteIds)
    } else {
      res = await duplicateApi.processGroup(group.id, [keepFileId], deleteFileIds)
    }
    if (res.success) {
      ElMessage.success('处理成功')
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
    await ElMessageBox.confirm(
      `确定删除该重复组中的所有 ${group.fileCount} 个文件？此操作不可恢复！`,
      '警告',
      { type: 'error' }
    )
    
    const deleteFileIds = (group.files || []).map(f => f.fileId).filter(Boolean)
    let res
    if (selectedTask.value?.executionMode === 'CLIENT' && desktopClient) {
      const localDeleteIds = deleteFileIds.filter(id => String(id).startsWith('local:'))
      if (localDeleteIds.length === 0) {
        ElMessage.warning('客户端混合排重暂不直接删除云端文件，请在云端文件管理中处理')
        return
      }
      res = await duplicateApi.processLocalGroup([], localDeleteIds)
    } else {
      res = await duplicateApi.deleteAllFilesInGroup(group.id)
    }
    if (res.success) {
      ElMessage.success('已删除该组所有文件')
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
    await ElMessageBox.confirm(
      `将删除 ${allDeleteFileIds.length} 个文件（跨组），确认继续？`,
      '批量删除',
      { type: 'warning' }
    )
    let res
    if (selectedTask.value?.executionMode === 'CLIENT' && desktopClient) {
      const localDeleteIds = allDeleteFileIds.filter(id => String(id).startsWith('local:'))
      if (localDeleteIds.length === 0) {
        ElMessage.warning('客户端混合排重暂不直接删除云端文件，请在云端文件管理中处理')
        return
      }
      res = await duplicateApi.processLocalGroup([], localDeleteIds)
    } else {
      res = await duplicateApi.batchDeleteSelected(allDeleteFileIds)
    }
    if (res.success) {
      ElMessage.success('批量删除成功')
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
    await ElMessageBox.confirm('确定清空所有重复组记录？（不会删除文件）', '清空记录', { type: 'warning' })
    await duplicateApi.clearAllGroups(selectedTask.value?.id)
    ElMessage.success('已清空所有记录')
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
    ElMessage.success('已添加到白名单')
    const savedSelection = saveSelectionState()
    await fetchGroups()
    restoreSelectionState(savedSelection)
    await fetchTasks()
    emitDuplicatesChanged()
  } catch (error) {
    console.error('添加白名单失败', error)
  }
}

const addToBlacklist = async (file) => {
  try {
    await syncApi.addToBlacklist(file.fileId, file.pickCode, file.fileName, null, '排重页面手动添加')
    ElMessage.success('已添加到黑名单')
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
    await ElMessageBox.confirm(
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
      ElMessage.warning('没有有效的文件可添加')
      return
    }
    const res = await syncApi.batchAddToBlacklist(items)
    if (res?.success) {
      ElMessage.success(`已添加到黑名单：${items.length} 个文件`)
      const savedSelection = saveSelectionState()
      await fetchGroups()
      restoreSelectionState(savedSelection)
      await fetchTasks()
      emitDuplicatesChanged()
    } else {
      ElMessage.error(res?.message || '添加黑名单失败')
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
    await ElMessageBox.confirm(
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
      ElMessage.success(`已添加到白名单：${ok} 个${failed ? ('，失败 ' + failed + ' 个') : ''}`)
      const savedSelection = saveSelectionState()
      await fetchGroups()
      restoreSelectionState(savedSelection)
      await fetchTasks()
      emitDuplicatesChanged()
    } else {
      ElMessage.error('添加白名单失败')
    }
  } catch (error) {
    if (error !== 'cancel') {
      console.error('整组白名单失败', error)
    }
  }
}

const toggleGroupSelection = (group) => {
  const total = filteredGroups.value.length
  const selected = filteredGroups.value.filter(g => g.selected).length
  isAllSelected.value = total > 0 && total === selected
}

const batchAddToWhitelist = async () => {
  const groupsToProcess = selectedGroups.value
  if (groupsToProcess.length === 0) return
  try {
    await ElMessageBox.confirm(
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
      ElMessage.success(`已添加到白名单：${ok} 个${failed ? ('，失败 ' + failed + ' 个') : ''}`)
      const savedSelection = saveSelectionState()
      await fetchGroups()
      restoreSelectionState(savedSelection)
      await fetchTasks()
      emitDuplicatesChanged()
    } else {
      ElMessage.error('添加白名单失败')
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
  const total = filteredGroups.value.length
  const selected = filteredGroups.value.filter(g => g.selected).length
  isAllSelected.value = total > 0 && total === selected
}

const addLocalDir = () => {
  const normalized = normalizeLocalDir(localDirInput.value)
  if (!normalized) return
  if (taskForm.localDirectories.includes(normalized)) {
    ElMessage.info('该本地目录已添加')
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
      ElMessage.error(res.message || '获取本地目录失败')
    }
  } catch (error) {
    console.error('获取本地目录失败', error)
    ElMessage.error('获取本地目录失败')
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

const isMobile = ref(false)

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

onMounted(() => {
  isMobile.value = window.innerWidth <= 768
  window.addEventListener('resize', () => {
      isMobile.value = window.innerWidth <= 768
  })
  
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
</script>

<style lang="scss" scoped>
// Custom Selector Styles
.custom-selector-group {
  display: flex;
  gap: var(--space-2);
  flex-wrap: wrap;

  .selector-item {
    padding: var(--space-2) var(--space-4);
    border: 1px solid var(--gray-100);
    border-radius: var(--radius-sm);
    cursor: pointer;
    background: var(--pure-white);
    color: var(--gray-600);
    transition: all var(--transition-fast);
    font-size: 0.875rem;
    display: flex;
    align-items: center;
    justify-content: center;
    user-select: none;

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

// Modern Dialog Styles
:deep(.modern-form-dialog) {
  .el-dialog {
    border-radius: 16px;
    overflow: hidden;
    max-height: 80vh;
    display: flex;
    flex-direction: column;

    &__header {
      padding: 16px 20px;
      background: linear-gradient(135deg, #FAFBFC 0%, #F1F5F9 100%);
      border-bottom: 1px solid #E2E8F0;
      flex-shrink: 0;

      .el-dialog__title {
        font-family: 'Plus Jakarta Sans', sans-serif;
        font-size: 1.125rem;
        font-weight: 600;
        color: #0F172A;
      }
    }

    &__body {
      padding: 0;
      flex: 1;
      overflow-y: auto;
      overflow-x: hidden;
    }

    &__footer {
      padding: 12px 20px;
      background: #FAFBFC;
      border-top: 1px solid #E2E8F0;
      flex-shrink: 0;
    }
  }

  .form-section {
    padding: 16px;

    &:not(:last-child) {
      border-bottom: 1px solid #E2E8F0;
    }

    &.compact {
      padding: 12px 16px;
      
      .form-section__title {
        margin-bottom: 12px;
        font-size: 0.75rem;
      }
      
      .el-form-item {
        margin-bottom: 12px;
      }
    }

    &__title {
      font-family: 'Plus Jakarta Sans', sans-serif;
      font-size: 0.875rem;
      font-weight: 600;
      color: #0F172A;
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
        background: #2563EB;
        border-radius: 2px;
      }
    }
  }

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

  .form-tip {
    font-size: 0.75rem;
    color: #94A3B8;
    margin-top: 4px;
    line-height: 1.5;
  }

  .input-with-button {
    .el-input-group__append {
      padding: 0;
      background: #F1F5F9;

      .el-button {
        border: none;
        border-radius: 0 8px 8px 0;
        margin: 0;
        height: 100%;
        padding: 0 16px;
        color: #64748B;

        &:hover {
          color: #2563EB;
          background: #E2E8F0;
        }
      }
    }
  }
}

// Directory Selector Modern
.dir-selector-modern {
  .selected-dirs-list {
    margin-top: 16px;
    background: #F8FAFC;
    border: 1px solid #E2E8F0;
    border-radius: 8px;
    padding: 16px;

    .dirs-header {
      display: flex;
      align-items: center;
      gap: 8px;
      margin-bottom: 12px;
      font-size: 0.875rem;
      color: #475569;

      strong {
        color: #2563EB;
        font-weight: 600;
      }
    }

    .dirs-tags {
      display: flex;
      flex-wrap: wrap;
      gap: 8px;
    }
  }
}

// Schedule Config
.schedule-config {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 12px;
}

.duplicates {
  background-color: var(--gray-50);
  min-height: calc(100vh - 60px);

  // Vercel Design System - Display Hero
  .display-hero {
    display: flex;
    align-items: center;
    justify-content: space-between;
    padding: 32px 24px;
    margin-bottom: 24px;
    background: var(--pure-white);
    border-bottom: 1px solid var(--gray-200);

    .hero-content {
      flex: 1;
    }

    .hero-title {
      font-size: 24px;
      font-weight: 600;
      color: var(--gray-900);
      margin: 0 0 8px 0;
      letter-spacing: -0.02em;
    }

    .hero-subtitle {
      font-size: 14px;
      color: var(--gray-500);
      margin: 0;
    }

    .hero-actions {
      display: flex;
      gap: 12px;
    }
  }

  // Vercel Card Style
  .vercel-card {
    background: var(--pure-white);
    border: 1px solid var(--gray-200);
    border-radius: 8px;
    box-shadow: var(--shadow-card);
    transition: all 0.2s ease;

    &:hover {
      box-shadow: 0 4px 12px rgba(0, 0, 0, 0.08);
    }

    :deep(.el-card__header) {
      padding: 16px 20px;
      border-bottom: 1px solid var(--gray-200);
      background: transparent;
    }

    :deep(.el-card__body) {
      padding: 20px;
    }
  }

  .card-header-vercel {
    display: flex;
    align-items: center;
    justify-content: space-between;

    .card-title {
      font-size: 16px;
      font-weight: 600;
      color: var(--gray-900);
    }
  }

  // Empty State
  .vercel-empty {
    padding: 48px 20px;

    :deep(.el-empty__description) {
      color: var(--gray-500);
      font-size: 14px;
      margin-top: 16px;
    }
  }

  // Detail Header
  .detail-header {
    display: flex;
    align-items: center;
    justify-content: space-between;
    padding: 20px 24px;
    margin-bottom: 24px;
    background: var(--pure-white);
    border-bottom: 1px solid var(--gray-200);

    .detail-header-left {
      display: flex;
      align-items: center;
      gap: 16px;
    }

    .back-button {
      color: var(--gray-500);
      font-size: 14px;
      padding: 8px 12px;
      border-radius: 6px;
      transition: all 0.2s ease;

      &:hover {
        background: var(--gray-100);
        color: var(--gray-900);
      }
    }

    .detail-title-group {
      display: flex;
      align-items: center;
      gap: 12px;
    }

    .detail-title {
      font-size: 20px;
      font-weight: 600;
      color: var(--gray-900);
      margin: 0;
      letter-spacing: -0.01em;
    }

    .status-tag {
      font-weight: 500;
    }
  }

  // Mobile Task Card - Vercel Style
  .mobile-task-card-vercel {
    background: var(--pure-white);
    border: 1px solid var(--gray-200);
    border-radius: 8px;
    box-shadow: var(--shadow-card);
    padding: 16px;
    margin-bottom: 12px;
    cursor: pointer;
    transition: all 0.2s ease;

    &:hover {
      box-shadow: 0 4px 12px rgba(0, 0, 0, 0.1);
      border-color: var(--gray-300);
    }

    &:active {
      transform: translateY(1px);
    }
  }

  // Table Styling
  :deep(.el-table) {
    --el-table-header-bg-color: var(--gray-50);
    --el-table-row-hover-bg-color: var(--gray-50);
    --el-table-border-color: var(--gray-200);

    .el-table__header {
      th {
        font-weight: 600;
        color: var(--gray-700);
        font-size: 13px;
        padding: 12px 16px;
      }
    }

    .el-table__row {
      td {
        padding: 14px 16px;
        color: var(--gray-900);
        font-size: 14px;
      }
    }

    .task-name-link {
      color: var(--link-blue);
      font-weight: 500;
      cursor: pointer;
      transition: color 0.2s ease;

      &:hover {
        text-decoration: underline;
      }
    }
  }

  // Duplicate Group Card Enhancements
  .duplicate-group {
    margin-bottom: 16px;

    .group-header {
      display: flex;
      justify-content: space-between;
      align-items: center;
      padding: 4px 0;

      .group-title {
        display: flex;
        align-items: center;
        gap: 10px;
        font-weight: 500;
        color: var(--gray-900);

        .file-count {
          color: var(--gray-500);
          font-size: 13px;
          font-weight: 400;
        }
      }

      .group-actions {
        display: flex;
        gap: 8px;
      }
    }

    .file-list {
      .file-item {
        display: flex;
        justify-content: space-between;
        align-items: center;
        padding: 14px 16px;
        border-bottom: 1px solid var(--gray-100);
        transition: background-color 0.15s ease;

        &:last-child {
          border-bottom: none;
        }

        &:hover {
          background-color: var(--gray-50);
        }

        &.recommended {
          background-color: rgba(16, 185, 129, 0.04);
          border-left: 3px solid #10b981;
        }

        &.local {
          border-left: 3px solid #f59e0b;
        }

        .file-info {
          flex: 1;

          .file-name {
            font-weight: 500;
            color: var(--gray-900);
            display: flex;
            align-items: center;
            gap: 8px;
            margin-bottom: 6px;
            font-size: 14px;
          }

          .file-meta {
            font-size: 12px;
            color: var(--gray-500);
            display: flex;
            gap: 16px;
            flex-wrap: wrap;

            .recommend-tag {
              color: #10b981;
              font-weight: 600;
              font-size: 11px;
              text-transform: uppercase;
              letter-spacing: 0.5px;
            }

            .file-path {
              color: var(--gray-400);
              max-width: 400px;
              overflow: hidden;
              text-overflow: ellipsis;
              white-space: nowrap;
            }
          }
        }

        .file-actions {
          .el-button {
            color: var(--gray-500);
            transition: color 0.2s ease;

            &:hover {
              color: var(--link-blue);
            }
          }
        }
      }
    }
  }

  // Progress Card
  .progress-card {
    margin-bottom: 24px;

    .progress-info {
      .progress-header {
        display: flex;
        justify-content: space-between;
        align-items: center;
        margin-bottom: 16px;
        font-size: 14px;
        color: var(--gray-700);
        font-weight: 500;
      }

      .progress-stats {
        display: flex;
        gap: 24px;
        margin-top: 16px;
        font-size: 13px;
        color: var(--gray-500);

        span {
          display: flex;
          align-items: center;
          gap: 6px;

          &::before {
            content: '';
            width: 6px;
            height: 6px;
            border-radius: 50%;
            background: var(--link-blue);
          }
        }
      }
    }

    :deep(.el-progress-bar__outer) {
      background-color: var(--gray-100);
      border-radius: 4px;
    }

    :deep(.el-progress-bar__inner) {
      border-radius: 4px;
    }
  }

  // Mobile Responsive Enhancements
  @media (max-width: 768px) {
    padding: 0;

    .display-hero {
      flex-direction: column;
      align-items: flex-start;
      gap: 16px;
      padding: 24px 16px;
      margin-bottom: 16px;

      .hero-actions {
        width: 100%;

        .el-button {
          flex: 1;
        }
      }
    }

    .detail-header {
      flex-direction: column;
      align-items: flex-start;
      gap: 16px;
      padding: 16px;

      .detail-header-left {
        width: 100%;
        flex-wrap: wrap;
      }

      .detail-title {
        font-size: 18px;
      }

      .header-actions {
        width: 100%;
        flex-wrap: wrap;
        gap: 8px;

        .el-input {
          width: 100% !important;
          margin-right: 0 !important;
        }

        .el-button {
          flex: 1;
        }
      }
    }

    .vercel-card {
      margin: 0 16px 16px;
      border-radius: 8px;

      :deep(.el-card__body) {
        padding: 16px;
      }
    }

    .mobile-task-card-vercel {
      margin: 0 16px 12px;

      .card-header-mobile {
        display: flex;
        align-items: center;
        justify-content: space-between;
        margin-bottom: 12px;

        .task-title {
          font-size: 16px;
          font-weight: 600;
          color: var(--gray-900);
        }
      }

      .card-content-mobile {
        .info-row {
          display: flex;
          justify-content: space-between;
          padding: 8px 0;
          border-bottom: 1px solid var(--gray-100);

          &:last-child {
            border-bottom: none;
          }

          .label {
            color: var(--gray-500);
            font-size: 13px;
          }

          .value {
            color: var(--gray-900);
            font-size: 13px;
            font-weight: 500;
            text-align: right;
            max-width: 60%;
            overflow: hidden;
            text-overflow: ellipsis;
          }
        }
      }

      .card-actions-mobile {
        display: flex;
        gap: 8px;
        margin-top: 12px;
        padding-top: 12px;
        border-top: 1px solid var(--gray-100);

        .el-button {
          flex: 1;
        }
      }
    }

    .duplicate-group {
      margin: 0 16px 12px;

      .group-header {
        flex-direction: column;
        align-items: flex-start;
        gap: 12px;

        .group-actions {
          width: 100%;
          justify-content: flex-end;
        }
      }

      .file-list {
        .file-item {
          display: block;
          position: relative;
          padding: 12px;

          :deep(.el-radio) {
            width: 100%;
            height: auto;
            white-space: normal;
            margin-right: 0;
            align-items: flex-start;

            .el-radio__label {
              width: 100%;
              padding-left: 8px;
            }
          }

          .file-info {
            width: 100%;

            .file-name {
              font-size: 14px;
              color: var(--link-blue);
              margin-bottom: 8px;
              line-height: 1.4;
              display: block;
              word-break: break-all;

              .el-tag {
                margin-right: 4px;
                vertical-align: middle;
              }
            }

            .file-meta {
              flex-direction: column;
              gap: 4px;
              font-size: 12px;

              span {
                display: block;
                line-height: 1.4;
              }

              .file-path {
                max-width: none;
                word-break: break-all;
                white-space: normal;
                color: var(--gray-400);
                background-color: var(--gray-50);
                padding: 6px;
                border-radius: 4px;
                margin-top: 4px;
              }
            }
          }

          .file-actions {
            width: 100%;
            display: flex;
            justify-content: flex-end;
            margin-top: 10px;
            padding-top: 10px;
            border-top: 1px dashed var(--gray-200);
          }
        }
      }
    }
  }

  // Desktop adjustments
  @media (min-width: 769px) {
    padding: 24px;

    .mobile-task-list {
      display: none !important;
    }
  }

  // 紧凑布局样式
  .form-section {
    &.compact {
      padding: 16px;
      
      &:not(:last-child) {
        border-bottom: 1px solid #E2E8F0;
      }
      
      .form-section__title {
        font-size: 0.8rem;
        font-weight: 600;
        color: #0F172A;
        text-transform: uppercase;
        letter-spacing: 0.5px;
        margin-bottom: 12px;
        display: flex;
        align-items: center;
        gap: 6px;

        &::before {
          content: '';
          width: 6px;
          height: 6px;
          background: #2563EB;
          border-radius: 2px;
        }
      }
    }
  }
  
  .form-grid {
    &.compact {
      gap: 12px;
    }
  }
  
  .form-row {
    &.compact {
      gap: 12px;
    }
  }
  
  .compact-item {
    margin-bottom: 0;
  }
  
  .custom-selector-group {
    &.compact {
      .selector-item {
        padding: 6px 12px;
        font-size: 13px;
      }
    }
  }
  
  .dir-selector-modern {
    &.compact {
      .selected-dirs-list {
        &.compact {
          padding: 8px;
          
          .dirs-header {
            display: none;
          }
          
          .dirs-tags {
            gap: 4px;
          }
        }
      }
    }
  }
  
  // 对话框样式优化
  :deep(.modern-form-dialog) {
    .el-dialog {
      &__body {
        max-height: calc(85vh - 120px);
        overflow-y: auto;
      }
    }
    
    .dialog-tabs {
      .el-tabs__content {
        max-height: calc(85vh - 200px);
        overflow-y: auto;
      }
    }
  }
  
  .task-list-view {
    .rate-limit-actions {
      display: flex;
      align-items: center;
      gap: 12px;
      margin-top: 8px;
    }
  }
  
  // Original Mobile Responsive - Keep for reference
  @media (max-width: 768px) {
    .hidden-xs-only {
      display: none !important;
    }
  }

  @media (min-width: 769px) {
    .hidden-sm-and-up {
      display: none !important;
    }
  }
}
</style>
