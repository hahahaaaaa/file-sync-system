<template>
  <div class="w-full">
    <GSelect
      :model-value="modelValue"
      :options="selectOptions"
      :placeholder="placeholder"
      :clearable="clearable"
      :disabled="disabled"
      @update:model-value="handleUpdate"
      @change="handleChange"
    />
  </div>
</template>

<script setup>
import { ref, computed, watch, onMounted } from 'vue'
import { GSelect } from '@/components/ui'
import { authApi } from '@/api/auth'
import { cloudAccountsApi } from '@/api/cloudAccounts'

const props = defineProps({
  modelValue: {
    type: [String, Number],
    default: null
  },
  accountType: {
    type: String,
    required: true,
    validator: (value) => ['CLOUD115', 'BAIDU_PAN', 'OBJECT_STORAGE'].includes(value)
  },
  placeholder: {
    type: String,
    default: '请选择账号'
  },
  clearable: {
    type: Boolean,
    default: true
  },
  disabled: {
    type: Boolean,
    default: false
  },
  showDefaultOption: {
    type: Boolean,
    default: true
  }
})

const emit = defineEmits(['update:modelValue', 'change', 'load'])

const accounts = ref([])
const loading = ref(false)

const showDefaultOption = computed(() => {
  return props.accountType !== 'OBJECT_STORAGE' && props.clearable
})

const getAccountLabel = (account) => {
  if (!account) return ''
  const name = account.name || account.accountName || account.accountId || (account.id != null ? String(account.id) : '')
  if (account.active) return `${name}（默认）`
  return name
}

// 供 GSelect 渲染的选项列表（含可选的“默认账号”项）
const selectOptions = computed(() => {
  const options = []
  if (showDefaultOption.value) {
    options.push({ label: '默认账号', value: '' })
  }
  for (const account of accounts.value) {
    options.push({
      label: getAccountLabel(account),
      value: String(account.id || account.accountId)
    })
  }
  return options
})

const fetchAccounts = async () => {
  loading.value = true
  try {
    let res
    if (props.accountType === 'OBJECT_STORAGE') {
      res = await cloudAccountsApi.list()
      if (res.success) {
        accounts.value = res.data || []
      }
    } else {
      res = await authApi.getAccounts(props.accountType)
      if (res.success) {
        accounts.value = res.data || []
      }
    }
    emit('load', accounts.value)
  } catch (error) {
    console.error('获取账号失败', error)
  } finally {
    loading.value = false
  }
}

const handleUpdate = (value) => {
  emit('update:modelValue', value)
}

const handleChange = (value) => {
  emit('change', value)
}

watch(() => props.accountType, () => {
  fetchAccounts()
}, { immediate: true })

onMounted(() => {
  fetchAccounts()
})

defineExpose({
  fetchAccounts,
  accounts
})
</script>
