<template>
  <div class="account-selector vercel-select-wrapper">
    <el-select
      :model-value="modelValue"
      @update:model-value="handleUpdate"
      :placeholder="placeholder"
      :clearable="clearable"
      :disabled="disabled"
      style="width: 100%"
      @change="handleChange"
      popper-class="vercel-select-dropdown"
    >
      <el-option
        v-if="showDefaultOption"
        label="默认账号"
        value=""
        class="vercel-option"
      />
      <el-option
        v-for="account in accounts"
        :key="account.id || account.accountId"
        :label="getAccountLabel(account)"
        :value="String(account.id || account.accountId)"
        class="vercel-option"
      />
    </el-select>
  </div>
</template>

<script setup>
import { ref, computed, watch, onMounted } from 'vue'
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

<style scoped lang="scss">
.account-selector {
  width: 100%;
}

// Vercel Design System Select Styles
.vercel-select-wrapper {
  :deep(.el-select) {
    .el-input__wrapper {
      background-color: var(--pure-white);
      border: 1px solid var(--shadow-border);
      border-radius: 6px;
      box-shadow: none;
      transition: all 0.2s ease;
      
      &:hover {
        border-color: var(--gray-400);
      }
      
      &.is-focus {
        border-color: var(--link-blue);
        box-shadow: 0 0 0 3px rgba(0, 112, 243, 0.1);
      }
    }
    
    .el-input__inner {
      color: var(--gray-900);
      font-size: 14px;
      font-weight: 400;
      
      &::placeholder {
        color: var(--gray-500);
      }
    }
    
    .el-select__caret {
      color: var(--gray-500);
    }
  }
}
</style>

<style lang="scss">
// Global dropdown styles
.vercel-select-dropdown {
  background-color: var(--pure-white) !important;
  border: 1px solid var(--shadow-border) !important;
  border-radius: 8px !important;
  box-shadow: var(--shadow-card) !important;
  
  .el-select-dropdown__item {
    color: var(--gray-600);
    font-size: 14px;
    padding: 10px 16px;
    transition: all 0.15s ease;
    
    &:hover {
      background-color: var(--gray-50);
      color: var(--gray-900);
    }
    
    &.selected {
      color: var(--link-blue);
      font-weight: 500;
      background-color: rgba(0, 112, 243, 0.05);
    }
  }
}
</style>
