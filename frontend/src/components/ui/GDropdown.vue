<template>
  <div ref="rootRef" class="relative inline-block">
    <div ref="triggerRef" @click="toggle">
      <slot name="trigger" />
    </div>

    <Teleport to="body">
      <Transition name="g-dropdown">
        <div
          v-if="open"
          ref="panelRef"
          role="menu"
          class="fixed min-w-[160px] max-h-[calc(100dvh-16px)] overflow-y-auto bg-white rounded-md shadow-elevated p-1 max-md:max-w-[calc(100vw-16px)]"
          :class="zIndexClass"
          :style="panelStyle"
        >
          <template v-for="(item, i) in items" :key="i">
            <div
              role="menuitem"
              tabindex="0"
              class="flex items-center rounded px-3 py-1.5 text-sm transition-colors max-md:min-h-11"
              :class="[
                item.divided && i > 0 ? 'mt-1 pt-2 shadow-[0_-1px_0_0_rgba(0,0,0,0.06)] rounded-t-none' : '',
                item.disabled
                  ? 'text-gray-400 cursor-not-allowed'
                  : item.danger
                    ? 'text-danger-text hover:bg-gray-50 cursor-pointer'
                    : 'text-gray-600 hover:bg-gray-50 cursor-pointer'
              ]"
              @click="onCommand(item)"
            >
              {{ item.label }}
            </div>
          </template>
        </div>
      </Transition>
    </Teleport>
  </div>
</template>

<script setup>
import { ref, computed, onMounted, onBeforeUnmount, nextTick } from 'vue'

const props = defineProps({
  // [{ label, command, disabled, divided, danger }]
  items: { type: Array, default: () => [] },
  // bottom-start | bottom-end
  placement: { type: String, default: 'bottom-start' },
  // 页面级保持 z-[2000]；GDialog 内用 z-[110]，GConfirm 内用 z-[130]（交互规范 §4.6）
  zIndexClass: { type: String, default: 'z-[2000]' }
})

const emit = defineEmits(['command'])

const rootRef = ref(null)
const triggerRef = ref(null)
const panelRef = ref(null)
const open = ref(false)
const panelPos = ref({ top: 0, left: 0, right: null })

const panelStyle = computed(() => {
  const style = { top: `${panelPos.value.top}px` }
  if (panelPos.value.right !== null) style.right = `${panelPos.value.right}px`
  else style.left = `${panelPos.value.left}px`
  return style
})

function updatePosition() {
  const rect = triggerRef.value?.getBoundingClientRect()
  if (!rect) return
  panelPos.value = {
    top: rect.bottom + 4,
    left: rect.left,
    right: props.placement === 'bottom-end' ? window.innerWidth - rect.right : null
  }
}

// 面板先渲染再校正：任何锚点（含误用绝对定位的调用方）都不允许越出视口
async function clampToViewport() {
  await nextTick()
  const el = panelRef.value
  if (!el) return
  const r = el.getBoundingClientRect()
  const vw = window.innerWidth
  const vh = window.innerHeight
  const M = 8
  let { top, left, right } = panelPos.value
  if (r.left < M) { left = M; right = null }
  else if (r.right > vw - M) { right = M; left = null }
  if (r.bottom > vh - M) {
    const trg = triggerRef.value?.getBoundingClientRect()
    const above = trg ? trg.top - r.height - 4 : top
    top = Math.max(M, above)
  }
  if (top !== panelPos.value.top || left !== panelPos.value.left || right !== panelPos.value.right) {
    panelPos.value = { top, left, right }
  }
}

function toggle() {
  if (!open.value) {
    updatePosition()
    open.value = true
    clampToViewport()
  } else {
    open.value = false
  }
}

function close() {
  open.value = false
}

function onCommand(item) {
  if (item.disabled) return
  emit('command', item.command)
  close()
}

function onClickOutside(event) {
  if (rootRef.value?.contains(event.target)) return
  if (panelRef.value?.contains(event.target)) return
  close()
}

function onScrollOrResize() {
  close()
}

onMounted(() => {
  document.addEventListener('mousedown', onClickOutside)
  window.addEventListener('resize', onScrollOrResize)
  window.addEventListener('scroll', onScrollOrResize, true)
})
onBeforeUnmount(() => {
  document.removeEventListener('mousedown', onClickOutside)
  window.removeEventListener('resize', onScrollOrResize)
  window.removeEventListener('scroll', onScrollOrResize, true)
})
</script>

<style scoped>
.g-dropdown-enter-active,
.g-dropdown-leave-active {
  transition: opacity 0.15s ease, transform 0.15s ease;
}
.g-dropdown-enter-from,
.g-dropdown-leave-to {
  opacity: 0;
  transform: translateY(-4px);
}
</style>
