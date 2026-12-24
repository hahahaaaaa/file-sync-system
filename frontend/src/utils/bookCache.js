import { novelsApi } from '@/api/crawler'
import { confirmDialog } from '@/utils/confirm'
import { toast } from '@/utils/toast'

// 未入库的搜索结果在用户确认后才创建目录。
export async function startBookCache({ title, articleId, prepare }) {
  const action = prepare ? '加入在线书架并缓存' : '缓存'
  try {
    await confirmDialog(
      `将《${title || '本书'}》${action}到服务端？只补齐当前目录中缺少的正文，离开页面后继续。`,
      '整本缓存', { confirmButtonText: '开始缓存' })
  } catch {
    return
  }
  const id = prepare ? await prepare() : articleId
  if (!id) throw new Error('未获取到小说目录')
  const res = await novelsApi.cacheBook(id)
  if (!res.success) throw new Error(res.message || '启动缓存失败')
  toast.success(`${res.data?.message || '已提交'}，可在阅读器目录查看进度`)
  return res.data
}
