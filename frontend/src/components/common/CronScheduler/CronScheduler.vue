<template>
  <div class="w-full">
    <!-- 启用开关 -->
    <div v-if="showSwitch" class="flex items-center gap-2 mb-4">
      <GSwitch
        v-model="enabledLocal"
        @change="handleEnabledChange"
      />
      <span class="text-sm font-medium text-gray-700">启用定时任务</span>
    </div>

    <!-- 紧凑模式 -->
    <template v-if="isCompact">
      <div
        class="bg-white rounded-md shadow-card p-5"
        :class="{ 'opacity-60 pointer-events-none': !enabledLocal && showSwitch }"
      >
        <!-- 常用频率图标 -->
        <div class="flex flex-wrap gap-2.5 mb-4">
          <div
            v-for="freq in visibleFrequencyOptions"
            :key="freq.value"
            class="group inline-flex items-center gap-2 px-3.5 py-2.5 rounded-md cursor-pointer transition-all duration-200"
            :class="currentFrequency === freq.value
              ? 'bg-gray-900 ring-1 ring-inset ring-gray-900'
              : 'bg-white ring-1 ring-inset ring-gray-200 hover:ring-gray-400 hover:bg-gray-50'"
            @click="selectFrequency(freq.value)"
          >
            <LucideIcon
              :name="getFrequencyIcon(freq.value)"
              size="14"
              class="transition-colors duration-200"
              :class="currentFrequency === freq.value ? 'text-white' : 'text-gray-500 group-hover:text-gray-900'"
            />
            <span
              class="text-[13px] font-medium transition-colors duration-200"
              :class="currentFrequency === freq.value ? 'text-white' : 'text-gray-600 group-hover:text-gray-900'"
            >{{ freq.label }}</span>
          </div>
        </div>

        <!-- 频率描述 -->
        <div class="flex items-center gap-2 px-3.5 py-3 mb-4 bg-gray-50 rounded shadow-border">
          <LucideIcon name="Info" size="12" class="shrink-0 text-link" />
          <span class="flex-1 text-[13px] text-gray-600">{{ cronDescription || '请选择执行频率' }}</span>
          <span
            v-if="nextRunTime"
            class="text-xs text-link font-semibold whitespace-nowrap bg-info-light px-2 py-1 rounded-sm"
          >{{ nextRunTime }}</span>
        </div>

        <!-- 自定义频率 Cron 输入框 -->
        <div v-if="currentFrequency === 'CUSTOM'" class="mb-4">
          <div class="flex items-center gap-2">
            <div class="flex-1">
              <GInput
                v-model="cronExpression"
                placeholder="Cron 表达式，如：0 0 2 * * ?"
                size="small"
                clearable
                @input="validateAndEmit"
              />
            </div>
            <GButton
              size="small"
              :icon="showCronBuilder ? 'ChevronUp' : 'ChevronDown'"
              @click="showCronBuilder = !showCronBuilder"
            />
          </div>
          <div v-if="cronError" class="flex items-center gap-1.5 mt-2 text-xs font-medium text-danger">
            <LucideIcon name="AlertCircle" size="12" /> {{ cronError }}
          </div>
        </div>

        <!-- 高级选项展开按钮 -->
        <button
          v-if="!isExpanded"
          @click="isExpanded = true"
          class="inline-flex items-center gap-1.5 px-3.5 py-2 bg-white text-gray-700 shadow-border rounded text-[13px] font-medium font-[inherit] cursor-pointer transition-all duration-200 hover:bg-gray-50 hover:text-gray-900"
        >
          <LucideIcon name="Settings2" size="14" />
          <span>高级选项</span>
          <LucideIcon name="ChevronDown" size="14" />
        </button>

        <!-- 高级选项内容 -->
        <div v-show="isExpanded" class="mt-4">
          <div class="h-px bg-gray-200 mb-4"></div>

          <!-- 完整频率选择器（包含隐藏的选项） -->
          <div v-if="hasHiddenOptions" class="mb-4">
            <div class="text-[13px] font-medium text-gray-600 mb-2.5">更多选项：</div>
            <div class="flex flex-wrap gap-2">
              <div
                v-for="freq in hiddenFrequencyOptions"
                :key="freq.value"
                class="inline-flex items-center gap-1.5 px-3 py-2 rounded text-xs font-medium cursor-pointer transition-all duration-200"
                :class="currentFrequency === freq.value
                  ? 'bg-gray-900 text-white ring-1 ring-inset ring-gray-900'
                  : 'bg-white text-gray-600 ring-1 ring-inset ring-gray-200 hover:ring-gray-400 hover:text-gray-900 hover:bg-gray-50'"
                @click="selectFrequency(freq.value)"
              >
                <LucideIcon :name="getFrequencyIcon(freq.value)" size="12" />
                {{ freq.label }}
              </div>
            </div>
          </div>

          <!-- 详细配置区域 -->
          <div v-if="currentFrequency === 'INTERVAL'" class="bg-white rounded-md shadow-card p-4 mb-4">
            <div class="flex items-center gap-2.5 mb-3">
              <span class="text-[13px] font-medium text-gray-700 whitespace-nowrap">间隔：</span>
              <div class="w-28">
                <GInputNumber
                  v-model="intervalMinutes"
                  :min="1"
                  :max="60"
                  :step="1"
                  @change="updateCronFromInterval"
                />
              </div>
              <span class="text-[13px] text-gray-500">分钟</span>
            </div>
            <div class="flex flex-wrap gap-2">
              <GTag
                v-for="min in [5, 15, 30]"
                :key="min"
                :type="intervalMinutes === min ? 'blue' : 'info'"
                class="cursor-pointer select-none"
                @click="setIntervalMinutes(min)"
              >
                每{{ min }}分钟
              </GTag>
            </div>
          </div>

          <div v-else-if="currentFrequency === 'DAILY'" class="bg-white rounded-md shadow-card p-4 mb-4">
            <div class="flex items-center gap-2.5">
              <span class="text-[13px] font-medium text-gray-700 whitespace-nowrap">执行时间：</span>
              <div class="w-32">
                <GInput
                  v-model="dailyTime"
                  type="time"
                  size="small"
                  placeholder="选择时间"
                  @change="updateCronFromDaily"
                />
              </div>
            </div>
          </div>

          <div v-else-if="currentFrequency === 'WEEKLY'" class="bg-white rounded-md shadow-card p-4 mb-4">
            <div class="flex items-center gap-2.5">
              <span class="text-[13px] font-medium text-gray-700 whitespace-nowrap">执行时间：</span>
              <div class="w-[100px]">
                <GSelect
                  v-model="weeklyDay"
                  :options="WEEK_DAYS"
                  placeholder="星期"
                  size="small"
                />
              </div>
              <div class="w-32">
                <GInput
                  v-model="weeklyTime"
                  type="time"
                  size="small"
                  placeholder="时间"
                  @change="updateCronFromWeekly"
                />
              </div>
            </div>
          </div>

          <div v-else-if="currentFrequency === 'CUSTOM'" class="bg-white rounded-md shadow-card p-4 mb-4">
            <div v-show="showCronBuilder" class="mt-1">
              <GTabs
                v-model="builderTab"
                :tabs="[
                  { name: 'minute', label: '分钟' },
                  { name: 'hour', label: '小时' },
                  { name: 'day', label: '每天' },
                  { name: 'week', label: '每周' }
                ]"
                @change="buildCronFromBuilder"
              >
                <div v-if="builderTab === 'minute'">
                  <GRadioGroup v-model="builder.everyNMinutes" @change="buildCronFromBuilder">
                    <GRadio :value="1" label="每分钟" />
                    <GRadio :value="5" label="每 5 分" />
                    <GRadio :value="10" label="每 10 分" />
                    <GRadio :value="15" label="每 15 分" />
                    <GRadio :value="30" label="每 30 分" />
                  </GRadioGroup>
                </div>
                <div v-else-if="builderTab === 'hour'">
                  <GRadioGroup v-model="builder.everyNHours" @change="buildCronFromBuilder">
                    <GRadio :value="1" label="每小时" />
                    <GRadio :value="2" label="每 2 小时" />
                    <GRadio :value="4" label="每 4 小时" />
                    <GRadio :value="6" label="每 6 小时" />
                    <GRadio :value="12" label="每 12 小时" />
                  </GRadioGroup>
                </div>
                <div v-else-if="builderTab === 'day'">
                  <div class="flex items-center">
                    <div class="w-32">
                      <GInput
                        v-model="builder.dailyTime"
                        type="time"
                        size="small"
                        placeholder="时间"
                        @change="buildCronFromBuilder"
                      />
                    </div>
                  </div>
                </div>
                <div v-else-if="builderTab === 'week'">
                  <div class="flex items-center gap-2">
                    <div class="w-[90px]">
                      <GSelect
                        v-model="builder.weeklyDay"
                        :options="WEEK_DAYS"
                        size="small"
                      />
                    </div>
                    <div class="w-32">
                      <GInput
                        v-model="builder.dailyTime"
                        type="time"
                        size="small"
                        placeholder="时间"
                        @change="buildCronFromBuilder"
                      />
                    </div>
                  </div>
                </div>
              </GTabs>
            </div>
          </div>

          <!-- 收起按钮 -->
          <button
            @click="isExpanded = false"
            class="inline-flex items-center gap-1.5 px-3.5 py-2 bg-white text-gray-700 shadow-border rounded text-[13px] font-medium font-[inherit] cursor-pointer transition-all duration-200 hover:bg-gray-50 hover:text-gray-900"
          >
            <LucideIcon name="ChevronUp" size="14" />
            <span>收起</span>
          </button>
        </div>
      </div>
    </template>

    <!-- 完整模式 -->
    <template v-else>
      <!-- 完整选择器 -->
      <div
        class="flex gap-3 my-4"
        :class="{ 'opacity-50 pointer-events-none': !enabledLocal && showSwitch }"
      >
        <div
          v-for="freq in frequencyOptions"
          :key="freq.value"
          class="flex-1 px-4 py-3.5 rounded-md text-center cursor-pointer transition-all duration-200 text-sm font-medium"
          :class="currentFrequency === freq.value
            ? 'bg-gray-900 text-white shadow-card'
            : 'bg-white text-gray-600 shadow-card hover:bg-gray-50 hover:text-gray-900 hover:-translate-y-px'"
          @click="selectFrequency(freq.value)"
        >
          {{ freq.label }}
        </div>
      </div>

      <!-- 详细配置区域 -->
      <div v-if="currentFrequency === 'INTERVAL'" class="bg-white rounded-md shadow-card p-5 mt-4">
        <div class="flex items-center gap-3 mb-4">
          <div class="w-32">
            <GInputNumber
              v-model="intervalMinutes"
              :min="1"
              :max="60"
              :step="1"
              @change="updateCronFromInterval"
            />
          </div>
          <span class="text-sm text-gray-600 font-medium">分钟</span>
        </div>
        <div class="flex flex-wrap gap-2.5">
          <GTag
            v-for="min in [5, 15, 30]"
            :key="min"
            :type="intervalMinutes === min ? 'blue' : 'info'"
            class="cursor-pointer select-none"
            @click="setIntervalMinutes(min)"
          >
            每{{ min }}分钟
          </GTag>
        </div>
      </div>

      <!-- 其他详细配置... -->
      <!-- 保留原有的完整配置 -->
    </template>
  </div>
</template>

<script setup>
import { ref, computed, watch, onMounted } from 'vue'
import LucideIcon from '@/components/LucideIcon'
import { GButton, GInput, GSelect, GInputNumber, GSwitch, GTag, GTabs, GRadioGroup, GRadio } from '@/components/ui'
import {
  FREQUENCY_TYPES,
  WEEK_DAYS,
  validateCron,
  frequencyToCron,
  cronToFrequency,
  describeCron,
  getNextRunTime,
  buildCronFromBuilder as buildCron
} from '@/utils/cron'

const props = defineProps({
  modelValue: { type: String, default: '' },
  frequency: { type: String, default: 'DAILY' },
  showInterval: { type: Boolean, default: true },
  showSwitch: { type: Boolean, default: false },
  scheduleEnabled: { type: Boolean, default: true },
  compact: { type: Boolean, default: false },
  defaultExpanded: { type: Boolean, default: false }
})

const emit = defineEmits([
  'update:modelValue',
  'update:frequency',
  'update:scheduleEnabled'
])

// 常用频率选项
const COMMON_FREQUENCIES = ['HOURLY', 'DAILY', 'WEEKLY', 'CUSTOM']

// 是否启用紧凑模式
const isCompact = computed(() => props.compact)

// 展开状态
const isExpanded = ref(props.defaultExpanded)

// 计算可见的频率选项（紧凑模式下只显示常用）
const visibleFrequencyOptions = computed(() => {
  let options = FREQUENCY_TYPES.filter(f => COMMON_FREQUENCIES.includes(f.value))
  
  // 根据 showInterval 决定是否显示 INTERVAL
  if (props.showInterval) {
    const intervalOption = FREQUENCY_TYPES.find(f => f.value === 'INTERVAL')
    if (intervalOption) {
      options.unshift(intervalOption)
    }
  }
  
  return options
})

// 隐藏的频率选项（在高级选项中显示）
const hiddenFrequencyOptions = computed(() => {
  const allOptions = FREQUENCY_TYPES.filter(f => {
    // 排除已显示的常用选项
    const isCommon = COMMON_FREQUENCIES.includes(f.value)
    const isInterval = f.value === 'INTERVAL'
    // INTERVAL 根据 showInterval 决定是否隐藏
    if (isInterval) return !props.showInterval
    return !isCommon
  })
  return allOptions
})

// 是否有隐藏选项
const hasHiddenOptions = computed(() => hiddenFrequencyOptions.value.length > 0)

// 状态
const enabledLocal = ref(props.scheduleEnabled)
const currentFrequency = ref(props.frequency)
const cronExpression = ref(props.modelValue)

// 配置值
const intervalMinutes = ref(30)
const dailyTime = ref('02:00')
const weeklyDay = ref(1)
const weeklyTime = ref('02:00')

const cronError = ref('')
const showCronBuilder = ref(false)
const builderTab = ref('day')
const builder = ref({
  mode: 'day',
  everyNMinutes: 5,
  everyNHours: 1,
  dailyTime: '02:00',
  weeklyDay: 1
})

// 计算属性
const cronDescription = computed(() => {
  return describeCron(cronExpression.value)
})

const nextRunTime = computed(() => {
  if (!cronExpression.value || !currentFrequency.value || currentFrequency.value === 'CUSTOM') {
    return null
  }
  return getNextRunTime(cronExpression.value)
})

// 获取频率图标
function getFrequencyIcon(freq) {
  const icons = {
    INTERVAL: 'Timer',
    HOURLY: 'Clock',
    DAILY: 'Calendar',
    WEEKLY: 'CalendarDays',
    CUSTOM: 'Settings'
  }
  return icons[freq] || 'Clock'
}

// 监听外部值变化
watch(() => props.modelValue, (newVal) => {
  if (newVal !== cronExpression.value) {
    cronExpression.value = newVal
    syncFrequencyFromCron()
  }
})

watch(() => props.frequency, (newVal) => {
  if (newVal !== currentFrequency.value) {
    currentFrequency.value = newVal
  }
})

watch(() => props.scheduleEnabled, (newVal) => {
  enabledLocal.value = newVal
})

// 初始化
onMounted(() => {
  syncFrequencyFromCron()
  if (cronExpression.value) {
    updateAllFromCron()
  } else {
    updateCronFromFrequency()
  }
})

// 同步频率
function syncFrequencyFromCron() {
  if (cronExpression.value) {
    const { frequency } = cronToFrequency(cronExpression.value)
    if (frequency !== currentFrequency.value && 
        ['INTERVAL', 'HOURLY', 'DAILY', 'WEEKLY'].includes(frequency)) {
      currentFrequency.value = frequency
      emit('update:frequency', frequency)
    }
  }
}

// 从 Cron 更新所有配置
function updateAllFromCron() {
  const { frequency, options } = cronToFrequency(cronExpression.value)
  
  if (frequency === 'INTERVAL') {
    intervalMinutes.value = options.intervalMinutes || 30
  } else if (frequency === 'DAILY') {
    dailyTime.value = `${String(options.dailyHour || 2).padStart(2, '0')}:${String(options.dailyMinute || 0).padStart(2, '0')}`
  } else if (frequency === 'WEEKLY') {
    weeklyDay.value = options.weeklyDay || 1
    weeklyTime.value = `${String(options.dailyHour || 2).padStart(2, '0')}:${String(options.dailyMinute || 0).padStart(2, '0')}`
  }
  
  builder.value.dailyTime = dailyTime.value
  builder.value.weeklyDay = weeklyDay.value
}

// 选择频率
function selectFrequency(freq) {
  currentFrequency.value = freq
  emit('update:frequency', freq)
  updateCronFromFrequency()
  
  // 展开高级选项以显示详细配置
  if (isCompact.value && freq !== 'CUSTOM') {
    isExpanded.value = true
  }
}

// 更新 Cron
function updateCronFromFrequency() {
  switch (currentFrequency.value) {
    case 'INTERVAL':
      updateCronFromInterval()
      break
    case 'HOURLY':
      updateCronFromHourly()
      break
    case 'DAILY':
      updateCronFromDaily()
      break
    case 'WEEKLY':
      updateCronFromWeekly()
      break
  }
}

function updateCronFromInterval() {
  const cron = frequencyToCron('INTERVAL', { intervalMinutes: intervalMinutes.value })
  cronExpression.value = cron
  emit('update:modelValue', cron)
  validateAndEmit()
}

function updateCronFromHourly() {
  const cron = frequencyToCron('HOURLY')
  cronExpression.value = cron
  emit('update:modelValue', cron)
  validateAndEmit()
}

function updateCronFromDaily() {
  const [hour, minute] = dailyTime.value.split(':').map(n => parseInt(n) || 0)
  const cron = frequencyToCron('DAILY', { dailyHour: hour, dailyMinute: minute })
  cronExpression.value = cron
  emit('update:modelValue', cron)
  validateAndEmit()
}

function updateCronFromWeekly() {
  const [hour, minute] = weeklyTime.value.split(':').map(n => parseInt(n) || 0)
  const cron = frequencyToCron('WEEKLY', { weeklyDay: weeklyDay.value, dailyHour: hour, dailyMinute: minute })
  cronExpression.value = cron
  emit('update:modelValue', cron)
  validateAndEmit()
}

function setIntervalMinutes(min) {
  intervalMinutes.value = min
  updateCronFromInterval()
}

function validateAndEmit() {
  const result = validateCron(cronExpression.value)
  cronError.value = result.valid ? '' : result.error
  
  if (result.valid) {
    emit('update:modelValue', cronExpression.value)
    syncFrequencyFromCron()
  }
}

function buildCronFromBuilder() {
  builder.value.mode = builderTab.value
  const cron = buildCron(builder.value)
  cronExpression.value = cron
  emit('update:modelValue', cron)
  validateAndEmit()
}

function handleEnabledChange(value) {
  emit('update:scheduleEnabled', value)
}
</script>
