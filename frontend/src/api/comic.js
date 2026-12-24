import request from './request'

/** UAA 漫画：发现 / 采集（登录态沿用 UAA 站点账户池，任务类型复用 CRAWL_LIST / CRAWL_DETAIL）。 */
const COMIC = '/comic'

export const comicApi = {
  catalog: (data) => request.post(`${COMIC}/catalog`, data, { timeout: 60000 }),
  discovery: (params) => request.get(`${COMIC}/discovery`, { params, timeout: 60000 }),
  /** 章节图片：按 object key 解析（对象存储 / 存量 base64），不回退 CDN。 */
  chapterImages: (articleId, chapterId) => request.get(`/novels/${articleId}/chapters/${chapterId}/images`, { timeout: 105000 })
}
