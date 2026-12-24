<template>
  <GDialog
    v-model="dialogVisible"
    title="重命名历史回滚"
    width="760px"
    @close="handleClose"
  >
    <div class="mb-3 flex items-center justify-between max-md:flex-col max-md:items-start max-md:gap-2">
      <span class="text-sm text-gray-500">请勾选需要回滚的操作记录（支持跨批次）</span>
      <GButton
        type="primary"
        size="small"
        :disabled="!selectedRows.length"
        @click="handleBatchRollback"
      >
        批量回滚选中 ({{ selectedRows.length }})
      </GButton>
    </div>
    <div class="relative rounded-md shadow-border-light overflow-hidden">
      <div class="max-h-[400px] overflow-auto max-[768px]:max-h-[45dvh]">
        <table class="w-full min-w-[430px] border-collapse">
          <thead class="sticky top-0 z-10">
            <tr class="bg-gray-50 shadow-[0_1px_0_0_rgba(0,0,0,0.08)]">
              <th class="w-[50px] px-3 py-2.5 text-center">
                <GCheckbox
                  :model-value="allSelectableSelected"
                  :indeterminate="someSelectableSelected"
                  @update:model-value="toggleSelectAll"
                />
              </th>
              <th class="w-[160px] px-3 py-2.5 text-[11px] uppercase tracking-wider font-semibold text-gray-500 text-center whitespace-nowrap">操作时间</th>
              <th class="w-[100px] px-3 py-2.5 text-[11px] uppercase tracking-wider font-semibold text-gray-500 text-center whitespace-nowrap">文件数量</th>
              <th class="px-3 py-2.5 text-[11px] uppercase tracking-wider font-semibold text-gray-500 text-left whitespace-nowrap">详情 (前3项)</th>
              <th class="w-[120px] px-3 py-2.5 text-[11px] uppercase tracking-wider font-semibold text-gray-500 text-center whitespace-nowrap">操作</th>
            </tr>
          </thead>
          <tbody class="divide-y divide-gray-100">
            <tr
              v-for="(row, index) in historyGroups"
              :key="index"
              class="hover:bg-gray-50 transition-colors"
            >
              <td class="px-3 py-2.5 text-center">
                <GCheckbox
                  :model-value="isRowSelected(row)"
                  :disabled="row.rolledBack"
                  @update:model-value="toggleRow(row, $event)"
                />
              </td>
              <td class="px-3 py-2.5 text-sm text-gray-600 text-center whitespace-nowrap">{{ formatTime(row.time) }}</td>
              <td class="px-3 py-2.5 text-sm text-gray-600 text-center">{{ row.count }}</td>
              <td class="px-3 py-2.5 text-sm text-gray-600">
                <div v-for="item in row.items.slice(0, 3)" :key="item.id" class="text-xs truncate leading-normal">
                  <span class="text-link">{{ item.fileName }}</span>
                  <span class="text-gray-400 mx-1">←</span>
                  <span class="text-danger-text">{{ parseOldName(item) }}</span>
                </div>
                <div v-if="row.items.length > 3" class="text-xs text-gray-500 mt-1">...等共{{ row.count }}个文件</div>
              </td>
              <td class="px-3 py-2.5 text-center">
                <GTag v-if="row.rolledBack" type="success">已回滚</GTag>
                <GButton v-else type="danger" size="small" @click="handleRollback(row)">回滚</GButton>
              </td>
            </tr>
            <tr v-if="!loading && historyGroups.length === 0">
              <td colspan="5">
                <GEmpty description="暂无历史记录" />
              </td>
            </tr>
          </tbody>
        </table>
      </div>
      <div v-if="loading" class="absolute inset-0 z-20 flex items-center justify-center bg-white/70">
        <GSpin text="加载中..." />
      </div>
    </div>
  </GDialog>
</template>

<script setup>
import { ref, computed, watch } from 'vue'
import { toast } from '@/utils/toast'
import { confirmDialog } from '@/utils/confirm'
import { GButton, GCheckbox, GDialog, GEmpty, GSpin, GTag } from '@/components/ui'
import dayjs from 'dayjs'
import { fileApi } from '@/api/files'
import { isDesktopClient } from '@/utils/desktopRuntime'

const props = defineProps({
  modelValue: {
    type: Boolean,
    default: false
  },
  mode: {
    type: String,
    required: true
  }
})

const emit = defineEmits(['update:modelValue', 'confirm', 'close'])

const dialogVisible = ref(false)
const historyGroups = ref([])
const loading = ref(false)
const selectedRows = ref([])

watch(() => props.modelValue, (val) => {
  dialogVisible.value = val
  if (val) {
    loadHistory()
  }
})

watch(dialogVisible, (val) => {
  emit('update:modelValue', val)
})

const formatTime = (t) => dayjs(t).format('MM-DD HH:mm:ss')

const parseOldName = (item) => {
  if (item.errorMessage) {
    const oldNameMatch = item.errorMessage.match(/oldName=(.+)/)
    const oldPathMatch = item.errorMessage.match(/oldPath=(.+)/)
    const m = oldNameMatch || oldPathMatch
    if (m) {
      const p = m[1]
      return p.includes('/') || p.includes('\\') ? p.split(/[/\\]/).pop() : p
    }
  }
  return '???'
}

const handleSelectionChange = (val) => {
  selectedRows.value = val
}

// 手写表格勾选逻辑（已回滚的行不可勾选，对齐原 el-table selectable）
const isRowSelected = (row) => selectedRows.value.includes(row)

const selectableRows = computed(() => historyGroups.value.filter(g => !g.rolledBack))

const allSelectableSelected = computed(() =>
  selectableRows.value.length > 0 && selectableRows.value.every(g => selectedRows.value.includes(g))
)

const someSelectableSelected = computed(() =>
  !allSelectableSelected.value && selectableRows.value.some(g => selectedRows.value.includes(g))
)

const toggleSelectAll = () => {
  if (allSelectableSelected.value) {
    handleSelectionChange([])
  } else {
    handleSelectionChange([...selectableRows.value])
  }
}

const toggleRow = (row, checked) => {
  if (row.rolledBack) return
  const next = [...selectedRows.value]
  const idx = next.indexOf(row)
  if (checked && idx === -1) next.push(row)
  else if (!checked && idx !== -1) next.splice(idx, 1)
  handleSelectionChange(next)
}

const loadHistory = async () => {
  loading.value = true
  historyGroups.value = []
  selectedRows.value = []

  try {
    let raw = []
    if (isDesktopClient() && props.mode === 'local') {
      const res = await fileApi.local.listHistory()
      raw = (res.data || []).filter(h => h.operationType === 'RENAME' && h.status === 'SUCCESS')
    } else {
      const { historyApi } = await import('@/api/history')
      const res = await historyApi.getUnifiedHistory('FILEMGMT', null, 'RENAME', 'SUCCESS', 0, 100)
      raw = (res.data?.content || []).filter(h => {
        if (props.mode === 'cloud') return !!h.cloudPath
        return !!h.localPath
      })
    }

    if (raw.length) {
      const rolledBackNames = new Set(
        raw
          .filter(h => typeof h.errorMessage === 'string' && h.errorMessage.startsWith('Rollback from '))
          .map(h => h.errorMessage.replace('Rollback from ', '').trim())
      )
      const filtered = raw.filter(h => {
        if (typeof h.errorMessage === 'string' && h.errorMessage.startsWith('Rollback from ')) return false
        if (rolledBackNames.has(h.fileName)) return false
        return true
      })
      const groups = []
      let currentGroup = null
      for (const h of filtered) {
        const time = dayjs(h.operationTime)
        if (!currentGroup) {
          currentGroup = { time: h.operationTime, items: [h], count: 1, rolledBack: false }
          groups.push(currentGroup)
        } else {
          const diff = dayjs(currentGroup.time).diff(time, 'second')
          if (Math.abs(diff) <= 2) {
            currentGroup.items.push(h)
            currentGroup.count++
          } else {
            currentGroup = { time: h.operationTime, items: [h], count: 1, rolledBack: false }
            groups.push(currentGroup)
          }
        }
      }
      historyGroups.value = groups
    }
  } catch (e) {
    toast.error('获取历史记录失败')
  } finally {
    loading.value = false
  }
}

const handleRollback = async (group) => {
  try {
    await confirmDialog(`确定回滚 ${group.count} 个文件的重命名吗?`, '提示', { type: 'warning' })
    const ids = group.items.map(i => i.id)
    emit('confirm', { ids, groups: [group] })
    group.rolledBack = true
    toast.success('回滚请求已提交')
  } catch (e) {
    if (e !== 'cancel') toast.error('回滚失败')
  }
}

const handleBatchRollback = async () => {
  if (!selectedRows.value.length) return
  const totalCount = selectedRows.value.reduce((acc, cur) => acc + cur.count, 0)
  try {
    await confirmDialog(`确定回滚选中的 ${selectedRows.value.length} 个批次 (共 ${totalCount} 个文件) 吗?`, '提示', { type: 'warning' })
    const allIds = []
    selectedRows.value.forEach(g => {
      g.items.forEach(i => allIds.push(i.id))
    })

    emit('confirm', { ids: allIds, groups: selectedRows.value })
    selectedRows.value.forEach(g => g.rolledBack = true)
    toast.success('批量回滚请求已提交')
    selectedRows.value = []
  } catch (e) {
    if (e !== 'cancel') toast.error('批量回滚失败')
  }
}

const handleClose = () => {
  emit('close')
}
</script>
