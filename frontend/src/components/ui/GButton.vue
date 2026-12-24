<template>
  <button
    type="button"
    class="inline-flex items-center justify-center gap-1.5 font-medium rounded transition-colors duration-150 select-none whitespace-nowrap outline-none"
    :class="[sizeClass, typeClass, (disabled || loading) ? 'opacity-50 cursor-not-allowed' : 'cursor-pointer']"
    :disabled="disabled || loading"
    @click="onClick"
  >
    <LoaderCircle v-if="loading" :size="iconSize" class="animate-spin shrink-0" />
    <LucideIcon v-else-if="icon" :name="icon" :size="iconSize" class="shrink-0" />
    <slot />
  </button>
</template>

<script setup>
import { computed } from 'vue'
import { LoaderCircle } from 'lucide-vue-next'
import LucideIcon from '@/components/LucideIcon'

const props = defineProps({
  // primary | secondary | danger | text
  type: { type: String, default: 'secondary' },
  // default | small
  size: { type: String, default: 'default' },
  loading: { type: Boolean, default: false },
  disabled: { type: Boolean, default: false },
  // lucide 图标名，如 'Plus'、'Trash2'
  icon: { type: String, default: '' }
})

const emit = defineEmits(['click'])

const sizeClass = computed(() =>
  props.size === 'small' ? 'h-8 max-md:h-11 px-3 text-[13px]' : 'h-9 max-md:h-11 px-4 text-sm'
)

const iconSize = computed(() => (props.size === 'small' ? 14 : 16))

const typeClass = computed(() => {
  switch (props.type) {
    case 'primary':
      return 'bg-vercel-black text-white hover:bg-black'
    case 'danger':
      return 'bg-ship text-white hover:bg-danger-text'
    case 'text':
      return 'bg-transparent text-link hover:text-link-hover'
    default:
      return 'bg-white text-gray-900 shadow-border-light hover:bg-gray-50'
  }
})

function onClick(event) {
  if (props.disabled || props.loading) return
  emit('click', event)
}
</script>
