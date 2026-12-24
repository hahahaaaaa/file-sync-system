<template>
  <div>
    <div class="flex min-w-0 items-center gap-6 overflow-x-auto overflow-y-hidden shadow-[0_1px_0_0_rgba(0,0,0,0.08)] max-md:items-center" role="tablist">
      <template v-if="tabs.length">
        <button
          v-for="tab in tabs"
          :key="String(tab.name)"
          type="button"
          role="tab"
          :aria-selected="model === tab.name"
          class="relative shrink-0 whitespace-nowrap pb-2.5 text-sm transition-colors duration-150 outline-none max-md:min-h-11 max-md:flex max-md:items-center"
          :class="
            model === tab.name
              ? 'text-gray-900 font-semibold after:absolute after:bottom-0 after:left-0 after:right-0 after:h-0.5 after:bg-link after:rounded-pill'
              : 'text-gray-500 hover:text-link'
          "
          @click="select(tab.name)"
        >
          {{ tab.label }}
        </button>
      </template>
      <slot v-else name="nav" />
    </div>
    <div v-if="$slots.default" class="pt-4">
      <slot />
    </div>
  </div>
</template>

<script setup>
const model = defineModel({ type: [String, Number], default: undefined })

defineProps({
  // [{ label, name }]
  tabs: { type: Array, default: () => [] }
})

const emit = defineEmits(['change'])

function select(name) {
  model.value = name
  emit('change', name)
}
</script>
