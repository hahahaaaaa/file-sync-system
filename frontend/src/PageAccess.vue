<script setup>
import { onMounted, ref } from 'vue'
import PageAccessForm from './components/common/PageAccessForm.vue'
import { pageStatus, verifyPage } from './api/pageAccess'

const props = defineProps({ start: { type: Function, required: true } })
const busy = ref(false)
const retry = ref(true)
const message = ref('')
const messages = {
  LOCKED: '',
  INVALID: '密码不正确，请重新输入。',
  THROTTLED: '尝试次数过多，请一分钟后再试。',
  UNCONFIGURED: '已开启网页验证，但未设置访问密码。请联系管理员。'
}

async function check(password, remember) {
  if (busy.value) return
  busy.value = true
  message.value = ''
  try {
    const { state } = password === undefined ? await pageStatus() : await verifyPage(password, remember)
    if (state === 'DISABLED' || state === 'OPEN') {
      await props.start()
      return
    }
    retry.value = !['LOCKED', 'INVALID', 'THROTTLED'].includes(state)
    message.value = messages[state] ?? '无法确认访问权限，请重试。'
  } catch {
    retry.value = true
    message.value = '页面加载失败，请检查网络和后端服务后重试。'
  } finally {
    busy.value = false
  }
}

onMounted(() => check())
</script>

<template>
  <PageAccessForm :busy="busy" :retry="retry" :message="message" @retry="check" @verify="check" />
</template>
