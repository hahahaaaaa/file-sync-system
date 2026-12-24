import { onMounted } from 'vue'
import { scheduleFields } from '@/utils/taskSchedule'

// 只在当前应用内转交一次执行计划，不把表单数据放进 URL 或持久化存储。
let pending = null

export async function switchTaskType(router, kind, cron) {
  pending = { kind, cron }
  try {
    const failure = await router.push({ name: kind })
    if (failure || router.currentRoute.value.name !== kind) pending = null
  } catch (error) {
    pending = null
    throw error
  }
}

export function useTaskCreation(kind, open, getForm) {
  onMounted(() => {
    if (pending?.kind !== kind) return
    const { cron } = pending
    pending = null
    open()
    if (cron) Object.assign(getForm(), scheduleFields(kind, cron))
  })
}
