import { ref } from 'vue'
import { followApi } from '@/api/follow'
import { toast } from '@/utils/toast'

/**
 * 追更状态共享缓存。
 *
 * 详情抽屉与阅读页都要展示「追更 / 已追更」，共用同一份列表即可，
 * 避免两个入口各自重复请求 /follow/subscriptions。
 */
const items = ref([])
const loaded = ref(false)
const loadedAt = ref(0)
const loading = ref(false)
// articleId -> 是否请求中（用于按钮 loading，防止重复点击）
const pending = ref({})

const toId = (value) => {
  const id = Number(value)
  return Number.isFinite(id) && id > 0 ? id : null
}

const setPending = (articleId, value) => {
  const id = toId(articleId)
  if (id == null) return
  const next = { ...pending.value }
  if (value) next[id] = true
  else delete next[id]
  pending.value = next
}

export function useFollow () {
  const findItem = (articleId) => {
    const id = toId(articleId)
    if (id == null) return null
    return items.value.find(item => toId(item.articleId) === id) || null
  }

  const isFollowed = (articleId) => Boolean(findItem(articleId))
  const isPending = (articleId) => Boolean(pending.value[toId(articleId)])

  const refresh = async () => {
    if (loading.value) return
    loading.value = true
    try {
      const res = await followApi.list()
      if (res.success) {
        items.value = res.data || []
        loaded.value = true
        loadedAt.value = Date.now()
      }
    } catch (error) {
      // 追更状态拿不到不影响阅读，静默降级为「未追更」
    } finally {
      loading.value = false
    }
  }

  /** 缓存超过 maxAgeMs 才重新拉取，避免每个入口都打一次接口 */
  const ensureLoaded = async (maxAgeMs = 30000) => {
    if (loading.value) return
    if (loaded.value && Date.now() - loadedAt.value < maxAgeMs) return
    await refresh()
  }

  /** 返回切换后的追更状态；请求失败或重复点击返回 null */
  const toggle = async (articleId) => {
    const id = toId(articleId)
    if (id == null || pending.value[id]) return null
    const item = findItem(id)
    setPending(id, true)
    try {
      const res = item ? await followApi.unmark(item.id) : await followApi.mark(id)
      if (!res.success) {
        toast.error(res.message || (item ? '取消追更失败' : '加入追更失败'))
        return null
      }
      await refresh()
      toast.success(item ? '已取消追更' : '已加入追更，将定时检查更新')
      return !item
    } catch (error) {
      toast.error(error?.message || (item ? '取消追更失败' : '加入追更失败'))
      return null
    } finally {
      setPending(id, false)
    }
  }

  return { items, loaded, loading, findItem, isFollowed, isPending, refresh, ensureLoaded, toggle }
}
