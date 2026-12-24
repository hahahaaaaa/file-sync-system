import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'
import path from 'path'
import { mkdirSync } from 'node:fs'

// Windows 上 esbuild 处理大块代码时需要删除 Node 写入的临时文件。
// 直接运行 npm run build / dev 时也使用仓库内可共享的目录。
if (process.platform === 'win32') {
  const temp = path.resolve(__dirname, '../.tmp')
  mkdirSync(temp, { recursive: true })
  Object.assign(process.env, { TEMP: temp, TMP: temp, TMPDIR: temp })
}

export default defineConfig({
  plugins: [vue()],
  resolve: {
    alias: {
      '@': path.resolve(__dirname, 'src')
    }
  },
  server: {
    host: '127.0.0.1',
    port: 5173,
    proxy: {
      '/api': {
        target: process.env.DEV_PROXY_TARGET || 'http://localhost:8080',
        ws: true,
        changeOrigin: true
      },
      '/ws': {
        target: process.env.DEV_PROXY_TARGET || 'http://localhost:8080',
        ws: true,
        changeOrigin: true
      }
    }
  }
})
