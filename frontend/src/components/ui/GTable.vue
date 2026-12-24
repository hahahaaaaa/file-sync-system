<template>
  <!-- 外层 overflow-x-auto 保留：存量宽表防横向溢出的关键，卡片态也不删。 -->
  <div class="relative w-full overflow-x-auto bg-white rounded-md shadow-border-light">
    <!-- 表格态：桌面 100% 保持原 DOM / class -->
    <table v-if="!showCards" class="w-full border-collapse">
      <thead>
        <tr class="bg-gray-50 shadow-[0_1px_0_0_rgba(0,0,0,0.08)]">
          <th v-if="selection" class="w-10 px-3 py-2.5">
            <GCheckbox
              :model-value="allSelected"
              :indeterminate="someSelected"
              @update:model-value="toggleAll"
            />
          </th>
          <th
            v-for="col in columns"
            :key="col.key"
            class="px-3 py-2.5 text-[11px] uppercase tracking-wider font-semibold text-gray-500 whitespace-nowrap"
            :class="[
              alignClass(col.align),
              col.sortable ? 'cursor-pointer select-none hover:text-gray-900' : '',
              col.stickyRight
                ? 'sticky right-0 z-[1] bg-gray-50 shadow-[-8px_0_8px_-8px_rgba(0,0,0,0.12)]'
                : ''
            ]"
            :style="col.width ? { width: col.width, minWidth: col.width } : {}"
            @click="col.sortable && toggleSort(col.key)"
          >
            <span class="inline-flex items-center gap-1">
              {{ col.label }}
              <template v-if="col.sortable">
                <ArrowUp v-if="sortState.key === col.key && sortState.order === 'asc'" :size="12" class="text-link" />
                <ArrowDown v-else-if="sortState.key === col.key && sortState.order === 'desc'" :size="12" class="text-link" />
                <ArrowUpDown v-else :size="12" class="text-gray-400" />
              </template>
            </span>
          </th>
        </tr>
      </thead>
      <tbody class="divide-y divide-gray-100">
        <template v-if="!loading && data.length">
          <tr
            v-for="(row, index) in data"
            :key="rowKey ? row[rowKey] : index"
            class="group hover:bg-gray-50 transition-colors"
            :class="{ 'bg-gray-50': isRowSelected(row) }"
          >
            <td v-if="selection" class="w-10 px-3 py-2.5">
              <GCheckbox
                :model-value="isRowSelected(row)"
                @update:model-value="toggleRow(row)"
              />
            </td>
            <td
              v-for="col in columns"
              :key="col.key"
              class="px-3 py-2.5 text-sm text-gray-600"
              :class="[
                alignClass(col.align),
                col.stickyRight
                  ? 'sticky right-0 z-[1] shadow-[-8px_0_8px_-8px_rgba(0,0,0,0.12)] bg-white group-hover:bg-gray-50'
                  : ''
              ]"
            >
              <slot
                v-if="col.slot"
                :name="'cell-' + col.slot"
                :row="row"
                :index="index"
                :value="row[col.key]"
              />
              <template v-else>{{ row[col.key] }}</template>
            </td>
          </tr>
        </template>
        <tr v-else-if="!loading">
          <td :colspan="columns.length + (selection ? 1 : 0)">
            <GEmpty :description="emptyText" />
          </td>
        </tr>
        <tr v-else>
          <td :colspan="columns.length + (selection ? 1 : 0)" class="py-12">
            <div class="flex justify-center">
              <GSpin text="加载中..." />
            </div>
          </td>
        </tr>
      </tbody>
    </table>

    <!-- 卡片态：≤768 且 cardOnMobile。结构与桌面端 GTable 同源，断点改用 useIsMobile。 -->
    <div v-else class="flex flex-col gap-3 p-3">
      <slot
        name="card"
        :data="data"
        :columns="columns"
        :selected="selectedRows"
        :is-selected="isRowSelected"
        :toggle-row="toggleRow"
      >
        <template v-if="!loading && data.length">
          <div
            v-for="(row, index) in data"
            :key="rowKey ? row[rowKey] : index"
            class="rounded-md shadow-border-light p-3 bg-white min-w-0"
            :class="{ 'ring-1 ring-link': isRowSelected(row) }"
          >
            <div v-if="selection" class="flex items-center min-h-11 -ml-2 -mt-2 mb-1">
              <GCheckbox :model-value="isRowSelected(row)" @update:model-value="toggleRow(row)" />
            </div>
            <div
              v-for="col in cardColumns"
              :key="col.key"
              class="min-w-0"
              :class="col.cardPriority === 'primary'
                ? 'text-base font-semibold text-gray-900 mb-1 break-words tracking-tight16'
                : 'text-[13px] text-gray-600 flex items-start justify-between gap-2'"
            >
              <span v-if="col.cardPriority !== 'primary'" class="text-gray-400 shrink-0">{{ col.label }}</span>
              <div class="min-w-0 break-words text-right">
                <slot
                  v-if="col.slot"
                  :name="'cell-' + col.slot"
                  :row="row"
                  :index="index"
                  :value="row[col.key]"
                />
                <template v-else>{{ row[col.key] }}</template>
              </div>
            </div>
            <div
              v-if="cardActionColumns.length"
              class="mt-2 flex flex-wrap items-center justify-end gap-2 border-t border-gray-100 pt-2"
            >
              <div v-for="col in cardActionColumns" :key="col.key" class="min-w-0">
                <slot
                  v-if="col.slot"
                  :name="'cell-' + col.slot"
                  :row="row"
                  :index="index"
                  :value="row[col.key]"
                />
                <template v-else>{{ row[col.key] }}</template>
              </div>
            </div>
          </div>
        </template>
        <div v-else-if="!loading">
          <GEmpty :description="emptyText" />
        </div>
        <div v-else class="flex justify-center py-12">
          <GSpin text="加载中..." />
        </div>
      </slot>
    </div>
  </div>
</template>

<script setup>
import { ref, computed, watch } from 'vue'
import { ArrowUp, ArrowDown, ArrowUpDown } from 'lucide-vue-next'
import GCheckbox from './GCheckbox.vue'
import GEmpty from './GEmpty.vue'
import GSpin from './GSpin.vue'
import { useIsMobile } from '@/composables/useIsMobile'

const props = defineProps({
  // 行数据数组
  data: { type: Array, default: () => [] },
  // [{ key, label, width, align: 'left'|'center'|'right', sortable, slot,
  //     cardPriority: 'primary'|'secondary'|'hidden'（≤768 卡片态字段优先级，默认 secondary）,
  //     stickyRight: true（宽表把「操作」列钉在右侧，横向滚动时按钮始终可见） }]
  // slot: 配置后通过 #cell-<slot>="{ row, index, value }" 自定义单元格（表格/卡片共用）
  columns: { type: Array, required: true },
  // 行唯一键字段名
  rowKey: { type: String, default: '' },
  // 是否显示勾选列
  selection: { type: Boolean, default: false },
  // 受控的已选行（可选）：传入后表格勾选状态会跟随外部数组，便于与卡片等其他视图同步
  selected: { type: Array, default: undefined },
  loading: { type: Boolean, default: false },
  emptyText: { type: String, default: '暂无数据' },
  // ≤768 切换为卡片列表（默认 false 保存量零影响）
  cardOnMobile: { type: Boolean, default: false }
})

const emit = defineEmits(['selection-change', 'sort-change'])

const isMobile = useIsMobile()
const showCards = computed(() => props.cardOnMobile && isMobile.value)

// 卡片态字段：hidden 不渲染，primary 排前作标题（取第一个），action 落到卡片底部操作条，其余作副信息。
const cardColumns = computed(() => {
  const visible = props.columns.filter((c) => c.cardPriority !== 'hidden' && c.cardPriority !== 'action')
  const rank = (c) => (c.cardPriority === 'primary' ? 0 : 1)
  return [...visible].sort((a, b) => rank(a) - rank(b))
})

const cardActionColumns = computed(() => props.columns.filter((c) => c.cardPriority === 'action'))

const selectedRows = ref([...(props.selected || [])])
const sortState = ref({ key: '', order: '' }) // order: '' | 'asc' | 'desc'

function alignClass(align) {
  if (align === 'center') return 'text-center'
  if (align === 'right') return 'text-right'
  return 'text-left'
}

function keyOf(row) {
  return props.rowKey ? row[props.rowKey] : row
}

function isRowSelected(row) {
  return selectedRows.value.some((r) => keyOf(r) === keyOf(row))
}

// 表格态与卡片态共用同一 selectedRows / selection-change，勾选天然同步。
watch(
  () => props.selected,
  (rows) => {
    if (!props.selection || !rows) return
    const currentKeys = selectedRows.value.map(keyOf)
    const nextKeys = rows.map(keyOf)
    if (currentKeys.length === nextKeys.length && currentKeys.every((key, i) => key === nextKeys[i])) return
    selectedRows.value = [...rows]
  }
)

const allSelected = computed(
  () => props.data.length > 0 && props.data.every((row) => isRowSelected(row))
)
const someSelected = computed(() => !allSelected.value && props.data.some((row) => isRowSelected(row)))

function toggleRow(row) {
  if (isRowSelected(row)) {
    selectedRows.value = selectedRows.value.filter((r) => keyOf(r) !== keyOf(row))
  } else {
    selectedRows.value = [...selectedRows.value, row]
  }
  emit('selection-change', selectedRows.value)
}

function toggleAll() {
  if (allSelected.value) {
    const pageKeys = new Set(props.data.map((row) => keyOf(row)))
    selectedRows.value = selectedRows.value.filter((r) => !pageKeys.has(keyOf(r)))
  } else {
    const existing = new Set(selectedRows.value.map((r) => keyOf(r)))
    const added = props.data.filter((row) => !existing.has(keyOf(row)))
    selectedRows.value = [...selectedRows.value, ...added]
  }
  emit('selection-change', selectedRows.value)
}

function toggleSort(key) {
  if (sortState.value.key !== key) {
    sortState.value = { key, order: 'asc' }
  } else if (sortState.value.order === 'asc') {
    sortState.value = { key, order: 'desc' }
  } else {
    sortState.value = { key: '', order: '' }
  }
  emit('sort-change', { key: sortState.value.key, order: sortState.value.order })
}

function clearSelection() {
  selectedRows.value = []
  emit('selection-change', [])
}

defineExpose({ clearSelection })
</script>
