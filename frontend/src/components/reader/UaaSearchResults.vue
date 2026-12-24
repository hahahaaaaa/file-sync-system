<template>
  <div class="g-card p-5 max-md:p-3">
    <div class="mb-4 flex flex-wrap items-start justify-between gap-3">
      <div>
        <h3 class="text-base font-semibold text-gray-900">UAA 在线阅读</h3>
        <p class="mt-1 text-xs text-gray-500">{{ comic ? '点击阅读，自动保存漫画目录并打开阅读器' : '搜索 UAA 书库，结果可直接进书入库并跳转阅读器' }}</p>
      </div>
      <div class="flex min-w-0 max-w-full flex-wrap items-center gap-2 max-md:w-full">
        <div class="min-w-0 w-full max-w-full md:w-[210px]">
          <GSelect v-model="accountId" :options="accountOptions" :placeholder="comic ? '自动选择账户' : '选择阅读账户'" :disabled="state.loading || !!state.opening" />
        </div>
        <div class="min-w-0 w-full max-w-full md:w-[220px]">
          <GInput v-model="keyword" clearable :placeholder="comic ? '漫画名，留空看最新' : '书名 / 作者，留空看最新'" @enter="emit('search', 1)" />
        </div>
        <GButton type="primary" icon="Search" :loading="state.loading" @click="emit('search', 1)">搜索</GButton>
        <div class="inline-flex items-center gap-1 rounded-md bg-gray-50 p-1 shadow-border-light" role="group" aria-label="展示方式">
          <button
            type="button"
            class="novel-view-tab"
            :class="{ 'novel-view-tab--active': viewMode === 'list' }"
            @click="viewMode = 'list'"
          >
            <LucideIcon name="List" :size="14" /><span>列表</span>
          </button>
          <button
            type="button"
            class="novel-view-tab"
            :class="{ 'novel-view-tab--active': viewMode === 'grid' }"
            @click="viewMode = 'grid'"
          >
            <LucideIcon name="LayoutGrid" :size="14" /><span>图标</span>
          </button>
        </div>
      </div>
    </div>

    <slot />
    <div v-if="!accountOptions.length" class="rounded bg-amber-50 px-3 py-2 text-xs text-amber-700">
      暂无可登录的 UAA 账户。请在「小说采集 → 站点设置 → 站点账户」检查启用状态、密码和待处理的 478 图形验证。
    </div>
    <div v-else-if="state.loading" class="flex justify-center py-12"><GSpin text="搜索中..." /></div>
    <GEmpty v-else-if="!state.items.length" :description="comic ? '暂无漫画结果' : '输入书名后搜索 UAA 书库'" />

    <!-- 图标（封面卡片）展示 -->
    <div v-else-if="viewMode === 'grid'" class="grid grid-cols-2 gap-3 sm:grid-cols-3 lg:grid-cols-4 2xl:grid-cols-5">
      <article v-for="item in state.items" :key="itemId(item)" class="g-card group flex min-w-0 flex-col overflow-hidden">
        <div class="relative aspect-[3/4] w-full cursor-pointer overflow-hidden bg-gray-50" @click="emit('open', item)">
          <img
            v-if="coverSrc(item)"
            :src="coverSrc(item)"
            :alt="item.title || '作品封面'"
            loading="lazy"
            class="h-full w-full object-cover transition-transform duration-300 group-hover:scale-[1.02]"
            @error="markCoverError(item)"
          >
          <div v-else class="flex h-full w-full flex-col items-center justify-center gap-2 bg-gradient-to-br from-gray-50 via-white to-gray-100">
            <LucideIcon name="BookOpen" :size="30" class="text-gray-300" />
            <span class="max-w-[80%] truncate px-2 text-[11px] text-gray-400">{{ formatCategories(item.category) }}</span>
          </div>
          <span v-if="Number(item.pornRate) > 0" class="absolute right-2 top-2 rounded-pill bg-black/55 px-2 py-0.5 text-[11px] font-medium text-white">
            肉 {{ formatPornRate(item.pornRate) }}
          </span>
          <span v-if="item.articleId" class="absolute bottom-2 left-2 rounded-pill bg-black/55 px-2 py-0.5 text-[11px] font-medium text-white">
            {{ item.fetchMode === 'LAZY' ? '已入库·按需' : '已入库' }}
          </span>
          <span v-else-if="item.finished" class="absolute bottom-2 left-2 rounded-pill bg-black/55 px-2 py-0.5 text-[11px] font-medium text-white">完结</span>
        </div>
        <div class="flex flex-1 flex-col gap-1.5 p-3">
          <div class="truncate text-sm font-semibold text-gray-900" :title="item.title">{{ item.title || itemId(item) }}</div>
          <div class="flex items-center gap-1.5 text-xs text-gray-500">
            <span class="max-w-[45%] shrink-0 truncate !whitespace-nowrap" :title="item.author">{{ item.author || '未知作者' }}</span>
            <span class="shrink-0 text-gray-300">·</span>
            <span class="truncate">{{ formatCategories(item.category) }}</span>
          </div>
          <div class="truncate text-xs text-gray-500" :title="item.latestChapter">最新：{{ item.latestChapter || '-' }}</div>
          <p v-if="item.intro" class="line-clamp-2 text-[11px] text-gray-400">{{ item.intro }}</p>
          <div class="mt-auto flex items-center justify-end gap-1 pt-1.5">
            <GButton size="small" :type="item.articleId ? 'secondary' : 'primary'"
              :icon="comic || item.articleId ? 'BookOpen' : 'Download'" :loading="state.opening === itemId(item)"
              class="max-w-full max-md:!px-2" @click="emit('open', item)">
              {{ comic || item.articleId ? '阅读' : '进书' }}
            </GButton>
          </div>
        </div>
      </article>
    </div>

    <!-- 列表展示 -->
    <div v-else class="space-y-2">
      <article v-for="item in state.items" :key="itemId(item)" class="rounded-md border border-gray-100 p-3">
        <div class="flex items-start gap-3 max-md:flex-wrap">
          <div class="relative h-[96px] w-[72px] shrink-0 cursor-pointer overflow-hidden rounded bg-gray-50" @click="emit('open', item)">
            <img v-if="coverSrc(item)" :src="coverSrc(item)" :alt="item.title || '作品封面'" loading="lazy" class="h-full w-full object-cover" @error="markCoverError(item)">
            <div v-else class="flex h-full w-full items-center justify-center bg-gradient-to-br from-gray-50 via-white to-gray-100">
              <LucideIcon name="BookOpen" :size="20" class="text-gray-300" />
            </div>
          </div>
          <div class="min-w-0 flex-1 [overflow-wrap:anywhere]">
            <div class="flex flex-wrap items-center gap-2">
              <span class="truncate text-sm font-semibold text-gray-900">{{ item.title || itemId(item) }}</span>
              <span v-if="item.articleId" class="tag-pill">{{ item.fetchMode === 'LAZY' ? '已入库 · 按需' : '已入库' }}</span>
              <span v-if="item.finished" class="tag-pill muted">完结</span>
              <span v-if="Number(item.pornRate) > 0" class="tag-pill">肉 {{ formatPornRate(item.pornRate) }}</span>
            </div>
            <div class="mt-1 flex flex-wrap gap-3 text-xs text-gray-500">
              <span>{{ item.author || '未知作者' }}</span>
              <span v-if="item.category">{{ formatCategories(item.category) }}</span>
              <span v-if="item.latestChapter">最新：{{ item.latestChapter }}</span>
            </div>
            <p v-if="item.intro" class="mt-2 line-clamp-2 text-xs text-gray-500">{{ item.intro }}</p>
          </div>
          <div class="flex shrink-0 items-center gap-2 max-md:w-full max-md:justify-end">
            <GButton size="small" :type="item.articleId ? 'secondary' : 'primary'"
              :icon="comic || item.articleId ? 'BookOpen' : 'Download'" :loading="state.opening === itemId(item)"
              class="max-w-full max-md:!px-2" @click="emit('open', item)">
              {{ comic || item.articleId ? '阅读' : '进书入库' }}
            </GButton>
          </div>
        </div>
      </article>
    </div>

    <div v-if="state.totalPage > 1" class="mt-4 flex justify-end">
      <GPagination :model-value="state.page" :total="state.totalCount || state.totalPage * state.size" :page-size="state.size" :layout="state.totalCount ? 'total, prev, pager, next' : 'prev, pager, next'" @update:model-value="page => emit('search', page)" />
    </div>
  </div>
</template>

<script setup>
import { ref, watch } from 'vue'
import LucideIcon from '@/components/LucideIcon'
import { GButton, GEmpty, GInput, GPagination, GSelect, GSpin } from '@/components/ui'
import { imageProxyUrl } from '@/api/readerExtra'

const props = defineProps({
  state: { type: Object, required: true },
  accountOptions: { type: Array, required: true },
  comic: Boolean
})
const accountId = defineModel('accountId')
const keyword = defineModel('keyword')
const viewMode = defineModel('viewMode')
const emit = defineEmits(['open', 'search'])
const itemId = item => props.comic ? item.comicId : item.novelId
const coverErrors = ref(new Map())
watch(() => props.state.items, () => coverErrors.value.clear())
function markCoverError(item) {
  const id = itemId(item)
  const fallback = props.comic && !coverErrors.value.has(id) && /^https?:\/\//i.test(item.coverUrl)
  coverErrors.value.set(id, fallback ? imageProxyUrl(item.coverUrl, undefined, undefined, 'uaa') : '')
}
function coverSrc(item) {
  return coverErrors.value.get(itemId(item)) ?? item.coverUrl ?? ''
}

const formatPornRate = (value) => {
  const rate = Number(value)
  if (!Number.isFinite(rate) || rate <= 0) return '-'
  return `${rate.toFixed(2).replace(/\.?0+$/, '')}%`
}

const formatCategories = (value) => {
  const parts = String(value || '').split(/[,，|]/).map(part => part.trim()).filter(Boolean)
  return parts.length ? parts.join(' / ') : '-'
}
</script>

<style scoped>
.novel-view-tab {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 4px 8px;
  border-radius: 4px;
  font-size: 12px;
  color: #737373;
  cursor: pointer;
}

.novel-view-tab--active {
  background: #fff;
  color: #171717;
  box-shadow: 0 0 0 1px rgba(0, 0, 0, 0.08);
}

.tag-pill {
  display: inline-flex;
  align-items: center;
  padding: 2px 6px;
  border-radius: 999px;
  background: #f5f5f5;
  font-size: 11px;
  color: #525252;
}

.tag-pill.muted {
  background: #fafafa;
  color: #a3a3a3;
}
@media (max-width: 767px) {
  .novel-view-tab { min-height: 44px; min-width: 44px; }
}
</style>
