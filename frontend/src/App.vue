<template>
  <div v-if="desktopSetupLoading" class="desktop-boot-loading">
    <LucideIcon name="LoaderCircle" size="22" class="boot-spinner" />
  </div>
  <DesktopServerSetup
    v-else-if="needsDesktopServerSetup"
    @configured="handleDesktopConfigured"
  />
  <div v-else class="app-container">
    <el-container>
      <!-- Mobile Drawer Menu -->
      <el-drawer
        v-if="isMobile"
        v-model="drawerVisible"
        direction="ltr"
        size="280px"
        :with-header="false"
        class="vercel-drawer"
      >
        <div class="sidebar-content">
          <div class="logo-section">
            <div class="logo-icon">
              <LucideIcon name="Cloud" size="24" />
            </div>
            <div class="logo-text">
              <h3>云同步</h3>
              <span>Cloud Sync Pro</span>
            </div>
          </div>
          
          <el-menu
            :default-active="activeMenu"
            router
            class="vercel-menu"
            @select="drawerVisible = false"
          >
            <div class="menu-group-title">概览</div>
            <el-menu-item index="/dashboard" class="vercel-menu-item">
              <LucideIcon name="LayoutDashboard" size="18" class="menu-icon" />
              <span>仪表盘</span>
            </el-menu-item>
            
            <el-menu-item index="/files" class="vercel-menu-item">
              <LucideIcon name="FolderOpen" size="18" class="menu-icon" />
              <span>文件管理</span>
            </el-menu-item>

            <el-menu-item index="/recycle-bin" class="vercel-menu-item">
              <LucideIcon name="Trash2" size="18" class="menu-icon" />
              <span>回收站</span>
            </el-menu-item>

            <div class="menu-group-title">传输中心</div>

            <el-menu-item index="/sync" class="vercel-menu-item">
              <LucideIcon name="ArrowLeftRight" size="18" class="menu-icon" />
              <span>同步任务</span>
              <el-badge v-if="runningTasks > 0" :value="runningTasks" class="task-badge" />
            </el-menu-item>

            <el-menu-item index="/offline" class="vercel-menu-item">
              <LucideIcon name="CloudDownload" size="18" class="menu-icon" />
              <span>云下载</span>
            </el-menu-item>

            <el-menu-item index="/qbittorrent" class="vercel-menu-item">
              <LucideIcon name="Download" size="18" class="menu-icon" />
              <span>BT下载</span>
            </el-menu-item>

            <div class="menu-group-title">媒体整理</div>

            <el-menu-item index="/video-strm" class="vercel-menu-item">
              <LucideIcon name="Film" size="18" class="menu-icon" />
              <span>视频STRM</span>
            </el-menu-item>

            <el-menu-item index="/novel-crawler" class="vercel-menu-item">
              <LucideIcon name="BookOpen" size="18" class="menu-icon" />
              <span>小说采集</span>
            </el-menu-item>

            <el-menu-item index="/emby-tools" class="vercel-menu-item">
              <LucideIcon name="Wrench" size="18" class="menu-icon" />
              <span>Emby工具</span>
            </el-menu-item>

            <el-menu-item index="/duplicates" class="vercel-menu-item">
              <LucideIcon name="Copy" size="18" class="menu-icon" />
              <span>文件排重</span>
            </el-menu-item>

            <div class="menu-group-title">系统管理</div>

            <el-menu-item index="/history" class="vercel-menu-item">
              <LucideIcon name="History" size="18" class="menu-icon" />
              <span>历史记录</span>
            </el-menu-item>

            <el-menu-item index="/system-logs" class="vercel-menu-item">
              <LucideIcon name="FileText" size="18" class="menu-icon" />
              <span>系统日志</span>
            </el-menu-item>

            <el-menu-item index="/settings" class="vercel-menu-item">
              <LucideIcon name="Settings" size="18" class="menu-icon" />
              <span>系统设置</span>
            </el-menu-item>
          </el-menu>

          <div class="sidebar-footer">
            <div class="status-card" :class="{ authenticated: authStatus.authenticated }">
              <div class="status-indicator"></div>
              <div class="status-text">
                <span class="status-label">{{ authStatus.authenticated ? '已授权' : '未授权' }}</span>
                <span v-if="authStatus.accountName" class="status-account">{{ authStatus.accountName }}</span>
              </div>
            </div>
          </div>
        </div>
      </el-drawer>

      <!-- Desktop Sidebar -->
      <el-aside v-if="!isMobile" width="280px" class="vercel-sidebar">
        <div class="sidebar-content">
          <div class="logo-section">
            <div class="logo-icon">
              <LucideIcon name="Cloud" size="24" />
            </div>
            <div class="logo-text">
              <h3>云同步</h3>
              <span>Cloud Sync Pro</span>
            </div>
          </div>

          <el-menu
            :default-active="activeMenu"
            router
            class="vercel-menu"
          >
            <div class="menu-group-title">概览</div>
            <el-menu-item index="/dashboard" class="vercel-menu-item">
              <LucideIcon name="LayoutDashboard" size="18" class="menu-icon" />
              <span>仪表盘</span>
            </el-menu-item>

            <el-menu-item index="/files" class="vercel-menu-item">
              <LucideIcon name="FolderOpen" size="18" class="menu-icon" />
              <span>文件管理</span>
            </el-menu-item>

            <el-menu-item index="/recycle-bin" class="vercel-menu-item">
              <LucideIcon name="Trash2" size="18" class="menu-icon" />
              <span>回收站</span>
            </el-menu-item>

            <div class="menu-group-title">传输中心</div>

            <el-menu-item index="/sync" class="vercel-menu-item">
              <LucideIcon name="ArrowLeftRight" size="18" class="menu-icon" />
              <span>同步任务</span>
              <el-badge v-if="runningTasks > 0" :value="runningTasks" class="task-badge" />
            </el-menu-item>

            <el-menu-item index="/offline" class="vercel-menu-item">
              <LucideIcon name="CloudDownload" size="18" class="menu-icon" />
              <span>云下载</span>
            </el-menu-item>

            <el-menu-item index="/qbittorrent" class="vercel-menu-item">
              <LucideIcon name="Download" size="18" class="menu-icon" />
              <span>BT下载</span>
            </el-menu-item>
            
            <div class="menu-group-title">媒体整理</div>

            <el-menu-item index="/video-strm" class="vercel-menu-item">
              <LucideIcon name="Film" size="18" class="menu-icon" />
              <span>视频STRM</span>
            </el-menu-item>

            <el-menu-item index="/novel-crawler" class="vercel-menu-item">
              <LucideIcon name="BookOpen" size="18" class="menu-icon" />
              <span>小说采集</span>
            </el-menu-item>

            <el-menu-item index="/emby-tools" class="vercel-menu-item">
              <LucideIcon name="Wrench" size="18" class="menu-icon" />
              <span>Emby工具</span>
            </el-menu-item>
            
            <el-menu-item index="/duplicates" class="vercel-menu-item">
              <LucideIcon name="Copy" size="18" class="menu-icon" />
              <span>文件排重</span>
            </el-menu-item>

            <div class="menu-group-title">系统管理</div>

            <el-menu-item index="/history" class="vercel-menu-item">
              <LucideIcon name="History" size="18" class="menu-icon" />
              <span>历史记录</span>
            </el-menu-item>

            <el-menu-item index="/system-logs" class="vercel-menu-item">
              <LucideIcon name="FileText" size="18" class="menu-icon" />
              <span>系统日志</span>
            </el-menu-item>
            
            <el-menu-item index="/settings" class="vercel-menu-item">
              <LucideIcon name="Settings" size="18" class="menu-icon" />
              <span>系统设置</span>
            </el-menu-item>
          </el-menu>
          
          <div class="sidebar-footer">
            <div class="status-card" :class="{ authenticated: authStatus.authenticated }">
              <div class="status-indicator"></div>
              <div class="status-text">
                <span class="status-label">{{ authStatus.authenticated ? '已授权' : '未授权' }}</span>
                <span v-if="authStatus.accountName" class="status-account">{{ authStatus.accountName }}</span>
              </div>
            </div>
          </div>
        </div>
      </el-aside>
      
      <el-container class="main-container">
        <el-header class="vercel-header" height="auto">
          <div class="header-content">
            <div class="header-left">
              <button 
                v-if="isMobile" 
                @click="drawerVisible = true" 
                class="menu-toggle-btn"
              >
                <LucideIcon name="Menu" size="20" />
              </button>
              
              <div class="breadcrumb-section" v-if="!isMobile">
                <el-breadcrumb separator="/">
                  <el-breadcrumb-item :to="{ path: '/' }">
                    <LucideIcon name="Home" size="14" />
                  </el-breadcrumb-item>
                  <el-breadcrumb-item class="current-page">{{ currentPageTitle }}</el-breadcrumb-item>
                </el-breadcrumb>
              </div>
              
              <div v-else class="mobile-title">
                <h4>{{ currentPageTitle }}</h4>
              </div>
            </div>
            
            <div class="header-right">
              <TransferWidget v-if="route.path === '/files'" />
              <el-badge :value="runningTasks" :hidden="runningTasks === 0" class="refresh-badge">
                <button 
                  class="header-action-btn"
                  :class="{ 'is-loading': isRefreshing }"
                  @click="refreshData"
                >
                  <LucideIcon name="RefreshCw" size="18" :class="{ 'rotate': isRefreshing }" />
                </button>
              </el-badge>
            </div>
          </div>
        </el-header>
        
        <el-main class="vercel-main">
          <router-view v-slot="{ Component }">
            <transition name="page-fade" mode="out-in">
              <component :is="Component" />
            </transition>
          </router-view>
        </el-main>
      </el-container>
    </el-container>
  </div>
</template>

<script setup>
import { ref, computed, onMounted, onUnmounted, watch } from 'vue'
import { useRoute } from 'vue-router'
import LucideIcon from '@/components/LucideIcon'
import { authApi } from '@/api/auth'
import TransferWidget from '@/components/TransferWidget.vue'
import DesktopServerSetup from '@/components/DesktopServerSetup.vue'
import {
  isDesktopBackendConfigured,
  isDesktopClient,
  loadDesktopConfig,
  heartbeatDesktopClient
} from '@/utils/desktopRuntime'

const route = useRoute()
const runningTasks = ref(0)
const authStatus = ref({ authenticated: false, accountId: null, accountName: null })
const isMobile = ref(false)
const drawerVisible = ref(false)
const isRefreshing = ref(false)
const desktopSetupLoading = ref(isDesktopClient())
const needsDesktopServerSetup = ref(false)
let heartbeatTimer = null

const activeMenu = computed(() => route.path)

const currentPageTitle = computed(() => {
  const titles = {
    '/dashboard': '仪表盘',
    '/files': '文件管理',
    '/recycle-bin': '回收站',
    '/sync': '同步任务',
    '/video-strm': '视频STRM',
    '/novel-crawler': '小说采集',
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
  isRefreshing.value = true
  await checkAuthStatus()
  setTimeout(() => {
    isRefreshing.value = false
  }, 500)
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

const checkMobile = () => {
  isMobile.value = window.innerWidth <= 768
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
  checkMobile()
  window.addEventListener('resize', checkMobile)
  window.addEventListener('auth-status-updated', handleAuthStatusChanged)
  window.addEventListener('focus', handleAuthStatusChanged)
  if (isDesktopClient()) {
    initDesktopConfig()
  } else {
    checkAuthStatus()
  }
})

onUnmounted(() => {
  window.removeEventListener('resize', checkMobile)
  window.removeEventListener('auth-status-updated', handleAuthStatusChanged)
  window.removeEventListener('focus', handleAuthStatusChanged)
  if (heartbeatTimer) {
    window.clearInterval(heartbeatTimer)
    heartbeatTimer = null
  }
})
</script>

<style lang="scss" scoped>
.app-container {
  height: 100vh;
  overflow: hidden;
  
  :deep(.el-container) {
    height: 100%;
  }
}

.desktop-boot-loading {
  height: 100vh;
  display: flex;
  align-items: center;
  justify-content: center;
  color: var(--gray-500);
  background: var(--gray-50);

  .boot-spinner {
    animation: rotate 1s linear infinite;
  }
}

// =====================================================
// Vercel Sidebar Design
// =====================================================
.vercel-sidebar,
.vercel-drawer :deep(.el-drawer__body) {
  background: var(--pure-white);
  border-right: var(--shadow-border);
  padding: 0;
  overflow: hidden;
  
  .sidebar-content {
    height: 100%;
    display: flex;
    flex-direction: column;
    padding: var(--space-5) 0;
  }
  
  .logo-section {
    display: flex;
    align-items: center;
    gap: var(--space-3);
    padding: 0 var(--space-5);
    margin-bottom: var(--space-6);
    
    .logo-icon {
      width: 40px;
      height: 40px;
      background: var(--gray-900);
      border-radius: var(--radius-md);
      display: flex;
      align-items: center;
      justify-content: center;
      color: var(--pure-white);
    }
    
    .logo-text {
      h3 {
        font-size: 1.125rem;
        font-weight: 600;
        color: var(--gray-900);
        margin: 0;
        line-height: 1.2;
        letter-spacing: -0.5px;
      }
      
      span {
        font-size: 0.6875rem;
        color: var(--gray-500);
        text-transform: uppercase;
        letter-spacing: 1px;
        font-weight: 500;
      }
    }
  }
}

// Vercel Menu Styles
.vercel-menu {
  flex: 1;
  border: none;
  background: transparent;
  padding: 0 var(--space-3);
  overflow-y: auto;
  
  .menu-group-title {
    padding: var(--space-3) var(--space-3) var(--space-2);
    font-size: 0.6875rem;
    font-weight: 600;
    color: var(--gray-500);
    text-transform: uppercase;
    letter-spacing: 0.05em;
  }
  
  :deep(.vercel-menu-item) {
    height: 40px;
    line-height: 40px;
    margin-bottom: var(--space-1);
    border-radius: var(--radius-sm);
    color: var(--gray-600);
    padding: 0 var(--space-3) !important;
    
    .menu-icon {
      margin-right: var(--space-3);
      color: var(--gray-500);
      transition: color var(--transition-fast);
    }
    
    span {
      font-size: 0.9375rem;
      font-weight: 500;
      letter-spacing: -0.2px;
    }
    
    &:hover {
      background: var(--gray-50);
      color: var(--gray-900);
      
      .menu-icon {
        color: var(--link-blue);
      }
    }
    
    &.is-active {
      background: rgba(0, 114, 245, 0.08);
      color: var(--link-blue);
      font-weight: 600;
      
      .menu-icon {
        color: var(--link-blue);
      }
    }
    
    .task-badge {
      margin-left: auto;
      
      :deep(.el-badge__content) {
        background: var(--link-blue);
        border: 2px solid var(--pure-white);
        font-weight: 600;
      }
    }
  }
}

// Sidebar Footer
.sidebar-footer {
  padding: var(--space-4);
  margin-top: auto;
  
  .status-card {
    display: flex;
    align-items: center;
    gap: var(--space-3);
    padding: var(--space-3) var(--space-4);
    background: var(--pure-white);
    border-radius: var(--radius-md);
    box-shadow: var(--shadow-card);
    transition: all var(--transition-base);
    border: 1px solid transparent;
    
    &:hover {
      box-shadow: var(--shadow-elevated);
      transform: translateY(-1px);
    }
    
    &.authenticated {
      border-color: rgba(34, 197, 94, 0.2);
      
      .status-indicator {
        background: var(--color-success);
        box-shadow: 0 0 0 3px rgba(34, 197, 94, 0.15);
      }
    }
    
    &:not(.authenticated) {
      border-color: rgba(239, 68, 68, 0.15);
      
      .status-indicator {
        background: var(--color-error);
        box-shadow: 0 0 0 3px rgba(239, 68, 68, 0.15);
      }
    }
    
    .status-indicator {
      width: 8px;
      height: 8px;
      border-radius: var(--radius-full);
      animation: pulse 2s ease-in-out infinite;
      flex-shrink: 0;
    }
    
    .status-text {
      flex: 1;
      min-width: 0;
      
      .status-label {
        display: block;
        font-size: 0.8125rem;
        font-weight: 600;
        color: var(--gray-900);
        margin-bottom: 2px;
        letter-spacing: -0.2px;
      }
      
      .status-account {
        display: block;
        font-size: 0.75rem;
        color: var(--gray-500);
        overflow: hidden;
        text-overflow: ellipsis;
        white-space: nowrap;
        font-weight: 500;
      }
    }
  }
}

@keyframes pulse {
  0%, 100% { opacity: 1; }
  50% { opacity: 0.5; }
}

// =====================================================
// Vercel Header Design
// =====================================================
.vercel-header {
  background: var(--pure-white);
  border-bottom: var(--shadow-border);
  padding: 0;
  height: auto !important;
  position: sticky;
  top: 0;
  z-index: 50;
  
  .header-content {
    display: flex;
    align-items: center;
    justify-content: space-between;
    padding: var(--space-4) var(--space-5);
    height: 64px;
    
    @media (max-width: 768px) {
      padding: var(--space-3) var(--space-4);
      height: 56px;
    }
  }
  
  .header-left {
    display: flex;
    align-items: center;
    gap: var(--space-3);
    flex: 1;
    
    .menu-toggle-btn {
      width: 36px;
      height: 36px;
      display: flex;
      align-items: center;
      justify-content: center;
      background: var(--pure-white);
      border: var(--shadow-border);
      border-radius: var(--radius-sm);
      color: var(--gray-900);
      cursor: pointer;
      transition: all var(--transition-fast);
      
      &:hover {
        background: var(--gray-50);
        border-color: var(--gray-100);
      }
    }
    
    .breadcrumb-section {
      :deep(.el-breadcrumb) {
        font-size: 0.9375rem;
        
        .el-breadcrumb__item {
          .el-breadcrumb__inner {
            color: var(--gray-500);
            font-weight: 500;
            display: flex;
            align-items: center;
            gap: var(--space-1);
            transition: color var(--transition-fast);
            
            &:hover {
              color: var(--link-blue);
            }
          }
          
          &:last-child .el-breadcrumb__inner {
            color: var(--gray-900);
            font-weight: 600;
          }
        }
        
        .el-breadcrumb__separator {
          color: var(--gray-400);
        }
      }
    }
    
    .mobile-title h4 {
      font-size: 1.125rem;
      font-weight: 600;
      color: var(--gray-900);
      margin: 0;
      letter-spacing: -0.5px;
    }
  }
  
  .header-right {
    display: flex;
    align-items: center;
    gap: var(--space-3);
    
    .header-action-btn {
      width: 36px;
      height: 36px;
      display: flex;
      align-items: center;
      justify-content: center;
      background: var(--pure-white);
      border: var(--shadow-border);
      border-radius: var(--radius-full);
      color: var(--gray-900);
      cursor: pointer;
      transition: all var(--transition-fast);
      
      &:hover {
        background: var(--gray-50);
        border-color: var(--gray-100);
        color: var(--link-blue);
      }
      
      &.is-loading {
        pointer-events: none;
      }
      
      .rotate {
        animation: rotate 1s linear infinite;
      }
    }
    
    .refresh-badge {
      :deep(.el-badge__content) {
        background: var(--link-blue);
        border: 2px solid var(--pure-white);
      }
    }
  }
}

@keyframes rotate {
  from { transform: rotate(0deg); }
  to { transform: rotate(360deg); }
}

// =====================================================
// Main Content Area
// =====================================================
.vercel-main {
  background: var(--gray-50);
  padding: var(--space-6);
  overflow-y: auto;
  height: calc(100vh - 64px);
  
  &::-webkit-scrollbar {
    width: 8px;
  }
  
  &::-webkit-scrollbar-track {
    background: transparent;
  }
  
  &::-webkit-scrollbar-thumb {
    background: var(--gray-100);
    border-radius: var(--radius-full);
    
    &:hover {
      background: var(--gray-200);
    }
  }
  
  @media (max-width: 768px) {
    padding: var(--space-4);
    height: calc(100vh - 56px);
  }
}

// =====================================================
// Page Transition
// =====================================================
.page-fade-enter-active,
.page-fade-leave-active {
  transition: opacity var(--transition-base), transform var(--transition-base);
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
