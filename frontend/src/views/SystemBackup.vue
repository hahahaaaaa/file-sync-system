<template>
  <section class="backup-page" :class="!catalog.length || changing ? 'key-mode' : 'space-y-5'">
    <header class="flex flex-wrap items-center justify-between gap-3">
      <div>
        <h1 class="text-xl font-semibold tracking-tight">备份与恢复</h1>
        <p class="mt-1 text-sm text-gray-500">按模块迁移配置与业务数据，云盘和本地目录中的原文件不随包迁移。</p>
      </div>
      <div v-if="catalog.length" class="flex items-center gap-2">
        <span class="text-sm text-gray-500">备份密钥已设置</span>
        <GButton :disabled="busy" @click="toggleKeyForm">{{ changing ? '取消修改' : '修改密钥' }}</GButton>
        <GButton :disabled="busy" @click="lock">锁定</GButton>
      </div>
    </header>

    <div v-if="configured === null" class="panel">
      <GButton :loading="busy" @click="loadStatus">读取密钥设置</GButton>
    </div>
    <form v-else-if="!catalog.length || changing" class="panel max-w-lg space-y-4" @submit.prevent="connect">
      <h2>{{ !configured ? '设置备份密钥' : changing ? '修改备份密钥' : '备份密钥已设置' }}</h2>
      <p>本地、云端和定时备份共用 FSS_BACKUP_PLAN_KEY。保存后不显示密钥，请在系统外妥善保管。</p>
      <GInput v-if="configured" v-model="currentKey" type="password" placeholder="输入当前备份密钥" autocomplete="off" />
      <template v-if="!configured || changing">
        <GInput v-model="nextKey" type="password" placeholder="新备份密钥，12 至 512 位" autocomplete="new-password" />
        <GInput v-model="repeatKey" type="password" placeholder="再次输入新备份密钥" autocomplete="new-password" />
        <p v-if="changing">修改仅影响后续备份。已有备份仍需原密钥恢复。</p>
      </template>
      <GButton type="primary" class="w-full" :loading="busy" @click.prevent="connect">{{ !configured || changing ? '保存密钥' : '使用备份密钥解锁' }}</GButton>
    </form>

    <template v-else>
      <div class="flex flex-wrap gap-2">
        <GButton v-for="t in tabs" :key="t" :type="tab === t ? 'primary' : 'default'" @click="changeTab(t)">{{ t }}</GButton>
      </div>
      <div v-if="tab !== '备份记录'" class="panel space-y-3">
        <details v-if="tab === '导入文件' || tab === '云端备份'">
          <summary class="cursor-pointer">使用旧密钥恢复历史备份</summary>
          <GInput v-model="password" class="mt-2 max-w-md" type="password" autocomplete="off" placeholder="留空使用当前密钥，不会更改设置" />
        </details>
        <div v-if="tab !== '导入文件'" class="flex flex-wrap items-center gap-3">
          <label v-if="tab === '新建备份'"><input v-model="cloud" type="checkbox" /> 备份到云端</label>
          <template v-if="cloud || tab !== '新建备份'">
            <GSelect v-model="accountRef" class="min-w-48" :options="accounts" placeholder="选择网盘账户" />
            <GInput v-model="prefix" class="max-w-xs" placeholder="云端目录" />
            <GButton v-if="tab === '云端备份'" :loading="busy" :disabled="!accountRef" @click="remote('')">查询目录</GButton>
          </template>
        </div>
        <div v-else>
          <input ref="fileInput" hidden class="hidden" type="file" accept=".enc,.json" @change="loadFile" />
          <button type="button" class="backup-drop" :class="{ dragging }" :disabled="busy"
            @click="fileInput?.click()" @dragover.prevent="dragging = !busy"
            @dragleave="dragging = false" @drop.prevent="dropFile">
            <span class="backup-file-icon">
              <LoaderCircle v-if="readingFile" :size="20" class="animate-spin" />
              <FileCheck2 v-else-if="imported" :size="20" />
              <FileUp v-else :size="20" />
            </span>
            <span class="min-w-0 flex-1" aria-live="polite">
              <span class="block truncate font-medium" :title="localName">
                {{ dragging ? '松开以读取备份' : localName || '拖放备份文件到这里' }}
              </span>
              <span class="mt-1 block text-xs text-gray-500">
                {{ readingFile ? '正在读取备份…' : imported ? '已读取 · ' + imported.modules.length + ' 个数据类别' : '支持加密备份（.zip.enc）和旧版 JSON 文件' }}
              </span>
            </span>
            <span class="backup-browse">{{ imported ? '更换文件' : '选择文件' }}</span>
          </button>
        </div>
        <template v-if="tab === '云端备份'">
          <div class="flex flex-wrap items-center gap-2">
            <GButton :disabled="busy || !accountRef" @click="browse('/')">网盘根目录</GButton>
            <GButton :disabled="busy || !accountRef || prefix === '/'" @click="browse(prefix.split('/').slice(0,-1).join('/') || '/')">上一级</GButton>
            <GButton :disabled="busy || !accountRef" @click="browse('system-backups')">默认备份目录</GButton>
          </div>
          <p v-if="!accounts.length">请先在系统设置中添加或授权网盘账户。</p>
          <p v-else-if="listing.items && !listing.items.length && !listing.marker">当前目录没有可恢复的备份或子目录。</p>
          <div v-for="entry in listing.items" :key="entry.key" class="line">
            <span class="break-all">{{ entry.name }} {{ entry.directory ? ' /' : size(entry.bytes) }}</span>
            <GButton v-if="entry.directory" :disabled="busy" @click="browse(entry.key)">打开目录</GButton>
            <GButton v-else :disabled="busy" @click="loadPackage(null, entry.key)">从网盘恢复</GButton>
          </div>
          <GButton v-if="listing.marker" :disabled="busy" @click="remote(listing.marker)">下一页</GButton>
        </template>
      </div>

      <div v-if="tab === '定时计划'" class="panel space-y-3">
        <div class="line"><h2>定时计划</h2><GButton @click="newPlan">新计划</GButton></div>
        <div v-if="legacyPlan.configured" class="line">
          <div>
            <strong>旧版阅读计划 · {{ legacyPlan.enabled ? '启用' : '停用' }}</strong>
            <p>{{ describePlan(legacyPlan) }} · {{ legacyPlan.prefix }} · 保留旧版 JSON 范围。迁移到加密计划后请停用此项。</p>
          </div>
          <GButton @click="toggleLegacy">{{ legacyPlan.enabled ? '停用' : '启用' }}</GButton>
        </div>
        <div v-for="p in plans" :key="p.id" class="line">
          <span>{{ p.name }} · {{ describePlan(p) }} · {{ p.enabled ? '启用' : '停用' }}</span>
          <div class="flex gap-2">
            <GButton @click="editPlan(p)">编辑</GButton>
            <GButton @click="runPlan(p)">立即执行</GButton>
            <GButton @click="removePlan(p)">删除</GButton>
          </div>
        </div>
        <div class="grid gap-3 md:grid-cols-3">
          <label>计划名称<GInput v-model="plan.name" /></label>
          <label>时区<GSelect v-model="plan.zone" :options="zoneOptions" /></label>
          <label>保留份数<GInput v-model="plan.retention" type="number" /></label>
          <label>重试次数<GInput v-model="plan.retries" type="number" /></label>
          <label><input v-model="plan.enabled" type="checkbox" /> 启用计划</label>
        </div>
        <div class="line rounded-lg bg-gray-50 p-3">
          <div>
            <strong>执行计划</strong>
            <p>{{ describePlan(plan) }}</p>
          </div>
          <GButton icon="CalendarDays" @click="scheduleOpen = true">设置执行计划</GButton>
        </div>
        <TaskEditorDialog v-model="scheduleOpen" kind="Backup" title="设置备份执行计划"
          :editing="!!plan.id" :form="plan" :submit="closeSchedule" @schedule="Object.assign(plan, $event)" />
        <p>自动使用当前备份密钥。修改密钥后，定时计划从下次执行起使用新密钥。</p>
      </div>

      <template v-if="tab === '新建备份' || tab === '定时计划' || imported">
        <div class="panel space-y-4">
          <div class="line">
            <h2>{{ imported ? '选择恢复范围' : '选择备份范围' }} · {{ selected.length }} 类</h2>
            <div class="flex flex-wrap gap-2">
              <GButton v-if="!imported" @click="choose(parts.filter(p => !p.content))">全部配置</GButton>
              <GButton @click="choose(parts)">{{ imported ? '包内全部' : '全部业务数据' }}</GButton>
              <GButton @click="choose([])">清空</GButton>
            </div>
          </div>
          <div class="grid gap-3 md:grid-cols-2 xl:grid-cols-3">
            <div v-for="(group, code) in groups" :key="code" class="rounded-lg border border-gray-200 p-3">
              <label class="font-semibold">
                <input type="checkbox" :checked="group.every(p => selected.includes(keyOf(p)))"
                  :indeterminate="group.some(p => selected.includes(keyOf(p))) && !group.every(p => selected.includes(keyOf(p)))"
                  @change="toggleGroup(group, $event.target.checked)" /> {{ labels[code] || code }}
              </label>
              <div v-for="p in group" :key="keyOf(p)" class="mt-2 flex flex-wrap items-center justify-between gap-2">
                <label><input v-model="selected" type="checkbox" :value="keyOf(p)" />
                  {{ displayNames[keyOf(p)] || p.label }}{{ code !== p.module ? '（共享）' : '' }}
                  <span v-if="p.count != null"> · {{ p.count }}</span>
                </label>
                <button v-if="imported && review?.categories[keyOf(p)]" type="button"
                  class="restore-summary" :class="{ blocked: review.categories[keyOf(p)].BLOCKED }"
                  :aria-label="(displayNames[keyOf(p)] || p.label) + ' · ' + categorySummary(p)"
                  :disabled="busy" @click="openDiff(p)">{{ categorySummary(p) }} ›</button>
                <GButton v-if="p.selectable && !imported" type="text" size="small" @click="pick(p)">
                  {{ ids[keyOf(p)]?.length ? '已选 ' + ids[keyOf(p)].length : accountKeys.includes(keyOf(p)) ? '选账户' : '选记录' }}
                </GButton>
              </div>
            </div>
          </div>
          <GDialog v-if="picker" :model-value="true" :title="displayNames[keyOf(picker)] || picker.label" @update:model-value="picker = null">
            <div class="flex gap-2"><GInput v-model="term" placeholder="搜索名称" /><GButton @click="findItems(0)">搜索</GButton></div>
            <p v-if="!items.length" class="mt-3">{{ busy ? '加载中…' : '暂无匹配记录' }}</p>
            <div class="mt-3 grid gap-2 md:grid-cols-2">
              <label v-for="item in items" :key="item.id"><input v-model="draftIds" type="checkbox" :value="item.id" />
                #{{ item.id }} {{ item.name }}</label>
            </div>
            <div class="mt-3 flex gap-2">
              <GButton :disabled="!itemPage" @click="findItems(itemPage-1)">上一页</GButton>
              <GButton :disabled="items.length < 50" @click="findItems(itemPage+1)">下一页</GButton>
            </div>
            <template #footer>
              <GButton @click="applyItems(true)">整个类别</GButton>
              <GButton type="primary" :disabled="!draftIds.length" @click="applyItems(false)">确认选择（{{ draftIds.length }}）</GButton>
            </template>
          </GDialog>
          <p v-if="!imported">已选账户的凭证随包加密保存。排重与文件管理共用黑白名单，单独选择任务不会带出账户或名单。</p>
          <div v-if="imported" class="line border-t border-gray-200 pt-4">
            <div aria-live="polite">
              <p v-if="!selected.length">请选择要恢复的类别。</p>
              <p v-else-if="calculating">正在计算恢复差异…</p>
              <div v-else-if="previewError" class="line">
                <span class="text-red-600">{{ previewError }}</span>
                <GButton size="small" @click="schedulePreview">重试计算</GButton>
              </div>
              <template v-else-if="review">
                <h2>恢复预览 · {{ summary(review.totals) || '无记录' }}</h2>
                <p v-if="review.totals.BLOCKED"><span class="text-red-600">请先打开标有阻塞的恢复项，处理或跳过相关记录。</span></p>
                <p v-else>点击各项的差异摘要可查看详情。任务恢复后保持停用。</p>
              </template>
            </div>
            <GButton type="primary" :loading="busy" :disabled="!canRestore" @click="applyRestore">确认恢复</GButton>
          </div>
          <div v-else class="flex flex-wrap items-center gap-3">
            <GButton v-if="tab === '定时计划'" type="primary" :loading="busy" :disabled="!selected.length" @click="savePlan">保存计划</GButton>
            <GButton v-else type="primary" :loading="busy" :disabled="!selected.length" @click="startExport">{{ cloud ? '备份到云端' : '导出到本地' }}</GButton>
          </div>
        </div>
      </template>

      <GDialog v-if="activePart && review && imported" :model-value="true" width="760px"
        :title="(displayNames[keyOf(activePart)] || activePart.label) + ' · 恢复详情'" @update:model-value="activePart = null">
        <div class="space-y-3">
          <div class="font-medium">{{ categorySummary(activePart) }}</div>
          <p v-if="activeTotals.BLOCKED" class="text-sm text-red-600">阻塞记录已排在最前。请按提示处理依赖，或选择跳过。</p>
          <div v-if="diffError" class="line">{{ diffError }}<GButton @click="loadDiff(diffPage)">重试</GButton></div>
          <div v-else-if="busy" class="text-sm text-gray-500">正在加载差异…</div>
          <div v-else :key="diffPage" class="max-h-[50vh] space-y-2 overflow-y-auto pr-1">
            <div v-for="d in diffs" :key="d.key" class="space-y-2 rounded-lg border p-3"
              :class="d.action === 'BLOCKED' ? 'border-red-200 bg-red-50' : 'border-gray-200'">
              <div class="line">
                <div class="min-w-0 flex-1 break-all">
                  <strong :class="{ 'text-red-600': d.action === 'BLOCKED' }">{{ states[d.action] }}</strong> · {{ d.name || d.key }}
                  <div class="text-xs text-gray-500">{{ d.key }} {{ d.changed.join('、') }}</div>
                </div>
                <GSelect v-if="!imported.legacy" v-model="draftDecisions[d.key]" class="w-full sm:w-56"
                  placeholder="默认处理" :options="decisionOptions(d)" />
              </div>
              <div v-if="draftDecisions[d.key] !== 'SKIP'" class="space-y-2">
                <label v-for="m in d.missing" :key="m" class="flex-wrap text-sm text-red-600">
                  {{ m.includes(':') ? '缺少依赖 · ' + m : m }}
                  <GInput v-if="m.includes(':')" v-model="draftBindings[m]" placeholder="目标记录 ID" />
                </label>
                <template v-if="!imported.legacy && d.key.startsWith('SYNC/tasks:')">
                  <label>重设本地路径<GInput v-model="draftBindings[d.key + '/local_path']" placeholder="留空沿用原路径" /></label>
                  <label>重设云端路径<GInput v-model="draftBindings[d.key + '/cloud_path']" placeholder="留空沿用原路径" /></label>
                </template>
              </div>
            </div>
          </div>
          <div v-if="diffPages > 1" class="line">
            <GButton size="small" :disabled="busy || !diffPage" @click="loadDiff(diffPage-1)">上一页</GButton>
            <span>{{ diffPage + 1 }} / {{ diffPages }}</span>
            <GButton size="small" :disabled="busy || diffPage + 1 >= diffPages" @click="loadDiff(diffPage+1)">下一页</GButton>
          </div>
        </div>
        <template #footer>
          <GButton @click="activePart = null">{{ imported.legacy ? '关闭' : '取消' }}</GButton>
          <GButton v-if="!imported.legacy" type="primary" :disabled="busy || !!diffError" @click="saveChoices">应用并重新预览</GButton>
        </template>
      </GDialog>

      <div v-if="tab === '备份记录'" class="panel space-y-3">
        <div class="line"><h2>备份记录</h2><GButton @click="records(0)">刷新</GButton></div>
        <div class="flex flex-wrap items-center gap-3">
          <GSelect v-model="accountRef" class="min-w-48" :options="accounts" placeholder="上传目标网盘" />
          <GInput v-model="prefix" class="max-w-xs" placeholder="上传目录" />
        </div>
        <p v-if="!history.length">暂无备份记录</p>
        <div v-for="job in history" :key="job.id" class="line">
          <div class="min-w-0 break-all">
            <strong>{{ new Date(job.created_ms).toLocaleString() }} · {{ states[job.status] || job.status }}</strong>
            <p>{{ job.summary }}</p>
            <p>{{ job.remote_key || '本地 · 保留 24 小时' }} {{ size(job.size_bytes) }} {{ job.detail }}</p>
          </div>
          <div v-if="job.status === 'SUCCESS'" class="flex gap-2">
            <GButton :disabled="busy" @click="download(job.id)">下载</GButton>
            <GButton v-if="job.remote_key" :disabled="busy" @click="restoreRecord(job)">从网盘恢复</GButton>
            <GButton v-else :disabled="busy || !accountRef" @click="uploadRecord(job)">上传到网盘</GButton>
          </div>
        </div>
        <div class="flex gap-2">
          <GButton :disabled="!historyPage" @click="records(historyPage-1)">上一页</GButton>
          <GButton :disabled="history.length < 50" @click="records(historyPage+1)">下一页</GButton>
        </div>
      </div>
    </template>
  </section>
</template>

<script setup>
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { FileCheck2, FileUp, LoaderCircle } from 'lucide-vue-next'
import { GButton, GDialog, GInput, GSelect } from '@/components/ui'
import { toast } from '@/utils/toast'
import { backupRequest } from '@/api/backup'
import { isDesktopClient } from '@/utils/desktopRuntime'
import TaskEditorDialog from '@/components/common/TaskEditorDialog.vue'
import { parseSchedule, scheduleSummary } from '@/utils/taskSchedule'

const tabs = ['新建备份', '导入文件', '云端备份', '定时计划', '备份记录']
const labels = { STORAGE: '存储账户', SYSTEM: '系统设置', SYNC: '文件同步', FILE_RULES: '文件管理',
  DUPLICATE: '文件排重', DOWNLOAD: 'BT下载', EMBY: 'Emby', STRM: '视频 STRM', ACCESS: '成员与授权',
  CRAWLER: '采集配置', READER: '阅读与订阅', LIBRARY: '作品库', PERSONAL: '个人阅读',
  FOLLOW: '追更', BACKUP_PLAN: '备份计划', LEGACY: '旧版阅读备份' }
const states = { ADD: '新增', KEEP: '保留目标', SAME: '相同', UPDATE: '覆盖', SKIP: '跳过', MERGE: '合并',
  BLOCKED: '阻塞', SUCCESS: '成功', EXPIRED: '已过期', FAILED: '失败', QUEUED: '排队', RUNNING: '运行中' }
const summary = totals => Object.entries(totals).map(([k, n]) => (states[k] || k) + ' ' + n).join(' · ')
const size = n => n ? (n / 1024 / 1024).toFixed(2) + ' MiB' : ''
const tab = ref(tabs[0]), busy = ref(false), ticket = ref(''), password = ref('')
const configured = ref(null), changing = ref(false)
const currentKey = ref(''), nextKey = ref(''), repeatKey = ref('')
const catalog = ref([]), accounts = ref([]), accountRef = ref(''), cloud = ref(false), prefix = ref('system-backups')
const selected = ref([]), ids = ref({}), picker = ref(null), term = ref(''), items = ref([]), itemPage = ref(0)
const history = ref([]), historyPage = ref(0), listing = ref({}), plans = ref([]), plan = ref({})
const legacyPlan = ref({})
const scheduleOpen = ref(false)
const closeSchedule = () => { scheduleOpen.value = false }
const describePlan = p => scheduleSummary(parseSchedule(p.cron)) + ' · ' +
  (!p.zone || p.zone === 'Asia/Shanghai' ? '北京时间' : p.zone)
const zoneOptions = computed(() => {
  const zones = new Set(['Asia/Shanghai', 'UTC', plan.value.zone, ...(Intl.supportedValuesOf?.('timeZone') || [])])
  return [...zones].filter(Boolean).map(value => ({ value, label: value === 'Asia/Shanghai' ? '北京时间' : value }))
})
const imported = ref(null), review = ref(null), diffs = ref([]), diffPage = ref(0)
const activePart = ref(null), draftBindings = ref({}), draftDecisions = ref({})
const calculating = ref(false), previewError = ref(''), diffError = ref('')
const canRestore = computed(() => !!review.value && !review.value.totals.BLOCKED &&
  ['ADD', 'UPDATE', 'MERGE'].some(action => review.value.totals[action]))
const fileInput = ref(null), localName = ref(''), readingFile = ref(false), dragging = ref(false)
const bindings = ref({}), decisions = ref({})
const keyOf = p => p.module + '/' + p.category
const draftIds = ref([])
const accountKeys = ['STORAGE/oauth', 'STORAGE/cloud', 'EMBY/accounts', 'DOWNLOAD/accounts']
const displayNames = {
  'STORAGE/oauth': '115 与百度网盘', 'STORAGE/cloud': '对象存储与 WebDAV',
  'EMBY/accounts': 'Emby 账户', 'DOWNLOAD/accounts': 'qBittorrent 账户',
  'SYSTEM/search': 'Elasticsearch 系统日志配置', 'STRM/tasks': 'STRM 播放文件生成任务'
}
const parts = computed(() => imported.value?.modules.map(p => ({
  ...catalog.value.find(c => keyOf(c) === keyOf(p)), ...p
})) || catalog.value)
const groups = computed(() => {
  const result = {}
  const accounts = parts.value.filter(p => accountKeys.includes(keyOf(p)))
  if (accounts.length) result.STORAGE = accounts
  for (const p of parts.value) {
    if (p.module !== 'STORAGE' || !accountKeys.includes(keyOf(p))) (result[p.module] ||= []).push(p)
  }
  if (result.DUPLICATE) result.DUPLICATE.push(...parts.value.filter(p => ['FILE_RULES/blacklist', 'FILE_RULES/whitelist'].includes(keyOf(p))))
  return result
})
const scope = computed(() => selected.value.map(key => {
  const [module, category] = key.split('/')
  return ids.value[key] ? { module, category, selection: 'SELECTED', ids: ids.value[key] } : { module, category, selection: 'ALL' }
}))
watch([imported, selected, password], schedulePreview, { deep: true })
watch([accountRef, prefix], () => { listing.value = {} })
const browserSession = !isDesktopClient()
const channel = browserSession && typeof BroadcastChannel !== 'undefined' ? new BroadcastChannel('fss-backup') : null
const call = async (action, params, file) => {
  try {
    return await backupRequest(browserSession ? 'browser' : ticket.value, action, params, file)
  } catch (err) {
    if (err.status === 403 && !['SET_KEY', 'UNLOCK', 'KEY_STATUS'].includes(action)) resetSession()
    throw err
  }
}
async function run(fn) {
  if (busy.value) return
  busy.value = true
  try { await fn() } catch (err) { toast.error(err.message) } finally { busy.value = false }
}
const loadStatus = () => run(async () => {
  const status = await call('KEY_STATUS')
  if (status.unlocked) await loadCatalog()
  configured.value = status.configured
})
if (channel) channel.onmessage = ({ data }) => {
  if (data === 'lock') resetSession()
  if (data === 'unlock' && !catalog.value.length) loadStatus()
}
onMounted(loadStatus)
function clearKeys() {
  currentKey.value = nextKey.value = repeatKey.value = password.value = ''
}
function toggleKeyForm() {
  changing.value = !changing.value
  clearKeys()
}
const connect = () => run(async () => {
  const setting = !configured.value || changing.value
  if (setting && nextKey.value !== repeatKey.value) throw new Error('两次输入的备份密钥不同')
  const result = await call(setting ? 'SET_KEY' : 'UNLOCK', {
    currentKey: currentKey.value, newKey: nextKey.value
  })
  clearKeys()
  ticket.value = result.ticket || ''
  configured.value = true
  changing.value = false
  if (setting) toast.success('备份密钥已保存')
  channel?.postMessage('unlock')
  await loadCatalog()
})
async function loadCatalog() {
  catalog.value = await call('MODULES')
  accounts.value = await call('ACCOUNTS')
  if (!accountRef.value && accounts.value.length) accountRef.value = accounts.value[0].value
}
let timer
onUnmounted(() => {
  clearTimeout(previewTimer)
  previewVersion++
  clearTimeout(timer)
  channel?.close()
  if (ticket.value) call('LOCK').catch(() => {})
})
const lock = () => run(async () => {
  await call('LOCK')
  resetSession()
  channel?.postMessage('lock')
})
function resetSession() {
  clearTimeout(timer)
  clearKeys()
  ticket.value = accountRef.value = ''
  changing.value = false
  catalog.value = accounts.value = history.value = plans.value = []
  changeTab(tabs[0])
}
function choose(list) {
  selected.value = list.map(keyOf)
  ids.value = {}
  picker.value = null
}
function toggleGroup(list, checked) {
  const keys = list.map(keyOf)
  selected.value = checked ? [...new Set([...selected.value, ...keys])] : selected.value.filter(k => !keys.includes(k))
  if (!checked) for (const k of keys) delete ids.value[k]
  picker.value = null
}
function changeTab(t) {
  if (readingFile.value) return
  localName.value = ''
  dragging.value = false
  password.value = ''
  tab.value = t
  choose([])
  listing.value = {}
  bindings.value = {}
  decisions.value = {}
  review.value = imported.value = null
  if (t === '备份记录') records(0)
  if (t === '定时计划') {
    newPlan()
    run(async () => {
      plans.value = await call('PLANS')
      legacyPlan.value = await call('LEGACY_PLAN')
    })
  }
}
function pick(p) {
  if (busy.value) return
  picker.value = p
  draftIds.value = [...(ids.value[keyOf(p)] || [])]
  items.value = []
  itemPage.value = 0
  term.value = ''
  findItems(0)
}
function applyItems(all) {
  const key = keyOf(picker.value)
  if (!selected.value.includes(key)) selected.value.push(key)
  if (all) delete ids.value[key]
  else ids.value[key] = draftIds.value
  picker.value = null
}
const findItems = page => run(async () => {
  items.value = await call('ITEMS', { key: keyOf(picker.value), page, term: term.value })
  itemPage.value = page
})
async function saveFile(id) {
  const url = URL.createObjectURL(await call('DOWNLOAD', { id }))
  const a = document.createElement('a')
  a.href = url
  a.download = id + '.zip.enc'
  a.click()
  setTimeout(() => URL.revokeObjectURL(url), 30000)
}
const download = id => run(() => saveFile(id))
const records = page => run(async () => {
  history.value = await call('RECORDS', { page })
  historyPage.value = page
})
function monitor(id, local) {
  clearTimeout(timer)
  timer = setTimeout(async () => {
    try {
      const job = await call('JOB', { id })
      if (tab.value === '备份记录') records(0)
      if (job.status === 'SUCCESS') {
        toast.success('备份完成')
        if (local) await saveFile(id)
      } else if (job.status === 'FAILED') toast.error(job.detail || '备份失败')
      else if (catalog.value.length) monitor(id, local)
    } catch (err) { toast.error(err.message) }
  }, 1800)
}
const startExport = () => run(async () => {
  const range = scope.value
  const counts = await call('ESTIMATE', { scope: range })
  const local = !cloud.value
  if (!window.confirm('即将备份 ' + Object.values(counts).reduce((a,b) => a + b,0) + ' 条记录，包含所选模块已保存的凭证。将使用已保存的备份密钥加密。')) return
  const result = await call('EXPORT', { scope: range,
    destination: local ? { type: 'LOCAL' } : { type: 'CLOUD', accountRef: accountRef.value, prefix: prefix.value } })
  toast.success('备份已排队，可在备份记录查看进度')
  monitor(result.jobId, local)
})
const uploadRecord = job => run(async () => {
  const dest = accounts.value.find(a => a.value === accountRef.value)
  if (!dest || !window.confirm('确认将此加密包上传到 ' + dest.label + ' / ' + prefix.value + '？')) return
  const result = await call('UPLOAD', { id: job.id, accountRef: accountRef.value, prefix: prefix.value })
  monitor(result.jobId, false)
  toast.success('上传已排队，原文件及其加密密钥不变')
})
function restoreRecord(job) {
  changeTab('云端备份')
  accountRef.value = job.account_ref
  prefix.value = job.remote_key.split('/').slice(0,-1).join('/') || '/'
  loadPackage(null, job.remote_key)
}
function browse(path) {
  prefix.value = path
  remote('')
}
const remote = marker => run(async () => {
  const ref = accountRef.value, path = prefix.value
  const result = await call('REMOTE', { accountRef: ref, prefix: path, marker })
  if (ref === accountRef.value && path === prefix.value) listing.value = result
})
function loadFile(e) {
  const file = e.target.files[0]
  e.target.value = ''
  if (file) loadPackage(file)
}
function dropFile(e) {
  dragging.value = false
  if (busy.value) return
  const files = e.dataTransfer.files
  if (files.length !== 1) return toast.error('请一次选择一个备份文件')
  loadPackage(files[0])
}
const loadPackage = (file, remoteKey) => run(async () => {
  if (file && !/\.(enc|json)$/i.test(file.name)) throw new Error('请选择加密备份或 JSON 文件')
  review.value = imported.value = null
  decisions.value = {}
  bindings.value = {}
  localName.value = file?.name || ''
  readingFile.value = true
  try {
    imported.value = await call('IMPORT', { password: password.value, remoteKey, accountRef: accountRef.value }, file)
  } finally {
    readingFile.value = false
    if (!imported.value) localName.value = ''
  }
  choose(parts.value)
})

// Serialize previews so an earlier response cannot replace a newer scope on the server.
let previewTimer, previewVersion = 0, previewQueue = Promise.resolve()
function schedulePreview() {
  const version = ++previewVersion
  clearTimeout(previewTimer)
  review.value = activePart.value = null
  previewError.value = ''
  calculating.value = !!imported.value && !!selected.value.length
  if (!calculating.value) return
  previewTimer = setTimeout(() => {
    previewQueue = previewQueue.then(async () => {
      if (version !== previewVersion) return
      try {
        const result = await call('PREVIEW', { importId: imported.value.importId, password: password.value,
          scope: scope.value, bindings: Object.fromEntries(Object.entries(bindings.value).filter(([, value]) => value?.trim())),
          decisions: decisions.value })
        if (!result.categories) throw new Error('请更新服务端以支持按类别预览')
        if (version === previewVersion) review.value = result
      } catch (err) {
        if (version === previewVersion) previewError.value = err.message
      } finally {
        if (version === previewVersion) calculating.value = false
      }
    })
  }, 250)
}
function categorySummary(p) {
  const { BLOCKED, ...rest } = review.value.categories[keyOf(p)]
  return [BLOCKED && '阻塞 ' + BLOCKED, summary(rest)].filter(Boolean).join(' · ')
}
const activeTotals = computed(() => activePart.value && review.value?.categories[keyOf(activePart.value)] || {})
const diffPages = computed(() => Math.ceil(Object.values(activeTotals.value).reduce((sum,n) => sum+n,0) / 50))
function openDiff(p) {
  activePart.value = p
  draftBindings.value = { ...bindings.value }
  draftDecisions.value = { ...decisions.value }
  loadDiff(0)
}
const loadDiff = page => run(async () => {
  const key = keyOf(activePart.value)
  diffPage.value = page
  diffError.value = ''
  diffs.value = []
  try {
    diffs.value = await call('DIFF', { previewId: review.value.previewId, key, page })
  } catch (err) {
    diffError.value = err.message
  }
})
function saveChoices() {
  bindings.value = draftBindings.value
  decisions.value = draftDecisions.value
  schedulePreview()
}
function decisionOptions(d) {
  const choices = [{ value: 'KEEP', label: '新增或保留目标' }, { value: 'SKIP', label: '跳过' }]
  if (d.changed.length) choices.push({ value: 'UPDATE', label: '覆盖并保留目标凭证' }, { value: 'REPLACE', label: '覆盖并使用备份凭证' })
  return choices
}
const applyRestore = () => run(async () => {
  if (!canRestore.value) return
  if (!window.confirm('确认写入所选记录及授权变更？' + summary(review.value.totals))) return
  const result = await call('RESTORE', { previewId: review.value.previewId, password: password.value, confirmed: true })
  toast.success('恢复完成 · ' + summary(result))
  localName.value = ''
  review.value = imported.value = null
  password.value = ''
  choose([])
})
function newPlan() {
  plan.value = { name: '', cron: '0 0 3 * * ?', zone: 'Asia/Shanghai', retention: 10, retries: 2, enabled: false }
  choose([])
}
const toggleLegacy = () => run(async () => {
  if (window.confirm('确认改变旧版阅读计划的启用状态？')) {
    legacyPlan.value = await call('LEGACY_PLAN', { enabled: !legacyPlan.value.enabled })
  }
})
function editPlan(p) {
  plan.value = { ...p }
  accountRef.value = p.accountRef
  prefix.value = p.prefix
  choose(p.scope)
  for (const s of p.scope) if (s.selection === 'SELECTED') ids.value[keyOf(s)] = [...s.ids]
}
const savePlan = () => run(async () => {
  await call('SAVE_PLAN', { plan: { ...plan.value, scope: scope.value, prefix: prefix.value, accountRef: accountRef.value } })
  plans.value = await call('PLANS')
  newPlan()
  toast.success('计划已保存')
})
const runPlan = p => run(async () => {
  monitor((await call('RUN_PLAN', { id: p.id })).jobId, false)
  toast.success('计划已排队')
})
const removePlan = p => run(async () => {
  if (!window.confirm('删除计划并保留历史备份？')) return
  await call('DELETE_PLAN', { id: p.id })
  plans.value = await call('PLANS')
  if (p.id === plan.value.id) newPlan()
})
</script>

<style scoped>
.backup-page { font-size: 14px; color: #171717; }
.backup-page.key-mode {
  display: grid; grid-template-rows: 1fr auto 1fr; grid-template-columns: minmax(0, 1fr);
  min-height: 100%; padding: 0; overflow: visible;
}
.key-mode > header { width: 100%; align-self: start; }
.key-mode > .panel { width: 100%; max-width: 32rem; margin: 20px auto; box-sizing: border-box; }
.backup-page .backup-drop {
  display: flex; width: 100%; align-items: center; gap: 14px; padding: 20px;
  border: 1px dashed #ccc; border-radius: 8px; background: #fafafa; color: #171717;
  text-align: left; cursor: pointer; transition: background-color 150ms, border-color 150ms;
}
.backup-drop > span { pointer-events: none; }
.backup-drop:not(:disabled):hover, .backup-drop.dragging { background: #f5f5f5; border-color: #666; }
.backup-drop:focus-visible { outline: 2px solid #171717; outline-offset: 3px; }
.backup-drop:disabled { cursor: wait; }
.backup-file-icon, .backup-browse {
  display: inline-flex; align-items: center; justify-content: center; flex-shrink: 0;
  background: white; border-radius: 6px; box-shadow: 0 0 0 1px #00000014, 0 1px 2px #0000000a;
}
.backup-file-icon { width: 40px; height: 40px; border-radius: 8px; }
.backup-browse { min-height: 36px; padding: 0 16px; font-size: 14px; font-weight: 500; }
@media (max-width: 560px) {
  .backup-page .backup-drop { flex-direction: column; text-align: center; padding: 16px; gap: 10px; }
  .backup-drop > span { max-width: 100%; }
  .backup-browse { min-height: 44px; }
}
.backup-page .restore-summary {
  background: transparent; border: 0; border-radius: 6px; padding: 3px 6px; cursor: pointer;
  color: #0068d6; font-size: 13px; line-height: 1.5; white-space: normal; text-align: left;
}
.backup-page .restore-summary.blocked { background: #fff0f0; color: #b42318; font-weight: 600; }
.backup-page .restore-summary:hover { text-decoration: underline; }
.panel { padding: 20px; border-radius: 8px; box-shadow: 0 0 0 1px #e5e5e5; background: white; }
.panel h2 { font-size: 15px; font-weight: 600; }
.panel p { color: #666; font-size: 13px; line-height: 1.6; overflow-wrap: anywhere; }
.line { display: flex; align-items: center; justify-content: space-between; flex-wrap: wrap; gap: 12px; }
label { display: flex; align-items: center; gap: 8px; overflow-wrap: anywhere; }
input[type=checkbox] { accent-color: #171717; flex-shrink: 0; }
@media (max-width: 640px) { .panel { padding: 14px; } }
</style>
