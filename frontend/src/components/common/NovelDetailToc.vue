<template>
  <div class="flex shrink-0 items-center justify-between gap-2 p-3 shadow-[0_1px_0_0_rgba(0,0,0,0.08)]">
    <h4 class="text-[15px] font-semibold text-gray-900">章节</h4>
    <span class="mr-auto text-xs text-gray-500">
      <template v-if="volumeKeys.length">{{ volumeKeys.length }} 卷 · </template>
      <template v-if="keyword">{{ matchCount }} / </template>{{ chapters.length }} 章
    </span>
    <button
      v-if="volumeKeys.length > 1"
      type="button"
      class="shrink-0 rounded-md px-1 py-1 text-xs text-gray-600 hover:bg-gray-50 hover:text-gray-900"
      @click="toggleAll"
    >{{ allCollapsed ? '全部展开' : '全部折叠' }}</button>
  </div>
  <div v-if="chapters.length > 20 || hasVolumes" class="shrink-0 px-3 pb-2 pt-3">
    <GInput v-model="search" size="small" clearable :placeholder="hasVolumes ? '搜索卷名、章节标题或序号' : '搜索章节标题或序号'" />
  </div>
  <GSpin v-if="loading" text="加载中..." class="m-auto" />
  <GEmpty v-else-if="!chapters.length" description="暂无章节" />
  <GEmpty v-else-if="!visibleGroups.length" description="无匹配章节" />
  <div v-else class="min-h-0 flex-1 overflow-y-auto p-1">
    <div v-for="group in visibleGroups" :key="group.key">
      <button
        v-if="group.volume"
        type="button"
        class="my-1 flex w-full items-center gap-2 rounded-md bg-gray-50 px-2 py-2 text-left text-[13px] font-medium text-gray-900 hover:bg-gray-100"
        :aria-expanded="!collapsed.has(group.key)"
        @click="toggle(group.key)"
      >
        <LucideIcon :name="collapsed.has(group.key) ? 'ChevronRight' : 'ChevronDown'" :size="14" class="shrink-0 text-gray-500" />
        <span class="min-w-0 flex-1 break-words">{{ group.volume }} {{ group.volumeTitle }}</span>
        <span class="shrink-0 text-xs font-normal text-gray-500">{{ group.items.length }} 章</span>
      </button>
      <div v-if="!group.volume || !collapsed.has(group.key)" :class="group.volume && 'ml-3 border-l border-gray-100 pl-1'">
        <button
          v-for="chapter in group.items"
          :key="chapter.id"
          type="button"
          class="flex w-full items-center justify-between gap-2 rounded-md px-3 py-2 text-left text-sm transition-colors"
          :class="selectedId === chapter.id ? 'bg-gray-50 font-medium text-gray-900' : 'text-gray-600 hover:bg-gray-50'"
          :aria-current="selectedId === chapter.id ? 'true' : undefined"
          :title="chapter.title"
          @click="$emit('select', chapter)"
        >
          <slot :chapter="chapter" />
        </button>
      </div>
    </div>
  </div>
</template>

<script setup>
import { computed, ref, watch } from 'vue'
import LucideIcon from '@/components/LucideIcon'
import { GEmpty, GInput, GSpin } from '@/components/ui'
import { groupChaptersByVolume } from '@/utils/chapterVolume'

const props = defineProps({
  chapters: { type: Array, required: true },
  selectedId: [Number, String],
  loading: Boolean
})
defineEmits(['select'])

const search = ref('')
const keyword = computed(() => search.value.trim().toLowerCase())
// 先分卷再搜索，卷首未命中时仍能保留所属卷。
const groups = computed(() => groupChaptersByVolume(props.chapters))
const hasVolumes = computed(() => groups.value.some(group => group.volume))
const visibleGroups = computed(() => {
  const query = keyword.value
  if (!query) return groups.value
  return groups.value.map(group => {
    if ([group.volume, group.volumeTitle].some(text => text.toLowerCase().includes(query))) return group
    const items = group.items.filter(chapter =>
      String(chapter.title || '').toLowerCase().includes(query) || String(chapter.chapterNo ?? '').includes(query))
    return { ...group, items }
  }).filter(group => group.items.length)
})
const matchCount = computed(() => visibleGroups.value.reduce((sum, group) => sum + group.items.length, 0))
const volumeKeys = computed(() => visibleGroups.value.filter(group => group.volume).map(group => group.key))
const folded = ref(new Set())
const searchFolded = ref(new Set())
watch(keyword, () => searchFolded.value.clear())
const collapsed = computed(() => keyword.value ? searchFolded.value : folded.value)
const allCollapsed = computed(() => volumeKeys.value.every(key => collapsed.value.has(key)))
const toggle = key => {
  const keys = collapsed.value
  if (keys.has(key)) keys.delete(key)
  else keys.add(key)
}
const toggleAll = () => {
  if (allCollapsed.value) collapsed.value.clear()
  else volumeKeys.value.forEach(key => collapsed.value.add(key))
}
</script>
