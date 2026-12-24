<script setup>
import { computed, ref, watch } from 'vue'
import { CalendarDays, ChevronLeft, ChevronRight } from 'lucide-vue-next'

const props = defineProps({
  preview: { type: Object, default: null },
  summary: { type: String, required: true },
  hint: { type: String, default: '' }
})
const month = ref(0)
watch(() => props.preview?.runs[0].getTime(), () => { month.value = 0 })
const start = computed(() => {
  const first = props.preview.runs[0]
  return Date.UTC(first.getUTCFullYear(), first.getUTCMonth() + month.value, 1)
})
const cells = computed(() => props.preview.calendar(start.value))
const week = '一二三四五六日'
</script>

<template>
  <div class="schedule-preview">
    <div class="flex items-center gap-2 font-semibold"><CalendarDays :size="17" />执行预览</div>
    <div class="mt-4 text-lg font-semibold break-words">{{ summary }}</div>
    <p v-if="hint" class="mt-1 text-xs text-gray-500">{{ hint }}</p>
    <template v-if="preview">
      <div class="mt-3 mb-2 flex items-center gap-1">
        <strong class="mr-auto">{{ new Date(start).toISOString().slice(0, 7) }}</strong>
        <button type="button" aria-label="上个月" @click="month--"><ChevronLeft :size="16" /></button>
        <button type="button" aria-label="下个月" @click="month++"><ChevronRight :size="16" /></button>
      </div>
      <div class="calendar">
        <span v-for="d in week" :key="d" class="text-gray-500">{{ d }}</span>
        <span v-for="(cell, i) in cells" :key="i" :class="{ scheduled: cell?.has, first: cell?.first }">{{ cell?.day }}</span>
      </div>
      <div class="mt-4 mb-2 border-t border-gray-200 pt-4 font-medium">接下来三次执行</div>
      <div v-for="date in preview.runs" :key="date.getTime()" class="flex items-center gap-3 py-1.5 text-[13px]">
        {{ date.toISOString().slice(5, 10) }}　周{{ week[(date.getUTCDay() + 6) % 7] }}
        <code class="ml-auto">{{ date.toISOString().slice(11, 19) }}</code>
      </div>
      <p class="mt-3 text-xs text-gray-500">按{{ preview.zone === 'Asia/Shanghai' ? '北京时间' : preview.zone }}预估，实际执行以调度服务为准</p>
    </template>
  </div>
</template>

<style scoped>
.calendar { display: grid; grid-template-columns: repeat(7, 1fr); row-gap: 4px; font-size: 13px; }
.calendar span { margin: auto; width: 29px; line-height: 29px; text-align: center; border-radius: 50%; }
.scheduled { background: #eee; font-weight: 500; }
.first { background: #171717; color: white; }
.schedule-preview button { display: grid; place-items: center; width: 32px; height: 32px; border-radius: 6px; }
.schedule-preview button:hover { background: #f5f5f5; }
@media (max-width: 768px) {
  .schedule-preview button { width: 44px; height: 44px; }
}
</style>
