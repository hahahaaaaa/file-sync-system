<template>
  <div class="flex items-center gap-2 w-full">
    <div class="flex-1 h-2 bg-gray-100 rounded-pill overflow-hidden">
      <div
        class="h-full rounded-pill transition-all duration-300"
        :class="barClass"
        :style="{ width: clamped + '%' }"
      />
    </div>
    <span v-if="showText" class="text-xs text-gray-500 font-mono shrink-0">{{ clamped }}%</span>
  </div>
</template>

<script setup>
import { computed } from 'vue'

const props = defineProps({
  percentage: { type: Number, default: 0 },
  // '' | success | exception
  status: { type: String, default: '' },
  showText: { type: Boolean, default: true }
})

const clamped = computed(() => Math.min(100, Math.max(0, Math.round(props.percentage))))

const barClass = computed(() => {
  if (props.status === 'success') return 'bg-success'
  if (props.status === 'exception') return 'bg-ship'
  return 'bg-link'
})
</script>
