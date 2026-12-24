<template>
  <Transition name="g-selbar">
    <div
      v-if="visible"
      role="region"
      aria-label="批量操作"
      class="fixed left-3 right-3 bottom-3 z-40 bg-white rounded-md shadow-elevated px-3 py-3 pb-[calc(12px+env(safe-area-inset-bottom))] flex items-center gap-2"
    >
      <span class="text-[13px] text-gray-500 shrink-0 min-w-0 truncate" aria-live="polite">
        {{ displayCountLabel }}
      </span>

      <div class="flex-1 min-w-0" />

      <button
        v-if="primary"
        type="button"
        :aria-label="primary.label"
        :disabled="!!primary.disabled"
        class="flex items-center justify-center h-11 min-w-11 px-3 rounded text-sm font-medium shrink-0 transition-colors hover:bg-gray-50 disabled:text-gray-400 disabled:cursor-not-allowed"
        :class="primary.danger ? 'text-danger-text' : 'text-gray-900'"
        @click="onCommand(primary)"
      >
        {{ primary.label }}
      </button>

      <button
        v-if="secondary"
        type="button"
        :aria-label="secondary.label"
        :disabled="!!secondary.disabled"
        class="flex items-center justify-center h-11 min-w-11 px-3 rounded text-sm font-medium shrink-0 transition-colors hover:bg-gray-50 disabled:text-gray-400 disabled:cursor-not-allowed"
        :class="secondary.danger ? 'text-danger-text' : 'text-gray-900'"
        @click="onCommand(secondary)"
      >
        {{ secondary.label }}
      </button>

      <GDropdown
        v-if="more.length"
        placement="bottom-end"
        :items="more"
        @command="onMoreCommand"
      >
        <template #trigger>
          <button
            type="button"
            aria-label="更多批量操作"
            class="flex items-center justify-center w-11 h-11 rounded text-gray-600 transition-colors hover:bg-gray-50 shrink-0"
          >
            <MoreHorizontal :size="20" />
          </button>
        </template>
      </GDropdown>

      <button
        type="button"
        aria-label="取消选择"
        class="flex items-center justify-center h-11 min-w-11 px-2 rounded text-sm text-gray-500 shrink-0 transition-colors hover:bg-gray-50"
        @click="cancel"
      >
        取消
      </button>
    </div>
  </Transition>
</template>

<script setup>
import { computed, watch, onBeforeUnmount } from 'vue'
import { MoreHorizontal } from 'lucide-vue-next'
import GDropdown from './GDropdown.vue'
import { useIsMobile } from '@/composables/useIsMobile'

const props = defineProps({
  modelValue: { type: Array, default: () => [] },
  countLabel: { type: String, default: undefined },
  primary: { type: Object, default: undefined }, // { label, danger?, disabled?, loading?, command }
  secondary: { type: Object, default: undefined },
  more: { type: Array, default: () => [] }
})

const emit = defineEmits(['update:modelValue', 'command', 'cancel'])

const isMobile = useIsMobile()
const visible = computed(() => isMobile.value && props.modelValue.length > 0)
const displayCountLabel = computed(
  () => props.countLabel ?? `已选 ${props.modelValue.length} 项`
)

// 出现时给真实滚动容器 <main> 加 padding，消失清零（交互规范 §3.4）。
watch(
  visible,
  (show) => {
    if (typeof document === 'undefined') return
    const main = document.querySelector('main')
    if (!main) return
    main.style.setProperty(
      '--g-selection-bar-space',
      show ? 'calc(76px + env(safe-area-inset-bottom))' : '0px'
    )
  },
  { immediate: true }
)

function onCommand(action) {
  if (!action || action.disabled || action.loading) return
  emit('command', action.command)
}

function onMoreCommand(command) {
  emit('command', command)
}

function cancel() {
  emit('update:modelValue', [])
  emit('cancel')
}

onBeforeUnmount(() => {
  if (typeof document === 'undefined') return
  const main = document.querySelector('main')
  if (main) main.style.setProperty('--g-selection-bar-space', '0px')
})
</script>

<style scoped>
.g-selbar-enter-active,
.g-selbar-leave-active {
  transition: opacity 0.12s ease, transform 0.12s ease;
}
.g-selbar-enter-from,
.g-selbar-leave-to {
  opacity: 0;
  transform: translateY(12px);
}
@media (prefers-reduced-motion: reduce) {
  .g-selbar-enter-active,
  .g-selbar-leave-active {
    transition-duration: 0ms;
  }
}
</style>
