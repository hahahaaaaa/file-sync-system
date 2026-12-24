import { computed, onMounted, onUnmounted, shallowRef } from 'vue'
import { Client } from '@stomp/stompjs'
import { crawlerApi } from '@/api/crawler'
import { useFollow } from '@/composables/useFollow'
import { getWsBaseUrl } from '@/utils/desktopRuntime'
import { loadCrawlerTasks, novelDashboardTasks } from '@/utils/novelDashboardTasks'

export function useNovelDashboardTasks() {
  const tasks = shallowRef(new Map())
  const { items: subscriptions, refresh: refreshSubscriptions } = useFollow()
  const rows = computed(() => novelDashboardTasks(tasks.value.values(), subscriptions.value))
  let pending
  let timer
  let client

  function update(task) {
    if (!task?.id) return
    const old = tasks.value.get(task.id)
    if (old?.updatedAt && task.updatedAt && old.updatedAt > task.updatedAt) return
    const next = new Map(tasks.value)
    if (task.taskSource === 'FOLLOW' && task.status === 'SUCCESS' && !task.scheduleEnabled) {
      next.delete(task.id)
    } else {
      next.set(task.id, task)
    }
    tasks.value = next
  }

  async function refresh() {
    if (pending) return
    pending = new Map()
    const [list] = await Promise.allSettled([loadCrawlerTasks(crawlerApi.listTasks), refreshSubscriptions()])
    if (list.status === 'fulfilled') tasks.value = list.value
    pending.forEach(update)
    pending = null
  }

  function onVisible() {
    if (!document.hidden) refresh()
  }

  onMounted(() => {
    const token = localStorage.getItem('token') || sessionStorage.getItem('token')
    client = new Client({
      brokerURL: getWsBaseUrl(),
      connectHeaders: { Authorization: token ? 'Bearer ' + token : '' },
      reconnectDelay: 3000,
      connectionTimeout: 8000,
      onConnect() {
        client.subscribe('/topic/crawler-overview', message => {
          try {
            const task = JSON.parse(message.body)
            pending?.set(task.id, task)
            update(task)
          } catch (error) {
            console.warn('无法解析仪表盘采集进度', error)
          }
        })
        refresh()
      }
    })
    client.activate()
    // 补齐订阅变更、删除和断线期间的任务。
    timer = setInterval(onVisible, 30000)
    document.addEventListener('visibilitychange', onVisible)
  })

  onUnmounted(() => {
    clearInterval(timer)
    document.removeEventListener('visibilitychange', onVisible)
    client?.deactivate()
  })
  return { rows, refresh }
}
