<template>
  <div class="page-container emby-tools-page">
    <!-- Page Header with Hero Style -->
    <div class="page-header">
      <div class="header-text">
        <h1 class="display-hero">Emby 工具</h1>
        <span class="body-small">媒体库管理与刮削工具</span>
      </div>
    </div>

    <!-- 顶部配置区域 -->
    <div class="vercel-card section-header-card">
      <div class="vercel-card-header">
        <div class="header-title">
          <div class="icon-wrapper">
            <LucideIcon name="Settings" size="20" />
          </div>
          <span class="card-title" style="font-size: 1rem;">Emby 工具配置</span>
        </div>
        <div class="header-actions">
          <el-button @click="loadUsers" :loading="loadingUsers" :disabled="!form.embyAccountId || embyAccountOffline">
            <LucideIcon name="Users" size="16" style="margin-right: 6px" /> 加载用户
          </el-button>
          <el-button @click="loadLibraries" :loading="loadingLibraries" :disabled="!canLoadLibraries">
            <LucideIcon name="FolderOpen" size="16" style="margin-right: 6px" /> 加载媒体库
          </el-button>
        </div>
      </div>
      <div class="vercel-card-body">
        <el-form :model="form" label-position="top">
          <el-row :gutter="20">
            <el-col :span="12">
              <el-form-item label="Emby账号">
                <el-select v-model="form.embyAccountId" filterable style="width: 100%" :loading="loadingAccounts" @change="handleAccountChange">
                  <el-option v-for="a in embyAccounts" :key="a.id" :label="a.name" :value="a.id" />
                </el-select>
              </el-form-item>
            </el-col>
            <el-col :span="12">
              <el-form-item label="用户">
                <el-select v-model="form.userId" filterable style="width: 100%" :disabled="users.length === 0">
                  <el-option v-for="u in users" :key="u.id" :label="u.name || u.id" :value="u.id" />
                </el-select>
              </el-form-item>
            </el-col>
            <el-col :span="12">
              <el-form-item label="媒体库(可选)">
                <el-select v-model="form.libraryId" filterable clearable style="width: 100%" :disabled="libraries.length === 0">
                  <el-option v-for="l in libraries" :key="l.id" :label="l.name || l.id" :value="l.id" />
                </el-select>
              </el-form-item>
            </el-col>
            <el-col :span="12">
              <el-form-item label="类型">
                <el-input v-model="form.includeItemTypes" placeholder="Movie,Series,Episode" />
              </el-form-item>
            </el-col>
            <el-col :span="12">
              <el-form-item label="排除路径包含">
                <el-input v-model="form.excludePathContains" placeholder="例如: a-动漫" clearable />
              </el-form-item>
            </el-col>
          </el-row>
        </el-form>

        <el-alert
          v-if="embyAccountOffline"
          type="error"
          :closable="false"
          style="margin-top: var(--space-4);"
          :title="`当前Emby账号不可用：${selectedEmbyAccount?.name || selectedEmbyAccount?.id || ''}`"
        >
          <template #default>
            <div v-if="selectedEmbyAccount?.errorMessage">{{ selectedEmbyAccount.errorMessage }}</div>
            <div v-else>账号状态为离线，请检查地址/API Key，或在系统设置中等待探测恢复。</div>
          </template>
        </el-alert>
      </div>
    </div>

    <!-- Tab 区域 -->
    <div class="vercel-card section-card">
      <el-tabs v-model="activeTab" class="action-tabs">
        <el-tab-pane label="重复检测" name="duplicates">
          <!-- Tab Actions 栏 -->
          <div class="tab-actions-bar">
            <div class="actions-left">
              <el-button type="primary" @click="searchDuplicates" :loading="loadingDuplicates" :disabled="!canSearch">
                <LucideIcon name="Search" size="16" style="margin-right: 6px" /> 查询重复
              </el-button>
              <el-button class="btn-warning-light" @click="openBatchScrapeFromDuplicates" :disabled="!canSearch || displayDuplicateGroups.length === 0">
                <LucideIcon name="Pencil" size="16" style="margin-right: 6px" /> 批量指定刮削名
              </el-button>
              <el-button @click="clearSavedDuplicates" :disabled="duplicateGroups.length === 0 && dupTotal === 0">
                <LucideIcon name="Trash2" size="16" style="margin-right: 6px" /> 清空结果
              </el-button>
            </div>
            <div class="actions-right">
              <el-switch v-model="hideWhitelistedDuplicates" active-text="隐藏白名单" />
              <el-button size="small" @click="loadWhitelist" :loading="loadingWhitelist">
                <LucideIcon name="RefreshCw" size="14" style="margin-right: 4px" /> 刷新白名单
              </el-button>
            </div>
          </div>

          <!-- 重复检测列表 -->
          <div class="data-card-group" v-loading="loadingDuplicates">
            <div v-if="displayDuplicateGroups.length === 0 && !loadingDuplicates" class="empty-state-enhanced">
              <div class="empty-icon">
                <LucideIcon name="FileSearch" size="32" />
              </div>
              <div class="empty-title">暂无重复项目</div>
              <div class="empty-description">点击"查询重复"按钮开始检测</div>
            </div>
            
            <div v-for="group in displayDuplicateGroups" :key="group.name" class="data-card">
              <div class="data-card__header" @click="toggleDuplicateGroup(group)">
                <div class="header-main">
                  <div class="expand-icon" :class="{ expanded: expandedDuplicateGroups[group.name] }">
                    <LucideIcon name="ChevronRight" size="18" />
                  </div>
                  <span class="title">{{ group.name }}</span>
                  <el-tag type="danger" size="small" effect="plain" class="badge">{{ group.count }} 个重复</el-tag>
                </div>
                <div class="header-actions" @click.stop>
                  <el-button type="success" size="small" :disabled="!group.items || group.items.length === 0" @click.stop="addGroupToWhitelist(group)">
                    加入白名单
                  </el-button>
                  <el-button 
                    class="btn-danger-light" 
                    size="small" 
                    :disabled="!keepSelection[group.name]"
                    @click.stop="deleteOthers(group)"
                  >
                    删除其余
                  </el-button>
                </div>
              </div>
              
              <div v-show="expandedDuplicateGroups[group.name]" class="data-card__body">
                <div 
                  v-for="item in group.items" 
                  :key="item.id" 
                  class="data-card__item"
                  :class="{ selected: keepSelection[group.name] === item.id }"
                  @click="keepSelection[group.name] = item.id"
                >
                  <div class="item-radio">
                    <el-radio 
                      v-model="keepSelection[group.name]" 
                      :label="item.id" 
                      @click.stop
                    >
                      <span class="radio-label">保留</span>
                    </el-radio>
                  </div>
                  
                  <div class="item-content">
                    <div class="content-row main">
                      <el-tag size="small" :type="item.type === 'Movie' ? '' : 'success'">{{ item.type }}</el-tag>
                      <span class="name">{{ item.name }}</span>
                      <el-tag v-if="item.officialRating" size="small" type="info" effect="plain">{{ item.officialRating }}</el-tag>
                    </div>
                    
                    <div class="content-row meta">
                      <span>ID: {{ item.id }}</span>
                      <el-divider direction="vertical" />
                      <span>大小: {{ formatSize(item.size) }}</span>
                    </div>
                    
                    <div class="content-row path">
                      <LucideIcon name="FolderOpen" size="14" />
                      <span class="path-text">{{ item.path }}</span>
                    </div>
                  </div>
                  
                  <div class="item-actions">
                    <el-button size="small" @click.stop="openScrapeDialog(item)">
                      <LucideIcon name="Pencil" size="14" /> 指定刮削名
                    </el-button>
                    <el-button size="small" type="success" @click.stop="addItemToWhitelist(item, group)">
                      加入白名单
                    </el-button>
                  </div>
                </div>
              </div>
            </div>
          </div>

          <div class="pagination">
            <el-pagination
              v-model:current-page="dupPage"
              v-model:page-size="dupPageSize"
              :page-sizes="[10, 20, 50]"
              :total="dupTotal"
              layout="total, sizes, prev, pager, next, jumper"
              @current-change="searchDuplicates"
              @size-change="onDupSizeChange"
            />
          </div>
        </el-tab-pane>

        <el-tab-pane label="名称路径校验" name="namePath">
          <div class="tab-actions-bar">
            <div class="actions-left">
              <el-button type="primary" @click="searchNamePath" :loading="loadingNamePath" :disabled="!canSearch">
                <LucideIcon name="Search" size="16" style="margin-right: 6px" /> 查询
              </el-button>
              <el-button type="warning" @click="openBatchScrapeFromNamePath" :disabled="!canSearch || displayNamePathRows.length === 0">
                <LucideIcon name="Pencil" size="16" style="margin-right: 6px" /> 批量指定刮削名
              </el-button>
              <el-button size="small" @click="loadWhitelist" :loading="loadingWhitelist">
                <LucideIcon name="RefreshCw" size="14" style="margin-right: 4px" /> 刷新白名单
              </el-button>
              <el-button @click="exportNamePath" :disabled="!canSearch">
                <LucideIcon name="Download" size="16" style="margin-right: 6px" /> 导出CSV
              </el-button>
            </div>
            <div class="actions-right">
              <el-switch v-model="onlyMismatch" active-text="仅显示不匹配" />
              <el-switch v-model="hideWhitelistedNamePath" active-text="隐藏白名单" />
            </div>
          </div>

          <el-table :data="displayNamePathRows" style="width: 100%" v-loading="loadingNamePath">
            <el-table-column prop="type" label="类型" width="110" />
            <el-table-column prop="name" label="名称" min-width="220" show-overflow-tooltip />
            <el-table-column prop="nameFirstPart" label="名称首段" width="160" show-overflow-tooltip />
            <el-table-column prop="path" label="路径" min-width="420" show-overflow-tooltip />
            <el-table-column prop="match" label="匹配" width="90">
              <template #default="{ row }">
                <el-tag :type="row.match ? 'success' : 'danger'">{{ row.match ? '是' : '否' }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column label="操作" width="200" fixed="right">
              <template #default="{ row }">
                <el-button size="small" @click.stop="openScrapeDialog(row)">指定刮削名</el-button>
                <el-button size="small" type="success" @click.stop="addItemToWhitelist(row, { name: '名称路径校验' })">加入白名单</el-button>
              </template>
            </el-table-column>
          </el-table>

          <div class="pagination">
            <el-pagination
              v-model:current-page="npPage"
              v-model:page-size="npPageSize"
              :page-sizes="[10, 20, 50, 100]"
              :total="npTotal"
              layout="total, sizes, prev, pager, next, jumper"
              @current-change="searchNamePath"
              @size-change="onNpSizeChange"
            />
          </div>
        </el-tab-pane>
        
        <el-tab-pane label="刮削任务" name="scrapeTasks">
          <div class="tab-actions-bar">
            <div class="actions-left">
              <el-button @click="loadScrapeTasks" :loading="loadingScrapeTasks">
                <LucideIcon name="RefreshCw" size="16" style="margin-right: 6px" /> 刷新
              </el-button>
            </div>
          </div>
          <el-table :data="scrapeTasks" size="small" style="width: 100%" v-loading="loadingScrapeTasks">
            <el-table-column label="时间" width="180">
              <template #default="{ row }">
                {{ formatTime(row.operationTime) }}
              </template>
            </el-table-column>
            <el-table-column label="状态" width="110">
              <template #default="{ row }">
                <el-tag :type="scrapeStatusType(row.status)" size="small">{{ scrapeStatusLabel(row.status) }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column prop="fileName" label="项目" min-width="200" show-overflow-tooltip />
            <el-table-column prop="localPath" label="路径" min-width="280" show-overflow-tooltip />
            <el-table-column prop="errorMessage" label="详情" min-width="220" show-overflow-tooltip />
          </el-table>
          <div class="pagination">
            <el-pagination
              v-model:current-page="scrapeTaskPage"
              v-model:page-size="scrapeTaskPageSize"
              :page-sizes="[10, 20, 50]"
              :total="scrapeTaskTotal"
              layout="total, sizes, prev, pager, next, jumper"
              @current-change="onScrapeTaskPageChange"
              @size-change="onScrapeTaskSizeChange"
            />
          </div>
        </el-tab-pane>

        <el-tab-pane label="手动刮削" name="manualScrape">
          <div class="tab-actions-bar">
            <div class="actions-left">
              <el-select v-model="scrapeConditions.libraryId" filterable clearable style="width: 200px; margin-right: 12px;" placeholder="选择媒体库">
                <el-option v-for="l in libraries" :key="l.id" :label="l.name || l.id" :value="l.id" />
              </el-select>
              <el-checkbox-group v-model="scrapeConditions.selected" style="margin-right: 12px;">
                <el-checkbox label="overview">无简介</el-checkbox>
                <el-checkbox label="poster">无海报</el-checkbox>
                <el-checkbox label="backdrop">无背景图</el-checkbox>
                <el-checkbox label="subtitle">无字幕</el-checkbox>
                <el-checkbox label="name_is_filename">名称=文件名</el-checkbox>
              </el-checkbox-group>
              <el-button type="primary" @click="searchUnscraped" :loading="loadingUnscraped" :disabled="!canSearch">
                <LucideIcon name="Search" size="16" style="margin-right: 6px" /> 查询
              </el-button>
            </div>
            <div class="actions-right">
              <el-button @click="loadUnscrapedTasks" :disabled="scrapeTaskIds.length === 0">
                <LucideIcon name="History" size="16" style="margin-right: 6px" /> 查看任务
              </el-button>
            </div>
          </div>

          <div class="tab-actions-bar" style="margin-top: 12px;">
            <div class="actions-left">
              <el-checkbox v-model="selectAllUnscraped" @change="toggleSelectAllUnscraped">全选</el-checkbox>
              <el-button class="btn-warning-light" @click="batchScrapeUnscraped" :disabled="selectedUnscrapedIds.length === 0" :loading="scrapeLoading">
                <LucideIcon name="Pencil" size="16" style="margin-right: 6px" /> 批量刮削 [{{ selectedUnscrapedIds.length }}]
              </el-button>
            </div>
            <div class="actions-right">
              <span style="color: var(--gray-500); font-size: 12px;">共 {{ unscrapedTotal }} 条未刮削媒体</span>
            </div>
          </div>

          <el-progress v-if="loadingUnscraped && !unscrapedProgress" :percentage="100" :indeterminate="true" :format="formatLoading" style="margin-bottom: 12px;" />
          
          <div v-if="unscrapedProgress && unscrapedProgress.status === 'SCANNING'" 
                   class="vercel-card unscraped-progress-card" style="margin-bottom: 12px;">
            <div class="progress-info">
              <div class="progress-header">
                <span>正在扫描 Emby 媒体库...</span>
                <el-tag type="warning">SCANNING</el-tag>
              </div>
              <el-progress :percentage="Math.round(unscrapedProgress.progressPercent || 0)" />
              <div class="progress-stats">
                <span>已扫描: {{ unscrapedProgress.scannedCount }}</span>
                <span>预估总数: {{ unscrapedProgress.totalEstimate }}</span>
                <span>当前: {{ unscrapedProgress.currentItemName }}</span>
              </div>
            </div>
          </div>
          
          <el-table :data="unscrapedItems" style="width: 100%; margin-top: 12px;" v-loading="loadingUnscraped && !unscrapedProgress" @selection-change="onUnscrapedSelectionChange">
            <el-table-column type="selection" width="50" />
            <el-table-column prop="name" label="媒体名称" min-width="200" show-overflow-tooltip />
            <el-table-column prop="type" label="类型" width="100">
              <template #default="{ row }">
                <el-tag size="small" :type="row.type === 'Movie' ? '' : 'success'">{{ row.type }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column prop="missingFields" label="缺失项" width="200">
              <template #default="{ row }">
                <el-tag v-for="f in row.missingFields" :key="f" size="small" type="danger" style="margin-right: 4px;">{{ fieldLabel(f) }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column label="搜索词" min-width="200">
              <template #default="{ row }">
                <el-input v-model="row.searchTerm" placeholder="刮削名称" size="small" />
              </template>
            </el-table-column>
            <el-table-column label="状态" width="100">
              <template #default="{ row }">
                <el-tag :type="statusType(row.status)" size="small">{{ statusLabel(row.status) }}</el-tag>
              </template>
            </el-table-column>
          </el-table>

          <div class="pagination">
            <el-pagination
              v-model:current-page="unscrapedPage"
              v-model:page-size="unscrapedPageSize"
              :page-sizes="[20, 50, 100]"
              :total="unscrapedTotal"
              layout="total, sizes, prev, pager, next, jumper"
              @current-change="updateUnscrapedPage"
              @size-change="onUnscrapedSizeChange"
            />
          </div>
        </el-tab-pane>
      </el-tabs>
    </div>

    <!-- 刮削对话框 -->
    <el-dialog v-model="scrapeDialogVisible" title="指定名称刮削" width="520px" class="modern-form-dialog" :close-on-click-modal="false">
      <div class="form-section">
        <el-form label-position="top">
          <el-form-item label="项目">
            <el-input :model-value="scrapeTarget?.name || ''" disabled />
          </el-form-item>
          <el-form-item label="刮削名称">
            <el-input v-model="scrapeSearchTerm" placeholder="例如：电影名 / 剧集名" />
          </el-form-item>
        </el-form>
      </div>
      <template #footer>
        <el-button @click="scrapeDialogVisible = false">取消</el-button>
        <el-button type="primary" :disabled="!canSubmitScrape" @click="submitScrape">
          <LucideIcon name="Play" size="16" style="margin-right: 6px" /> 开始刮削
        </el-button>
      </template>
    </el-dialog>

    <!-- 批量刮削对话框 -->
    <el-dialog v-model="batchScrapeDialogVisible" title="批量指定名称刮削" width="980px" class="modern-form-dialog" :close-on-click-modal="false">
      <div class="form-section" style="padding-bottom: 16px;">
        <div class="tab-actions-bar" style="padding: 0; margin-bottom: 0; border: none;">
          <div class="actions-left">
            <el-tag type="info">共 {{ batchScrapeRows.length }} 条</el-tag>
            <el-tag v-if="batchScrapeSubmitting" type="warning">提交中 {{ batchScrapeProgress.done }}/{{ batchScrapeProgress.total }}</el-tag>
            <el-tag v-else-if="batchScrapeProgress.total > 0" type="success">已提交 {{ batchScrapeProgress.done }}/{{ batchScrapeProgress.total }}</el-tag>
          </div>
          <div class="actions-right">
            <el-button size="small" @click="fillBatchTermsFromPath" :disabled="batchScrapeRows.length === 0">
              按路径文件名填充
            </el-button>
            <el-button size="small" @click="clearBatchStatuses" :disabled="batchScrapeRows.length === 0">
              清除状态
            </el-button>
          </div>
        </div>
      </div>

      <el-table :data="batchScrapeRows" size="small" style="width: 100%" max-height="520">
        <el-table-column prop="name" label="项目" min-width="240" show-overflow-tooltip />
        <el-table-column prop="path" label="路径" min-width="320" show-overflow-tooltip />
        <el-table-column label="刮削名" min-width="260">
          <template #default="{ row }">
            <el-input v-model="row.searchTerm" placeholder="刮削名称" />
          </template>
        </el-table-column>
        <el-table-column label="状态" width="110">
          <template #default="{ row }">
            <el-tag v-if="row.submitStatus" :type="row.submitStatus === 'SUCCESS' ? 'success' : (row.submitStatus === 'FAILED' ? 'danger' : 'info')" size="small">
              {{ row.submitStatus }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="信息" min-width="220" show-overflow-tooltip>
          <template #default="{ row }">
            {{ row.submitMessage || '' }}
          </template>
        </el-table-column>
      </el-table>

      <template #footer>
        <el-button @click="batchScrapeDialogVisible = false" :disabled="batchScrapeSubmitting">关闭</el-button>
        <el-button type="primary" @click="submitBatchScrape" :loading="batchScrapeSubmitting" :disabled="batchScrapeRows.length === 0">
          <LucideIcon name="Play" size="16" style="margin-right: 6px" /> 提交全部
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { computed, onMounted, onUnmounted, reactive, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import dayjs from 'dayjs'
import { Client } from '@stomp/stompjs'
import LucideIcon from '@/components/LucideIcon'
import { embyApi } from '@/api/emby'
import { embyAccountsApi } from '@/api/embyAccounts'
import { duplicateApi } from '@/api/duplicate'
import { syncApi } from '@/api/sync'
import { getWsBaseUrl } from '@/utils/desktopRuntime'

const activeTab = ref('duplicates')
const DUPLICATES_CACHE_KEY = 'embyTools:duplicatesCache:v1'

const form = reactive({
  embyAccountId: null,
  userId: '',
  libraryId: '',
  includeItemTypes: 'Movie,Series,Episode',
  excludePathContains: ''
})

const embyAccounts = ref([])
const users = ref([])
const libraries = ref([])
const loadingUsers = ref(false)
const loadingLibraries = ref(false)
const loadingAccounts = ref(false)

const selectedEmbyAccount = computed(() => embyAccounts.value.find(a => a?.id === form.embyAccountId) || null)
const embyAccountOffline = computed(() => selectedEmbyAccount.value?.status === 'OFFLINE')

const canLoadLibraries = computed(() => !!form.embyAccountId && !!form.userId && !embyAccountOffline.value)
const canSearch = computed(() => !!form.embyAccountId && !!form.userId && !embyAccountOffline.value)

const hideWhitelistedDuplicates = ref(true)
const hideWhitelistedNamePath = ref(true)
const loadingWhitelist = ref(false)
const whitelistIds = ref(new Set())

const loadWhitelist = async () => {
  try {
    loadingWhitelist.value = true
    const res = await syncApi.getWhitelist()
    if (res.success) {
      const ids = new Set()
      for (const it of res.data || []) {
        if (it?.fileId) ids.add(String(it.fileId))
      }
      whitelistIds.value = ids
      ensureKeepSelection()
    }
  } finally {
    loadingWhitelist.value = false
  }
}

const pathBaseNameNoExt = (p) => {
  if (!p) return ''
  const s = String(p).replaceAll('\\', '/')
  const base = s.split('/').filter(Boolean).pop() || ''
  const idx = base.lastIndexOf('.')
  if (idx > 0) return base.slice(0, idx)
  return base
}

const loadSavedDuplicates = () => {
  try {
    const raw = localStorage.getItem(DUPLICATES_CACHE_KEY)
    if (!raw) return
    const saved = JSON.parse(raw)
    if (saved?.form) {
      form.embyAccountId = saved.form.embyAccountId ?? form.embyAccountId
      form.userId = saved.form.userId ?? form.userId
      form.libraryId = saved.form.libraryId ?? form.libraryId
      form.includeItemTypes = saved.form.includeItemTypes ?? form.includeItemTypes
      form.excludePathContains = saved.form.excludePathContains ?? form.excludePathContains
    }
    dupPage.value = typeof saved?.dupPage === 'number' ? saved.dupPage : dupPage.value
    dupPageSize.value = typeof saved?.dupPageSize === 'number' ? saved.dupPageSize : dupPageSize.value
    dupTotal.value = typeof saved?.dupTotal === 'number' ? saved.dupTotal : dupTotal.value
    duplicateGroups.value = Array.isArray(saved?.duplicateGroups) ? saved.duplicateGroups : duplicateGroups.value
    if (saved?.keepSelection && typeof saved.keepSelection === 'object') {
      for (const k of Object.keys(keepSelection)) delete keepSelection[k]
      for (const [k, v] of Object.entries(saved.keepSelection)) {
        keepSelection[k] = v
      }
    }
  } catch (e) {
    localStorage.removeItem(DUPLICATES_CACHE_KEY)
  }
}

const saveDuplicates = () => {
  try {
    const payload = {
      savedAt: Date.now(),
      form: {
        embyAccountId: form.embyAccountId,
        userId: form.userId,
        libraryId: form.libraryId,
        includeItemTypes: form.includeItemTypes,
        excludePathContains: form.excludePathContains
      },
      dupPage: dupPage.value,
      dupPageSize: dupPageSize.value,
      dupTotal: dupTotal.value,
      duplicateGroups: duplicateGroups.value,
      keepSelection: { ...keepSelection }
    }
    localStorage.setItem(DUPLICATES_CACHE_KEY, JSON.stringify(payload))
  } catch (e) {
  }
}

const clearSavedDuplicates = () => {
  localStorage.removeItem(DUPLICATES_CACHE_KEY)
  duplicateGroups.value = []
  dupTotal.value = 0
  for (const k of Object.keys(keepSelection)) delete keepSelection[k]
  ElMessage.success('已清空')
}

const loadAccounts = async () => {
  try {
    loadingAccounts.value = true
    const res = await embyAccountsApi.list({ enabled: true })
    if (res.success) {
      embyAccounts.value = res.data || []
      if (!form.embyAccountId && embyAccounts.value.length > 0) {
        form.embyAccountId = embyAccounts.value[0].id
      }
      if (form.embyAccountId) {
        await loadUsers()
      }
    }
  } finally {
    loadingAccounts.value = false
  }
}

const loadUsers = async () => {
  try {
    loadingUsers.value = true
    const res = await embyApi.listUsers({ embyAccountId: form.embyAccountId })
    if (res.success) {
      users.value = res.data || []
      if (!form.userId && users.value.length > 0) {
        form.userId = users.value[0].id
      }
      await loadLibraries()
    } else {
      ElMessage.error(res.message || '加载用户失败')
    }
  } finally {
    loadingUsers.value = false
  }
}

const loadLibraries = async () => {
  if (!canLoadLibraries.value) return
  try {
    loadingLibraries.value = true
    const res = await embyApi.listLibraries({ embyAccountId: form.embyAccountId, userId: form.userId })
    if (res.success) {
      libraries.value = res.data || []
      // 自动选中默认媒体库：优先 localStorage 保存的，其次选第一个
      if (!scrapeConditions.libraryId || !libraries.value.some(l => l.id === scrapeConditions.libraryId)) {
        const savedId = localStorage.getItem('emby-default-library-id')
        if (savedId && libraries.value.some(l => l.id === savedId)) {
          scrapeConditions.libraryId = savedId
        } else if (libraries.value.length > 0) {
          scrapeConditions.libraryId = libraries.value[0].id
        }
      }
    } else {
      ElMessage.error(res.message || '加载媒体库失败')
    }
  } finally {
    loadingLibraries.value = false
  }
}

const handleAccountChange = async () => {
  form.userId = ''
  form.libraryId = ''
  users.value = []
  libraries.value = []
  await loadUsers()
}

const dupPage = ref(1)
const dupPageSize = ref(20)
const dupTotal = ref(0)
const duplicateGroups = ref([])
const loadingDuplicates = ref(false)
const keepSelection = reactive({})
const expandedDuplicateGroups = reactive({})
const displayDuplicateGroups = computed(() => {
  const groups = duplicateGroups.value || []
  if (!hideWhitelistedDuplicates.value) return groups
  const ids = whitelistIds.value
  if (!ids || ids.size === 0) return groups
  const out = []
  for (const g of groups) {
    const items = (g?.items || []).filter(it => !ids.has(String(it?.id)))
    if (items.length <= 1) continue
    out.push({ ...g, items, count: items.length })
  }
  return out
})

const displayNamePathRows = computed(() => {
  const rows = namePathRows.value || []
  if (!hideWhitelistedNamePath.value) return rows
  const ids = whitelistIds.value
  if (!ids || ids.size === 0) return rows
  return rows.filter(r => !ids.has(String(r?.id)))
})

const ensureKeepSelection = () => {
  for (const g of displayDuplicateGroups.value || []) {
    const items = g?.items || []
    if (items.length === 0) continue
    const keep = keepSelection[g.name]
    if (!keep || !items.some(it => it?.id === keep)) {
      keepSelection[g.name] = items[0].id
    }
    if (expandedDuplicateGroups[g.name] === undefined) {
      expandedDuplicateGroups[g.name] = false
    }
  }
}

const toggleDuplicateGroup = (group) => {
  const key = group?.name
  if (!key) return
  expandedDuplicateGroups[key] = !expandedDuplicateGroups[key]
}
const scrapeDialogVisible = ref(false)
const scrapeTarget = ref(null)
const scrapeSearchTerm = ref('')
const scraping = ref(false)
const batchScrapeDialogVisible = ref(false)
const batchScrapeRows = ref([])
const batchScrapeSubmitting = ref(false)
const batchScrapeProgress = reactive({ done: 0, total: 0 })
const scrapeTasks = ref([])
const loadingScrapeTasks = ref(false)
const scrapeTaskPage = ref(1)
const scrapeTaskPageSize = ref(10)
const scrapeTaskTotal = ref(0)
const scrapeTaskStatusMap = reactive({})
let scrapePollTimer = null

const loadingUnscraped = ref(false)
const unscrapedItems = ref([])
const allFilteredUnscraped = ref([])
const unscrapedPage = ref(1)
const unscrapedPageSize = ref(20)
const unscrapedTotal = ref(0)
const selectedUnscrapedIds = ref([])
const scrapeLoading = ref(false)
const scrapeTaskIds = ref([])

const unscrapedProgress = ref(null)
let progressStompClient = null

const PROGRESS_WS_URL = computed(() => getWsBaseUrl())

const scrapeConditions = reactive({
  libraryId: '',
  selected: ['overview']
})

const selectAllUnscraped = ref(false)

const fieldLabel = (f) => {
  const map = { overview: '简介', poster: '海报', backdrop: '背景图', subtitle: '字幕', name_is_filename: '名称=文件名' }
  return map[f] || f
}

const statusType = (s) => {
  const map = { unscraped: 'info', queued: 'warning', running: '', success: 'success', failed: 'danger' }
  return map[s] || 'info'
}

const statusLabel = (s) => {
  const map = { unscraped: '未刮削', queued: '排队中', running: '刮削中', success: '成功', failed: '失败' }
  return map[s] || s
}

const formatLoading = () => '正在获取并过滤媒体...'

const onUnscrapedSelectionChange = (selection) => {
  selectedUnscrapedIds.value = selection.map(it => it.id)
}

const toggleSelectAllUnscraped = (val) => {
  if (val) {
    selectedUnscrapedIds.value = unscrapedItems.value.map(it => it.id)
  } else {
    selectedUnscrapedIds.value = []
  }
}

const queryUnscraped = async () => {
  if (!canSearch.value) return
  try {
    loadingUnscraped.value = true
    const res = await embyApi.startUnscrapedScan({
      embyAccountId: form.embyAccountId,
      userId: form.userId,
      libraryId: scrapeConditions.libraryId,
      conditions: scrapeConditions.selected
    })
    if (res.success && res.data?.taskId) {
      connectProgressWebSocket(res.data.taskId)
    } else {
      ElMessage.error(res.message || '启动扫描失败')
      loadingUnscraped.value = false
    }
  } catch (e) {
    ElMessage.error('启动扫描失败')
    loadingUnscraped.value = false
  }
}

const searchUnscraped = async () => {
  unscrapedPage.value = 1
  allFilteredUnscraped.value = []
  await queryUnscraped()
}

const connectProgressWebSocket = (taskId) => {
  if (progressStompClient) {
    progressStompClient.deactivate()
  }
  
  progressStompClient = new Client({
    brokerURL: PROGRESS_WS_URL.value,
    reconnectDelay: 5000
  })
  
  progressStompClient.onConnect = () => {
    progressStompClient.subscribe('/topic/emby-unscraped-progress', (msg) => {
      try {
        const data = JSON.parse(msg.body)
        if (data.taskId === taskId) {
          unscrapedProgress.value = data
          
          if (data.status === 'COMPLETED') {
            ElMessage.success(`扫描完成，发现 ${data.results?.length || 0} 个未刮削媒体`)
            loadUnscrapedItemsFromResults(data.results || [])
            disconnectProgressWebSocket()
          } else if (data.status === 'FAILED') {
            ElMessage.error('扫描失败')
            disconnectProgressWebSocket()
            loadingUnscraped.value = false
          }
        }
      } catch (e) {
        console.error('解析进度消息失败', e)
      }
    })
  }
  
  progressStompClient.activate()
}

const disconnectProgressWebSocket = () => {
  if (progressStompClient) {
    progressStompClient.deactivate()
    progressStompClient = null
  }
  unscrapedProgress.value = null
  loadingUnscraped.value = false
}

const loadUnscrapedItemsFromResults = (results) => {
  allFilteredUnscraped.value = results
  unscrapedTotal.value = results.length
  unscrapedPage.value = 1
  selectedUnscrapedIds.value = []
  updateUnscrapedPage()
  loadingUnscraped.value = false
}

const updateUnscrapedPage = () => {
  const start = (unscrapedPage.value - 1) * unscrapedPageSize.value
  const end = start + unscrapedPageSize.value
  unscrapedItems.value = allFilteredUnscraped.value.slice(start, end)
}

const onUnscrapedSizeChange = () => {
  updateUnscrapedPage()
}

const batchScrapeUnscraped = async () => {
  const items = unscrapedItems.value.filter(it => selectedUnscrapedIds.value.includes(it.id))
  if (items.length === 0) {
    ElMessage.warning('请先选择要刮削的媒体')
    return
  }
  try {
    scrapeLoading.value = true
    const res = await embyApi.batchScrape(
      form.embyAccountId,
      form.userId,
      { items: items.map(it => ({ itemId: it.id, searchTerm: it.searchTerm || it.name })) }
    )
    if (res.success) {
      scrapeTaskIds.value.push(...(res.data?.taskIds || []))
      ElMessage.success(res.data?.message || '已提交刮削任务')
      items.forEach(it => it.status = 'queued')
    } else {
      ElMessage.error(res.message || '提交失败')
    }
  } finally {
    scrapeLoading.value = false
  }
}

const loadUnscrapedTasks = () => {
  activeTab.value = 'scrapeTasks'
  loadScrapeTasks()
}

const loadScrapeTasks = async () => {
  if (!form.embyAccountId) return
  try {
    loadingScrapeTasks.value = true
    const res = await embyApi.listScrapeTasks({
      embyAccountId: form.embyAccountId,
      page: scrapeTaskPage.value - 1,
      size: scrapeTaskPageSize.value
    })
    if (res.success) {
      const d = res.data
      if (Array.isArray(d)) {
        scrapeTasks.value = d
        scrapeTaskTotal.value = d.length
      } else {
        scrapeTasks.value = d?.content || []
        scrapeTaskTotal.value = d?.totalElements ?? 0
      }
    }
  } finally {
    loadingScrapeTasks.value = false
  }
}

const onScrapeTaskPageChange = async () => {
  await loadScrapeTasks()
}

const onScrapeTaskSizeChange = async (s) => {
  scrapeTaskPageSize.value = s
  scrapeTaskPage.value = 1
  await loadScrapeTasks()
}

const scrapeStatusLabel = (s) => {
  if (s === 'QUEUED') return '排队中'
  if (s === 'RUNNING') return '执行中'
  if (s === 'SUCCESS') return '成功'
  if (s === 'FAILED') return '失败'
  return s || ''
}

const scrapeStatusType = (s) => {
  if (s === 'SUCCESS') return 'success'
  if (s === 'FAILED') return 'danger'
  if (s === 'RUNNING') return 'warning'
  return 'info'
}

const needPollScrape = () => (scrapeTasks.value || []).some(t => t?.status === 'QUEUED' || t?.status === 'RUNNING')

const stopScrapePolling = () => {
  if (scrapePollTimer) {
    clearInterval(scrapePollTimer)
    scrapePollTimer = null
  }
}

const pollScrapeTasks = async () => {
  if (!form.embyAccountId) return []
  try {
    const res = await embyApi.listScrapeTasks({
      embyAccountId: form.embyAccountId,
      page: 0,
      size: 50
    })
    if (!res?.success) return []
    const d = res.data
    const list = Array.isArray(d) ? d : (d?.content || [])
    if (scrapeTaskPage.value === 1) {
      scrapeTasks.value = list.slice(0, scrapeTaskPageSize.value)
      scrapeTaskTotal.value = Array.isArray(d) ? list.length : (d?.totalElements ?? 0)
    }
    return list
  } catch (e) {
    return []
  }
}

const startScrapePolling = () => {
  if (scrapePollTimer) return
  scrapePollTimer = setInterval(async () => {
    const tasks = await pollScrapeTasks()
    for (const t of tasks || []) {
      if (!t?.id) continue
      const prev = scrapeTaskStatusMap[t.id]
      if (prev && prev !== t.status && (t.status === 'SUCCESS' || t.status === 'FAILED')) {
        if (t.status === 'SUCCESS') {
          ElMessage.success(`刮削完成：${t.fileName || t.id}`)
          if (!loadingDuplicates.value && canSearch.value) {
            await searchDuplicates()
          }
        } else {
          ElMessage.error(`刮削失败：${t.fileName || t.id}`)
        }
      }
      scrapeTaskStatusMap[t.id] = t.status
    }
    const keepPolling = (tasks || []).some(t => t?.status === 'QUEUED' || t?.status === 'RUNNING')
    if (!keepPolling) {
      stopScrapePolling()
    }
  }, 3000)
}

const searchDuplicates = async () => {
  if (!canSearch.value) return
  try {
    loadingDuplicates.value = true
    const res = await embyApi.duplicates({
      embyAccountId: form.embyAccountId,
      userId: form.userId,
      libraryId: form.libraryId || null,
      includeItemTypes: form.includeItemTypes,
      excludePathContains: form.excludePathContains || null,
      page: dupPage.value - 1,
      size: dupPageSize.value
    })
    if (res.success && res.data) {
      duplicateGroups.value = res.data.content || []
      dupTotal.value = res.data.totalElements || 0
      for (const g of duplicateGroups.value) {
        if (!keepSelection[g.name] && g.items && g.items.length > 0) {
          keepSelection[g.name] = g.items[0].id
        }
      }
      ensureKeepSelection()
      saveDuplicates()
    } else {
      ElMessage.error(res.message || '查询失败')
    }
  } finally {
    loadingDuplicates.value = false
  }
}

const onDupSizeChange = async (s) => {
  dupPageSize.value = s
  dupPage.value = 1
  await searchDuplicates()
}

const openScrapeDialog = (item) => {
  scrapeTarget.value = item
  const fromPath = pathBaseNameNoExt(item?.path)
  scrapeSearchTerm.value = (fromPath || item?.name || '').trim()
  scraping.value = false
  scrapeDialogVisible.value = true
}

const canSubmitScrape = computed(() => {
  if (!scrapeTarget.value?.id) return false
  if (!scrapeSearchTerm.value) return false
  return scrapeSearchTerm.value.trim().length > 0
})

const submitScrape = () => {
  if (!scrapeTarget.value?.id) return
  if (!scrapeSearchTerm.value || !scrapeSearchTerm.value.trim()) return

  const itemId = scrapeTarget.value.id
  const itemName = scrapeTarget.value?.name || itemId
  const searchTerm = scrapeSearchTerm.value.trim()

  scrapeDialogVisible.value = false
  ElMessage.success(`已提交刮削：${itemName}`)

  scraping.value = true
  embyApi.scrape({
    embyAccountId: form.embyAccountId,
    userId: form.userId,
    itemId,
    searchTerm,
    operator: 'manual'
  }).then(async (res) => {
    if (!res?.success) {
      ElMessage.error(res?.message || '刮削提交失败')
      return
    }
    await loadScrapeTasks()
    startScrapePolling()
  }).catch(() => {
    ElMessage.error('刮削提交失败')
  }).finally(() => {
    scraping.value = false
  })
}

const openBatchScrape = (items) => {
  const rows = []
  const seen = new Set()
  for (const it of items || []) {
    const id = it?.id
    if (!id) continue
    const key = String(id)
    if (seen.has(key)) continue
    seen.add(key)
    const name = it?.name || key
    const path = it?.path || ''
    const term = (pathBaseNameNoExt(path) || name || '').trim()
    rows.push({
      id: key,
      name,
      path,
      searchTerm: term,
      submitStatus: '',
      submitMessage: ''
    })
  }
  batchScrapeRows.value = rows
  batchScrapeProgress.done = 0
  batchScrapeProgress.total = rows.length
  batchScrapeDialogVisible.value = true
}

const openBatchScrapeFromDuplicates = () => {
  const items = []
  for (const g of displayDuplicateGroups.value || []) {
    for (const it of g?.items || []) {
      items.push(it)
    }
  }
  openBatchScrape(items)
}

const openBatchScrapeFromNamePath = () => {
  openBatchScrape(displayNamePathRows.value || [])
}

const fillBatchTermsFromPath = () => {
  for (const r of batchScrapeRows.value || []) {
    const t = (pathBaseNameNoExt(r?.path) || r?.name || '').trim()
    r.searchTerm = t
  }
}

const clearBatchStatuses = () => {
  for (const r of batchScrapeRows.value || []) {
    r.submitStatus = ''
    r.submitMessage = ''
  }
  batchScrapeProgress.done = 0
  batchScrapeProgress.total = (batchScrapeRows.value || []).length
}

const submitBatchScrape = async () => {
  if (!form.embyAccountId || !form.userId) return
  const rows = batchScrapeRows.value || []
  if (rows.length === 0) return

  const validCount = rows.filter(r => r?.id && r?.searchTerm && String(r.searchTerm).trim()).length
  if (validCount === 0) {
    ElMessage.error('没有可提交的刮削项')
    return
  }

  try {
    await ElMessageBox.confirm(
      `确认提交 ${validCount} 个刮削任务？`,
      '批量提交',
      { type: 'warning' }
    )
  } catch (e) {
    return
  }

  batchScrapeSubmitting.value = true
  batchScrapeProgress.done = 0
  batchScrapeProgress.total = validCount

  for (const r of rows) {
    const itemId = r?.id
    const searchTerm = r?.searchTerm ? String(r.searchTerm).trim() : ''
    if (!itemId || !searchTerm) continue

    try {
      const res = await embyApi.scrape({
        embyAccountId: form.embyAccountId,
        userId: form.userId,
        itemId,
        searchTerm,
        operator: 'manual'
      })
      if (res?.success) {
        r.submitStatus = 'SUCCESS'
        r.submitMessage = res?.message || '已加入队列'
      } else {
        r.submitStatus = 'FAILED'
        r.submitMessage = res?.message || '提交失败'
      }
    } catch (e) {
      r.submitStatus = 'FAILED'
      r.submitMessage = '提交失败'
    } finally {
      batchScrapeProgress.done++
    }
  }

  batchScrapeSubmitting.value = false
  await loadScrapeTasks()
  if (needPollScrape()) {
    startScrapePolling()
  }
}

const deleteOthers = async (group) => {
  const keepId = keepSelection[group.name]
  const deleteIds = (group.items || []).map(it => it.id).filter(id => id && id !== keepId)
  if (deleteIds.length === 0) return

  await ElMessageBox.confirm(`确定删除 ${deleteIds.length} 个重复项目吗？`, '提示', { type: 'warning' })
  const res = await embyApi.deleteDuplicates({
    embyAccountId: form.embyAccountId,
    keepId,
    deleteIds,
    operator: 'manual'
  })
  if (res.success) {
    ElMessage.success(res.message || '已删除')
    await searchDuplicates()
  } else {
    ElMessage.error(res.message || '删除失败')
  }
}

const addItemToWhitelist = async (item, group) => {
  if (!item?.id) return
  try {
    await ElMessageBox.confirm(
      `确认将该条目加入白名单？\n${item.name || item.id}`,
      '加入白名单',
      { type: 'warning' }
    )
    const reason = `Emby重复项${group?.name ? (': ' + group.name) : ''}`
    const res = await duplicateApi.addToWhitelist(String(item.id), null, item.path || item.name || String(item.id), reason)
    if (res.success) {
      ElMessage.success('已加入白名单')
      await loadWhitelist()
    } else {
      ElMessage.error(res.message || '加入白名单失败')
    }
  } catch (e) {
    if (e !== 'cancel') {
      ElMessage.error('加入白名单失败')
    }
  }
}

const addGroupToWhitelist = async (group) => {
  const items = (group?.items || []).filter(it => it?.id)
  if (items.length === 0) return
  try {
    await ElMessageBox.confirm(
      `确认将该重复组的 ${items.length} 个条目全部加入白名单？\n${group?.name || ''}`,
      '整组加入白名单',
      { type: 'warning' }
    )
    let ok = 0
    let failed = 0
    for (const it of items) {
      try {
        const reason = `Emby重复组: ${group?.name || ''}`.trim()
        const r = await duplicateApi.addToWhitelist(String(it.id), null, it.path || it.name || String(it.id), reason)
        if (r?.success) ok++
        else failed++
      } catch (e) {
        failed++
      }
    }
    if (ok > 0) {
      ElMessage.success(`已加入白名单：${ok} 条${failed ? ('，失败 ' + failed + ' 条') : ''}`)
      await loadWhitelist()
    } else {
      ElMessage.error('加入白名单失败')
    }
  } catch (e) {
    if (e !== 'cancel') {
      ElMessage.error('加入白名单失败')
    }
  }
}

const formatSize = (bytes) => {
  if (bytes === 0 || bytes == null) return 'N/A'
  const k = 1024
  const sizes = ['B', 'KB', 'MB', 'GB', 'TB']
  const i = Math.floor(Math.log(bytes) / Math.log(k))
  return parseFloat((bytes / Math.pow(k, i)).toFixed(2)) + ' ' + sizes[i]
}

const formatTime = (time) => {
  if (!time) return '-'
  return dayjs(time).format('YYYY-MM-DD HH:mm:ss')
}

const onlyMismatch = ref(true)
const npPage = ref(1)
const npPageSize = ref(20)
const npTotal = ref(0)
const namePathRows = ref([])
const loadingNamePath = ref(false)

const searchNamePath = async () => {
  if (!canSearch.value) return
  try {
    loadingNamePath.value = true
    const res = await embyApi.namePathCheck({
      embyAccountId: form.embyAccountId,
      userId: form.userId,
      libraryId: form.libraryId || null,
      includeItemTypes: form.includeItemTypes,
      excludePathContains: form.excludePathContains || null,
      onlyMismatch: onlyMismatch.value ? true : null,
      page: npPage.value - 1,
      size: npPageSize.value
    })
    if (res.success && res.data) {
      namePathRows.value = res.data.content || []
      npTotal.value = res.data.totalElements || 0
    } else {
      ElMessage.error(res.message || '查询失败')
    }
  } finally {
    loadingNamePath.value = false
  }
}

const onNpSizeChange = async (s) => {
  npPageSize.value = s
  npPage.value = 1
  await searchNamePath()
}

const exportNamePath = async () => {
  if (!canSearch.value) return
  try {
    const res = await embyApi.exportNamePathCheck({
      embyAccountId: form.embyAccountId,
      userId: form.userId,
      libraryId: form.libraryId || null,
      includeItemTypes: form.includeItemTypes,
      excludePathContains: form.excludePathContains || null,
      onlyMismatch: onlyMismatch.value ? true : null
    })
    const blob = res.data instanceof Blob ? res.data : new Blob([res.data], { type: 'text/csv;charset=utf-8;' })
    const link = document.createElement('a')
    link.href = URL.createObjectURL(blob)
    link.download = `emby_name_path_check_${new Date().toISOString().slice(0, 10)}.csv`
    link.click()
    ElMessage.success('已导出')
  } catch (e) {
    ElMessage.error('导出失败')
  }
}

onMounted(async () => {
  loadSavedDuplicates()
  await loadAccounts()
  await loadWhitelist()
  await loadScrapeTasks()
  if (needPollScrape()) {
    startScrapePolling()
  }
})

onUnmounted(() => {
  stopScrapePolling()
  disconnectProgressWebSocket()
})

watch(
  () => scrapeDialogVisible.value,
  (v) => {
    if (!v) scraping.value = false
  }
)

watch(
  () => [form.embyAccountId, form.userId, form.libraryId, form.includeItemTypes, form.excludePathContains, dupPage.value, dupPageSize.value],
  () => saveDuplicates()
)

watch(
  keepSelection,
  () => saveDuplicates(),
  { deep: true }
)

watch(
  () => form.embyAccountId,
  async () => {
    for (const k of Object.keys(scrapeTaskStatusMap)) delete scrapeTaskStatusMap[k]
    scrapeTaskPage.value = 1
    await loadScrapeTasks()
    if (needPollScrape()) {
      startScrapePolling()
    } else {
      stopScrapePolling()
    }
  }
)

watch(
  () => scrapeConditions.libraryId,
  (newVal) => {
    if (newVal) {
      localStorage.setItem('emby-default-library-id', newVal)
    }
  }
)
</script>

<style lang="scss" scoped>
.emby-tools-page {
  .page-header {
    margin-bottom: var(--space-8);
    
    .display-hero {
      margin: 0 0 var(--space-2) 0;
    }
  }
}

.section-header-card {
  margin-bottom: var(--space-6);
  
  .header-title {
    display: flex;
    align-items: center;
    gap: var(--space-3);
    
    .icon-wrapper {
      width: 36px;
      height: 36px;
      background: rgba(0, 114, 245, 0.1);
      border-radius: var(--radius-md);
      display: flex;
      align-items: center;
      justify-content: center;
      color: var(--link-blue);
    }
  }
  
  .header-actions {
    display: flex;
    gap: var(--space-3);
  }
}

.section-card {
  overflow: hidden;
}

.pagination {
  margin-top: var(--space-5);
  display: flex;
  justify-content: flex-end;
}

.radio-label {
  font-weight: normal;
}

/* Data Card 相关样式 */
.data-card-group {
  display: flex;
  flex-direction: column;
  gap: var(--space-4);
}

.data-card {
  background: var(--pure-white);
  border: 1px solid var(--color-border-light);
  border-radius: var(--radius-md);
  overflow: hidden;
  transition: all var(--transition-fast);
  box-shadow: var(--shadow-card);
}

.data-card:hover {
  border-color: var(--color-border);
  box-shadow: var(--shadow-elevated);
}

.data-card__header {
  padding: var(--space-4) var(--space-5);
  background: var(--gray-50);
  border-bottom: 1px solid var(--color-border-light);
  display: flex;
  justify-content: space-between;
  align-items: center;
  cursor: pointer;
  transition: background var(--transition-fast);
}

.data-card__header:hover {
  background: var(--gray-100);
}

.data-card__header .header-main {
  display: flex;
  align-items: center;
  gap: var(--space-3);
  flex: 1;
  min-width: 0;
}

.data-card__header .expand-icon {
  width: 24px;
  height: 24px;
  display: flex;
  align-items: center;
  justify-content: center;
  color: var(--gray-500);
  transition: transform var(--transition-fast);
  flex-shrink: 0;
}

.data-card__header .expand-icon.expanded {
  transform: rotate(90deg);
}

.data-card__header .title {
  font-weight: 600;
  color: var(--gray-900);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.data-card__header .badge {
  flex-shrink: 0;
}

.data-card__header .header-actions {
  display: flex;
  gap: var(--space-2);
  flex-shrink: 0;
}

.data-card__body {
  padding: var(--space-4) var(--space-5);
}

.data-card__item {
  padding: var(--space-3) var(--space-4);
  border-radius: var(--radius-sm);
  display: flex;
  align-items: flex-start;
  gap: var(--space-3);
  transition: all var(--transition-fast);
  cursor: pointer;
}

.data-card__item:not(:last-child) {
  margin-bottom: var(--space-2);
}

.data-card__item:hover {
  background: var(--gray-50);
}

.data-card__item.selected {
  background: rgba(0, 114, 245, 0.08);
  border: 1px solid rgba(0, 114, 245, 0.2);
}

.data-card__item .item-radio {
  padding-top: 2px;
}

.data-card__item .item-content {
  flex: 1;
  min-width: 0;
}

.data-card__item .item-content .content-row {
  display: flex;
  align-items: center;
  gap: var(--space-2);
  margin-bottom: 4px;
}

.data-card__item .item-content .content-row:last-child {
  margin-bottom: 0;
}

.data-card__item .item-content .content-row.main .name {
  font-weight: 500;
  color: var(--gray-900);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.data-card__item .item-content .content-row.meta {
  font-size: 0.75rem;
  color: var(--gray-500);
}

.data-card__item .item-content .content-row.path {
  font-size: 0.8125rem;
  color: var(--gray-500);
  display: flex;
  align-items: center;
  gap: 6px;
}

.data-card__item .item-content .content-row.path .path-text {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.data-card__item .item-actions {
  display: flex;
  gap: var(--space-2);
  flex-shrink: 0;
  opacity: 0;
  transition: opacity var(--transition-fast);
}

.data-card__item:hover .item-actions {
  opacity: 1;
}

/* Tab Actions Bar 样式 */
.tab-actions-bar {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding: var(--space-4) 0;
  margin-bottom: var(--space-4);
  border-bottom: 1px solid var(--color-border-light);
  flex-wrap: wrap;
  gap: var(--space-3);
}

.tab-actions-bar .actions-left,
.tab-actions-bar .actions-right {
  display: flex;
  align-items: center;
  gap: var(--space-3);
}

/* Empty State Enhanced 样式 */
.empty-state-enhanced {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  padding: var(--space-12) var(--space-6);
  text-align: center;
}

.empty-state-enhanced .empty-icon {
  width: 80px;
  height: 80px;
  background: rgba(0, 114, 245, 0.1);
  border-radius: var(--radius-lg);
  display: flex;
  align-items: center;
  justify-content: center;
  margin-bottom: var(--space-5);
  color: var(--link-blue);
  font-size: 2rem;
}

.empty-state-enhanced .empty-title {
  font-size: 1.125rem;
  font-weight: 600;
  color: var(--gray-900);
  margin-bottom: var(--space-2);
}

.empty-state-enhanced .empty-description {
  font-size: 0.875rem;
  color: var(--gray-500);
  max-width: 300px;
  margin-bottom: var(--space-5);
}

/* Action Tabs 样式 */
.action-tabs :deep(.el-tabs__header) {
  margin-bottom: 0;
  padding: 0 var(--space-5);
  background: var(--gray-50);
  border-bottom: 1px solid var(--color-border-light);
}

.action-tabs :deep(.el-tabs__nav-wrap::after) {
  display: none;
}

.action-tabs :deep(.el-tabs__item) {
  padding: var(--space-4) var(--space-5);
  font-weight: 500;
}

.action-tabs :deep(.el-tabs__item.is-active) {
  font-weight: 600;
}

.action-tabs :deep(.el-tabs__active-bar) {
  height: 3px;
  border-radius: 3px 3px 0 0;
}

.action-tabs :deep(.el-tabs__content) {
  padding: var(--space-5);
}

.unscraped-progress-card {
  padding: var(--space-4);
  
  .progress-info {
    .progress-header {
      display: flex;
      justify-content: space-between;
      align-items: center;
      margin-bottom: var(--space-3);
    }
    .progress-stats {
      display: flex;
      gap: var(--space-6);
      margin-top: var(--space-2);
      font-size: 0.8125rem;
      color: var(--gray-500);
    }
  }
}

/* Modern Form Dialog 样式 */
.modern-form-dialog :deep(.el-dialog) {
  border-radius: var(--radius-lg);
  box-shadow: var(--shadow-elevated);
  border: none;
  overflow: hidden;
}

.modern-form-dialog :deep(.el-dialog__header) {
  padding: var(--space-5);
  background: var(--gray-50);
  border-bottom: 1px solid var(--color-border-light);
}

.modern-form-dialog :deep(.el-dialog__title) {
  font-size: 1.125rem;
  font-weight: 600;
  color: var(--gray-900);
}

.modern-form-dialog :deep(.el-dialog__body) {
  padding: 0;
  max-height: calc(90vh - 140px);
  overflow-y: auto;
}

.modern-form-dialog :deep(.el-dialog__footer) {
  padding: var(--space-4) var(--space-5);
  background: var(--gray-50);
  border-top: 1px solid var(--color-border-light);
  display: flex;
  justify-content: flex-end;
  gap: var(--space-3);
}

/* Form Section 样式 */
.form-section {
  padding: var(--space-5);
}

.form-section:not(:last-child) {
  border-bottom: 1px solid var(--color-border-light);
}

.form-section :deep(.el-form-item__label) {
  font-weight: 500;
  color: var(--gray-900);
  margin-bottom: 6px;
  line-height: 1.4;
}

.form-section :deep(.el-form-item) {
  margin-bottom: var(--space-5);
}

.form-section :deep(.el-form-item:last-child) {
  margin-bottom: 0;
}

@media (max-width: 768px) {
  .tab-actions-bar {
    flex-direction: column;
    align-items: flex-start;
    
    .actions-left,
    .actions-right {
      width: 100%;
      flex-wrap: wrap;
    }
  }
  
  .data-card__header {
    flex-direction: column;
    align-items: flex-start;
    gap: var(--space-2);
    
    .header-actions {
      width: 100%;
      justify-content: flex-end;
    }
  }
  
  .data-card__item {
    flex-direction: column;
    
    .item-actions {
      opacity: 1;
      width: 100%;
      justify-content: flex-end;
      margin-top: var(--space-2);
    }
  }
}
</style>
