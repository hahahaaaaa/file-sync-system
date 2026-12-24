<template>
  <div class="reader-audio-mode" role="group" aria-label="音频章节">
    <div class="reader-audio-card">
      <div class="flex items-center gap-3">
        <div class="flex h-10 w-10 shrink-0 items-center justify-center rounded bg-gray-900 text-white">
          <LucideIcon name="Headphones" :size="20" />
        </div>
        <div class="min-w-0 flex-1">
          <p class="truncate text-sm font-medium text-gray-900">{{ title || '音频章节' }}</p>
          <p class="truncate text-xs text-gray-500">{{ audioUrl || '暂无音频地址' }}</p>
        </div>
        <GTag v-if="playing" type="success">播放中</GTag>
        <GTag v-else type="info">音频</GTag>
      </div>

      <audio
        ref="audioRef"
        :src="audioUrl || undefined"
        preload="metadata"
        @loadedmetadata="onLoaded"
        @timeupdate="onTimeUpdate"
        @play="playing = true"
        @pause="playing = false"
        @ended="onEnded"
        @error="onError"
      />

      <div class="flex items-center gap-3">
        <span class="w-10 shrink-0 text-right text-xs tabular-nums text-gray-500">{{ formatTime(currentTime) }}</span>
        <input
          class="reader-audio-range"
          type="range"
          min="0"
          :max="duration || 0"
          step="1"
          :value="currentTime"
          :disabled="!audioUrl"
          @input="onSeek"
        >
        <span class="w-10 shrink-0 text-xs tabular-nums text-gray-500">{{ formatTime(duration) }}</span>
      </div>

      <div class="flex flex-wrap items-center gap-2">
        <GButton size="small" icon="ChevronLeft" :disabled="!canGoPrev" @click="emit('prev')">上一章</GButton>
        <GButton type="primary" size="small" :icon="playing ? 'Pause' : 'Play'" :disabled="!audioUrl" @click="togglePlay">
          {{ playing ? '暂停' : '播放' }}
        </GButton>
        <GButton size="small" icon="ChevronRight" :disabled="!canGoNext" @click="emit('next')">下一章</GButton>
        <div class="w-full sm:w-[104px]">
          <GSelect v-model="rate" :options="rateOptions" size="small" />
        </div>
        <a v-if="audioUrl" class="reader-audio-link" :href="audioUrl" target="_blank" rel="noopener noreferrer">
          在新窗口打开
        </a>
      </div>

      <p v-if="error" class="reader-audio-error">{{ error }}</p>
    </div>
  </div>
</template>

<script setup>
import { nextTick, ref, watch } from 'vue'
import LucideIcon from '@/components/LucideIcon'
import { GButton, GSelect, GTag } from '@/components/ui'

const props = defineProps({
  audioUrl: { type: String, default: '' },
  title: { type: String, default: '' },
  autoNext: { type: Boolean, default: true },
  canGoPrev: { type: Boolean, default: true },
  canGoNext: { type: Boolean, default: true }
})

const emit = defineEmits(['prev', 'next'])

const audioRef = ref(null)
const playing = ref(false)
const currentTime = ref(0)
const duration = ref(0)
const error = ref('')
const rate = ref('1')

const rateOptions = [
  { label: '0.75x', value: '0.75' },
  { label: '1.0x', value: '1' },
  { label: '1.25x', value: '1.25' },
  { label: '1.5x', value: '1.5' },
  { label: '2.0x', value: '2' }
]

watch(() => props.audioUrl, async () => {
  error.value = ''
  playing.value = false
  currentTime.value = 0
  duration.value = 0
  await nextTick()
  if (audioRef.value) {
    audioRef.value.load()
    audioRef.value.playbackRate = Number(rate.value)
  }
})

watch(rate, (value) => {
  if (audioRef.value) audioRef.value.playbackRate = Number(value)
})

const togglePlay = async () => {
  const audio = audioRef.value
  if (!audio || !props.audioUrl) return
  if (audio.paused) {
    try {
      error.value = ''
      await audio.play()
    } catch (e) {
      error.value = '浏览器阻止了自动播放或音频地址不可访问，请点击播放重试，或用「在新窗口打开」检查链接'
    }
  } else {
    audio.pause()
  }
}

const onLoaded = () => {
  duration.value = Number.isFinite(audioRef.value?.duration) ? audioRef.value.duration : 0
  if (audioRef.value) audioRef.value.playbackRate = Number(rate.value)
}

const onTimeUpdate = () => {
  currentTime.value = audioRef.value?.currentTime || 0
}

const onSeek = (event) => {
  const value = Number(event.target.value)
  if (audioRef.value) audioRef.value.currentTime = value
  currentTime.value = value
}

const onEnded = () => {
  playing.value = false
  if (props.autoNext && props.canGoNext) emit('next')
}

const onError = () => {
  error.value = '音频加载失败：源站可能需要 Referer/Cookie 或地址已失效，可尝试「在新窗口打开」'
  playing.value = false
}

const formatTime = (seconds) => {
  const value = Math.max(0, Math.floor(Number(seconds) || 0))
  const minutes = Math.floor(value / 60)
  return `${String(minutes).padStart(2, '0')}:${String(value % 60).padStart(2, '0')}`
}
</script>

<style scoped>
.reader-audio-mode {
  width: 100%;
  margin: 4px 0 12px;
}

.reader-audio-card {
  display: flex;
  flex-direction: column;
  gap: 14px;
  padding: 16px;
  border-radius: 8px;
  background: var(--reader-panel-bg, #fff);
  box-shadow: 0 0 0 1px var(--reader-divider, rgba(0, 0, 0, 0.08));
  color: var(--reader-text, #252525);
}

.reader-audio-range {
  flex: 1;
  min-width: 0;
  min-height: 44px;
  accent-color: #0072f5;
  cursor: pointer;
}

.reader-audio-link {
  display: inline-flex;
  align-items: center;
  min-height: 44px;
  margin-left: auto;
  color: #0072f5;
  font-size: 12px;
  text-decoration: none;
}

.reader-audio-link:hover {
  text-decoration: underline;
}

@media (max-width: 768px) {
  .reader-audio-card {
    padding: 12px;
  }
}

.reader-audio-error {
  margin: 0;
  padding: 8px 10px;
  border-radius: 6px;
  background: #fef3c7;
  color: #92400e;
  font-size: 12px;
}
</style>
