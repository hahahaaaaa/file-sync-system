/**
 * 全局滚动容器是 App.vue 里的 <main class="flex-1 min-h-0 overflow-y-auto">，
 * window / body 并不滚动（body 是 overflow: hidden）。
 * 所以「回到顶部」不能写 window.scrollTo，必须找到真正在滚的那一层。
 */

const OVERFLOW_SCROLLABLE = /(auto|scroll|overlay)/

/**
 * 从给定元素往上找第一个「纵向真的能滚」的祖先。
 * 判据同时要求 overflow-y 可滚 且 scrollHeight 超出 clientHeight，
 * 否则会命中一堆 overflow-auto 但内容不足的容器（比如 g-card）。
 */
export function findScrollableAncestor(start) {
  let node = start?.parentElement || null
  while (node && node !== document.body) {
    const style = window.getComputedStyle(node)
    if (OVERFLOW_SCROLLABLE.test(style.overflowY) && node.scrollHeight > node.clientHeight + 1) {
      return node
    }
    node = node.parentElement
  }
  return null
}

/**
 * 把列表所在的滚动容器滚回顶部。
 * - 传 start 时按祖先链找（分页、行内操作等有 DOM 锚点的场景）
 * - 不传时直接取应用的 <main>（页面级动作：搜索、筛选、切视图）
 * 已经贴顶时直接返回，避免无意义的重排。
 */
export function scrollAppToTop(start) {
  const target =
    (start ? findScrollableAncestor(start) : null) ||
    document.querySelector('main') ||
    document.scrollingElement
  if (!target) return
  if (target.scrollTop === 0) return
  // 用 auto 而非 smooth：这类滚动是「跳到新内容开头」，不该让用户等动画
  target.scrollTo({ top: 0, behavior: 'auto' })
}
