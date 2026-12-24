import { createApp } from 'vue'
import { createPinia } from 'pinia'
import PageAccess from './PageAccess.vue'
import { isDesktopClient } from './utils/desktopRuntime'
import './assets/main.css'

async function start() {
  const [{ default: App }, { default: router }] = await Promise.all([
    import('./App.vue'), import('./router')
  ])
  gate?.unmount()
  createApp(App).use(createPinia()).use(router).mount('#app')
}

const gate = isDesktopClient() ? null : createApp(PageAccess, { start })
if (gate) gate.mount('#app')
else start()
