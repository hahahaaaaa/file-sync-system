<template>
  <section class="space-y-4 text-sm [overflow-wrap:anywhere]">
    <div class="flex flex-wrap items-center justify-between gap-3">
      <div>
        <h3 class="font-semibold">书库一致性检查</h3>
        <p class="mt-1 text-xs text-gray-500">检查仅查询本地记录，不修改章节或阅读进度。点击分类查看原因。</p>
      </div>
      <GButton icon="RefreshCw" :loading="loading" @click="verify">重新检查</GButton>
    </div>
    <GAlert v-if="error" type="error">{{ error }}</GAlert>
    <GSpin v-if="loading" text="正在检查书库…" />
    <template v-else-if="report">
      <div class="grid grid-cols-2 gap-3 md:grid-cols-3 xl:grid-cols-6">
        <button v-for="(label,key) in labels" :key="key" :aria-pressed="type===key"
          class="g-card flex min-w-0 flex-col gap-2 p-4 text-left hover:bg-gray-50"
          :class="{'ring-1 ring-gray-900':type===key}" @click="select(key)">
          <span class="text-xs text-gray-600">{{ label }}</span>
          <b class="text-xl tabular-nums">{{ report[key] ?? 0 }}</b>
        </button>
      </div>
      <div class="g-card space-y-3 p-4">
        <div class="flex flex-wrap items-center justify-between gap-2">
          <b>{{ labels[type] }} · {{ report[type] }} 项</b>
          <router-link v-if="type==='duplicateGroups'" class="py-2 text-link" :to="{name:'NovelCrawler',query:{tab:'duplicates'}}">前往作品排重 →</router-link>
        </div>
        <p v-if="type==='duplicateGroups'" class="text-xs text-gray-500">同书名和作者的候选组，已排除白名单 {{ report.ignoredGroups }} 组。是否可合并请在作品排重中核对。</p>
        <GSpin v-if="fetching" text="读取明细…" />
        <GEmpty v-else-if="!rows.length && !error" description="未发现此类异常" />
        <div v-for="(row,i) in rows" :key="i" class="flex flex-wrap items-center justify-between gap-2 border-t border-gray-100 pt-3">
          <div class="min-w-0">
            <p class="font-medium">{{ row.title || '作品不存在或未命名' }} {{ row.articleId ? '#'+row.articleId : '' }}</p>
            <p class="mt-1 text-xs text-gray-600">{{ row.reason }}</p>
          </div>
          <router-link v-if="row.articleId && row.title" class="py-3 text-link" :to="{name:'NovelChapterEditor',params:{id:row.articleId}}">查看章节 →</router-link>
        </div>
        <GPagination v-if="report[type]>30" v-model="page" :total="report[type]" :page-size="30" />
      </div>
    </template>
  </section>
</template>

<script setup>
import { ref, watch, onMounted } from 'vue'
import { GAlert, GButton, GEmpty, GPagination, GSpin } from '@/components/ui'
import { novelToolsApi as api } from '@/api/novelTools'

const labels = {
  duplicateGroups:'重复作品组', chapterNoDuplicateArticles:'重复章号组', progressDangling:'失联进度',
  segmentArticleMismatch:'分段归属异常', articlesMissingBookKey:'缺少排重标识', synopsisSuspectGroups:'疑似梗概组'
}
const report=ref(null), type=ref('duplicateGroups'), page=ref(1), rows=ref([])
const loading=ref(false), fetching=ref(false), error=ref('')
async function data(request) {
  const result = await request
  if (!result?.success) throw new Error(result?.message || '请求失败')
  return result.data
}
function select(key) {
  page.value=1
  type.value=key
}
async function verify() {
  if (loading.value) return
  loading.value=true
  report.value=null
  error.value=''
  try {
    report.value=await data(api.verify())
    select(Object.keys(labels).find(key=>report.value[key]>0) || 'duplicateGroups')
  } catch(e) {error.value=e?.message || '检查失败'}
  finally {loading.value=false}
}
watch([report,type,page],async ([result,key,n],_,cleanup)=>{
  let stale=false
  cleanup(()=>{ stale=true })
  rows.value=[]
  fetching.value=false
  if (!result) return
  error.value=''
  if (!result[key]) return
  if (key==='duplicateGroups') {
    rows.value=result.duplicateBookKeys.slice((n-1)*30,n*30).map(k=>({
      title:k.replace('\u001f',' · '),reason:'同一排重标识对应多份作品'
    }))
    return
  }
  fetching.value=true
  try {
    const issues=await data(api.issues(key,n))
    if (!stale) rows.value=issues
  } catch(e) {if (!stale) error.value=e?.message || '明细加载失败'}
  finally {if (!stale) fetching.value=false}
})
onMounted(verify)
</script>
