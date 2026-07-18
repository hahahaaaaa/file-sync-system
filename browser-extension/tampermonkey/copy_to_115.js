// ==UserScript==
// @name         BT链接采集与复制
// @namespace    https://sync-system.voltmonkey.com.cn/
// @version      2.0.0
// @description  采集页面 blockcode 中的BT链接并跨页存储，一键复制，适配手机触屏操作 (新增移除当前页链接功能)
// @match        http*://*/*
// @grant        GM_getValue
// @grant        GM_setValue
// @grant        GM_setClipboard
// @grant        GM_addStyle
// @grant        GM_xmlhttpRequest
// @connect      *
// @connect      sync-system.voltmonkey.com.cn
// @updateURL    https://sync-system.voltmonkey.com.cn/userscripts/copy_to_115.js
// @downloadURL  https://sync-system.voltmonkey.com.cn/userscripts/copy_to_115.js
// ==/UserScript==

(function() {
  const KEY = 'bt_links';
  const API_BASE = `https://sync-system.voltmonkey.com.cn/api`;

  // --- 核心逻辑区 ---
  function unique(arr) {
    const s = new Set(arr.map(x => x.trim()).filter(Boolean));
    return Array.from(s);
  }

  function readStore() {
    const v = GM_getValue(KEY, []);
    return Array.isArray(v) ? unique(v) : [];
  }

  function writeStore(list) {
    GM_setValue(KEY, unique(list));
  }

  function isBt(url) {
    const u = url.trim();
    return u.startsWith('magnet:') || u.startsWith('ed2k://') || /\.torrent(\?.*)?$/i.test(u);
  }

  function normalize(url) {
    // 移除 "复制代码" 字样，并移除首尾空白
    return url.replace(/复制代码/g, '').trim();
  }

  function findBtInText(text) {
    const res = [];
    // 正则：匹配 magnet/ed2k 开头，直到遇到空白或中文字符停止
    const magnetRegex = /(magnet:\?xt=urn:btih:[a-zA-Z0-9]+)/gi;
    const ed2kRegex = /(ed2k:\/\/[^/]+\/)/gi;
    const torrentRegex = /(https?:\/\/[^\s"']+?\.torrent[^\s"']*)/gi;
    
    // 备用宽松正则，用于匹配非标准格式
    const looseRegex = /((magnet:|ed2k:\/\/)[^\s\u4e00-\u9fa5"']+)/gi;

    let m;
    while ((m = looseRegex.exec(text)) !== null) res.push(m[1]);
    while ((m = torrentRegex.exec(text)) !== null) res.push(m[1]);
    
    return res;
  }

  function collectFromBlockcode() {
    const links = [];
    document.querySelectorAll('.blockcode').forEach(el => {
      el.querySelectorAll('a[href]').forEach(a => {
        const href = a.getAttribute('href') || '';
        if (isBt(href)) links.push(normalize(href));
      });
      const text = el.textContent || '';
      findBtInText(text).forEach(l => links.push(normalize(l)));
    });
    return unique(links);
  }

  function addLinksToStore(links) {
    if (!links.length) return 0;
    const current = readStore();
    const merged = unique(current.concat(links));
    writeStore(merged);
    return merged.length - current.length;
  }

  // [新增功能] 从存储中移除指定的链接列表
  function removeLinksFromStore(linksToRemove) {
    if (!linksToRemove.length) return 0;
    const current = readStore();
    const toRemoveSet = new Set(linksToRemove);
    // 过滤掉存在于 removeSet 中的链接
    const filtered = current.filter(link => !toRemoveSet.has(link));

    // 如果长度有变化，说明有东西被删了，保存新列表
    if (current.length !== filtered.length) {
        writeStore(filtered);
    }
    return current.length - filtered.length;
  }

  function copyAllToClipboard() {
    const all = readStore();
    if (!all.length) return false;
    const text = all.join('\n');
    try {
      if (typeof GM_setClipboard === 'function') {
        GM_setClipboard(text, 'text');
      } else if (navigator.clipboard && navigator.clipboard.writeText) {
        navigator.clipboard.writeText(text);
      }
      return true;
    } catch (_) {
      return false;
    }
  }

  function clearStore() {
    GM_setValue(KEY, []);
  }

  function httpGet(url) {
    return new Promise((resolve) => {
      GM_xmlhttpRequest({
        method: 'GET',
        url,
        headers: { 'Accept': 'application/json' },
        onload: (res) => {
          try { resolve(JSON.parse(res.responseText)); } catch (_) { resolve(null); }
        },
        onerror: () => resolve(null)
      });
    });
  }
  function httpPost(url, body) {
    return new Promise((resolve) => {
      GM_xmlhttpRequest({
        method: 'POST',
        url,
        data: JSON.stringify(body),
        headers: { 'Content-Type': 'application/json', 'Accept': 'application/json' },
        onload: (res) => {
          try { resolve(JSON.parse(res.responseText)); } catch (_) { resolve(null); }
        },
        onerror: () => resolve(null)
      });
    });
  }
  async function submitToCloud() {
    const all = readStore();
    if (!all.length) { toast('列表为空'); return; }
    const path = encodeURIComponent('/a-video/temp');
    const resolveRes = await httpGet(`${API_BASE}/cache/directories/resolve?path=${path}`);
    const dirId = resolveRes && resolveRes.success ? resolveRes.data : null;
    if (!dirId) { toast('解析目录失败'); return; }
    const payload = { urls: all.join('\n'), wp_path_id: String(dirId) };
    const res = await httpPost(`${API_BASE}/offline/tasks/urls`, payload);
    if (res && res.success) {
      toast('已提交到/a-video/temp');
    } else {
      toast('提交失败');
    }
  }

  // --- UI 交互区 (适配移动端) ---

  function toast(msg) {
    const el = document.createElement('div');
    el.textContent = msg;
    Object.assign(el.style, {
      position: 'fixed',
      bottom: '80px',
      left: '50%',
      transform: 'translateX(-50%)',
      background: 'rgba(0, 0, 0, 0.85)',
      color: '#fff',
      padding: '12px 20px',
      borderRadius: '50px',
      zIndex: '1000000',
      boxShadow: '0 4px 15px rgba(0,0,0,0.3)',
      fontSize: '14px',
      pointerEvents: 'none',
      whiteSpace: 'nowrap',
      textAlign: 'center'
    });
    document.body.appendChild(el);
    setTimeout(() => {
      el.style.transition = 'opacity 0.3s';
      el.style.opacity = '0';
      setTimeout(() => el.remove(), 300);
    }, 2000);
  }

  function createUI() {
    GM_addStyle(`
      .bt-collector-wrap {
        position: fixed;
        bottom: 20px;
        right: 20px;
        z-index: 999999;
        font-family: system-ui, -apple-system, sans-serif;
        display: flex;
        flex-direction: column;
        align-items: flex-end;
        pointer-events: none;
      }
      .bt-collector-wrap > * {
        pointer-events: auto;
      }
      .bt-collector-toggle {
        width: 44px;
        height: 44px;
        background: #409EFF;
        color: #fff;
        border-radius: 50%;
        display: flex;
        align-items: center;
        justify-content: center;
        cursor: pointer;
        box-shadow: 0 4px 12px rgba(64, 158, 255, 0.4);
        font-weight: 600;
        font-size: 13px;
        transition: transform 0.2s, background 0.2s, box-shadow 0.2s;
        user-select: none;
      }
      .bt-collector-toggle:active { transform: scale(0.95); }
      .bt-collector-panel {
        background: #ffffff;
        color: #303133;
        border-radius: 8px;
        box-shadow: 0 4px 16px rgba(0,0,0,0.15);
        padding: 10px;
        margin-bottom: 12px;
        display: none;
        flex-direction: column;
        gap: 8px;
        width: 180px;
        transform-origin: bottom right;
        animation: btSlideUp 0.2s ease-out;
        border: 1px solid #ebeef5;
      }
      .bt-collector-panel.show { display: flex; }
      @keyframes btSlideUp {
        from { opacity: 0; transform: scale(0.95) translateY(5px); }
        to { opacity: 1; transform: scale(1) translateY(0); }
      }
      .bt-collector-panel button {
        all: unset;
        background: #409EFF;
        color: white;
        padding: 8px;
        border-radius: 4px;
        text-align: center;
        cursor: pointer;
        font-size: 13px;
        transition: background 0.2s, opacity 0.2s;
        user-select: none;
      }
      .bt-collector-panel button:active { opacity: 0.8; }

      /* 次要按钮/删除类按钮样式 */
      .bt-collector-panel .secondary { background: #909399; }
      .bt-collector-panel .secondary:active { opacity: 0.8; }

      .bt-collector-panel .meta {
        text-align: center;
        font-size: 12px;
        color: #909399;
        margin-bottom: 4px;
        padding-bottom: 4px;
        border-bottom: 1px solid #ebeef5;
      }
      @media (max-width: 768px) {
        .bt-collector-wrap { bottom: 20px; right: 16px; }
        .bt-collector-toggle { width: 44px; height: 44px; font-size: 14px; box-shadow: 0 4px 12px rgba(64, 158, 255, 0.4); }
        .bt-collector-panel { width: 60vw; max-width: 220px; margin-bottom: 12px; }
        .bt-collector-panel button { padding: 10px 0; font-size: 14px; }
      }
    `);

    const wrap = document.createElement('div');
    wrap.className = 'bt-collector-wrap';

    const panel = document.createElement('div');
    panel.className = 'bt-collector-panel';

    const meta = document.createElement('div');
    meta.className = 'meta';
    const updateMeta = () => {
       meta.textContent = `已存储: ${readStore().length} 条`;
    };
    updateMeta();

    const createBtn = (text, onClick, isSec = false) => {
      const b = document.createElement('button');
      b.textContent = text;
      if(isSec) b.className = 'secondary';
      b.onclick = (e) => {
        e.stopPropagation();
        onClick();
        updateMeta();
      };
      return b;
    };

    panel.appendChild(meta);

    // 按钮：添加本页链接
    panel.appendChild(createBtn('添加本页链接', () => {
       const added = addLinksToStore(collectFromBlockcode());
       toast(added ? `成功添加 ${added} 条` : '未发现新链接');
    }));

    // [新增按钮]：移除当前页链接 (使用灰色次要样式)
    panel.appendChild(createBtn('移除当前bt', () => {
       const currentLinks = collectFromBlockcode();
       const removed = removeLinksFromStore(currentLinks);
       toast(removed ? `已移除 ${removed} 条` : '当前页链接未在库中');
    }, true));

    // 按钮：复制全部
    panel.appendChild(createBtn('复制全部已存', () => {
       const ok = copyAllToClipboard();
       toast(ok ? '已复制到剪贴板' : '列表为空');
    }));

    panel.appendChild(createBtn('提交到/a-video/temp', () => {
       submitToCloud();
    }));

    // 按钮：清空存储 (使用灰色次要样式)
    panel.appendChild(createBtn('清空存储', () => {
       clearStore();
       toast('存储已清空');
    }, true));

    const toggle = document.createElement('div');
    toggle.className = 'bt-collector-toggle';
    toggle.textContent = 'BT';
    toggle.onclick = () => {
      if (panel.classList.contains('show')) {
        panel.classList.remove('show');
      } else {
        updateMeta();
        panel.classList.add('show');
      }
    };

    wrap.appendChild(panel);
    wrap.appendChild(toggle);
    document.body.appendChild(wrap);
  }

  function autoCollect() {
    const added = addLinksToStore(collectFromBlockcode());
    if (added > 0) {
      // console.log(`[BT Collector] Auto collected ${added} links`);
    }
  }

  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', () => { createUI(); autoCollect(); });
  } else {
    createUI();
    autoCollect();
  }
})();
