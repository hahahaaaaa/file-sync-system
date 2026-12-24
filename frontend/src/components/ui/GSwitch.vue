<template>
  <button
    type="button"
    role="switch"
    :aria-checked="!!model"
    class="g-switch-touch relative inline-flex items-center h-5 w-9 shrink-0 rounded-pill transition-colors duration-200 outline-none"
    :class="[
      model ? 'bg-success' : 'bg-gray-100',
      disabled ? 'opacity-50 cursor-not-allowed' : 'cursor-pointer'
    ]"
    :disabled="disabled"
    @click="toggle"
  >
    <span
      class="inline-block w-3.5 h-3.5 rounded-pill bg-white shadow-border transition-transform duration-200"
      :class="model ? 'translate-x-[18px]' : 'translate-x-[3px]'"
    />
  </button>
</template>

<script setup>
const model = defineModel({ type: Boolean, default: false })

const props = defineProps({
  disabled: { type: Boolean, default: false }
})

const emit = defineEmits(['change'])

function toggle() {
  if (props.disabled) return
  model.value = !model.value
  emit('change', model.value)
}
</script>

<style scoped>
/* 视觉轨道保持 20×36 不变，伪元素把命中盒外扩到 44×44（视觉规范 §5.9 / §6.1 做法②）。 */
@media (max-width: 768px) {
  .g-switch-touch::before {
    content: '';
    position: absolute;
    inset: -12px -4px;
  }
}
</style>
