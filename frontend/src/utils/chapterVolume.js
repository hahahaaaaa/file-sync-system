/**
 * 章节分卷解析（前端只读计算，不改库）。
 *
 * 优先使用后端下发的真实卷字段（V43：`volumeNo` / `volumeTitle` / `volumeSourceId`，
 * 来自 UAA 目录的 type=2 卷节点）；没有该字段时退回下面的标题启发式。
 *
 * sis001 / 其他站点抓取时会把「卷名」并进该卷第一章的标题里，
 * 形如 `第一卷 风起 第一章 相遇`、`第二部：入京 第3章 xxx`、`上卷 第1章 ...`。
 * 目录/编辑目录需要按卷分组展示，所以这里统一一个解析口径：
 *   - 标题以卷标识开头 → 该章是新一卷的第一章；
 *   - 不匹配 → 归到上一卷（第一章之前没有卷时为无卷分组）。
 */
const VOLUME_PATTERN = /^[\s　]*((?:第\s*[0-9０-９零〇一二两兩三四五六七八九十百千]{1,4}\s*[卷部篇集])|(?:[上中下]卷)|(?:卷[0-9０-９零〇一二两兩三四五六七八九十百千]{1,4}))[\s　:：、.．\-—]{0,2}(.*)$/

/** 从章节标题里拆出卷名；不是卷首返回 null。 */
export function parseVolumeTitle(title) {
  const text = String(title || '').trim()
  if (!text) return null
  const match = text.match(VOLUME_PATTERN)
  if (!match) return null
  const label = match[1].replace(/\s+/g, '')
  let rest = String(match[2] || '').trim()
  // `第一卷 风起 第一章 相遇`：卷名后面紧跟章号时，卷标题只取章号之前的「风起」
  const chapterAt = rest.search(/第\s*[0-9０-９零〇一二两兩三四五六七八九十百千]{1,6}\s*[章节節回篇]/)
  if (chapterAt >= 0) {
    rest = rest.slice(0, chapterAt).trim()
  }
  // 只有卷名或「第二部完」这类收尾标记不算新卷，避免目录里冒出空卷
  if (/^(完|完结|完結|全|终章|終章|大结局|大結局)$/.test(rest)) return null
  // `第一卷` 后面必须还有内容或本身就是短标题，避免把正文句子误判为卷名
  if (!rest && text.length > label.length + 6) return null
  return { label, title: rest }
}

/**
 * 给章节列表标注「卷首」与所属卷。
 *
 * @param {Array<{id:number|string,title?:string}>} chapters 顺序已按展示顺序排好
 * @returns {{ volumeOf: Map<any,string>, volumeStart: Map<any,{label:string,title:string}> }}
 */
export function annotateVolumes(chapters = []) {
  const volumeOf = new Map()
  const volumeStart = new Map()
  let current = ''
  chapters.forEach((chapter) => {
    // 后端权威卷信息优先（V43）：有 volumeNo 就直接用，不再从标题猜。
    if (chapter?.volumeNo) {
      const label = chapter.volumeTitle || `第${chapter.volumeNo}卷`
      if (current !== label) {
        current = label
        volumeStart.set(chapter.id, { label, title: '' })
      }
      volumeOf.set(chapter.id, label)
      return
    }
    const parsed = parseVolumeTitle(chapter?.title)
    if (parsed) {
      current = parsed.label
      volumeStart.set(chapter.id, parsed)
    }
    if (current) volumeOf.set(chapter.id, current)
  })
  return { volumeOf, volumeStart }
}

/** 只合并相邻的同卷章节，保持后端阅读顺序。无分卷信息时按卷首标题解析。 */
export function groupChaptersByVolume(chapters = []) {
  const groups = []
  let current = null
  let previousVolume = null
  let volumeIndex = 0
  for (const chapter of chapters) {
    const title = String(chapter.volumeTitle || '').trim()
    const volumeId = chapter.volumeSourceId || chapter.volumeNo || title
    if (volumeId) {
      const identity = `${chapter.sourceSite || ''}:${volumeId}`
      if (identity !== previousVolume) {
        volumeIndex++
        current = {
          key: `volume:${identity}#${chapter.id}`,
          volume: title || `第${chapter.volumeNo || volumeIndex}卷`,
          volumeTitle: '',
          items: []
        }
        groups.push(current)
      }
      previousVolume = identity
    } else {
      const parsed = parseVolumeTitle(chapter.title)
      if (!current || previousVolume || (parsed && current.volume !== parsed.label)) {
        current = {
          key: `${parsed?.label || 'unassigned'}#${chapter.id}`,
          volume: parsed?.label || '',
          volumeTitle: parsed?.title || '',
          items: []
        }
        groups.push(current)
      }
      previousVolume = null
    }
    current.items.push(chapter)
  }
  return groups
}
