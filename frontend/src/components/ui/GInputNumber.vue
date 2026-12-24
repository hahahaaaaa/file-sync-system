<template>
  <div
    class="inline-flex items-stretch w-full bg-white rounded shadow-border-light transition-shadow duration-150 focus-within:shadow-[0_0_0_1px_#0072f5_inset,0_0_0_3px_rgba(0,114,245,0.1)]"
    :class="{ 'bg-gray-50': disabled }"
  >
    <input
      :value="displayValue"
      type="text"
      inputmode="decimal"
      :disabled="disabled"
      class="flex-1 min-w-0 h-9 px-3 bg-transparent text-sm text-gray-900 outline-none disabled:text-gray-400 disabled:cursor-not-allowed"
      @input="onInput"
      @blur="commit"
      @keyup.enter="commit"
    />
    <div class="flex flex-col w-7 shrink-0 border-l-0 shadow-[-1px_0_0_0_rgba(0,0,0,0.08)]">
      <button
        type="button"
        tabindex="-1"
        class="flex-1 flex items-center justify-center text-gray-500 hover:text-gray-900 hover:bg-gray-50 rounded-tr transition-colors disabled:opacity-50 disabled:cursor-not-allowed"
        :disabled="disabled || !canIncrease"
        @click="stepBy(1)"
      >
        <ChevronUp :size="12" />
      </button>
      <button
        type="button"
        tabindex="-1"
        class="flex-1 flex items-center justify-center text-gray-500 hover:text-gray-900 hover:bg-gray-50 rounded-br shadow-[0_1px_0_0_rgba(0,0,0,0.08)] transition-colors disabled:opacity-50 disabled:cursor-not-allowed"
        :disabled="disabled || !canDecrease"
        @click="stepBy(-1)"
      >
        <ChevronDown :size="12" />
      </button>
    </div>
  </div>
</template>

<script setup>
import { ref, computed, watch } from 'vue'
import { ChevronUp, ChevronDown } from 'lucide-vue-next'

const model = defineModel({ type: Number, default: undefined })

const props = defineProps({
  min: { type: Number, default: -Infinity },
  max: { type: Number, default: Infinity },
  step: { type: Number, default: 1 },
  disabled: { type: Boolean, default: false }
})

const emit = defineEmits(['change'])

// 输入中的原始文本，失焦/回车时才收敛到合法数字
const raw = ref('')
const editing = ref(false)

const displayValue = computed(() => (editing.value ? raw.value : model.value ?? ''))

watch(model, () => {
  if (!editing.value) raw.value = ''
})

const canIncrease = computed(() => (model.value ?? 0) + props.step <= props.max)
const canDecrease = computed(() => (model.value ?? 0) - props.step >= props.min)

function clamp(value) {
  return Math.min(props.max, Math.max(props.min, value))
}

function onInput(event) {
  editing.value = true
  raw.value = event.target.value
}

function commit() {
  editing.value = false
  if (raw.value === '') {
    model.value = undefined
    emit('change', undefined)
    return
  }
  const num = Number(raw.value)
  if (Number.isNaN(num)) {
    raw.value = ''
    return
  }
  const next = clamp(num)
  model.value = next
  raw.value = ''
  emit('change', next)
}

function stepBy(direction) {
  if (props.disabled) return
  const base = typeof model.value === 'number' ? model.value : 0
  const next = clamp(base + direction * props.step)
  model.value = next
  emit('change', next)
}
</script>
