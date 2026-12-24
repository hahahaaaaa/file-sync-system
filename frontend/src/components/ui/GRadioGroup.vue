<template>
  <div class="inline-flex flex-wrap items-center gap-x-5 gap-y-2" role="radiogroup">
    <slot />
  </div>
</template>

<script setup>
import { provide, toRef } from 'vue'
import { radioGroupKey } from './radioContext'

const model = defineModel({ type: [String, Number, Boolean], default: undefined })

const props = defineProps({
  disabled: { type: Boolean, default: false }
})

const emit = defineEmits(['change'])

provide(radioGroupKey, {
  model,
  disabled: toRef(props, 'disabled'),
  update(value) {
    model.value = value
    emit('change', value)
  }
})
</script>
