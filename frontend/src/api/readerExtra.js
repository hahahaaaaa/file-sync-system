import request from './request'

/**
 * reader 引擎收尾功能统一入口（G30/G31/G33/G34）。
 * 所有接口按 A8 仅内网使用、不做鉴权；后端统一返回 ApiResponse<T>。
 */
const SOURCES = '/reader/sources'
const RSS = '/reader/rss'
const BACKUP = '/reader/backup'
const DEBUG = '/reader/debug'

/** 浏览器端 baseURL 为 /api，桌面端为绝对地址；图片/音频/SSE 等原生请求必须拼完整前缀。 */
const apiBase = () => (request.defaults.baseURL || '/api').replace(/\/+$/, '')

/**
 * 后端对象存储直出地址（`/api/media/object?key=…`，见 MediaObjectResolver）。
 * 它指向的是我们自己的 MinIO/silo，不是源站：既不能按章节地址补全成 www.uaa.com/...，
 * 也不能再套一层 /reader/images 代理——否则会去源站找我们自己的 object key，必然 404/握手失败。
 */
const LOCAL_MEDIA_PREFIX = /^\/api\/media\//i

/** G31 图片代理：带 chapterId 时后端启用「章节内白名单」；相对 URL 用章节地址补全。 */
export const imageProxyUrl = (url, chapterId, baseUrl, siteCode) => {
  let target = url || ''
  // 已落对象存储的图片 / 内联 base64：同源直出，不代理、不补全
  if (LOCAL_MEDIA_PREFIX.test(target)) {
    return `${apiBase()}${target.replace(/^\/api/i, '')}`
  }
  if (/^data:/i.test(target)) {
    return target
  }
  if (baseUrl && !/^https?:\/\//i.test(target)) {
    try {
      target = new URL(target, baseUrl).toString()
    } catch (e) {
      // 补全失败时保持原值，由后端 SSRF 守卫给出明确错误
    }
  }
  const params = new URLSearchParams({ url: target })
  if (chapterId !== undefined && chapterId !== null) params.append('chapterId', String(chapterId))
  // 归属站点：pixiv 小说的封面/插图无论落在哪个图床，都按 pixiv 站点代理下载
  if (siteCode) params.append('siteCode', String(siteCode))
  return `${apiBase()}/reader/images?${params.toString()}`
}

export const readerSourcesApi = {
  list: (params) => request.get(SOURCES, { params }),
  stats: () => request.get(`${SOURCES}/stats`),
  groups: () => request.get(`${SOURCES}/groups`),
  setEnabled: (id, enabled) => request.put(`${SOURCES}/${id}/enabled`, null, { params: { enabled } }),
  /** 单条书源明细（含规则字段），供编辑弹窗回填。 */
  getSource: (id) => request.get(`${SOURCES}/${id}`),
  /** 编辑单条书源；bookSourceUrl 只读，null 字段保持原值。 */
  updateSource: (id, data) => request.put(`${SOURCES}/${id}`, data),
  importSources: (path) => request.post(`${SOURCES}/import`, null, { params: path ? { path } : {} }),
  /** 前端上传 JSON 文件；FormData 交给 axios 自动带 multipart boundary，不要手动设 Content-Type。 */
  importSourcesFile: (file) => {
    const form = new FormData()
    form.append('file', file)
    return request.post(`${SOURCES}/import/file`, form, { timeout: 120000 })
  },
  /** 服务端下载网络 JSON 再导入（SSRF 已在后端校验）。 */
  importSourcesUrl: (url) => request.post(`${SOURCES}/import/url`, null, { params: { url }, timeout: 120000 }),
  /** 静态规则校验 + 可选在线四阶段探测；ids 为空表示校验全部书源（不区分启用、无条数上限）。 */
  validate: (data) => request.post(`${SOURCES}/validate`, data, { timeout: 360000 }),
  /** 全量校验 SSE 地址：逐条 progress，结束 result；EventSource 需要完整 URL。 */
  validateStreamUrl: (params = {}) => {
    const query = new URLSearchParams({
      keyword: params.keyword || '测试',
      online: String(Boolean(params.online)),
      depth: params.depth || 'search'
    })
    return `${apiBase()}${SOURCES}/validate/stream?${query.toString()}`
  },
  deleteSources: (data) => request.post(`${SOURCES}/delete`, data),
  deleteGroups: (data) => request.post(`${SOURCES}/groups/delete`, data)
}

export const readerRssApi = {
  sources: () => request.get(`${RSS}/sources`),
  saveSource: (data) => request.post(`${RSS}/sources`, data),
  deleteSource: (id) => request.delete(`${RSS}/sources/${id}`),
  refresh: (id) => request.post(`${RSS}/sources/${id}/refresh`, null, { timeout: 120000 }),
  articles: (params) => request.get(`${RSS}/articles`, { params }),
  article: (id) => request.get(`${RSS}/articles/${id}`),
  fetchContent: (id) => request.post(`${RSS}/articles/${id}/content`, null, { timeout: 120000 })
}

export const readerBackupApi = {
  exportUrl: () => `${apiBase()}${BACKUP}/export`,
  /** 按文本恢复：未传 selection 时后端按全类合并（兼容旧行为）。 */
  restore: (payload, selection) => request.post(`${BACKUP}/restore`, { payload, selection }, { timeout: 120000 }),
  restoreFile: (file, selection) => {
    const form = new FormData()
    form.append('file', file)
    return request.post(`${BACKUP}/restore/file`, form, {
      headers: { 'Content-Type': 'multipart/form-data' },
      params: selection ? { selection: JSON.stringify(selection) } : {},
      timeout: 120000
    })
  },
  /** 所有已启用云账户统一下拉（115 / 百度 / OSS / COS / S3 / WebDAV），不含凭证。 */
  accounts: () => request.get(`${BACKUP}/accounts`),
  /** 远端备份包列表（分页，只列 .json）。 */
  remote: (params) => request.get(`${BACKUP}/remote`, { params }),
  upload: (data) => request.post(`${BACKUP}/export`, data, { timeout: 180000 }),
  /** 差异预览（只读）：accountRef + key，或直接传 payload。 */
  preview: (data) => request.post(`${BACKUP}/preview`, data, { timeout: 120000 }),
  /** 按两级粒度恢复远端包。 */
  restoreRemote: (data) => request.post(`${BACKUP}/restore/remote`, data, { timeout: 180000 }),
  /** 备份周期配置。 */
  schedule: () => request.get(`${BACKUP}/schedule`),
  saveSchedule: (data) => request.put(`${BACKUP}/schedule`, data),
  runs: (params) => request.get(`${BACKUP}/schedule/runs`, { params }),
  runNow: () => request.post(`${BACKUP}/schedule/run-now`, null, { timeout: 180000 })
}

export const readerDebugApi = {
  streamUrl: (sessionId) => `${apiBase()}${DEBUG}/stream?sessionId=${encodeURIComponent(sessionId)}`,
  run: (data) => request.post(`${DEBUG}/run`, data),
  stats: () => request.get(`${DEBUG}/stats`)
}

/** §4.2 换源弹层：候选书源与切换应用（浏览器端）。 */
const SWITCH = '/reader/source-switch'

export const readerSourceSwitchApi = {
  candidates: (params) => request.get(`${SWITCH}/candidates`, { params, timeout: 60000 }),
  apply: (data) => request.post(`${SWITCH}/apply`, data, { timeout: 120000 })
}

/** G15 在线阅读四阶段：书源小说搜索 / 详情 / 目录 / 正文（均需该书源 enabled=true）。 */
const ONLINE = '/reader/online'

export const readerOnlineApi = {
  search: (params) => request.get(`${ONLINE}/search`, { params, timeout: 120000 }),
  /** 按书源分组并发搜索：group 为空/all=全部启用源，支持逗号分隔多组；dedupe 按书名+作者去重。 */
  searchByGroup: (params) => request.get(`${ONLINE}/search-by-group`, { params, timeout: 330000 }),
  /** 分组并发搜索 SSE 地址：逐源 progress，结束 result；连接不可用时前端回退到普通接口。 */
  searchByGroupStreamUrl: (params = {}) => {
    const query = new URLSearchParams({
      keyword: params.keyword || '',
      page: String(params.page || 1),
      group: params.group || 'all',
      dedupe: String(Boolean(params.dedupe)),
      timeoutMs: String(params.timeoutMs || 120000)
    })
    return `${apiBase()}${ONLINE}/search-by-group/stream?${query.toString()}`
  },
  bookInfo: (params) => request.get(`${ONLINE}/book-info`, { params, timeout: 120000 }),
  chapterList: (params) => request.get(`${ONLINE}/chapter-list`, { params, timeout: 120000 }),
  chapterContent: (params) => request.get(`${ONLINE}/chapter-content`, { params, timeout: 120000 })
}

/** 在线书架：搜索结果加入书架即落库（建 article + 封面），之后由 NovelReader 打开。 */
const SHELF = '/reader/shelf'

export const readerShelfApi = {
  list: () => request.get(SHELF),
  /** 书架封面字节端点：加书架时封面已落库，<img src> 直接引用，不再走图片代理回源。 */
  coverUrl: (id) => `${apiBase()}${SHELF}/${id}/cover`,
  add: (data) => request.post(`${SHELF}/add`, data, { timeout: 180000 }),
  importToLibrary: (id) => request.post(`${SHELF}/${id}/import`, null, { timeout: 180000 }),
  remove: (data) => request.post(`${SHELF}/remove`, data)
}
