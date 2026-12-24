import { nextTick } from 'vue'
import { createRouter, createWebHashHistory } from 'vue-router'

const routes = [
  {
    path: '/',
    redirect: '/dashboard'
  },
  {
    path: '/dashboard',
    name: 'Dashboard',
    component: () => import('@/views/Dashboard.vue')
  },
  {
    path: '/files',
    name: 'FileManager',
    component: () => import('@/views/FileManager.vue')
  },
  {
    path: '/sync',
    name: 'Sync',
    component: () => import('@/views/SyncTasks.vue')
  },
  {
    path: '/offline',
    name: 'OfflineDownload',
    component: () => import('@/views/OfflineDownload.vue')
  },
  {
    path: '/downloads',
    name: 'Downloads',
    component: () => import('@/views/Downloads.vue')
  },
  {
    path: '/duplicates',
    name: 'Duplicates',
    component: () => import('@/views/Duplicates.vue')
  },
  {
    path: '/history',
    name: 'History',
    component: () => import('@/views/History.vue')
  },
  {
    path: '/video-strm',
    name: 'VideoStrm',
    component: () => import('@/views/VideoStrm.vue')
  },
  {
    path: '/novel-library',
    name: 'NovelLibrary',
    component: () => import('@/views/NovelCrawler.vue'),
    props: { view: 'library' },
    meta: { listKey: 'library' }
  },
  {
    path: '/novel-crawler',
    name: 'NovelCrawler',
    component: () => import('@/views/NovelCrawler.vue'),
    props: { view: 'crawler' },
    meta: { listKey: 'crawler' }
  },
  {
    path: '/novels/:id/chapters',
    name: 'NovelChapterEditor',
    component: () => import('@/views/NovelChapterEditor.vue'),
    meta: { detailOf: 'library' }
  },
  {
    path: '/novels/:id/read',
    name: 'NovelReader',
    component: () => import('@/views/NovelReader.vue'),
    meta: { detailOf: 'library' }
  },
  {
    path: '/online-search',
    name: 'OnlineSearch',
    component: () => import('@/views/OnlineSearch.vue')
  },
  {
    path: '/reader-sources',
    name: 'ReaderSources',
    component: () => import('@/views/ReaderSources.vue')
  },
  {
    path: '/reader-debug',
    name: 'ReaderDebug',
    component: () => import('@/views/ReaderDebug.vue')
  },
  {
    path: '/rss-reader',
    name: 'RssReader',
    component: () => import('@/views/RssReader.vue')
  },
  {
    path: '/reader-backup',
    name: 'ReaderBackup',
    redirect: '/backup'
  },
  {
    path: '/backup',
    name: 'SystemBackup',
    component: () => import('@/views/SystemBackup.vue')
  },
  {
    // 追更管理已并入「小说采集」页签，旧地址重定向到对应页签
    path: '/follow-manage',
    redirect: { name: 'NovelCrawler', query: { tab: 'follow' } }
  },
  {
    path: '/emby-tools',
    name: 'EmbyTools',
    component: () => import('@/views/EmbyTools.vue')
  },
  {
    path: '/qbittorrent',
    name: 'QBittorrent',
    component: () => import('@/views/QBittorrent.vue')
  },
  {
    path: '/system-logs',
    name: 'SystemLogs',
    component: () => import('@/views/SystemLogs.vue')
  },
  {
    path: '/recycle-bin',
    name: 'RecycleBin',
    component: () => import('@/views/RecycleBin.vue')
  },
  {
    path: '/settings',
    name: 'Settings',
    component: () => import('@/views/Settings.vue')
  }
]

// 滚动容器是 App.vue 的 <main>，window/body 都 overflow:hidden，返回 {top:0} 无效。
// 列表页用 listKey 记位置；详情页用 detailOf 指回列表，返回时恢复（交互规范 §5.3）。
const listScrollMemory = new Map()

const router = createRouter({
  history: createWebHashHistory(),
  routes,
  scrollBehavior(to, from, savedPosition) {
    const main = typeof document !== 'undefined' ? document.querySelector('main') : null
    const backToList = !!to.meta?.listKey && from.meta?.detailOf === to.meta.listKey
    const restore = backToList || !!(savedPosition && from.meta?.detailOf === to.meta.listKey)

    nextTick(() => {
      if (!main) return
      if (restore) {
        main.scrollTop = savedPosition?.top ?? listScrollMemory.get(to.meta.listKey) ?? 0
      } else {
        main.scrollTop = 0 // 切菜单 / 进新页面从顶部
      }
    })
    return false // 交给我们手动滚 <main>，不要浏览器默认的 {top:0}
  }
})

router.beforeEach((to, from) => {
  if (to.path === '/novel-crawler' && to.query.tab === 'backup') return '/backup'
  if (from.meta?.listKey && typeof document !== 'undefined') {
    const main = document.querySelector('main')
    if (main) listScrollMemory.set(from.meta.listKey, main.scrollTop)
  }
})

export default router
