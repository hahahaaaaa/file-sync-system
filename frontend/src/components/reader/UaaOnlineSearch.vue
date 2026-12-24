<template>
  <div class="space-y-4">
    <div class="flex gap-2" role="group" aria-label="作品类型">
      <GButton v-for="kind in ['小说', '漫画']" :key="kind" class="max-md:min-h-11"
        :type="category === kind ? 'primary' : 'default'" :aria-pressed="category === kind"
        @click="category = kind">{{ kind }}</GButton>
    </div>
    <UaaComicSearch v-if="category === '漫画' && accountsReady" v-model:account-id="state.accountId" v-model:view-mode="state.viewMode" :accounts="accountOptions" />
    <GSpin v-else-if="category === '漫画'" text="加载账户…" />
    <div v-if="category === '小说'" class="rounded-md bg-blue-50 px-4 py-3 text-sm text-blue-800">
      UAA 按需入库：进书只保存目录，正文在点开章节时才拉取并入库，未读章节不会请求 UAA。
      搜索和目录不扣额度。小说正文与漫画整话共用账户的每日章节额度，已缓存内容可直接阅读。
    </div>

    <UaaSearchResults v-if="category === '小说'" v-model:account-id="state.accountId"
      v-model:keyword="state.keyword" v-model:view-mode="state.viewMode" :state="state"
      :account-options="accountOptions" @open="openBookOrRead" @search="page => search({ page })" />
  </div>
</template>

<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { GButton, GSpin } from '@/components/ui'
import UaaSearchResults from './UaaSearchResults.vue'
import { toast } from '@/utils/toast'
import { crawlerApi, uaaReadApi } from '@/api/crawler'
import UaaComicSearch from './UaaComicSearch.vue'

const category = ref('小说')
const accountsReady = ref(false)

/**
 * 从 NovelCrawler.vue 的「在线阅读」页签抽出的独立组件：UAA 按需入库搜索。
 * 状态与接口调用自包含，宿主只需渲染即可；阅读器用路由 name 跳转，浏览器端与桌面端通用。
 */
const router = useRouter()
const siteAccounts = ref([])
const state = reactive({
  accountId: null,
  keyword: '',
  loading: false,
  opening: null,
  viewMode: 'grid',
  items: [],
  page: 1,
  size: 20,
  totalCount: 0,
  totalPage: 1
})

// 有余额的会员、免费账户优先，余额耗尽仍允许搜索和获取目录。
// 会员号能读全部章节，免费号只能读免费章（读会员章只会拿到占位正文），
// 所以默认选第一个「有会员且有额度」的号，避免一进阅读器就取不到会员章正文。
const accountRank = (row) => {
  const hasQuota = !row.dailyChapterLimit || (row.todayRemaining ?? 1) > 0
  if (row.member && hasQuota) return 0
  if (hasQuota) return 1
  if (row.member) return 2
  return 3
}

const accountOptions = computed(() => siteAccounts.value
  .filter(row => row.siteCode === 'uaa' && row.status === 'ACTIVE')
  .filter(row => row.hasPassword && !row.captchaRequired)
  .slice()
  .sort((a, b) => accountRank(a) - accountRank(b))
  .map(row => {
    const quota = row.dailyChapterLimit ? ` · 今日剩 ${row.todayRemaining ?? 0} 章` : ' · 不限额'
    return {
      label: `${row.member ? '会员' : '免费'} · ${row.label || '账户'}${quota}`,
      subLabel: row.loginName,
      value: row.id
    }
  }))

const fetchAccounts = async () => {
  const res = await crawlerApi.listSiteAccounts()
  if (res.success) siteAccounts.value = res.data || []
  else toast.error(res.message || '站点账户加载失败')
}

const ensureAccount = () => {
  if (state.accountId != null && accountOptions.value.some(option => option.value === state.accountId)) return true
  const first = accountOptions.value[0]
  state.accountId = first ? first.value : null
  return Boolean(first)
}

const needsMeta = (item) => Boolean(item) && (!item.coverUrl || String(item.coverUrl).includes('www.uaa.com') || !(Number(item.pornRate) > 0))

// 列表接口的封面常被 Cloudflare 挡、pornRate 恒为 0，缺元数据的书走 /uaa-read/enrich 补一次
const enrichItems = async () => {
  const targets = state.items.filter(needsMeta)
  if (!targets.length) return
  try {
    const res = await uaaReadApi.enrich({ novelIds: targets.map(item => item.novelId), accountId: state.accountId })
    if (!res.success) return
    const metaMap = new Map((res.data || []).map(meta => [meta.novelId, meta]))
    state.items = state.items.map(item => {
      const meta = metaMap.get(item.novelId)
      if (!meta) return item
      return { ...item, title: meta.title || item.title, pornRate: meta.pornRate ?? item.pornRate, coverUrl: meta.coverUrl || '' }
    })
  } catch {
    // 富化失败不影响结果展示，卡片回落为占位封面
  }
}

const search = async (options = {}) => {
  const silent = options?.silent === true
  if (state.loading) return
  if (!ensureAccount()) {
    if (!silent) toast.warning('请先在「小说采集 → 站点设置 → 站点账户」新增并启用 UAA 账户')
    return
  }
  state.loading = true
  try {
    const res = await uaaReadApi.search({
      keyword: state.keyword.trim(),
      page: options.page || 1,
      size: state.size,
      accountId: state.accountId
    })
    if (!res.success) throw new Error(res.message || '搜索 UAA 书库失败')
    const data = res.data || {}
    state.items = data.items || []
    state.page = data.page || options.page || 1
    state.totalCount = data.totalCount || 0
    state.totalPage = data.totalPage || 1
    await enrichItems()
  } catch (error) {
    state.items = []
    state.totalCount = 0
    state.totalPage = 1
    if (!silent) toast.error(error.message || '搜索 UAA 书库失败')
  } finally {
    state.loading = false
  }
}

const openBook = async (item) => {
  if (!item?.novelId || state.opening) return
  state.opening = item.novelId
  try {
    const res = await uaaReadApi.catalog({ novelId: item.novelId, accountId: state.accountId })
    if (!res.success) throw new Error(res.message || '进书失败')
    const data = res.data || {}
    toast.success(`已入库：${data.title || item.title || item.novelId}（新增 ${data.createdChapters ?? 0} 章目录）`)
    item.articleId = data.articleId
    item.fetchMode = data.fetchMode || 'LAZY'
    openReader(item)
  } catch (error) {
    toast.error(error.message || '进书失败')
  } finally {
    state.opening = null
  }
}

const openReader = (item) => {
  if (!item?.articleId) return
  const query = state.accountId ? { accountId: state.accountId } : {}
  // 不是从小说库 / 采集页进入，清掉可能残留的返回快照，
  // 避免下次打开小说库时误恢复上一本书的详情抽屉。
  try { sessionStorage.removeItem('cloud.novel-crawler.return-state') } catch {}
  router.push({ name: 'NovelReader', params: { id: item.articleId }, query })
}

const openBookOrRead = (item) => {
  if (!item) return
  if (item.articleId) openReader(item)
  else openBook(item)
}

onMounted(async () => {
  try {
    await fetchAccounts()
  } finally {
    accountsReady.value = true
  }
  if (ensureAccount() && category.value === '小说') await search({ silent: true })
})
</script>
