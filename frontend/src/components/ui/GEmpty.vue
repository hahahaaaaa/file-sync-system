<template>
  <div class="flex flex-col items-center justify-center py-12 text-gray-400">
    <slot name="icon">
      <Inbox :size="32" :stroke-width="1.5" />
    </slot>
    <p class="mt-3 text-sm">
      <slot>{{ description }}</slot>
    </p>
  </div>
</template>

<script setup>
import { Inbox } from 'lucide-vue-next'

defineProps({
  description: { type: String, default: '暂无数据' }
})
</script>
