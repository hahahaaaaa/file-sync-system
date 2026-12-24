<template>
  <div v-if="desktopSetupLoading" class="h-screen flex items-center justify-center bg-gray-50 text-gray-500">
    <LucideIcon name="LoaderCircle" :size="22" class="animate-spin" />
  </div>
  <DesktopServerSetup
    v-else-if="needsDesktopServerSetup"
    @configured="handleDesktopConfigured"
  />
  <div v-else class="flex h-[100dvh] min-h-0 overflow-hidden">

    <!-- Desktop Sidebar -->
    <aside
      v-if="!isMobile"
      class="w-[280px] shrink-0 bg-white shadow-[-1px_0_0_0_rgba(0,0,0,0.08)_inset] overflow-hidden"
    >
      <div class="flex h-full flex-col py-5">
        <!-- Logo -->
        <div class="flex items-center gap-3 px-5 mb-6">
          <div class="w-10 h-10 bg-gray-900 rounded-md flex items-center justify-center text-white shrink-0">
            <LucideIcon name="Cloud" :size="24" />
          </div>
          <div class="min-w-0">
            <h3 class="text-lg font-semibold text-gray-900 leading-[1.2] tracking-[-0.5px]">云同步</h3>
            <span class="text-[11px] uppercase tracking-[1px] font-medium text-gray-500">Cloud Sync Pro</span>
          </div>
        </div>

        <!-- Menu -->
        <nav class="flex-1 overflow-y-auto px-3">
          <template v-for="group in menuGroups" :key="group.title">
            <div class="px-3 pt-3 pb-2 text-[11px] font-semibold uppercase tracking-[0.05em] text-gray-500">
              {{ group.title }}
            </div>
            <router-link
              v-for="item in group.items"
              :key="item.path"
              :to="item.path"
              class="group flex items-center h-10 px-3 mb-1 rounded text-[15px] tracking-[-0.2px] transition-colors"
              :class="activeMenu === item.path
                ? 'bg-[rgba(0,114,245,0.08)] text-link font-semibold'
                : 'text-gray-600 font-medium hover:bg-gray-50 hover:text-gray-900'"
            >
              <LucideIcon
                :name="item.icon"
                :size="18"
                class="mr-3 shrink-0 transition-colors"
                :class="activeMenu === item.path ? 'text-link' : 'text-gray-500 group-hover:text-link'"
              />
              <span>{{ item.label }}</span>
              <span
                v-if="item.badge === 'runningTasks' && runningTasks > 0"
                class="ml-auto min-w-[20px] h-5 px-1.5 rounded-full bg-link text-white text-[11px] font-semibold flex items-center justify-center"
              >
                {{ runningTasks }}
              </span>
            </router-link>
          </template>
        </nav>

        <!-- Auth Status Card -->
        <div class="px-4 mt-auto pt-4">
          <div class="flex items-center gap-3 rounded-md bg-white shadow-card px-4 py-3">
            <span
              class="w-2 h-2 rounded-full shrink-0 animate-pulse"
              :class="authStatus.authenticated
                ? 'bg-success shadow-[0_0_0_3px_rgba(34,197,94,0.15)]'
                : 'bg-danger shadow-[0_0_0_3px_rgba(255,91,79,0.15)]'"
            />
            <div class="flex-1 min-w-0">
              <span class="block text-[13px] font-semibold text-gray-900 tracking-[-0.2px]">
                {{ authStatus.authenticated ? '已授权' : '未授权' }}
              </span>
              <span v-if="authStatus.accountName" class="block text-xs font-medium text-gray-500 truncate">
                {{ authStatus.accountName }}
              </span>
            </div>
          </div>
        </div>
      </div>
    </aside>

    <!-- Mobile Drawer Menu -->
    <GDrawer v-if="isMobile" v-model="drawerVisible" direction="ltr" size="280px">
      <template #title>
        <span class="flex items-center gap-2">
          <span class="w-6 h-6 bg-gray-900 rounded flex items-center justify-center text-white shrink-0">
            <LucideIcon name="Cloud" :size="14" />
          </span>
          云同步
        </span>
      </template>
      <div class="flex h-full min-h-0 flex-col -m-5">
        <!-- Logo -->
        <div class="flex items-center gap-3 px-5 pt-5 mb-6">
          <div class="w-10 h-10 bg-gray-900 rounded-md flex items-center justify-center text-white shrink-0">
            <LucideIcon name="Cloud" :size="24" />
          </div>
          <div class="min-w-0">
            <h3 class="text-lg font-semibold text-gray-900 leading-[1.2] tracking-[-0.5px]">云同步</h3>
            <span class="text-[11px] uppercase tracking-[1px] font-medium text-gray-500">Cloud Sync Pro</span>
          </div>
        </div>

        <!-- Menu：抽屉里唯一的滚动容器，底部渐隐提示还有更多菜单 -->
        <div class="relative flex min-h-0 flex-1 flex-col">
          <nav ref="mobileNavRef" class="min-h-0 flex-1 overflow-y-auto overscroll-contain px-3 pb-1" @scroll.passive="rememberNavScroll">
            <template v-for="group in menuGroups" :key="group.title">
              <div class="px-3 pt-3 pb-2 text-[11px] font-semibold uppercase tracking-[0.05em] text-gray-500">
                {{ group.title }}
              </div>
              <router-link
                v-for="item in group.items"
                :key="item.path"
                :data-menu-path="item.path"
                :to="item.path"
                class="group flex items-center h-10 px-3 mb-1 rounded text-[15px] tracking-[-0.2px] transition-colors"
                :class="activeMenu === item.path
                  ? 'bg-[rgba(0,114,245,0.08)] text-link font-semibold'
                  : 'text-gray-600 font-medium hover:bg-gray-50 hover:text-gray-900'"
                @click="onMenuClick(item.path)"
              >
                <LucideIcon
                  :name="item.icon"
                  :size="18"
                  class="mr-3 shrink-0 transition-colors"
                  :class="activeMenu === item.path ? 'text-link' : 'text-gray-500 group-hover:text-link'"
                />
                <span>{{ item.label }}</span>
                <span
                  v-if="item.badge === 'runningTasks' && runningTasks > 0"
                  class="ml-auto min-w-[20px] h-5 px-1.5 rounded-full bg-link text-white text-[11px] font-semibold flex items-center justify-center"
                >
                  {{ runningTasks }}
                </span>
              </router-link>
            </template>
          </nav>
          <div
            class="pointer-events-none absolute inset-x-0 bottom-0 h-9 bg-gradient-to-t from-white via-white/80 to-transparent"
            aria-hidden="true"
          />
        </div>

        <!-- Auth Status Card -->
        <div class="px-4 mt-auto py-4">
          <div class="flex items-center gap-3 rounded-md bg-white shadow-card px-4 py-3">
            <span
              class="w-2 h-2 rounded-full shrink-0 animate-pulse"
              :class="authStatus.authenticated
                ? 'bg-success shadow-[0_0_0_3px_rgba(34,197,94,0.15)]'
                : 'bg-danger shadow-[0_0_0_3px_rgba(255,91,79,0.15)]'"
            />
            <div class="flex-1 min-w-0">
              <span class="block text-[13px] font-semibold text-gray-900 tracking-[-0.2px]">
                {{ authStatus.authenticated ? '已授权' : '未授权' }}
              </span>
              <span v-if="authStatus.accountName" class="block text-xs font-medium text-gray-500 truncate">
                {{ authStatus.accountName }}
              </span>
            </div>
          </div>
        </div>
      </div>
    </GDrawer>

    <!-- Main Column -->
    <div class="flex-1 flex min-h-0 flex-col min-w-0 overflow-hidden">
      <!-- Header -->
      <header class="sticky top-0 z-50 bg-white shadow-[0_1px_0_0_rgba(0,0,0,0.08)]">
        <div class="flex items-center justify-between h-16 px-5 max-md:h-14 max-md:px-4">
          <div class="flex flex-1 items-center gap-3 min-w-0">
            <button
              v-if="isMobile"
              type="button"
              class="w-11 h-11 flex items-center justify-center bg-white rounded shadow-border text-gray-900 hover:bg-gray-50 transition-colors shrink-0"
              aria-label="打开导航菜单"
              @click="drawerVisible = true"
            >
              <LucideIcon name="Menu" :size="20" />
            </button>

            <nav v-if="!isMobile" class="flex items-center gap-1.5 text-[15px]">
              <router-link to="/" class="flex items-center text-gray-500 hover:text-link transition-colors">
                <LucideIcon name="Home" :size="14" />
              </router-link>
              <span class="text-gray-400">/</span>
              <span class="text-gray-900 font-semibold">{{ currentPageTitle }}</span>
            </nav>
            <h4 v-else class="text-lg font-semibold text-gray-900 tracking-[-0.5px] truncate">
              {{ currentPageTitle }}
            </h4>
          </div>

          <div class="flex items-center gap-3">
            <TransferWidget v-if="route.path === '/files'" />
            <div class="relative">
              <button
                type="button"
                class="w-11 h-11 flex items-center justify-center bg-white rounded-full shadow-border text-gray-900 hover:bg-gray-50 hover:text-link transition-colors disabled:pointer-events-none"
                :disabled="isRefreshing"
                aria-label="刷新"
                @click="refreshData"
              >
                <LucideIcon name="RefreshCw" :size="18" :class="{ 'animate-spin': isRefreshing }" />
              </button>
              <span
                v-if="runningTasks > 0"
                class="absolute -top-1 -right-1 min-w-[18px] h-[18px] px-1 rounded-full bg-link text-white text-[11px] font-semibold flex items-center justify-center border-2 border-white pointer-events-none"
              >
                {{ runningTasks }}
              </span>
            </div>
          </div>
        </div>
      </header>

      <!-- Main Content -->
      <main class="flex-1 min-h-0 overflow-y-auto overscroll-contain bg-gray-50 p-6 max-md:p-4">
        <div class="max-w-content mx-auto w-full" :class="{ 'h-full': route.path === '/backup' }">
          <router-view v-slot="{ Component }">
            <transition name="page-fade" mode="out-in">
              <component :is="Component" />
            </transition>
          </router-view>
        </div>
      </main>
    </div>

    <!-- 全局反馈宿主 -->
    <GToast />
    <GConfirm />
  </div>
</template>

<script setup>
import { ref, computed, onMounted, onUnmounted, watch, nextTick } from 'vue'
import { useRoute } from 'vue-router'
import LucideIcon from '@/components/LucideIcon'
import { authApi } from '@/api/auth'
import TransferWidget from '@/components/TransferWidget.vue'
import DesktopServerSetup from '@/components/DesktopServerSetup.vue'
import { GDrawer, GToast, GConfirm } from '@/components/ui'
import {
  isDesktopBackendConfigured,
  isDesktopClient,
  loadDesktopConfig,
  heartbeatDesktopClient
} from '@/utils/desktopRuntime'
import { useIsMobile } from '@/composables/useIsMobile'
import { runPageRefresh } from '@/composables/usePageRefresh'

const route = useRoute()
const runningTasks = ref(0)
const authStatus = ref({ authenticated: false, accountId: null, accountName: null })
// 全站唯一移动端判定口径（≤768px），与视觉规范 §2.3 对齐
const isMobile = useIsMobile()
const drawerVisible = ref(false)
const isRefreshing = ref(false)
const desktopSetupLoading = ref(isDesktopClient())
const needsDesktopServerSetup = ref(false)
const mobileNavRef = ref(null)
const NAV_SCROLL_KEY = 'cloud.mobile-nav.scroll-top'
let heartbeatTimer = null

// 小说库 / 小说采集 / 在线搜索各有独立路由，直接按 path 高亮
const activeMenu = computed(() => route.path)

/**
 * 移动抽屉菜单点击。
 * 不同路由时**不能**在这里同步关闭抽屉：GDrawer 的 useBackGuard 会立刻
 * history.back()，与 router.push 抢历史，把刚发起的导航回滚掉（表现为点了菜单不跳转）。
 * 所以交给 router，路由变化后再关；同一路由只是关抽屉。
 */
function onMenuClick(path) {
  if (path === route.path) drawerVisible.value = false
}

watch(
  () => route.fullPath,
  () => {
    if (drawerVisible.value) drawerVisible.value = false
    // 路由变化后（下一帧）把新页面自己的刷新函数注册进来
    nextTick(repositionNavDrawer)
  }
)

/**
 * 移动端导航抽屉「记住上次看到的位置」：
 * 菜单比 844 高的手机屏要滚才能看到「系统设置」等末几项，每次打开都回到顶部很烦。
 * 关闭时记 scrollTop，下次打开写回；如果当前激活项不在可视区，则至少把它滚进视野。
 */
function readNavScroll() {
  try {
    const value = Number(sessionStorage.getItem(NAV_SCROLL_KEY))
    return Number.isFinite(value) && value > 0 ? value : 0
  } catch {
    return 0
  }
}

function rememberNavScroll() {
  const nav = mobileNavRef.value
  if (!nav) return
  try {
    sessionStorage.setItem(NAV_SCROLL_KEY, String(Math.round(nav.scrollTop)))
  } catch {
    // 隐私模式不可写，忽略
  }
}

function repositionNavDrawer() {
  const nav = mobileNavRef.value
  if (!nav) return
  nav.scrollTop = readNavScroll()
  const active = nav.querySelector(`[data-menu-path="${route.path}"]`)
  if (!active) return
  const navRect = nav.getBoundingClientRect()
  const itemRect = active.getBoundingClientRect()
  const visible = itemRect.top >= navRect.top && itemRect.bottom <= navRect.bottom
  if (!visible) {
    active.scrollIntoView({ block: 'center' })
    rememberNavScroll()
  }
}

watch(drawerVisible, (visible) => {
  if (!visible) {
    rememberNavScroll()
    return
  }
  nextTick(repositionNavDrawer)
})

// 菜单数据：桌面侧边栏与移动端抽屉共用
const menuGroups = [
  {
    title: '概览',
    items: [
      { path: '/dashboard', label: '仪表盘', icon: 'LayoutDashboard' },
      { path: '/files', label: '文件管理', icon: 'FolderOpen' },
      { path: '/recycle-bin', label: '回收站', icon: 'Trash2' }
    ]
  },
  {
    title: '传输中心',
    items: [
      { path: '/sync', label: '同步任务', icon: 'ArrowLeftRight', badge: 'runningTasks' },
      { path: '/offline', label: '云下载', icon: 'CloudDownload' },
      { path: '/qbittorrent', label: 'BT下载', icon: 'Download' }
    ]
  },
  {
    title: '媒体整理',
    items: [
      { path: '/video-strm', label: '视频STRM', icon: 'Film' },
      { path: '/emby-tools', label: 'Emby工具', icon: 'Wrench' },
      { path: '/duplicates', label: '文件排重', icon: 'Copy' }
    ]
  },
  {
    title: '阅读中心',
    items: [
      { path: '/novel-library', label: '小说库', icon: 'BookOpen' },
      { path: '/online-search', label: '在线搜索', icon: 'Search' },
      { path: '/novel-crawler', label: '小说采集', icon: 'ClipboardList' }
    ]
  },
  {
    title: '系统管理',
    items: [
      { path: '/history', label: '历史记录', icon: 'History' },
      { path: '/backup', label: '备份与恢复', icon: 'Database' },
      { path: '/system-logs', label: '系统日志', icon: 'FileText' },
      { path: '/settings', label: '系统设置', icon: 'Settings' }
    ]
  }
]

const currentPageTitle = computed(() => {
  const titles = {
    '/dashboard': '仪表盘',
    '/files': '文件管理',
    '/recycle-bin': '回收站',
    '/sync': '同步任务',
    '/video-strm': '视频STRM',
    '/novel-library': '小说库',
    '/novel-crawler': '小说采集',
    '/online-search': '在线搜索',
    '/reader-sources': '书源管理',
    '/reader-debug': '书源调试',
    '/rss-reader': 'RSS 阅读',
    '/backup': '备份与恢复',
    '/novels': '小说阅读',
    '/emby-tools': 'Emby工具',
    '/qbittorrent': 'BT下载',
    '/offline': '云下载',
    '/duplicates': '文件排重',
    '/history': '历史记录',
    '/system-logs': '系统日志',
    '/settings': '系统设置'
  }
  if (route.path.startsWith('/novels/') && route.path.endsWith('/read')) {
    return '小说阅读'
  }
  return titles[route.path] || '首页'
})

const refreshData = async () => {
  if (isRefreshing.value) return
  isRefreshing.value = true
  const startedAt = Date.now()
  try {
    // 先让当前页面重新拉自己的数据（各 view 通过 usePageRefresh 注册），再补一次授权状态。
    // 页面没注册处理器时退化为全局事件，交给仍用事件监听的页面处理。
    const handled = await runPageRefresh()
    if (!handled) window.dispatchEvent(new CustomEvent('app:refresh'))
    await checkAuthStatus()
  } finally {
    // 网络快时动画一闪而过会像「没反应」，至少让图标转 400ms
    const elapsed = Date.now() - startedAt
    setTimeout(() => {
      isRefreshing.value = false
    }, Math.max(0, 400 - elapsed))
  }
}

const checkAuthStatus = async () => {
  if (needsDesktopServerSetup.value) return
  if (isDesktopClient() && desktopSetupLoading.value && !isDesktopBackendConfigured()) return
  try {
    const res = await authApi.getStatus('CLOUD115')
    if (res.success) {
      authStatus.value = res.data
    }
  } catch (error) {
    console.error('检查授权状态失败', error)
  }
}

const startDesktopHeartbeat = () => {
  if (!isDesktopClient() || heartbeatTimer) return
  heartbeatDesktopClient()
  heartbeatTimer = window.setInterval(() => heartbeatDesktopClient(), 30000)
}

const initDesktopConfig = async () => {
  if (!isDesktopClient()) return
  try {
    const config = await loadDesktopConfig()
    needsDesktopServerSetup.value = !isDesktopBackendConfigured(config)
    if (!needsDesktopServerSetup.value) {
      startDesktopHeartbeat()
      await checkAuthStatus()
    }
  } catch (e) {
    needsDesktopServerSetup.value = true
  } finally {
    desktopSetupLoading.value = false
  }
}

const handleDesktopConfigured = async () => {
  needsDesktopServerSetup.value = false
  desktopSetupLoading.value = false
  startDesktopHeartbeat()
  await checkAuthStatus()
}

const handleAuthStatusChanged = () => {
  checkAuthStatus()
}

watch(
  () => route.path,
  () => {
    checkAuthStatus()
  }
)

onMounted(() => {
  window.addEventListener('auth-status-updated', handleAuthStatusChanged)
  window.addEventListener('focus', handleAuthStatusChanged)
  if (isDesktopClient()) {
    initDesktopConfig()
  } else {
    checkAuthStatus()
  }
})

onUnmounted(() => {
  window.removeEventListener('auth-status-updated', handleAuthStatusChanged)
  window.removeEventListener('focus', handleAuthStatusChanged)
  if (heartbeatTimer) {
    window.clearInterval(heartbeatTimer)
    heartbeatTimer = null
  }
})
</script>

<style scoped>
.page-fade-enter-active,
.page-fade-leave-active {
  transition: opacity 0.2s ease, transform 0.2s ease;
}

.page-fade-enter-from {
  opacity: 0;
  transform: translateY(10px);
}

.page-fade-leave-to {
  opacity: 0;
  transform: translateY(-10px);
}
</style>
