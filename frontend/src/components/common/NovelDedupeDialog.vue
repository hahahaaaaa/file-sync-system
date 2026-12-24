<template>
  <section class="min-w-0 space-y-4">
    <div ref="workspace" class="review space-y-4 text-sm text-gray-900">
      <GAlert v-if="error" type="error">{{ error }}</GAlert>
      <template v-if="review">
        <GAlert :type="review.failures.length ? 'warning' : 'info'">
          {{ review.dryRun ? '预览合并，尚未写入' : '合并结果' }} · {{ review.groups.length }} 组 · 移入 {{ review.chaptersMoved }} 章 ·
          替换 {{ review.chaptersReplaced }} 章 · 去重 {{ review.chaptersDropped }} 章 · 失败 {{ review.failures.length }} 组
        </GAlert>
        <p v-if="review.dryRun">确认后将删除已合并的副本，无法撤销。受阻副本不会合并。</p>
        <p v-for="f in review.failures" :key="f.bookKey" class="text-error-text">{{ readable(f.bookKey) }} · {{ f.error }}</p>
        <article v-for="group in review.groups" :key="group.bookKey" class="g-card space-y-2 p-4">
          <b>{{ readable(group.bookKey) }}</b>
          <div v-for="r in group.results.filter(x => !x.blocked)" :key="r.mergedId">
            副本 #{{ r.mergedId }} → 主记录 #{{ r.canonicalId }} · 移入 {{ r.chaptersMoved }} · 替换 {{ r.chaptersReplaced }} ·
            去重 {{ r.chaptersDropped }} · 收藏 {{ r.favoritesAffected }} · 进度 {{ r.progressAffected }}
          </div>
        </article>
      </template>
      <template v-else-if="whitelist">
        <h3 class="font-semibold">{{ restoring ? '恢复排重' : '加入排重白名单' }} · {{ whitelist.length }} 组</h3>
        <p>{{ restoring ? '恢复后重新检查，仍有风险的副本会列入已阻止。' : '整组退出自动排重及合并，包含受阻副本。可在排重白名单中恢复，不改变采集黑白名单。' }}</p>
        <div v-for="g in whitelist" :key="g.bookKey" class="g-card space-y-1 p-3">
          <b>{{ readable(g.bookKey) }}</b>
          <p v-for="a in g.articles" :key="a.id">{{ a.title }} · {{ a.siteCode }} #{{ a.id }}</p>
          <p v-if="g.problem" class="text-error-text">{{ g.problem }}</p>
        </div>
      </template>
      <template v-else>
        <div class="flex flex-wrap items-center justify-between gap-2">
          <div class="flex max-w-full gap-4 overflow-x-auto" aria-label="排重状态">
            <button v-for="(name,i) in labels" :key="name" type="button" :aria-pressed="tab === i" class="tab"
              @click="switchTab(i)">{{ name }} <span>{{ buckets[i].length }}</span></button>
          </div>
          <div class="flex flex-wrap items-center gap-2">
            <span v-if="scanning" role="status" class="text-gray-500">正在检查 {{ progress }}</span>
            <GButton icon="RefreshCw" :disabled="scanning" @click="scan()">重新扫描</GButton>
          </div>
        </div>
        <details v-if="failures.length" class="rounded-md bg-gray-50 p-3">
          <summary class="cursor-pointer">{{ failures.length }} 组检查失败，展开查看</summary>
          <p v-for="f in failures" :key="f.bookKey">{{ readable(f.bookKey) }} · {{ f.error }}</p>
          <GButton :disabled="scanning" @click="scan()">重试扫描</GButton>
        </details>
        <div class="grid items-start gap-4 md:grid-cols-[minmax(255px,31%)_minmax(0,1fr)]">
          <section class="g-card min-w-0" :class="{'max-md:hidden':mobileDetail}">
            <div class="space-y-3 p-4">
              <GInput v-model="search" placeholder="搜索书名或作者" clearable />
              <div class="flex flex-wrap items-center justify-between gap-2">
                <GCheckbox :model-value="!!pageRows.length && selected.length === pageRows.length"
                  :indeterminate="selected.length > 0 && selected.length < pageRows.length" :disabled="!pageRows.length"
                  @change="on => selected = on ? pageRows.map(g => g.bookKey) : []">全选本页</GCheckbox>
                <small>共 {{ filtered.length }} 组</small>
              </div>
              <div v-if="filtered.length > 50" class="pager">
                <GButton :disabled="page === 1" @click="page--">上一页</GButton>{{ page }}/{{ Math.ceil(filtered.length/50) }}
                <GButton :disabled="page * 50 >= filtered.length" @click="page++">下一页</GButton>
              </div>
            </div>
            <div ref="list" class="md:max-h-[55dvh] md:overflow-y-auto">
              <div v-for="g in pageRows" :key="g.bookKey" class="group-row" :class="{active: current?.bookKey === g.bookKey}">
                <GCheckbox :model-value="selected.includes(g.bookKey)" :aria-label="'选择'+readable(g.bookKey)"
                  @change="on => toggle(g.bookKey,on)" />
                <button class="min-w-0 flex-1 py-3 text-left" @click="show(g)">
                  <span class="flex items-center justify-between gap-2">
                    <b>{{ article(g,g.canonicalId)?.title || readable(g.bookKey) }}</b>
                    <span class="shrink-0 text-xs">{{ tab === 2 ? '已排除' : g.items.length > 1 ? g.items.length+' 个副本' : percent(g.items[0]?.coverage) }}</span>
                  </span>
                  <small class="mt-1 block">{{ article(g,g.canonicalId)?.author }} {{ summary(g) }}</small>
                </button>
              </div>
              <GEmpty v-if="!pageRows.length" :description="scanning ? '正在检查作品…' : '暂无匹配作品'" />
            </div>
          </section>
          <section ref="detail" class="g-card min-w-0 space-y-4 p-5 max-md:p-3" :class="{'max-md:hidden':!mobileDetail}">
            <GEmpty v-if="!current" description="暂无可对照的作品" />
            <template v-else>
              <div class="flex flex-wrap items-center justify-between gap-2">
                <h3 class="text-base font-semibold">{{ readable(current.bookKey) }}</h3>
                <span class="badge" :class="{warn:tab===1}">{{ labels[tab] }} {{ pair ? '· 覆盖率 '+percent(pair.coverage) : '' }}</span>
              </div>
              <template v-if="tab===2">
                <p>{{ current.reason || '同名不同书' }} · 整组已退出自动排重和合并。</p>
                <p v-for="a in current.articles" :key="a.id">{{ a.title }} · {{ a.siteCode }} #{{ a.id }}</p>
              </template>
              <template v-else-if="pair">
                <div v-if="current.items.length>1" class="flex flex-wrap gap-2">
                  <GButton v-for="r in current.items" :key="r.mergedId" :type="pair === r ? 'primary' : 'default'"
                    @click="copyId=r.mergedId">副本 #{{ r.mergedId }}</GButton>
                </div>
                <div class="grid gap-3 lg:grid-cols-2">
                  <div v-for="(a,i) in sides" :key="a.id" class="flex min-w-0 items-center gap-3 rounded-md p-3 shadow-border-light">
                    <div class="cover" :class="{'copy':i}">{{ a.title?.slice(0,5) }}</div>
                    <div><b>{{ i?'副本':'主记录' }}</b> · {{ a.siteCode }} #{{ a.id }}
                      <small class="block">{{ a.title }}</small><small>{{ a.chapters }} 章 · {{ a.words }} 字</small></div>
                  </div>
                </div>
                <div class="rounded-md bg-gray-50 p-3" :class="{warn:pair.blocked}">
                  <template v-if="pair.blocked">已阻止 · {{ pair.blockedReason }}。{{ advice(pair.blockedReason) }}</template>
                  <template v-else>预计移入 {{ pair.chaptersMoved }} 章 · 替换 {{ pair.chaptersReplaced }} 章 · 去重 {{ pair.chaptersDropped }} 章</template>
                </div>
                <div class="flex flex-wrap items-center justify-between gap-2">
                  <b>章节对照</b><GCheckbox v-model="onlyUnique">只看单方独有</GCheckbox>
                </div>
                <p v-if="loading">正在读取章节…</p>
                <GAlert v-else-if="compareError" type="warning">{{ compareError }}</GAlert>
                <GEmpty v-else-if="!rows.length" description="暂无符合条件的章节" />
                <template v-else>
                  <div class="rounded-md shadow-border-light">
                    <div ref="table" class="max-h-60 overflow-y-auto">
                      <div class="chapter sticky top-0 bg-gray-50 text-xs"><span>主记录</span><span>副本</span><span>相似度</span><span>处理</span></div>
                      <button v-for="(row,i) in rows" :key="i" class="chapter" :class="{active: row===focus}" @click="focus=row">
                        <span v-for="(c,j) in [row.main,row.copy]" :key="j">{{ c ? c.title || '#'+c.id : '—' }}
                          <small v-if="c" class="block">{{ c.words ?? '—' }} 字</small></span>
                        <span>{{ percent(row.dice) }}</span><span>{{ pair.blocked ? '跳过' : actions[row.action] }}</span>
                      </button>
                    </div>
                  </div>
                  <div v-if="total>30" class="pager"><GButton :disabled="chapterPage===1" @click="chapterPage--">上一页</GButton>
                    {{ chapterPage }}/{{ Math.ceil(total/30) }}<GButton :disabled="chapterPage*30>=total" @click="chapterPage++">下一页</GButton></div>
                  <template v-if="focus">
                    <div class="flex flex-wrap justify-between gap-2"><b>正文预览</b><small>{{ reasons[focus.reason] || '单方独有' }} · 库内节选，最多 1200 字</small></div>
                    <ChapterExcerpts :sides="excerptSides" />
                  </template>
                </template>
              </template>
              <div class="flex flex-wrap gap-2">
                <GButton :class="{'max-md:hidden':tab!==0}" :disabled="scanning" @click="askWhitelist([current])">{{ tab===2?'恢复排重':'加入排重白名单' }}</GButton>
                <GButton v-if="tab===0" class="max-md:hidden" :disabled="scanning" @click="preview([current])">预览本组合并</GButton>
              </div>
            </template>
          </section>
        </div>
      </template>
    </div>
    <div class="g-card sticky bottom-0 z-10 flex flex-wrap items-center justify-end gap-2 bg-white p-3 pb-[max(.75rem,env(safe-area-inset-bottom))] text-sm">
      <template v-if="review || whitelist">
        <GButton :disabled="writing" @click="back">返回列表</GButton>
        <GButton v-if="whitelist" type="primary" :loading="writing" @click="saveWhitelist">{{ restoring?'确认恢复':'确认加入白名单' }}</GButton>
        <GButton v-else-if="review.dryRun" type="primary" :loading="writing" @click="commit">确认合并</GButton>
      </template>
      <template v-else>
        <span class="mr-auto text-sm" :class="{'max-md:hidden':mobileDetail}">已选 {{ selected.length }} 组</span>
        <GButton v-if="mobileDetail" class="md:!hidden" @click="returnToList">返回列表</GButton>
        <template v-if="!mobileDetail || !isMobile">
        <GButton :disabled="!selected.length || scanning" @click="askWhitelist(selection)">{{ tab===2?'恢复排重':'加入白名单' }}</GButton>
        <GButton v-if="!tab" type="primary" :disabled="scanning || !selected.length" @click="preview(selection)">预览合并</GButton>
        </template>
        <template v-else-if="current">
          <GButton v-if="tab===0" type="primary" :disabled="scanning" @click="preview([current])">预览本组合并</GButton>
          <GButton v-else :disabled="scanning" @click="askWhitelist([current])">{{ tab===2?'恢复排重':'加入排重白名单' }}</GButton>
        </template>
      </template>
    </div>
  </section>
</template>

<script setup>
import { computed, nextTick, onMounted, onUnmounted, ref, watch } from 'vue'
import { GAlert, GButton, GCheckbox, GEmpty, GInput } from '@/components/ui'
import { novelToolsApi as api } from '@/api/novelTools'
import { toast } from '@/utils/toast'
import ChapterExcerpts from './ChapterExcerpts.vue'
import { useIsMobile } from '@/composables/useIsMobile'

const labels = ['可合并','已阻止','排重白名单']
const actions = { MOVE:'移入', KEEP:'保留', DROP:'去重', REPLACE:'替换' }
const reasons = { chapter_key:'章名与章号规则', content_hash:'正文哈希一致', source_id:'来源 ID 一致',
  content_dice:'正文相似', title_coverage:'同名且短文覆盖率达标' }
const readable = key => key.replace('\u001f',' · ')
const percent = n => n == null ? '—' : Number((n*100).toFixed(1))+'%'
const article = (group,id) => group.articles?.find(a => a.id===id)
const message = e => e?.response?.data?.message || e?.message || '请求失败，请重试'
const advice = reason => reason?.includes('覆盖率') ? '请核对正文，确认同名不同书后可加入排重白名单。'
  : reason?.includes('追更') ? '如需合并，请先核对追更订阅。' : '请核对双方目录后重新扫描。'
const summary = g => {
  if (tab.value===2) return g.reason || '已排除'
  if (tab.value===1) return ' · '+g.items[0].blockedReason
  const ids = [g.canonicalId, ...g.items.map(r => r.mergedId)]
  return ' · '+ids.map(id => article(g,id)?.chapters+' 章').join(' / ')
}
async function data(request) {
  const result = await request
  if (!result?.success) throw new Error(result?.message || '请求失败')
  return result.data
}

const tab = ref(0), page = ref(1), search = ref(''), list = ref(null)
const workspace = ref(null), detail = ref(null), isMobile = useIsMobile()
let listOffset = 0
function scrollBody(top) {
  nextTick(() => workspace.value?.closest('main')?.scrollTo({top}))
}
function returnToList() {
  mobileDetail.value=false
  scrollBody(listOffset)
}
const mobileDetail = ref(false), currentKey = ref(''), copyId = ref(null)
const selected = ref([]), buckets = ref([[],[],[]]), failures = ref([])
const scanning = ref(false), progress = ref(''), error = ref('')
const writing = ref(false), review = ref(null), whitelist = ref(null), restoring = ref(false)
const filtered = computed(() => buckets.value[tab.value].filter(g =>
  [readable(g.bookKey), ...(g.articles || []).map(a => [a.title,a.author].join(' '))]
    .some(text => text.toLowerCase().includes(search.value.trim().toLowerCase()))))
const pageRows = computed(() => filtered.value.slice((page.value-1)*50,page.value*50))
const selection = computed(() => pageRows.value.filter(g => selected.value.includes(g.bookKey)))
const current = computed(() => pageRows.value.find(g => g.bookKey===currentKey.value) || pageRows.value[0])
const pair = computed(() => current.value?.items?.find(r => r.mergedId===copyId.value) || current.value?.items?.[0])
const sides = computed(() => pair.value ? [pair.value.canonicalId,pair.value.mergedId].map(id =>
  article(current.value,id) || {id}) : [])
function toggle(key,on) {
  selected.value = on ? [...selected.value,key] : selected.value.filter(k => k!==key)
}
function clearSelection() {
  mobileDetail.value = false
  selected.value = []
  currentKey.value = ''
  copyId.value = null
  if (list.value) list.value.scrollTop = 0
}
function switchTab(i) {
  tab.value = i
  search.value = ''
  page.value = 1
  clearSelection()
}
function show(g) {
  listOffset=workspace.value?.closest('main')?.scrollTop || 0
  currentKey.value = g.bookKey
  copyId.value = null
  mobileDetail.value = window.innerWidth < 768
  if (isMobile.value) nextTick(() => detail.value?.scrollIntoView({block:'start'}))
}
watch(search, () => { page.value=1; clearSelection() })
watch(isMobile, mobile => { if (!mobile) mobileDetail.value=false })
watch(page, clearSelection)

let disposed = false
onUnmounted(() => { disposed=true })
onMounted(scan)
async function scan() {
  if (scanning.value) return
  scanning.value = true
  error.value = ''
  progress.value = '…'
  clearSelection()
  page.value = 1
  buckets.value = [[],[],[]]
  failures.value = []
  try {
    const [groups, ignored] = await Promise.all([data(api.scan()),data(api.ignored())])
    const byKey = new Map(groups.map(g => [g.bookKey,g]))
    const excluded = new Set(ignored.map(g => g.bookKey))
    buckets.value[2] = ignored.map(g => ({...byKey.get(g.bookKey), ...g}))
    const pending = groups.filter(g => !g.ignored && !excluded.has(g.bookKey))
    for (let start=0; start<pending.length && !disposed; start+=50) {
      const keys = pending.slice(start,start+50).map(g => g.bookKey)
      progress.value = start+' / '+pending.length
      try {
        const report = await data(api.merge(keys))
        failures.value.push(...report.failures)
        for (const group of report.groups) {
          const original = byKey.get(group.bookKey)
          if (!group.results.length || !group.previewId || group.results.some(r =>
            !article(original,r.canonicalId) || !article(original,r.mergedId))) {
            failures.value.push({bookKey:group.bookKey,error:'作品已变化，请重新扫描'})
            continue
          }
          for (const index of [0,1]) {
            const items = group.results.filter(r => Boolean(r.blocked)===Boolean(index))
            if (items.length) buckets.value[index].push({...original, items, previewId:group.previewId})
          }
        }
      } catch (e) {
        failures.value.push(...keys.map(bookKey => ({bookKey,error:message(e)})))
      }
    }
  } catch(e) { error.value = message(e) }
  finally { scanning.value = false }
}

const rows = ref([]), total = ref(0), focus = ref(null), table = ref(null)
const loading = ref(false), compareError = ref(''), chapterPage = ref(1), onlyUnique = ref(false)
watch(pair, () => { onlyUnique.value=false; chapterPage.value=1 })
watch(onlyUnique, () => { chapterPage.value=1 })
watch([pair,chapterPage,onlyUnique],async ([item,number,unique],_,cleanup) => {
  let stale = false
  cleanup(() => { stale=true })
  focus.value = null
  rows.value = []
  compareError.value = ''
  loading.value = Boolean(item)
  if (!item) return
  try {
    const result = await data(api.compare({mainId:item.canonicalId,copyId:item.mergedId,
      version:item.chapterVersion,page:number,onlyUnique:unique}))
    if (stale) return
    total.value = result.total
    rows.value = result.rows
    focus.value = rows.value[0]
    await nextTick()
    if (table.value) table.value.scrollTop=0
  } catch (e) { if (!stale) compareError.value=message(e) }
  finally { if (!stale) loading.value=false }
})

const excerptSides = computed(() => [focus.value?.main, focus.value?.copy].map((chapter,i) => ({
  label:i ? '副本' : '主记录', title:chapter?.title, chapterId:chapter?.id, articleId:sides.value[i]?.id
})))

function askWhitelist(groups) {
  scrollBody(0)
  restoring.value = tab.value===2
  whitelist.value = groups.map(g => ({...g,problem:''}))
}
async function saveWhitelist() {
  if (writing.value) return
  writing.value = true
  const failed=[]
  for (const g of whitelist.value) {
    if (disposed) break
    try { await data(api.ignore(g.bookKey,!restoring.value)) }
    catch(e) { failed.push({...g,problem:message(e)}) }
  }
  writing.value=false
  if (disposed) return
  if (failed.length) {
    whitelist.value=failed
    toast.warning('以下作品处理失败，可重试')
  } else {
    toast.success(restoring.value?'已恢复排重':'已加入排重白名单')
    whitelist.value=null
    await scan()
  }
}
function preview(groups) {
  scrollBody(0)
  const items=groups.flatMap(g => g.items)
  const sum=key => items.reduce((n,r) => n+r[key],0)
  review.value={dryRun:true,failures:[],groups:groups.map(g => ({
    bookKey:g.bookKey,previewId:g.previewId,results:g.items
  })), chaptersMoved:sum('chaptersMoved'),chaptersReplaced:sum('chaptersReplaced'),chaptersDropped:sum('chaptersDropped')}
}
async function commit() {
  if (writing.value || !review.value?.dryRun) return
  const groups=review.value.groups
  if (!groups.length || groups.some(g => !g.previewId)) return
  writing.value=true
  try {
    const versions=Object.fromEntries(groups.map(g => [g.bookKey,g.previewId]))
    review.value=await data(api.merge(groups.map(g => g.bookKey),versions))
  } catch(e) {
    review.value=null
    await scan()
    error.value=message(e)+'，请核对重新扫描结果'
  } finally { writing.value=false }
}
function back() {
  const refresh=whitelist.value?.some(g => g.problem) || review.value?.dryRun===false
  whitelist.value=null
  review.value=null
  if (refresh) scan()
}
</script>

<style scoped>
.review { overflow-wrap:anywhere }
.review small { color:#666; font-size:12px }
.tab { flex:none; border-bottom:2px solid transparent; color:#666; padding:10px 0 }
.tab[aria-pressed=true] { color:#171717; border-color:currentColor; font-weight:600 }
.tab span,.badge { font-size:12px; border-radius:5px; padding:3px 7px; background:#f2f2f2 }
.tab[aria-pressed=true] span { background:#171717; color:white }
.warn { background:#fff6df; color:#875600 }
.pager,.group-row { display:flex; align-items:center; justify-content:space-between; gap:8px; flex-wrap:wrap }
.group-row { padding:0 14px; border-top:1px solid #eee; flex-wrap:nowrap }
.group-row.active { box-shadow:inset 3px 0 #171717 }
.cover { flex:none; width:48px; height:72px; display:grid; place-items:center; writing-mode:vertical-rl; background:#365553; color:white; border-radius:2px 5px 5px 2px; box-shadow:inset 4px 0 #0002; font-size:12px }
.cover.copy { background:#675c53 }
.chapter { display:grid; grid-template-columns:minmax(0,1fr) minmax(0,1fr) 60px 46px; gap:8px; align-items:center; padding:10px; width:100%; text-align:left; border-bottom:1px solid #eee }
.active,.group-row:hover,.chapter:hover { background:#f5f5f5 }
@media(max-width:767px) {
  .chapter { grid-template-columns:minmax(0,1fr) minmax(0,1fr) 46px 32px; gap:4px; font-size:12px; padding:8px 4px }
  .review :deep(button) { min-height:44px }
}
</style>
