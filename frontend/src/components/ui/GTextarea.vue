<template>
  <textarea
    v-model="model"
    :rows="rows"
    :placeholder="placeholder"
    :disabled="disabled"
    class="w-full bg-white text-gray-900 placeholder:text-gray-400 rounded shadow-border-light outline-none transition-shadow duration-150 px-3 py-2 text-sm focus:shadow-[0_0_0_1px_#0072f5_inset,0_0_0_3px_rgba(0,114,245,0.1)] disabled:bg-gray-50 disabled:text-gray-400 disabled:cursor-not-allowed"
    @input="emit('input', $event)"
    @change="emit('change', model)"
  />
</template>

<script setup>
const model = defineModel({ type: [String, Number], default: '' })

defineProps({
  rows: { type: [Number, String], default: 3 },
  placeholder: { type: String, default: '' },
  disabled: { type: Boolean, default: false }
})

const emit = defineEmits(['input', 'change'])
</script>
