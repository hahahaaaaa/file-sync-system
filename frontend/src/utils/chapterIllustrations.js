export const supportsIllustrations = site => ['uaa', 'pixiv'].includes(site?.toLowerCase())

export function mapChapterIllustrations(chapter, paragraphs, images, bookSite, resolveUrl) {
  const site = (chapter.sourceSite || bookSite)?.toLowerCase()
  const illustrations = {}
  const slots = []
  if (supportsIllustrations(site) && chapter.contentType !== 'comic') {
    paragraphs.forEach((line, index) => {
      if (line === '[插图]' || line === '【插图】') slots.push(index)
    })
  }
  if (slots.length && images?.length === slots.length) {
    for (const image of images) {
      const index = slots[image?.order - 1]
      if (index != null && image?.url) {
        illustrations[index] = resolveUrl(image.url, chapter.id, chapter.sourceUrl, site)
      }
    }
  }
  return {
    illustrations,
    restoreIndex: site === 'uaa' && !images?.length ? slots[0] : undefined,
    inline: slots.length > 0
  }
}
