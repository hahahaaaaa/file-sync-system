<template>
  <div v-if="totalPages > 0" ref="rootRef" class="flex items-center gap-2 flex-wrap">
    <span v-if="layout.includes('total')" class="text-sm text-gray-500 mr-1">共 {{ total }} 条</span>

    <button
      v-if="layout.includes('prev')"
      type="button"
      class="flex items-center justify-center w-8 h-8 rounded text-gray-600 transition-colors hover:bg-gray-50 disabled:opacity-40 disabled:cursor-not-allowed max-md:w-11 max-md:h-11"
      :disabled="page <= 1"
      aria-label="上一页"
      @click="go(page - 1)"
    >
      <ChevronLeft :size="14" />
    </button>

    <template v-if="layout.includes('pager')">
      <template v-for="(item, i) in pageItems" :key="i">
        <span v-if="item === '...'" class="w-8 h-8 flex items-center justify-center text-sm text-gray-400">…</span>
        <button
          v-else
          type="button"
          class="w-8 h-8 rounded text-sm font-medium transition-colors max-md:w-11 max-md:h-11"
          :class="item === page ? 'bg-gray-900 text-white' : 'text-gray-600 hover:bg-gray-50'"
          @click="go(item)"
        >
          {{ item }}
        </button>
      </template>
    </template>

    <button
      v-if="layout.includes('next')"
      type="button"
      class="flex items-center justify-center w-8 h-8 rounded text-gray-600 transition-colors hover:bg-gray-50 disabled:opacity-40 disabled:cursor-not-allowed max-md:w-11 max-md:h-11"
      :disabled="page >= totalPages"
      aria-label="下一页"
      @click="go(page + 1)"
    >
      <ChevronRight :size="14" />
    </button>
  </div>
</template>

<script setup>
import { computed, nextTick, ref } from 'vue'
import { ChevronLeft, ChevronRight } from 'lucide-vue-next'
import { scrollAppToTop } from '@/utils/scroll'

// v-model:page（默认 modelValue 即当前页）
const page = defineModel({ type: Number, default: 1 })
// v-model:page-size
const pageSize = defineModel('pageSize', { type: Number, default: 20 })

const props = defineProps({
  total: { type: Number, default: 0 },
  // 逗号分隔：total, prev, pager, next
  layout: { type: String, default: 'total, prev, pager, next' },
  // 翻页后把所在滚动容器滚回顶部（默认开）。分页都在列表底部，
  // 不回归的话换页后视野停在页尾，看不到新一页的第一条。
  scrollToTop: { type: Boolean, default: true }
})

const emit = defineEmits(['change'])

const rootRef = ref(null)

const layout = computed(() => props.layout.split(',').map((s) => s.trim()))

const totalPages = computed(() => Math.max(1, Math.ceil(props.total / pageSize.value)))

// 页码窗口：首尾恒显，当前页前后各 1 页，其余折叠为 …
const pageItems = computed(() => {
  const total = totalPages.value
  const current = Math.min(Math.max(1, page.value), total)
  if (total <= 7) return Array.from({ length: total }, (_, i) => i + 1)
  const pages = new Set([1, 2, current - 1, current, current + 1, total - 1, total])
  const sorted = [...pages].filter((p) => p >= 1 && p <= total).sort((a, b) => a - b)
  const items = []
  let prev = 0
  for (const p of sorted) {
    if (p - prev > 1) items.push('...')
    items.push(p)
    prev = p
  }
  return items
})

function go(target) {
  const next = Math.min(Math.max(1, target), totalPages.value)
  if (next === page.value) return
  page.value = next
  emit('change', { page: next, pageSize: pageSize.value })
  // 新数据落地后列表高度会变，等一帧再滚，避免被高度变化把位置带偏
  if (props.scrollToTop) nextTick(() => scrollAppToTop(rootRef.value))
}
</script>
