<template>
  <nav class="flex items-center gap-2 text-sm" aria-label="breadcrumb">
    <template v-for="(item, i) in items" :key="i">
      <span v-if="i > 0" class="text-gray-400 select-none">/</span>
      <router-link
        v-if="item.to && i < items.length - 1"
        :to="item.to"
        class="text-gray-500 hover:text-gray-900 transition-colors"
      >
        {{ item.label }}
      </router-link>
      <span
        v-else
        :class="i === items.length - 1 ? 'text-gray-900 font-semibold' : 'text-gray-500'"
      >
        {{ item.label }}
      </span>
    </template>
  </nav>
</template>

<script setup>
defineProps({
  // [{ label, to? }] — 最后一项自动高亮为当前页
  items: { type: Array, default: () => [] }
})
</script>
