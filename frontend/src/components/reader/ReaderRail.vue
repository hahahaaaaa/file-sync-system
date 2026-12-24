<template>
  <!-- §4.1 左 / 右 rail：桌面 64px 竖排，手机隐藏并把功能交给底部四键 -->
  <aside
    class="reader-rail"
    :class="`reader-rail--${side}`"
    :style="{ top: `${top}px`, bottom: `${bottom}px` }"
    :aria-label="side === 'left' ? '阅读导航' : '阅读工具'"
  >
    <button
      v-for="item in items"
      :key="item.key"
      type="button"
      class="reader-rail-btn"
      :class="{ 'reader-rail-btn--active': item.active }"
      :title="item.label"
      :disabled="item.disabled"
      @click="emit('action', item.key)"
    >
      <LucideIcon :name="item.icon" :size="18" />
      <span>{{ item.label }}</span>
    </button>
  </aside>
</template>

<script setup>
import LucideIcon from '@/components/LucideIcon'

defineProps({
  side: { type: String, default: 'left' },
  items: { type: Array, default: () => [] },
  top: { type: Number, default: 52 },
  bottom: { type: Number, default: 48 }
})

const emit = defineEmits(['action'])
</script>

<style scoped>
.reader-rail {
  position: absolute;
  z-index: 20;
  display: none;
  width: 64px;
  flex-direction: column;
  align-items: center;
  gap: 4px;
  padding: 8px 0;
  background: var(--reader-panel-bg, #fff);
  /* 只画朝向正文的一侧竖线：整圈描边会在底部与 footer 的分隔线叠成双线，
     并让竖线端点压到「上一章 / 下一章」按钮的胶囊边框上。 */
  overflow-y: auto;
}

@media (min-width: 1024px) {
  .reader-rail {
    display: flex;
  }
}

.reader-rail--left {
  left: 0;
  box-shadow: inset -1px 0 0 0 var(--reader-divider, rgba(0, 0, 0, 0.08));
}

.reader-rail--right {
  right: 0;
  box-shadow: inset 1px 0 0 0 var(--reader-divider, rgba(0, 0, 0, 0.08));
}

.reader-rail-btn {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 2px;
  width: 56px;
  min-height: 48px;
  flex-shrink: 0;
  border-radius: 6px;
  color: var(--reader-muted, #6b7280);
  font-size: 10px;
  line-height: 1.2;
  transition: background-color 0.15s, color 0.15s;
}

.reader-rail-btn:hover:not(:disabled) {
  background: rgba(0, 0, 0, 0.04);
  color: var(--reader-text, #252525);
}

.reader-rail-btn--active {
  color: #0072f5;
}

.reader-rail-btn:disabled {
  opacity: 0.4;
  cursor: not-allowed;
}
</style>
