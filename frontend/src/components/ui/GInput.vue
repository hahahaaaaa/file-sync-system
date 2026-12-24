<template>
  <div class="relative inline-flex items-center w-full">
    <input
      v-model="model"
      :type="type"
      :placeholder="placeholder"
      :disabled="disabled"
      class="w-full bg-white text-gray-900 placeholder:text-gray-400 rounded shadow-border-light outline-none transition-shadow duration-150 focus:shadow-[0_0_0_1px_#0072f5_inset,0_0_0_3px_rgba(0,114,245,0.1)] disabled:bg-gray-50 disabled:text-gray-400 disabled:cursor-not-allowed"
      :class="[sizeClass, clearable && model ? 'pr-8 max-md:pr-12' : '']"
      @input="emit('input', $event)"
      @change="emit('change', model)"
      @focus="emit('focus', $event)"
      @blur="emit('blur', $event)"
      @keyup.enter="emit('enter', model)"
    />
    <button
      v-if="clearable && model && !disabled"
      type="button"
      tabindex="-1"
      class="absolute right-2 flex items-center justify-center w-5 h-5 rounded-pill text-gray-400 transition-colors hover:text-gray-600 hover:bg-gray-50 max-md:right-0 max-md:w-11 max-md:h-11"
      @click="clear"
    >
      <X :size="13" />
    </button>
  </div>
</template>

<script setup>
import { computed } from 'vue'
import { X } from 'lucide-vue-next'

const model = defineModel({ type: [String, Number], default: '' })

const props = defineProps({
  placeholder: { type: String, default: '' },
  disabled: { type: Boolean, default: false },
  clearable: { type: Boolean, default: false },
  // default | small
  size: { type: String, default: 'default' },
  type: { type: String, default: 'text' }
})

const emit = defineEmits(['input', 'change', 'focus', 'blur', 'enter'])

const sizeClass = computed(() =>
  props.size === 'small' ? 'h-8 max-md:h-11 px-3 text-[13px]' : 'h-9 max-md:h-11 px-3 text-sm'
)

function clear() {
  model.value = ''
  emit('change', '')
}
</script>
