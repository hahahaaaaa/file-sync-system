// ==UserScript==
// @name         File Sync Novel Session Sync
// @namespace    https://synccloud.local/file-sync-system
// @version      0.1.0
// @description  用户主动同步 UAA/SIS001 当前浏览器会话到 File Sync System
// @match        https://www.uaa.com/*
// @match        https://uaa.com/*
// @match        https://sis001.com/*
// @match        https://sis001.com/forum/*
// @grant        GM_xmlhttpRequest
// @grant        GM_registerMenuCommand
// @grant        GM_getValue
// @grant        GM_setValue
// @connect      localhost
// @connect      127.0.0.1
// @connect      <server-ip>
// ==/UserScript==

(function () {
  'use strict'

  const SITE_RULES = [
    {
      siteCode: 'uaa',
      profileId: 'uaa-main',
      hostPatterns: ['uaa.com', 'www.uaa.com'],
      domainScope: ['uaa.com', 'www.uaa.com']
    },
    {
      siteCode: 'sis001',
      profileId: 'sis001-main',
      hostPatterns: ['sis001.com'],
      domainScope: ['sis001.com']
    }
  ]

  const DEFAULT_BACKEND = 'http://127.0.0.1:8080/api'

  GM_registerMenuCommand('同步小说站点会话', syncCurrentSession)
  GM_registerMenuCommand('设置后端地址', configureBackend)

  function getCurrentRule() {
    const host = location.hostname.toLowerCase()
    return SITE_RULES.find(rule => rule.hostPatterns.some(pattern => host === pattern || host.endsWith('.' + pattern)))
  }

  function configureBackend() {
    const current = GM_getValue('backendBaseUrl', DEFAULT_BACKEND)
    const next = window.prompt('File Sync System 后端 API 地址', current)
    if (!next) return
    GM_setValue('backendBaseUrl', next.replace(/\/+$/, ''))
    window.alert('已保存后端地址')
  }

  function syncCurrentSession() {
    const rule = getCurrentRule()
    if (!rule) {
      window.alert('当前站点不在白名单内')
      return
    }
    if (!window.confirm(`确认同步 ${rule.siteCode} 当前会话到服务端？\n仅同步 Cookie、User-Agent、语言和时区信息，不采集页面正文。`)) {
      return
    }

    const backend = (GM_getValue('backendBaseUrl', DEFAULT_BACKEND) || DEFAULT_BACKEND).replace(/\/+$/, '')
    const payload = buildPayload(rule)
    GM_xmlhttpRequest({
      method: 'POST',
      url: `${backend}/crawler/session-bundles`,
      headers: { 'Content-Type': 'application/json' },
      data: JSON.stringify(payload),
      timeout: 20000,
      onload(response) {
        try {
          const data = JSON.parse(response.responseText || '{}')
          if (response.status >= 200 && response.status < 300 && data.success) {
            window.alert(`会话同步成功：${rule.siteCode}`)
          } else {
            window.alert(`会话同步失败：${data.message || response.status}`)
          }
        } catch (error) {
          window.alert(`会话同步失败：${error.message}`)
        }
      },
      onerror() {
        window.alert('会话同步失败：无法连接后端')
      },
      ontimeout() {
        window.alert('会话同步超时')
      }
    })
  }

  function buildPayload(rule) {
    const cookiePairs = document.cookie
      .split(';')
      .map(item => item.trim())
      .filter(Boolean)
      .map(item => {
        const index = item.indexOf('=')
        const name = index >= 0 ? item.slice(0, index) : item
        const value = index >= 0 ? item.slice(index + 1) : ''
        return {
          name,
          value,
          domain: location.hostname,
          path: '/',
          secure: location.protocol === 'https:',
          httpOnly: false,
          sameSite: 'Lax'
        }
      })

    return {
      siteCode: rule.siteCode,
      profileId: rule.profileId,
      domainScope: rule.domainScope,
      userAgent: navigator.userAgent,
      acceptLanguage: navigator.language || '',
      timezone: Intl.DateTimeFormat().resolvedOptions().timeZone || '',
      expiresAt: null,
      payload: {
        source: 'tampermonkey',
        capturedAt: new Date().toISOString(),
        origin: location.origin,
        location: location.href,
        cookies: cookiePairs,
        headers: {
          userAgent: navigator.userAgent,
          acceptLanguage: navigator.language || ''
        },
        navigator: {
          language: navigator.language || '',
          languages: Array.from(navigator.languages || []),
          platform: navigator.platform || '',
          timezone: Intl.DateTimeFormat().resolvedOptions().timeZone || ''
        }
      }
    }
  }
})()
