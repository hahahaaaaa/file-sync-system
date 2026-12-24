<template>
  <div class="space-y-6">
    <!-- 页头 -->
    <div>
      <h1 class="text-2xl font-semibold tracking-heading text-gray-900">Emby 工具</h1>
      <p class="text-sm text-gray-500 mt-1">媒体库管理与刮削工具</p>
    </div>

    <!-- 顶部配置区域 -->
    <div class="g-card p-5 space-y-4">
      <div class="flex items-center justify-between flex-wrap gap-3">
        <div class="flex items-center gap-3">
          <div class="w-9 h-9 rounded-md bg-info-light text-link flex items-center justify-center shrink-0">
            <Settings :size="20" />
          </div>
          <span class="text-base font-semibold tracking-tight16 text-gray-900">Emby 工具配置</span>
        </div>
        <div class="flex items-center gap-2 flex-wrap">
          <GButton icon="Users" @click="loadUsers" :loading="loadingUsers" :disabled="!form.embyAccountId || embyAccountOffline">加载用户</GButton>
          <GButton icon="FolderOpen" @click="loadLibraries" :loading="loadingLibraries" :disabled="!canLoadLibraries">加载媒体库</GButton>
        </div>
      </div>

      <div class="g-form-grid">
        <div>
          <label class="g-label">Emby账号</label>
          <GSelect
            v-model="form.embyAccountId"
            :options="embyAccounts.map((a) => ({ label: a.name, value: a.id }))"
            @change="handleAccountChange"
          />
        </div>
        <div>
          <label class="g-label">用户</label>
          <GSelect
            v-model="form.userId"
            :options="users.map((u) => ({ label: u.name || u.id, value: u.id }))"
            :disabled="users.length === 0"
          />
        </div>
        <div>
          <label class="g-label">媒体库(可选)</label>
          <GSelect
            v-model="form.libraryId"
            :options="libraries.map((l) => ({ label: l.name || l.id, value: l.id }))"
            clearable
            :disabled="libraries.length === 0"
          />
        </div>
        <div>
          <label class="g-label">类型</label>
          <GInput v-model="form.includeItemTypes" placeholder="Movie,Series,Episode" />
        </div>
        <div>
          <label class="g-label">排除路径包含</label>
          <GInput v-model="form.excludePathContains" placeholder="例如: a-动漫" clearable />
        </div>
      </div>

      <GAlert
        v-if="embyAccountOffline"
        type="error"
        :title="`当前Emby账号不可用：${selectedEmbyAccount?.name || selectedEmbyAccount?.id || ''}`"
      >
        <div v-if="selectedEmbyAccount?.errorMessage">{{ selectedEmbyAccount.errorMessage }}</div>
        <div v-else>账号状态为离线，请检查地址/API Key，或在系统设置中等待探测恢复。</div>
      </GAlert>
    </div>

    <!-- Tab 区域 -->
    <div class="g-card p-5">
      <GTabs
        v-model="activeTab"
        :tabs="[
          { label: '重复检测', name: 'duplicates' },
          { label: '名称路径校验', name: 'namePath' },
          { label: '刮削任务', name: 'scrapeTasks' },
          { label: '手动刮削', name: 'manualScrape' }
        ]"
      >
        <!-- 重复检测 -->
        <div v-show="activeTab === 'duplicates'">
          <div class="flex items-center justify-between flex-wrap gap-3 pb-4 mb-4 shadow-[0_1px_0_0_rgba(0,0,0,0.08)]">
            <div class="flex items-center gap-2 flex-wrap">
              <GButton type="primary" icon="Search" @click="searchDuplicates" :loading="loadingDuplicates" :disabled="!canSearch">查询重复</GButton>
              <GButton icon="Pencil" @click="openBatchScrapeFromDuplicates" :disabled="!canSearch || displayDuplicateGroups.length === 0">批量指定刮削名</GButton>
              <GButton icon="Trash2" @click="clearSavedDuplicates" :disabled="duplicateGroups.length === 0 && dupTotal === 0">清空结果</GButton>
            </div>
            <div class="flex items-center gap-3 flex-wrap">
              <div class="flex items-center gap-2">
                <GSwitch v-model="hideWhitelistedDuplicates" />
                <span class="text-sm text-gray-600">隐藏白名单</span>
              </div>
              <GButton size="small" icon="RefreshCw" @click="loadWhitelist" :loading="loadingWhitelist">刷新白名单</GButton>
            </div>
          </div>

          <!-- 重复检测列表 -->
          <div class="relative space-y-4">
            <div v-if="displayDuplicateGroups.length === 0 && !loadingDuplicates" class="flex flex-col items-center justify-center py-16 text-center">
              <div class="w-16 h-16 rounded-lg bg-info-light text-link flex items-center justify-center mb-4">
                <FileSearch :size="32" />
              </div>
              <div class="text-lg font-semibold text-gray-900 mb-1">暂无重复项目</div>
              <div class="text-sm text-gray-500">点击"查询重复"按钮开始检测</div>
            </div>

            <div v-for="group in displayDuplicateGroups" :key="group.name" class="g-card overflow-hidden">
              <div
                class="flex items-center justify-between gap-3 px-5 py-4 bg-gray-50 cursor-pointer hover:bg-gray-100 transition-colors shadow-[0_1px_0_0_rgba(0,0,0,0.08)] max-md:flex-col max-md:items-start"
                @click="toggleDuplicateGroup(group)"
              >
                <div class="flex items-center gap-3 flex-1 min-w-0">
                  <span
                    class="w-6 h-6 flex items-center justify-center text-gray-500 transition-transform duration-150 shrink-0"
                    :class="{ 'rotate-90': expandedDuplicateGroups[group.name] }"
                  >
                    <ChevronRight :size="18" />
                  </span>
                  <span class="font-semibold text-gray-900 truncate">{{ group.name }}</span>
                  <GTag type="danger" class="shrink-0">{{ group.count }} 个重复</GTag>
                </div>
                <div class="flex items-center gap-2 shrink-0 max-md:w-full max-md:justify-end" @click.stop>
                  <GButton size="small" :disabled="!group.items || group.items.length === 0" @click.stop="addGroupToWhitelist(group)">加入白名单</GButton>
                  <GButton size="small" type="danger" :disabled="!keepSelection[group.name]" @click.stop="deleteOthers(group)">删除其余</GButton>
                </div>
              </div>

              <div v-show="expandedDuplicateGroups[group.name]" class="p-4 space-y-2">
                <div
                  v-for="item in group.items"
                  :key="item.id"
                  class="group flex items-start gap-3 px-4 py-3 rounded-sm cursor-pointer transition-colors max-md:flex-col"
                  :class="keepSelection[group.name] === item.id ? 'bg-info-light/60 shadow-[0_0_0_1px_rgba(0,114,245,0.2)]' : 'hover:bg-gray-50'"
                  @click="keepSelection[group.name] = item.id"
                >
                  <div class="pt-0.5" @click.stop>
                    <GRadioGroup v-model="keepSelection[group.name]">
                      <GRadio :value="item.id" label="保留" />
                    </GRadioGroup>
                  </div>

                  <div class="flex-1 min-w-0 space-y-1">
                    <div class="flex items-center gap-2">
                      <GTag :type="item.type === 'Movie' ? 'blue' : 'success'">{{ item.type }}</GTag>
                      <span class="font-medium text-gray-900 truncate">{{ item.name }}</span>
                      <GTag v-if="item.officialRating" type="info">{{ item.officialRating }}</GTag>
                    </div>

                    <div class="flex items-center gap-2 text-xs text-gray-500">
                      <span>ID: {{ item.id }}</span>
                      <span class="text-gray-300">|</span>
                      <span>大小: {{ formatSize(item.size) }}</span>
                    </div>

                    <div class="flex items-center gap-1.5 text-[13px] text-gray-500">
                      <FolderOpen :size="14" class="shrink-0" />
                      <span class="truncate">{{ item.path }}</span>
                    </div>
                  </div>

                  <div class="flex items-center gap-2 shrink-0 opacity-0 group-hover:opacity-100 max-md:opacity-100 max-md:w-full max-md:justify-end transition-opacity">
                    <GButton size="small" icon="Pencil" @click.stop="openScrapeDialog(item)">指定刮削名</GButton>
                    <GButton size="small" @click.stop="addItemToWhitelist(item, group)">加入白名单</GButton>
                  </div>
                </div>
              </div>
            </div>

            <div v-if="loadingDuplicates" class="absolute inset-0 z-10 flex items-center justify-center bg-white/70 min-h-[120px]">
              <GSpin text="加载中..." />
            </div>
          </div>

          <div class="flex items-center justify-end gap-3 flex-wrap mt-5">
            <GSelect
              v-model="dupPageSize"
              size="small"
              class="w-[110px]"
              :options="[
                { label: '10 条/页', value: 10 },
                { label: '20 条/页', value: 20 },
                { label: '50 条/页', value: 50 }
              ]"
              @change="onDupSizeChange"
            />
            <GPagination
              v-model="dupPage"
              v-model:page-size="dupPageSize"
              :total="dupTotal"
              layout="total, prev, pager, next"
              @change="searchDuplicates"
            />
          </div>
        </div>

        <!-- 名称路径校验 -->
        <div v-show="activeTab === 'namePath'">
          <div class="flex items-center justify-between flex-wrap gap-3 pb-4 mb-4 shadow-[0_1px_0_0_rgba(0,0,0,0.08)]">
            <div class="flex items-center gap-2 flex-wrap">
              <GButton type="primary" icon="Search" @click="searchNamePath" :loading="loadingNamePath" :disabled="!canSearch">查询</GButton>
              <GButton icon="Pencil" @click="openBatchScrapeFromNamePath" :disabled="!canSearch || displayNamePathRows.length === 0">批量指定刮削名</GButton>
              <GButton size="small" icon="RefreshCw" @click="loadWhitelist" :loading="loadingWhitelist">刷新白名单</GButton>
              <GButton icon="Download" @click="exportNamePath" :disabled="!canSearch">导出CSV</GButton>
            </div>
            <div class="flex items-center gap-4 flex-wrap">
              <div class="flex items-center gap-2">
                <GSwitch v-model="onlyMismatch" />
                <span class="text-sm text-gray-600">仅显示不匹配</span>
              </div>
              <div class="flex items-center gap-2">
                <GSwitch v-model="hideWhitelistedNamePath" />
                <span class="text-sm text-gray-600">隐藏白名单</span>
              </div>
            </div>
          </div>

          <GTable
            card-on-mobile
            :data="displayNamePathRows"
            :columns="[
              { key: 'type', label: '类型', width: '110px' },
              { key: 'name', label: '名称', slot: 'name', cardPriority: 'primary' },
              { key: 'nameFirstPart', label: '名称首段', width: '160px', slot: 'nameFirstPart' },
              { key: 'path', label: '路径', slot: 'path' },
              { key: 'match', label: '匹配', width: '90px', slot: 'match' },
              { key: 'ops', label: '操作', width: '220px', slot: 'ops' }
            ]"
            :loading="loadingNamePath"
          >
            <template #cell-name="{ row }">
              <span class="block max-w-[240px] truncate" :title="row.name">{{ row.name }}</span>
            </template>
            <template #cell-nameFirstPart="{ row }">
              <span class="block max-w-[150px] truncate" :title="row.nameFirstPart">{{ row.nameFirstPart }}</span>
            </template>
            <template #cell-path="{ row }">
              <span class="block max-w-[380px] truncate" :title="row.path">{{ row.path }}</span>
            </template>
            <template #cell-match="{ row }">
              <GTag :type="row.match ? 'success' : 'danger'">{{ row.match ? '是' : '否' }}</GTag>
            </template>
            <template #cell-ops="{ row }">
              <div class="flex items-center gap-2 flex-wrap">
                <GButton size="small" @click.stop="openScrapeDialog(row)">指定刮削名</GButton>
                <GButton size="small" @click.stop="addItemToWhitelist(row, { name: '名称路径校验' })">加入白名单</GButton>
              </div>
            </template>
          </GTable>

          <div class="flex items-center justify-end gap-3 flex-wrap mt-5">
            <GSelect
              v-model="npPageSize"
              size="small"
              class="w-[110px]"
              :options="[
                { label: '10 条/页', value: 10 },
                { label: '20 条/页', value: 20 },
                { label: '50 条/页', value: 50 },
                { label: '100 条/页', value: 100 }
              ]"
              @change="onNpSizeChange"
            />
            <GPagination
              v-model="npPage"
              v-model:page-size="npPageSize"
              :total="npTotal"
              layout="total, prev, pager, next"
              @change="searchNamePath"
            />
          </div>
        </div>

        <!-- 刮削任务 -->
        <div v-show="activeTab === 'scrapeTasks'">
          <div class="flex items-center justify-between flex-wrap gap-3 pb-4 mb-4 shadow-[0_1px_0_0_rgba(0,0,0,0.08)]">
            <div class="flex items-center gap-2 flex-wrap">
              <GButton icon="RefreshCw" @click="loadScrapeTasks" :loading="loadingScrapeTasks">刷新</GButton>
            </div>
          </div>

          <GTable
            card-on-mobile
            :data="scrapeTasks"
            :columns="[
              { key: 'operationTime', label: '时间', width: '170px', slot: 'operationTime' },
              { key: 'status', label: '状态', width: '110px', slot: 'status' },
              { key: 'fileName', label: '项目', slot: 'fileName', cardPriority: 'primary' },
              { key: 'localPath', label: '路径', slot: 'localPath' },
              { key: 'errorMessage', label: '详情', slot: 'errorMessage' }
            ]"
            :loading="loadingScrapeTasks"
          >
            <template #cell-operationTime="{ row }">
              {{ formatTime(row.operationTime) }}
            </template>
            <template #cell-status="{ row }">
              <GTag :type="scrapeStatusType(row.status)">{{ scrapeStatusLabel(row.status) }}</GTag>
            </template>
            <template #cell-fileName="{ row }">
              <span class="block max-w-[220px] truncate" :title="row.fileName">{{ row.fileName }}</span>
            </template>
            <template #cell-localPath="{ row }">
              <span class="block max-w-[300px] truncate" :title="row.localPath">{{ row.localPath }}</span>
            </template>
            <template #cell-errorMessage="{ row }">
              <span class="block max-w-[240px] truncate" :title="row.errorMessage">{{ row.errorMessage }}</span>
            </template>
          </GTable>

          <div class="flex items-center justify-end gap-3 flex-wrap mt-5">
            <GSelect
              v-model="scrapeTaskPageSize"
              size="small"
              class="w-[110px]"
              :options="[
                { label: '10 条/页', value: 10 },
                { label: '20 条/页', value: 20 },
                { label: '50 条/页', value: 50 }
              ]"
              @change="onScrapeTaskSizeChange"
            />
            <GPagination
              v-model="scrapeTaskPage"
              v-model:page-size="scrapeTaskPageSize"
              :total="scrapeTaskTotal"
              layout="total, prev, pager, next"
              @change="loadScrapeTasks"
            />
          </div>
        </div>

        <!-- 手动刮削 -->
        <div v-show="activeTab === 'manualScrape'">
          <div class="flex items-center justify-between flex-wrap gap-3 pb-4 mb-4 shadow-[0_1px_0_0_rgba(0,0,0,0.08)]">
            <div class="flex items-center gap-3 flex-wrap">
              <GSelect
                v-model="scrapeConditions.libraryId"
                clearable
                class="w-[200px]"
                placeholder="选择媒体库"
                :options="libraries.map((l) => ({ label: l.name || l.id, value: l.id }))"
              />
              <div class="flex items-center gap-4 flex-wrap">
                <GCheckbox
                  :model-value="scrapeConditions.selected.includes('overview')"
                  label="无简介"
                  @change="scrapeConditions.selected = $event ? [...scrapeConditions.selected, 'overview'] : scrapeConditions.selected.filter((x) => x !== 'overview')"
                />
                <GCheckbox
                  :model-value="scrapeConditions.selected.includes('poster')"
                  label="无海报"
                  @change="scrapeConditions.selected = $event ? [...scrapeConditions.selected, 'poster'] : scrapeConditions.selected.filter((x) => x !== 'poster')"
                />
                <GCheckbox
                  :model-value="scrapeConditions.selected.includes('backdrop')"
                  label="无背景图"
                  @change="scrapeConditions.selected = $event ? [...scrapeConditions.selected, 'backdrop'] : scrapeConditions.selected.filter((x) => x !== 'backdrop')"
                />
                <GCheckbox
                  :model-value="scrapeConditions.selected.includes('subtitle')"
                  label="无字幕"
                  @change="scrapeConditions.selected = $event ? [...scrapeConditions.selected, 'subtitle'] : scrapeConditions.selected.filter((x) => x !== 'subtitle')"
                />
                <GCheckbox
                  :model-value="scrapeConditions.selected.includes('name_is_filename')"
                  label="名称=文件名"
                  @change="scrapeConditions.selected = $event ? [...scrapeConditions.selected, 'name_is_filename'] : scrapeConditions.selected.filter((x) => x !== 'name_is_filename')"
                />
              </div>
              <GButton type="primary" icon="Search" @click="searchUnscraped" :loading="loadingUnscraped" :disabled="!canSearch">查询</GButton>
            </div>
            <div class="flex items-center gap-2">
              <GButton icon="History" @click="loadUnscrapedTasks" :disabled="scrapeTaskIds.length === 0">查看任务</GButton>
            </div>
          </div>

          <div class="flex items-center justify-between flex-wrap gap-3 pb-4 mb-4 shadow-[0_1px_0_0_rgba(0,0,0,0.08)]">
            <div class="flex items-center gap-3 flex-wrap">
              <GCheckbox v-model="selectAllUnscraped" label="全选" @change="toggleSelectAllUnscraped" />
              <GButton icon="Pencil" @click="batchScrapeUnscraped" :disabled="selectedUnscrapedIds.length === 0" :loading="scrapeLoading">批量刮削 [{{ selectedUnscrapedIds.length }}]</GButton>
            </div>
            <div class="flex items-center">
              <span class="text-xs text-gray-500">共 {{ unscrapedTotal }} 条未刮削媒体</span>
            </div>
          </div>

          <div v-if="loadingUnscraped && !unscrapedProgress" class="flex items-center gap-2 mb-3 text-sm text-gray-500">
            <GSpin :size="16" />
            <span>{{ formatLoading() }}</span>
          </div>

          <div v-if="unscrapedProgress && unscrapedProgress.status === 'SCANNING'" class="g-card p-4 mb-3">
            <div class="flex items-center justify-between mb-3">
              <span class="text-sm text-gray-900">正在扫描 Emby 媒体库...</span>
              <GTag type="warning">SCANNING</GTag>
            </div>
            <GProgress :percentage="Math.round(unscrapedProgress.progressPercent || 0)" />
            <div class="flex gap-6 mt-2 text-[13px] text-gray-500 flex-wrap">
              <span>已扫描: {{ unscrapedProgress.scannedCount }}</span>
              <span>预估总数: {{ unscrapedProgress.totalEstimate }}</span>
              <span>当前: {{ unscrapedProgress.currentItemName }}</span>
            </div>
          </div>

          <GTable
            card-on-mobile
            :data="unscrapedItems"
            :columns="[
              { key: 'name', label: '媒体名称', slot: 'name', cardPriority: 'primary' },
              { key: 'type', label: '类型', width: '100px', slot: 'type' },
              { key: 'missingFields', label: '缺失项', width: '220px', slot: 'missingFields' },
              { key: 'searchTerm', label: '搜索词', width: '220px', slot: 'searchTerm' },
              { key: 'status', label: '状态', width: '100px', slot: 'status' }
            ]"
            row-key="id"
            selection
            :loading="loadingUnscraped && !unscrapedProgress"
            @selection-change="onUnscrapedSelectionChange"
          >
            <template #cell-name="{ row }">
              <span class="block max-w-[220px] truncate" :title="row.name">{{ row.name }}</span>
            </template>
            <template #cell-type="{ row }">
              <GTag :type="row.type === 'Movie' ? 'blue' : 'success'">{{ row.type }}</GTag>
            </template>
            <template #cell-missingFields="{ row }">
              <div class="flex items-center gap-1 flex-wrap">
                <GTag v-for="f in row.missingFields" :key="f" type="danger">{{ fieldLabel(f) }}</GTag>
              </div>
            </template>
            <template #cell-searchTerm="{ row }">
              <GInput v-model="row.searchTerm" placeholder="刮削名称" size="small" />
            </template>
            <template #cell-status="{ row }">
              <GTag :type="statusType(row.status) || 'blue'">{{ statusLabel(row.status) }}</GTag>
            </template>
          </GTable>

          <div class="flex items-center justify-end gap-3 flex-wrap mt-5">
            <GSelect
              v-model="unscrapedPageSize"
              size="small"
              class="w-[110px]"
              :options="[
                { label: '20 条/页', value: 20 },
                { label: '50 条/页', value: 50 },
                { label: '100 条/页', value: 100 }
              ]"
              @change="onUnscrapedSizeChange"
            />
            <GPagination
              v-model="unscrapedPage"
              v-model:page-size="unscrapedPageSize"
              :total="unscrapedTotal"
              layout="total, prev, pager, next"
              @change="updateUnscrapedPage"
            />
          </div>
        </div>
      </GTabs>
    </div>

    <!-- 刮削对话框 -->
    <GDialog v-model="scrapeDialogVisible" title="指定名称刮削" width="480px" :close-on-overlay="false">
      <div class="space-y-4">
        <div>
          <label class="g-label">项目</label>
          <GInput :model-value="scrapeTarget?.name || ''" disabled />
        </div>
        <div>
          <label class="g-label">刮削名称</label>
          <GInput v-model="scrapeSearchTerm" placeholder="例如：电影名 / 剧集名" />
        </div>
      </div>
      <template #footer>
        <GButton @click="scrapeDialogVisible = false">取消</GButton>
        <GButton type="primary" :disabled="!canSubmitScrape" @click="submitScrape">开始刮削</GButton>
      </template>
    </GDialog>

    <!-- 批量刮削对话框 -->
    <GDialog v-model="batchScrapeDialogVisible" title="批量指定名称刮削" width="760px" :close-on-overlay="false">
      <div class="flex items-center justify-between flex-wrap gap-3 pb-4 mb-4 shadow-[0_1px_0_0_rgba(0,0,0,0.08)]">
        <div class="flex items-center gap-2 flex-wrap">
          <GTag type="info">共 {{ batchScrapeRows.length }} 条</GTag>
          <GTag v-if="batchScrapeSubmitting" type="warning">提交中 {{ batchScrapeProgress.done }}/{{ batchScrapeProgress.total }}</GTag>
          <GTag v-else-if="batchScrapeProgress.total > 0" type="success">已提交 {{ batchScrapeProgress.done }}/{{ batchScrapeProgress.total }}</GTag>
        </div>
        <div class="flex items-center gap-2">
          <GButton size="small" @click="fillBatchTermsFromPath" :disabled="batchScrapeRows.length === 0">按路径文件名填充</GButton>
          <GButton size="small" @click="clearBatchStatuses" :disabled="batchScrapeRows.length === 0">清除状态</GButton>
        </div>
      </div>

      <div class="max-h-[520px] overflow-y-auto">
        <GTable
          card-on-mobile
          :data="batchScrapeRows"
          :columns="[
            { key: 'name', label: '项目', slot: 'name', cardPriority: 'primary' },
            { key: 'path', label: '路径', slot: 'path' },
            { key: 'searchTerm', label: '刮削名', width: '220px', slot: 'searchTerm' },
            { key: 'submitStatus', label: '状态', width: '110px', slot: 'submitStatus' },
            { key: 'submitMessage', label: '信息', slot: 'submitMessage' }
          ]"
          row-key="id"
        >
          <template #cell-name="{ row }">
            <span class="block max-w-[200px] truncate" :title="row.name">{{ row.name }}</span>
          </template>
          <template #cell-path="{ row }">
            <span class="block max-w-[260px] truncate" :title="row.path">{{ row.path }}</span>
          </template>
          <template #cell-searchTerm="{ row }">
            <GInput v-model="row.searchTerm" placeholder="刮削名称" size="small" />
          </template>
          <template #cell-submitStatus="{ row }">
            <GTag
              v-if="row.submitStatus"
              :type="row.submitStatus === 'SUCCESS' ? 'success' : (row.submitStatus === 'FAILED' ? 'danger' : 'info')"
            >
              {{ row.submitStatus }}
            </GTag>
          </template>
          <template #cell-submitMessage="{ row }">
            <span class="block max-w-[200px] truncate" :title="row.submitMessage || ''">{{ row.submitMessage || '' }}</span>
          </template>
        </GTable>
      </div>

      <template #footer>
        <GButton @click="batchScrapeDialogVisible = false" :disabled="batchScrapeSubmitting">关闭</GButton>
        <GButton type="primary" @click="submitBatchScrape" :loading="batchScrapeSubmitting" :disabled="batchScrapeRows.length === 0">提交全部</GButton>
      </template>
    </GDialog>
  </div>
</template>

<script setup>
import { computed, onMounted, onUnmounted, reactive, ref, watch } from 'vue'
import { toast } from '@/utils/toast'
import { confirmDialog } from '@/utils/confirm'
import {
  GAlert, GButton, GCheckbox, GDialog, GInput, GPagination, GProgress,
  GRadio, GRadioGroup, GSelect, GSpin, GSwitch, GTable, GTabs, GTag
} from '@/components/ui'
import dayjs from 'dayjs'
import { Client } from '@stomp/stompjs'
import { ChevronRight, FileSearch, FolderOpen, Settings } from 'lucide-vue-next'
import { embyApi } from '@/api/emby'
import { embyAccountsApi } from '@/api/embyAccounts'
import { duplicateApi } from '@/api/duplicate'
import { syncApi } from '@/api/sync'
import { getWsBaseUrl } from '@/utils/desktopRuntime'
import { usePageRefresh } from '@/composables/usePageRefresh'

const activeTab = ref('duplicates')
const DUPLICATES_CACHE_KEY = 'embyTools:duplicatesCache:v1'

const form = reactive({
  embyAccountId: null,
  userId: '',
  libraryId: '',
  includeItemTypes: 'Movie,Series,Episode',
  excludePathContains: ''
})

const embyAccounts = ref([])
const users = ref([])
const libraries = ref([])
const loadingUsers = ref(false)
const loadingLibraries = ref(false)
const loadingAccounts = ref(false)

const selectedEmbyAccount = computed(() => embyAccounts.value.find(a => a?.id === form.embyAccountId) || null)
const embyAccountOffline = computed(() => selectedEmbyAccount.value?.status === 'OFFLINE')

const canLoadLibraries = computed(() => !!form.embyAccountId && !!form.userId && !embyAccountOffline.value)
const canSearch = computed(() => !!form.embyAccountId && !!form.userId && !embyAccountOffline.value)

const hideWhitelistedDuplicates = ref(true)
const hideWhitelistedNamePath = ref(true)
const loadingWhitelist = ref(false)
const whitelistIds = ref(new Set())

const loadWhitelist = async () => {
  try {
    loadingWhitelist.value = true
    const res = await syncApi.getWhitelist()
    if (res.success) {
      const ids = new Set()
      for (const it of res.data || []) {
        if (it?.fileId) ids.add(String(it.fileId))
      }
      whitelistIds.value = ids
      ensureKeepSelection()
    }
  } finally {
    loadingWhitelist.value = false
  }
}

const pathBaseNameNoExt = (p) => {
  if (!p) return ''
  const s = String(p).replaceAll('\\', '/')
  const base = s.split('/').filter(Boolean).pop() || ''
  const idx = base.lastIndexOf('.')
  if (idx > 0) return base.slice(0, idx)
  return base
}

const loadSavedDuplicates = () => {
  try {
    const raw = localStorage.getItem(DUPLICATES_CACHE_KEY)
    if (!raw) return
    const saved = JSON.parse(raw)
    if (saved?.form) {
      form.embyAccountId = saved.form.embyAccountId ?? form.embyAccountId
      form.userId = saved.form.userId ?? form.userId
      form.libraryId = saved.form.libraryId ?? form.libraryId
      form.includeItemTypes = saved.form.includeItemTypes ?? form.includeItemTypes
      form.excludePathContains = saved.form.excludePathContains ?? form.excludePathContains
    }
    dupPage.value = typeof saved?.dupPage === 'number' ? saved.dupPage : dupPage.value
    dupPageSize.value = typeof saved?.dupPageSize === 'number' ? saved.dupPageSize : dupPageSize.value
    dupTotal.value = typeof saved?.dupTotal === 'number' ? saved.dupTotal : dupTotal.value
    duplicateGroups.value = Array.isArray(saved?.duplicateGroups) ? saved.duplicateGroups : duplicateGroups.value
    if (saved?.keepSelection && typeof saved.keepSelection === 'object') {
      for (const k of Object.keys(keepSelection)) delete keepSelection[k]
      for (const [k, v] of Object.entries(saved.keepSelection)) {
        keepSelection[k] = v
      }
    }
  } catch (e) {
    localStorage.removeItem(DUPLICATES_CACHE_KEY)
  }
}

const saveDuplicates = () => {
  try {
    const payload = {
      savedAt: Date.now(),
      form: {
        embyAccountId: form.embyAccountId,
        userId: form.userId,
        libraryId: form.libraryId,
        includeItemTypes: form.includeItemTypes,
        excludePathContains: form.excludePathContains
      },
      dupPage: dupPage.value,
      dupPageSize: dupPageSize.value,
      dupTotal: dupTotal.value,
      duplicateGroups: duplicateGroups.value,
      keepSelection: { ...keepSelection }
    }
    localStorage.setItem(DUPLICATES_CACHE_KEY, JSON.stringify(payload))
  } catch (e) {
  }
}

const clearSavedDuplicates = () => {
  localStorage.removeItem(DUPLICATES_CACHE_KEY)
  duplicateGroups.value = []
  dupTotal.value = 0
  for (const k of Object.keys(keepSelection)) delete keepSelection[k]
  toast.success('已清空')
}

const loadAccounts = async () => {
  try {
    loadingAccounts.value = true
    const res = await embyAccountsApi.list({ enabled: true })
    if (res.success) {
      embyAccounts.value = res.data || []
      if (!form.embyAccountId && embyAccounts.value.length > 0) {
        form.embyAccountId = embyAccounts.value[0].id
      }
      if (form.embyAccountId) {
        await loadUsers()
      }
    }
  } finally {
    loadingAccounts.value = false
  }
}

const loadUsers = async () => {
  try {
    loadingUsers.value = true
    const res = await embyApi.listUsers({ embyAccountId: form.embyAccountId })
    if (res.success) {
      users.value = res.data || []
      if (!form.userId && users.value.length > 0) {
        form.userId = users.value[0].id
      }
      await loadLibraries()
    } else {
      toast.error(res.message || '加载用户失败')
    }
  } finally {
    loadingUsers.value = false
  }
}

const loadLibraries = async () => {
  if (!canLoadLibraries.value) return
  try {
    loadingLibraries.value = true
    const res = await embyApi.listLibraries({ embyAccountId: form.embyAccountId, userId: form.userId })
    if (res.success) {
      libraries.value = res.data || []
      // 自动选中默认媒体库：优先 localStorage 保存的，其次选第一个
      if (!scrapeConditions.libraryId || !libraries.value.some(l => l.id === scrapeConditions.libraryId)) {
        const savedId = localStorage.getItem('emby-default-library-id')
        if (savedId && libraries.value.some(l => l.id === savedId)) {
          scrapeConditions.libraryId = savedId
        } else if (libraries.value.length > 0) {
          scrapeConditions.libraryId = libraries.value[0].id
        }
      }
    } else {
      toast.error(res.message || '加载媒体库失败')
    }
  } finally {
    loadingLibraries.value = false
  }
}

const handleAccountChange = async () => {
  form.userId = ''
  form.libraryId = ''
  users.value = []
  libraries.value = []
  await loadUsers()
}

const dupPage = ref(1)
const dupPageSize = ref(20)
const dupTotal = ref(0)
const duplicateGroups = ref([])
const loadingDuplicates = ref(false)
const keepSelection = reactive({})
const expandedDuplicateGroups = reactive({})
const displayDuplicateGroups = computed(() => {
  const groups = duplicateGroups.value || []
  if (!hideWhitelistedDuplicates.value) return groups
  const ids = whitelistIds.value
  if (!ids || ids.size === 0) return groups
  const out = []
  for (const g of groups) {
    const items = (g?.items || []).filter(it => !ids.has(String(it?.id)))
    if (items.length <= 1) continue
    out.push({ ...g, items, count: items.length })
  }
  return out
})

const displayNamePathRows = computed(() => {
  const rows = namePathRows.value || []
  if (!hideWhitelistedNamePath.value) return rows
  const ids = whitelistIds.value
  if (!ids || ids.size === 0) return rows
  return rows.filter(r => !ids.has(String(r?.id)))
})

const ensureKeepSelection = () => {
  for (const g of displayDuplicateGroups.value || []) {
    const items = g?.items || []
    if (items.length === 0) continue
    const keep = keepSelection[g.name]
    if (!keep || !items.some(it => it?.id === keep)) {
      keepSelection[g.name] = items[0].id
    }
    if (expandedDuplicateGroups[g.name] === undefined) {
      expandedDuplicateGroups[g.name] = false
    }
  }
}

const toggleDuplicateGroup = (group) => {
  const key = group?.name
  if (!key) return
  expandedDuplicateGroups[key] = !expandedDuplicateGroups[key]
}
const scrapeDialogVisible = ref(false)
const scrapeTarget = ref(null)
const scrapeSearchTerm = ref('')
const scraping = ref(false)
const batchScrapeDialogVisible = ref(false)
const batchScrapeRows = ref([])
const batchScrapeSubmitting = ref(false)
const batchScrapeProgress = reactive({ done: 0, total: 0 })
const scrapeTasks = ref([])
const loadingScrapeTasks = ref(false)
const scrapeTaskPage = ref(1)
const scrapeTaskPageSize = ref(10)
const scrapeTaskTotal = ref(0)
const scrapeTaskStatusMap = reactive({})
let scrapePollTimer = null

const loadingUnscraped = ref(false)
const unscrapedItems = ref([])
const allFilteredUnscraped = ref([])
const unscrapedPage = ref(1)
const unscrapedPageSize = ref(20)
const unscrapedTotal = ref(0)
const selectedUnscrapedIds = ref([])
const scrapeLoading = ref(false)
const scrapeTaskIds = ref([])

const unscrapedProgress = ref(null)
let progressStompClient = null

const PROGRESS_WS_URL = computed(() => getWsBaseUrl())

const scrapeConditions = reactive({
  libraryId: '',
  selected: ['overview']
})

const selectAllUnscraped = ref(false)

const fieldLabel = (f) => {
  const map = { overview: '简介', poster: '海报', backdrop: '背景图', subtitle: '字幕', name_is_filename: '名称=文件名' }
  return map[f] || f
}

const statusType = (s) => {
  const map = { unscraped: 'info', queued: 'warning', running: '', success: 'success', failed: 'danger' }
  return map[s] || 'info'
}

const statusLabel = (s) => {
  const map = { unscraped: '未刮削', queued: '排队中', running: '刮削中', success: '成功', failed: '失败' }
  return map[s] || s
}

const formatLoading = () => '正在获取并过滤媒体...'

const onUnscrapedSelectionChange = (selection) => {
  selectedUnscrapedIds.value = selection.map(it => it.id)
}

const toggleSelectAllUnscraped = (val) => {
  if (val) {
    selectedUnscrapedIds.value = unscrapedItems.value.map(it => it.id)
  } else {
    selectedUnscrapedIds.value = []
  }
}

const queryUnscraped = async () => {
  if (!canSearch.value) return
  try {
    loadingUnscraped.value = true
    const res = await embyApi.startUnscrapedScan({
      embyAccountId: form.embyAccountId,
      userId: form.userId,
      libraryId: scrapeConditions.libraryId,
      conditions: scrapeConditions.selected
    })
    if (res.success && res.data?.taskId) {
      connectProgressWebSocket(res.data.taskId)
    } else {
      toast.error(res.message || '启动扫描失败')
      loadingUnscraped.value = false
    }
  } catch (e) {
    toast.error('启动扫描失败')
    loadingUnscraped.value = false
  }
}

const searchUnscraped = async () => {
  unscrapedPage.value = 1
  allFilteredUnscraped.value = []
  await queryUnscraped()
}

const connectProgressWebSocket = (taskId) => {
  if (progressStompClient) {
    progressStompClient.deactivate()
  }
  
  progressStompClient = new Client({
    brokerURL: PROGRESS_WS_URL.value,
    reconnectDelay: 5000
  })
  
  progressStompClient.onConnect = () => {
    progressStompClient.subscribe('/topic/emby-unscraped-progress', (msg) => {
      try {
        const data = JSON.parse(msg.body)
        if (data.taskId === taskId) {
          unscrapedProgress.value = data
          
          if (data.status === 'COMPLETED') {
            toast.success(`扫描完成，发现 ${data.results?.length || 0} 个未刮削媒体`)
            loadUnscrapedItemsFromResults(data.results || [])
            disconnectProgressWebSocket()
          } else if (data.status === 'FAILED') {
            toast.error('扫描失败')
            disconnectProgressWebSocket()
            loadingUnscraped.value = false
          }
        }
      } catch (e) {
        console.error('解析进度消息失败', e)
      }
    })
  }
  
  progressStompClient.activate()
}

const disconnectProgressWebSocket = () => {
  if (progressStompClient) {
    progressStompClient.deactivate()
    progressStompClient = null
  }
  unscrapedProgress.value = null
  loadingUnscraped.value = false
}

const loadUnscrapedItemsFromResults = (results) => {
  allFilteredUnscraped.value = results
  unscrapedTotal.value = results.length
  unscrapedPage.value = 1
  selectedUnscrapedIds.value = []
  updateUnscrapedPage()
  loadingUnscraped.value = false
}

const updateUnscrapedPage = () => {
  const start = (unscrapedPage.value - 1) * unscrapedPageSize.value
  const end = start + unscrapedPageSize.value
  unscrapedItems.value = allFilteredUnscraped.value.slice(start, end)
}

const onUnscrapedSizeChange = () => {
  updateUnscrapedPage()
}

const batchScrapeUnscraped = async () => {
  const items = unscrapedItems.value.filter(it => selectedUnscrapedIds.value.includes(it.id))
  if (items.length === 0) {
    toast.warning('请先选择要刮削的媒体')
    return
  }
  try {
    scrapeLoading.value = true
    const res = await embyApi.batchScrape(
      form.embyAccountId,
      form.userId,
      { items: items.map(it => ({ itemId: it.id, searchTerm: it.searchTerm || it.name })) }
    )
    if (res.success) {
      scrapeTaskIds.value.push(...(res.data?.taskIds || []))
      toast.success(res.data?.message || '已提交刮削任务')
      items.forEach(it => it.status = 'queued')
    } else {
      toast.error(res.message || '提交失败')
    }
  } finally {
    scrapeLoading.value = false
  }
}

const loadUnscrapedTasks = () => {
  activeTab.value = 'scrapeTasks'
  loadScrapeTasks()
}

const loadScrapeTasks = async () => {
  if (!form.embyAccountId) return
  try {
    loadingScrapeTasks.value = true
    const res = await embyApi.listScrapeTasks({
      embyAccountId: form.embyAccountId,
      page: scrapeTaskPage.value - 1,
      size: scrapeTaskPageSize.value
    })
    if (res.success) {
      const d = res.data
      if (Array.isArray(d)) {
        scrapeTasks.value = d
        scrapeTaskTotal.value = d.length
      } else {
        scrapeTasks.value = d?.content || []
        scrapeTaskTotal.value = d?.totalElements ?? 0
      }
    }
  } finally {
    loadingScrapeTasks.value = false
  }
}

const onScrapeTaskPageChange = async () => {
  await loadScrapeTasks()
}

const onScrapeTaskSizeChange = async (s) => {
  scrapeTaskPageSize.value = s
  scrapeTaskPage.value = 1
  await loadScrapeTasks()
}

const scrapeStatusLabel = (s) => {
  if (s === 'QUEUED') return '排队中'
  if (s === 'RUNNING') return '执行中'
  if (s === 'SUCCESS') return '成功'
  if (s === 'FAILED') return '失败'
  return s || ''
}

const scrapeStatusType = (s) => {
  if (s === 'SUCCESS') return 'success'
  if (s === 'FAILED') return 'danger'
  if (s === 'RUNNING') return 'warning'
  return 'info'
}

const needPollScrape = () => (scrapeTasks.value || []).some(t => t?.status === 'QUEUED' || t?.status === 'RUNNING')

const stopScrapePolling = () => {
  if (scrapePollTimer) {
    clearInterval(scrapePollTimer)
    scrapePollTimer = null
  }
}

const pollScrapeTasks = async () => {
  if (!form.embyAccountId) return []
  try {
    const res = await embyApi.listScrapeTasks({
      embyAccountId: form.embyAccountId,
      page: 0,
      size: 50
    })
    if (!res?.success) return []
    const d = res.data
    const list = Array.isArray(d) ? d : (d?.content || [])
    if (scrapeTaskPage.value === 1) {
      scrapeTasks.value = list.slice(0, scrapeTaskPageSize.value)
      scrapeTaskTotal.value = Array.isArray(d) ? list.length : (d?.totalElements ?? 0)
    }
    return list
  } catch (e) {
    return []
  }
}

const startScrapePolling = () => {
  if (scrapePollTimer) return
  scrapePollTimer = setInterval(async () => {
    const tasks = await pollScrapeTasks()
    for (const t of tasks || []) {
      if (!t?.id) continue
      const prev = scrapeTaskStatusMap[t.id]
      if (prev && prev !== t.status && (t.status === 'SUCCESS' || t.status === 'FAILED')) {
        if (t.status === 'SUCCESS') {
          toast.success(`刮削完成：${t.fileName || t.id}`)
          if (!loadingDuplicates.value && canSearch.value) {
            await searchDuplicates()
          }
        } else {
          toast.error(`刮削失败：${t.fileName || t.id}`)
        }
      }
      scrapeTaskStatusMap[t.id] = t.status
    }
    const keepPolling = (tasks || []).some(t => t?.status === 'QUEUED' || t?.status === 'RUNNING')
    if (!keepPolling) {
      stopScrapePolling()
    }
  }, 3000)
}

const searchDuplicates = async () => {
  if (!canSearch.value) return
  try {
    loadingDuplicates.value = true
    const res = await embyApi.duplicates({
      embyAccountId: form.embyAccountId,
      userId: form.userId,
      libraryId: form.libraryId || null,
      includeItemTypes: form.includeItemTypes,
      excludePathContains: form.excludePathContains || null,
      page: dupPage.value - 1,
      size: dupPageSize.value
    })
    if (res.success && res.data) {
      duplicateGroups.value = res.data.content || []
      dupTotal.value = res.data.totalElements || 0
      for (const g of duplicateGroups.value) {
        if (!keepSelection[g.name] && g.items && g.items.length > 0) {
          keepSelection[g.name] = g.items[0].id
        }
      }
      ensureKeepSelection()
      saveDuplicates()
    } else {
      toast.error(res.message || '查询失败')
    }
  } finally {
    loadingDuplicates.value = false
  }
}

const onDupSizeChange = async (s) => {
  dupPageSize.value = s
  dupPage.value = 1
  await searchDuplicates()
}

const openScrapeDialog = (item) => {
  scrapeTarget.value = item
  const fromPath = pathBaseNameNoExt(item?.path)
  scrapeSearchTerm.value = (fromPath || item?.name || '').trim()
  scraping.value = false
  scrapeDialogVisible.value = true
}

const canSubmitScrape = computed(() => {
  if (!scrapeTarget.value?.id) return false
  if (!scrapeSearchTerm.value) return false
  return scrapeSearchTerm.value.trim().length > 0
})

const submitScrape = () => {
  if (!scrapeTarget.value?.id) return
  if (!scrapeSearchTerm.value || !scrapeSearchTerm.value.trim()) return

  const itemId = scrapeTarget.value.id
  const itemName = scrapeTarget.value?.name || itemId
  const searchTerm = scrapeSearchTerm.value.trim()

  scrapeDialogVisible.value = false
  toast.success(`已提交刮削：${itemName}`)

  scraping.value = true
  embyApi.scrape({
    embyAccountId: form.embyAccountId,
    userId: form.userId,
    itemId,
    searchTerm,
    operator: 'manual'
  }).then(async (res) => {
    if (!res?.success) {
      toast.error(res?.message || '刮削提交失败')
      return
    }
    await loadScrapeTasks()
    startScrapePolling()
  }).catch(() => {
    toast.error('刮削提交失败')
  }).finally(() => {
    scraping.value = false
  })
}

const openBatchScrape = (items) => {
  const rows = []
  const seen = new Set()
  for (const it of items || []) {
    const id = it?.id
    if (!id) continue
    const key = String(id)
    if (seen.has(key)) continue
    seen.add(key)
    const name = it?.name || key
    const path = it?.path || ''
    const term = (pathBaseNameNoExt(path) || name || '').trim()
    rows.push({
      id: key,
      name,
      path,
      searchTerm: term,
      submitStatus: '',
      submitMessage: ''
    })
  }
  batchScrapeRows.value = rows
  batchScrapeProgress.done = 0
  batchScrapeProgress.total = rows.length
  batchScrapeDialogVisible.value = true
}

const openBatchScrapeFromDuplicates = () => {
  const items = []
  for (const g of displayDuplicateGroups.value || []) {
    for (const it of g?.items || []) {
      items.push(it)
    }
  }
  openBatchScrape(items)
}

const openBatchScrapeFromNamePath = () => {
  openBatchScrape(displayNamePathRows.value || [])
}

const fillBatchTermsFromPath = () => {
  for (const r of batchScrapeRows.value || []) {
    const t = (pathBaseNameNoExt(r?.path) || r?.name || '').trim()
    r.searchTerm = t
  }
}

const clearBatchStatuses = () => {
  for (const r of batchScrapeRows.value || []) {
    r.submitStatus = ''
    r.submitMessage = ''
  }
  batchScrapeProgress.done = 0
  batchScrapeProgress.total = (batchScrapeRows.value || []).length
}

const submitBatchScrape = async () => {
  if (!form.embyAccountId || !form.userId) return
  const rows = batchScrapeRows.value || []
  if (rows.length === 0) return

  const validCount = rows.filter(r => r?.id && r?.searchTerm && String(r.searchTerm).trim()).length
  if (validCount === 0) {
    toast.error('没有可提交的刮削项')
    return
  }

  try {
    await confirmDialog(
      `确认提交 ${validCount} 个刮削任务？`,
      '批量提交',
      { type: 'warning' }
    )
  } catch (e) {
    return
  }

  batchScrapeSubmitting.value = true
  batchScrapeProgress.done = 0
  batchScrapeProgress.total = validCount

  for (const r of rows) {
    const itemId = r?.id
    const searchTerm = r?.searchTerm ? String(r.searchTerm).trim() : ''
    if (!itemId || !searchTerm) continue

    try {
      const res = await embyApi.scrape({
        embyAccountId: form.embyAccountId,
        userId: form.userId,
        itemId,
        searchTerm,
        operator: 'manual'
      })
      if (res?.success) {
        r.submitStatus = 'SUCCESS'
        r.submitMessage = res?.message || '已加入队列'
      } else {
        r.submitStatus = 'FAILED'
        r.submitMessage = res?.message || '提交失败'
      }
    } catch (e) {
      r.submitStatus = 'FAILED'
      r.submitMessage = '提交失败'
    } finally {
      batchScrapeProgress.done++
    }
  }

  batchScrapeSubmitting.value = false
  await loadScrapeTasks()
  if (needPollScrape()) {
    startScrapePolling()
  }
}

const deleteOthers = async (group) => {
  const keepId = keepSelection[group.name]
  const deleteIds = (group.items || []).map(it => it.id).filter(id => id && id !== keepId)
  if (deleteIds.length === 0) return

  await confirmDialog(`确定删除 ${deleteIds.length} 个重复项目吗？`, '提示', { type: 'warning' })
  const res = await embyApi.deleteDuplicates({
    embyAccountId: form.embyAccountId,
    keepId,
    deleteIds,
    operator: 'manual'
  })
  if (res.success) {
    toast.success(res.message || '已删除')
    await searchDuplicates()
  } else {
    toast.error(res.message || '删除失败')
  }
}

const addItemToWhitelist = async (item, group) => {
  if (!item?.id) return
  try {
    await confirmDialog(
      `确认将该条目加入白名单？\n${item.name || item.id}`,
      '加入白名单',
      { type: 'warning' }
    )
    const reason = `Emby重复项${group?.name ? (': ' + group.name) : ''}`
    const res = await duplicateApi.addToWhitelist(String(item.id), null, item.path || item.name || String(item.id), reason)
    if (res.success) {
      toast.success('已加入白名单')
      await loadWhitelist()
    } else {
      toast.error(res.message || '加入白名单失败')
    }
  } catch (e) {
    if (e !== 'cancel') {
      toast.error('加入白名单失败')
    }
  }
}

const addGroupToWhitelist = async (group) => {
  const items = (group?.items || []).filter(it => it?.id)
  if (items.length === 0) return
  try {
    await confirmDialog(
      `确认将该重复组的 ${items.length} 个条目全部加入白名单？\n${group?.name || ''}`,
      '整组加入白名单',
      { type: 'warning' }
    )
    let ok = 0
    let failed = 0
    for (const it of items) {
      try {
        const reason = `Emby重复组: ${group?.name || ''}`.trim()
        const r = await duplicateApi.addToWhitelist(String(it.id), null, it.path || it.name || String(it.id), reason)
        if (r?.success) ok++
        else failed++
      } catch (e) {
        failed++
      }
    }
    if (ok > 0) {
      toast.success(`已加入白名单：${ok} 条${failed ? ('，失败 ' + failed + ' 条') : ''}`)
      await loadWhitelist()
    } else {
      toast.error('加入白名单失败')
    }
  } catch (e) {
    if (e !== 'cancel') {
      toast.error('加入白名单失败')
    }
  }
}

const formatSize = (bytes) => {
  if (bytes === 0 || bytes == null) return 'N/A'
  const k = 1024
  const sizes = ['B', 'KB', 'MB', 'GB', 'TB']
  const i = Math.floor(Math.log(bytes) / Math.log(k))
  return parseFloat((bytes / Math.pow(k, i)).toFixed(2)) + ' ' + sizes[i]
}

const formatTime = (time) => {
  if (!time) return '-'
  return dayjs(time).format('YYYY-MM-DD HH:mm:ss')
}

const onlyMismatch = ref(true)
const npPage = ref(1)
const npPageSize = ref(20)
const npTotal = ref(0)
const namePathRows = ref([])
const loadingNamePath = ref(false)

const searchNamePath = async () => {
  if (!canSearch.value) return
  try {
    loadingNamePath.value = true
    const res = await embyApi.namePathCheck({
      embyAccountId: form.embyAccountId,
      userId: form.userId,
      libraryId: form.libraryId || null,
      includeItemTypes: form.includeItemTypes,
      excludePathContains: form.excludePathContains || null,
      onlyMismatch: onlyMismatch.value ? true : null,
      page: npPage.value - 1,
      size: npPageSize.value
    })
    if (res.success && res.data) {
      namePathRows.value = res.data.content || []
      npTotal.value = res.data.totalElements || 0
    } else {
      toast.error(res.message || '查询失败')
    }
  } finally {
    loadingNamePath.value = false
  }
}

const onNpSizeChange = async (s) => {
  npPageSize.value = s
  npPage.value = 1
  await searchNamePath()
}

const exportNamePath = async () => {
  if (!canSearch.value) return
  try {
    const res = await embyApi.exportNamePathCheck({
      embyAccountId: form.embyAccountId,
      userId: form.userId,
      libraryId: form.libraryId || null,
      includeItemTypes: form.includeItemTypes,
      excludePathContains: form.excludePathContains || null,
      onlyMismatch: onlyMismatch.value ? true : null
    })
    const blob = res.data instanceof Blob ? res.data : new Blob([res.data], { type: 'text/csv;charset=utf-8;' })
    const link = document.createElement('a')
    link.href = URL.createObjectURL(blob)
    link.download = `emby_name_path_check_${new Date().toISOString().slice(0, 10)}.csv`
    link.click()
    toast.success('已导出')
  } catch (e) {
    toast.error('导出失败')
  }
}

// 顶栏刷新：账号 / 白名单 / 刮削任务
usePageRefresh(() => Promise.all([loadAccounts(), loadWhitelist(), loadScrapeTasks()]))

onMounted(async () => {
  loadSavedDuplicates()
  await loadAccounts()
  await loadWhitelist()
  await loadScrapeTasks()
  if (needPollScrape()) {
    startScrapePolling()
  }
})

onUnmounted(() => {
  stopScrapePolling()
  disconnectProgressWebSocket()
})

watch(
  () => scrapeDialogVisible.value,
  (v) => {
    if (!v) scraping.value = false
  }
)

watch(
  () => [form.embyAccountId, form.userId, form.libraryId, form.includeItemTypes, form.excludePathContains, dupPage.value, dupPageSize.value],
  () => saveDuplicates()
)

watch(
  keepSelection,
  () => saveDuplicates(),
  { deep: true }
)

watch(
  () => form.embyAccountId,
  async () => {
    for (const k of Object.keys(scrapeTaskStatusMap)) delete scrapeTaskStatusMap[k]
    scrapeTaskPage.value = 1
    await loadScrapeTasks()
    if (needPollScrape()) {
      startScrapePolling()
    } else {
      stopScrapePolling()
    }
  }
)

watch(
  () => scrapeConditions.libraryId,
  (newVal) => {
    if (newVal) {
      localStorage.setItem('emby-default-library-id', newVal)
    }
  }
)
</script>
