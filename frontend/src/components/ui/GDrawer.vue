<template>
  <Teleport to="body">
    <Transition name="g-drawer">
      <div
        v-if="model"
        class="fixed inset-0 z-[100] bg-[hsla(0,0%,98%,0.8)] backdrop-blur-sm"
        :class="sheet ? 'flex items-end' : ''"
        @mousedown.self="onOverlayClick"
      >
        <div
          ref="panelRef"
          class="absolute top-0 h-full bg-white shadow-dialog flex flex-col"
          :class="[
            direction === 'rtl' ? 'right-0' : 'left-0',
            fullscreen ? '!top-0 !bottom-0 !left-0 !right-0 !w-full !h-full !rounded-none' : '',
            sheet && !fullscreen ? '!top-auto !bottom-0 !left-0 !right-0 !w-full !h-auto !rounded-t-lg !rounded-b-none' : ''
          ]"
          :style="panelStyle"
          role="dialog"
          aria-modal="true"
          :aria-labelledby="titleId"
          tabindex="-1"
        >
          <!-- 底部 sheet 拖拽指示条 -->
          <div v-if="sheet && !fullscreen" class="flex justify-center pt-2 pb-1 shrink-0">
            <span class="w-7 h-1 rounded-pill bg-gray-200" aria-hidden="true" />
          </div>
          <!-- header -->
          <div
            class="flex items-center justify-between px-5 py-4 shadow-[0_1px_0_0_rgba(0,0,0,0.08)] shrink-0 max-md:px-4 max-md:py-3"
            :class="sheet ? '!h-[52px] !py-0' : ''"
          >
            <div :class="fullscreen ? 'flex items-center gap-1 min-w-0' : ''">
              <button
                v-if="fullscreen"
                type="button"
                aria-label="返回"
                class="flex items-center justify-center w-11 h-11 -ml-2 rounded text-gray-400 hover:text-gray-900 hover:bg-gray-50"
                @click="close"
              >
                <ArrowLeft :size="18" />
              </button>
              <h3 :id="titleId" class="text-base font-semibold text-gray-900 truncate" :class="sheet ? 'min-w-0' : ''">
                <slot name="title">{{ title }}</slot>
              </h3>
            </div>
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
            class="flex-1 min-w-0 p-5 overflow-x-auto max-md:p-4"
            :class="[
              sheet ? 'overscroll-contain' : '',
              // 页面自带滚动区（如任务详情里的实时日志）时，外层不能滚：
              // 否则日志列表不长高、把整个抽屉撑出外层滚动条，手机上和桌面端表现不一致。
              bodyScroll ? 'overflow-y-auto' : 'overflow-y-hidden min-h-0 flex flex-col'
            ]"
          >
            <slot />
          </div>
          <!-- footer -->
          <div
            v-if="$slots.footer"
            data-dialog-footer
            class="flex items-center justify-end gap-3 px-5 py-4 shadow-[0_-1px_0_0_rgba(0,0,0,0.08)] shrink-0 max-md:px-4"
            :class="sheet ? 'pb-[calc(12px+env(safe-area-inset-bottom))]' : ''"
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
import { X, ArrowLeft } from 'lucide-vue-next'
import { useIsMobile } from '@/composables/useIsMobile'
import { useBackGuard } from '@/composables/useBackGuard'
import { useOverlayBehavior } from '@/composables/useOverlayBehavior'

const model = defineModel({ type: Boolean, default: false })

const props = defineProps({
  title: { type: String, default: '' },
  size: { type: String, default: '480px' },
  // rtl（右侧滑入）| ltr（左侧滑入）
  direction: { type: String, default: 'rtl' },
  showClose: { type: Boolean, default: true },
  closeOnOverlay: { type: Boolean, default: true },
  // ≤768 形态：默认只把含表单的抽屉变底部 sheet；导航抽屉（ltr 280px）保持左侧。
  // 长目录 / 多级下钻选择传 fullscreen-on-mobile 走全屏 sheet（头部返回 + 底部确认）。
  bottomSheetOnMobile: { type: Boolean, default: false },
  fullscreenOnMobile: { type: Boolean, default: false },
  closeLabel: { type: String, default: '关闭' },
  // body 是否由弹层自己滚动（默认是）。页面内部自带滚动区时传 false：
  // body 改为 overflow:hidden，由内容自己撑满并滚动内部列表。
  bodyScroll: { type: Boolean, default: true },
  // 仅底部 sheet 形态生效：给面板一个确定高度（如 '85dvh'），
  // 内部滚动区才有可分配的高度，否则内容会把面板撑到 max-height 之外。
  mobileHeight: { type: String, default: '' }
})

const emit = defineEmits(['close'])
const isMobile = useIsMobile()
const panelRef = ref(null)

let uid = 0
const titleId = `g-drawer-title-${++uid}`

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

const panelStyle = computed(() => {
  if (!isMobile.value) return { width: props.size, maxWidth: 'calc(100vw - 32px)' }
  if (fullscreen.value) {
    return { width: '100%', maxWidth: '100vw', height: '100dvh', maxHeight: '100dvh' }
  }
  if (sheet.value) {
    return {
      width: '100%',
      maxWidth: '100vw',
      height: props.mobileHeight || 'auto',
      maxHeight: 'min(85dvh, calc(100dvh - 16px))',
      marginBottom: 'var(--vv-bottom, 0px)'
    }
  }
  return { width: props.size, maxWidth: 'calc(100vw - 32px)' }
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
</script>

<style scoped>
.g-drawer-enter-active,
.g-drawer-leave-active {
  transition: opacity 0.25s ease;
}
.g-drawer-enter-active > div,
.g-drawer-leave-active > div {
  transition: transform 0.25s ease;
}
.g-drawer-enter-from,
.g-drawer-leave-to {
  opacity: 0;
}
.g-drawer-enter-from > div,
.g-drawer-leave-to > div {
  transform: translateX(100%);
}
.g-drawer-enter-from > div[class*="left-0"],
.g-drawer-leave-to > div[class*="left-0"] {
  transform: translateX(-100%);
}

@media (max-width: 768px) {
  .g-drawer-enter-active.items-end,
  .g-drawer-leave-active.items-end {
    transition: opacity 0.12s ease;
  }
  .g-drawer-enter-active.items-end > div {
    transition: opacity 0.18s cubic-bezier(0.2, 0, 0, 1), transform 0.18s cubic-bezier(0.2, 0, 0, 1);
  }
  .g-drawer-leave-active.items-end > div {
    transition: opacity 0.12s ease, transform 0.12s ease;
  }
  .g-drawer-enter-from.items-end > div,
  .g-drawer-leave-to.items-end > div {
    opacity: 0;
    transform: translateY(24px);
  }
}
@media (prefers-reduced-motion: reduce) {
  .g-drawer-enter-active,
  .g-drawer-leave-active,
  .g-drawer-enter-active > div,
  .g-drawer-leave-active > div {
    transition-duration: 0ms !important;
  }
}
</style>
