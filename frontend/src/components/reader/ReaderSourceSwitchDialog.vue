<template>
  <!-- §4.2 换源弹层：在已启用书源中搜同书，切换后重加载章节正文 -->
  <GDialog v-model="visible" title="换源" width="520px">
    <div class="grid gap-3">
      <p class="text-xs leading-relaxed text-gray-500">
        在已启用 reader 引擎的书源里搜同书；8 秒预算内返回候选，慢源不阻塞。切换后更新书源与章节地址，
        正文按需重新抓取，章节行与阅读进度保留。
      </p>
      <div class="flex flex-col items-stretch gap-2 sm:flex-row sm:items-center">
        <div class="min-w-0 flex-1"><GInput v-model="keyword" clearable placeholder="书名关键字" @keyup.enter="loadCandidates" /></div>
        <GButton class="w-full shrink-0 sm:w-auto" icon="Search" :loading="loading" @click="loadCandidates">搜索</GButton>
      </div>
      <div v-if="error" class="rounded-md bg-amber-50 px-3 py-2 text-xs text-amber-800">{{ error }}</div>
      <div class="grid max-h-[46vh] gap-2 overflow-y-auto">
        <div
          v-for="item in candidates"
          :key="item.bookSourceId"
          class="rounded-md border border-gray-100 p-3"
        >
          <div class="flex items-center justify-between gap-2">
            <span class="truncate text-sm font-medium text-gray-900">{{ item.bookSourceName || `书源 #${item.bookSourceId}` }}</span>
            <GTag v-if="item.current" type="success">当前</GTag>
            <GTag v-else-if="!item.matched" type="warning">未匹配</GTag>
          </div>
          <p class="mt-1 truncate text-xs text-gray-500">
            {{ item.name || item.error || '无匹配结果' }}
            <span v-if="item.author"> · {{ item.author }}</span>
            <span v-if="item.chapterCount"> · {{ item.chapterCount }} 条结果</span>
            <span v-if="item.respondTimeMs != null"> · {{ item.respondTimeMs }}ms</span>
          </p>
          <GButton
            size="small"
            class="mt-2 w-full sm:w-auto"
            :disabled="item.current || applying || !item.bookUrl"
            @click="applySwitch(item)"
          >切换到此源</GButton>
        </div>
        <GEmpty v-if="!candidates.length && !loading" description="暂无候选书源，请先在书源管理里启用" />
      </div>
    </div>
    <template #footer>
      <GButton @click="visible = false">关闭</GButton>
    </template>
  </GDialog>
</template>

<script setup>
import { ref, watch } from 'vue'
import { GButton, GDialog, GEmpty, GInput, GTag } from '@/components/ui'
import { toast } from '@/utils/toast'
import { readerSourceSwitchApi } from '@/api/readerExtra'

const visible = defineModel({ type: Boolean, default: false })
const props = defineProps({
  articleId: { type: [Number, String], default: null },
  initialKeyword: { type: String, default: '' }
})
const emit = defineEmits(['switched'])

const keyword = ref(props.initialKeyword)
const candidates = ref([])
const loading = ref(false)
const applying = ref(false)
const error = ref('')

const loadCandidates = async () => {
  if (!keyword.value.trim()) {
    error.value = '请输入书名关键字'
    return
  }
  loading.value = true
  error.value = ''
  try {
    const res = await readerSourceSwitchApi.candidates({
      keyword: keyword.value.trim(),
      articleId: props.articleId || undefined
    })
    if (res.success) candidates.value = res.data || []
    else error.value = res.message || '候选书源加载失败'
  } finally {
    loading.value = false
  }
}

const applySwitch = async (item) => {
  applying.value = true
  error.value = ''
  try {
    const res = await readerSourceSwitchApi.apply({
      articleId: Number(props.articleId),
      bookSourceId: item.bookSourceId,
      bookUrl: item.bookUrl
    })
    if (res.success) {
      toast.success(res.data?.message || '换源完成，请刷新阅读器')
      visible.value = false
      emit('switched', res.data)
    } else {
      error.value = res.message || '换源失败'
    }
  } finally {
    applying.value = false
  }
}

watch(visible, value => {
  if (!value) return
  if (props.initialKeyword) keyword.value = props.initialKeyword
  loadCandidates()
})
</script>
