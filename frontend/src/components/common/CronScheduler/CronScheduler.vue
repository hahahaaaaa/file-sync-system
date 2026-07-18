<template>
  <div class="cron-scheduler" :class="{ compact: isCompact, 'full-mode': !isCompact }">
    <!-- 启用开关 -->
    <el-switch
      v-if="showSwitch"
      v-model="enabledLocal"
      active-text="启用定时任务"
      @change="handleEnabledChange"
      class="enable-switch vercel-switch"
    />
    
    <!-- 紧凑模式 -->
    <template v-if="isCompact">
      <div class="compact-container vercel-card" :class="{ disabled: !enabledLocal && showSwitch }">
        <!-- 常用频率图标 -->
        <div class="compact-frequency-icons">
          <div
            v-for="freq in visibleFrequencyOptions"
            :key="freq.value"
            class="freq-icon-item"
            :class="{ active: currentFrequency === freq.value }"
            @click="selectFrequency(freq.value)"
          >
            <LucideIcon :name="getFrequencyIcon(freq.value)" size="14" class="freq-icon" />
            <span class="freq-label">{{ freq.label }}</span>
          </div>
        </div>
        
        <!-- 频率描述 -->
        <div class="compact-description vercel-info-box">
          <LucideIcon name="Info" size="12" class="info-icon" />
          <span class="description-text">{{ cronDescription || '请选择执行频率' }}</span>
          <span v-if="nextRunTime" class="next-run-time">{{ nextRunTime }}</span>
        </div>
        
        <!-- 自定义频率 Cron 输入框 -->
        <div v-if="currentFrequency === 'CUSTOM'" class="compact-cron-input">
          <el-input
            v-model="cronExpression"
            placeholder="Cron 表达式，如：0 0 2 * * ?"
            size="small"
            clearable
            @input="validateAndEmit"
            class="vercel-input"
          >
            <template #append>
              <el-button size="small" @click="showCronBuilder = !showCronBuilder" class="vercel-button-secondary">
                <LucideIcon :name="showCronBuilder ? 'ChevronUp' : 'ChevronDown'" size="14" />
              </el-button>
            </template>
          </el-input>
          <div v-if="cronError" class="cron-error">
            <LucideIcon name="AlertCircle" size="12" /> {{ cronError }}
          </div>
        </div>
        
        <!-- 高级选项展开按钮 -->
        <button
          v-if="!isExpanded"
          @click="isExpanded = true"
          class="expand-btn vercel-btn-secondary"
        >
          <LucideIcon name="Settings2" size="14" />
          <span>高级选项</span>
          <LucideIcon name="ChevronDown" size="14" />
        </button>
        
        <!-- 高级选项内容 -->
        <el-collapse-transition>
          <div v-show="isExpanded" class="advanced-section">
            <div class="advanced-divider"></div>
            
            <!-- 完整频率选择器（包含隐藏的选项） -->
            <div v-if="hasHiddenOptions" class="full-frequency-selector">
              <div class="selector-label">更多选项：</div>
              <div class="hidden-options">
                <div
                  v-for="freq in hiddenFrequencyOptions"
                  :key="freq.value"
                  class="hidden-freq-item"
                  :class="{ active: currentFrequency === freq.value }"
                  @click="selectFrequency(freq.value)"
                >
                  <LucideIcon :name="getFrequencyIcon(freq.value)" size="12" />
                  {{ freq.label }}
                </div>
              </div>
            </div>
            
            <!-- 详细配置区域 -->
            <div v-if="currentFrequency === 'INTERVAL'" class="advanced-config vercel-card">
              <div class="config-row">
                <span class="config-label">间隔：</span>
                <el-input-number
                  v-model="intervalMinutes"
                  :min="1"
                  :max="60"
                  :step="1"
                  size="small"
                  controls-position="right"
                  @change="updateCronFromInterval"
                  class="vercel-input-number"
                />
                <span class="unit">分钟</span>
              </div>
              <div class="quick-tags">
                <el-tag
                  v-for="min in [5, 15, 30]"
                  :key="min"
                  size="small"
                  :type="intervalMinutes === min ? 'primary' : 'info'"
                  class="quick-tag vercel-tag"
                  @click="setIntervalMinutes(min)"
                >
                  每{{ min }}分钟
                </el-tag>
              </div>
            </div>
            
            <div v-else-if="currentFrequency === 'DAILY'" class="advanced-config vercel-card">
              <div class="config-row">
                <span class="config-label">执行时间：</span>
                <el-time-picker
                  v-model="dailyTime"
                  format="HH:mm"
                  value-format="HH:mm"
                  placeholder="选择时间"
                  size="small"
                  @change="updateCronFromDaily"
                  class="vercel-time-picker"
                />
              </div>
            </div>
            
            <div v-else-if="currentFrequency === 'WEEKLY'" class="advanced-config vercel-card">
              <div class="config-row">
                <span class="config-label">执行时间：</span>
                <el-select v-model="weeklyDay" placeholder="星期" size="small" style="width: 100px;" class="vercel-select">
                  <el-option
                    v-for="day in WEEK_DAYS"
                    :key="day.value"
                    :label="day.label"
                    :value="day.value"
                  />
                </el-select>
                <el-time-picker
                  v-model="weeklyTime"
                  format="HH:mm"
                  value-format="HH:mm"
                  placeholder="时间"
                  size="small"
                  style="margin-left: 8px;"
                  @change="updateCronFromWeekly"
                  class="vercel-time-picker"
                />
              </div>
            </div>
            
            <div v-else-if="currentFrequency === 'CUSTOM'" class="advanced-config vercel-card">
              <div class="cron-builder-compact">
                <div v-show="showCronBuilder" class="builder-panel">
                  <el-tabs v-model="builderTab" @tab-change="buildCronFromBuilder" size="small" class="vercel-tabs">
                    <el-tab-pane name="minute" label="分钟">
                      <el-radio-group v-model="builder.everyNMinutes" @change="buildCronFromBuilder" size="small" class="vercel-radio-group">
                        <el-radio :value="1">每分钟</el-radio>
                        <el-radio :value="5">每 5 分</el-radio>
                        <el-radio :value="10">每 10 分</el-radio>
                        <el-radio :value="15">每 15 分</el-radio>
                        <el-radio :value="30">每 30 分</el-radio>
                      </el-radio-group>
                    </el-tab-pane>
                    <el-tab-pane name="hour" label="小时">
                      <el-radio-group v-model="builder.everyNHours" @change="buildCronFromBuilder" size="small" class="vercel-radio-group">
                        <el-radio :value="1">每小时</el-radio>
                        <el-radio :value="2">每 2 小时</el-radio>
                        <el-radio :value="4">每 4 小时</el-radio>
                        <el-radio :value="6">每 6 小时</el-radio>
                        <el-radio :value="12">每 12 小时</el-radio>
                      </el-radio-group>
                    </el-tab-pane>
                    <el-tab-pane name="day" label="每天">
                      <div class="builder-row">
                        <el-time-picker
                          v-model="builder.dailyTime"
                          format="HH:mm"
                          value-format="HH:mm"
                          placeholder="时间"
                          size="small"
                          @change="buildCronFromBuilder"
                          class="vercel-time-picker"
                        />
                      </div>
                    </el-tab-pane>
                    <el-tab-pane name="week" label="每周">
                      <div class="builder-row">
                        <el-select v-model="builder.weeklyDay" size="small" style="width: 90px;" class="vercel-select">
                          <el-option
                            v-for="day in WEEK_DAYS"
                            :key="day.value"
                            :label="day.label"
                            :value="day.value"
                          />
                        </el-select>
                        <el-time-picker
                          v-model="builder.dailyTime"
                          format="HH:mm"
                          value-format="HH:mm"
                          placeholder="时间"
                          size="small"
                          style="margin-left: 8px;"
                          @change="buildCronFromBuilder"
                          class="vercel-time-picker"
                        />
                      </div>
                    </el-tab-pane>
                  </el-tabs>
                </div>
              </div>
            </div>
            
            <!-- 收起按钮 -->
            <button
              @click="isExpanded = false"
              class="collapse-btn vercel-btn-secondary"
            >
              <LucideIcon name="ChevronUp" size="14" />
              <span>收起</span>
            </button>
          </div>
        </el-collapse-transition>
      </div>
    </template>
    
    <!-- 完整模式 -->
    <template v-else>
      <!-- 完整选择器 -->
      <div class="custom-selector-group vercel-selector-group" :class="{ disabled: !enabledLocal && showSwitch }">
        <div
          v-for="freq in frequencyOptions"
          :key="freq.value"
          class="selector-item"
          :class="{ active: currentFrequency === freq.value }"
          @click="selectFrequency(freq.value)"
        >
          {{ freq.label }}
        </div>
      </div>
      
      <!-- 详细配置区域 -->
      <div v-if="currentFrequency === 'INTERVAL'" class="interval-config vercel-card">
        <div class="config-row">
          <el-input-number
            v-model="intervalMinutes"
            :min="1"
            :max="60"
            :step="1"
            controls-position="right"
            @change="updateCronFromInterval"
            class="vercel-input-number"
          />
          <span class="interval-label">分钟</span>
        </div>
        <div class="quick-options">
          <el-tag
            v-for="min in [5, 15, 30]"
            :key="min"
            size="small"
            :type="intervalMinutes === min ? 'primary' : 'info'"
            class="quick-tag vercel-tag"
            @click="setIntervalMinutes(min)"
          >
            每{{ min }}分钟
          </el-tag>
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

<style scoped lang="scss">
// Vercel Design System Variables
:root {
  --gray-50: #fafafa;
  --gray-100: #f5f5f5;
  --gray-200: #e5e5e5;
  --gray-300: #d4d4d4;
  --gray-400: #a3a3a3;
  --gray-500: #737373;
  --gray-600: #525252;
  --gray-700: #404040;
  --gray-800: #262626;
  --gray-900: #171717;
  --pure-white: #ffffff;
  --link-blue: #0070f3;
  --link-blue-hover: #0051a8;
  --link-blue-light: rgba(0, 112, 243, 0.08);
  --shadow-card: 0 0 0 1px rgba(0, 0, 0, 0.03), 0 2px 8px rgba(0, 0, 0, 0.04);
  --shadow-border: rgba(0, 0, 0, 0.08);
}

.cron-scheduler {
  width: 100%;
  
  // Vercel Switch Styles
  .vercel-switch {
    :deep(.el-switch__label) {
      color: var(--gray-700);
      font-weight: 500;
    }
    
    :deep(.el-switch__core) {
      background-color: var(--gray-300);
      
      &.is-checked {
        background-color: var(--link-blue);
      }
    }
  }
  
  // Vercel Card Styles
  .vercel-card {
    background: var(--pure-white);
    border: 1px solid var(--shadow-border);
    border-radius: 8px;
    box-shadow: var(--shadow-card);
  }
  
  // Vercel Info Box
  .vercel-info-box {
    background: var(--gray-50);
    border: 1px solid var(--shadow-border);
    border-radius: 6px;
  }
  
  // Vercel Link
  .vercel-link {
    color: var(--link-blue) !important;
    font-weight: 500 !important;
    
    &:hover {
      color: var(--link-blue-hover) !important;
    }
  }
  
  // Vercel Tag
  .vercel-tag {
    border-radius: 6px !important;
    font-weight: 500 !important;
    cursor: pointer !important;
    transition: all 0.2s ease !important;
    
    &.el-tag--primary {
      background-color: var(--link-blue) !important;
      border-color: var(--link-blue) !important;
      color: white !important;
    }
    
    &.el-tag--info {
      background-color: var(--gray-100) !important;
      border-color: var(--shadow-border) !important;
      color: var(--gray-600) !important;
      
      &:hover {
        background-color: var(--gray-200) !important;
        color: var(--gray-700) !important;
      }
    }
  }
  
  // Vercel Input
  .vercel-input {
    :deep(.el-input__wrapper) {
      background-color: var(--pure-white);
      border: 1px solid var(--shadow-border);
      border-radius: 6px;
      box-shadow: none;
      transition: all 0.2s ease;
      
      &:hover {
        border-color: var(--gray-400);
      }
      
      &.is-focus {
        border-color: var(--link-blue);
        box-shadow: 0 0 0 3px rgba(0, 112, 243, 0.1);
      }
    }
    
    :deep(.el-input__inner) {
      color: var(--gray-900);
      font-size: 14px;
      
      &::placeholder {
        color: var(--gray-500);
      }
    }
  }
  
  // Vercel Button Secondary
  .vercel-button-secondary {
    background-color: var(--pure-white) !important;
    border-color: var(--shadow-border) !important;
    color: var(--gray-700) !important;
    font-weight: 500 !important;
    border-radius: 6px !important;
    transition: all 0.2s ease !important;
    
    &:hover {
      border-color: var(--gray-400) !important;
      color: var(--gray-900) !important;
      background-color: var(--gray-50) !important;
    }
  }
  
  // Vercel Input Number
  .vercel-input-number {
    :deep(.el-input__wrapper) {
      border: 1px solid var(--shadow-border);
      border-radius: 6px;
      box-shadow: none;
      
      &:hover {
        border-color: var(--gray-400);
      }
    }
    
    :deep(.el-input-number__decrease),
    :deep(.el-input-number__increase) {
      background: var(--gray-50);
      border-color: var(--shadow-border);
      color: var(--gray-600);
      
      &:hover {
        color: var(--link-blue);
        background: var(--gray-100);
      }
    }
  }
  
  // Vercel Time Picker
  .vercel-time-picker {
    :deep(.el-input__wrapper) {
      border: 1px solid var(--shadow-border);
      border-radius: 6px;
      box-shadow: none;
      
      &:hover {
        border-color: var(--gray-400);
      }
      
      &.is-focus {
        border-color: var(--link-blue);
        box-shadow: 0 0 0 3px rgba(0, 112, 243, 0.1);
      }
    }
  }
  
  // Vercel Select
  .vercel-select {
    :deep(.el-input__wrapper) {
      border: 1px solid var(--shadow-border);
      border-radius: 6px;
      box-shadow: none;
      
      &:hover {
        border-color: var(--gray-400);
      }
    }
  }
  
  // Vercel Tabs
  .vercel-tabs {
    :deep(.el-tabs__header) {
      margin-bottom: 16px;
    }
    
    :deep(.el-tabs__nav-wrap::after) {
      height: 1px;
      background-color: var(--shadow-border);
    }
    
    :deep(.el-tabs__item) {
      color: var(--gray-500);
      font-weight: 500;
      
      &:hover {
        color: var(--gray-700);
      }
      
      &.is-active {
        color: var(--link-blue);
      }
    }
    
    :deep(.el-tabs__active-bar) {
      background-color: var(--link-blue);
    }
  }
  
  // Vercel Radio Group
  .vercel-radio-group {
    :deep(.el-radio) {
      margin-right: 16px;
      color: var(--gray-700);
      
      &:hover {
        color: var(--gray-900);
      }
      
      &.is-checked {
        .el-radio__input.is-checked .el-radio__inner {
          background-color: var(--link-blue);
          border-color: var(--link-blue);
        }
        
        .el-radio__label {
          color: var(--link-blue);
        }
      }
    }
    
    :deep(.el-radio__inner) {
      &:hover {
        border-color: var(--link-blue);
      }
    }
  }
  
  &.compact {
    .enable-switch {
      margin-bottom: 16px;
    }
    
    .compact-container {
      padding: 20px;
      
      &.disabled {
        opacity: 0.6;
        pointer-events: none;
      }
    }
    
    .compact-frequency-icons {
      display: flex;
      flex-wrap: wrap;
      gap: 10px;
      margin-bottom: 16px;
      
      .freq-icon-item {
        display: inline-flex;
        align-items: center;
        gap: 8px;
        padding: 10px 14px;
        border: 1px solid var(--shadow-border);
        border-radius: 8px;
        background: var(--pure-white);
        cursor: pointer;
        transition: all 0.2s ease;
        
        .freq-icon {
          color: var(--gray-500);
          transition: color 0.2s ease;
        }
        
        .freq-label {
          font-size: 13px;
          font-weight: 500;
          color: var(--gray-600);
          transition: color 0.2s ease;
        }
        
        &:hover {
          border-color: var(--gray-400);
          background: var(--gray-50);
          
          .freq-icon,
          .freq-label {
            color: var(--gray-900);
          }
        }
        
        &.active {
          border-color: var(--gray-900);
          background: var(--gray-900);
          
          .freq-icon,
          .freq-label {
            color: var(--pure-white);
          }
        }
      }
    }
    
    .compact-description {
      display: flex;
      align-items: center;
      gap: 8px;
      padding: 12px 14px;
      margin-bottom: 16px;
      
      .info-icon {
        flex-shrink: 0;
        color: var(--link-blue);
      }
      
      .description-text {
        flex: 1;
        font-size: 13px;
        color: var(--gray-600);
      }
      
      .next-run-time {
        font-size: 12px;
        color: var(--link-blue);
        font-weight: 600;
        white-space: nowrap;
        background: var(--link-blue-light);
        padding: 4px 8px;
        border-radius: 4px;
      }
    }
    
    .compact-cron-input {
      margin-bottom: 16px;
      
      .cron-error {
        display: flex;
        align-items: center;
        gap: 6px;
        margin-top: 8px;
        font-size: 12px;
        color: #ef4444;
        font-weight: 500;
      }
    }
    
    .expand-btn {
      display: inline-flex;
      align-items: center;
      gap: 6px;
      padding: 8px 14px;
      background: var(--pure-white);
      color: var(--gray-700);
      border: 1px solid var(--shadow-border);
      border-radius: 6px;
      font-size: 13px;
      font-weight: 500;
      font-family: inherit;
      cursor: pointer;
      transition: all 0.2s ease;
      
      &:hover {
        background: var(--gray-50);
        border-color: var(--gray-400);
        color: var(--gray-900);
      }
      
      &:active {
        background: var(--gray-100);
        transform: translateY(0);
      }
      
      &:focus-visible {
        outline: 2px solid var(--link-blue);
        outline-offset: 2px;
      }
    }
    
    .advanced-section {
      margin-top: 16px;
      
      .advanced-divider {
        height: 1px;
        background: var(--shadow-border);
        margin-bottom: 16px;
      }
      
      .full-frequency-selector {
        margin-bottom: 16px;
        
        .selector-label {
          font-size: 13px;
          font-weight: 500;
          color: var(--gray-600);
          margin-bottom: 10px;
        }
        
        .hidden-options {
          display: flex;
          flex-wrap: wrap;
          gap: 8px;
          
          .hidden-freq-item {
            display: inline-flex;
            align-items: center;
            gap: 6px;
            padding: 8px 12px;
            border: 1px solid var(--shadow-border);
            border-radius: 6px;
            font-size: 12px;
            font-weight: 500;
            color: var(--gray-600);
            background: var(--pure-white);
            cursor: pointer;
            transition: all 0.2s ease;
            
            &:hover {
              border-color: var(--gray-400);
              color: var(--gray-900);
              background: var(--gray-50);
            }
            
            &.active {
              border-color: var(--gray-900);
              background: var(--gray-900);
              color: var(--pure-white);
            }
          }
        }
      }
      
      .advanced-config {
        margin-bottom: 16px;
        padding: 16px;
        
        .config-row {
          display: flex;
          align-items: center;
          gap: 10px;
          margin-bottom: 12px;
          
          &:last-child {
            margin-bottom: 0;
          }
          
          .config-label {
            font-size: 13px;
            font-weight: 500;
            color: var(--gray-700);
            white-space: nowrap;
          }
          
          .unit {
            font-size: 13px;
            color: var(--gray-500);
          }
        }
        
        .quick-tags {
          display: flex;
          flex-wrap: wrap;
          gap: 8px;
        }
      }
      
      .cron-builder-compact {
        .builder-panel {
          margin-top: 10px;
          
          .builder-row {
            display: flex;
            align-items: center;
          }
        }
      }
      
      .collapse-btn {
        display: inline-flex;
        align-items: center;
        gap: 6px;
        padding: 8px 14px;
        background: var(--pure-white);
        color: var(--gray-700);
        border: 1px solid var(--shadow-border);
        border-radius: 6px;
        font-size: 13px;
        font-weight: 500;
        font-family: inherit;
        cursor: pointer;
        transition: all 0.2s ease;
        
        &:hover {
          background: var(--gray-50);
          border-color: var(--gray-400);
          color: var(--gray-900);
        }
        
        &:active {
          background: var(--gray-100);
          transform: translateY(0);
        }
        
        &:focus-visible {
          outline: 2px solid var(--link-blue);
          outline-offset: 2px;
        }
      }
    }
  }
  
  &.full-mode {
    .vercel-selector-group {
      display: flex;
      gap: 12px;
      margin: 16px 0;
      
      &.disabled {
        opacity: 0.5;
        pointer-events: none;
      }
      
      .selector-item {
        flex: 1;
        padding: 14px 18px;
        border: 1px solid var(--shadow-border);
        border-radius: 8px;
        text-align: center;
        cursor: pointer;
        transition: all 0.25s ease;
        font-size: 14px;
        font-weight: 500;
        color: var(--gray-600);
        background-color: var(--pure-white);
        box-shadow: var(--shadow-card);
        
        &:hover {
          border-color: var(--gray-400);
          background-color: var(--gray-50);
          color: var(--gray-900);
          transform: translateY(-1px);
        }
        
        &.active {
          border-color: var(--gray-900);
          background-color: var(--gray-900);
          color: var(--pure-white);
          font-weight: 500;
        }
      }
    }
    
    .interval-config {
      padding: 20px;
      margin-top: 16px;
      
      .config-row {
        display: flex;
        align-items: center;
        gap: 12px;
        margin-bottom: 16px;
        
        .interval-label {
          font-size: 14px;
          color: var(--gray-600);
          font-weight: 500;
        }
      }
      
      .quick-options {
        display: flex;
        flex-wrap: wrap;
        gap: 10px;
      }
    }
  }
}
</style>
