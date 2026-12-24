<template>
  <div ref="rootRef" class="relative">
    <div
      class="flex items-center justify-center p-2 rounded cursor-pointer transition-colors text-gray-600 hover:bg-gray-50 hover:text-link max-md:min-h-11 max-md:min-w-11"
      :class="{ 'text-link animate-pulse': activeTasksCount > 0 }"
      role="button"
      tabindex="0"
      aria-label="传输任务"
      @click="togglePopover"
      @keydown.enter="togglePopover"
      @keydown.space.prevent="togglePopover"
    >
      <span class="relative inline-flex">
        <ArrowUpDown :size="20" />
        <span
          v-if="activeTasksCount > 0"
          class="absolute -top-1.5 -right-2 min-w-[16px] h-4 px-1 rounded-pill bg-link text-white text-[10px] leading-none font-medium flex items-center justify-center"
        >
          {{ activeTasksCount }}
        </span>
      </span>
    </div>

    <Transition name="transfer-popover">
      <div
        v-if="popoverOpen"
        class="absolute right-0 z-50 mt-1 w-[400px] max-w-[calc(100vw-32px)] bg-white rounded-md shadow-elevated overflow-hidden"
      >
        <div class="max-h-[500px] flex flex-col">
          <div class="flex items-center justify-between px-4 py-3 shadow-[0_1px_0_0_rgba(0,0,0,0.08)]">
            <span class="text-sm font-semibold text-gray-900">传输列表 ({{ transferManager.tasks.length }})</span>
            <div class="flex items-center gap-2">
              <GButton type="text" size="small" @click="transferManager.clearCompleted()">
                清除已完成
              </GButton>
              <GButton type="text" size="small" @click="$router.push('/downloads')">
                查看全部
              </GButton>
            </div>
          </div>

          <div v-if="transferManager.tasks.length === 0">
            <GEmpty description="暂无传输任务" />
          </div>

          <div v-else class="overflow-y-auto py-2">
            <div
              v-for="task in transferManager.tasks.slice(0, 10)"
              :key="task.id"
              class="px-4 py-3 transition-colors shadow-[0_1px_0_0_rgba(0,0,0,0.08)] last:shadow-none hover:bg-gray-50"
            >
              <div class="flex items-start justify-between mb-2">
                <div class="flex gap-3 flex-1 min-w-0">
                  <span class="mt-0.5 shrink-0" :class="task.type === 'download' ? 'text-link' : 'text-success'">
                    <component :is="task.type === 'download' ? Download : Upload" :size="18" />
                  </span>
                  <div class="flex-1 min-w-0 flex flex-col">
                    <span class="text-[13px] font-medium text-gray-900 truncate" :title="task.name">{{ task.name }}</span>
                    <div class="flex gap-2 text-[11px] text-gray-500 mt-1">
                      <span class="font-mono">{{ formatSize(task.loaded) }} / {{ formatSize(task.size) }}</span>
                      <span v-if="task.status === 'downloading'">{{ task.percentage }}%</span>
                    </div>
                  </div>
                </div>
                <div class="ml-3 flex items-center">
                  <CircleCheck v-if="task.status === 'completed'" :size="16" class="text-success" />
                  <CircleX v-else-if="task.status === 'failed'" :size="16" class="text-ship" />
                  <GButton v-if="task.status === 'paused'" type="text" size="small" icon="Play" @click="transferManager.resumeDesktopTask(task.id)" />
                  <GButton v-else-if="task.status === 'downloading' || task.status === 'queued'" type="text" size="small" icon="Pause" @click="transferManager.pauseDesktopTask(task.id)" />
                  <GButton v-else type="text" size="small" icon="X" @click="transferManager.removeTask(task.id)" />
                </div>
              </div>
              <GProgress
                :percentage="task.percentage"
                :status="task.status === 'failed' ? 'exception' : task.status === 'completed' ? 'success' : ''"
                :show-text="false"
              />
            </div>
            <div
              v-if="transferManager.tasks.length > 10"
              class="py-3 text-center text-xs text-link cursor-pointer hover:underline hover:bg-gray-50 transition-colors"
              @click="$router.push('/downloads')"
            >
              查看更多传输任务...
            </div>
          </div>
        </div>
      </div>
    </Transition>
  </div>
</template>

<script setup>
import { ref, computed, onMounted, onUnmounted } from 'vue'
import { transferManager } from '@/utils/downloadManager'
import { isDesktopClient } from '@/utils/desktopRuntime'
import { ArrowUpDown, Download, Upload, CircleCheck, CircleX } from 'lucide-vue-next'
import { GButton, GEmpty, GProgress } from '@/components/ui'
import { formatSize } from '@/utils/format'

const activeTasksCount = computed(() => {
  return transferManager.tasks.filter(t => ['queued', 'downloading', 'pausing'].includes(t.status)).length
})

const rootRef = ref(null)
const popoverOpen = ref(false)

const togglePopover = () => {
  popoverOpen.value = !popoverOpen.value
}

const onClickOutside = (event) => {
  if (rootRef.value && !rootRef.value.contains(event.target)) popoverOpen.value = false
}

let desktopTimer = null

onMounted(() => {
  document.addEventListener('mousedown', onClickOutside)
  if (!isDesktopClient()) return
  transferManager.refreshDesktopTasks().catch(() => {})
  desktopTimer = setInterval(() => {
    transferManager.refreshDesktopTasks().catch(() => {})
  }, 1000)
})

onUnmounted(() => {
  document.removeEventListener('mousedown', onClickOutside)
  if (desktopTimer) clearInterval(desktopTimer)
})
</script>

<style scoped>
.transfer-popover-enter-active,
.transfer-popover-leave-active {
  transition: opacity 0.15s ease, transform 0.15s ease;
}
.transfer-popover-enter-from,
.transfer-popover-leave-to {
  opacity: 0;
  transform: translateY(-4px);
}
</style>
