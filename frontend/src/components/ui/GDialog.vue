<template>
  <Teleport to="body">
    <Transition name="g-dialog">
      <div
        v-if="model"
        class="fixed inset-0 flex justify-center overflow-y-auto bg-[hsla(0,0%,98%,0.8)] backdrop-blur-sm"
        :class="[zIndexClass, sheet ? 'items-end' : 'items-center', fullscreen ? 'p-0' : '']"
        @mousedown.self="onOverlayClick"
      >
        <div
          ref="panelRef"
          class="relative bg-white rounded-md shadow-dialog flex flex-col my-8 max-h-[calc(100vh-64px)] max-md:my-2 max-md:max-h-[calc(100dvh-16px)]"
          :class="[
            fullscreen ? '!rounded-none !my-0' : '',
            sheet && !fullscreen ? '!rounded-t-lg !rounded-b-none !my-0' : ''
          ]"
          :style="dialogStyle"
          role="dialog"
          aria-modal="true"
          :aria-labelledby="titleId"
          tabindex="-1"
        >
          <!-- 底部 sheet 拖拽指示条（≤768 表单态，28×4px / #e5e5e5） -->
          <div v-if="sheet && !fullscreen" class="flex justify-center pt-2 shrink-0">
            <span class="w-7 h-1 rounded-pill bg-gray-200" aria-hidden="true" />
          </div>
          <!-- header -->
          <div
            class="flex items-center justify-between px-5 py-4 shadow-[0_1px_0_0_rgba(0,0,0,0.08)] max-md:px-4 max-md:py-3"
            :class="sheet ? '!h-[52px] !py-0 shrink-0' : ''"
          >
            <h3 :id="titleId" class="text-base font-semibold text-gray-900 truncate" :class="sheet ? 'min-w-0' : ''">
              <slot name="title">{{ title }}</slot>
            </h3>
            <button
              v-if="showClose"
              type="button"
              :aria-label="closeLabel"
              class="flex items-center justify-center w-7 h-7 -mr-1.5 rounded text-gray-400 transition-colors hover:text-gray-900 hover:bg-gray-50 max-md:w-11 max-md:h-11"
              @click="close"
            >
              <X :size="16" />
            </button>
          </div>
          <!-- body -->
          <div
            data-dialog-body
            class="flex-1 min-h-0 p-5 overflow-y-auto max-md:p-4"
            :class="sheet ? 'overscroll-contain' : ''"
          >
            <slot />
          </div>
          <!-- footer -->
          <div
            v-if="$slots.footer"
            data-dialog-footer
            class="flex flex-wrap items-center justify-end gap-2 px-5 py-4 shadow-[0_-1px_0_0_rgba(0,0,0,0.08)] max-md:px-4 max-md:py-3"
            :class="sheet ? 'shrink-0 pb-[calc(12px+env(safe-area-inset-bottom))]' : ''"
          >
            <slot name="footer" />
          </div>
        </div>
      </div>
    </Transition>
  </Teleport>
</template>

<script setup>
import { ref, computed, watch, nextTick } from 'vue'
import { X } from 'lucide-vue-next'
import { useIsMobile } from '@/composables/useIsMobile'
import { useBackGuard } from '@/composables/useBackGuard'
import { useOverlayBehavior } from '@/composables/useOverlayBehavior'

const model = defineModel({ type: Boolean, default: false })

const props = defineProps({
  title: { type: String, default: '' },
  width: { type: String, default: '600px' },
  // 弹层层级：确认框需要盖住任务详情抽屉，用更高的 z-index。
  zIndexClass: { type: String, default: 'z-[100]' },
  showClose: { type: Boolean, default: true },
  // 点击遮罩是否关闭
  closeOnOverlay: { type: Boolean, default: true },
  // ≤768 形态：默认自动识别表单（含 input/textarea/select）走底部 sheet；
  // 纯展示 / 短确认保持居中；长目录选择由调用方传 fullscreen-on-mobile。
  bottomSheetOnMobile: { type: Boolean, default: false },
  fullscreenOnMobile: { type: Boolean, default: false },
  closeLabel: { type: String, default: '关闭' }
})

const emit = defineEmits(['close'])
const isMobile = useIsMobile()
const panelRef = ref(null)

let uid = 0
const titleId = `g-dialog-title-${++uid}`

// 组件只在挂载期持有实例 id：useBackGuard / useOverlayBehavior 都是模块级栈的入口。
useBackGuard(model)
const overlay = useOverlayBehavior(model, {
  onEscape: () => close(),
  isFullscreen: () => fullscreen.value
})

const hasFormControl = computed(() => {
  const p = panelRef.value
  if (!p) return false
  return !!p.querySelector('input:not([type="hidden"]), textarea, select')
})
const fullscreen = computed(() => isMobile.value && props.fullscreenOnMobile)
const sheet = computed(
  () =>
    isMobile.value &&
    !props.fullscreenOnMobile &&
    (props.bottomSheetOnMobile || hasFormControl.value)
)

const dialogStyle = computed(() => {
  const base = { width: props.width, maxWidth: 'calc(100vw - 32px)' }
  if (!isMobile.value) return base
  if (fullscreen.value) {
    return { width: '100vw', maxWidth: '100vw', height: '100dvh', maxHeight: '100dvh', margin: '0' }
  }
  if (sheet.value) {
    // 键盘弹起时视觉整体上移靠 margin-bottom，避开 transform 与进出场动效打架。
    return {
      width: '100%',
      maxWidth: '100vw',
      maxHeight: 'min(85dvh, calc(100dvh - 16px))',
      marginTop: '0',
      marginBottom: 'var(--vv-bottom, 0px)'
    }
  }
  return base
})

function close() {
  if (!model.value) return
  model.value = false
  emit('close')
}

function onOverlayClick() {
  if (props.closeOnOverlay) close()
}

watch(
  model,
  async (visible) => {
    if (visible) {
      await nextTick()
      overlay.open(panelRef.value)
    } else {
      overlay.close()
    }
  },
  { immediate: true }
)

// Esc 已由 useOverlayBehavior 的栈顶 trap 接管，避免两层弹层同时响应。
</script>

<style scoped>
.g-dialog-enter-active,
.g-dialog-leave-active {
  transition: opacity 0.2s ease;
}
.g-dialog-enter-active > div,
.g-dialog-leave-active > div {
  transition: opacity 0.2s ease, transform 0.2s ease;
}
.g-dialog-enter-from,
.g-dialog-leave-to {
  opacity: 0;
}
.g-dialog-enter-from > div,
.g-dialog-leave-to > div {
  opacity: 0;
  transform: scale(0.96) translateY(8px);
}

/* ≤768 底部 sheet：进入 180ms cubic-bezier(.2,0,0,1)，退出 120ms */
@media (max-width: 768px) {
  .g-dialog-enter-active.items-end,
  .g-dialog-leave-active.items-end {
    transition: opacity 0.12s ease;
  }
  .g-dialog-enter-active.items-end > div {
    transition: opacity 0.18s cubic-bezier(0.2, 0, 0, 1), transform 0.18s cubic-bezier(0.2, 0, 0, 1);
  }
  .g-dialog-leave-active.items-end > div {
    transition: opacity 0.12s ease, transform 0.12s ease;
  }
  .g-dialog-enter-from.items-end > div,
  .g-dialog-leave-to.items-end > div {
    opacity: 0;
    transform: translateY(24px);
  }
}
@media (prefers-reduced-motion: reduce) {
  .g-dialog-enter-active,
  .g-dialog-leave-active,
  .g-dialog-enter-active > div,
  .g-dialog-leave-active > div {
    transition-duration: 0ms !important;
  }
}
</style>
