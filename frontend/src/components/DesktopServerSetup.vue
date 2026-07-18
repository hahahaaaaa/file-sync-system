<template>
  <div class="desktop-setup">
    <section class="setup-panel">
      <div class="brand-row">
        <div class="brand-icon">
          <LucideIcon name="Cloud" size="24" />
        </div>
        <div>
          <h1>连接服务器</h1>
          <span>云同步 Windows 客户端</span>
        </div>
      </div>

      <el-form label-position="top" class="setup-form" @submit.prevent>
        <el-form-item label="服务器地址" :error="errorMessage">
          <el-input
            v-model.trim="backendUrl"
            size="large"
            placeholder="http://<server-ip>:8080"
            :disabled="saving"
            @keyup.enter="save"
          />
        </el-form-item>
        <el-button type="primary" class="setup-submit" :loading="saving" @click="save">
          <LucideIcon name="Check" size="18" />
          保存并进入
        </el-button>
      </el-form>
    </section>
  </div>
</template>

<script setup>
import { onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import LucideIcon from '@/components/LucideIcon'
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
    ElMessage.success('服务器地址已保存')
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

<style lang="scss" scoped>
.desktop-setup {
  min-height: 100vh;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: var(--space-6);
  background: var(--gray-50);
}

.setup-panel {
  width: min(100%, 460px);
  padding: var(--space-8);
  background: var(--pure-white);
  border-radius: var(--radius-md);
  box-shadow: var(--shadow-card);
}

.brand-row {
  display: flex;
  align-items: center;
  gap: var(--space-4);
  margin-bottom: var(--space-7);

  .brand-icon {
    width: 44px;
    height: 44px;
    display: flex;
    align-items: center;
    justify-content: center;
    flex-shrink: 0;
    color: var(--pure-white);
    background: var(--gray-900);
    border-radius: var(--radius-md);
  }

  h1 {
    margin: 0 0 4px;
    font-size: 1.5rem;
    line-height: 1.2;
    font-weight: 650;
    color: var(--gray-900);
    letter-spacing: 0;
  }

  span {
    color: var(--gray-500);
    font-size: 0.875rem;
    font-weight: 500;
  }
}

.setup-form {
  :deep(.el-form-item__label) {
    font-weight: 600;
    color: var(--gray-900);
  }
}

.setup-submit {
  width: 100%;
  height: 42px;
  border-radius: var(--radius-sm);
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: var(--space-2);
}
</style>
