<template>
  <div class="min-h-screen flex items-center justify-center p-6 bg-gray-50">
    <section class="w-full max-w-[460px] p-8 bg-white rounded-md shadow-card">
      <div class="flex items-center gap-4 mb-7">
        <div class="w-11 h-11 flex items-center justify-center shrink-0 text-white bg-gray-900 rounded-md">
          <LucideIcon name="Cloud" :size="24" />
        </div>
        <div>
          <h1 class="m-0 mb-1 text-2xl leading-[1.2] font-semibold text-gray-900 tracking-heading">连接服务器</h1>
          <span class="text-gray-500 text-sm font-medium">云同步 Windows 客户端</span>
        </div>
      </div>

      <form class="space-y-4" @submit.prevent="save">
        <div>
          <label class="g-label">服务器地址</label>
          <GInput
            v-model.trim="backendUrl"
            placeholder="http://<server-ip>:8080"
            :disabled="saving"
            @keyup.enter="save"
          />
          <p v-if="errorMessage" class="mt-1.5 text-sm text-danger-text">{{ errorMessage }}</p>
        </div>
        <GButton type="primary" class="w-full !h-[42px] max-md:!h-11" :loading="saving" icon="Check" @click="save">
          保存并进入
        </GButton>
      </form>
    </section>
  </div>
</template>

<script setup>
import { onMounted, ref } from 'vue'
import { toast } from '@/utils/toast'
import LucideIcon from '@/components/LucideIcon'
import { GInput, GButton } from '@/components/ui'
import { loadDesktopConfig, saveDesktopConfig } from '@/utils/desktopRuntime'

const emit = defineEmits(['configured'])

const backendUrl = ref('')
const errorMessage = ref('')
const saving = ref(false)
const currentConfig = ref(null)

const normalizeBackendUrl = (value) => String(value || '').trim().replace(/\/+$/, '').replace(/\/api$/i, '')

const validateBackendUrl = (value) => {
  const normalized = normalizeBackendUrl(value)
  if (!normalized) {
    throw new Error('请输入服务器地址')
  }
  let parsed
  try {
    parsed = new URL(normalized)
  } catch (e) {
    throw new Error('服务器地址格式不正确')
  }
  if (!['http:', 'https:'].includes(parsed.protocol) || !parsed.host) {
    throw new Error('服务器地址必须以 http:// 或 https:// 开头')
  }
  return normalized
}

const save = async () => {
  try {
    errorMessage.value = ''
    const normalizedUrl = validateBackendUrl(backendUrl.value)
    saving.value = true
    const baseConfig = currentConfig.value || {}
    const saved = await saveDesktopConfig({
      ...baseConfig,
      backendUrl: normalizedUrl,
      backendConfigured: true
    })
    currentConfig.value = saved
    toast.success('服务器地址已保存')
    emit('configured', saved)
  } catch (e) {
    errorMessage.value = e?.message || '保存失败'
  } finally {
    saving.value = false
  }
}

onMounted(async () => {
  try {
    const config = await loadDesktopConfig()
    currentConfig.value = config
    backendUrl.value = config.backendConfigured ? config.backendUrl : ''
  } catch (e) {
    currentConfig.value = null
  }
})
</script>
