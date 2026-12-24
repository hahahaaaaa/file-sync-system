import { reactive } from 'vue'

// Global confirm state — rendered by GConfirm host component (mounted in App.vue)
export const confirmState = reactive({
  visible: false,
  title: '提示',
  message: '',
  type: 'warning',
  confirmText: '确定',
  cancelText: '取消',
  _resolve: null,
  _reject: null
})

// Drop-in replacement for ElMessageBox.confirm:
// resolves on confirm, rejects with 'cancel' on cancel/close
export function confirmDialog(message, title = '提示', options = {}) {
  return new Promise((resolve, reject) => {
    Object.assign(confirmState, {
      visible: true,
      title,
      message: String(message),
      type: options.type || 'warning',
      confirmText: options.confirmButtonText || '确定',
      cancelText: options.cancelButtonText || '取消',
      _resolve: resolve,
      _reject: reject
    })
  })
}

export function resolveConfirm() {
  confirmState.visible = false
  confirmState._resolve?.()
}

export function rejectConfirm() {
  confirmState.visible = false
  confirmState._reject?.('cancel')
}
