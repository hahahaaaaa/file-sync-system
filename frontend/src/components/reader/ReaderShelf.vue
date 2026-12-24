<template>
  <div class="space-y-4">
    <div class="flex flex-wrap items-center justify-between gap-3">
      <p class="text-sm text-gray-500">
        已入库的小说可按需阅读或整本缓存，缓存进度可在阅读器目录查看。
      </p>
      <div class="flex shrink-0 items-center gap-2">
        <div class="inline-flex items-center gap-1 rounded-md bg-gray-50 p-1 shadow-border-light" role="group" aria-label="书架展示方式">
          <button type="button" class="reader-shelf-view-tab" :class="{ 'reader-shelf-view-tab--active': viewMode === 'grid' }" @click="setView('grid')">
            <LucideIcon name="LayoutGrid" :size="15" /> 图标
          </button>
          <button type="button" class="reader-shelf-view-tab" :class="{ 'reader-shelf-view-tab--active': viewMode === 'list' }" @click="setView('list')">
            <LucideIcon name="List" :size="15" /> 列表
          </button>
        </div>
        <GButton size="small" icon="RefreshCw" :loading="loading" @click="fetchShelf" />
      </div>
    </div>

    <div v-if="!rows.length && !loading" class="g-card py-12">
      <GEmpty description="书架还是空的，可在「在线搜索」里把搜索结果加入书架" />
    </div>

    <!-- 默认图标（封面网格）展示 -->
    <div v-else-if="viewMode === 'grid'" class="grid grid-cols-2 gap-3 sm:grid-cols-3 lg:grid-cols-4 2xl:grid-cols-5">
      <article v-for="row in rows" :key="row.id" class="g-card flex min-w-0 flex-col overflow-hidden">
        <div class="relative aspect-[3/4] w-full cursor-pointer overflow-hidden bg-gray-50" @click="openReader(row)">
          <img
            v-if="(row.coverUrl || row.articleId) && !coverFailed[row.id]"
            :src="shelfCoverSrc(row)"
            :alt="row.name || '小说封面'"
            class="h-full w-full object-cover"
            loading="lazy"
            @error="onCoverError(row)"
          >
          <div v-else class="flex h-full w-full items-center justify-center text-gray-300">
            <LucideIcon name="BookOpen" :size="32" />
          </div>
          <span class="absolute bottom-2 left-2 rounded-pill bg-black/55 px-2 py-0.5 text-[11px] text-white">
            {{ row.articleId ? '已入库' : '仅书架' }}
          </span>
        </div>
        <div class="flex flex-1 flex-col gap-1.5 p-3">
          <p class="truncate text-sm font-semibold text-gray-900" :title="row.name">{{ row.name }}</p>
          <p class="truncate text-xs text-gray-500">{{ row.author || '未知作者' }}</p>
          <p class="truncate text-[11px] text-gray-400">{{ row.bookSourceName || `书源 #${row.bookSourceId}` }}</p>
          <div class="mt-auto flex flex-wrap items-center justify-end gap-1 pt-1.5">
            <GButton v-if="row.articleId" size="small" :loading="cachingId === row.id" @click="cacheBook(row)">整本缓存</GButton>
            <GButton v-if="row.articleId" size="small" icon="BookOpen" @click="openReader(row)">阅读</GButton>
            <GButton v-else size="small" type="primary" icon="Download" :loading="busyId === row.id" @click="importOne(row)">加入小说库</GButton>
            <GButton size="small" icon="Trash2" @click="removeOne(row)">移除</GButton>
          </div>
        </div>
      </article>
    </div>

    <!-- 列表视图 -->
    <div v-else class="g-card max-md:min-w-0 overflow-hidden">
      <div class="min-h-[180px] overflow-x-auto">
        <table class="w-full max-md:min-w-0 border-collapse">
          <thead>
            <tr class="bg-gray-50 shadow-[0_1px_0_0_rgba(0,0,0,0.08)]">
              <th class="max-md:min-w-0 px-3 py-2.5 text-left text-[11px] font-semibold uppercase tracking-wider text-gray-500">书名</th>
              <th class="w-[180px] px-3 py-2.5 text-left text-[11px] font-semibold uppercase tracking-wider text-gray-500">来源书源</th>
              <th class="w-[110px] px-3 py-2.5 text-left text-[11px] font-semibold uppercase tracking-wider text-gray-500">状态</th>
              <th class="w-[250px] px-3 py-2.5 text-right text-[11px] font-semibold uppercase tracking-wider text-gray-500">操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="row in rows" :key="row.id" class="shadow-[0_1px_0_0_rgba(0,0,0,0.08)] hover:bg-gray-50">
              <td class="max-md:min-w-0 px-3 py-2.5">
                <p class="truncate text-sm font-medium text-gray-900">{{ row.name }}</p>
                <p class="truncate text-xs text-gray-500">{{ row.author || '未知作者' }}</p>
              </td>
              <td class="px-3 py-2.5 text-sm text-gray-600">{{ row.bookSourceName || `书源 #${row.bookSourceId}` }}</td>
              <td class="px-3 py-2.5"><GTag :type="row.articleId ? 'success' : 'info'">{{ row.articleId ? '已入库' : '仅书架' }}</GTag></td>
              <td class="px-3 py-2.5 text-right">
                <div class="inline-flex flex-wrap items-center justify-end gap-1">
                  <GButton v-if="row.articleId" size="small" :loading="cachingId === row.id" @click="cacheBook(row)">整本缓存</GButton>
                  <GButton v-if="row.articleId" size="small" icon="BookOpen" @click="openReader(row)">阅读</GButton>
                  <GButton v-else size="small" type="primary" icon="Download" :loading="busyId === row.id" @click="importOne(row)">加入小说库</GButton>
                  <GButton size="small" icon="Trash2" @click="removeOne(row)">移除</GButton>
                </div>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
    </div>
  </div>
</template>

<script setup>
import { onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import LucideIcon from '@/components/LucideIcon'
import { GButton, GEmpty, GTag } from '@/components/ui'
import { toast } from '@/utils/toast'
import { startBookCache } from '@/utils/bookCache'
import { confirmDialog } from '@/utils/confirm'
import { imageProxyUrl, readerShelfApi } from '@/api/readerExtra'

const VIEW_KEY = 'cloud.reader-shelf.view-mode'
const router = useRouter()
const rows = ref([])
const loading = ref(false)
const busyId = ref(null)
const coverFailed = reactive({})
const coverFallback = reactive({})
// 加书架时封面已落到 novel_online_shelf，直接走书架封面字节端点；
// 存量记录未落库或懒回填失败时才回落图片代理（该端点也委托 worker 按 rule 站点代理下载）。
const shelfCoverSrc = (row) => {
  if (!coverFallback[row.id]) return readerShelfApi.coverUrl(row.id)
  return imageProxyUrl(row.coverUrl)
}
const onCoverError = (row) => {
  if (!coverFallback[row.id]) coverFallback[row.id] = true
  else coverFailed[row.id] = true
}
const viewMode = ref('grid')

try {
  viewMode.value = localStorage.getItem(VIEW_KEY) === 'list' ? 'list' : 'grid'
} catch {
  viewMode.value = 'grid'
}
const setView = (mode) => {
  viewMode.value = mode
  try { localStorage.setItem(VIEW_KEY, mode) } catch {}
}

const fetchShelf = async () => {
  loading.value = true
  try {
    const res = await readerShelfApi.list()
    if (res.success) rows.value = res.data || []
    else toast.error(res.message || '书架加载失败')
  } catch (e) {
    toast.error(e?.message || '书架加载失败')
  } finally {
    loading.value = false
  }
}

const cachingId = ref(null)
const cacheBook = async (row) => {
  if (cachingId.value != null) return
  cachingId.value = row.id
  try {
    await startBookCache({ title: row.name, articleId: row.articleId })
  } catch (error) {
    toast.error(error.message || '缓存失败')
  } finally {
    cachingId.value = null
  }
}

const openReader = (row) => {
  if (!row?.articleId) {
    toast.success('这本书还没加入小说库，请先点「加入小说库」')
    return
  }
  try { sessionStorage.removeItem('cloud.novel-crawler.return-state') } catch {}
  router.push({ name: 'NovelReader', params: { id: row.articleId } })
}

const importOne = async (row) => {
  busyId.value = row.id
  try {
    const res = await readerShelfApi.importToLibrary(row.id)
    if (!res.success) {
      toast.error(res.message || '加入小说库失败')
      return
    }
    toast.success(res.data?.message || '已加入小说库')
    await fetchShelf()
    if (res.data?.articleId) router.push({ name: 'NovelReader', params: { id: res.data.articleId } })
  } catch (e) {
    toast.error(e?.message || '加入小说库失败')
  } finally {
    busyId.value = null
  }
}

const removeOne = async (row) => {
  try {
    await confirmDialog(
      `确定把「${row.name}」从书架移除？已入库的小说与阅读进度会保留。`,
      '移除书架记录', { type: 'warning', confirmButtonText: '确定移除' })
  } catch (e) {
    return
  }
  const res = await readerShelfApi.remove({ id: row.id })
  if (res.success) {
    toast.success('已从书架移除')
    await fetchShelf()
  } else {
    toast.error(res.message || '移除失败')
  }
}

defineExpose({ refresh: fetchShelf })
onMounted(fetchShelf)
</script>

<style scoped>
.reader-shelf-view-tab {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 4px;
  height: 28px;
  padding: 0 10px;
  border-radius: 6px;
  color: #737373;
  font-size: 12px;
  transition: background-color 0.15s, color 0.15s;
}

.reader-shelf-view-tab--active {
  background: #fff;
  color: #171717;
  font-weight: 600;
  box-shadow: 0 0 0 1px rgba(0, 0, 0, 0.08);
}

@media (max-width: 768px) {
  .reader-shelf-view-tab { min-height: 44px; }
}
</style>
