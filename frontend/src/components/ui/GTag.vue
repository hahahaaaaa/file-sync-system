<template>
  <span
    class="inline-flex items-center gap-1 rounded-pill text-xs font-medium px-2 py-0.5 whitespace-nowrap"
    :class="typeClass"
  >
    <slot />
  </span>
</template>

<script setup>
import { computed } from 'vue'

const props = defineProps({
  // success | warning | danger | info | blue
  type: { type: String, default: 'info' }
})

const typeClass = computed(() => {
  switch (props.type) {
    case 'success':
      return 'bg-success-light text-success-text'
    case 'warning':
      return 'bg-warning-light text-warning-text'
    case 'danger':
      return 'bg-danger-light text-danger-text'
    case 'blue':
      return 'bg-badge-blue-bg text-badge-blue-text'
    default:
      return 'bg-gray-50 text-gray-500'
  }
})
</script>
