<template>
  <label
    class="relative inline-flex items-center gap-2 select-none"
    :class="isDisabled ? 'opacity-50 cursor-not-allowed' : 'cursor-pointer'"
  >
    <span
      class="flex items-center justify-center w-4 h-4 rounded-pill transition-colors duration-150"
      :class="checked ? 'bg-link' : 'bg-white shadow-border-light'"
    >
      <span v-if="checked" class="w-1.5 h-1.5 rounded-pill bg-white" />
    </span>
    <input
      type="radio"
      class="sr-only"
      :checked="checked"
      :disabled="isDisabled"
      @change="select"
    />
    <span v-if="label || $slots.default" class="text-sm text-gray-600">
      <slot>{{ label }}</slot>
    </span>
  </label>
</template>

<script setup>
import { computed, inject } from 'vue'
import { radioGroupKey } from './radioContext'

const props = defineProps({
  // 单选值，配合 GRadioGroup 使用
  value: { type: [String, Number, Boolean], required: true },
  label: { type: String, default: '' },
  disabled: { type: Boolean, default: false }
})

const group = inject(radioGroupKey, null)

const checked = computed(() => group && group.model.value === props.value)
const isDisabled = computed(() => props.disabled || (group ? group.disabled.value : false))

function select() {
  if (isDisabled.value || !group) return
  group.update(props.value)
}
</script>
