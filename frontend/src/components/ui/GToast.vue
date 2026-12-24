<template>
  <Teleport to="body">
    <div
      class="fixed top-4 left-1/2 -translate-x-1/2 z-[9999] flex flex-col items-center gap-2 pointer-events-none max-md:top-[calc(8px+env(safe-area-inset-top))] max-md:z-[60] max-md:max-w-[calc(100vw-32px)]"
    >
      <TransitionGroup name="g-toast">
        <div
          v-for="t in toastState.toasts"
          :key="t.id"
          class="flex items-center gap-2 bg-gray-900 text-white rounded-md px-4 py-2.5 text-sm shadow-elevated pointer-events-auto"
        >
          <span class="w-2 h-2 rounded-pill shrink-0" :class="dotClass(t.type)" />
          <span>{{ t.message }}</span>
        </div>
      </TransitionGroup>
    </div>
  </Teleport>
</template>

<script setup>
import { toastState } from '@/utils/toast'

function dotClass(type) {
  switch (type) {
    case 'success':
      return 'bg-success'
    case 'error':
      return 'bg-ship'
    case 'warning':
      return 'bg-warning'
    default:
      return 'bg-link'
  }
}
</script>

<style scoped>
.g-toast-enter-active,
.g-toast-leave-active {
  transition: opacity 0.25s ease, transform 0.25s ease;
}
.g-toast-enter-from {
  opacity: 0;
  transform: translateY(-8px);
}
.g-toast-leave-to {
  opacity: 0;
  transform: translateY(-4px);
}
</style>
