<template>
  <div class="space-y-6">
    <div class="flex flex-col gap-4 md:flex-row md:items-center md:justify-between">
      <div v-if="!embedded" class="flex items-center gap-4">
        <div class="flex h-12 w-12 shrink-0 items-center justify-center rounded-md bg-gray-900 text-white">
          <LucideIcon name="Rss" :size="24" />
        </div>
        <div>
          <h1 class="text-2xl font-semibold tracking-heading text-gray-900">追更管理</h1>
          <p class="mt-1 text-sm text-gray-500">
            仅已入库作品可追更；定时检查更新并静默增量入库，结果只在任务与日志里可查。
          </p>
        </div>
      </div>
      <p v-else class="text-xs text-gray-500">
        仅已入库作品可追更；定时检查更新并静默增量入库，结果只在任务与日志里可查。
      </p>
      <div class="flex flex-wrap items-center gap-2">
        <GButton icon="RefreshCw" :loading="loading" @click="fetchAll">刷新</GButton>
      </div>
    </div>

    <div class="g-card grid gap-4 p-5 max-md:p-4">
      <div class="flex flex-wrap items-center justify-between gap-2">
        <h2 class="text-base font-semibold text-gray-900">全局追更配置</h2>
        <GButton type="primary" size="small" :loading="savingConfig" @click="saveConfig">保存配置</GButton>
      </div>
      <div class="grid gap-3 sm:grid-cols-2 lg:grid-cols-4">
        <div>
          <label class="g-label">默认周期（cron）</label>
          <GInput v-model="config.defaultCron" placeholder="0 0/60 * * * ?" />
        </div>
        <div>
          <label class="g-label">单次检查超时（秒）</label>
          <GInput v-model.number="config.singleCheckTimeoutSeconds" type="number" min="10" max="600" />
        </div>
        <div>
          <label class="g-label">重试次数</label>
          <GInput v-model.number="config.retryMax" type="number" min="0" max="5" />
        </div>
        <div>
          <label class="g-label">退避秒数（逗号分隔）</label>
          <GInput v-model="config.retryBackoffSeconds" placeholder="30,120,600" />
        </div>
        <div>
          <label class="g-label">并发上限（1 = 串行）</label>
          <GInput v-model.number="config.concurrencyLimit" type="number" min="1" max="8" />
        </div>
        <div>
          <label class="g-label">超出上限行为</label>
          <GSelect v-model="config.overLimitAction" :options="overLimitOptions" />
        </div>
        <div>
          <label class="g-label">批次上限（分钟）</label>
          <GInput v-model.number="config.batchMaxDurationMinutes" type="number" min="5" max="180" />
        </div>
        <div>
          <label class="g-label">普通任务最大等待（分钟）</label>
          <GInput v-model.number="config.maxWaitMinutes" type="number" min="5" max="180" />
        </div>
      </div>
    </div>

    <div class="g-card grid gap-3 p-5 max-md:p-4">
      <div class="flex flex-wrap items-center justify-between gap-2">
        <h2 class="text-base font-semibold text-gray-900">已标记作品</h2>
        <div class="flex flex-wrap items-center gap-2">
          <GInput v-model="markArticleId" class="w-[180px] max-md:w-full" placeholder="作品 ID（已入库）" />
          <GButton size="small" :loading="marking" @click="mark">加入追更</GButton>
        </div>
      </div>
      <div v-if="!items.length" class="py-6"><GEmpty description="还没有追更作品。可在书库作品卡上加入追更，或在此输入已入库作品 ID。" /></div>
      <div v-else class="grid gap-3 md:grid-cols-2 lg:grid-cols-4">
      <div v-for="item in items" :key="item.id" class="min-w-0 rounded-md px-3 py-3 shadow-[0_0_0_1px_rgba(0,0,0,0.06)]">
        <div class="flex flex-wrap items-center gap-3">
          <div class="min-w-0 flex-1">
            <p class="break-words text-sm font-medium text-gray-900 max-md:whitespace-normal">
              {{ item.title || ('作品 #' + item.articleId) }}
              <span class="ml-2 rounded-pill bg-gray-100 px-2 py-0.5 text-[11px] text-gray-600">
                {{ item.contentType === 'comic' ? '漫画' : '小说' }}
              </span>
              <span v-if="item.paused" class="ml-1 rounded-pill bg-amber-50 px-2 py-0.5 text-[11px] text-amber-700">已暂停</span>
            </p>
            <p class="mt-1 text-xs text-gray-500">
              最近检查：{{ item.lastCheckedAt || '—' }} · 最近更新：{{ item.lastUpdatedAt || '—' }} · 重试 {{ item.retryCount || 0 }}
            </p>
            <p v-if="item.lastFailureReason" class="mt-1 text-xs text-danger-text">{{ item.lastFailureReason }}</p>
          </div>
          <div class="flex flex-wrap items-center gap-2">
            <GButton size="small" @click="togglePause(item)">{{ item.paused ? '恢复' : '暂停' }}</GButton>
            <GButton size="small" :loading="recrawling === item.id" @click="recrawlFull(item)">整本重抓</GButton>
            <GButton size="small" @click="showLogs(item)">日志</GButton>
            <GButton size="small" type="danger" @click="unmark(item)">取消追更</GButton>
          </div>
        </div>
      </div>
      </div>
    </div>

    <GDialog v-model="logDialogVisible" title="追更检查日志" :width="dialogWidth('720px')">
      <div v-if="!logs.length" class="py-6"><GEmpty description="暂无检查日志" /></div>
      <div class="max-h-[420px] space-y-2 overflow-y-auto">
        <div v-for="log in logs" :key="log.id" class="rounded-md px-3 py-2 text-xs shadow-[0_0_0_1px_rgba(0,0,0,0.06)]">
          <p class="font-medium text-gray-900">{{ log.status }} · 新增 {{ log.newItemCount }} 条 · 入库 {{ log.savedCount }} 条</p>
          <p class="mt-1 text-gray-500">{{ log.checkFinishedAt || log.createdAt }} · {{ log.failureReason || '—' }}</p>
        </div>
      </div>
    </GDialog>
  </div>
</template>

<script setup>
import { onMounted, reactive, ref } from 'vue'
import LucideIcon from '@/components/LucideIcon'
import { GButton, GDialog, GEmpty, GInput, GSelect } from '@/components/ui'
import { toast } from '@/utils/toast'
import { followApi } from '@/api/follow'
import { useFollow } from '@/composables/useFollow'
import { useIsMobile } from '@/composables/useIsMobile'

// 既可作为独立页（/follow-manage），也可内嵌到「小说采集 → 追更管理」页签
defineProps({ embedded: { type: Boolean, default: false } })

// 与小说详情 / 阅读页共用同一份订阅缓存，任一入口改动都会同步
const { items, refresh: refreshSubscriptions } = useFollow()
const logs = ref([])
const loading = ref(false)
const savingConfig = ref(false)
const marking = ref(false)
const recrawling = ref(null)
const markArticleId = ref('')
const logDialogVisible = ref(false)
const isMobile = useIsMobile()
const dialogWidth = (width) => isMobile.value ? 'calc(100vw - 32px)' : width

const overLimitOptions = [
  { label: '跳过本轮', value: 'SKIP_THIS_ROUND' },
  { label: '暂停监听', value: 'PAUSE_MONITOR' }
]

const config = reactive({
  defaultCron: '0 0/60 * * * ?',
  singleCheckTimeoutSeconds: 120,
  retryMax: 3,
  retryBackoffSeconds: '30,120,600',
  concurrencyLimit: 1,
  overLimitAction: 'SKIP_THIS_ROUND',
  batchMaxDurationMinutes: 30,
  maxWaitMinutes: 45
})

const fetchAll = async () => {
  loading.value = true
  try {
    const [, configRes] = await Promise.all([refreshSubscriptions(), followApi.getConfig()])
    if (configRes.success && configRes.data) Object.assign(config, configRes.data)
  } finally {
    loading.value = false
  }
}

const saveConfig = async () => {
  savingConfig.value = true
  try {
    const res = await followApi.saveConfig({ ...config })
    if (res.success) {
      Object.assign(config, res.data)
      toast.success('追更配置已保存')
    } else {
      toast.error(res.message || '保存失败')
    }
  } finally {
    savingConfig.value = false
  }
}

const mark = async () => {
  const id = Number(markArticleId.value)
  if (!id) {
    toast.error('请输入已入库作品 ID')
    return
  }
  marking.value = true
  try {
    const res = await followApi.mark(id)
    if (res.success) {
      toast.success('已加入追更')
      markArticleId.value = ''
      await fetchAll()
    } else {
      toast.error(res.message || '加入追更失败')
    }
  } finally {
    marking.value = false
  }
}

const togglePause = async (item) => {
  const res = await followApi.update(item.id, { paused: !item.paused })
  if (res.success) await fetchAll()
  else toast.error(res.message || '更新失败')
}

const recrawlFull = async (item) => {
  recrawling.value = item.id
  try {
    const res = await followApi.recrawlFull(item.id)
    if (res.success) toast.success('已创建整本重抓任务')
    else toast.error(res.message || '创建任务失败')
  } finally {
    recrawling.value = null
  }
}

const unmark = async (item) => {
  const res = await followApi.unmark(item.id)
  if (res.success) {
    toast.success('已取消追更')
    await fetchAll()
  } else {
    toast.error(res.message || '取消失败')
  }
}

const showLogs = async (item) => {
  const res = await followApi.logs(item.id)
  logs.value = res.success ? (res.data || []) : []
  logDialogVisible.value = true
}

onMounted(() => {
  fetchAll()
})
</script>
