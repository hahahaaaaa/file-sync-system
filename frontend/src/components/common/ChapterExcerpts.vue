<template>
  <div class="grid gap-3 text-sm md:grid-cols-2">
    <div v-for="(side,i) in sides" :key="side.chapterId || i" class="min-w-0 [overflow-wrap:anywhere]">
      <small class="text-gray-500">{{ side.label }} · {{ side.title || '—' }}</small>
      <p class="mt-2 max-h-60 overflow-y-auto whitespace-pre-wrap leading-7"><template v-for="(part,j) in passages[i]" :key="j"><mark v-if="part.diff">{{ part.text }}</mark><template v-else>{{ part.text }}</template></template></p>
    </div>
  </div>
</template>

<script setup>
import { ref, watch } from 'vue'
import { novelToolsApi as api } from '@/api/novelTools'
const props = defineProps({ sides: { type: Array, required: true } })
const message = e => e?.message || '正文读取失败'
async function data(request) {
  const result = await request
  if (!result?.success) throw new Error(result?.message || '请求失败')
  return result.data
}

// 只标出节选中首尾公共部分之间的差异区间，纯文本渲染。
function highlight(a,b) {
  if (!a || !b || a===b) return [a,b].map(text => [{text:text || '暂无已缓存正文'}])
  const left=Array.from(a), right=Array.from(b)
  const length=Math.min(left.length,right.length)
  let start=0,end=0
  while(start<length && left[start]===right[start]) start++
  while(start+end<length && left.at(-1-end)===right.at(-1-end)) end++
  return [left,right].map(chars => [
    {text:chars.slice(0,start).join('')},
    {text:chars.slice(start,chars.length-end).join(''),diff:true},
    {text:chars.slice(chars.length-end).join('')}
  ])
}
const passages = ref([[],[]])
watch(() => props.sides, async (chapters,_,cleanup) => {
  let stale=false
  cleanup(() => { stale=true })
  passages.value = [[{text:'读取中…'}],[{text:'读取中…'}]]
  const texts=await Promise.allSettled(chapters.map(c => c.chapterId ? data(api.excerpt(c.articleId,c.chapterId)) : null))
  if (stale) return
  const parts=highlight(texts[0].value,texts[1].value)
  passages.value = parts.map((part,i) => !chapters[i].chapterId ? [{text:'此版本无对应章节'}]
    : texts[i].status==='rejected' ? [{text:message(texts[i].reason)}] : part)
}, { immediate:true })
</script>
<style scoped>
mark { background:#fff0bf; color:inherit }
</style>
