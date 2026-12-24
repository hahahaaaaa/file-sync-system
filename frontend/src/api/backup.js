import axios from 'axios'
import { getApiBaseUrl, isDesktopBackendConfigured, isDesktopClient } from '@/utils/desktopRuntime'

// Keep request bodies and secret headers out of the shared HTTP error logger.
export async function backupRequest(ticket, action, params = {}, file) {
  if (isDesktopClient() && !isDesktopBackendConfigured()) throw new Error('请先配置服务器地址')
  const body = new FormData()
  body.append('request', JSON.stringify({ ...params, action }))
  if (file) body.append('file', file)
  const headers = ticket ? { 'X-Backup-Session': ticket } : {}
  const token = localStorage.getItem('token') || sessionStorage.getItem('token')
  if (token) headers.Authorization = 'Bearer ' + token
  const binary = action === 'DOWNLOAD'
  try {
    const { data } = await axios.post('/backup', body, {
      baseURL: isDesktopClient() ? getApiBaseUrl() : '/api',
      withCredentials: true, headers, responseType: binary ? 'blob' : 'json'
    })
    if (binary) return data
    if (!data.success) throw new Error(data.message || '操作失败')
    return data.data
  } catch (e) {
    const error = new Error(e.response?.data?.message || (e.isAxiosError ? '备份请求失败，请检查网络和服务器配置' : e.message))
    error.status = e.response?.status
    throw error
  }
}
