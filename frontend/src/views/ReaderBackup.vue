<template>
  <div class="space-y-6">
    <div class="flex flex-col gap-4 md:flex-row md:items-center md:justify-between">
      <div v-if="!embedded" class="flex items-center gap-4">
        <div class="flex h-12 w-12 shrink-0 items-center justify-center rounded-md bg-gray-900 text-white">
          <LucideIcon name="Archive" :size="24" />
        </div>
        <div>
          <h1 class="text-2xl font-semibold tracking-heading text-gray-900">备份 / 恢复</h1>
          <p class="mt-1 text-sm text-gray-500">
            导出书源、RSS 订阅、在线书架、引擎配置与采集规则；支持所有云账户与周期备份
          </p>
        </div>
      </div>
      <div class="flex flex-wrap items-center gap-2">
        <GButton type="primary" icon="Download" @click="downloadBackup">下载备份包</GButton>
        <GButton icon="RefreshCw" :loading="loadingAccounts" @click="refreshAll" />
      </div>
    </div>

    <div class="grid grid-cols-1 gap-4 md:grid-cols-2">
      <!-- 本地备份 -->
      <div class="g-card grid gap-4 p-5 max-md:p-4">
        <div>
          <h2 class="text-base font-semibold text-gray-900">本地备份包</h2>
          <p class="mt-1 text-xs text-gray-500">
            v3 含书源 / RSS 订阅 / 在线书架 / 引擎配置 / 采集规则五类；向后兼容 v2 对象、旧对象与 legado 数组。
          </p>
        </div>
        <div class="flex flex-wrap items-center gap-2">
          <label class="reader-backup-file">
            <LucideIcon name="Upload" :size="14" />
            选择文件恢复
            <input type="file" accept=".json,application/json" class="hidden" @change="onFileChange">
          </label>
          <GButton icon="Eye" :loading="previewing" @click="previewLocal">预览差异</GButton>
          <GButton icon="RotateCcw" :loading="restoring" @click="restoreLocal">按文本恢复</GButton>
        </div>
        <textarea
          v-model="payload"
          class="h-28 w-full rounded border border-gray-200 p-2 font-mono text-xs outline-none focus:border-link"
          placeholder="可粘贴备份包 JSON 内容后点击「预览差异」或「按文本恢复」"
        />
        <div v-if="report" class="rounded-md bg-gray-50 p-3 text-sm text-gray-700">
          <p class="font-medium">恢复完成（{{ report.format }}）</p>
          <p class="mt-1">
            书源 {{ report.bookSources }} 条 · RSS {{ report.rssSources }} 个 · 书架 {{ report.shelfItems }} 条 ·
            引擎配置 {{ report.engineConfig ? '已恢复' : '未包含' }} · 采集规则 {{ report.crawlerRules || 0 }} 条
          </p>
          <p v-for="(warning, index) in report.warnings || []" :key="index" class="mt-1 text-xs text-danger-text">{{ warning }}</p>
        </div>
      </div>

      <!-- 云端备份 -->
      <div class="g-card grid gap-4 p-5 max-md:p-4">
        <div>
          <h2 class="text-base font-semibold text-gray-900">云端备份</h2>
          <p class="mt-1 text-xs text-gray-500">
            账户来自「设置 → 云账户」，115 / 百度网盘与对象存储账户统一任选；默认前缀 reader-backups、默认不分子目录。
          </p>
        </div>
        <div class="grid gap-3 sm:grid-cols-2">
          <div>
            <label class="g-label">备份目标账户</label>
            <GSelect v-model="accountRef" clearable placeholder="选择云账户" :options="accountOptions" />
          </div>
          <div>
            <label class="g-label">远端前缀</label>
            <GInput v-model="prefix" clearable placeholder="reader-backups" />
          </div>
          <div>
            <label class="g-label">保留份数 N（0 = 不清理）</label>
            <GInput v-model.number="retentionCount" type="number" min="0" max="100" />
          </div>
          <div class="flex items-end gap-3 pb-1">
            <label class="flex items-center gap-2 text-xs text-gray-600">
              <input v-model="accountSegment" type="checkbox" class="h-4 w-4 rounded border-gray-300">
              按账户分目录
            </label>
            <label class="flex items-center gap-2 text-xs text-gray-600">
              <input v-model="dateSegment" type="checkbox" class="h-4 w-4 rounded border-gray-300">
              按日期分目录
            </label>
          </div>
        </div>
        <div class="flex flex-wrap items-center gap-2">
          <GButton type="primary" icon="CloudUpload" :loading="uploading" :disabled="!accountRef" @click="uploadBackup">导出并上传</GButton>
          <GButton icon="RefreshCw" :loading="loadingRemote" :disabled="!accountRef" @click="fetchRemote">刷新列表</GButton>
        </div>
        <div class="max-h-[220px] overflow-y-auto rounded border border-gray-100">
          <div v-if="!remote.length" class="p-4"><GEmpty description="暂无远端备份包" /></div>
          <button
            v-for="item in remote"
            :key="item.key"
            class="flex w-full items-center gap-2 px-3 py-2 text-left shadow-[0_1px_0_0_rgba(0,0,0,0.06)] hover:bg-gray-50"
            :class="selectedKey === item.key ? 'bg-gray-50' : ''"
            @click="selectRemote(item)"
          >
            <div class="min-w-0 flex-1">
              <p class="truncate text-sm text-gray-900">{{ item.fileName || item.key }}</p>
              <p class="text-xs text-gray-500">
                {{ item.sizeHuman || formatSize(item.size) }} · {{ item.lastModified || '—' }}
                <span v-if="item.version" class="ml-1">v{{ item.version }}</span>
                <span v-if="item.status === 'UNREADABLE'" class="ml-1 text-amber-700">包体不可读</span>
              </p>
            </div>
            <span class="text-xs text-link">预览</span>
          </button>
        </div>
        <p v-if="uploadResult" class="text-xs text-success-text">{{ uploadResult.message }}：{{ uploadResult.key }}</p>
      </div>
    </div>

    <p v-if="noAccounts" class="rounded-md bg-amber-50 px-4 py-3 text-sm text-amber-800">
      当前没有可用的云账户。请到「设置 → 云账户」新增并启用一个网盘 / 对象存储账户后再使用备份。
    </p>

    <!-- 差异预览 -->
    <div v-if="preview" class="g-card grid gap-4 p-5 max-md:p-4">
      <div class="flex flex-wrap items-center justify-between gap-2">
        <div>
          <h2 class="text-base font-semibold text-gray-900">恢复差异预览</h2>
          <p class="mt-1 text-xs text-gray-500">
            包版本 v{{ preview.packageVersion }}；未勾选的类别默认不写入。逐条动作 &gt; 规则组 &gt; 类别。
          </p>
        </div>
        <div class="flex items-center gap-2">
          <GButton size="small" @click="preview = null">取消</GButton>
          <GButton type="primary" size="small" icon="RotateCcw" :loading="restoring" @click="applyRestore">按选择恢复</GButton>
        </div>
      </div>

      <div class="grid gap-3">
        <div
          v-for="cat in simpleCategories"
          :key="cat.key"
          class="flex flex-wrap items-center gap-3 rounded-md px-3 py-2 shadow-[0_0_0_1px_rgba(0,0,0,0.06)]"
        >
          <div class="min-w-[160px] flex-1">
            <p class="text-sm font-medium text-gray-900">{{ cat.label }}</p>
            <p class="text-xs text-gray-500">{{ summaryOf(cat.key) }}</p>
          </div>
          <GSelect v-model="modes[cat.key]" class="w-[132px]" :options="modeOptions" />
        </div>

        <!-- 采集规则：类级 + 组级 + 条目级 -->
        <div class="rounded-md p-3 shadow-[0_0_0_1px_rgba(0,0,0,0.06)]">
          <div class="flex flex-wrap items-center gap-3">
            <div class="min-w-[160px] flex-1">
              <p class="text-sm font-medium text-gray-900">采集规则</p>
              <p class="text-xs text-gray-500">{{ summaryOf('crawlerRules') }}</p>
            </div>
            <GSelect v-model="modes.crawlerRules" class="w-[132px]" :options="modeOptions" />
          </div>
          <div v-for="group in ruleGroups" :key="group" class="mt-3 border-t border-gray-100 pt-3">
            <div class="flex flex-wrap items-center gap-3">
              <p class="min-w-[100px] flex-1 text-sm text-gray-800">{{ ruleGroupLabel(group) }}</p>
              <GSelect v-model="groupModes[group]" class="w-[132px]" :options="modeOptions" />
            </div>
            <div v-if="ruleItems[group] && ruleItems[group].length" class="mt-2 grid gap-2">
              <div
                v-for="item in ruleItems[group]"
                :key="item.id"
                class="flex flex-wrap items-center gap-2 text-xs text-gray-600"
              >
                <span class="min-w-[140px] flex-1 truncate" :title="item.name">{{ item.name }}（{{ item.id }}）</span>
                <GSelect v-model="itemActions[group][item.id]" class="w-[132px]" :options="actionOptions" />
              </div>
            </div>
          </div>
        </div>
      </div>

      <p v-for="(warning, index) in preview.warnings || []" :key="`w-${index}`" class="text-xs text-danger-text">
        {{ warning }}
      </p>
    </div>

    <!-- 备份周期 -->
    <div class="g-card grid gap-4 p-5 max-md:p-4">
      <div class="flex flex-wrap items-center justify-between gap-2">
        <div>
          <h2 class="text-base font-semibold text-gray-900">备份周期</h2>
          <p class="mt-1 text-xs text-gray-500">
            默认「每天凌晨 03:00」且默认关闭，需手动启用；周期备份与追更、普通采集互不影响。
          </p>
        </div>
        <label class="flex items-center gap-2 text-sm text-gray-700">
          <input v-model="schedule.enabled" type="checkbox" class="h-4 w-4 rounded border-gray-300">
          启用周期备份
        </label>
      </div>
      <div class="grid gap-3 sm:grid-cols-2 lg:grid-cols-4">
        <div>
          <label class="g-label">周期档位</label>
          <GSelect v-model="schedule.scheduleType" :options="scheduleTypeOptions" @change="applyPreset" />
        </div>
        <div>
          <label class="g-label">cron 表达式</label>
          <GInput v-model="schedule.cronExpression" placeholder="0 0 3 * * ?" />
        </div>
        <div>
          <label class="g-label">目标账户</label>
          <GSelect v-model="schedule.accountRef" clearable placeholder="选择云账户" :options="accountOptions" />
        </div>
        <div>
          <label class="g-label">保留份数</label>
          <GInput v-model.number="schedule.retentionCount" type="number" min="0" max="100" />
        </div>
      </div>
      <div class="flex flex-wrap items-center gap-3">
        <GButton type="primary" size="small" :loading="savingSchedule" @click="saveSchedule">保存周期</GButton>
        <GButton size="small" icon="Play" :loading="runningNow" @click="runNow">立即执行一次</GButton>
        <span v-if="schedule.lastRunAt" class="text-xs text-gray-500">
          最近执行：{{ schedule.lastRunAt }} · {{ schedule.lastResult || '—' }}
          <span v-if="schedule.lastPackageSize"> · {{ formatSize(schedule.lastPackageSize) }}</span>
          <span v-if="schedule.lastFailureReason" class="text-danger-text"> · {{ schedule.lastFailureReason }}</span>
        </span>
        <span v-else class="text-xs text-gray-500">尚未执行</span>
        <span v-if="schedule.nextRunAt" class="text-xs text-gray-500">下次执行：{{ schedule.nextRunAt }}</span>
      </div>
    </div>
  </div>
</template>

<script setup>
defineProps({ embedded: { type: Boolean, default: false } })
import { computed, onMounted, reactive, ref } from 'vue'
import LucideIcon from '@/components/LucideIcon'
import { GButton, GEmpty, GInput, GSelect } from '@/components/ui'
import { toast } from '@/utils/toast'
import { readerBackupApi } from '@/api/readerExtra'

const accounts = ref([])
const accountRef = ref('')
const prefix = ref('reader-backups')
const retentionCount = ref(10)
const accountSegment = ref(false)
const dateSegment = ref(false)
const remote = ref([])
const selectedKey = ref('')
const payload = ref('')
const preview = ref(null)
const previewSource = ref(null)
const report = ref(null)
const uploadResult = ref(null)
const uploading = ref(false)
const previewing = ref(false)
const restoring = ref(false)
const loadingAccounts = ref(false)
const loadingRemote = ref(false)
const savingSchedule = ref(false)
const runningNow = ref(false)

const CATEGORIES = ['bookSources', 'rssSources', 'shelf', 'engineConfig', 'crawlerRules']
const simpleCategories = [
  { key: 'bookSources', label: '书源' },
  { key: 'rssSources', label: 'RSS 订阅' },
  { key: 'shelf', label: '在线书架' },
  { key: 'engineConfig', label: '引擎配置' }
]
const ruleGroups = ['REPLACE', 'TOC', 'PATTERN']
const modeOptions = [
  { label: '不写入', value: 'SKIP' },
  { label: '合并', value: 'MERGE' },
  { label: '覆盖', value: 'OVERRIDE' }
]
const actionOptions = [
  { label: '跟随组/类', value: '' },
  { label: '保留本地', value: 'KEEP' },
  { label: '用备份覆盖', value: 'OVERRIDE' },
  { label: '跳过', value: 'SKIP' }
]
const scheduleTypeOptions = [
  { label: '每天', value: 'DAILY' },
  { label: '每周', value: 'WEEKLY' },
  { label: '每月', value: 'MONTHLY' },
  { label: '自定义 cron', value: 'CRON' }
]

const modes = reactive({ bookSources: 'SKIP', rssSources: 'SKIP', shelf: 'SKIP', engineConfig: 'SKIP', crawlerRules: 'SKIP' })
const groupModes = reactive({ REPLACE: '', TOC: '', PATTERN: '' })
const itemActions = reactive({ REPLACE: {}, TOC: {}, PATTERN: {} })
const ruleItems = reactive({ REPLACE: [], TOC: [], PATTERN: [] })

const schedule = reactive({
  enabled: false,
  scheduleType: 'DAILY',
  cronExpression: '0 0 3 * * ?',
  accountRef: '',
  prefix: 'reader-backups',
  accountSegmentEnabled: false,
  dateSegmentEnabled: false,
  retentionCount: 10,
  lastRunAt: null,
  lastResult: null,
  lastFailureReason: null,
  lastPackageSize: null,
  nextRunAt: null
})

const accountOptions = computed(() => accounts.value.map(item => ({
  label: `${item.displayName || item.accountRef}（${item.provider}）`,
  value: encodeRef(item)
})))
const noAccounts = computed(() => !loadingAccounts.value && accounts.value.length === 0)

const encodeRef = (item) => {
  if (item.accountRef && String(item.accountRef).includes(':')) return item.accountRef
  return item.source === 'OAUTH_TOKEN' ? `oauth:${item.provider}:${item.accountRef}` : `cloud:${item.accountRef}`
}

const formatSize = (bytes) => {
  const value = Number(bytes || 0)
  if (value < 1024) return `${value} B`
  if (value < 1024 * 1024) return `${(value / 1024).toFixed(1)} KB`
  return `${(value / 1024 / 1024).toFixed(1)} MB`
}

const ruleGroupLabel = (group) => ({ REPLACE: '替换规则（REPLACE）', TOC: '目录规则（TOC）', PATTERN: '解析口径（PATTERN）' }[group] || group)

const summaryOf = (key) => {
  const diff = preview.value?.diffs?.[key]
  if (!diff) return '包内无此类'
  if (diff.changed !== undefined && diff.changed !== null) {
    return `现有 ${diff.currentValue ?? '空'} → 包内 ${diff.packageValue ?? '空'}`
  }
  return `包内 ${diff.inPackage || 0} 条 · 重复 ${diff.duplicate || 0} · 新增 ${diff.newToLocal || 0} · 仅本地 ${diff.localOnly || 0}`
}

const refreshAll = async () => {
  await fetchAccounts()
  if (accountRef.value) await fetchRemote()
  await fetchSchedule()
}

const fetchAccounts = async () => {
  loadingAccounts.value = true
  try {
    const res = await readerBackupApi.accounts()
    if (res.success) {
      accounts.value = res.data || []
      if (!accountRef.value && accounts.value.length) {
        accountRef.value = encodeRef(accounts.value[0])
      }
    } else {
      toast.error(res.message || '云账户加载失败')
    }
  } finally {
    loadingAccounts.value = false
  }
}

const fetchRemote = async () => {
  if (!accountRef.value) return
  loadingRemote.value = true
  try {
    const res = await readerBackupApi.remote({ accountRef: accountRef.value, prefix: prefix.value || undefined, page: 1, size: 50 })
    if (res.success) remote.value = res.data?.items || []
    else toast.error(res.message || '远端备份列表加载失败')
  } finally {
    loadingRemote.value = false
  }
}

const fetchSchedule = async () => {
  const res = await readerBackupApi.schedule()
  if (res.success && res.data) Object.assign(schedule, res.data)
}

const downloadBackup = () => {
  window.location.href = readerBackupApi.exportUrl()
}

const resetSelection = () => {
  CATEGORIES.forEach((key) => { modes[key] = 'SKIP' })
  ruleGroups.forEach((group) => {
    groupModes[group] = ''
    itemActions[group] = {}
    ruleItems[group] = []
  })
}

const loadPreview = (data) => {
  resetSelection()
  preview.value = data
  ruleGroups.forEach((group) => {
    ruleItems[group] = data?.ruleItems?.[group] || []
    itemActions[group] = {}
  })
}

const selectRemote = async (item) => {
  selectedKey.value = item.key
  previewSource.value = { accountRef: accountRef.value, key: item.key }
  previewing.value = true
  try {
    const res = await readerBackupApi.preview(previewSource.value)
    if (res.success) loadPreview(res.data)
    else toast.error(res.message || '差异预览失败')
  } finally {
    previewing.value = false
  }
}

const previewLocal = async () => {
  if (!payload.value.trim()) {
    toast.error('请先粘贴备份包 JSON 内容')
    return
  }
  previewing.value = true
  try {
    const res = await readerBackupApi.preview({ payload: payload.value.trim() })
    if (res.success) {
      previewSource.value = { payload: payload.value.trim() }
      loadPreview(res.data)
    } else {
      toast.error(res.message || '差异预览失败')
    }
  } finally {
    previewing.value = false
  }
}

const buildSelection = () => {
  const categories = {}
  CATEGORIES.forEach((key) => { categories[key] = { mode: modes[key] || 'SKIP' } })
  categories.crawlerRules = {
    mode: modes.crawlerRules || 'SKIP',
    groupModes: Object.fromEntries(ruleGroups.filter((g) => groupModes[g]).map((g) => [g, groupModes[g]])),
    itemActions: Object.fromEntries(ruleGroups.map((g) => [
      g,
      Object.fromEntries(Object.entries(itemActions[g] || {}).filter(([, v]) => v))
    ]))
  }
  return { categories }
}

const showReport = (res) => {
  if (res.success) {
    report.value = res.data
    toast.success('恢复完成')
    if (accountRef.value) fetchRemote()
  } else {
    toast.error(res.message || '恢复失败')
  }
}

const applyRestore = async () => {
  if (!previewSource.value) return
  restoring.value = true
  try {
    const selection = buildSelection()
    const res = previewSource.value.payload
      ? await readerBackupApi.restore(previewSource.value.payload, selection)
      : await readerBackupApi.restoreRemote({ ...previewSource.value, selection })
    showReport(res)
    preview.value = null
  } finally {
    restoring.value = false
  }
}

const onFileChange = async (event) => {
  const file = event.target.files?.[0]
  if (!file) return
  restoring.value = true
  try {
    // 文件恢复默认按全类合并；如需逐类选择请先复制内容到文本框再预览
    showReport(await readerBackupApi.restoreFile(file))
  } finally {
    restoring.value = false
    event.target.value = ''
  }
}

const restoreLocal = async () => {
  if (!payload.value.trim()) {
    toast.error('请先粘贴备份包 JSON 内容')
    return
  }
  restoring.value = true
  try {
    showReport(await readerBackupApi.restore(payload.value.trim()))
  } finally {
    restoring.value = false
  }
}

const uploadBackup = async () => {
  if (!accountRef.value) return
  uploading.value = true
  try {
    const res = await readerBackupApi.upload({
      accountRef: accountRef.value,
      prefix: prefix.value || undefined,
      retentionCount: retentionCount.value,
      accountSegmentEnabled: accountSegment.value,
      dateSegmentEnabled: dateSegment.value
    })
    if (res.success) {
      uploadResult.value = res.data
      toast.success('备份包已上传')
      await fetchRemote()
    } else {
      toast.error(res.message || '上传失败')
    }
  } finally {
    uploading.value = false
  }
}

const applyPreset = () => {
  const presets = { DAILY: '0 0 3 * * ?', WEEKLY: '0 0 3 ? * MON', MONTHLY: '0 0 3 1 * ?' }
  if (presets[schedule.scheduleType]) schedule.cronExpression = presets[schedule.scheduleType]
}

const saveSchedule = async () => {
  savingSchedule.value = true
  try {
    const res = await readerBackupApi.saveSchedule({ ...schedule })
    if (res.success) {
      Object.assign(schedule, res.data)
      toast.success('周期配置已保存')
    } else {
      toast.error(res.message || '保存失败')
    }
  } finally {
    savingSchedule.value = false
  }
}

const runNow = async () => {
  runningNow.value = true
  try {
    const res = await readerBackupApi.runNow()
    if (res.success) {
      toast.success(res.data?.message || '备份已执行')
      await Promise.all([fetchSchedule(), fetchRemote()])
    } else {
      toast.error(res.message || '执行失败')
    }
  } finally {
    runningNow.value = false
  }
}

onMounted(async () => {
  await fetchAccounts()
  await fetchRemote()
  await fetchSchedule()
})
</script>

<style scoped>
.reader-backup-file {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 36px;
  padding: 0 12px;
  border-radius: 6px;
  box-shadow: 0 0 0 1px rgba(0, 0, 0, 0.08);
  background: #fff;
  color: #404040;
  font-size: 14px;
  cursor: pointer;
}

.reader-backup-file:hover {
  background: #fafafa;
}

@media (max-width: 768px) {
  .reader-backup-file {
    min-height: 44px;
    width: 100%;
    justify-content: center;
  }
}
</style>
