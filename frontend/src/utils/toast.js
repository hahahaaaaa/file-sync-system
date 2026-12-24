import { reactive } from 'vue'

// Global toast state — rendered by GToast host component (mounted in App.vue)
export const toastState = reactive({ toasts: [] })

let seed = 0

function push(message, type = 'info', duration = 3000) {
  const id = ++seed
  toastState.toasts.push({ id, message: String(message), type })
  window.setTimeout(() => {
    const idx = toastState.toasts.findIndex((t) => t.id === id)
    if (idx !== -1) toastState.toasts.splice(idx, 1)
  }, duration)
}

// Drop-in replacement for ElMessage
export const toast = {
  success: (message, duration) => push(message, 'success', duration),
  error: (message, duration) => push(message, 'error', duration ?? 4000),
  warning: (message, duration) => push(message, 'warning', duration),
  info: (message, duration) => push(message, 'info', duration)
}

export default toast
