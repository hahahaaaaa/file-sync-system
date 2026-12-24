<template>
  <section ref="root" class="space-y-4 text-sm [overflow-wrap:anywhere]">
    <GAlert v-if="error" type="error">{{ error }}</GAlert>
    <template v-if="preview">
      <GAlert type="warning">将永久删除 {{ preview.length }} 本书的 {{ count }} 个 Pixiv 重复章，保留 UAA 正文并迁移书签和阅读进度。此操作无法撤销。</GAlert>
      <article v-for="book in preview" :key="book.id" class="g-card p-4">
        <b>{{ book.title }} · #{{ book.id }}</b>
        <div v-for="p in book.pairs" :key="p.duplicateId" class="mt-2 grid gap-2 border-t border-gray-100 pt-2 md:grid-cols-2">
          <span>保留 UAA #{{ p.keepId }} · {{ p.keepTitle }}（{{ p.keepWords }} 字）</span>
          <span :class="{'text-warning-text':p.duplicateWords > p.keepWords}">删除 Pixiv #{{ p.duplicateId }} · {{ p.duplicateTitle }}（{{ p.duplicateWords }} 字）{{ p.duplicateWords>p.keepWords?' · 副本更长':'' }}</span>
        </div>
      </article>
    </template>
    <template v-else>
      <div class="flex flex-wrap items-center justify-between gap-3">
        <div>
          <h3 class="font-semibold">同书跨站章节去重</h3>
          <p class="mt-1 text-xs text-gray-500" role="status">{{ scanning?'检测中':done?'检测完成':'已暂停' }} · 已检查 {{ checked }} 本 · 跳过白名单 {{ skipped }} 本 · 保留 UAA，删除匹配的 Pixiv 章节</p>
        </div>
        <div class="flex flex-wrap gap-2">
          <GButton v-if="scanning" @click="pause = true" :disabled="pause">{{ pause?'正在暂停':'暂停检测' }}</GButton>
          <GButton v-else-if="!done" @click="scan(false)">继续检测</GButton>
          <GButton icon="RefreshCw" :disabled="busy" @click="scan(true)">重新扫描</GButton>
        </div>
      </div>
      <div class="flex flex-wrap gap-2">
        <GButton v-for="(name,i) in labels" :key="name" :type="tab===i?'primary':'secondary'" @click="tab=i">
          {{ name }} ({{ buckets[i].length }})
        </GButton>
      </div>
      <div class="grid items-start gap-4 md:grid-cols-[minmax(250px,31%)_minmax(0,1fr)]">
        <div class="g-card min-w-0" :class="{'max-md:hidden':detail}">
          <div class="space-y-2 p-4">
            <GInput v-model="keyword" clearable placeholder="搜索书名或作者" />
            <GCheckbox v-if="tab===0" :model-value="all" :indeterminate="!all && count>0" :disabled="!visible.length"
              @change="on => visible.forEach(b => selectBook(b,on))">全选本页</GCheckbox>
            <GPagination v-if="filtered.length>50" v-model="page" :total="filtered.length" :page-size="50" layout="prev, next, total" />
          </div>
          <div class="max-h-[56dvh] overflow-y-auto">
            <div v-for="b in visible" :key="b.id" class="flex items-center gap-2 border-t border-gray-100 px-3" :class="{'bg-gray-50':book===b}">
              <GCheckbox v-if="!tab" :model-value="b.pairs.every(p=>p.selected)" :indeterminate="partial(b)"
                :aria-label="'选择'+b.title" @change="on=>selectBook(b,on)" />
              <button class="min-w-0 flex-1 py-3 text-left" @click="show(b)">
                <b>{{ b.title }}</b><span class="mt-1 block text-xs text-gray-500">{{ b.author || '未知作者' }} · #{{ b.id }}
                  {{ !tab ? ' · '+b.pairs.length+' 对' : '' }}</span>
              </button>
            </div>
          </div>
          <GEmpty v-if="!visible.length" :description="scanning?'正在检测…':'暂无匹配作品'" />
        </div>
        <div ref="panel" class="g-card min-w-0 space-y-4 p-4" :class="{'max-md:hidden':!detail}">
          <template v-if="book">
            <div class="flex flex-wrap items-center justify-between gap-2">
              <b>{{ book.title }} · #{{ book.id }}</b>
              <GButton :disabled="busy || !book.bookKey" @click="changeIgnore">{{ tab===2?'恢复排重':'加入排重白名单' }}</GButton>
            </div>
            <small v-if="!book.bookKey">该作品缺少书名和作者排重标识，暂时不能加入白名单。</small>
            <GAlert v-if="tab===1" type="warning">{{ book.problem }}</GAlert>
            <p v-else-if="tab===2">整组已退出作品排重和跨站章节去重。此处仅列出有跨站章节的白名单作品。</p>
            <template v-else>
              <div class="max-h-72 overflow-y-auto rounded-md shadow-border-light">
                <div class="pair sticky top-0 z-10 bg-gray-50 text-xs"><span></span><b>保留 UAA</b><b>删除 Pixiv</b><span>相似度</span></div>
                <div v-for="p in book.pairs" :key="p.duplicateId" class="pair" :class="{'bg-gray-50':p===focus}">
                  <GCheckbox v-model="p.selected" :aria-label="'选择'+p.duplicateTitle" />
                  <button class="col-span-3 grid min-h-11 grid-cols-[1fr_1fr_54px] items-center gap-2 text-left" @click="chapter=p.duplicateId">
                    <span>{{ p.keepTitle }}<small>{{ p.keepWords }} 字</small></span>
                    <span>{{ p.duplicateTitle }}<small>{{ p.duplicateWords }} 字</small></span>
                    <span class="text-xs">{{ percent(p.dice) }}</span>
                  </button>
                </div>
              </div>
              <template v-if="focus">
                <GAlert v-if="focus.duplicateWords>focus.keepWords" type="warning">Pixiv 比保留章多 {{ focus.duplicateWords-focus.keepWords }} 字，请核对差异。</GAlert>
                <p class="text-xs text-gray-500">库内正文节选 · {{ focus.reason==='title_coverage'?'同名，短文覆盖率 '+percent(focus.coverage):'正文相似度 '+percent(focus.dice) }}</p>
                <ChapterExcerpts :sides="sides" />
              </template>
            </template>
          </template>
          <GEmpty v-else description="选择作品查看章节对照" />
        </div>
      </div>
    </template>
    <div class="g-card sticky bottom-0 z-10 flex flex-wrap items-center justify-end gap-2 bg-white p-3 pb-[max(.75rem,env(safe-area-inset-bottom))]">
      <template v-if="preview">
        <GButton :disabled="writing" @click="preview=null">返回核对</GButton>
        <GButton type="danger" :loading="writing" @click="remove">确认删除 {{ count }} 章</GButton>
      </template>
      <template v-else>
        <GButton v-if="detail" class="mr-auto md:!hidden" @click="detail=false">返回列表</GButton>
        <span v-if="!tab" class="mr-auto" :class="{'max-md:hidden':detail}">已选 {{ count }} 章</span>
        <GButton v-if="!tab" type="primary" :disabled="!count || busy" @click="review">预览删除 ({{ count }})</GButton>
        <span v-else class="text-xs text-gray-500">{{ tab===1?'检测或删除失败的作品不会继续删除':'与作品排重共用白名单' }}</span>
      </template>
    </div>
  </section>
</template>

<script setup>
import { computed, ref, onMounted, onUnmounted, watch, nextTick } from 'vue'
import { GAlert, GButton, GCheckbox, GInput, GEmpty, GPagination } from '@/components/ui'
import { novelToolsApi as api } from '@/api/novelTools'
import { confirmDialog } from '@/utils/confirm'
import { toast } from '@/utils/toast'
import ChapterExcerpts from './ChapterExcerpts.vue'

const root=ref(null), panel=ref(null), detail=ref(false)
const labels=['可去重','已阻止','排重白名单']
const books=ref([]), tab=ref(0), keyword=ref(''), page=ref(1)
const selectedId=ref(null), chapter=ref(null), preview=ref(null), error=ref('')
const scanning=ref(false), pause=ref(false), done=ref(false), writing=ref(false)
const busy=computed(()=>scanning.value || writing.value)
const checked=ref(0), skipped=ref(0)
let cursor=0, disposed=false
const buckets=computed(()=>labels.map((_,i)=>books.value.filter(b=>b.status===i)))
const filtered=computed(()=>buckets.value[tab.value].filter(b=>
  [b.title,b.author].join(' ').toLowerCase().includes(keyword.value.trim().toLowerCase())))
const visible=computed(()=>filtered.value.slice((page.value-1)*50,page.value*50))
const book=computed(()=>visible.value.find(b=>b.id===selectedId.value) || visible.value[0])
const focus=computed(()=>book.value?.pairs.find(p=>p.duplicateId===chapter.value) || book.value?.pairs[0])
const sides=computed(()=>[
  {articleId:book.value.id,chapterId:focus.value.keepId,title:focus.value.keepTitle,label:'保留 UAA'},
  {articleId:book.value.id,chapterId:focus.value.duplicateId,title:focus.value.duplicateTitle,label:'删除 Pixiv'}
])
const count=computed(()=>tab.value ? 0 : visible.value.reduce((sum,b)=>sum+b.pairs.filter(p=>p.selected).length,0))
const all=computed(()=>!!visible.value.length && visible.value.every(b=>b.pairs.every(p=>p.selected)))
const partial=b=>b.pairs.some(p=>p.selected) && !b.pairs.every(p=>p.selected)
const selectBook=(b,on)=>b.pairs.forEach(p=>{p.selected=on})
const percent=n=>n==null?'—':Number((n*100).toFixed(1))+'%'
const message=e=>e?.response?.data?.message || e?.message || '请求失败'
async function data(request) {
  const result = await request
  if (!result?.success) throw new Error(result?.message || '请求失败')
  return result.data
}
function show(b) {
  selectedId.value=b.id
  chapter.value=null
  detail.value=window.innerWidth<768
  if (detail.value) nextTick(()=>panel.value.scrollIntoView({block:'start'}))
}
watch([keyword,tab],()=>{page.value=1})
watch([keyword,tab,page],()=>{
  books.value.forEach(b=>selectBook(b,false))
  selectedId.value=null
  detail.value=false
})
async function scan(reset) {
  if (busy.value) return
  if (reset) {
    books.value=[]
    cursor=checked.value=skipped.value=0
    done.value=detail.value=false
    selectedId.value=null
    page.value=1
  }
  scanning.value=true
  pause.value=false
  error.value=''
  try {
    const ignored=new Set((await data(api.ignored())).map(g=>g.bookKey))
    while (!disposed && !pause.value) {
      const candidates=await data(api.chapterCandidates(cursor))
      for (const candidate of candidates) {
        if (disposed || pause.value) return
        if (candidate.id<=cursor) throw new Error('候选目录已变更，请重新扫描')
        const b={...candidate,pairs:[],status:0}
        if (ignored.has(b.bookKey)) {
          b.status=2
          skipped.value++
        } else {
          try {
            const result=await data(api.crossSiteChapters(b.id))
            b.pairs=result.details.map(p=>({...p,selected:false}))
          } catch(e) {
            b.status=1
            b.problem=message(e)
          }
        }
        if (b.status || b.pairs.length) books.value.push(b)
        cursor=b.id
        checked.value++
      }
      if (candidates.length<20) {done.value=true;break}
    }
  } catch(e) {error.value=message(e)}
  finally {scanning.value=false}
}
async function changeIgnore() {
  const b=book.value, ignore=tab.value!==2
  if (busy.value || !b?.bookKey) return
  writing.value=true
  try {
    await confirmDialog('同书名和作者的整组作品将'+(ignore?'退出':'恢复')+'作品合并和跨站章节去重。操作后重新检测。',b.title)
    if (disposed) return
    await data(api.ignore(b.bookKey,ignore))
  } catch(e) {
    if (e!=='cancel') toast.error(message(e))
    return
  } finally {writing.value=false}
  await scan(true)
}
function review() {
  preview.value=visible.value.map(b=>({...b,pairs:b.pairs.filter(p=>p.selected)})).filter(b=>b.pairs.length)
  nextTick(()=>root.value.scrollIntoView({block:'start'}))
}
async function remove() {
  if (writing.value || !preview.value?.length) return
  writing.value=true
  let deleted=0, failed=0
  try {
    for (const b of preview.value) {
      if (disposed) break
      const original=books.value.find(item=>item.id===b.id)
      const pairs=b.pairs.map(({keepId,duplicateId})=>({keepId,duplicateId}))
      try {
        const result=await data(api.crossSiteChapters(b.id,pairs))
        deleted+=result.deleted
        original.pairs=original.pairs.filter(p=>!p.selected)
        if (!original.pairs.length) books.value=books.value.filter(item=>item.id!==b.id)
      } catch(e) {
        original.status=1
        original.problem=message(e)
        failed++
      }
    }
    if (failed) toast.warning('已删除 '+deleted+' 章，'+failed+' 本失败，请查看已阻止')
    else toast.success('已删除 '+deleted+' 个重复章')
    detail.value=false
    page.value=Math.min(page.value,Math.max(1,Math.ceil(filtered.value.length/50)))
  } finally {writing.value=false;preview.value=null}
}
onMounted(()=>scan(true))
onUnmounted(()=>{disposed=true})
</script>

<style scoped>
.pair { display:grid; grid-template-columns:24px minmax(0,1fr) minmax(0,1fr) 54px; gap:8px; align-items:center; padding:8px; border-bottom:1px solid #eee }
.pair small { display:block; font-size:12px; color:#666 }
@media(max-width:767px){.pair{grid-template-columns:44px minmax(0,1fr) minmax(0,1fr) 54px;gap:4px;padding:6px 2px;font-size:12px}}
</style>
