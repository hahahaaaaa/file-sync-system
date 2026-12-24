<script setup>
import { ref } from 'vue'
import { Cloud, Eye, EyeOff } from 'lucide-vue-next'

defineProps({
  busy: Boolean,
  retry: Boolean,
  message: { type: String, default: '' }
})
const emit = defineEmits(['verify', 'retry'])
const password = ref('')
const remember = ref(false)
const visible = ref(false)
</script>

<template>
  <main class="h-dvh overflow-y-auto bg-gray-50">
    <div class="flex min-h-full items-center justify-center px-4 py-6">
      <section class="w-full max-w-[380px] rounded-lg bg-white p-6 shadow-[0_0_0_1px_rgba(0,0,0,.08),0_8px_28px_rgba(0,0,0,.03)] sm:p-8">
        <div class="flex items-center gap-2.5 text-lg font-semibold">
          <span class="grid h-9 w-9 place-items-center rounded-lg bg-gray-900 text-white"><Cloud :size="22" /></span>
          云同步
        </div>
        <h1 class="mt-7 text-2xl font-semibold tracking-tight">{{ retry ? '检查访问权限' : '请输入访问密码' }}</h1>
        <template v-if="retry">
          <p role="status" class="mt-2 text-sm text-gray-600">{{ busy ? '正在检查…' : message }}</p>
          <button v-if="!busy" class="action" @click="emit('retry')">重新检查</button>
        </template>
        <form v-else @submit.prevent="emit('verify', password, remember)">
          <p class="mb-5 mt-1 text-sm text-gray-600">验证后即可进入云同步。</p>
          <label for="page-password" class="text-sm font-medium">访问密码</label>
          <div class="mt-2 flex rounded-md shadow-[0_0_0_1px_rgba(0,0,0,.2)] focus-within:ring-2 focus-within:ring-gray-900">
            <input id="page-password" v-model="password" required autocomplete="current-password"
                   :type="visible ? 'text' : 'password'" placeholder="输入密码" aria-describedby="page-error"
                   class="min-w-0 flex-1 rounded-md px-3 text-base outline-none" />
            <button type="button" :aria-label="visible ? '隐藏密码' : '显示密码'"
                    class="grid h-11 w-11 place-items-center text-gray-600" @click="visible = !visible">
              <component :is="visible ? EyeOff : Eye" :size="19" />
            </button>
          </div>
          <p id="page-error" role="alert" class="mt-2 text-sm text-red-600">{{ message }}</p>
          <label class="flex min-h-11 cursor-pointer items-center gap-2 text-sm">
            <input v-model="remember" type="checkbox" class="h-4 w-4 accent-black" />
            此设备 30 天内不再询问
          </label>
          <button type="submit" class="action" :disabled="busy">{{ busy ? '正在验证…' : '进入云同步' }}</button>
        </form>
      </section>
    </div>
  </main>
</template>

<style scoped>
.action {
  @apply mt-3 min-h-11 w-full rounded-md bg-gray-900 text-sm font-medium text-white hover:bg-gray-800 disabled:opacity-60;
}
</style>
