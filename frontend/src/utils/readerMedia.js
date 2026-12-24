/** G31：从章节 content_html 里提取图片 URL，交给 ReaderImageMode 与图片代理渲染。 */
const IMG_ATTRS = ['src', 'data-src', 'data-original', 'data-lazy-src', 'data-url', 'data-echo']
const IMAGE_LINE = /^https?:\/\/[^\s"'<>]+\.(jpg|jpeg|png|gif|webp|bmp|avif)(\?[^\s"'<>]*)?$/i
const HTML_TAG = /<[a-z][\s\S]*>/i
const ESCAPED_IMG = /&lt;(\/?img\b[^&]*?)&gt;/gi
const IMG_IN_TEXT = /(<\s*img[^>]*>)/gi
const IMG_SRC_IN_TAG = /<\s*img[^>]*\bsrc\s*=\s*['"]?([^'"\s>]+)['"]?[^>]*>/i
const BLOCK_TAGS = new Set(['p', 'div', 'h1', 'h2', 'h3', 'h4', 'h5', 'h6', 'li', 'blockquote', 'section', 'article'])
const DROP_TAGS = new Set(['script', 'style', 'iframe', 'object', 'embed', 'link', 'meta'])

/** 老数据把 <img> 转义成了文本，先还原再解析，保证存量章节也能出图。 */
const unescapeImgTags = (html) => String(html).replace(ESCAPED_IMG, '<$1>')

export const extractImageUrls = (html) => {
  if (!html || typeof html !== 'string') return []
  const trimmed = unescapeImgTags(html.trim())
  if (!trimmed) return []
  const result = []
  const seen = new Set()
  if (typeof DOMParser !== 'undefined' && HTML_TAG.test(trimmed)) {
    const doc = new DOMParser().parseFromString(trimmed, 'text/html')
    doc.querySelectorAll('img').forEach((img) => {
      for (const attr of IMG_ATTRS) {
        const value = img.getAttribute(attr)
        if (value && !value.startsWith('data:') && !seen.has(value)) {
          seen.add(value)
          result.push(value)
          break
        }
      }
    })
  }
  if (result.length === 0) {
    trimmed.split(/\r?\n/).forEach((line) => {
      const value = line.trim().replace(/^["']|["']$/g, '')
      if (IMAGE_LINE.test(value) && !seen.has(value)) {
        seen.add(value)
        result.push(value)
      }
    })
  }
  // 正文图片不限数量：采集端已全量下载，阅读器不截断，避免长图章节丢图。
  return result
}

/**
 * 把 content_html 清洗成可安全 v-html 渲染的富文本，图片按原位置显示。
 * 新抓取的章节内嵌 data: URL，存量章节的外链走后端图片代理，避免浏览器直连源站。
 * 没有图片时返回 null，阅读器继续用原段落模式（保留阅读进度锚点）。
 */
export const buildRichChapterHtml = (html, { chapterId, resolveUrl } = {}) => {
  if (!html || typeof html !== 'string' || typeof DOMParser === 'undefined' || typeof document === 'undefined') return null
  const doc = new DOMParser().parseFromString(unescapeImgTags(html), 'text/html')
  const container = document.createElement('div')
  let imageCount = 0
  let paraIndex = 0

  const addParagraph = () => {
    const p = document.createElement('p')
    p.className = 'reader-paragraph break-words'
    if (chapterId != null) p.setAttribute('data-chapter-id', String(chapterId))
    p.setAttribute('data-paragraph-index', String(paraIndex++))
    container.appendChild(p)
    return p
  }
  let current = addParagraph()

  const pushImage = (rawSrc) => {
    if (!rawSrc) return
    let src = rawSrc
    if (!/^data:image\//i.test(src)) {
      // 对象存储直出地址（/api/media/object?key=…，媒体迁移后会写进 content_html）也是合法 src，
      // 不能因为「不是 http(s)」就丢掉，否则迁移后的正文内嵌图会整段消失。
      const localMedia = /^\/api\/media\//i.test(src)
      if (!localMedia && !/^https?:\/\//i.test(src)) return
      src = typeof resolveUrl === 'function' ? resolveUrl(src) : src
    }
    if (!src) return
    const img = document.createElement('img')
    img.setAttribute('src', src)
    img.setAttribute('alt', '插图')
    img.setAttribute('loading', 'lazy')
    current.appendChild(img)
    imageCount++
  }

  const walk = (node) => {
    if (node.nodeType === 3) {
      const text = node.nodeValue || ''
      text.split(IMG_IN_TEXT).forEach((part) => {
        if (!part) return
        const match = IMG_SRC_IN_TAG.exec(part)
        if (match) {
          pushImage(match[1])
        } else {
          current.appendChild(document.createTextNode(part))
        }
      })
      return
    }
    if (node.nodeType !== 1) return
    const tag = node.tagName.toLowerCase()
    if (DROP_TAGS.has(tag)) return
    if (tag === 'img') {
      let src = ''
      for (const attr of IMG_ATTRS) {
        src = node.getAttribute(attr) || ''
        if (src) break
      }
      pushImage(src)
      return
    }
    if (tag === 'br') {
      current.appendChild(document.createElement('br'))
      return
    }
    if (BLOCK_TAGS.has(tag)) {
      current = addParagraph()
      node.childNodes.forEach(walk)
      current = addParagraph()
      return
    }
    node.childNodes.forEach(walk)
  }
  doc.body.childNodes.forEach(walk)
  return imageCount > 0 ? container.innerHTML : null
}

export const hasAudioChapter = (chapter) => Boolean(chapter && chapter.audioUrl)
export const hasImageChapter = (chapter) => Boolean(chapter && chapter.imageUrls && chapter.imageUrls.length)
