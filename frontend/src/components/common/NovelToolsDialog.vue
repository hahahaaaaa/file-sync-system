<template>
  <GDialog v-model="open" :title="title" width="760px" z-index-class="z-[110]" :close-on-overlay="!busy" @close="emit('close')">
    <div class="space-y-4 text-sm text-gray-900">
      <GAlert v-if="error" type="error">{{ error }}</GAlert>
      <template v-if="mode === 'structure' && preview">
        <h3 class="font-medium">{{ preview.title }}</h3>
        <p v-if="preview.message">{{ preview.message }}</p>
        <template v-else>
          <GAlert type="warning">将 {{ preview.chaptersToDrop }} 个章节的文字并入简介或简介附录并删除这些章节，保留
            {{ preview.remainingChapters }} 章。{{ preview.progressAffected }} 条进度将移至相邻章节。</GAlert>
          <p v-if="preview.blocked" class="text-error-text">已阻止执行 · {{ preview.warnings.slice(0, 3).join('；') }}</p>
          <p v-for="g in preview.synopsisGroups" :key="g.sourceThread">
            来源帖 {{ g.sourceThread }} · {{ g.chapters }} 章 · 平均 {{ g.avgWords }} 字
          </p>
          <p class="whitespace-pre-wrap break-words rounded-md bg-gray-50 p-3">{{ preview.preview }}</p>
          <details open>
            <summary class="cursor-pointer font-medium">待移除章节</summary>
            <p v-for="c in preview.droppedChapters" :key="c.id" class="py-1 text-gray-600">#{{ c.id }} · {{ c.title }} · {{ c.words }} 字</p>
          </details>
        </template>
      </template>
      <template v-if="mode === 'order'">
        <p class="text-gray-500">{{ staged ? '仅可调整同一阶段内的顺序。精确文本须长度相同。' : '按列表从上到下执行。调整后保存，下一次加载规则时生效。' }}</p>
        <div v-for="(row, i) in ordered" :key="row.id" class="flex items-center gap-2 border-b border-gray-100 py-1">
          <span class="w-7 text-gray-500">{{ i + 1 }}</span>
          <div class="min-w-0 flex-1">
            <div class="truncate">{{ row.name }}</div>
            <div class="truncate text-xs text-gray-500">{{ row.pattern || row.rule }}</div>
          </div>
          <GButton size="small" :disabled="busy || !sameGroup(i, i - 1)" @click="move(i, groupStart(i))">置顶</GButton>
          <GButton size="small" :disabled="busy || !sameGroup(i, i - 1)" @click="move(i, i - 1)">上移</GButton>
          <GButton size="small" :disabled="busy || !sameGroup(i, i + 1)" @click="move(i, i + 1)">下移</GButton>
        </div>
      </template>
      <p v-if="busy" class="text-gray-500" role="status">正在处理…</p>
    </div>
    <template #footer>
      <div class="flex flex-wrap items-center justify-end gap-2">
        <GButton v-if="mode === 'structure'" type="primary" :disabled="busy || !preview?.changed || preview.blocked" @click="run(applyStructure)">确认重组</GButton>
        <GButton v-if="mode === 'order'" type="primary" :disabled="busy" @click="run(saveOrder)">保存顺序</GButton>
      </div>
    </template>
  </GDialog>
</template>

<script setup>
import { onMounted, ref } from 'vue'
import { GAlert, GButton, GDialog } from '@/components/ui'
import { novelToolsApi as api } from '@/api/novelTools'
import { confirmDialog } from '@/utils/confirm'
import { toast } from '@/utils/toast'

const props = defineProps({
  mode: { type: String, required: true },
  articleId: [Number, String],
  ruleType: String,
  rules: { type: Array, default: () => [] }
})
const emit = defineEmits(['close', 'changed'])
const open = ref(true)
const busy = ref(false)
const error = ref('')
const title = { structure: '结构重组预览', order: '调整规则顺序' }[props.mode]

async function run(action) {
  if (busy.value) return
  error.value = ''
  busy.value = true
  try {
    await action()
  } catch (e) {
    if (e !== 'cancel' && e !== 'close') error.value = e?.response?.data?.message || e?.message || '操作失败，请重试'
  } finally {
    busy.value = false
  }
}
async function data(request) {
  const result = await request
  if (!result?.success) throw new Error(result?.message || '请求失败')
  return result.data
}

const preview = ref(null)
async function applyStructure() {
  await confirmDialog('将删除预览中的章节并重排目录。请确认这些内容均为简介、梗概或目录。此操作无法撤销。', '确认重组')
  if (!open.value) return
  await data(api.reassemble(props.articleId, preview.value.previewId))
  toast.success('目录已重组')
  emit('changed')
  emit('close')
}

const ordered = ref(props.rules.slice())
const staged = props.ruleType === 'replace'
function sameGroup(i, j) {
  const a = ordered.value[i]
  const b = ordered.value[j]
  return Boolean(a && b && (!staged || (a.effectiveStage === b.effectiveStage &&
    (a.effectiveStage !== 'LITERAL' || Array.from(a.pattern).length === Array.from(b.pattern).length))))
}
function groupStart(i) {
  while (sameGroup(i, i - 1)) i--
  return i
}
function move(from, to) {
  const [row] = ordered.value.splice(from, 1)
  ordered.value.splice(to, 0, row)
}
async function saveOrder() {
  // 把组内换位映射回原手动序号，保留其它组在旧模式下的位置。
  const rows = staged
    ? ordered.value.map((row, i) => ({ ...row, slot: props.rules[i].order })).sort((a, b) => a.slot - b.slot)
    : ordered.value
  await data(api.reorder(props.ruleType, rows))
  toast.success('规则顺序已保存')
  emit('changed')
  emit('close')
}

onMounted(() => {
  if (props.mode === 'structure') run(async () => { preview.value = await data(api.preview(props.articleId)) })
})
</script>
