<template>
  <!-- 返回守卫 / 焦点陷阱 / 滚动锁由内部 GDialog 统一注册；GConfirm 不再重复入栈，
       否则一次 popstate 会连关两层。z-[120] 保证盖在 z-[100] 的 sheet / 抽屉之上。 -->
  <GDialog v-model="visible" :title="confirmState.title" width="420px" z-index-class="z-[120]">
    <p class="text-sm text-gray-600 whitespace-pre-wrap">{{ confirmState.message }}</p>
    <template #footer>
      <GButton @click="onCancel">{{ confirmState.cancelText }}</GButton>
      <GButton :type="confirmState.type === 'warning' ? 'danger' : 'primary'" @click="onConfirm">
        {{ confirmState.confirmText }}
      </GButton>
    </template>
  </GDialog>
</template>

<script setup>
import { computed } from 'vue'
import GDialog from './GDialog.vue'
import GButton from './GButton.vue'
import { confirmState, resolveConfirm, rejectConfirm } from '@/utils/confirm'

// 通过 X / Esc / 遮罩关闭时走 reject
const visible = computed({
  get: () => confirmState.visible,
  set: (value) => {
    if (!value && confirmState.visible) rejectConfirm()
  }
})

function onConfirm() {
  resolveConfirm()
}

function onCancel() {
  rejectConfirm()
}
</script>
