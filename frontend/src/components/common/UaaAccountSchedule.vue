<template>
  <div v-if="info" class="mt-1.5 min-w-0 text-xs leading-5 text-gray-600 tabular-nums">
    <div v-if="info.accounts != null" class="font-medium text-gray-900">
      {{ info.activeCount }} 个账户 · 待完成 {{ info.pendingChapters }} 章
      <div>本次已存 {{ info.savedChapters }} 章 · 连续完成至第 {{ info.completedPrefix }} 章</div>
    </div>
    <div v-for="(row, i) in info.accounts ?? [info]" :key="i" class="break-all">
      <span class="font-medium text-gray-900">{{ row.label || 'UAA 账户' }}</span>
      · {{ row.todayRemaining == null ? '不限额' : `余 ${row.todayRemaining}/${row.dailyChapterLimit} 章` }}
      · {{ status(row) }}
      <span v-if="row.tasks > 1"> · {{ row.tasks }} 个任务共用</span>
    </div>
  </div>
</template>

<script setup>
defineProps({ info: { type: Object, default: null } })
const status = row => ({
  WAITING: `正文排队第 ${row.position} 位`,
  INTERVAL: '等待正文间隔',
  READING: '正在获取正文',
  ASSIGNED: '已分配'
}[row.state] || '已分配')
</script>
