<script setup>
import { computed, nextTick, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { BookOpen, Copy, Film, RefreshCw } from 'lucide-vue-next'
import { GButton, GDialog } from '@/components/ui'
import { useIsMobile } from '@/composables/useIsMobile'
import { switchTaskType } from '@/composables/useTaskCreation'
import { parseSchedule, previewSchedule, readSchedule, scheduleFields, scheduleSummary, serializeSchedule } from '@/utils/taskSchedule'
import TaskSchedulePreview from './TaskSchedulePreview.vue'

const visible = defineModel({ type: Boolean, default: false })
const props = defineProps({
  kind: { type: String, required: true },
  title: { type: String, required: true },
  editing: Boolean,
  form: { type: Object, required: true },
  submit: { type: Function, required: true },
  manualOnly: Boolean
})
const emit = defineEmits(['schedule'])
const router = useRouter()
const mobile = useIsMobile()
const types = [
  ['NovelCrawler', '小说采集', BookOpen], ['Sync', '文件同步', RefreshCw],
  ['Duplicates', '文件排重', Copy], ['VideoStrm', 'STRM 生成', Film]
]
const labels = { OFF: '手动', INTERVAL: '分钟', HOURLY: '每小时', DAILY: '每天', WEEKLY: '每周', MONTHLY: '每月', CUSTOM: 'Cron' }
const scheduleOnly = computed(() => props.kind === 'Backup')
const zone = computed(() => scheduleOnly.value && props.form.zone || 'Asia/Shanghai')
const modes = computed(() => Object.keys(labels).filter(k => k !== 'OFF' || ['NovelCrawler', 'Duplicates'].includes(props.kind)))
const week = '一二三四五六日'
const root = ref()
const planning = ref(false)
const sheet = ref(false)
const saving = ref(false)
const destination = ref(null)
const now = ref(Date.now())
const original = ref('')
let initialFields = {}
const plan = ref(parseSchedule(''))

watch(visible, (open, _, cleanup) => {
  sheet.value = false
  if (!open) return
  planning.value = scheduleOnly.value
  destination.value = null
  original.value = readSchedule(props.kind, props.form)
  initialFields = Object.fromEntries(
    Object.keys(scheduleFields(props.kind, original.value)).map(key => [key, props.form[key]])
  )
  plan.value = parseSchedule(original.value)
  if (!original.value && !modes.value.includes('OFF')) plan.value.mode = 'DAILY'
  now.value = Date.now()
  const timer = setInterval(() => { now.value = Date.now() }, 60000)
  cleanup(() => clearInterval(timer))
}, { immediate: true })
watch(mobile, () => { sheet.value = false })

const off = computed(() => props.manualOnly || plan.value.mode === 'OFF')
const cron = computed(() => off.value ? '' : serializeSchedule(plan.value))
const preview = computed(() => {
  if (!visible.value || !cron.value) return null
  try {
    return previewSchedule(cron.value, now.value, { zone: zone.value, spring: scheduleOnly.value })
  } catch {
    return null
  }
})
const unchanged = computed(() => props.editing && !!cron.value && cron.value === original.value)
const valid = computed(() => off.value || !!preview.value || unchanged.value)
const summary = computed(() => {
  const p = plan.value
  if (off.value) return props.kind === 'NovelCrawler' ? '仅执行一次' : '手动扫描'
  if (!valid.value) return '请检查执行计划'
  return scheduleSummary(p)
})
const hint = computed(() => {
  if (props.manualOnly) return '桌面端本地或混合扫描仅支持手动执行'
  if (off.value) return '不重复执行'
  if (!preview.value) return unchanged.value ? '当前表达式无法预览，保存时保留原值' : '请选择完整的执行时间，或检查自定义计划'
  if (props.form.enabled === false) return '任务已禁用，以下为启用后的计划'
  if (plan.value.mode === 'MONTHLY' && plan.value.date > 28) return '没有该日期的月份会跳过'
  return ''
})
const nextTime = computed(() => {
  const first = preview.value?.runs[0]
  if (!first) return summary.value
  return (props.form.enabled === false ? '启用后 ' : '下次 ') + first.toISOString().slice(5, 16).replace('T', ' ')
})

function showPlan(value) {
  planning.value = value
  nextTick(() => root.value?.closest('[data-dialog-body]')?.scrollTo(0, 0))
}
function chooseMode(mode) {
  if (mode === 'CUSTOM' && cron.value) plan.value.custom = cron.value
  plan.value.mode = mode
}
function toggleDay(i) {
  const days = plan.value.days
  plan.value.days = days.includes(i) ? days.filter(d => d !== i) : [...days, i].sort()
}
async function save() {
  if (saving.value) return
  if (!valid.value) return showPlan(true)
  saving.value = true
  try {
    // 校验失败后用户可能切回原计划，此时也要撤销上次写入表单的调度字段。
    emit('schedule', unchanged.value ? initialFields : scheduleFields(props.kind, cron.value))
    await props.submit()
    if (visible.value) showPlan(false)
  } finally {
    saving.value = false
  }
}
</script>

<template>
  <GDialog v-model="visible" :title="title" width="1120px" fullscreen-on-mobile :close-on-overlay="false">
    <div ref="root" class="task-editor">
      <div class="min-w-0">
        <div v-if="!editing && !scheduleOnly" class="types">
          <button v-for="[id, label, icon] in types" :key="id" type="button" :aria-pressed="id === kind"
            :disabled="saving" @click="destination = id === kind ? null : { id, label }">
            <component :is="icon" :size="17" />{{ label }}
          </button>
        </div>
        <div v-if="destination" class="mb-3 rounded bg-gray-50 p-3 text-sm" role="alert">
          切换到{{ destination.label }}会清空当前任务配置，并保留兼容的执行计划。
          <div class="mt-2 flex justify-end gap-2">
            <GButton @click="destination = null">留在此处</GButton>
            <GButton type="primary" @click="switchTaskType(router, destination.id, cron)">切换</GButton>
          </div>
        </div>
        <div v-if="!scheduleOnly" class="sections">
          <button type="button" :aria-pressed="!planning" @click="showPlan(false)">任务配置</button>
          <button type="button" :aria-pressed="planning" @click="showPlan(true)">执行计划</button>
        </div>
        <div v-if="!scheduleOnly" v-show="!planning" class="fields">
          <slot />
          <div class="mt-5 flex justify-end">
            <GButton icon="CalendarDays" @click="showPlan(true)">设置执行计划</GButton>
          </div>
        </div>
        <div v-show="planning" class="plan">
          <p v-if="manualOnly">{{ hint }}</p>
          <template v-else>
            <div class="flex items-center justify-between">重复频率<small>{{ zone === 'Asia/Shanghai' ? '北京时间 UTC+8' : zone }}</small></div>
            <div class="choices">
              <button v-for="k in modes" :key="k" type="button" :aria-pressed="plan.mode === k" @click="chooseMode(k)">
                {{ k === 'CUSTOM' && scheduleOnly ? '自定义' : k === 'OFF' && kind === 'NovelCrawler' ? '仅一次' : labels[k] }}
              </button>
            </div>
            <template v-if="plan.mode === 'WEEKLY'">
              <div class="flex items-center gap-3">重复日期
                <button type="button" class="ml-auto" @click="plan.days = [0,1,2,3,4]">工作日</button>
                <button type="button" @click="plan.days = [5,6]">周末</button>
              </div>
              <div class="choices days">
                <button v-for="(d,i) in week" :key="d" type="button" :aria-pressed="plan.days.includes(i)" @click="toggleDay(i)">周{{ d }}</button>
              </div>
            </template>
            <label v-if="plan.mode === 'MONTHLY'">每月日期
              <select v-model="plan.date"><option v-for="n in 31" :key="n" :value="n">{{ n }} 日</option><option value="L">最后一天</option></select>
            </label>
            <label v-if="['DAILY','WEEKLY','MONTHLY'].includes(plan.mode)">执行时间
              <input v-model="plan.time" type="time" />
            </label>
            <label v-if="plan.mode === 'INTERVAL'">分钟间隔（每小时从整点重新计算）
              <select v-model="plan.interval"><option v-for="n in 59" :key="n" :value="n">{{ n }} 分钟</option></select>
            </label>
            <label v-if="plan.mode === 'HOURLY'">每小时执行时间
              <select v-model="plan.minute"><option v-for="n in 60" :key="n" :value="n-1">第 {{ n-1 }} 分钟</option></select>
            </label>
            <label v-if="plan.mode === 'CUSTOM'">{{ scheduleOnly ? 'Spring' : 'Quartz' }} Cron · 秒 分 时 日 月 周
              <input v-model="plan.custom" type="text" placeholder="0 0 2 * * ?" />
            </label>
            <p v-if="!valid" role="alert" class="text-danger-text">{{ hint }}</p>
            <p v-else-if="off">{{ summary }}，不重复执行</p>
            <p v-else-if="scheduleOnly" class="text-sm text-gray-500">{{ summary }}</p>
            <code v-else class="block rounded bg-gray-50 p-3 break-all">Cron　{{ cron }}</code>
          </template>
        </div>
      </div>
      <aside v-if="!mobile" class="preview">
        <TaskSchedulePreview :summary="summary" :hint="hint" :preview="preview" />
      </aside>
    </div>
    <template #footer>
      <button v-if="mobile" type="button" class="mr-auto text-left text-xs" @click="sheet = true">
        <strong class="block">{{ nextTime }}</strong>查看执行预览 ›
      </button>
      <GButton v-else :disabled="saving" @click="visible = false">取消</GButton>
      <GButton type="primary" :loading="saving" :disabled="!!destination" @click="save">{{ scheduleOnly ? '应用执行时间' : editing ? '保存修改' : '创建任务' }}</GButton>
    </template>
  </GDialog>
  <GDialog v-model="sheet" title="执行计划" bottom-sheet-on-mobile z-index-class="z-[120]">
    <TaskSchedulePreview :summary="summary" :hint="hint" :preview="preview" />
    <template #footer><GButton @click="sheet = false">完成</GButton></template>
  </GDialog>
</template>

<style scoped>
.task-editor { display: grid; grid-template-columns: minmax(0,1fr) minmax(290px,30%); gap: 24px; align-items: start; font-size: 14px; }
.preview { position: sticky; top: 0; padding: 18px; border-radius: 8px; box-shadow: 0 0 0 1px #00000014; }
.types { display: grid; grid-template-columns: repeat(4,1fr); gap: 8px; margin-bottom: 14px; }
.types button, .choices button, .plan input, .plan select {
  display: flex; align-items: center; justify-content: center; gap: 8px; border: 1px solid #dedede;
  border-radius: 6px; min-height: 40px; padding: 0 8px; background: #fff; color: #171717;
}
.types button { min-height: 46px; white-space: nowrap; }
.types button[aria-pressed=true] { border-color: #171717; box-shadow: inset 0 0 0 1px #171717; font-weight: 600; background: #fafafa; }
.sections { display: flex; gap: 26px; margin-bottom: 18px; border-bottom: 1px solid #eee; }
.sections button { padding: 10px 0; color: #666; border-bottom: 2px solid transparent; }
.sections button[aria-pressed=true] { color: #171717; font-weight: 600; border-color: currentColor; }
.fields :deep(.g-form-section-title) { box-shadow: none; border: 0; border-bottom: 1px solid #eee; }
.choices { display: flex; flex-wrap: wrap; gap: 8px; margin: 12px 0 20px; }
.choices button { flex: 1; white-space: nowrap; }
.choices button[aria-pressed=true] { background: #171717; color: white; border-color: #171717; }
.plan label { display: grid; gap: 6px; margin-bottom: 14px; }
.plan input, .plan select { width: 100%; max-width: 360px; }
.plan small { color: #666; font-size: 12px; }
@media (max-width: 960px) {
  .types { grid-template-columns: repeat(2,1fr); }
  .days { flex-wrap: nowrap; gap: 4px; }
  .days button { padding: 0; font-size: 12px; }
}
@media (max-width: 768px) {
  .task-editor { display: block; }
  .plan button, .plan select, .plan input { min-height: 44px; }
  .plan select, .plan input { font-size: 16px; }
  .fields :deep(.g-form-grid) { grid-template-columns: minmax(0,1fr); }
}
</style>
