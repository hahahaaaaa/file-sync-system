<template>
  <div class="flex items-start gap-2.5 rounded-md p-3 text-sm" :class="typeClass">
    <component :is="iconComponent" :size="16" class="shrink-0 mt-0.5" />
    <div class="min-w-0">
      <div v-if="title" class="font-medium">{{ title }}</div>
      <div v-if="$slots.default" class="opacity-90" :class="{ 'mt-0.5': title }">
        <slot />
      </div>
    </div>
  </div>
</template>

<script setup>
import { computed } from 'vue'
import { CheckCircle2, AlertTriangle, XCircle, Info } from 'lucide-vue-next'

const props = defineProps({
  // success | warning | error | info
  type: { type: String, default: 'info' },
  title: { type: String, default: '' }
})

const typeClass = computed(() => {
  switch (props.type) {
    case 'success':
      return 'bg-success-light text-success-text'
    case 'warning':
      return 'bg-warning-light text-warning-text'
    case 'error':
      return 'bg-danger-light text-danger-text'
    default:
      return 'bg-info-light text-link'
  }
})

const iconComponent = computed(() => {
  switch (props.type) {
    case 'success':
      return CheckCircle2
    case 'warning':
      return AlertTriangle
    case 'error':
      return XCircle
    default:
      return Info
  }
})
</script>
