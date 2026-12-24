<template>
  <div class="space-y-6">
    <!-- Page Header -->
    <div class="flex flex-col gap-4 md:flex-row md:items-center md:justify-between">
      <div class="flex items-center gap-4">
        <div class="flex h-12 w-12 shrink-0 items-center justify-center rounded-md bg-gray-900 text-white">
          <LucideIcon name="Search" :size="24" />
        </div>
        <div>
          <h1 class="text-2xl font-semibold tracking-heading text-gray-900">在线搜索</h1>
          <p class="mt-1 text-sm text-gray-500">UAA 按需入库与 reader 书源引擎，两条链路并列、互不回退</p>
        </div>
      </div>
      <div class="flex flex-wrap items-center gap-2">
        <router-link :to="{ name: 'ReaderSources' }"><GButton icon="Library">书源管理</GButton></router-link>
        <router-link :to="{ name: 'ReaderDebug' }"><GButton icon="Bug">书源调试</GButton></router-link>
      </div>
    </div>

    <GTabs
      v-model="activeTab"
      :tabs="[
        { label: 'UAA 在线阅读', name: 'uaa' },
        { label: '书源搜索（reader 引擎）', name: 'reader' }
      ]"
    >
      <div v-if="activeTab === 'uaa'" class="min-w-0">
        <UaaOnlineSearch />
      </div>
      <div v-else-if="activeTab === 'reader'" class="min-w-0">
        <ReaderSourceSearch />
      </div>
    </GTabs>
  </div>
</template>

<script setup>
import { ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import LucideIcon from '@/components/LucideIcon'
import { GButton, GTabs } from '@/components/ui'
import UaaOnlineSearch from '@/components/reader/UaaOnlineSearch.vue'
import ReaderSourceSearch from '@/components/reader/ReaderSourceSearch.vue'

const route = useRoute()
const router = useRouter()
const activeTab = ref(route.query.tab === 'reader' ? 'reader' : 'uaa')

// 页签写进 query，便于直接分享 /online-search?tab=reader
watch(activeTab, (tab) => {
  router.replace({ query: { ...route.query, tab } })
})
</script>
