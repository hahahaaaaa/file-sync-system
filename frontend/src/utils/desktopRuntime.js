import { invoke } from '@tauri-apps/api/core'

export const isDesktopClient = () => {
  return typeof window !== 'undefined' && !!(window.__TAURI__ || window.__TAURI_INTERNALS__)
}

const CONFIG_STORAGE_KEY = 'desktop_client_config'

const defaultConfig = {
  backendUrl: 'http://localhost:8080',
  backendConfigured: false,
  defaultDownloadDir: '',
  syncWorkDir: '',
  downloadConcurrency: 3,
  perTaskThreads: 1,
  proxyMode: 'system',
  proxyUrl: '',
  startOnBoot: false,
  minimizeToTray: true
}

const normalizeConfig = (config = {}) => {
  const merged = { ...defaultConfig, ...(config || {}) }
  const rawBackendUrl = String(merged.backendUrl || '').trim().replace(/\/+$/, '')
  const backendConfigured = Boolean(merged.backendConfigured || (rawBackendUrl && rawBackendUrl !== defaultConfig.backendUrl))
  merged.backendUrl = (rawBackendUrl || defaultConfig.backendUrl).replace(/\/api$/i, '')
  merged.backendConfigured = backendConfigured
  merged.downloadConcurrency = Math.min(Math.max(Number(merged.downloadConcurrency) || 3, 1), 16)
  merged.perTaskThreads = Math.min(Math.max(Number(merged.perTaskThreads) || 1, 1), 16)
  return merged
}

export const isDesktopBackendConfigured = (config = getCachedDesktopConfig()) => {
  return Boolean(config?.backendConfigured)
}

export const getCachedDesktopConfig = () => {
  try {
    const raw = localStorage.getItem(CONFIG_STORAGE_KEY)
    if (!raw) return normalizeConfig()
    return normalizeConfig(JSON.parse(raw))
  } catch (e) {
    return normalizeConfig()
  }
}

export const cacheDesktopConfig = (config) => {
  const normalized = normalizeConfig(config)
  localStorage.setItem(CONFIG_STORAGE_KEY, JSON.stringify(normalized))
  window.dispatchEvent(new CustomEvent('desktop-config-updated', { detail: normalized }))
  return normalized
}

export const loadDesktopConfig = async () => {
  if (!isDesktopClient()) return getCachedDesktopConfig()
  const config = await invoke('getClientConfig')
  const normalized = cacheDesktopConfig(config)
  if (isDesktopBackendConfigured(normalized)) {
    registerDesktopClient(normalized.backendUrl)
  }
  return normalized
}

export const saveDesktopConfig = async (config) => {
  const normalized = normalizeConfig({ ...config, backendConfigured: true })
  if (!isDesktopClient()) return cacheDesktopConfig(normalized)
  const saved = await invoke('saveClientConfig', { config: normalized })
  const cached = cacheDesktopConfig(saved)
  if (isDesktopBackendConfigured(cached)) {
    registerDesktopClient(cached.backendUrl)
  }
  return cached
}

export const getBackendBaseUrl = () => {
  if (isDesktopClient()) {
    return getCachedDesktopConfig().backendUrl
  }
  return window.location.origin
}

export const getApiBaseUrl = () => `${getBackendBaseUrl().replace(/\/+$/, '')}/api`

export const getWsBaseUrl = () => {
  if (!isDesktopClient() && import.meta.env.DEV) {
    return 'ws://localhost:8080/api/ws-native'
  }
  const base = getBackendBaseUrl()
  const url = new URL(base)
  url.protocol = url.protocol === 'https:' ? 'wss:' : 'ws:'
  url.pathname = '/api/ws-native'
  url.search = ''
  url.hash = ''
  return url.toString()
}

export const getAuthCallbackUrl = (path = '/api/auth/baidu/callback') => {
  return new URL(path, getBackendBaseUrl()).toString()
}

export const desktopInvoke = (command, args = {}) => invoke(command, args)

export const openDesktopDirectoryDialog = async () => {
  if (!isDesktopClient()) return null
  return invoke('openDirectoryDialog')
}

export const registerDesktopClient = async (backendUrl = getCachedDesktopConfig().backendUrl) => {
  if (!isDesktopClient()) return false
  try {
    await invoke('registerClientWithBackend', { backendUrl })
    return true
  } catch (e) {
    console.warn('register desktop client failed', e)
    return false
  }
}

export const heartbeatDesktopClient = async (backendUrl = getCachedDesktopConfig().backendUrl) => {
  if (!isDesktopClient()) return false
  try {
    await invoke('heartbeatBackend', { backendUrl })
    return true
  } catch (e) {
    console.warn('desktop heartbeat failed', e)
    return false
  }
}

export const getDesktopAuthorization = () => {
  const token = localStorage.getItem('token') || sessionStorage.getItem('token')
  return token ? `Bearer ${token}` : null
}

export const toApiResponse = (data, message = '操作成功') => ({
  success: true,
  code: '200',
  message,
  data
})

export const defaultDesktopConfig = defaultConfig
