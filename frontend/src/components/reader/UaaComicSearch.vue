<template>
    <div class="rounded-md bg-blue-50 px-4 py-3 text-sm text-blue-800">
      搜索和目录不扣额度。缓存漫画每话使用 1 章 UAA 额度，与小说共用。已缓存内容可直接阅读。
    </div>
    <UaaSearchResults comic v-model:account-id="accountId" v-model:keyword="state.keyword"
      v-model:view-mode="viewMode" :state="state" :account-options="accounts"
      @search="search" @open="openComic">
      <GAlert v-if="error" type="error" class="mb-3">{{ error }}</GAlert>
    </UaaSearchResults>
</template>

<script setup>
import { onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { GAlert } from '@/components/ui'
import { comicApi } from '@/api/comic'
import UaaSearchResults from './UaaSearchResults.vue'

const props = defineProps({ accounts: { type: Array, required: true } })
const accountId = defineModel('accountId')
const viewMode = defineModel('viewMode')
const router = useRouter()
const state = reactive({
  keyword: '', loading: false, opening: null, items: [],
  page: 1, size: 20, totalCount: 0, totalPage: 1
})
const error = ref('')
let query = ''

async function discover(params, apply) {
  if (state.loading || state.opening || !props.accounts.length) return
  state.loading = true
  error.value = ''
  try {
    const result = await comicApi.discovery({ ...params, accountId: accountId.value || undefined })
    if (!result?.success || !result.data?.data) throw new Error(result?.message || '漫画查询失败')
    apply(result.data.data)
  } catch (e) {
    error.value = e?.response?.data?.message || e.message || '漫画查询失败'
  } finally {
    state.loading = false
    state.opening = null
  }
}

function search(page) {
  const keyword = page === 1 ? state.keyword.trim() : query
  discover({ keyword, page, size: state.size }, data => {
    query = keyword
    state.items = data.items || []
    state.page = Number(data.currentPage) || page
    state.totalCount = Number(data.totalCount) || 0
    state.totalPage = Number(data.totalPage) || Math.ceil(state.totalCount / state.size)
      || (state.items.length === state.size ? page + 1 : page)
  })
}

async function openComic({ comicId }) {
  if (state.loading || state.opening) return
  if (!comicId) return (error.value = '该漫画缺少作品 ID')
  state.opening = comicId
  error.value = ''
  try {
    const query = accountId.value ? { accountId: accountId.value } : {}
    const result = await comicApi.catalog({ comicId, ...query })
    if (!result?.success || !result.data?.articleId) throw new Error(result?.message || '漫画入库失败')
    try { sessionStorage.removeItem('cloud.novel-crawler.return-state') } catch {}
    await router.push({ name: 'NovelReader', params: { id: result.data.articleId }, query })
  } catch (e) {
    error.value = e?.response?.data?.message || e.message || '漫画入库失败'
  } finally {
    state.opening = null
  }
}


onMounted(() => search(1))
</script>
