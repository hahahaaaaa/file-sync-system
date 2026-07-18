import axios from 'axios'
import { ElMessage } from 'element-plus'
import { getApiBaseUrl, isDesktopBackendConfigured, isDesktopClient } from '@/utils/desktopRuntime'

const request = axios.create({
  baseURL: isDesktopClient() ? getApiBaseUrl() : '/api',
  timeout: 50000,
  withCredentials: true,
  headers: {
    'Content-Type': 'application/json'
  }
})

if (isDesktopClient()) {
  window.addEventListener('desktop-config-updated', (event) => {
    const backendUrl = event.detail?.backendUrl
    if (backendUrl && isDesktopBackendConfigured(event.detail)) {
      request.defaults.baseURL = `${backendUrl.replace(/\/+$/, '')}/api`
    }
  })
}

// 请求拦截器
request.interceptors.request.use(
  config => {
    if (isDesktopClient()) {
      if (!isDesktopBackendConfigured()) {
        return Promise.reject(new Error('Windows 客户端未配置服务器地址'))
      }
      config.baseURL = getApiBaseUrl()
    }
    const token = localStorage.getItem('token') || sessionStorage.getItem('token')
    if (token && !config.headers.Authorization) {
      config.headers.Authorization = `Bearer ${token}`
    }
    return config
  },
  error => {
    console.error('请求错误:', error)
    return Promise.reject(error)
  }
)

// 响应拦截器
request.interceptors.response.use(
  response => {
    // Return full response for blob type to access headers
    if (response.config.responseType === 'blob') {
        return response
    }
    const res = response.data
    return res
  },
  error => {
    console.error('响应错误:', error)
    ElMessage.error(error.response?.data?.message || '请求失败')
    return Promise.reject(error)
  }
)

export default request
