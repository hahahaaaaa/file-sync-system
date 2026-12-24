import request from './request'

const duplicates = '/novels/duplicates'
const options = { timeout: 180000 }

export const novelToolsApi = {
  chapterCandidates: afterId => request.get('/novels/chapters/cross-site-candidates', { params: { afterId, limit: 20 } }),
  crossSiteChapters: (id, pairs) => request.post('/novels/' + id + '/chapters/dedupe', pairs ? { pairs } : null,
    { ...options, params: { crossSiteOnly: true, dryRun: !pairs, hardDelete: true } }),
  scan: () => request.get(duplicates, options),
  compare: params => request.get(duplicates + '/compare', { ...options, params }),
  excerpt: (articleId, chapterId) => request.get(duplicates + '/excerpt', { params: { articleId, chapterId } }),
  ignored: () => request.get(duplicates + '/ignored'),
  ignore: (bookKey, ignored) => request.post(duplicates + '/ignore', { bookKey, ignored, reason: '同名不同书' }),
  verify: () => request.get(duplicates + '/verify', options),
  issues: (type, page) => request.get(duplicates + '/issues', { ...options, params: { type, page } }),
  merge: (bookKeys, previewIds) => request.post(duplicates + '/batch',
    { bookKeys, limit: bookKeys.length, dryRun: !previewIds, previewIds },
    { ...options, params: { confirm: Boolean(previewIds) } }),
  preview: id => request.post('/novels/' + id + '/reassemble/preview', null, options),
  reassemble: (id, previewId) => request.post('/novels/' + id + '/reassemble', null,
    { ...options, params: { previewId } }),
  reorder: (type, rows) => request.post('/crawler/rules/' + type + '/reorder',
    rows.map(({ id }, order) => ({ id, order })))
}
