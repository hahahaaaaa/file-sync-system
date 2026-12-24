<template>
  <span class="inline-flex items-center gap-2 text-gray-500" role="status">
    <LoaderCircle :size="size" class="animate-spin" />
    <span v-if="text" class="text-sm">{{ text }}</span>
  </span>
</template>

<script setup>
import { LoaderCircle } from 'lucide-vue-next'

defineProps({
  size: { type: [Number, String], default: 20 },
  text: { type: String, default: '' }
})
</script>
