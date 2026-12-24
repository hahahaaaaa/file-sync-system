<template>
  <div class="space-y-6">
    <!-- Page Header -->
    <div class="flex flex-col md:flex-row md:items-center md:justify-between gap-4">
      <div class="flex items-center gap-4">
        <div class="w-12 h-12 rounded-md bg-gray-900 text-white flex items-center justify-center shrink-0">
          <LucideIcon name="Trash2" :size="24" />
        </div>
        <div>
          <h1 class="text-2xl font-semibold tracking-heading text-gray-900">回收站</h1>
          <p class="text-sm text-gray-500 mt-1">共 {{ total }} 个文件</p>
        </div>
      </div>

      <div class="flex items-center gap-2 flex-wrap max-md:w-full md:justify-end">
        <!-- 账号选择器 -->
        <div class="w-40 max-md:w-full">
          <GSelect
            v-model="selectedAccountId"
            placeholder="选择账号"
            :options="accounts.map(acc => ({ label: (acc.name || acc.accountId) + (acc.active ? '（默认）' : ''), value: String(acc.accountId) }))"
            @change="handleSelectionChange([]); onAccountChange()"
          />
        </div>

        <GButton
          v-if="!isMobile"
          type="primary"
          icon="RotateCcw"
          :disabled="selected.length === 0"
          :loading="reverting"
          @click="handleRevert"
        >
          还原选中 ({{ selected.length }})
        </GButton>
        <GButton
          v-if="!isMobile"
          type="danger"
          icon="Trash"
          :disabled="selected.length === 0"
          :loading="deleting"
          @click="handleDeleteSelected"
        >
          删除选中
        </GButton>
        <GButton
          type="danger"
          icon="Trash2"
          :loading="deleting"
          @click="handleClearAll"
        >
          清空回收站
        </GButton>
        <GButton icon="RefreshCw" :loading="loading" @click="fetchList" />
      </div>
    </div>

    <!-- Table Card -->
    <div class="g-card overflow-hidden">
      <div v-if="!isMobile" class="relative min-h-[240px] overflow-x-auto">
        <table class="w-full border-collapse">
          <thead>
            <tr class="bg-gray-50 shadow-[0_1px_0_0_rgba(0,0,0,0.08)]">
              <th class="w-10 px-3 py-2.5">
                <GCheckbox
                  :model-value="items.length > 0 && items.every(r => selected.includes(r))"
                  :indeterminate="items.some(r => selected.includes(r)) && !items.every(r => selected.includes(r))"
                  @update:model-value="handleSelectionChange($event ? [...new Set([...selected, ...items])] : selected.filter(r => !items.includes(r)))"
                />
              </th>
              <th class="px-3 py-2.5 text-[11px] uppercase tracking-wider font-semibold text-gray-500 text-left whitespace-nowrap">名称</th>
              <th class="px-3 py-2.5 text-[11px] uppercase tracking-wider font-semibold text-gray-500 text-center whitespace-nowrap w-20">类型</th>
              <th class="px-3 py-2.5 text-[11px] uppercase tracking-wider font-semibold text-gray-500 text-right whitespace-nowrap w-[110px]">大小</th>
              <th class="px-3 py-2.5 text-[11px] uppercase tracking-wider font-semibold text-gray-500 text-left whitespace-nowrap">原目录</th>
              <th class="px-3 py-2.5 text-[11px] uppercase tracking-wider font-semibold text-gray-500 text-center whitespace-nowrap w-[170px]">删除时间</th>
              <th class="px-3 py-2.5 text-[11px] uppercase tracking-wider font-semibold text-gray-500 text-center whitespace-nowrap w-[170px]">操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-if="!items.length">
              <td colspan="7">
                <GEmpty description="暂无数据" />
              </td>
            </tr>
            <tr
              v-for="row in items"
              :key="row.id"
              class="hover:bg-gray-50 transition-colors shadow-[0_1px_0_0_rgba(0,0,0,0.08)]"
              :class="{ 'bg-gray-50': selected.includes(row) }"
            >
              <td class="w-10 px-3 py-2.5">
                <GCheckbox
                  :model-value="selected.includes(row)"
                  @update:model-value="handleSelectionChange($event ? [...selected, row] : selected.filter(r => r !== row))"
                />
              </td>
              <td class="px-3 py-2.5">
                <div class="flex items-center gap-2 min-w-0">
                  <div
                    class="w-7 h-7 rounded-sm flex items-center justify-center shrink-0"
                    :class="row.type === '2' ? 'bg-info-light text-link' : 'bg-gray-100 text-gray-500'"
                  >
                    <LucideIcon :name="row.type === '2' ? 'Folder' : 'FileText'" :size="16" />
                  </div>
                  <span class="truncate text-sm font-medium text-gray-900" :title="row.file_name">{{ row.file_name }}</span>
                  <GTag v-if="row.status === '-1'" type="warning">还原中</GTag>
                </div>
              </td>
              <td class="px-3 py-2.5 text-center">
                <GTag :type="row.type === '2' ? 'blue' : 'info'">
                  {{ row.type === '2' ? '目录' : '文件' }}
                </GTag>
              </td>
              <td class="px-3 py-2.5 text-right">
                <span class="text-[13px] text-gray-500 tabular-nums">{{ formatSize(row.file_size) }}</span>
              </td>
              <td class="px-3 py-2.5">
                <span class="block max-w-[200px] truncate text-[13px] text-gray-500" :title="row.parent_name">{{ row.parent_name || '—' }}</span>
              </td>
              <td class="px-3 py-2.5 text-center">
                <span class="text-[13px] text-gray-500">{{ formatDate(row.dtime) }}</span>
              </td>
              <td class="px-3 py-2.5">
                <div class="flex items-center justify-center gap-1">
                  <GButton
                    type="primary"
                    size="small"
                    icon="RotateCcw"
                    :disabled="row.status === '-1'"
                    @click="handleRevertOne(row)"
                  >还原</GButton>
                  <GButton
                    type="danger"
                    size="small"
                    icon="Trash"
                    @click="handleDeleteOne(row)"
                  >删除</GButton>
                </div>
              </td>
            </tr>
          </tbody>
        </table>

        <!-- Loading Overlay -->
        <div v-if="loading" class="absolute inset-0 z-10 flex items-center justify-center bg-white/70">
          <GSpin text="加载中..." />
        </div>
      </div>

      <!-- 移动端卡片列表：一条记录一屏读完，不横拖 -->
      <div v-else class="flex flex-col gap-3 p-3">
        <div v-if="loading" class="flex justify-center py-12"><GSpin text="加载中..." /></div>
        <template v-else-if="items.length">
          <div
            v-for="row in items"
            :key="row.id"
            class="rounded-md shadow-border-light bg-white p-3 min-w-0"
            :class="{ 'ring-1 ring-link': selected.includes(row) }"
          >
            <div class="flex min-h-11 items-center gap-2 -ml-2 -mt-2 mb-1">
              <GCheckbox
                :model-value="selected.includes(row)"
                aria-label="选择文件"
                @update:model-value="handleSelectionChange($event ? [...selected, row] : selected.filter(r => r !== row))"
              />
              <span class="min-w-0 break-words text-base font-semibold text-gray-900 tracking-tight16">{{ row.file_name }}</span>
              <GTag v-if="row.status === '-1'" type="warning" class="shrink-0">还原中</GTag>
            </div>
            <div class="text-sm text-gray-600 flex items-start justify-between gap-2">
              <span class="text-gray-400 shrink-0">类型</span>
              <span class="min-w-0 break-words text-right">{{ row.type === '2' ? '目录' : '文件' }}</span>
            </div>
            <div class="text-sm text-gray-600 flex items-start justify-between gap-2">
              <span class="text-gray-400 shrink-0">大小</span>
              <span class="min-w-0 break-words text-right tabular-nums">{{ formatSize(row.file_size) }}</span>
            </div>
            <div class="text-sm text-gray-600 flex items-start justify-between gap-2">
              <span class="text-gray-400 shrink-0">原目录</span>
              <span class="min-w-0 break-words text-right">{{ row.parent_name || '—' }}</span>
            </div>
            <div class="text-sm text-gray-600 flex items-start justify-between gap-2">
              <span class="text-gray-400 shrink-0">删除时间</span>
              <span class="min-w-0 break-words text-right">{{ formatDate(row.dtime) }}</span>
            </div>
            <div class="mt-2 flex flex-wrap items-center gap-2 pt-2 shadow-[0_-1px_0_0_rgba(0,0,0,0.08)]">
              <GButton type="primary" size="small" icon="RotateCcw" class="max-md:h-11 max-md:flex-1" :disabled="row.status === '-1'" @click="handleRevertOne(row)">还原</GButton>
              <GButton type="danger" size="small" icon="Trash" class="max-md:h-11 max-md:flex-1" @click="handleDeleteOne(row)">删除</GButton>
            </div>
          </div>
        </template>
        <GEmpty v-else description="暂无数据" />
      </div>

      <!-- 分页 -->
      <div class="flex items-center justify-end gap-3 px-5 py-4 shadow-[0_-1px_0_0_rgba(0,0,0,0.08)] max-md:flex-wrap max-md:justify-between max-md:p-3">
        <div class="w-28">
          <GSelect
            v-model="pageSize"
            size="small"
            :options="[
              { label: '20 条/页', value: 20 },
              { label: '30 条/页', value: 30 },
              { label: '50 条/页', value: 50 },
              { label: '100 条/页', value: 100 }
            ]"
            @change="handleSelectionChange([]); fetchList()"
          />
        </div>
        <GPagination
          v-model="currentPage"
          v-model:page-size="pageSize"
          :total="total"
          layout="total, prev, pager, next"
          @change="handleSelectionChange([]); fetchList()"
        />
      </div>
    </div>

    <!-- 移动端批量动作条：复用页面现有 handler，不写第二份删除逻辑 -->
    <GSelectionBar
      v-model="selected"
      :count-label="`已选 ${selected.length} 项`"
      :primary="{ label: `还原选中 (${selected.length})`, command: 'revert', disabled: reverting }"
      :secondary="{ label: '删除选中', command: 'delete', danger: true, disabled: deleting }"
      @command="onSelectionCommand"
      @cancel="handleSelectionChange([])"
    />
  </div>
</template>

<script setup>
import { ref, computed, onMounted } from 'vue'
import { toast } from '@/utils/toast'
import { confirmDialog } from '@/utils/confirm'
import { GButton, GCheckbox, GEmpty, GPagination, GSelect, GSpin, GTag } from '@/components/ui'
import GSelectionBar from '@/components/ui/GSelectionBar.vue'
import { useIsMobile } from '@/composables/useIsMobile'
import LucideIcon from '@/components/LucideIcon'
import { recycleBinApi } from '@/api/recycleBin'
import { authApi } from '@/api/auth'
import { usePageRefresh } from '@/composables/usePageRefresh'

const isMobile = useIsMobile()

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
    toast.warning('加载账号列表失败')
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
      toast.error(res.message || '获取回收站列表失败')
    }
  } catch (e) {
    toast.error('获取回收站列表失败')
  } finally {
    loading.value = false
  }
}

const handleSelectionChange = (rows) => {
  selected.value = rows
}

// GSelectionBar 命令复用页面已有 handler：动作条与按钮只有一套删除/还原逻辑。
const onSelectionCommand = (command) => {
  if (command === 'revert') handleRevert()
  else if (command === 'delete') handleDeleteSelected()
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
      toast.success('还原成功')
      fetchList()
    } else {
      toast.error(res.message || '还原失败')
    }
  } catch (e) {
    toast.error('还原失败')
  } finally {
    reverting.value = false
  }
}

const handleDeleteOne = (row) => {
  confirmDialog(`确定永久删除「${row.file_name}」？此操作不可撤销。`, '删除确认', {
    confirmButtonText: '删除',
    cancelButtonText: '取消',
    type: 'warning',
  }).then(() => doDelete([row.id], { [row.id]: row.file_name }, { [row.id]: row.parent_name || '' }))
    .catch(() => {})
}

const handleDeleteSelected = () => {
  if (!selected.value.length) return
  const fileNames = {}
  const filePaths = {}
  selected.value.forEach(r => { fileNames[r.id] = r.file_name; filePaths[r.id] = r.parent_name || '' })
  confirmDialog(`确定永久删除选中的 ${selected.value.length} 个文件？此操作不可撤销。`, '批量删除确认', {
    confirmButtonText: '删除',
    cancelButtonText: '取消',
    type: 'warning',
  }).then(() => doDelete(selected.value.map(r => r.id), fileNames, filePaths))
    .catch(() => {})
}

const handleClearAll = () => {
  confirmDialog('确定清空回收站？所有文件将被永久删除，此操作不可撤销。', '清空回收站', {
    confirmButtonText: '清空',
    cancelButtonText: '取消',
    type: 'warning',
  }).then(() => doDelete([], {}, {}))
    .catch(() => {})
}

const doDelete = async (tids, fileNames, filePaths) => {
  deleting.value = true
  try {
    const res = await recycleBinApi.delete(tids, selectedAccountId.value || null, fileNames, filePaths)
    if (res.success) {
      toast.success(tids.length === 0 ? '回收站已清空' : '删除成功')
      fetchList()
    } else {
      toast.error(res.message || '删除失败')
    }
  } catch (e) {
    toast.error('删除失败')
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

// 顶栏刷新：账户 + 回收站列表
usePageRefresh(async () => {
  await loadAccounts()
  await fetchList()
})

onMounted(async () => {
  await loadAccounts()
  await fetchList()
})
</script>
