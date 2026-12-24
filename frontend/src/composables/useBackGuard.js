import { watch, onBeforeUnmount } from 'vue'

/**
 * 安卓返回键守卫：模块级单层栈，只有栈顶接管 popstate。
 * 交互规范 §5.1 —— 关键约束：
 *   1. popstate 只 pop 一层，handler 内绝不调 history.back()
 *   2. fromPop + history.state.__gLayer 双重防重复 back
 *   3. pushState 第二参数 ''，不改 URL（hash 路由下不触发导航）
 *   4. 非栈顶关闭只摘栈、不 back
 */
const stack = [] // [{ id, setVisible, fromPop }]
let seq = 0
let installed = false

// 程序化关闭时我们自己会调一次 history.back()，它派发的 popstate 不应再消费栈。
// 用带超时的记录表：popstate 到达即消费并清 timer；没到达（如 history 见底）1s 后自动作废。
const pendingBacks = []
function programmaticBack() {
  if (typeof window === 'undefined') return
  const rec = { timer: 0 }
  rec.timer = window.setTimeout(() => {
    const i = pendingBacks.indexOf(rec)
    if (i >= 0) pendingBacks.splice(i, 1)
  }, 1000)
  pendingBacks.push(rec)
  try {
    history.back()
  } catch (e) {
    clearTimeout(rec.timer)
    const i = pendingBacks.indexOf(rec)
    if (i >= 0) pendingBacks.splice(i, 1)
  }
}

function onPopstate() {
  if (pendingBacks.length) {
    const rec = pendingBacks.shift()
    clearTimeout(rec.timer)
    return
  }
  const top = stack[stack.length - 1]
  if (!top) return
  stack.pop()
  top.fromPop = true
  top.setVisible(false)
}

function install() {
  if (installed || typeof window === 'undefined') return
  window.addEventListener('popstate', onPopstate)
  installed = true
}

function closeEntry(entry, allowBack) {
  if (!entry) return
  const i = stack.indexOf(entry)
  const wasTop = i >= 0 && i === stack.length - 1
  if (i >= 0) stack.splice(i, 1)
  const fromPop = entry.fromPop
  if (
    allowBack &&
    !fromPop &&
    wasTop &&
    typeof window !== 'undefined' &&
    history.state &&
    history.state.__gLayer === entry.id
  ) {
    programmaticBack()
  }
}

/** visible: ref/computed<Boolean>。必须在 setup 同步期调用。 */
export function useBackGuard(visible, { id = `g-layer-${++seq}` } = {}) {
  let entry = null
  const setVisible = (v) => {
    visible.value = v
  }

  const stop = watch(
    visible,
    (open) => {
      if (open && !entry) {
        if (typeof window !== 'undefined' && window.history) {
          // 只改 state，不改 URL；hash 路由下不会触发导航。
          try {
            history.pushState({ ...(history.state || {}), __gLayer: id }, '')
          } catch (e) {
            /* file:// 等受限环境降级：仍保留栈语义，只是没有历史项 */
          }
        }
        entry = { id, setVisible, fromPop: false }
        stack.push(entry)
        install()
      } else if (!open && entry) {
        closeEntry(entry, true)
        entry = null
      }
    },
    { immediate: true, flush: 'sync' }
  )

  onBeforeUnmount(() => {
    stop()
    closeEntry(entry, true)
    entry = null
  })

  return { id }
}

/** 供同层组件（如 GConfirm 的调用方）查询当前栈顶 id，避免重复接管。 */
export function currentLayerId() {
  const top = stack[stack.length - 1]
  return top ? top.id : null
}
