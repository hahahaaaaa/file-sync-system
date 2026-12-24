import { nextTick, onBeforeUnmount } from 'vue'

/**
 * GDialog / GDrawer / GConfirm 共用的弹层行为底座（交互规范 §4.2–4.4）：
 *   - 计数式 html.g-overlay-open 锁 <main>（不再写 body.style.overflow）
 *   - 焦点进入 / 归还（isConnected 判断）+ 只给栈顶的 focus trap
 *   - visualViewport 键盘补偿（§4.3 原算法）
 *   - Esc 只关栈顶
 */
let lockCount = 0
const stack = [] // [{ id }]
let seq = 0
// 首个弹层上锁时记录 <main> 的滚动位置，解锁后写回。
// 移动端浏览器在 overflow:auto → hidden 的切换中会把滚动容器的 scrollTop 归零
// （表现：书库滚到一半打开详情/导航抽屉，关闭后回到页面顶部），所以不能只依赖浏览器保留。
let savedScrollTop = null

function lockScroll() {
  if (++lockCount !== 1 || typeof document === 'undefined') return
  const main = document.querySelector('main')
  savedScrollTop = main ? main.scrollTop : null
  document.documentElement.classList.add('g-overlay-open')
}
function unlockScroll() {
  if (--lockCount > 0) return
  lockCount = 0
  if (typeof document === 'undefined') return
  document.documentElement.classList.remove('g-overlay-open')
  const top = savedScrollTop
  savedScrollTop = null
  if (top == null) return
  const restore = () => {
    const main = document.querySelector('main')
    if (main && main.isConnected && Math.abs(main.scrollTop - top) > 1) {
      main.scrollTop = top
    }
  }
  // overflow 恢复后浏览器可能在同一帧内重算布局，rAF + 宏任务各写一次最稳。
  if (typeof requestAnimationFrame === 'function') requestAnimationFrame(restore)
  setTimeout(restore, 60)
}

export function isTopOverlay(id) {
  const top = stack[stack.length - 1]
  return !!top && top.id === id
}
export function anyOverlayOpen() {
  return stack.length > 0
}

const FOCUSABLE =
  'a[href],button:not([disabled]),input:not([disabled]):not([type="hidden"]),select:not([disabled]),textarea:not([disabled]),[tabindex]:not([tabindex="-1"])'

function focusableIn(panel) {
  if (!panel) return []
  return Array.from(panel.querySelectorAll(FOCUSABLE)).filter(
    (el) => el.getClientRects().length > 0 && el.getAttribute('aria-hidden') !== 'true'
  )
}

export function useOverlayBehavior(visible, opts = {}) {
  const id = `g-overlay-${++seq}`
  let active = false
  let opener = null
  let panel = null
  let body = null
  let raf = 0
  let vvBound = false
  let restoreTimer = 0

  // ---- visualViewport 补偿（交互规范 §4.3，数值未改）----
  let heightCapped = false

  /**
   * 只有「移动端」或「软键盘真的弹出」时才需要把弹层高度收进可视区。
   * 桌面端没有软键盘遮挡，抽屉/对话框必须满高；此前无条件设 max-height:85dvh，
   * 会让 1080 高的窗口里抽屉只到 918、底部留 162px 空白，且内容被压扁。
   */
  function needsHeightCap(keyboard) {
    // 只有软键盘真的占据视口时才收高度。原先按「≤768 就收」会把移动端左侧导航抽屉
    // 也截成 85dvh（844 的机器上抽屉只到 717），菜单最后几项被切掉。
    // 120px 阈值用于过滤移动浏览器地址栏收缩带来的视觉视口抖动。
    return keyboard > 120
  }

  function capHeight(v, keyboard) {
    if (needsHeightCap(keyboard)) {
      panel.style.maxHeight = `min(85dvh, ${Math.max(240, Math.floor(v.height - 16))}px)`
      heightCapped = true
    } else if (heightCapped) {
      panel.style.removeProperty('max-height')
      heightCapped = false
    }
  }

  function ensureFooterVisible(v) {
    const footer = panel?.querySelector('[data-dialog-footer]')
    if (!footer) return
    const bottom = (v.offsetTop || 0) + v.height
    const pr = panel.getBoundingClientRect()
    // footer 是面板的 flex 兄弟节点、不在内容滚动容器内，滚动 body 无法让它出现；
    // 这里只负责“面板超出可视区时收一点高度”。旧实现无条件 body.scrollTop=scrollHeight，
    // 且在打开动画期间（面板尚在视口下方）必然命中，会把 sheet 表单顶部（含页签）顶出视野。
    if (pr.bottom <= bottom + 1) return
    if (!needsHeightCap(Math.max(0, window.innerHeight - v.height - (v.offsetTop || 0)))) return
    panel.style.maxHeight = `min(85dvh, ${Math.max(240, Math.floor(v.height - 24))}px)`
    heightCapped = true
  }

  // 仅当字段不在滚动容器可视区内才滚动：无脑 center 会在弹层打开时把表单顶部（含页签）滚出视野。
  function isFieldVisible(el) {
    let p = el.parentElement
    while (p && p !== document.body) {
      const cs = getComputedStyle(p)
      if (/(auto|scroll)/.test(cs.overflowY)) {
        const pr = p.getBoundingClientRect()
        const er = el.getBoundingClientRect()
        return er.top >= pr.top && er.bottom <= pr.bottom
      }
      p = p.parentElement
    }
    return true
  }

  function revealField(el) {
    if (!el || isFieldVisible(el)) return
    el.scrollIntoView({ block: 'center', inline: 'nearest', behavior: 'auto' })
  }

  function applyViewport() {
    cancelAnimationFrame(raf)
    raf = requestAnimationFrame(() => {
      if (!active || !panel || opts.isFullscreen?.()) return
      const v = window.visualViewport
      if (!v) return
      const keyboard = Math.max(0, window.innerHeight - v.height - v.offsetTop)
      panel.style.setProperty('--vv-bottom', `${keyboard}px`)
      capHeight(v, keyboard)
      const activeEl = document.activeElement
      if (activeEl && (activeEl.tagName === 'INPUT' || activeEl.tagName === 'TEXTAREA')) {
        revealField(activeEl)
      }
      ensureFooterVisible(v)
    })
  }

  function onFocusIn(e) {
    if (!isTopOverlay(id)) return
    if (!['INPUT', 'TEXTAREA', 'SELECT'].includes(e.target.tagName)) return
    revealField(e.target)
  }

  function bindViewport() {
    if (vvBound || !window.visualViewport || typeof document === 'undefined') return
    window.visualViewport.addEventListener('resize', applyViewport)
    window.visualViewport.addEventListener('scroll', applyViewport)
    document.addEventListener('focusin', onFocusIn, true)
    vvBound = true
  }
  function unbindViewport() {
    cancelAnimationFrame(raf)
    if (!vvBound) return
    window.visualViewport?.removeEventListener('resize', applyViewport)
    window.visualViewport?.removeEventListener('scroll', applyViewport)
    document.removeEventListener('focusin', onFocusIn, true)
    vvBound = false
    if (panel) {
      panel.style.removeProperty('--vv-bottom')
      panel.style.removeProperty('max-height')
    }
    heightCapped = false
  }

  // ---- 键盘：Esc / focus trap 都只给栈顶 ----
  function onKeydown(e) {
    if (!active || !isTopOverlay(id)) return
    if (e.key === 'Escape') {
      e.preventDefault()
      opts.onEscape?.()
      return
    }
    if (e.key !== 'Tab' || !panel) return
    const items = focusableIn(panel)
    if (!items.length) {
      e.preventDefault()
      panel.focus?.({ preventScroll: true })
      return
    }
    const first = items[0]
    const last = items[items.length - 1]
    const cur = document.activeElement
    if (!panel.contains(cur)) {
      e.preventDefault()
      first.focus({ preventScroll: true })
    } else if (e.shiftKey && cur === first) {
      e.preventDefault()
      last.focus({ preventScroll: true })
    } else if (!e.shiftKey && cur === last) {
      e.preventDefault()
      first.focus({ preventScroll: true })
    }
  }

  async function open(panelEl) {
    if (active || typeof document === 'undefined') return
    active = true
    opener = document.activeElement // Teleport 渲染前记录
    panel = panelEl || null
    body = panel?.querySelector('[data-dialog-body]') || panel || null
    lockScroll()
    stack.push({ id })
    document.addEventListener('keydown', onKeydown, true)
    await nextTick()
    if (!active || !panel) return
    const first = panel.querySelector(
      '[autofocus], input:not([disabled]), textarea:not([disabled]), select:not([disabled])'
    )
    ;(first || panel)?.focus?.({ preventScroll: true })
    bindViewport()
    applyViewport()
  }

  function close() {
    if (!active) return
    active = false
    unbindViewport()
    document.removeEventListener('keydown', onKeydown, true)
    const i = stack.findIndex((x) => x.id === id)
    if (i >= 0) stack.splice(i, 1)
    unlockScroll()
    const target = opener && opener.isConnected ? opener : document.querySelector('main button, main a')
    opener = null
    // 关闭动效期间触发元素可能尚未销毁完成；下一 tick 归还焦点，避免落到失活节点上。
    clearTimeout(restoreTimer)
    restoreTimer = window.setTimeout(() => target?.focus?.({ preventScroll: true }), 0)
    panel = null
    body = null
  }

  onBeforeUnmount(close)

  return { id, open, close, applyViewport, isTop: () => isTopOverlay(id) }
}
