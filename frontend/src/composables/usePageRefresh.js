import { onBeforeUnmount } from 'vue'

/**
 * 全局「刷新当前页」注册表。
 *
 * 顶栏右上角的刷新按钮属于 App.vue，页面数据却由各个 view 自己持有；
 * 两者之间不再靠 window 事件猜来猜去：view 在 setup 里注册自己的重新拉取函数，
 * 点刷新时 App 调用当前所有已注册的处理器（路由是 out-in 过渡，同一时刻只有一页活着）。
 *
 * 用法：
 *   usePageRefresh(() => Promise.all([fetchList(), fetchStats()]))
 */
const handlers = new Map()
let seq = 0

export function usePageRefresh(handler) {
  if (typeof handler !== 'function') return
  const id = ++seq
  handlers.set(id, handler)
  onBeforeUnmount(() => {
    handlers.delete(id)
  })
}

/** 触发当前页面注册的所有刷新函数，返回实际执行的数量。 */
export async function runPageRefresh(payload = null) {
  const tasks = []
  for (const handler of handlers.values()) {
    try {
      tasks.push(Promise.resolve(handler(payload)))
    } catch (error) {
      tasks.push(Promise.reject(error))
    }
  }
  if (!tasks.length) return 0
  await Promise.allSettled(tasks)
  return tasks.length
}

export function hasPageRefreshHandler() {
  return handlers.size > 0
}
