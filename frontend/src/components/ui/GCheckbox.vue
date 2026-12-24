<template>
  <label
    class="relative inline-flex items-center gap-2 select-none max-md:min-h-11 max-md:min-w-11"
    :class="disabled ? 'opacity-50 cursor-not-allowed' : 'cursor-pointer'"
  >
    <span
      class="flex items-center justify-center w-4 h-4 rounded-sm transition-colors duration-150"
      :class="model || indeterminate ? 'bg-link' : 'bg-white shadow-border-light'"
    >
      <Check v-if="model && !indeterminate" :size="12" class="text-white" :stroke-width="3" />
      <Minus v-else-if="indeterminate" :size="12" class="text-white" :stroke-width="3" />
    </span>
    <input
      type="checkbox"
      class="sr-only"
      :checked="!!model"
      :disabled="disabled"
      @change="toggle"
    />
    <span v-if="label || $slots.default" class="text-sm text-gray-600">
      <slot>{{ label }}</slot>
    </span>
  </label>
</template>

<script setup>
import { Check, Minus } from 'lucide-vue-next'

const model = defineModel({ type: Boolean, default: false })

const props = defineProps({
  label: { type: String, default: '' },
  indeterminate: { type: Boolean, default: false },
  disabled: { type: Boolean, default: false }
})

const emit = defineEmits(['change'])

function toggle() {
  if (props.disabled) return
  const nextValue = !model.value
  model.value = nextValue
  emit('change', nextValue)
}
</script>
