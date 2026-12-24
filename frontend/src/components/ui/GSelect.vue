<template>
  <div ref="rootRef" class="relative inline-block w-full">
    <!-- trigger -->
    <button
      ref="triggerRef"
      type="button"
      class="w-full inline-flex items-center justify-between gap-2 bg-white rounded shadow-border-light outline-none transition-shadow duration-150 text-left"
      :class="[
        sizeClass,
        open ? 'shadow-[0_0_0_1px_#0072f5_inset,0_0_0_3px_rgba(0,114,245,0.1)]' : '',
        disabled ? 'bg-gray-50 text-gray-400 cursor-not-allowed' : 'cursor-pointer'
      ]"
      :disabled="disabled"
      @click="toggle"
      @keydown.esc.prevent="close"
    >
      <span class="truncate" :class="hasValue ? 'text-gray-900' : 'text-gray-400'">
        {{ displayLabel || placeholder }}
      </span>
      <span class="flex items-center gap-1 shrink-0">
        <span
          v-if="clearable && hasValue && !disabled"
          class="flex items-center justify-center w-5 h-5 rounded-pill text-gray-400 hover:text-gray-600 hover:bg-gray-100 max-md:w-9 max-md:h-9"
          @click.stop="clear"
        >
          <X :size="13" />
        </span>
        <ChevronDown
          :size="14"
          class="text-gray-400 transition-transform duration-150"
          :class="{ 'rotate-180': open }"
        />
      </span>
    </button>

    <!-- dropdown panel (teleported to avoid clipping by overflow containers) -->
    <Teleport to="body">
      <Transition name="g-select">
        <div
          v-if="open"
          ref="panelRef"
          class="fixed z-[2000] max-h-60 max-w-[calc(100vw-32px)] overflow-auto bg-white rounded-md shadow-elevated p-1"
          :style="panelStyle"
        >
        <slot>
          <div
            v-for="opt in options"
            :key="opt.key ?? `${typeof opt.value}:${String(opt.value)}`"
            class="flex items-center justify-between gap-2 px-3 py-1.5 text-sm rounded cursor-pointer transition-colors max-md:min-h-[44px] max-md:py-2.5"
            :class="isSelected(opt.value) ? 'text-link font-medium' : 'text-gray-600 hover:bg-gray-50'"
            @click="select(opt)"
          >
            <span v-if="opt.subLabel" class="min-w-0 break-all">
              <span class="block">{{ opt.label }}</span>
              <span class="block text-xs text-gray-500">{{ opt.subLabel }}</span>
            </span>
            <span v-else class="truncate">{{ opt.label }}</span>
            <Check v-if="isSelected(opt.value)" :size="14" class="shrink-0" />
          </div>
          <div v-if="!options.length" class="px-3 py-2 text-sm text-gray-400">暂无选项</div>
        </slot>
      </div>
    </Transition>
  </Teleport>
  </div>
</template>

<script setup>
import { ref, computed, onMounted, onBeforeUnmount } from 'vue'
import { ChevronDown, Check, X } from 'lucide-vue-next'

const model = defineModel({ type: [String, Number, Array, Boolean, Object], default: undefined })

const props = defineProps({
  // [{ label, value }]
  options: { type: Array, default: () => [] },
  placeholder: { type: String, default: '请选择' },
  disabled: { type: Boolean, default: false },
  clearable: { type: Boolean, default: false },
  multiple: { type: Boolean, default: false },
  // default | small
  size: { type: String, default: 'default' }
})

const emit = defineEmits(['change', 'visible-change'])

const rootRef = ref(null)
const triggerRef = ref(null)
const panelRef = ref(null)
const open = ref(false)
const panelPos = ref({ top: 0, left: 0, width: 0 })

const panelStyle = computed(() => ({
  top: panelPos.value.above ? 'auto' : `${panelPos.value.top}px`,
  bottom: panelPos.value.above ? `${panelPos.value.bottom}px` : 'auto',
  maxHeight: `min(15rem, ${panelPos.value.available}px)`,
  left: `${panelPos.value.left}px`,
  width: `${panelPos.value.width}px`,
  minWidth: `${panelPos.value.width}px`
}))

const sizeClass = computed(() =>
  props.size === 'small' ? 'h-8 max-md:h-11 px-3 text-[13px]' : 'h-9 max-md:h-11 px-3 text-sm'
)

const hasValue = computed(() => {
  if (props.multiple) return Array.isArray(model.value) && model.value.length > 0
  return model.value !== undefined && model.value !== null && model.value !== ''
})

const displayLabel = computed(() => {
  if (!hasValue.value) return ''
  if (props.multiple) {
    return model.value
      .map((v) => props.options.find((o) => o.value === v)?.label ?? v)
      .join('、')
  }
  return props.options.find((o) => o.value === model.value)?.label ?? String(model.value)
})

function isSelected(value) {
  if (props.multiple) return Array.isArray(model.value) && model.value.includes(value)
  return model.value === value
}

function updatePosition() {
  const rect = triggerRef.value?.getBoundingClientRect()
  if (!rect) return
  // 窄屏把下拉面板钳进视口，避免右侧被裁或超出屏幕
  const viewport = window.innerWidth || document.documentElement.clientWidth
  const width = Math.min(rect.width, viewport - 32)
  const left = Math.min(Math.max(8, rect.left), Math.max(8, viewport - width - 8))
  const below = window.innerHeight - rect.bottom - 12
  const above = rect.top - 12
  const openAbove = below < 240 && above > below
  panelPos.value = {
    top: rect.bottom + 4, bottom: window.innerHeight - rect.top + 4, left, width,
    above: openAbove, available: Math.max(0, openAbove ? above : below)
  }
}

function toggle() {
  if (props.disabled) return
  if (!open.value) updatePosition()
  open.value = !open.value
  emit('visible-change', open.value)
}

function close() {
  if (!open.value) return
  open.value = false
  emit('visible-change', false)
}

function select(opt) {
  if (props.multiple) {
    const current = Array.isArray(model.value) ? [...model.value] : []
    const idx = current.indexOf(opt.value)
    if (idx === -1) current.push(opt.value)
    else current.splice(idx, 1)
    model.value = current
    emit('change', current)
  } else {
    model.value = opt.value
    emit('change', opt.value)
    close()
  }
}

function clear() {
  model.value = props.multiple ? [] : undefined
  emit('change', model.value)
}

function onClickOutside(event) {
  // 面板 teleport 到 body，点在面板内部不算「点在外面」
  if (panelRef.value?.contains(event.target)) return
  if (rootRef.value?.contains(event.target)) return
  close()
}

function onScroll(event) {
  if (!open.value) return
  // 滚动下拉面板本身时保持展开；外层滚动时重新贴合触发器。
  if (panelRef.value?.contains(event.target)) return
  updatePosition()

  const rect = triggerRef.value?.getBoundingClientRect()
  if (!rect || rect.bottom <= 0 || rect.top >= window.innerHeight) {
    close()
  }
}

function onResize() {
  if (open.value) updatePosition()
}

onMounted(() => {
  document.addEventListener('mousedown', onClickOutside)
  window.addEventListener('resize', onResize)
  window.addEventListener('scroll', onScroll, true)
})
onBeforeUnmount(() => {
  document.removeEventListener('mousedown', onClickOutside)
  window.removeEventListener('resize', onResize)
  window.removeEventListener('scroll', onScroll, true)
})

// 使用自定义 slot 面板时（例如面板内置搜索框），调用方可主动收起下拉
defineExpose({ close, open: () => toggle() })
</script>

<style scoped>
.g-select-enter-active,
.g-select-leave-active {
  transition: opacity 0.15s ease, transform 0.15s ease;
}
.g-select-enter-from,
.g-select-leave-to {
  opacity: 0;
  transform: translateY(-4px);
}
</style>
