<template>
  <el-dialog
    v-model="dialogVisible"
    title="重命名历史回滚"
    width="800px"
    @close="handleClose"
    class="rollback-dialog vercel-dialog"
  >
    <div class="dialog-subheader">
      <span class="body-small subheader-text">请勾选需要回滚的操作记录（支持跨批次）</span>
      <el-button 
        type="primary" 
        size="small" 
        :disabled="!selectedRows.length" 
        @click="handleBatchRollback"
        class="vercel-btn-primary"
      >
        批量回滚选中 ({{ selectedRows.length }})
      </el-button>
    </div>
    <el-table
      :data="historyGroups"
      height="400"
      border
      v-loading="loading"
      @selection-change="handleSelectionChange"
      :header-cell-style="headerCellStyle"
      style="width: 100%"
      class="vercel-table"
    >
      <el-table-column type="selection" width="50" align="center" :selectable="(row) => !row.rolledBack" />
      <el-table-column label="操作时间" width="160" align="center">
        <template #default="{ row }">
          {{ formatTime(row.time) }}
        </template>
      </el-table-column>
      <el-table-column label="文件数量" width="100" prop="count" align="center" />
      <el-table-column label="详情 (前3项)" align="left" header-align="center">
        <template #default="{ row }">
          <div v-for="item in row.items.slice(0, 3)" :key="item.id" class="history-item">
            <span class="new-name">{{ item.fileName }}</span>
            <span class="arrow">←</span>
            <span class="old-name">{{ parseOldName(item) }}</span>
          </div>
          <div v-if="row.items.length > 3" class="more-items">...等共{{row.count}}个文件</div>
        </template>
      </el-table-column>
      <el-table-column label="操作" width="120" align="center">
        <template #default="{ row }">
          <el-tag v-if="row.rolledBack" type="success" size="small" class="vercel-tag-success">已回滚</el-tag>
          <el-button v-else type="warning" size="small" @click="handleRollback(row)" class="rollback-btn">回滚</el-button>
        </template>
      </el-table-column>
    </el-table>
  </el-dialog>
</template>

<script setup>
import { ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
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

const headerCellStyle = () => ({
  background: 'var(--gray-50)',
  color: 'var(--gray-500)',
  fontWeight: '600',
  fontSize: '0.6875rem',
  textTransform: 'uppercase',
  letterSpacing: '0.05em'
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
    ElMessage.error('获取历史记录失败')
  } finally {
    loading.value = false
  }
}

const handleRollback = async (group) => {
  try {
    await ElMessageBox.confirm(`确定回滚 ${group.count} 个文件的重命名吗?`, '提示', { type: 'warning' })
    const ids = group.items.map(i => i.id)
    emit('confirm', { ids, groups: [group] })
    group.rolledBack = true
    ElMessage.success('回滚请求已提交')
  } catch (e) {
    if (e !== 'cancel') ElMessage.error('回滚失败')
  }
}

const handleBatchRollback = async () => {
  if (!selectedRows.value.length) return
  const totalCount = selectedRows.value.reduce((acc, cur) => acc + cur.count, 0)
  try {
    await ElMessageBox.confirm(`确定回滚选中的 ${selectedRows.value.length} 个批次 (共 ${totalCount} 个文件) 吗?`, '提示', { type: 'warning' })
    const allIds = []
    selectedRows.value.forEach(g => {
      g.items.forEach(i => allIds.push(i.id))
    })

    emit('confirm', { ids: allIds, groups: selectedRows.value })
    selectedRows.value.forEach(g => g.rolledBack = true)
    ElMessage.success('批量回滚请求已提交')
    selectedRows.value = []
  } catch (e) {
    if (e !== 'cancel') ElMessage.error('批量回滚失败')
  }
}

const handleClose = () => {
  emit('close')
}
</script>

<style scoped lang="scss">
.rollback-dialog {
  :deep(.el-dialog) {
    border-radius: var(--radius-lg);
    overflow: hidden;
    box-shadow: var(--shadow-elevated);
  }

  :deep(.el-dialog__header) {
    margin: 0;
    padding: var(--space-4) var(--space-5);
    border-bottom: var(--shadow-border);

    .el-dialog__title {
      font-weight: 600;
      font-size: 1.125rem;
      color: var(--gray-900);
    }
  }

  :deep(.el-dialog__body) {
    padding: var(--space-4) var(--space-5);
  }

  .dialog-subheader {
    margin-bottom: var(--space-3);
    display: flex;
    justify-content: space-between;
    align-items: center;

    .subheader-text {
      color: var(--gray-500);
    }
  }

  .history-item {
    font-size: 0.75rem;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
    line-height: 1.5;

    .new-name {
      color: var(--link-blue);
    }

    .arrow {
      color: var(--gray-400);
      margin: 0 var(--space-1);
    }

    .old-name {
      color: var(--color-error);
    }
  }

  .more-items {
    font-size: 0.75rem;
    color: var(--gray-500);
    margin-top: var(--space-1);
  }

  .rollback-btn {
    background: var(--color-warning);
    border-color: var(--color-warning);
    color: var(--pure-white);

    &:hover {
      background: #d97706;
      border-color: #d97706;
    }
  }
}

:deep(.el-table) {
  border-radius: var(--radius-md);
  overflow: hidden;
  border: var(--shadow-border);

  th.el-table__cell {
    background: var(--gray-50) !important;
    color: var(--gray-500) !important;
    font-weight: 600 !important;
    font-size: 0.6875rem !important;
    text-transform: uppercase !important;
    letter-spacing: 0.05em !important;
    border-bottom: var(--shadow-border) !important;
  }

  td.el-table__cell {
    border-bottom: var(--shadow-border) !important;
    color: var(--gray-600);
  }

  .el-table__row:hover > td {
    background-color: var(--gray-50) !important;
  }
}

// Mobile responsive
@media (max-width: 768px) {
  .rollback-dialog {
    :deep(.el-dialog) {
      width: 95% !important;
      margin: 0 auto;
    }

    :deep(.el-dialog__body) {
      padding: var(--space-3);
    }

    .dialog-subheader {
      flex-direction: column;
      align-items: flex-start;
      gap: var(--space-2);
    }
  }
}
</style>
