import { defineStore } from 'pinia'
import { ref } from 'vue'
import { cloudAccountsApi } from '@/api/cloudAccounts'
import { authApi } from '@/api/auth'

const TTL_MS = 5 * 60 * 1000 // 5分钟

export const useCloudAccountCacheStore = defineStore('cloudAccountCache', () => {
  // 对象存储账号
  const ossAccounts = ref([])
  const ossLastFetch = ref(0)

  // CLOUD115账号
  const cloud115Accounts = ref([])
  const cloud115LastFetch = ref(0)

  // 百度网盘账号
  const baiduAccounts = ref([])
  const baiduLastFetch = ref(0)

  // 云目录名称缓存（跨页面共享）
  // key: `${id_or_path}::${accountType}::${accountId}`
  const cloudDirNameMap = ref({})

  const isExpired = (lastFetch) => Date.now() - lastFetch > TTL_MS

  const fetchOssAccounts = async (force = false) => {
    if (!force && ossAccounts.value.length > 0 && !isExpired(ossLastFetch.value)) return
    try {
      const res = await cloudAccountsApi.list()
      if (res?.success) {
        ossAccounts.value = res.data || []
        ossLastFetch.value = Date.now()
      }
    } catch (e) {}
  }

  const fetchCloud115Accounts = async (force = false) => {
    if (!force && cloud115Accounts.value.length > 0 && !isExpired(cloud115LastFetch.value)) return
    try {
      const res = await authApi.getAccounts('CLOUD115')
      if (res?.success) {
        cloud115Accounts.value = res.data || []
        cloud115LastFetch.value = Date.now()
      }
    } catch (e) {}
  }

  const fetchBaiduAccounts = async (force = false) => {
    if (!force && baiduAccounts.value.length > 0 && !isExpired(baiduLastFetch.value)) return
    try {
      const res = await authApi.getAccounts('BAIDU_PAN')
      if (res?.success) {
        baiduAccounts.value = res.data || []
        baiduLastFetch.value = Date.now()
      }
    } catch (e) {}
  }

  /** 批量预加载，只请求过期或为空的 */
  const fetchAll = async (force = false) => {
    await Promise.all([
      fetchOssAccounts(force),
      fetchCloud115Accounts(force),
      fetchBaiduAccounts(force),
    ])
  }

  /** 设置目录名缓存 */
  const setDirName = (key, name) => {
    cloudDirNameMap.value[key] = name
  }

  /** 读取目录名缓存 */
  const getDirName = (key) => cloudDirNameMap.value[key]

  /** 强制刷新所有账号（用于账号增删后） */
  const invalidate = () => {
    ossLastFetch.value = 0
    cloud115LastFetch.value = 0
    baiduLastFetch.value = 0
  }

  return {
    ossAccounts,
    cloud115Accounts,
    baiduAccounts,
    cloudDirNameMap,
    fetchOssAccounts,
    fetchCloud115Accounts,
    fetchBaiduAccounts,
    fetchAll,
    setDirName,
    getDirName,
    invalidate,
  }
})
