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
    path: '/novel-crawler',
    name: 'NovelCrawler',
    component: () => import('@/views/NovelCrawler.vue')
  },
  {
    path: '/novels/:id/read',
    name: 'NovelReader',
    component: () => import('@/views/NovelReader.vue')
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

const router = createRouter({
  history: createWebHashHistory(),
  routes
})

export default router
