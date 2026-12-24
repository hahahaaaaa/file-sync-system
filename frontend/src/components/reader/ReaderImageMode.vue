<template>
  <div class="reader-image-mode" role="group" aria-label="漫画/图片正文">
    <!-- 手机上双指缩放不便，给一个明确的尺寸切换 -->
    <button
      v-if="images.length"
      type="button"
      class="reader-image-zoom-btn"
      :aria-pressed="zoomed"
      @click="zoomed = !zoomed"
    >
      <LucideIcon :name="zoomed ? 'Minimize2' : 'Maximize2'" :size="14" />
      {{ zoomed ? '适应宽度' : '原始尺寸' }}
    </button>
    <figure
      v-for="(image, index) in images"
      :key="`${image}-${index}`"
      class="reader-image-figure"
      :class="{ 'reader-image-figure--zoom': zoomed }"
      :style="figureStyle(index)"
      data-no-swipe
      @pointerdown.passive="onFigurePointerDown($event, index, $event.currentTarget)"
      @pointermove.passive="onFigurePointerMove($event, index, $event.currentTarget)"
      @pointerup.passive="onFigurePointerUp($event, index)"
      @pointercancel.passive="onFigurePointerCancel($event)"
    >
      <img
        v-if="!failed[index]"
        class="reader-image"
        :class="{ 'reader-image--zoom': zoomed, 'reader-image--reset': viewOf(index).resetting }"
        :style="imageStyle(index)"
        :src="resolveUrl ? resolveUrl(image) : image"
        :alt="`第 ${index + 1} 页`"
        loading="lazy"
        decoding="async"
        draggable="false"
        @error="markFailed(index)"
      >
      <figcaption v-else class="reader-image-error">
        第 {{ index + 1 }} 页加载失败
        <button type="button" class="reader-image-retry" @click="retry(index)">重试</button>
      </figcaption>
    </figure>
    <p v-if="images.length === 0" class="reader-image-empty">暂无图片</p>
  </div>
</template>

<script setup>
import { reactive, ref, watch } from 'vue'
import LucideIcon from '@/components/LucideIcon'

const props = defineProps({
  images: { type: Array, default: () => [] },
  resolveUrl: { type: Function, default: null }
})

const failed = reactive({})
const zoomed = ref(false)

watch(() => props.images, () => {
  Object.keys(failed).forEach(key => delete failed[key])
  Object.keys(transforms).forEach(key => delete transforms[key])
  pointers.clear()
  activePinch.value = false
  pinchStart = null
  panStart = null
  tapCandidate = null
  lastTap = null
})

const markFailed = (index) => {
  failed[index] = true
}

const retry = (index) => {
  delete failed[index]
  // 强制刷新 img：先标记失败再删除即可让 v-if 重新创建节点
  failed[index] = false
  delete failed[index]
}

/* ---------- 捏合缩放 / 平移 / 双击复位（交互规范 §6.3） ----------
   scale 钳制 1–4×，以两指中点为 transform-origin；scale>1 单指平移并钳制边界。
   touch-action:none 只出现在缩放视口（figure）上，绝不落到 <main> 或其祖先。 */
const MIN_SCALE = 1
const MAX_SCALE = 4
const RESET_MS = 120
const transforms = reactive({})
const pointers = new Map()
const activePinch = ref(false)
let pinchStart = null
let panStart = null
let tapCandidate = null
let lastTap = null

const clamp = (value, min, max) => Math.min(max, Math.max(min, value))
const distance = (a, b) => Math.hypot(a.x - b.x, a.y - b.y)

const IDENTITY = { scale: 1, x: 0, y: 0, originX: '50%', originY: '50%', resetting: false }
// 渲染期只读：不能在 render 中往 reactive 对象新增 key，否则可能触发递归更新。
const viewOf = (index) => transforms[index] || IDENTITY
const transformOf = (index) => {
  if (!transforms[index]) {
    transforms[index] = { ...IDENTITY }
  }
  return transforms[index]
}

const figureStyle = (index) => {
  const state = viewOf(index)
  return {
    // 缩放 / 捏合中才禁用原生手势；scale=1 时保留 .rd-scroll 的原生纵向滚动。
    touchAction: state.scale > MIN_SCALE || activePinch.value ? 'none' : 'pan-y',
    overflow: state.scale > MIN_SCALE ? 'hidden' : undefined
  }
}

const imageStyle = (index) => {
  const state = viewOf(index)
  return {
    transform: `translate(${state.x}px, ${state.y}px) scale(${state.scale})`,
    transformOrigin: `${state.originX} ${state.originY}`
  }
}

const clampOffsets = (state, figure) => {
  const img = figure?.querySelector?.('.reader-image')
  if (!img || !figure) { state.x = 0; state.y = 0; return }
  const viewW = figure.clientWidth || 0
  const viewH = figure.clientHeight || 0
  const contentW = (img.offsetWidth || viewW) * state.scale
  const contentH = (img.offsetHeight || viewH) * state.scale
  const maxX = Math.max(0, (contentW - viewW) / 2)
  const maxY = Math.max(0, (contentH - viewH) / 2)
  state.x = clamp(state.x, -maxX, maxX)
  state.y = clamp(state.y, -maxY, maxY)
}

const onFigurePointerDown = (event, index, figure) => {
  if (event.pointerType === 'mouse') return
  const state = transformOf(index)
  state.resetting = false
  pointers.set(event.pointerId, { x: event.clientX, y: event.clientY })
  activePinch.value = pointers.size >= 2
  if (pointers.size === 2) {
    const [a, b] = [...pointers.values()]
    const rect = figure?.getBoundingClientRect?.()
    // transform-origin 取两指中点，而不是第二根手指的落点
    state.originX = `${(a.x + b.x) / 2 - (rect?.left || 0)}px`
    state.originY = `${(a.y + b.y) / 2 - (rect?.top || 0)}px`
    pinchStart = { distance: Math.max(1, distance(a, b)), scale: state.scale }
    panStart = null
    tapCandidate = null
  } else if (pointers.size === 1) {
    tapCandidate = { index, x: event.clientX, y: event.clientY, t: Date.now() }
    if (state.scale > MIN_SCALE) {
      panStart = { x: event.clientX, y: event.clientY, baseX: state.x, baseY: state.y }
    }
  }
}

const onFigurePointerMove = (event, index, figure) => {
  if (!pointers.has(event.pointerId)) return
  pointers.set(event.pointerId, { x: event.clientX, y: event.clientY })
  const state = transformOf(index)
  if (pointers.size >= 2) {
    if (!pinchStart) return
    const [a, b] = [...pointers.values()]
    state.scale = clamp(pinchStart.scale * distance(a, b) / pinchStart.distance, MIN_SCALE, MAX_SCALE)
    clampOffsets(state, figure)
    return
  }
  if (pointers.size === 1 && state.scale > MIN_SCALE && panStart) {
    state.x = panStart.baseX + (event.clientX - panStart.x)
    state.y = panStart.baseY + (event.clientY - panStart.y)
    clampOffsets(state, figure)
    if (Math.hypot(event.clientX - panStart.x, event.clientY - panStart.y) >= 10) tapCandidate = null
  }
}

const onFigurePointerUp = (event, index) => {
  if (!pointers.has(event.pointerId)) return
  pointers.delete(event.pointerId)
  if (pointers.size < 2) { pinchStart = null; activePinch.value = false }
  if (pointers.size >= 2) return
  if (pointers.size === 1) {
    const rest = [...pointers.values()][0]
    const state = transformOf(index)
    panStart = { x: rest.x, y: rest.y, baseX: state.x, baseY: state.y }
    tapCandidate = null
    return
  }
  panStart = null
  const tap = tapCandidate
  tapCandidate = null
  const now = Date.now()
  const isTap = tap && tap.index === index
    && Math.hypot(event.clientX - tap.x, event.clientY - tap.y) < 10
    && now - tap.t < 600
  if (!isTap) { lastTap = null; return }
  if (lastTap && lastTap.index === index && now - lastTap.t < 300
    && Math.hypot(event.clientX - lastTap.x, event.clientY - lastTap.y) < 10) {
    resetTransform(index)
    lastTap = null
  } else {
    lastTap = { index, t: now, x: event.clientX, y: event.clientY }
  }
}

const onFigurePointerCancel = (event) => {
  pointers.delete(event.pointerId)
  if (pointers.size < 2) { pinchStart = null; activePinch.value = false }
  if (pointers.size === 1) {
    const rest = [...pointers.values()][0]
    panStart = { x: rest.x, y: rest.y, baseX: 0, baseY: 0 }
  } else {
    panStart = null
  }
  tapCandidate = null
}

function resetTransform(index) {
  const state = transformOf(index)
  state.resetting = true
  state.scale = MIN_SCALE
  state.x = 0
  state.y = 0
  state.originX = '50%'
  state.originY = '50%'
  window.setTimeout(() => { state.resetting = false }, RESET_MS)
}
</script>

<style scoped>
.reader-image-mode {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 12px;
  width: 100%;
}

.reader-image-zoom-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  min-height: 36px;
  padding: 0 12px;
  border-radius: 6px;
  background: #fff;
  color: #4d4d4d;
  font-size: 12px;
  box-shadow: 0 0 0 1px rgba(0, 0, 0, 0.08);
}

.reader-image-figure {
  width: 100%;
  margin: 0;
  display: flex;
  justify-content: center;
}

.reader-image-figure--zoom {
  width: max-content;
  min-width: 100%;
  justify-content: flex-start;
  max-width: 100%;
  overflow-x: auto;
}

.reader-image {
  display: block;
  max-width: 100%;
  height: auto;
  border-radius: 8px;
  box-shadow: 0 0 0 1px var(--reader-divider, rgba(0, 0, 0, 0.08));
  background: var(--reader-panel-bg, #fff);
}

.reader-image--zoom {
  max-width: none;
  width: auto;
}

@media (max-width: 768px) {
  .reader-image--reset {
    transition: transform 120ms ease-out;
  }
}

.reader-image-error {
  padding: 16px;
  color: var(--reader-muted, #6b7280);
  font-size: 14px;
}

.reader-image-retry {
  margin-left: 8px;
  padding: 4px 10px;
  border: 1px solid var(--reader-divider, rgba(0, 0, 0, 0.12));
  border-radius: 6px;
  background: transparent;
  color: inherit;
  cursor: pointer;
}

.reader-image-empty {
  color: var(--reader-muted, #6b7280);
  font-size: 16px;
}

@media (max-width: 768px) {
  .reader-image-zoom-btn,
  .reader-image-retry {
    min-height: 44px;
  }
}

@media (prefers-reduced-motion: reduce) {
  .reader-image--reset {
    transition-duration: 0s;
  }
}
</style>
