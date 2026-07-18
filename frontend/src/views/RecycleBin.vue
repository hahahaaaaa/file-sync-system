<template>
  <div class="page-container recycle-bin">
    <!-- Page Header with Hero Style -->
    <div class="page-header">
      <div class="header-title">
        <div class="title-icon">
          <LucideIcon name="Trash2" size="24" />
        </div>
        <div class="header-text">
          <h1 class="display-hero">回收站</h1>
          <span class="body-small">共 {{ total }} 个文件</span>
        </div>
      </div>

      <div class="header-actions">
        <!-- 账号选择器 -->
        <el-select
          v-model="selectedAccountId"
          placeholder="选择账号"
          size="default"
          @change="onAccountChange"
          :loading="loadingAccounts"
          class="account-selector"
        >
          <template #prefix>
            <LucideIcon name="User" size="16" />
          </template>
          <el-option
            v-for="acc in accounts"
            :key="acc.accountId"
            :label="acc.name || acc.accountId"
            :value="String(acc.accountId)"
          >
            <div style="display:flex;align-items:center;justify-content:space-between;gap:8px">
              <span>{{ acc.name || acc.accountId }}</span>
              <el-tag v-if="acc.active" size="small" type="success" effect="light">默认</el-tag>
            </div>
          </el-option>
        </el-select>

        <el-button
          type="primary"
          :disabled="selected.length === 0"
          @click="handleRevert"
          :loading="reverting"
        >
          <LucideIcon name="RotateCcw" size="15" style="margin-right:4px" />
          还原选中 ({{ selected.length }})
        </el-button>
        <el-button
          class="btn-danger-light"
          :disabled="selected.length === 0"
          @click="handleDeleteSelected"
          :loading="deleting"
        >
          <LucideIcon name="Trash" size="15" style="margin-right:4px" />
          删除选中
        </el-button>
        <el-button
          class="btn-danger-light"
          :loading="deleting"
          @click="handleClearAll"
        >
          <LucideIcon name="Trash2" size="15" style="margin-right:4px" />
          清空回收站
        </el-button>
        <el-button circle @click="fetchList" :loading="loading">
          <LucideIcon name="RefreshCw" size="16" />
        </el-button>
      </div>
    </div>

    <!-- Table Card -->
    <div class="vercel-card table-card">
      <el-table
        v-loading="loading"
        :data="items"
        @selection-change="handleSelectionChange"
        style="width: 100%"
      >
        <el-table-column type="selection" width="48" />

        <el-table-column label="名称" min-width="220">
          <template #default="{ row }">
            <div class="file-name-cell">
              <div class="file-icon" :class="row.type === '2' ? 'folder' : 'file'">
                <LucideIcon :name="row.type === '2' ? 'Folder' : 'FileText'" size="16" />
              </div>
              <span class="name-text" :title="row.file_name">{{ row.file_name }}</span>
              <el-tag v-if="row.status === '-1'" size="small" type="warning" style="margin-left:6px">还原中</el-tag>
            </div>
          </template>
        </el-table-column>

        <el-table-column label="类型" width="80" align="center">
          <template #default="{ row }">
            <el-tag size="small" :type="row.type === '2' ? 'primary' : 'info'">
              {{ row.type === '2' ? '目录' : '文件' }}
            </el-tag>
          </template>
        </el-table-column>

        <el-table-column label="大小" width="110" align="right">
          <template #default="{ row }">
            <span class="size-text">{{ formatSize(row.file_size) }}</span>
          </template>
        </el-table-column>

        <el-table-column label="原目录" min-width="160">
          <template #default="{ row }">
            <span class="path-text" :title="row.parent_name">{{ row.parent_name || '—' }}</span>
          </template>
        </el-table-column>

        <el-table-column label="删除时间" width="160" align="center">
          <template #default="{ row }">
            <span class="date-text">{{ formatDate(row.dtime) }}</span>
          </template>
        </el-table-column>

        <el-table-column label="操作" width="150" align="center" fixed="right">
          <template #default="{ row }">
            <div class="action-btns">
              <el-button
                type="primary"
                size="small"
                @click="handleRevertOne(row)"
                :disabled="row.status === '-1'"
              >
                <LucideIcon name="RotateCcw" size="13" style="margin-right:3px" />还原
              </el-button>
              <el-button
                class="btn-danger-light"
                size="small"
                @click="handleDeleteOne(row)"
              >
                <LucideIcon name="Trash" size="13" style="margin-right:3px" />删除
              </el-button>
            </div>
          </template>
        </el-table-column>
      </el-table>

      <!-- 分页 -->
      <div class="pagination-bar">
        <el-pagination
          v-model:current-page="currentPage"
          v-model:page-size="pageSize"
          :page-sizes="[20, 30, 50, 100]"
          :total="total"
          layout="total, sizes, prev, pager, next"
          @size-change="fetchList"
          @current-change="fetchList"
        />
      </div>
    </div>
  </div>
</template>

<script setup>
import { ref, computed, onMounted } from 'vue'
import { ElMessageBox, ElMessage } from 'element-plus'
import LucideIcon from '@/components/LucideIcon'
import { recycleBinApi } from '@/api/recycleBin'
import { authApi } from '@/api/auth'

const loading = ref(false)
const reverting = ref(false)
const deleting = ref(false)
const loadingAccounts = ref(false)

const items = ref([])
const total = ref(0)
const currentPage = ref(1)
const pageSize = ref(30)
const selected = ref([])

const accounts = ref([])
const selectedAccountId = ref('')

const offset = computed(() => (currentPage.value - 1) * pageSize.value)

const loadAccounts = async () => {
  loadingAccounts.value = true
  try {
    const res = await authApi.getAccounts('CLOUD115')
    if (res.success && Array.isArray(res.data) && res.data.length > 0) {
      accounts.value = res.data
      const defaultAcc = res.data.find(a => a.active) || res.data[0]
      selectedAccountId.value = String(defaultAcc.accountId)
    }
  } catch (e) {
    ElMessage.warning('加载账号列表失败')
  } finally {
    loadingAccounts.value = false
  }
}

const onAccountChange = () => {
  currentPage.value = 1
  fetchList()
}

const fetchList = async () => {
  loading.value = true
  try {
    const params = { limit: pageSize.value, offset: offset.value }
    if (selectedAccountId.value) params.accountId = selectedAccountId.value
    const res = await recycleBinApi.list(params)
    if (res.success) {
      items.value = res.data.items || []
      total.value = Number(res.data.total) || 0
    } else {
      ElMessage.error(res.message || '获取回收站列表失败')
    }
  } catch (e) {
    ElMessage.error('获取回收站列表失败')
  } finally {
    loading.value = false
  }
}

const handleSelectionChange = (rows) => {
  selected.value = rows
}

const handleRevertOne = (row) => {
  doRevert([row.id], { [row.id]: row.file_name }, { [row.id]: row.parent_name || '' })
}

const handleRevert = () => {
  if (!selected.value.length) return
  const fileNames = {}
  const filePaths = {}
  selected.value.forEach(r => { fileNames[r.id] = r.file_name; filePaths[r.id] = r.parent_name || '' })
  doRevert(selected.value.map(r => r.id), fileNames, filePaths)
}

const doRevert = async (tids, fileNames, filePaths) => {
  reverting.value = true
  try {
    const res = await recycleBinApi.revert(tids, selectedAccountId.value || null, fileNames, filePaths)
    if (res.success) {
      ElMessage.success('还原成功')
      fetchList()
    } else {
      ElMessage.error(res.message || '还原失败')
    }
  } catch (e) {
    ElMessage.error('还原失败')
  } finally {
    reverting.value = false
  }
}

const handleDeleteOne = (row) => {
  ElMessageBox.confirm(`确定永久删除「${row.file_name}」？此操作不可撤销。`, '删除确认', {
    confirmButtonText: '删除',
    cancelButtonText: '取消',
    type: 'warning',
    confirmButtonClass: 'el-button--danger',
  }).then(() => doDelete([row.id], { [row.id]: row.file_name }, { [row.id]: row.parent_name || '' }))
    .catch(() => {})
}

const handleDeleteSelected = () => {
  if (!selected.value.length) return
  const fileNames = {}
  const filePaths = {}
  selected.value.forEach(r => { fileNames[r.id] = r.file_name; filePaths[r.id] = r.parent_name || '' })
  ElMessageBox.confirm(`确定永久删除选中的 ${selected.value.length} 个文件？此操作不可撤销。`, '批量删除确认', {
    confirmButtonText: '删除',
    cancelButtonText: '取消',
    type: 'warning',
    confirmButtonClass: 'el-button--danger',
  }).then(() => doDelete(selected.value.map(r => r.id), fileNames, filePaths))
    .catch(() => {})
}

const handleClearAll = () => {
  ElMessageBox.confirm('确定清空回收站？所有文件将被永久删除，此操作不可撤销。', '清空回收站', {
    confirmButtonText: '清空',
    cancelButtonText: '取消',
    type: 'error',
    confirmButtonClass: 'el-button--danger',
  }).then(() => doDelete([], {}, {}))
    .catch(() => {})
}

const doDelete = async (tids, fileNames, filePaths) => {
  deleting.value = true
  try {
    const res = await recycleBinApi.delete(tids, selectedAccountId.value || null, fileNames, filePaths)
    if (res.success) {
      ElMessage.success(tids.length === 0 ? '回收站已清空' : '删除成功')
      fetchList()
    } else {
      ElMessage.error(res.message || '删除失败')
    }
  } catch (e) {
    ElMessage.error('删除失败')
  } finally {
    deleting.value = false
  }
}

const formatSize = (size) => {
  const n = Number(size)
  if (!n || isNaN(n)) return '—'
  if (n < 1024) return n + ' B'
  if (n < 1024 * 1024) return (n / 1024).toFixed(1) + ' KB'
  if (n < 1024 * 1024 * 1024) return (n / 1024 / 1024).toFixed(1) + ' MB'
  return (n / 1024 / 1024 / 1024).toFixed(2) + ' GB'
}

const formatDate = (dtime) => {
  if (!dtime) return '—'
  const n = Number(dtime)
  if (!isNaN(n) && n > 0) {
    return new Date(n * 1000).toLocaleString('zh-CN', { hour12: false })
  }
  return dtime
}

onMounted(async () => {
  await loadAccounts()
  await fetchList()
})
</script>

<style lang="scss" scoped>
.recycle-bin {
  .page-header {
    display: flex;
    align-items: center;
    justify-content: space-between;
    flex-wrap: wrap;
    gap: var(--space-4);
    margin-bottom: var(--space-8);

    .header-title {
      display: flex;
      align-items: center;
      gap: var(--space-4);

      .title-icon {
        width: 48px;
        height: 48px;
        border-radius: var(--radius-md);
        background: linear-gradient(135deg, #ef4444, #f97316);
        display: flex;
        align-items: center;
        justify-content: center;
        color: var(--pure-white);
        flex-shrink: 0;
        box-shadow: 0 4px 12px rgba(239, 68, 68, 0.3);
      }

      .header-text {
        .display-hero {
          margin: 0 0 var(--space-1) 0;
          font-size: 2rem;
        }
      }
    }

    .header-actions {
      display: flex;
      align-items: center;
      gap: var(--space-2);
      flex-wrap: wrap;

      .account-selector {
        width: 160px;
      }
    }
  }
}

.table-card {
  overflow: hidden;
  
  :deep(.el-card__body) {
    padding: 0;
  }
}

.file-name-cell {
  display: flex;
  align-items: center;
  gap: var(--space-2);
  min-width: 0;

  .file-icon {
    width: 28px;
    height: 28px;
    border-radius: var(--radius-sm);
    display: flex;
    align-items: center;
    justify-content: center;
    flex-shrink: 0;

    &.folder {
      background: rgba(59, 130, 246, 0.1);
      color: #3b82f6;
    }

    &.file {
      background: rgba(107, 114, 128, 0.1);
      color: #6b7280;
    }
  }

  .name-text {
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
    font-size: 0.875rem;
    font-weight: 500;
    color: var(--gray-900);
  }
}

.size-text {
  font-size: 0.8125rem;
  color: var(--gray-500);
  font-variant-numeric: tabular-nums;
}

.path-text {
  font-size: 0.8125rem;
  color: var(--gray-500);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  display: block;
  max-width: 200px;
}

.date-text {
  font-size: 0.8125rem;
  color: var(--gray-500);
}

.pagination-bar {
  padding: var(--space-4) var(--space-5);
  border-top: 1px solid var(--color-border-light);
  display: flex;
  justify-content: flex-end;
}

// Light danger button style (white bg, red text, red bg on hover)
.btn-danger-light {
  background: var(--pure-white);
  border: 1px solid var(--color-error);
  color: var(--color-error);
  
  &:hover {
    background: var(--color-error);
    border-color: var(--color-error);
    color: var(--pure-white);
  }
  
  &:disabled {
    background: var(--gray-100);
    border-color: var(--gray-300);
    color: var(--gray-400);
  }
}

.action-btns {
  display: flex;
  justify-content: center;
  align-items: center;
  gap: 4px;
}

.btn-small {
  padding: 4px 10px;
  font-size: 0.75rem;
}

@media (max-width: 768px) {
  .recycle-bin {
    .page-header {
      flex-direction: column;
      align-items: flex-start;

      .header-actions {
        width: 100%;
        justify-content: flex-end;
      }
    }
  }
}
</style>
