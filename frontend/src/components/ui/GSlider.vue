<template>
  <div class="flex items-center gap-3 w-full max-md:h-11">
    <div
      ref="trackRef"
      class="g-slider-track relative flex-1 h-1 bg-gray-100 rounded-pill cursor-pointer"
      :class="{ 'opacity-50 cursor-not-allowed': disabled }"
      role="slider"
      :aria-valuemin="min"
      :aria-valuemax="max"
      :aria-valuenow="model ?? min"
      :tabindex="disabled ? -1 : 0"
      @pointerdown="onPointerDown"
      @keydown.left.prevent="stepBy(-1)"
      @keydown.down.prevent="stepBy(-1)"
      @keydown.right.prevent="stepBy(1)"
      @keydown.up.prevent="stepBy(1)"
    >
      <!-- 已选段 -->
      <div
        class="absolute left-0 top-0 h-full bg-link rounded-pill"
        :style="{ width: percentage + '%' }"
      />
      <!-- 滑块 -->
      <div
        class="absolute top-1/2 -translate-y-1/2 -translate-x-1/2 w-3.5 h-3.5 rounded-pill bg-white shadow-border"
        :style="{ left: percentage + '%' }"
      />
    </div>
    <span v-if="showValue" class="text-xs text-gray-500 font-mono w-8 text-right shrink-0">
      {{ model ?? min }}
    </span>
  </div>
</template>

<script setup>
import { ref, computed } from 'vue'

const model = defineModel({ type: Number, default: 0 })

const props = defineProps({
  min: { type: Number, default: 0 },
  max: { type: Number, default: 100 },
  step: { type: Number, default: 1 },
  disabled: { type: Boolean, default: false },
  showValue: { type: Boolean, default: false }
})

const emit = defineEmits(['change'])

const trackRef = ref(null)

const percentage = computed(() => {
  const value = typeof model.value === 'number' ? model.value : props.min
  if (props.max === props.min) return 0
  return ((value - props.min) / (props.max - props.min)) * 100
})

function clamp(value) {
  return Math.min(props.max, Math.max(props.min, value))
}

function valueFromEvent(event) {
  const rect = trackRef.value.getBoundingClientRect()
  const ratio = Math.min(1, Math.max(0, (event.clientX - rect.left) / rect.width))
  const raw = props.min + ratio * (props.max - props.min)
  return clamp(Math.round(raw / props.step) * props.step)
}

function onPointerDown(event) {
  if (props.disabled) return
  model.value = valueFromEvent(event)
  emit('change', model.value)

  const onMove = (e) => {
    model.value = valueFromEvent(e)
    emit('change', model.value)
  }
  const onUp = () => {
    window.removeEventListener('pointermove', onMove)
    window.removeEventListener('pointerup', onUp)
  }
  window.addEventListener('pointermove', onMove)
  window.addEventListener('pointerup', onUp)
}

function stepBy(direction) {
  if (props.disabled) return
  const base = typeof model.value === 'number' ? model.value : props.min
  model.value = clamp(base + direction * props.step)
  emit('change', model.value)
}
</script>

<style scoped>
/* 轨道视觉仍为 4px，仅把可点区域纵向外扩到 44px（做法②），桌面不受影响。 */
@media (max-width: 768px) {
  .g-slider-track::before {
    content: '';
    position: absolute;
    inset: -20px 0;
  }
}
</style>
