const sessionKey = 'fss.page.session'

async function request(path, options) {
  const response = await fetch('/api/page-access/' + path, {
    cache: 'no-store',
    signal: AbortSignal.timeout(15000),
    ...options
  })
  if (!response.ok) throw new Error('访问验证服务不可用')
  const result = await response.json()
  if (!result.success || !result.data?.state) throw new Error('无法读取验证结果')
  return result.data
}

export function pageStatus() {
  let token
  try { token = sessionStorage.getItem(sessionKey) } catch { /* 禁止存储时仍可验证 */ }
  return request('status', { headers: token ? { 'X-Page-Session': token } : {} })
}

export async function verifyPage(password, remember) {
  const data = await request('verify', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ password, remember })
  })
  if (data.state === 'OPEN') {
    try {
      if (data.token) sessionStorage.setItem(sessionKey, data.token)
      else sessionStorage.removeItem(sessionKey)
    } catch { /* 仅本次进入 */ }
  }
  return data
}
