import { ref, computed, onUnmounted } from 'vue'

// 唯一 isMobile 口径：≤768px（含 768），与 DESIGN.md §8 / 视觉规范 §2.3 一致。
// 模块级单例 + 引用计数：全站所有组件只挂一个 matchMedia('(max-width: 768px)')。
const MOBILE_QUERY = '(max-width: 768px)'
const mobile = ref(false)
let mql = null
let bound = false
let listeners = 0

function update() {
  mobile.value = mql ? mql.matches : false
}

function bind() {
  if (bound || typeof window === 'undefined' || !window.matchMedia) return
  mql = window.matchMedia(MOBILE_QUERY)
  update()
  if (mql.addEventListener) mql.addEventListener('change', update)
  else if (mql.addListener) mql.addListener(update)
  bound = true
}

function unbind() {
  if (!bound) return
  if (mql.removeEventListener) mql.removeEventListener('change', update)
  else if (mql.removeListener) mql.removeListener(update)
  mql = null
  bound = false
}

/** 必须在 setup 同步期调用；SSR / 无 matchMedia 降级为 false（桌面）。 */
export function useIsMobile() {
  bind()
  listeners += 1
  onUnmounted(() => {
    listeners = Math.max(0, listeners - 1)
    if (listeners === 0) unbind()
  })
  return computed(() => mobile.value)
}
