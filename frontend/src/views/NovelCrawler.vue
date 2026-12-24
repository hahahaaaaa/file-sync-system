<template>
  <div class="novel-crawler-page space-y-6">
    <div class="flex flex-wrap items-center justify-between gap-4">
      <div>
        <h1 class="text-2xl font-semibold tracking-heading text-gray-900">{{ viewTitle }}</h1>
        <p class="mt-1 text-sm text-gray-500">{{ viewSubtitle }}</p>
      </div>
      <div class="flex flex-wrap items-center gap-2">
        <router-link v-if="activeTab === 'library'" :to="{ name: 'NovelCrawler', query: { tab: 'duplicates' } }"
          class="inline-flex h-9 items-center gap-2 rounded px-4 text-sm font-medium shadow-border hover:bg-gray-50 max-md:h-11">
          作品排重 <span aria-hidden="true">↗</span>
        </router-link>
        <GButton icon="RefreshCw" :loading="loading.tasks || loading.novels" @click="fetchAll">刷新</GButton>
        <GButton v-if="view === 'crawler'" type="primary" icon="Plus" @click="openCreateTask">新建任务</GButton>
      </div>
    </div>

    <NovelToolsDialog v-if="toolMode" :mode="toolMode" :article-id="currentNovel?.id" :rules="rules"
      :rule-type="ruleType" @close="toolMode = ''" @changed="refreshToolData" />
    <GTabs ref="pageTabs" v-model="activeTab" :tabs="visibleTabs">
      <!-- 采集任务 -->
      <div v-if="activeTab === 'tasks'" class="space-y-4">
        <div class="grid grid-cols-2 gap-3 lg:grid-cols-4">
          <div class="g-card p-4">
            <div class="text-xs text-gray-500">会员剩余额度</div>
            <div class="mt-1 text-lg font-semibold tabular-nums text-gray-900">{{ formatNumber(quotaSummary.totalRemainingChapters) }} 章</div>
            <div class="mt-0.5 flex items-center gap-1 text-[11px] text-gray-400">
              <span>{{ quotaSummary.memberAccounts }} 个会员账户</span>
              <span v-if="quotaSummary.nearestExpireAt">· {{ formatQuotaExpire(quotaSummary.nearestExpireAt) }} 到期</span>
              <span class="shrink-0 rounded px-1" :class="wsConnected ? 'bg-success/10 text-success-text' : 'bg-warning/10 text-warning-text'">
                {{ wsConnected ? '实时' : '1s 兜底' }}
              </span>
            </div>
          </div>
          <div class="g-card p-4">
            <div class="text-xs text-gray-500">活跃任务</div>
            <div class="mt-1 text-lg font-semibold tabular-nums text-gray-900">{{ activeTaskCount }} 个</div>
            <div class="mt-0.5 text-[11px] text-gray-400">本页共 {{ tasks.length }} 个任务</div>
          </div>
          <div class="g-card p-4">
            <div class="text-xs text-gray-500">本页已采章节</div>
            <div class="mt-1 text-lg font-semibold tabular-nums text-gray-900">{{ formatNumber(pageSavedChapterCount) }}</div>
            <div class="mt-0.5 text-[11px] text-gray-400">本页运行中任务新增章节</div>
          </div>
          <div class="g-card p-4">
            <div class="text-xs text-gray-500">最长预计剩余</div>
            <div class="mt-1 text-lg font-semibold tabular-nums text-gray-900">{{ longestTaskEta > 0 ? formatDuration(longestTaskEta) : '—' }}</div>
            <div class="mt-0.5 text-[11px] text-gray-400">按最近 20 章耗时估算</div>
          </div>
        </div>

        <div class="g-card p-5">
        <div class="mb-4 flex flex-wrap items-start justify-between gap-3">
          <div>
            <h2 class="text-[15px] font-semibold tracking-tight text-gray-900">采集任务</h2>
            <p class="mt-1 text-xs text-gray-500">章节级进度、整任务剩余时间与实时日志均由 WebSocket 推送</p>
          </div>
          <div class="flex flex-wrap items-center gap-2">
            <GButton size="small" icon="Activity" @click="openSchedulerStatus">调度状态</GButton>
            <GButton
              size="small"
              icon="Play"
              :disabled="selectedTasks.length === 0 || submitting.runBatch"
              :loading="submitting.runBatch"
              @click="runSelectedTasks"
            >立即执行</GButton>
            <GButton
              size="small"
              type="danger"
              icon="Trash2"
              :disabled="selectedTasks.length === 0 || submitting.deleteTasks"
              :loading="submitting.deleteTasks"
              @click="deleteSelectedTasks"
            >批量删除</GButton>
            <span class="ws-pill" :class="{ 'is-off': !wsConnected }">
              {{ wsConnected ? '实时推送已连接' : '重连中 · 1 秒兜底' }}
            </span>
          </div>
        </div>
        <div class="mb-4 flex flex-wrap gap-3">
          <div class="w-[140px]">
            <GSelect
              v-model="taskQuery.siteCode"
              clearable
              placeholder="站点"
              :options="sites.map(site => ({ label: site.name, value: site.code }))"
              @change="taskPage = 1; fetchTasks()"
            />
          </div>
          <div class="w-[140px]">
            <GSelect
              v-model="taskQuery.status"
              clearable
              placeholder="状态"
              :options="[
                { label: '等待', value: 'PENDING' },
                { label: '运行中', value: 'RUNNING' },
                { label: '已暂停', value: 'PAUSED' },
                { label: '成功', value: 'SUCCESS' },
                { label: '已取消', value: 'CANCELLED' },
                { label: '失败', value: 'FAILED' }
              ]"
              @change="taskPage = 1; fetchTasks()"
            />
          </div>
          <GButton icon="Search" @click="fetchTasks">查询</GButton>
        </div>

        <div class="hidden min-[769px]:block">
          <GTable
            :data="tasks"
            :columns="[
              { key: 'id', label: 'ID', width: '64px' },
              { key: 'site', label: '站点', width: '100px', slot: 'site' },
              { key: 'status', label: '状态', width: '96px', slot: 'status' },
              { key: 'phase', label: '阶段', width: '96px', slot: 'phase' },
              { key: 'progress', label: '总体进度', width: '200px', slot: 'progress' },
              { key: 'book', label: '当前书籍', width: '240px', slot: 'book' },
              { key: 'eta', label: '预计剩余', width: '170px', slot: 'eta' },
              { key: 'ops', label: '操作', width: '100px', slot: 'ops' }
            ]"
            row-key="id"
            selection
            :selected="selectedTasks"
            :loading="loading.tasks"
            empty-text="暂无采集任务"
            @selection-change="selectedTasks = $event"
          >
            <template #cell-site="{ row }">
              <div class="min-w-0" :title="taskEnvironment(row)">
                <span class="site-mark">{{ getTaskSiteLabel(row) }}</span>
                <div class="mt-1 truncate text-[11px] text-gray-400">{{ getTaskTypeLabel(row.taskType) }}</div>
                <div v-if="taskProxyMismatch(row)" class="mt-1 truncate text-[11px] text-danger-text" title="页面显示的代理与 worker 上报的实际代理不一致，请检查任务代理配置">
                  生效代理与预期不一致：{{ getProxySourceLabel(row.effectiveProxySource) }}
                </div>
              </div>
            </template>
            <template #cell-status="{ row }">
              <span class="status-pill" :class="`status-${row.status?.toLowerCase()}`">{{ getStatusLabel(row.status) }}</span>
            </template>
            <template #cell-phase="{ row }">{{ getPhaseLabel(row.phase) }}</template>
            <template #cell-progress="{ row }">
              <div class="min-w-0 cursor-pointer" @click="openTaskDrawer(row)">
                <div class="flex items-center gap-2.5">
                  <div class="h-1.5 min-w-[90px] flex-1 overflow-hidden rounded-pill bg-gray-100">
                    <i class="block h-full rounded-pill bg-gray-900 transition-[width] duration-500" :style="{ width: `${row.progressPercent || 0}%` }" />
                  </div>
                  <span class="w-9 shrink-0 text-right text-xs font-semibold tabular-nums text-gray-900">{{ row.progressPercent || 0 }}%</span>
                </div>
                <div class="mt-1.5 flex items-center gap-2">
                  <span class="truncate text-[11.5px] text-gray-400">{{ taskOverallText(row) }}</span>
                  <button
                    v-if="row.failedCount"
                    type="button"
                    class="shrink-0 rounded-pill bg-danger-light px-2 py-0.5 text-[11px] font-medium text-danger-text"
                    :title="row.errorMessage || '查看失败日志'"
                    @click.stop="openTaskDrawer(row, 'failed')"
                  >失败 {{ row.failedCount }}</button>
                </div>
                <UaaAccountSchedule :info="scheduleFor(row)" />
              </div>
            </template>
            <template #cell-book="{ row }">
              <div class="w-[240px] max-w-[240px] min-w-0 cursor-pointer" @click="openTaskDrawer(row)">
                <div class="flex min-w-0 items-center gap-1.5">
                  <span class="truncate text-[13px] font-medium text-gray-900">{{ taskBookTitle(row) }}</span>
                  <span class="shrink-0 text-[12px] tabular-nums text-gray-500">{{ taskBookCountText(row) }}</span>
                  <span v-if="taskRemainText(row)" class="remain-pill">{{ taskRemainText(row) }}</span>
                </div>
                <div class="mt-1 truncate text-[11px] text-gray-400">{{ taskChapterTitle(row) || '—' }}</div>
                <div v-if="taskHasChapter(row)" class="mt-1.5 h-1 overflow-hidden rounded-pill bg-gray-100">
                  <i class="block h-full rounded-pill bg-gray-900 transition-[width] duration-500" :style="{ width: `${taskBookPercent(row)}%` }" />
                </div>
              </div>
            </template>
            <template #cell-eta="{ row }">
              <div class="cursor-pointer" @click="openTaskDrawer(row)">
                <div class="text-[13px] font-medium tabular-nums text-gray-900">{{ taskEtaText(row) }}</div>
                <div class="mt-0.5 truncate text-[11px] text-gray-400">{{ taskEtaSub(row) }}</div>
              </div>
            </template>
            <template #cell-ops="{ row }">
              <div class="flex items-center justify-end gap-1">
                <button type="button" title="实时详情" class="task-icon-btn" @click="openTaskDrawer(row)">
                  <LucideIcon name="ListOrdered" :size="14" />
                </button>
                <GDropdown
                  :items="taskActionItems(row)"
                  placement="bottom-end"
                  @command="command => handleTaskCommand(row, command)"
                >
                  <template #trigger>
                    <button type="button" title="更多操作" class="task-icon-btn">
                      <LucideIcon name="MoreHorizontal" :size="14" />
                    </button>
                  </template>
                </GDropdown>
              </div>
            </template>
          </GTable>
        </div>

        <div class="relative min-[769px]:hidden">
          <div v-if="loading.tasks" class="flex justify-center py-10"><GSpin text="加载中..." /></div>
          <GEmpty v-else-if="tasks.length === 0" description="暂无采集任务" />
          <div v-else class="space-y-3">
            <article
              v-for="row in tasks"
              :key="row.id"
              class="g-card cursor-pointer p-4"
              @click="openTaskDrawer(row)"
            >
              <div class="flex items-start justify-between gap-2">
                <div class="min-w-0">
                  <span class="block truncate text-sm font-semibold text-gray-900">任务 #{{ row.id }} · {{ getTaskSiteLabel(row) }}</span>
                  <small class="text-xs text-gray-500">{{ getTaskTypeLabel(row.taskType) }} · {{ getPhaseLabel(row.phase) }}</small>
                </div>
                <span class="status-pill" :class="`status-${row.status?.toLowerCase()}`">{{ getStatusLabel(row.status) }}</span>
              </div>

              <div class="mt-3 flex items-center gap-2.5">
                <div class="h-1.5 min-w-0 flex-1 overflow-hidden rounded-pill bg-gray-100">
                  <i class="block h-full rounded-pill bg-gray-900 transition-[width] duration-500" :style="{ width: `${row.progressPercent || 0}%` }" />
                </div>
                <span class="w-9 shrink-0 text-right text-xs font-semibold tabular-nums text-gray-900">{{ row.progressPercent || 0 }}%</span>
              </div>
              <div class="mt-1.5 truncate text-[11.5px] text-gray-400">{{ taskOverallText(row) }}</div>
              <UaaAccountSchedule :info="scheduleFor(row)" />

              <div class="mt-2 flex flex-wrap items-center gap-1.5">
                <strong class="max-w-full truncate text-[13px] font-medium text-gray-900">{{ taskBookTitle(row) }}</strong>
                <span class="text-[12px] tabular-nums text-gray-500">{{ taskBookCountText(row) }}</span>
                <span v-if="taskRemainText(row)" class="remain-pill">{{ taskRemainText(row) }}</span>
              </div>
              <div class="mt-1 truncate text-[11px] text-gray-400">{{ taskChapterTitle(row) || '—' }}</div>

              <div class="mt-3 flex items-center justify-between gap-2">
                <span class="text-xs text-gray-500">{{ taskEtaDisplay(row) }}</span>
                <div class="flex items-center gap-1" @click.stop>
                  <button type="button" title="实时详情" class="task-icon-btn" @click="openTaskDrawer(row)">
                    <LucideIcon name="ListOrdered" :size="14" />
                  </button>
                  <GDropdown
                    :items="taskActionItems(row)"
                    placement="bottom-end"
                    @command="command => handleTaskCommand(row, command)"
                  >
                    <template #trigger>
                      <button type="button" title="更多操作" class="task-icon-btn">
                        <LucideIcon name="MoreHorizontal" :size="14" />
                      </button>
                    </template>
                  </GDropdown>
                </div>
              </div>
            </article>
          </div>
        </div>

        <div class="mt-4 flex justify-end">
          <GPagination
            v-model="taskPage"
            v-model:page-size="taskPageSize"
            :total="taskTotal"
            :layout="paginationLayout"
            @change="fetchTasks"
          />
        </div>
        </div>
      </div>

      <!-- 小说库 -->
      <div v-else-if="activeTab === 'library'" class="g-card p-5">
        <div class="mb-4 flex flex-wrap items-center gap-2">
          <div class="w-full sm:w-[240px]">
            <GInput v-model="novelQuery.keyword" clearable placeholder="标题、作者、简介或标签" @enter="searchNovels" />
          </div>
          <!-- ≤768 筛选折叠：桌面用 display:contents 让子项继续参与原 flex 布局（像素级零回归） -->
          <div class="max-[768px]:w-full min-[769px]:contents">
            <div
              v-show="!isMobile || libraryFiltersOpen"
              class="flex flex-wrap items-center gap-2 max-[768px]:flex-col max-[768px]:items-stretch min-[769px]:contents"
            >
          <div class="w-full sm:w-[148px]">
            <GSelect
              v-model="novelQuery.siteCode"
              clearable
              placeholder="站点"
              :options="sites.map(site => ({ label: site.name, value: site.code }))"
              @change="onNovelSiteChange"
            />
          </div>
          <div class="w-full sm:w-[120px]">
            <GSelect
              v-model="novelQuery.contentType"
              clearable
              placeholder="全部类型"
              :options="novelContentTypeOptions"
              @change="onNovelContentTypeChange"
            />
          </div>
          <div class="w-full sm:w-[148px]">
            <GSelect
              v-model="novelQuery.tag"
              clearable
              placeholder="标签"
              :options="tags.map(tag => ({ label: tag.name, value: tag.name }))"
              @change="searchNovels"
            />
          </div>
          <div class="w-full sm:w-[148px]">
            <GInput v-model="novelQuery.author" clearable placeholder="作者" @enter="searchNovels" />
          </div>
          <div v-if="novelQuery.siteCode === 'sis001'" class="w-full sm:w-[168px]">
            <GSelect
              v-model="novelQuery.forumId"
              clearable
              placeholder="SIS001版块"
              :options="[
                { label: '文学作者区', value: '322' },
                { label: '原创人生区', value: '383' },
                { label: '长篇收藏区', value: '334' }
              ]"
              @change="searchNovels"
            />
          </div>
          <div class="flex min-h-[32px] items-center gap-2">
            <GSwitch v-model="novelQuery.favorite" @change="searchNovels" />
            <span class="text-sm text-gray-600">只看收藏</span>
          </div>
          <!-- 导入非批量动作：桌面仍在原工具栏，手机收进筛选面板 -->
          <GButton v-if="isMobile" icon="Upload" class="max-[768px]:w-full" @click="openImportDialog">导入</GButton>
            </div>
          </div>
          <div class="w-full sm:w-[150px] max-[768px]:w-[calc(50%-4px)]">
            <GSelect
              v-model="novelQuery.sort"
              placeholder="排序"
              :options="novelSortOptions"
              @change="searchNovels"
            />
          </div>
          <GButton v-if="isMobile" icon="SlidersHorizontal" class="max-[768px]:h-11" :aria-label="`筛选，${activeLibraryFilterCount} 项已激活`" @click="libraryFiltersOpen = !libraryFiltersOpen">
            筛选
            <span v-if="activeLibraryFilterCount" class="rounded-pill bg-badge-blue-bg px-2 py-0.5 text-xs font-medium text-badge-blue-text">{{ activeLibraryFilterCount }}</span>
          </GButton>
          <GButton type="primary" icon="Search" @click="searchNovels">搜索</GButton>
          <GButton v-if="!isMobile" icon="Download" :disabled="selectedNovels.length === 0" @click="openExportDialog">导出</GButton>
          <GButton v-if="!isMobile" icon="Upload" @click="openImportDialog">导入</GButton>
          <GButton
            v-if="!isMobile"
            type="danger"
            icon="Trash2"
            :disabled="selectedNovels.length === 0 || submitting.deleteNovels"
            @click="deleteSelectedNovels"
          >批量删除</GButton>
          <div
            class="ml-auto inline-flex items-center gap-1 rounded-md bg-gray-50 p-1 shadow-border-light"
            role="group"
            aria-label="小说库展示方式"
          >
            <button
              type="button"
              class="novel-view-tab"
              :class="{ 'novel-view-tab--active': novelViewMode === 'list' }"
              :aria-pressed="novelViewMode === 'list'"
              title="列表展示"
              @click="setNovelView('list')"
            >
              <LucideIcon name="List" :size="14" />
              <span>列表</span>
            </button>
            <button
              type="button"
              class="novel-view-tab"
              :class="{ 'novel-view-tab--active': novelViewMode === 'grid' }"
              :aria-pressed="novelViewMode === 'grid'"
              title="图标展示"
              @click="setNovelView('grid')"
            >
              <LucideIcon name="LayoutGrid" :size="14" />
              <span>图标</span>
            </button>
          </div>
        </div>

        <div v-if="novelViewMode === 'list'" class="hidden min-[769px]:block">
          <GTable
            :data="novels"
            :columns="[
              { key: 'favorite', label: '收藏', width: '70px', align: 'center', slot: 'favorite' },
              { key: 'title', label: '标题', slot: 'title' },
              { key: 'latestChapter', label: '最新章节', slot: 'latestChapter' },
              { key: 'author', label: '作者', width: '130px', slot: 'author' },
              { key: 'site', label: '站点', width: '110px', slot: 'site' },
              { key: 'category', label: '分类', width: '120px', slot: 'category' },
              { key: 'pornRate', label: '肉量', width: '84px', slot: 'pornRate' },
              { key: 'wordCount', label: '字数', width: '104px', slot: 'wordCount' },
              { key: 'tags', label: '标签', slot: 'tags' },
              { key: 'forumName', label: '版块', width: '120px', slot: 'forumName' },
              { key: 'intro', label: '简介', slot: 'intro' },
              { key: 'updated', label: '更新', width: '170px', slot: 'updated' },
              { key: 'ops', label: '操作', width: '250px', slot: 'ops', stickyRight: true }
            ]"
            row-key="id"
            selection
            :selected="selectedNovels"
            :loading="loading.novels"
            empty-text="暂无小说"
            @selection-change="selectedNovels = $event"
          >
            <template #cell-favorite="{ row }">
              <button
                type="button"
                :title="row.favorite ? '取消收藏' : '收藏'"
                class="task-icon-btn"
                :class="{ 'task-icon-btn--active': row.favorite }"
                :disabled="submitting.favorite === row.id"
                @click="toggleFavorite(row)"
              >
                <LucideIcon v-if="submitting.favorite === row.id" name="LoaderCircle" :size="14" class="animate-spin" />
                <LucideIcon v-else name="Heart" :size="14" />
              </button>
            </template>
            <template #cell-title="{ row }">
              <div class="flex items-center gap-1.5">
                <span v-if="row.contentType === 'comic'" class="tag-pill muted shrink-0">漫画</span>
                <button
                  type="button"
                  class="block max-w-[220px] truncate text-left text-[13px] font-medium text-gray-900 hover:text-link hover:underline"
                  :title="row.title || '-'"
                  @click.stop="openNovelDetail(row)"
                >{{ row.title || '-' }}</button>
              </div>
            </template>
            <template #cell-latestChapter="{ row }">
              <div class="max-w-[180px] truncate" :title="formatLatestChapter(row.latestChapter)">{{ formatLatestChapter(row.latestChapter) }}</div>
            </template>
            <template #cell-author="{ row }">
              <div class="max-w-[130px] truncate" :title="row.author">{{ row.author || '-' }}</div>
            </template>
            <template #cell-site="{ row }">{{ getSiteName(row.siteCode) }}</template>
            <template #cell-category="{ row }">
              <div class="max-w-[120px] truncate" :title="row.category">{{ formatCategories(row.category) }}</div>
            </template>
            <template #cell-pornRate="{ row }">
                <span v-if="row.siteCode !== 'pixiv'" class="text-[13px] tabular-nums text-gray-700">{{ formatPornRate(row.pornRate) }}</span>
            </template>
            <template #cell-wordCount="{ row }">
              <span class="text-[13px] tabular-nums text-gray-700" :title="`${formatNumber(row.wordCount)} 字`">{{ formatWordCount(row.wordCount) }}</span>
            </template>
            <template #cell-tags="{ row }">
              <div class="flex max-w-[160px] flex-wrap gap-1">
                <button v-for="tag in (row.tags || []).slice(0, 3)" :key="tag" type="button" class="tag-pill" @click.stop="filterByTag(tag)">{{ tag }}</button>
                <span v-if="(row.tags || []).length > 3" class="tag-pill muted">+{{ row.tags.length - 3 }}</span>
              </div>
            </template>
            <template #cell-forumName="{ row }">
              <div class="max-w-[120px] truncate" :title="row.forumName">{{ row.forumName || '-' }}</div>
            </template>
            <template #cell-intro="{ row }">
              <div class="max-w-[240px] truncate" :title="row.intro">{{ row.intro || '-' }}</div>
            </template>
            <template #cell-updated="{ row }">{{ formatTime(row.lastCrawledAt) }}</template>
            <template #cell-ops="{ row }">
              <div class="flex items-center gap-1">
                <button type="button" title="查看" class="task-icon-btn" @click="openNovelDetail(row)">
                  <LucideIcon name="Eye" :size="14" />
                </button>
                <button type="button" title="阅读" class="task-icon-btn" @click="openNovelReader(row)">
                  <LucideIcon name="BookOpen" :size="14" />
                </button>
                <button
                  type="button"
                  title="重爬整本"
                  class="task-icon-btn"
                  :disabled="submitting.recrawl === row.id"
                  @click="recrawlNovel(row)"
                >
                  <LucideIcon v-if="submitting.recrawl === row.id" name="LoaderCircle" :size="14" class="animate-spin" />
                  <LucideIcon v-else name="RotateCw" :size="14" />
                </button>
                <button type="button" title="删除" class="task-icon-btn task-icon-btn--danger" @click="deleteNovel(row)">
                  <LucideIcon name="Trash2" :size="14" />
                </button>
              </div>
            </template>
          </GTable>
        </div>

        <div v-if="novelViewMode === 'list'" class="relative min-[769px]:hidden">
          <div v-if="loading.novels" class="flex justify-center py-10"><GSpin text="加载中..." /></div>
          <GEmpty v-else-if="novels.length === 0" description="暂无小说" />
          <div v-else class="space-y-3">
            <article v-for="row in novels" :key="row.id" class="g-card p-4">
              <div class="flex items-start gap-2">
                <GCheckbox :model-value="isNovelSelected(row)" @change="checked => toggleNovelSelection(row, checked)" />
                <div class="min-w-0 flex-1">
                  <span class="block truncate text-sm font-semibold text-gray-900">{{ row.title || '未命名小说' }}</span>
                  <small class="text-xs text-gray-500">{{ row.author || '未知作者' }} / {{ getSiteName(row.siteCode) }}</small>
                </div>
                <button
                  type="button"
                  :title="row.favorite ? '取消收藏' : '收藏'"
                  class="task-icon-btn"
                  :class="{ 'task-icon-btn--active': row.favorite }"
                  :disabled="submitting.favorite === row.id"
                  @click="toggleFavorite(row)"
                >
                  <LucideIcon v-if="submitting.favorite === row.id" name="LoaderCircle" :size="14" class="animate-spin" />
                  <LucideIcon v-else name="Heart" :size="14" />
                </button>
              </div>

              <div class="mt-3 grid grid-cols-2 gap-3">
                <div>
                  <span class="block text-xs text-gray-500">最新章节</span>
                  <strong class="text-sm font-medium text-gray-900 max-md:line-clamp-2">{{ formatLatestChapter(row.latestChapter) }}</strong>
                </div>
                <div>
                  <span class="block text-xs text-gray-500">分类</span>
                  <strong class="text-sm font-medium text-gray-900">{{ formatCategories(row.category) }}</strong>
                </div>
                <div v-if="row.siteCode !== 'pixiv'">
                  <span class="block text-xs text-gray-500">肉量</span>
                  <strong class="text-sm font-medium text-gray-900">{{ formatPornRate(row.pornRate) }}</strong>
                </div>
                <div>
                  <span class="block text-xs text-gray-500">字数</span>
                  <strong class="text-sm font-medium text-gray-900">{{ formatWordCount(row.wordCount) }}</strong>
                </div>
                <div>
                  <span class="block text-xs text-gray-500">更新</span>
                  <strong class="text-sm font-medium text-gray-900">{{ formatTime(row.lastCrawledAt) }}</strong>
                </div>
              </div>

              <div v-if="row.forumName || row.intro" class="mt-3">
                <span class="block text-xs text-gray-500">{{ row.forumName || '简介' }}</span>
                <strong class="text-sm font-medium text-gray-900 max-md:line-clamp-2">{{ row.intro || '-' }}</strong>
              </div>

              <div v-if="(row.tags || []).length" class="mt-3 flex flex-wrap gap-1">
                <button v-for="tag in (row.tags || []).slice(0, 4)" :key="tag" type="button" class="tag-pill" @click.stop="filterByTag(tag)">{{ tag }}</button>
                <span v-if="(row.tags || []).length > 4" class="tag-pill muted">+{{ row.tags.length - 4 }}</span>
              </div>

              <!-- flex-wrap：与图标卡片保持一致，按钮增多时换行而不是撑宽卡片 -->
              <div class="mt-3 flex flex-wrap items-center gap-1">
                <button type="button" title="查看" class="task-icon-btn" @click="openNovelDetail(row)">
                  <LucideIcon name="Eye" :size="14" />
                </button>
                <button type="button" title="阅读" class="task-icon-btn" @click="openNovelReader(row)">
                  <LucideIcon name="BookOpen" :size="14" />
                </button>
                <button
                  type="button"
                  title="重爬整本"
                  class="task-icon-btn"
                  :disabled="submitting.recrawl === row.id"
                  @click="recrawlNovel(row)"
                >
                  <LucideIcon v-if="submitting.recrawl === row.id" name="LoaderCircle" :size="14" class="animate-spin" />
                  <LucideIcon v-else name="RotateCw" :size="14" />
                </button>
                <button type="button" title="删除" class="task-icon-btn task-icon-btn--danger" @click="deleteNovel(row)">
                  <LucideIcon name="Trash2" :size="14" />
                </button>
              </div>
            </article>
          </div>
        </div>

        <!-- 图标（封面卡片）展示 -->
        <div v-if="novelViewMode === 'grid'" class="space-y-3">
          <div class="flex flex-wrap items-center justify-between gap-2">
            <GCheckbox :model-value="allPageNovelsSelected" @change="checked => toggleAllPageNovels(checked)">全选本页</GCheckbox>
            <div class="flex items-center gap-2">
              <span class="text-xs text-gray-500">共 {{ novels.length }} 部 · 已选 {{ selectedNovels.length }} 部</span>
              <button
                type="button"
                class="text-xs text-gray-500 underline-offset-2 hover:text-gray-900 hover:underline disabled:cursor-not-allowed disabled:opacity-50"
                :disabled="coverBackfill.running"
                :title="coverBackfill.running ? '正在后台按 cover_base64 为空拉图回填' : '批量下载缺失的封面并写回 cover_base64'"
                @click="startCoverBackfill"
              >
                {{ coverBackfill.running ? `封面回填中 ${coverBackfill.scanned}/${coverBackfill.total}` : '回填封面' }}
              </button>
            </div>
          </div>
          <div v-if="loading.novels" class="flex justify-center py-10"><GSpin text="加载中..." /></div>
          <GEmpty v-else-if="novels.length === 0" description="暂无小说" />
          <div v-else class="grid grid-cols-2 gap-3 sm:grid-cols-3 lg:grid-cols-4 2xl:grid-cols-5">
            <article
              v-for="row in novels"
              :key="row.id"
              class="g-card group flex min-w-0 flex-col overflow-hidden"
              :class="{ 'shadow-elevated': isNovelSelected(row) }"
            >
              <div
                class="relative aspect-[3/4] w-full cursor-pointer overflow-hidden bg-gray-50"
                @click="openNovelDetail(row)"
              >
                <img
                  v-if="novelCoverSrc(row)"
                  :src="novelCoverSrc(row)"
                  :alt="row.title || '小说封面'"
                  loading="lazy"
                  class="h-full w-full object-cover transition-transform duration-300 group-hover:scale-[1.02]"
                  @error="markCoverError(row)"
                />
                <div
                  v-else
                  class="flex h-full w-full flex-col items-center justify-center gap-2 bg-gradient-to-br from-gray-50 via-white to-gray-100"
                >
                  <LucideIcon name="BookOpen" :size="30" class="text-gray-300" />
                  <span class="max-w-[80%] truncate px-2 text-[11px] text-gray-400">{{ formatCategories(row.category) }}</span>
                </div>
                <div class="absolute left-2 top-2" @click.stop>
                  <GCheckbox :model-value="isNovelSelected(row)" @change="checked => toggleNovelSelection(row, checked)" />
                </div>
                <button
                  type="button"
                  :title="row.favorite ? '取消收藏' : '收藏'"
                  class="absolute right-2 top-2 flex h-7 w-7 items-center justify-center rounded-pill bg-white/90 shadow-border-light backdrop-blur-sm transition-colors hover:text-danger-text"
                  :class="row.favorite ? 'text-danger-text' : 'text-gray-500'"
                  :disabled="submitting.favorite === row.id"
                  @click.stop="toggleFavorite(row)"
                >
                  <LucideIcon v-if="submitting.favorite === row.id" name="LoaderCircle" :size="14" class="animate-spin" />
                  <LucideIcon v-else name="Heart" :size="14" />
                </button>
                <span class="absolute bottom-2 left-2 rounded-pill bg-black/55 px-2 py-0.5 text-[11px] font-medium text-white backdrop-blur-sm">
                  {{ getSiteName(row.siteCode) }}<template v-if="row.contentType === 'comic'"> · 漫画</template>
                </span>
              </div>
              <div class="grid flex-1 grid-cols-1 content-start gap-1.5 p-3">
                <div class="novel-card-title cursor-pointer text-sm font-semibold text-gray-900" :title="row.title" @click="openNovelDetail(row)">
                  {{ row.title || '未命名小说' }}
                </div>
                <div class="flex flex-wrap items-center gap-x-1.5 gap-y-0.5 text-xs text-gray-500">
                  <span class="novel-card-line w-full min-[769px]:w-auto" :title="row.author">{{ row.author || '未知作者' }}</span>
                  <span class="hidden shrink-0 text-gray-300 min-[769px]:inline">·</span>
                  <span class="novel-card-line" :title="formatCategories(row.category)">{{ formatCategories(row.category) }}</span>
                  <span v-if="row.siteCode !== 'pixiv' && Number(row.pornRate) > 0" class="shrink-0 rounded-pill bg-gray-100 px-1.5 py-0.5 text-[10px] font-medium text-gray-600">肉 {{ formatPornRate(row.pornRate) }}</span>
                </div>
                <div v-if="(row.tags || []).length" class="flex flex-wrap gap-1">
                  <button v-for="tag in (row.tags || []).slice(0, 3)" :key="tag" type="button" class="tag-pill" @click.stop="filterByTag(tag)">{{ tag }}</button>
                  <span v-if="row.tags.length > 3" class="tag-pill muted">+{{ row.tags.length - 3 }}</span>
                </div>
                <div class="novel-card-line text-xs text-gray-500" :title="formatLatestChapter(row.latestChapter)">
                  最新：{{ formatLatestChapter(row.latestChapter) }}
                </div>
                <div class="truncate text-[11px] text-gray-400">字数：{{ formatWordCount(row.wordCount) }}</div>
                <div class="truncate text-[11px] text-gray-400">更新：{{ formatTime(row.lastCrawledAt) }}</div>
                <!-- flex-wrap：375 下 2 列卡片里 4 个 44×44 按钮必然撑破卡片（内容宽 ~129px），换行而不是被 overflow-hidden 裁掉 -->
                <div class="mt-auto flex flex-wrap items-center justify-end gap-0.5 pt-1.5">
                  <button type="button" title="查看" class="novel-card-btn" @click="openNovelDetail(row)">
                    <LucideIcon name="Eye" :size="13" />
                  </button>
                  <button type="button" title="阅读" class="novel-card-btn" @click="openNovelReader(row)">
                    <LucideIcon name="BookOpen" :size="13" />
                  </button>
                  <button
                    type="button"
                    title="重爬整本"
                    class="novel-card-btn"
                    :disabled="submitting.recrawl === row.id"
                    @click="recrawlNovel(row)"
                  >
                    <LucideIcon v-if="submitting.recrawl === row.id" name="LoaderCircle" :size="13" class="animate-spin" />
                    <LucideIcon v-else name="RotateCw" :size="13" />
                  </button>
                  <button type="button" title="删除" class="novel-card-btn novel-card-btn--danger" @click="deleteNovel(row)">
                    <LucideIcon name="Trash2" :size="13" />
                  </button>
                </div>
              </div>
            </article>
          </div>
        </div>

        <div class="mt-4 flex justify-end">
          <GPagination
            v-model="novelPage"
            v-model:page-size="novelPageSize"
            :total="novelTotal"
            :layout="paginationLayout"
            @change="fetchNovels"
          />
        </div>

        <!-- ≤768 批量动作统一从底部动作条出：桌面 4 个按钮保持原样 -->
        <GSelectionBar
          v-model="selectedNovels"
          :count-label="`已选 ${selectedNovels.length} 本`"
          :primary="libraryBatchPrimary"
          :secondary="libraryBatchSecondary"
          :more="libraryBatchMore"
          @command="handleLibraryBatchCommand"
        />
      </div>


      <!-- 最近观看：小说 + 漫画共用阅读进度表，按 last_read_at 倒序 -->
      <div v-else-if="activeTab === 'recent'" class="g-card p-5">
        <div class="mb-4 flex flex-wrap items-center justify-between gap-2">
          <div>
            <h3 class="text-base font-semibold text-gray-900">最近观看</h3>
            <p class="mt-1 text-xs text-gray-500">按最近阅读时间排序，小说与漫画都在这里；点击卡片继续上次的章节</p>
          </div>
          <GButton icon="RefreshCw" :loading="loading.recent" @click="fetchRecent">刷新</GButton>
        </div>

        <div v-if="loading.recent" class="flex justify-center py-10"><GSpin text="加载中..." /></div>
        <GEmpty v-else-if="recentReading.length === 0" description="还没有阅读记录，去小说库挑一本开始读吧" />
        <div v-else class="grid gap-3 sm:grid-cols-2 xl:grid-cols-3">
          <article
            v-for="item in recentReading"
            :key="item.articleId"
            class="flex gap-3 rounded-md bg-white p-3 shadow-border-light transition-shadow hover:shadow-card"
          >
            <img
              v-if="item.coverUrl"
              :src="novelsApi.coverUrl(item.articleId)"
              class="h-[104px] w-[74px] shrink-0 rounded object-cover"
              alt="封面"
            />
            <div v-else class="flex h-[104px] w-[74px] shrink-0 items-center justify-center rounded bg-gray-100 text-gray-400">
              <LucideIcon name="BookOpen" :size="22" />
            </div>
            <div class="flex min-w-0 flex-1 flex-col">
              <p class="truncate text-sm font-semibold text-gray-900" :title="item.articleTitle">{{ item.articleTitle || `#${item.articleId}` }}</p>
              <p class="mt-0.5 truncate text-xs text-gray-500">{{ item.author || '未知作者' }}</p>
              <p class="mt-1 truncate text-xs text-gray-500" :title="item.chapterTitle">
                读到 {{ item.chapterNo ? `第 ${item.chapterNo} 章` : '开头' }}<span v-if="item.chapterTitle"> · {{ item.chapterTitle }}</span>
              </p>
              <div class="mt-2 h-1.5 overflow-hidden rounded-pill bg-gray-100">
                <i class="block h-full rounded-pill bg-gray-900" :style="{ width: `${Math.min(100, Number(item.progressPercent) || 0)}%` }" />
              </div>
              <div class="mt-auto flex items-center justify-between gap-2 pt-2">
                <span class="text-[11px] text-gray-400">{{ formatRecentTime(item.lastReadAt) }}</span>
                <GButton size="small" type="primary" icon="BookOpen" @click="continueReading(item)">继续阅读</GButton>
              </div>
            </div>
          </article>
        </div>
      </div>

      <!-- 采集规则 -->
      <div v-else-if="activeTab === 'rules'" class="g-card p-5">
        <div class="mb-4 flex flex-wrap items-center justify-between gap-2">
          <h3 class="text-base font-semibold text-gray-900">章节与正文规则</h3>
          <div class="flex flex-wrap items-center gap-2">
            <GButton icon="ListOrdered" :disabled="loading.rules || rules.length < 2" @click="toolMode = 'order'">调整顺序</GButton>
            <GButton icon="RefreshCw" :loading="loading.rules" @click="fetchRules">刷新</GButton>
            <GButton icon="Download" @click="exportRules">导出</GButton>
            <GButton icon="Upload" @click="triggerRuleImport">导入</GButton>
            <input
              ref="ruleImportInput"
              type="file"
              accept="application/json,.json"
              class="hidden"
              @change="onRuleImportFile"
            />
            <GButton type="primary" icon="Plus" @click="openRuleDialog()">新增规则</GButton>
          </div>
        </div>

        <div class="mb-4">
          <GRadioGroup v-model="ruleType" @change="fetchRules">
            <GRadio v-for="item in ruleTypeOptions" :key="item.value" :value="item.value" :label="item.label" />
          </GRadioGroup>
        </div>

        <div class="hidden min-[769px]:block">
          <GTable
            :data="rules"
            :columns="[
              { key: 'enabled', label: '启用', width: '76px', slot: 'enabled' },
              { key: 'name', label: '名称', slot: 'name' },
              ...(isPatternRuleType ? [{ key: 'ruleKey', label: '规则键', slot: 'ruleKey' }] : []),
              { key: 'order', label: '手动排序', width: '150px', slot: 'order' },
              { key: 'pattern', label: '规则', slot: 'pattern' },
              ...(ruleType === 'replace' ? [{ key: 'replacement', label: '替换为', slot: 'replacement' }] : []),
              ...(ruleType !== 'replace' ? [{ key: 'example', label: '示例', slot: 'example' }] : []),
              { key: 'ops', label: '操作', width: '110px', slot: 'ops' }
            ]"
            row-key="id"
            :loading="loading.rules"
            empty-text="暂无采集规则"
          >
            <template #cell-enabled="{ row }">
              <GSwitch :model-value="ruleEnabled(row)" @change="toggleRule(row, $event)" />
            </template>
            <template #cell-name="{ row }">
              <div class="max-w-[180px] truncate" :title="row.name">{{ row.name || '-' }}</div>
            </template>
            <template #cell-order="{ row }">
              <div>{{ ruleOrder(row) }}</div>
              <div v-if="ruleType === 'replace'" class="text-xs text-gray-500">{{ ruleStageLabel(row) }} · 执行 {{ row.effectiveOrder + 1 }}</div>
            </template>
            <template #cell-ruleKey="{ row }">
              <div class="max-w-[200px] truncate font-mono text-[12px] text-gray-600" :title="row.key">{{ row.key || '-' }}</div>
            </template>
            <template #cell-pattern="{ row }">
              <div class="max-w-[360px] truncate font-mono text-[13px]" :title="rulePattern(row)">{{ rulePattern(row) || '-' }}</div>
            </template>
            <template #cell-replacement="{ row }">
              <div class="max-w-[140px] truncate" :title="row.replacement">{{ row.replacement || '空' }}</div>
            </template>
            <template #cell-example="{ row }">
              <div class="max-w-[180px] truncate" :title="row.example">{{ row.example || '-' }}</div>
            </template>
            <template #cell-ops="{ row }">
              <div class="flex items-center gap-1">
                <button type="button" title="编辑" class="task-icon-btn" @click="openRuleDialog(row)">
                  <LucideIcon name="Pencil" :size="14" />
                </button>
                <button type="button" title="删除" class="task-icon-btn task-icon-btn--danger" @click="deleteRule(row)">
                  <LucideIcon name="Trash2" :size="14" />
                </button>
              </div>
            </template>
          </GTable>
        </div>

        <div class="relative min-[769px]:hidden">
          <div v-if="loading.rules" class="flex justify-center py-10"><GSpin text="加载中..." /></div>
          <GEmpty v-else-if="rules.length === 0" description="暂无采集规则" />
          <div v-else class="space-y-3">
            <article v-for="row in rules" :key="row.id" class="g-card p-4">
              <div class="flex items-start justify-between gap-2">
                <div class="min-w-0">
                  <span class="block truncate text-sm font-semibold text-gray-900">{{ row.name || `规则 #${row.id}` }}</span>
                  <small class="text-xs text-gray-500">{{ ruleTypeLabel }} / 排序 {{ ruleOrder(row) }}
                    <span v-if="ruleType === 'replace'"> · {{ ruleStageLabel(row) }} · 执行 {{ row.effectiveOrder + 1 }}</span></small>
                </div>
                <GSwitch :model-value="ruleEnabled(row)" @change="toggleRule(row, $event)" />
              </div>

              <div v-if="isPatternRuleType" class="mt-3">
                <span class="block text-xs text-gray-500">规则键</span>
                <strong class="break-all font-mono text-[12px] font-medium text-gray-700">{{ row.key || '-' }}</strong>
              </div>

              <div class="mt-3">
                <span class="block text-xs text-gray-500">规则</span>
                <strong class="break-all font-mono text-[13px] font-medium text-gray-900">{{ rulePattern(row) || '-' }}</strong>
              </div>
              <div v-if="ruleType === 'replace'" class="mt-3">
                <span class="block text-xs text-gray-500">替换为</span>
                <strong class="text-sm font-medium text-gray-900">{{ row.replacement || '空' }}</strong>
              </div>
              <div v-if="ruleType !== 'replace'" class="mt-3">
                <span class="block text-xs text-gray-500">示例</span>
                <strong class="text-sm font-medium text-gray-900">{{ row.example || '-' }}</strong>
              </div>

              <div class="mt-3 flex items-center gap-1">
                <button type="button" title="编辑" class="task-icon-btn" @click="openRuleDialog(row)">
                  <LucideIcon name="Pencil" :size="14" />
                </button>
                <button type="button" title="删除" class="task-icon-btn task-icon-btn--danger" @click="deleteRule(row)">
                  <LucideIcon name="Trash2" :size="14" />
                </button>
              </div>
            </article>
          </div>
        </div>
      </div>

      <!-- 灌水检测：扫正文里的站点宣传/跨章重复句，一键生成正文替换规则 -->
      <div v-else-if="activeTab === 'water'" class="space-y-4">
        <div class="g-card p-5">
          <div class="mb-4">
            <h3 class="text-base font-semibold text-gray-900">灌水字块检测</h3>
            <p class="mt-1 text-xs text-gray-500">
              扫描已入库正文，找出域名宣传、站点口号、跨章重复的句子；勾选后可一键生成「正文规则」（字面量、替换为空）。
              检测只读，不会改动正文。
            </p>
          </div>

          <div class="grid gap-4">
            <div class="flex flex-wrap items-center gap-3">
              <GRadioGroup v-model="waterForm.mode">
                <GRadio value="novel" label="按小说检测" />
                <GRadio value="text" label="粘贴文本检测" />
              </GRadioGroup>
            </div>

            <div v-if="waterForm.mode === 'novel'" class="grid gap-2">
              <label class="g-label">小说</label>
              <!-- 搜索 + 选择合一：打开下拉即可输入书名/作者，结果就地刷新 -->
              <GSelect
                ref="waterNovelSelectRef"
                v-model="waterForm.articleId"
                :options="waterNovelOptions"
                :placeholder="waterNovelSelectedLabel || '点击选择或搜索小说（书名 / 作者）'"
                @visible-change="onWaterSelectVisible"
              >
                <div
                  class="sticky top-0 -mx-1 -mt-1 mb-1 bg-white px-1 pb-1 pt-1"
                  @click.stop
                >
                  <GInput
                    v-model="waterNovelKeyword"
                    clearable
                    placeholder="输入书名 / 作者后回车搜索"
                    @enter="searchWaterNovels"
                    @click.stop
                  />
                </div>
                <div
                  v-if="waterNovelLoading"
                  class="px-3 py-2 text-sm text-gray-400"
                >搜索中…</div>
                <template v-else>
                  <div
                    v-for="opt in waterNovelOptions"
                    :key="opt.value"
                    class="flex items-center justify-between gap-2 rounded px-3 py-1.5 text-sm transition-colors max-md:min-h-[44px] max-md:py-2.5"
                    :class="waterForm.articleId === opt.value ? 'font-medium text-link' : 'text-gray-600 hover:bg-gray-50'"
                    @click="pickWaterNovel(opt.value)"
                  >
                    <span class="truncate">{{ opt.label }}</span>
                    <span
                      v-if="waterForm.articleId === opt.value"
                      class="shrink-0 text-link"
                      aria-hidden="true"
                    >✓</span>
                  </div>
                  <div v-if="!waterNovelOptions.length" class="px-3 py-2 text-sm text-gray-400">
                    {{ waterNovelKeyword ? '没有匹配的小说' : '暂无小说' }}
                  </div>
                </template>
              </GSelect>
              <p class="text-xs text-gray-400">
                与「小说库」共用同一个搜索接口，但列表独立，不会改动小说库当前页。只列小说（漫画没有文本正文）；
                最近采集的排在前面。
              </p>
            </div>
            <div v-else class="grid gap-2">
              <label class="g-label">正文</label>
              <GTextarea v-model="waterForm.text" :rows="6" placeholder="粘贴要检测的章节正文" />
            </div>

            <div class="grid gap-3 sm:grid-cols-3">
              <label class="grid gap-1.5">
                <span class="g-label">最多扫描章节</span>
                <GInputNumber v-model="waterForm.maxChapters" :min="1" :max="500" />
              </label>
              <label class="grid gap-1.5">
                <span class="g-label">最短句长（字）</span>
                <GInputNumber v-model="waterForm.minLength" :min="2" :max="50" />
              </label>
              <label class="grid gap-1.5">
                <span class="g-label">候选上限</span>
                <GInputNumber v-model="waterForm.top" :min="1" :max="200" />
              </label>
            </div>

            <div class="flex flex-wrap items-center justify-between gap-2">
              <label class="flex items-center gap-2 text-sm text-gray-600">
                <GCheckbox v-model="waterForm.skipCovered" />
                跳过已被现有规则覆盖的句子
              </label>
              <GButton type="primary" icon="ScanSearch" :loading="waterLoading" @click="runWaterDetect">开始检测</GButton>
            </div>
          </div>
        </div>

        <div v-if="waterResult" class="g-card p-5">
          <div class="mb-3 flex flex-wrap items-center gap-x-4 gap-y-1 text-xs text-gray-500">
            <span v-if="waterResult.articleTitle">《{{ waterResult.articleTitle }}》</span>
            <span>扫描 <b class="font-medium text-gray-900">{{ waterResult.scannedChapters }}</b> 章 / {{ (waterResult.scannedChars || 0).toLocaleString() }} 字</span>
            <span>候选 <b class="font-medium text-gray-900">{{ waterResult.candidateCount }}</b> 条</span>
            <span>预计可删 <b class="font-medium text-gray-900">{{ (waterResult.estimatedRemovedChars || 0).toLocaleString() }}</b> 字</span>
          </div>

          <GEmpty v-if="waterResult.candidates.length === 0" description="没有检出可疑句子，正文比较干净" />
          <template v-else>
            <div class="mb-2 flex flex-wrap items-center justify-between gap-2">
              <label class="flex items-center gap-2 text-sm text-gray-600">
                <GCheckbox :model-value="waterAllSelected" @change="toggleWaterAll($event)" />
                全选（已选 {{ waterSelected.length }} / {{ waterResult.candidates.length }}）
                <span v-if="waterEditedCount > 0" class="rounded bg-amber-50 px-1.5 py-0.5 text-[11px] text-amber-700">
                  已编辑 {{ waterEditedCount }} 条
                </span>
              </label>
              <GButton
                type="primary"
                icon="Plus"
                :disabled="waterSelected.length === 0"
                :loading="waterGenerating"
                @click="generateWaterRules"
              >生成正文规则</GButton>
            </div>

            <p class="mb-2 text-[11px] leading-5 text-gray-500">
              双击句子或点「编辑」可改成关键字片段（如只留 <code class="rounded bg-gray-100 px-1">uaa点com</code>），
              片段规则比整句规则更耐用；改过的句子不再被「已覆盖」拦截。
            </p>

            <div class="max-h-[520px] overflow-auto rounded-md shadow-border-light">
              <table class="w-full min-w-[640px] text-left text-xs">
                <thead class="sticky top-0 bg-gray-50 text-gray-500">
                  <tr>
                    <th class="w-[44px] px-3 py-2"></th>
                    <th class="px-3 py-2 font-medium">可疑句子</th>
                    <th class="w-[86px] px-3 py-2 font-medium">出现</th>
                    <th class="w-[86px] px-3 py-2 font-medium">章节</th>
                    <th class="w-[72px] px-3 py-2 font-medium">评分</th>
                    <th class="w-[150px] px-3 py-2 font-medium">原因</th>
                  </tr>
                </thead>
                <tbody>
                  <tr v-for="item in waterResult.candidates" :key="item.normalized" class="border-t border-gray-100 align-top">
                    <td class="px-3 py-2">
                      <GCheckbox
                        :model-value="waterSelected.includes(waterTextOf(item))"
                        @change="toggleWaterItem(item, $event)"
                      />
                    </td>
                    <td class="px-3 py-2 text-gray-900">
                      <!-- 编辑态 -->
                      <div v-if="waterEditingKey === item.normalized" class="space-y-2">
                        <GTextarea
                          v-model="waterEditingText"
                          :rows="2"
                          placeholder="改成更通用的片段，例如 uaa点com"
                        />
                        <div class="flex flex-wrap items-center gap-2">
                          <GButton size="small" type="primary" icon="Check" @click="confirmWaterEdit(item)">保存</GButton>
                          <GButton size="small" icon="X" @click="cancelWaterEdit">取消</GButton>
                          <span class="text-[11px] text-gray-400">原文：{{ item.text }}</span>
                        </div>
                      </div>
                      <!-- 展示态 -->
                      <div v-else class="space-y-1">
                        <div class="break-all" @dblclick="startWaterEdit(item)">{{ waterTextOf(item) }}</div>
                        <div class="flex flex-wrap items-center gap-1.5">
                          <button
                            type="button"
                            class="rounded px-1.5 py-0.5 text-[11px] text-gray-500 hover:bg-gray-100 hover:text-gray-900"
                            @click="startWaterEdit(item)"
                          >编辑</button>
                          <template v-for="frag in waterFragmentSuggestions(item)" :key="frag">
                            <button
                              type="button"
                              class="rounded bg-gray-50 px-1.5 py-0.5 text-[11px] text-gray-600 hover:bg-gray-100 hover:text-gray-900"
                              :title="`把这条规则改成：${frag}`"
                              @click="applyWaterFragment(item, frag)"
                            >片段：{{ frag }}</button>
                          </template>
                          <button
                            v-if="waterIsEdited(item)"
                            type="button"
                            class="rounded px-1.5 py-0.5 text-[11px] text-amber-700 hover:bg-amber-50"
                            @click="resetWaterEdit(item)"
                          >还原</button>
                        </div>
                      </div>
                      <span v-if="item.covered" class="mt-1 inline-block rounded bg-gray-100 px-1.5 py-0.5 text-[11px] text-gray-500">已覆盖</span>
                      <span v-if="waterIsEdited(item)" class="mt-1 ml-1 inline-block rounded bg-amber-50 px-1.5 py-0.5 text-[11px] text-amber-700">已编辑</span>
                    </td>
                    <td class="px-3 py-2 tabular-nums text-gray-600">{{ item.occurrences }} 次</td>
                    <td class="px-3 py-2 tabular-nums text-gray-600">{{ item.chapterCount }} 章</td>
                    <td class="px-3 py-2 tabular-nums text-gray-600">{{ item.score }}</td>
                    <td class="px-3 py-2 text-gray-500">{{ item.reason || '-' }}</td>
                  </tr>
                </tbody>
              </table>
            </div>
          </template>
        </div>
      </div>

      <!-- 站点设置 -->
      <div v-else-if="activeTab === 'settings'" class="space-y-6">
        <div class="g-card p-5">
          <div class="mb-4 flex flex-wrap items-start justify-between gap-2">
            <div>
              <h3 class="text-base font-semibold text-gray-900">站点配置</h3>
              <p class="mt-1 text-xs text-gray-500">站点入口、适配器与站点参数；站点参数按适配器的 optionsSchema 动态渲染</p>
            </div>
            <div class="flex flex-wrap items-center gap-2">
              <GButton icon="RefreshCw" :loading="loading.sites" @click="fetchSites">刷新</GButton>
              <GButton type="primary" icon="Plus" @click="openSiteDialog()">新增站点</GButton>
            </div>
          </div>
          <div class="hidden min-[769px]:block">
            <GTable
              :data="sites"
              :columns="[
                { key: 'code', label: '代码', width: '100px' },
                { key: 'name', label: '名称', width: '150px' },
                { key: 'adapter', label: '适配器', width: '120px', slot: 'adapter' },
                { key: 'baseUrl', label: '基础地址', slot: 'baseUrl' },
                { key: 'profileId', label: 'Profile', width: '120px', slot: 'profileId' },
                { key: 'proxySummary', label: '站点代理', width: '150px', slot: 'proxySummary' },
                { key: 'counts', label: '域名/账户', width: '100px', slot: 'counts' },
                { key: 'lastResult', label: '最近校验', width: '150px', slot: 'lastResult' },
                { key: 'enabled', label: '启用', width: '80px', slot: 'enabled' },
                { key: 'ops', label: '操作', width: '120px', slot: 'ops' }
              ]"
              row-key="code"
              :loading="loading.sites"
              empty-text="暂无站点配置"
            >
              <template #cell-baseUrl="{ row }">
                <div class="max-w-[220px] truncate" :title="row.baseUrl">{{ row.baseUrl || '-' }}</div>
              </template>
              <template #cell-adapter="{ row }">
                <div class="max-w-[120px] truncate font-mono text-[12px]" :title="row.adapter">{{ row.adapter || '-' }}</div>
              </template>
              <template #cell-profileId="{ row }">
                <div class="max-w-[120px] truncate font-mono text-[12px]" :title="row.profileId">{{ row.profileId || '-' }}</div>
              </template>
              <template #cell-proxySummary="{ row }">
                <div class="max-w-[150px] truncate" :title="row.proxySummary || ''">
                  {{ row.proxySummary || '未设置' }}
                  <span v-if="row.proxyId && row.proxyEnabled === false" class="text-danger-text">（已禁用）</span>
                </div>
              </template>
              <template #cell-counts="{ row }">{{ row.domainCount || 0 }} / {{ row.activeAccountCount || 0 }}</template>
              <template #cell-lastResult="{ row }">
                <div class="max-w-[150px] truncate" :title="row.lastError || row.lastResult">{{ row.lastResult || '未校验' }}</div>
              </template>
              <template #cell-enabled="{ row }">
                <GSwitch v-model="row.enabled" @change="updateSite(row)" />
              </template>
              <template #cell-ops="{ row }">
                <div class="flex items-center gap-1">
                  <button type="button" title="编辑" class="task-icon-btn" @click="openSiteDialog(row)">
                    <LucideIcon name="Pencil" :size="14" />
                  </button>
                  <button
                    type="button"
                    title="校验"
                    class="task-icon-btn"
                    :disabled="submitting.verifySite === row.code"
                    @click="verifySite(row)"
                  >
                    <LucideIcon name="ShieldCheck" :size="14" />
                  </button>
                  <button type="button" title="删除" class="task-icon-btn task-icon-btn--danger" @click="removeSite(row)">
                    <LucideIcon name="Trash2" :size="14" />
                  </button>
                </div>
              </template>
            </GTable>
          </div>
          <div class="min-[769px]:hidden">
            <div v-if="loading.sites" class="flex justify-center py-10"><GSpin text="加载中..." /></div>
            <GEmpty v-else-if="sites.length === 0" description="暂无站点配置" />
            <div v-else class="space-y-3">
              <article v-for="row in sites" :key="row.code" class="g-card p-4">
                <div class="flex items-start justify-between gap-2">
                  <div class="min-w-0">
                    <span class="block truncate text-sm font-semibold text-gray-900">{{ row.name || row.code }}</span>
                    <small class="text-xs text-gray-500">{{ row.code }} · {{ row.adapter || '-' }}</small>
                  </div>
                  <GSwitch v-model="row.enabled" @change="updateSite(row)" />
                </div>
                <div class="mt-3">
                  <span class="block text-xs text-gray-500">基础地址</span>
                  <strong class="break-all text-sm font-medium text-gray-900">{{ row.baseUrl || '-' }}</strong>
                </div>
                <div class="mt-3 grid grid-cols-2 gap-2">
                  <div>
                    <span class="block text-xs text-gray-500">Profile</span>
                    <strong class="break-all font-mono text-[12px] font-medium text-gray-900">{{ row.profileId || '-' }}</strong>
                  </div>
                  <div>
                    <span class="block text-xs text-gray-500">域名 / 账户</span>
                    <strong class="text-sm font-medium text-gray-900">{{ row.domainCount || 0 }} / {{ row.activeAccountCount || 0 }}</strong>
                  </div>
                </div>
                <div class="mt-3">
                  <span class="block text-xs text-gray-500">最近校验</span>
                  <strong class="break-all text-sm font-medium text-gray-900">{{ row.lastResult || '未校验' }}</strong>
                  <small v-if="row.lastError" class="mt-1 block break-all text-[11px] text-danger-text">{{ row.lastError }}</small>
                </div>
                <div class="mt-3 flex items-center gap-1">
                  <button type="button" title="编辑" class="task-icon-btn" @click="openSiteDialog(row)">
                    <LucideIcon name="Pencil" :size="14" />
                  </button>
                  <button
                    type="button"
                    title="校验"
                    class="task-icon-btn"
                    :disabled="submitting.verifySite === row.code"
                    @click="verifySite(row)"
                  >
                    <LucideIcon name="ShieldCheck" :size="14" />
                  </button>
                  <button type="button" title="删除" class="task-icon-btn task-icon-btn--danger" @click="removeSite(row)">
                    <LucideIcon name="Trash2" :size="14" />
                  </button>
                </div>
              </article>
            </div>
          </div>
        </div>

        <div class="g-card p-5">
          <div class="mb-4 flex flex-wrap items-start justify-between gap-2">
            <div>
              <h3 class="text-base font-semibold text-gray-900">域名池</h3>
              <p class="mt-1 text-xs text-gray-500">WEB 域名用于页面入口/校验，API 域名用于登录与业务线路；按类型与优先级依次尝试</p>
            </div>
            <div class="flex flex-wrap items-center gap-2">
              <div class="w-[160px]">
                <GSelect
                  v-model="domainSiteFilter"
                  clearable
                  placeholder="全部站点"
                  :options="domainSiteOptions"
                  @change="fetchDomains"
                />
              </div>
              <GButton icon="RefreshCw" :loading="loading.domains" @click="fetchDomains">刷新</GButton>
              <GButton type="primary" icon="Plus" :disabled="sites.length === 0" @click="openDomainDialog()">新增域名</GButton>
            </div>
          </div>
          <div class="hidden min-[769px]:block">
            <GTable
              :data="domains"
              :columns="[
                { key: 'siteCode', label: '站点', width: '100px', slot: 'siteCode' },
                { key: 'url', label: 'URL', slot: 'url' },
                { key: 'purpose', label: '用途', width: '76px', slot: 'purpose' },
                { key: 'kind', label: '类型', width: '76px', slot: 'kind' },
                { key: 'priority', label: '优先级', width: '80px' },
                { key: 'enabled', label: '启用', width: '76px', slot: 'domainEnabled' },
                { key: 'lastOkAt', label: '最近成功', width: '170px', slot: 'lastOkAt' },
                { key: 'lastError', label: '最近错误', width: '180px', slot: 'lastError' },
                { key: 'ops', label: '操作', width: '100px', slot: 'ops' }
              ]"
              row-key="id"
              :loading="loading.domains"
              empty-text="暂无域名"
            >
              <template #cell-siteCode="{ row }">{{ getSiteName(row.siteCode) }}</template>
              <template #cell-url="{ row }">
                <div class="max-w-[280px] truncate font-mono text-[12px]" :title="row.url">{{ row.url }}</div>
              </template>
              <template #cell-purpose="{ row }">
                <span class="status-pill" :class="getDomainPurposeClass(row.purpose)">{{ getDomainPurposeLabel(row.purpose) }}</span>
              </template>
              <template #cell-kind="{ row }">{{ getDomainKindLabel(row.kind) }}</template>
              <template #cell-domainEnabled="{ row }">
                <span class="status-pill" :class="row.enabled === false ? 'status-disabled' : 'status-success'">{{ row.enabled === false ? '停用' : '启用' }}</span>
              </template>
              <template #cell-lastOkAt="{ row }">{{ formatTime(row.lastOkAt) }}</template>
              <template #cell-lastError="{ row }">
                <div class="max-w-[180px] truncate" :title="row.lastError">{{ row.lastError || '-' }}</div>
              </template>
              <template #cell-ops="{ row }">
                <div class="flex items-center gap-1">
                  <button type="button" title="编辑" class="task-icon-btn" @click="openDomainDialog(row)">
                    <LucideIcon name="Pencil" :size="14" />
                  </button>
                  <button type="button" title="删除" class="task-icon-btn task-icon-btn--danger" @click="removeDomain(row)">
                    <LucideIcon name="Trash2" :size="14" />
                  </button>
                </div>
              </template>
            </GTable>
          </div>
          <div class="min-[769px]:hidden">
            <div v-if="loading.domains" class="flex justify-center py-10"><GSpin text="加载中..." /></div>
            <GEmpty v-else-if="domains.length === 0" description="暂无域名" />
            <div v-else class="space-y-3">
              <article v-for="row in domains" :key="row.id" class="g-card p-4">
                <div class="flex items-start justify-between gap-2">
                  <div class="min-w-0">
                    <span class="block truncate text-sm font-semibold text-gray-900">{{ getSiteName(row.siteCode) }}</span>
                    <small class="block break-all font-mono text-[12px] text-gray-500">{{ row.url }}</small>
                  </div>
                  <span class="status-pill" :class="getDomainPurposeClass(row.purpose)">{{ getDomainPurposeLabel(row.purpose) }}</span>
                </div>
                <div class="mt-3 grid grid-cols-3 gap-2">
                  <div>
                    <span class="block text-xs text-gray-500">类型</span>
                    <strong class="text-sm font-medium text-gray-900">{{ getDomainKindLabel(row.kind) }}</strong>
                  </div>
                  <div>
                    <span class="block text-xs text-gray-500">优先级</span>
                    <strong class="text-sm font-medium text-gray-900">{{ row.priority ?? '-' }}</strong>
                  </div>
                  <div>
                    <span class="block text-xs text-gray-500">启用</span>
                    <strong class="text-sm font-medium text-gray-900">{{ row.enabled === false ? '停用' : '启用' }}</strong>
                  </div>
                </div>
                <div class="mt-3">
                  <span class="block text-xs text-gray-500">最近成功</span>
                  <strong class="text-sm font-medium text-gray-900">{{ formatTime(row.lastOkAt) }}</strong>
                </div>
                <div class="mt-3">
                  <span class="block text-xs text-gray-500">最近错误</span>
                  <strong class="break-all text-sm font-medium text-gray-900">{{ row.lastError || '-' }}</strong>
                </div>
                <div class="mt-3 flex items-center gap-1">
                  <button type="button" title="编辑" class="task-icon-btn" @click="openDomainDialog(row)">
                    <LucideIcon name="Pencil" :size="14" />
                  </button>
                  <button type="button" title="删除" class="task-icon-btn task-icon-btn--danger" @click="removeDomain(row)">
                    <LucideIcon name="Trash2" :size="14" />
                  </button>
                </div>
              </article>
            </div>
          </div>
        </div>

        <div class="g-card p-5">
          <div class="mb-4 flex flex-wrap items-start justify-between gap-2">
            <div>
              <h3 class="text-base font-semibold text-gray-900">站点类型阈值</h3>
              <p class="mt-1 text-xs text-gray-500">连续失败达到阈值后进入冷却；478/配额耗尽使用配额冷却。类型来自适配器注册表，不可新增或删除</p>
            </div>
            <GButton icon="RefreshCw" :loading="loading.typeConfigs" @click="fetchTypeConfigs">刷新</GButton>
          </div>
          <div class="hidden min-[769px]:block">
            <GTable
              :data="typeConfigs"
              :columns="[
                { key: 'adapter', label: '适配器', width: '140px' },
                { key: 'failureThreshold', label: '失败阈值', width: '130px', slot: 'failureThreshold' },
                { key: 'cooldownMinutes', label: '冷却分钟', width: '130px', slot: 'cooldownMinutes' },
                { key: 'quotaCooldownMinutes', label: '配额冷却分钟', width: '150px', slot: 'quotaCooldownMinutes' },
                { key: 'updatedAt', label: '更新时间', width: '170px', slot: 'updatedAt' },
                { key: 'ops', label: '操作', width: '100px', slot: 'ops' }
              ]"
              row-key="adapter"
              :loading="loading.typeConfigs"
              empty-text="暂无站点类型"
            >
              <template #cell-failureThreshold="{ row }">
                <div class="w-[96px]"><GInputNumber v-model="row.failureThreshold" :min="1" :max="10" /></div>
              </template>
              <template #cell-cooldownMinutes="{ row }">
                <div class="w-[96px]"><GInputNumber v-model="row.cooldownMinutes" :min="1" :max="1440" /></div>
              </template>
              <template #cell-quotaCooldownMinutes="{ row }">
                <div class="w-[108px]"><GInputNumber v-model="row.quotaCooldownMinutes" :min="1" :max="1440" /></div>
              </template>
              <template #cell-updatedAt="{ row }">{{ formatTime(row.updatedAt) }}</template>
              <template #cell-ops="{ row }">
                <GButton
                  size="small"
                  type="primary"
                  :loading="submitting.typeConfig === row.adapter"
                  :disabled="!typeConfigChanged(row)"
                  @click="saveTypeConfig(row)"
                >保存</GButton>
              </template>
            </GTable>
          </div>
          <div class="min-[769px]:hidden">
            <div v-if="loading.typeConfigs" class="flex justify-center py-10"><GSpin text="加载中..." /></div>
            <GEmpty v-else-if="typeConfigs.length === 0" description="暂无站点类型" />
            <div v-else class="space-y-3">
              <article v-for="row in typeConfigs" :key="row.adapter" class="g-card p-4">
                <div class="flex items-start justify-between gap-2">
                  <div class="min-w-0">
                    <span class="block truncate font-mono text-sm font-semibold text-gray-900">{{ row.adapter }}</span>
                    <small class="text-xs text-gray-500">更新于 {{ formatTime(row.updatedAt) }}</small>
                  </div>
                  <GButton
                    size="small"
                    type="primary"
                    :loading="submitting.typeConfig === row.adapter"
                    :disabled="!typeConfigChanged(row)"
                    @click="saveTypeConfig(row)"
                  >保存</GButton>
                </div>
                <div class="mt-3">
                  <span class="block text-xs text-gray-500">失败阈值（1-10）</span>
                  <GInputNumber v-model="row.failureThreshold" :min="1" :max="10" />
                </div>
                <div class="mt-3">
                  <span class="block text-xs text-gray-500">冷却分钟（1-1440）</span>
                  <GInputNumber v-model="row.cooldownMinutes" :min="1" :max="1440" />
                </div>
                <div class="mt-3">
                  <span class="block text-xs text-gray-500">配额冷却分钟（1-1440）</span>
                  <GInputNumber v-model="row.quotaCooldownMinutes" :min="1" :max="1440" />
                </div>
              </article>
            </div>
          </div>
        </div>

        <div class="g-card p-5">
          <div class="mb-4 flex items-center justify-between gap-2">
            <h3 class="text-base font-semibold text-gray-900">代理配置</h3>
            <GButton type="primary" icon="Plus" @click="openProxyDialog">新增代理</GButton>
          </div>
          <div class="hidden min-[769px]:block">
            <GTable
              :data="proxies"
              :columns="[
                { key: 'name', label: '名称', slot: 'name' },
                { key: 'type', label: '类型', width: '90px' },
                { key: 'address', label: '地址', slot: 'address' },
                { key: 'siteScope', label: '站点', width: '100px' },
                { key: 'enabled', label: '启用', width: '80px', slot: 'enabled' },
                { key: 'lastTestResult', label: '测试', width: '140px', slot: 'lastTestResult' },
                { key: 'ops', label: '操作', width: '90px', slot: 'ops' }
              ]"
              row-key="id"
              empty-text="暂无代理配置"
            >
              <template #cell-name="{ row }">
                <div class="max-w-[130px] truncate" :title="row.name">{{ row.name || '-' }}</div>
              </template>
              <template #cell-address="{ row }"><span class="font-mono text-[13px]">{{ row.host }}:{{ row.port }}</span></template>
              <template #cell-enabled="{ row }">{{ row.enabled ? '是' : '否' }}</template>
              <template #cell-lastTestResult="{ row }">
                <div class="max-w-[140px] truncate" :title="row.lastTestResult">{{ row.lastTestResult || '-' }}</div>
              </template>
              <template #cell-ops="{ row }">
                <div class="flex items-center gap-1">
                  <GButton size="small" @click="testProxy(row)">测试</GButton>
                  <GButton size="small" type="danger" :loading="submitting.deleteProxy === row.id" @click="removeProxy(row)">删除</GButton>
                </div>
              </template>
            </GTable>
          </div>
          <div class="min-[769px]:hidden">
            <GEmpty v-if="proxies.length === 0" description="暂无代理配置" />
            <div v-else class="space-y-3">
              <article v-for="row in proxies" :key="row.id" class="g-card p-4">
                <div class="flex items-start justify-between gap-2">
                  <div class="min-w-0">
                    <span class="block truncate text-sm font-semibold text-gray-900">{{ row.name || `代理 #${row.id}` }}</span>
                    <small class="text-xs text-gray-500">{{ row.type || 'HTTP' }} / {{ row.siteScope || 'all' }}</small>
                  </div>
                  <span class="status-pill" :class="row.enabled ? 'status-success' : 'status-disabled'">{{ row.enabled ? '启用' : '停用' }}</span>
                </div>
                <div class="mt-3">
                  <span class="block text-xs text-gray-500">地址</span>
                  <strong class="font-mono text-[13px] font-medium text-gray-900">{{ row.host }}:{{ row.port }}</strong>
                </div>
                <div class="mt-3">
                  <span class="block text-xs text-gray-500">测试</span>
                  <strong class="text-sm font-medium text-gray-900">{{ row.lastTestResult || '-' }}</strong>
                </div>
                <div class="mt-3 flex items-center gap-1">
                  <GButton size="small" @click="testProxy(row)">测试</GButton>
                  <GButton size="small" type="danger" :loading="submitting.deleteProxy === row.id" @click="removeProxy(row)">删除</GButton>
                </div>
              </article>
            </div>
          </div>
        </div>

        <div class="g-card p-5">
          <div class="mb-4 flex items-center justify-between gap-2">
            <div>
              <h3 class="text-base font-semibold text-gray-900">采集黑白名单</h3>
              <p class="mt-1 text-xs text-gray-500">
                全局共用一份，所有采集任务自动生效。黑名单命中不采集；白名单命中强制采集（覆盖黑名单）。
                支持作品 ID / 完整链接（精确）与书名（忽略空格大小写，包含即命中）。
              </p>
            </div>
            <GButton type="primary" icon="Plus" @click="openFilterDialog()">新增条目</GButton>
          </div>
          <div class="hidden min-[769px]:block">
            <GTable
              :data="crawlFilters"
              :columns="[
                { key: 'listType', label: '名单', width: '100px', slot: 'listType' },
                { key: 'matchType', label: '匹配', width: '90px', slot: 'matchType' },
                { key: 'fileId', label: '内容', slot: 'fileId' },
                { key: 'fileName', label: '备注', width: '180px', slot: 'fileName' },
                { key: 'siteCode', label: '站点', width: '110px', slot: 'siteCode' },
                { key: 'enabled', label: '启用', width: '80px', slot: 'enabled' },
                { key: 'ops', label: '操作', width: '160px', slot: 'ops' }
              ]"
              row-key="id"
              empty-text="暂无采集名单"
            >
              <template #cell-listType="{ row }">
                <span class="status-pill" :class="row.listType === 'WHITELIST' ? 'status-success' : 'status-pending'">
                  {{ row.listType === 'WHITELIST' ? '白名单' : '黑名单' }}
                </span>
              </template>
              <template #cell-matchType="{ row }">{{ row.matchType === 'TITLE' ? '书名' : 'ID' }}</template>
              <template #cell-fileId="{ row }">
                <div class="max-w-[260px] truncate font-mono text-[13px]" :title="row.fileId">{{ row.fileId }}</div>
              </template>
              <template #cell-fileName="{ row }">
                <div class="max-w-[180px] truncate" :title="row.fileName">{{ row.fileName || '-' }}</div>
              </template>
              <template #cell-siteCode="{ row }">{{ row.siteCode ? getSiteName(row.siteCode) : '所有站点' }}</template>
              <template #cell-enabled="{ row }">{{ row.enabled ? '是' : '否' }}</template>
              <template #cell-ops="{ row }">
                <div class="flex items-center gap-1">
                  <GButton size="small" @click="toggleFilterEnabled(row)">{{ row.enabled ? '停用' : '启用' }}</GButton>
                  <GButton size="small" type="danger" :loading="submitting.deleteFilter === row.id" @click="removeFilter(row)">删除</GButton>
                </div>
              </template>
            </GTable>
          </div>
          <div class="min-[769px]:hidden">
            <GEmpty v-if="crawlFilters.length === 0" description="暂无采集名单" />
            <div v-else class="space-y-3">
              <article v-for="row in crawlFilters" :key="row.id" class="g-card p-4">
                <div class="flex items-start justify-between gap-2">
                  <div class="min-w-0">
                    <span class="block truncate font-mono text-sm font-semibold text-gray-900">{{ row.fileId }}</span>
                    <small class="text-xs text-gray-500">{{ row.fileName || '-' }}</small>
                  </div>
                  <span class="status-pill" :class="row.listType === 'WHITELIST' ? 'status-success' : 'status-pending'">
                    {{ row.listType === 'WHITELIST' ? '白名单' : '黑名单' }}
                  </span>
                </div>
                <div class="mt-3 flex items-center justify-between gap-2">
                  <small class="text-xs text-gray-500">
                    {{ row.matchType === 'TITLE' ? '书名' : 'ID' }} · {{ row.siteCode ? getSiteName(row.siteCode) : '所有站点' }} · {{ row.enabled ? '启用' : '停用' }}
                  </small>
                  <div class="flex items-center gap-1">
                    <GButton size="small" @click="toggleFilterEnabled(row)">{{ row.enabled ? '停用' : '启用' }}</GButton>
                    <GButton size="small" type="danger" :loading="submitting.deleteFilter === row.id" @click="removeFilter(row)">删除</GButton>
                  </div>
                </div>
              </article>
            </div>
          </div>
        </div>

        <div class="g-card p-5">
          <div class="mb-4 flex items-center justify-between gap-2">
            <div>
              <h3 class="text-base font-semibold text-gray-900">站点账户</h3>
              <p class="mt-1 text-xs text-gray-500">抓取需要登录/会员权限的站点时使用；worker 启动任务时读取，主站不可用时轮换备用域名</p>
            </div>
            <GButton type="primary" icon="Plus" @click="openSiteAccountDialog()">新增账户</GButton>
          </div>
          <div role="status" class="mb-4 flex flex-wrap items-center gap-2 rounded-md p-3 text-sm"
            :class="pendingVerification.length ? 'bg-warning-light text-warning-text' : 'bg-gray-50 text-gray-600'">
            <strong>UAA 图形验证 · {{ pendingVerification.length }} 个待处理</strong>
            <span v-if="pendingVerification.length">请手动完成验证后恢复调度</span>
            <GButton v-for="row in pendingVerification" :key="row.id" class="max-md:min-h-11" @click="openCaptchaDialog(row)">{{ row.label || row.loginName || row.id }} · 处理 478</GButton>
            <GButton class="ml-auto max-md:min-h-11" @click="fetchSiteAccounts">刷新验证状态</GButton>
          </div>
          <div class="hidden min-[769px]:block">
            <GTable
              :data="siteAccounts"
              :columns="[
                { key: 'siteCode', label: '站点', width: '100px', slot: 'siteCode' },
                { key: 'label', label: '标识', width: '110px' },
                { key: 'loginName', label: '登录名', slot: 'loginName' },
                { key: 'member', label: '账户类型', width: '96px', slot: 'member' },
                { key: 'priority', label: '优先级', width: '80px' },
                { key: 'status', label: '状态', width: '140px', slot: 'status' },
                { key: 'dailyQuota', label: '今日额度', width: '170px', slot: 'dailyQuota' },
                { key: 'vip', label: '会员有效期', width: '200px', slot: 'vip' },
                { key: 'failureCount', label: '连续失败', width: '90px' },
                { key: 'lastError', label: '最近错误', width: '220px', slot: 'lastError' },
                { key: 'lastUsedAt', label: '最近使用', width: '170px', slot: 'lastUsedAt' },
                { key: 'ops', label: '操作', width: '220px', slot: 'ops' }
              ]"
              row-key="id"
              empty-text="暂无站点账户"
            >
              <template #cell-siteCode="{ row }">{{ getSiteName(row.siteCode) }}</template>
              <template #cell-loginName="{ row }">
                <div class="max-w-[160px] truncate" :title="row.loginName">{{ row.loginName || '-' }}</div>
              </template>
              <template #cell-status="{ row }">
                <button v-if="needsManualVerification(row)" type="button" class="status-pill status-pending" title="已停止调度，点击查看处理步骤" @click="openCaptchaDialog(row)">478 需手动验证</button>
                <div v-else>
                  <span class="status-pill" :class="row.status === 'ACTIVE' ? 'status-success' : (row.status === 'COOLING' ? 'status-pending' : 'status-disabled')">{{ getAccountStatusLabel(row.status) }}</span>
                  <div v-if="row.captchaVerifiedAt" class="text-[11px] text-gray-500">已处理 {{ formatShortTime(row.captchaVerifiedAt) }}</div>
                </div>
              </template>
              <template #cell-member="{ row }">
                <span class="status-pill" :class="row.member ? 'status-success' : 'status-disabled'">{{ row.member ? '会员账户' : '免费账户' }}</span>
              </template>
              <template #cell-lastUsedAt="{ row }">{{ formatTime(row.lastUsedAt) }}</template>
              <template #cell-lastError="{ row }">
                <div class="max-w-[210px]">
                  <div v-if="row.lastErrorCode" class="text-[11px] font-medium text-danger-text">{{ row.lastErrorCode }}</div>
                  <div class="truncate text-[11px] text-gray-500" :title="row.lastError || row.lastResult">
                    {{ row.lastError || row.lastResult || '-' }}
                  </div>
                </div>
              </template>
              <template #cell-dailyQuota="{ row }">
                <div class="min-w-[130px]">
                  <div class="flex items-center justify-between gap-2 text-[12px]">
                    <span class="text-gray-900">
                      {{ row.dailyChapterLimit ? `${row.todayUsed ?? 0} / ${row.dailyChapterLimit}` : '不限' }}
                    </span>
                    <span v-if="row.dailyChapterLimit" class="text-gray-400">剩 {{ row.todayRemaining ?? 0 }}</span>
                  </div>
                  <div v-if="row.dailyChapterLimit" class="mt-1 h-1.5 overflow-hidden rounded-full bg-gray-100">
                    <div class="h-full rounded-full transition-all" :class="quotaBarClass(row)" :style="{ width: quotaBarWidth(row) }" />
                  </div>
                </div>
              </template>
              <template #cell-vip="{ row }">
                <div class="flex items-center gap-2">
                  <div class="min-w-0">
                    <div v-if="row.vipCheckedAt" class="flex items-center gap-1">
                      <span
                        class="status-pill"
                        :class="row.vipActive ? 'status-success' : 'status-disabled'"
                      >{{ row.vipActive ? '会员' : '非会员' }}</span>
                      <span class="truncate text-[12px] text-gray-600" :title="vipTooltip(row)">{{ vipExpireText(row) }}</span>
                    </div>
                    <div v-else class="text-[12px] text-gray-400">未查询</div>
                    <div v-if="row.vipCheckedAt" class="mt-0.5 text-[10px] text-gray-400">查于 {{ formatShortTime(row.vipCheckedAt) }}</div>
                  </div>
                  <GButton
                    size="small"
                    :loading="memberInfoLoading[row.id]"
                    :disabled="row.memberChapters === false"
                    @click="refreshMemberInfo(row)"
                  >查询</GButton>
                </div>
              </template>
              <template #cell-ops="{ row }">
                <div class="flex flex-wrap items-center gap-1">
                  <GButton size="small" @click="toggleSiteAccount(row)">{{ row.status === 'ACTIVE' ? '停用' : '启用' }}</GButton>
                  <GButton size="small" @click="openSiteAccountDialog(row)">编辑</GButton>
                  <GButton size="small" @click="openPasswordDialog(row)">改密</GButton>
                  <GButton size="small" @click="resetSiteAccount(row)">重置</GButton>
                  <GButton size="small" type="danger" @click="removeSiteAccount(row)">删除</GButton>
                </div>
              </template>
            </GTable>
          </div>
          <div class="min-[769px]:hidden">
            <GEmpty v-if="siteAccounts.length === 0" description="暂无站点账户" />
            <div v-else class="space-y-3">
              <article v-for="row in siteAccounts" :key="row.id" class="g-card p-4">
                <div class="flex items-start justify-between gap-2">
                  <span class="truncate text-sm font-semibold text-gray-900">{{ getSiteName(row.siteCode) }}</span>
                  <button v-if="needsManualVerification(row)" type="button" class="status-pill status-pending" title="已停止调度，点击查看处理步骤" @click="openCaptchaDialog(row)">478 需手动验证</button>
                  <div v-else>
                    <span class="status-pill" :class="row.status === 'ACTIVE' ? 'status-success' : (row.status === 'COOLING' ? 'status-pending' : 'status-disabled')">{{ getAccountStatusLabel(row.status) }}</span>
                    <div v-if="row.captchaVerifiedAt" class="text-[11px] text-gray-500">已处理 {{ formatShortTime(row.captchaVerifiedAt) }}</div>
                  </div>
                </div>
                <div class="mt-2 text-xs text-gray-500">登录名：{{ row.loginName || '-' }}</div>
                <div class="mt-1 flex flex-wrap gap-3 text-xs text-gray-500">
                  <span>标识：{{ row.label || '-' }}</span>
                  <span>类型：{{ row.member ? '会员账户' : '免费账户' }}</span>
                  <span>优先级：{{ row.priority ?? '-' }}</span>
                  <span>连续失败：{{ row.failureCount ?? 0 }}</span>
                </div>
                <div class="mt-1 text-xs text-gray-500">
                  今日额度：{{ row.dailyChapterLimit ? `${row.todayUsed ?? 0}/${row.dailyChapterLimit}（剩 ${row.todayRemaining ?? 0}）` : '不限' }}
                </div>
                <div class="mt-1 flex flex-wrap items-center gap-2 text-xs text-gray-500">
                  <span>会员有效期：</span>
                  <template v-if="row.vipCheckedAt">
                    <span class="status-pill" :class="row.vipActive ? 'status-success' : 'status-disabled'">{{ row.vipActive ? '会员' : '非会员' }}</span>
                    <span>{{ vipExpireText(row) }}</span>
                    <span class="text-gray-400">（查于 {{ formatShortTime(row.vipCheckedAt) }}）</span>
                  </template>
                  <span v-else class="text-gray-400">未查询</span>
                  <GButton
                    size="small"
                    :loading="memberInfoLoading[row.id]"
                    :disabled="row.memberChapters === false"
                    @click="refreshMemberInfo(row)"
                  >查询</GButton>
                </div>
                <div v-if="row.lastError || row.lastErrorCode" class="mt-1 text-xs text-danger-text">
                  最近错误：<span v-if="row.lastErrorCode" class="font-medium">{{ row.lastErrorCode }}</span>
                  <span class="break-all">{{ row.lastError || '' }}</span>
                </div>
                <div class="mt-3 flex flex-wrap gap-1">
                  <GButton size="small" @click="toggleSiteAccount(row)">{{ row.status === 'ACTIVE' ? '停用' : '启用' }}</GButton>
                  <GButton size="small" @click="openSiteAccountDialog(row)">编辑</GButton>
                  <GButton size="small" @click="openPasswordDialog(row)">改密</GButton>
                  <GButton size="small" @click="resetSiteAccount(row)">重置</GButton>
                  <GButton size="small" type="danger" @click="removeSiteAccount(row)">删除</GButton>
                </div>
              </article>
            </div>
          </div>
        </div>

        <div class="g-card p-5">
          <div class="mb-4 flex items-center justify-between gap-2">
            <h3 class="text-base font-semibold text-gray-900">浏览器会话</h3>
            <GButton icon="RefreshCw" @click="fetchSessions">刷新</GButton>
          </div>
          <div class="mb-4 grid gap-2 sm:grid-cols-[minmax(0,320px)_auto] sm:items-end">
            <div>
              <label class="g-label">全局浏览器会话</label>
              <GSelect
                v-model="engineConfig.browserProfileId"
                clearable
                :options="engineProfileOptions"
                placeholder="选择全局浏览器会话"
                @change="saveEngineConfig"
              />
            </div>
            <p v-if="!hasRunningEngineProfile" class="text-xs text-amber-600">
              当前无在线会话，请到会话管理启动一个
            </p>
            <p v-else class="text-xs text-gray-400">切换后约 60 秒内生效</p>
          </div>
          <div class="hidden min-[769px]:block">
            <GTable
              :data="sessions"
              :columns="[
                { key: 'name', label: 'Profile', slot: 'profileName' },
                { key: 'status', label: '状态', width: '100px', slot: 'profileStatus' },
                { key: 'proxy', label: '代理', slot: 'profileProxy' },
                { key: 'cdp_url', label: 'CDP', slot: 'profileCdp' }
              ]"
              empty-text="暂无浏览器会话"
            >
              <template #cell-profileName="{ row }">
                <div class="max-w-[220px] truncate" :title="row.name">{{ row.name || row.id || '-' }}</div>
              </template>
              <template #cell-profileStatus="{ row }">
                <span class="status-pill" :class="row.status === 'running' ? 'status-success' : 'status-disabled'">{{ row.status || '-' }}</span>
              </template>
              <template #cell-profileProxy="{ row }">
                <div class="max-w-[220px] truncate font-mono text-[12px]" :title="row.proxy">{{ row.proxy || '直连' }}</div>
              </template>
              <template #cell-profileCdp="{ row }">
                <div class="max-w-[260px] truncate font-mono text-[12px]" :title="row.cdp_url">{{ row.cdp_url || '-' }}</div>
              </template>
            </GTable>
          </div>
          <div class="min-[769px]:hidden">
            <GEmpty v-if="sessions.length === 0" description="暂无浏览器会话" />
            <div v-else class="space-y-3">
              <article v-for="row in sessions" :key="row.id || `${row.siteCode}-${row.profileId}`" class="g-card p-4">
                <div class="flex items-start justify-between gap-2">
                  <div class="min-w-0">
                    <span class="block truncate text-sm font-semibold text-gray-900">{{ row.profileId || '-' }}</span>
                    <small class="text-xs text-gray-500">{{ row.siteCode || '-' }}</small>
                  </div>
                  <span class="status-pill status-pending">{{ row.status || '-' }}</span>
                </div>
                <div class="mt-3">
                  <span class="block text-xs text-gray-500">User-Agent</span>
                  <strong class="break-all text-sm font-medium text-gray-900">{{ row.userAgent || '-' }}</strong>
                </div>
                <div class="mt-3">
                  <span class="block text-xs text-gray-500">同步时间</span>
                  <strong class="text-sm font-medium text-gray-900">{{ formatTime(row.lastSyncedAt) }}</strong>
                </div>
                <div class="mt-3 flex items-center gap-2">
                  <GButton size="small" @click="testSession(row)">测试</GButton>
                  <GButton size="small" type="danger" @click="revokeSession(row)">撤销</GButton>
                </div>
              </article>
            </div>
          </div>
        </div>

      </div>

      <!-- 按入口归并的功能页签：嵌入独立页面（embedded 隐藏重复大标题） -->
      <div v-else-if="embeddedComponent" class="min-w-0">
        <component :is="embeddedComponent" embedded />
      </div>
    </GTabs>

    <!-- 新建/编辑采集任务（内容类型：小说 / UAA 漫画） -->
    <TaskEditorDialog
      v-model="taskDialogVisible"
      kind="NovelCrawler"
      :title="editingTaskId ? '编辑采集任务' : '新建采集任务'"
      :editing="!!editingTaskId"
      :form="taskForm"
      :submit="submitTask"
      @schedule="Object.assign(taskForm, $event)"
    >
      <div class="g-form-grid">
        <div>
          <label class="g-label">站点</label>
          <GSelect
            v-model="taskForm.siteOption"
            :disabled="Boolean(editingTaskId)"
            :options="taskSiteOptions"
            @change="onTaskSiteChange"
          />
          <p v-if="isComicTask" class="mt-1 text-xs text-gray-500">漫画走 UAA App API，登录态沿用站点账户池。</p>
        </div>
        <div>
          <label class="g-label">任务类型</label>
          <GSelect
            v-model="taskForm.taskType"
            :options="[
              { label: '列表采集', value: 'CRAWL_LIST' },
              { label: '详情采集', value: 'CRAWL_DETAIL' }
            ]"
          />
          <p v-if="isComicTask" class="mt-1 text-xs text-gray-500">
            列表采集：按「页数上限」翻漫画列表，每本作品的话数不限；详情采集：指定作品，全量抓话。
          </p>
        </div>
        <div class="sm:col-span-2">
          <label class="g-label">起始地址<span v-if="isComicDetail"> *</span></label>
          <GInput
            v-model="taskForm.startUrl"
            :placeholder="isComicDetail ? '漫画作品链接或 ID，如 https://www.uaa.com/comic/intro.htm?id=1126286141063041024（也可只填 1126286141063041024）' : '留空使用站点默认入口'"
          />
          <p v-if="isComicDetail" class="mt-1 text-xs text-gray-500">
            详情采集必须指定作品：这里填链接/ID。
          </p>
        </div>
        <div>
          <label class="g-label">页数上限</label>
          <GInputNumber
            v-model="taskForm.maxPages"
            :min="1"
            :max="10000"
            :disabled="isComicDetail || (supportsListRange && taskForm.fetchAllPages)"
          />
          <p v-if="isComicTask" class="mt-1 text-xs text-gray-500">
            {{ isComicDetail ? '详情采集不用页数上限：作品有几话抓几话。' : '漫画列表翻多少页（范围选「全部」= 翻到最后一页）。' }}
          </p>
        </div>
        <div>
          <label class="g-label">浏览器 Profile</label>
          <GSelect
            v-model="taskForm.browserProfileId"
            clearable
            :disabled="isComicTask"
            :options="browserProfileOptions"
            placeholder="选择现有浏览器会话"
          />
          <p v-if="isComicTask" class="mt-1 text-xs text-gray-500">UAA（含漫画）恒走 App API，不使用浏览器会话。</p>
          <p v-else-if="browserProfileOptions.length === 0" class="mt-1 text-xs text-gray-500">
            暂无可用浏览器会话，请先在「站点设置 → 浏览器会话」创建并登录。
          </p>
        </div>
        <div>
          <label class="g-label">代理模式</label>
          <GSelect
            v-model="taskForm.proxyMode"
            :options="[
              { label: '跟随站点代理', value: 'SITE_DEFAULT' },
              { label: '指定代理（优先级最高）', value: 'SELECTED' },
              { label: '直连（不使用代理）', value: 'NONE' }
            ]"
            @change="onProxyModeChange"
          />
          <p v-if="taskForm.proxyMode === 'SITE_DEFAULT'" class="mt-1 text-xs text-gray-500">
            站点代理：{{ selectedSiteProxySummary || '未配置（直连）' }}；只使用「站点设置 → 站点代理」里配置的代理，未配置即直连。
          </p>
        </div>
        <div v-if="taskForm.proxyMode === 'SELECTED'">
          <label class="g-label">任务代理</label>
          <GSelect
            v-model="taskForm.proxyId"
            clearable
            :options="taskProxyOptions.map(proxy => ({ label: proxyOptionLabel(proxy), value: proxy.id }))"
          />
        </div>
      </div>

      <div v-if="taskSiteFields.length" class="mt-6">
        <div class="g-form-section-title">站点参数</div>
        <div class="g-form-grid">
          <div v-for="field in taskSiteFields" v-show="taskFieldVisible(field)" :key="field.key">
            <label class="g-label">{{ field.label }}<span v-if="taskFieldRequired(field)"> *</span></label>
            <GSwitch v-if="field.type === 'switch'" v-model="taskForm.filters[field.key]" />
            <GSelect
              v-else-if="field.type === 'select'"
              v-model="taskForm.filters[field.key]"
              :options="taskFieldOptions(field)"
            />
            <div v-else-if="field.type === 'multi-select'" class="flex flex-wrap items-center gap-4">
              <label v-for="option in taskFieldOptions(field)" :key="option.value" class="inline-flex cursor-pointer items-center gap-2 text-sm text-gray-600">
                <input
                  v-model="taskForm.filters[field.key]"
                  type="checkbox"
                  :value="option.value"
                  class="h-4 w-4 rounded-sm accent-gray-900"
                />{{ option.label }}
              </label>
            </div>
            <GInput v-else v-model="taskForm.filters[field.key]" :placeholder="field.placeholder || ''" />
          </div>
        </div>
      </div>

      <div v-if="supportsListRange" class="mt-6">
        <div class="g-form-section-title">采集策略</div>
        <div class="g-form-grid">
          <div>
            <label class="g-label">列表页范围</label>
            <div class="flex h-9 items-center gap-2">
              <GSwitch v-model="taskForm.fetchAllPages" />
              <span class="text-sm text-gray-500">{{ taskForm.fetchAllPages ? '全部' : '按上限' }}</span>
            </div>
          </div>
          <div>
            <label class="g-label">跳过未更新正文</label>
            <div class="flex h-9 items-center gap-2">
              <GSwitch v-model="taskForm.skipUnchangedByListUpdatedAt" />
              <span class="text-sm text-gray-500">{{ taskForm.skipUnchangedByListUpdatedAt ? '开启' : '关闭' }}</span>
            </div>
          </div>
          <div v-if="taskForm.siteCode === 'uaa'">
            <label class="g-label">采集范围</label>
            <p class="mt-1 text-xs text-gray-500">{{ uaaCollectScopeCaption }}</p>
          </div>
          <div v-if="isSisTask">
            <label class="g-label">纯评论页收工阈值</label>
            <GSelect v-model="taskForm.detailCommentPageLimit" :options="sisCommentLimitOptions" />
            <p class="mt-1 text-xs text-gray-500">
              {{ sisCommentLimitCaption }}
            </p>
          </div>
          <div v-if="!isComicTask">
            <label class="g-label">章节最少字数</label>
            <GInput v-model="taskForm.minChapterWords" type="number" min="0"
              :placeholder="'跟随站点（' + (currentTaskSite?.options?.minChapterWords ?? 400) + '）'" />
            <p class="mt-1 text-xs text-gray-500">留空跟随站点，0 关闭过滤。去掉空白后不足阈值的章节不入库，已读取的正文仍计入额度。</p>
          </div>
          <div>
            <label class="g-label">跳过他站重复章节</label>
            <div class="flex h-9 items-center gap-2">
              <GSwitch v-model="taskForm.skipCrossSiteDuplicate" />
              <span class="text-sm text-gray-500">{{ taskForm.skipCrossSiteDuplicate ? '跨站已有且覆盖率 ≥80% 时整本跳过，否则按章合并' : '关闭' }}</span>
            </div>
          </div>
          <!-- 采集作品的黑/白名单已统一到「设置 → 采集黑白名单」全局维护，任务弹窗不再单独配置 -->
        </div>
      </div>

      <div class="mt-6">
        <div class="g-form-section-title">CDP 自动恢复</div>
        <div class="g-form-grid">
          <div>
            <label class="g-label">启用恢复</label>
            <div class="flex h-9 items-center gap-2">
              <GSwitch v-model="taskForm.cdpRecoveryEnabled" :disabled="isComicTask" />
              <span class="text-sm text-gray-500">{{ isComicTask ? '漫画走 App API，无需 CDP 恢复' : (taskForm.cdpRecoveryEnabled ? '启用' : '关闭') }}</span>
            </div>
          </div>
          <div>
            <label class="g-label">最大重启次数</label>
            <GInputNumber v-model="taskForm.cdpRecoveryMaxAttempts" :min="0" :max="5" :disabled="isComicTask" />
          </div>
          <div>
            <label class="g-label">重启等待秒数</label>
            <GInputNumber v-model="taskForm.cdpRecoveryRestartWaitSeconds" :min="0" :max="60" :disabled="isComicTask" />
          </div>
          <div>
            <label class="g-label">失败退避秒数</label>
            <GInputNumber v-model="taskForm.cdpRecoveryBackoffSeconds" :min="0" :max="60" :disabled="isComicTask" />
          </div>
        </div>
      </div>

    </TaskEditorDialog>

    <!-- 站点账户 -->
    <GDialog v-model="siteAccountDialogVisible" :title="siteAccountForm.id ? '编辑站点账户' : '新增站点账户'" :width="dialogWidth('560px')">
      <div class="space-y-4">
        <div>
          <label class="g-label">站点</label>
          <GSelect
            v-model="siteAccountForm.siteCode"
            :options="sites.map(site => ({ label: site.name, value: site.code }))"
          />
        </div>
        <div>
          <label class="g-label">账号标识</label>
          <GInput v-model="siteAccountForm.label" placeholder="主号 / 小号1" />
        </div>
        <div>
          <label class="g-label">登录名</label>
          <GInput v-model="siteAccountForm.loginName" placeholder="账号 / 邮箱" />
        </div>
        <div>
          <label class="g-label">密码</label>
          <GInput v-model="siteAccountForm.password" type="password" :placeholder="siteAccountForm.id ? '留空表示不修改' : '密码'" />
        </div>
        <div>
          <label class="g-label">优先级（越小越优先）</label>
          <GInput v-model.number="siteAccountForm.priority" type="number" placeholder="100" />
        </div>
        <div>
          <label class="g-label">每日章节额度（0 = 不限）</label>
          <GInputNumber v-model="siteAccountForm.dailyChapterLimit" :min="0" :max="100000" />
          <span class="mt-1 block text-[11px] text-gray-400">
            按成功读取的章节正文计；采集与在线阅读共用，次日 00:05 自动恢复
          </span>
        </div>
        <div class="flex flex-wrap gap-6">
          <div>
            <label class="g-label">抓取会员章节</label>
            <div class="flex h-9 items-center gap-2">
              <GSwitch v-model="siteAccountForm.memberChapters" />
              <span class="text-sm text-gray-500">{{ siteAccountForm.memberChapters ? '抓取' : '游客模式：不登录、只抓公开章节' }}</span>
            </div>
          </div>
        </div>
        <div v-if="siteAccountForm.id" class="rounded-md border border-gray-200 px-3 py-2">
          <div class="flex items-start justify-between gap-3">
            <div class="min-w-0">
              <span class="block text-xs text-gray-500">会员有效期</span>
              <div class="mt-1 flex flex-wrap items-center gap-2">
                <template v-if="dialogAccountRow?.vipCheckedAt">
                  <span class="status-pill" :class="dialogAccountRow.vipActive ? 'status-success' : 'status-disabled'">{{ dialogAccountRow.vipActive ? '会员' : '非会员' }}</span>
                  <strong class="text-sm font-medium text-gray-900">{{ vipExpireText(dialogAccountRow) }}</strong>
                </template>
                <span v-else class="text-sm text-gray-400">未查询</span>
              </div>
              <span v-if="dialogAccountRow?.vipCheckedAt" class="mt-1 block text-[11px] text-gray-400">
                查于 {{ formatShortTime(dialogAccountRow.vipCheckedAt) }}{{ dialogAccountRow.vipRoleNames ? ` · ${dialogAccountRow.vipRoleNames}` : '' }}
              </span>
            </div>
            <GButton
              size="small"
              :loading="memberInfoLoading[siteAccountForm.id]"
              :disabled="siteAccountForm.memberChapters === false"
              @click="refreshMemberInfoFromDialog"
            >查询会员</GButton>
          </div>
        </div>
      </div>
      <template #footer>
        <GButton v-if="siteAccountForm.id" @click="resetDailyUsage">重置今日用量</GButton>
        <GButton @click="siteAccountDialogVisible = false">取消</GButton>
        <GButton type="primary" @click="saveSiteAccount">保存</GButton>
      </template>
    </GDialog>
    <!-- 478 待人工处理（需求 3.1 注：验证码只能人手动登录 UAA 提交，系统不自动取图/提交） -->
    <GDialog v-model="captchaDialogVisible" title="UAA 478 需手动验证" :width="dialogWidth('520px')">
      <div class="space-y-4">
        <p class="text-xs text-gray-500">
          账户「{{ captchaForm.label }}」已停止调度。请登录 UAA 完成图形验证后再恢复调度。
        </p>
        <div class="rounded-md border border-gray-200 p-3">
          <div class="flex items-center justify-between gap-2">
            <span class="block text-xs text-gray-500">登录名</span>
            <GButton size="small" @click="copyText(captchaForm.loginName, '登录名')">复制</GButton>
          </div>
          <strong class="mt-1 block break-all font-mono text-[13px] font-medium text-gray-900">{{ captchaForm.loginName || '-' }}</strong>
          <GButton v-if="captchaForm.canViewCredential && !captchaForm.password" size="small" :loading="captchaLoading" @click="loadLoginCredential">查看登录凭据</GButton>
          <div v-if="captchaForm.password" class="mt-3 flex items-center justify-between gap-2">
            <span class="block text-xs text-gray-500">密码</span>
            <GButton size="small" @click="copyText(captchaForm.password, '密码')">复制</GButton>
          </div>
          <strong v-if="captchaForm.password" class="mt-1 block break-all font-mono text-[13px] font-medium text-gray-900">
            {{ captchaForm.password }}
          </strong>
        </div>
        <div class="rounded-md border border-gray-200 p-3 text-xs text-gray-600">
          <p class="font-medium text-gray-900">处理步骤</p>
          <ol class="mt-1 list-decimal space-y-1 pl-4">
            <li>在 UAA 官网或 App 登录该账户；</li>
            <li>打开任意章节触发 478，按提示完成图形验证码；</li>
            <li>回到本页点「恢复调度」。若 UAA 仍返回 478，账户会再次进入待处理状态。</li>
          </ol>
        </div>
      </div>
      <template #footer>
        <GButton @click="captchaDialogVisible = false">稍后处理</GButton>
        <GButton type="primary" :loading="captchaSubmitting" @click="resumeAfterManualCaptcha">已完成，恢复调度</GButton>
      </template>
    </GDialog>

    <!-- 修改密码（需求 3.3） -->
    <GDialog v-model="passwordDialogVisible" title="修改登录密码" :width="dialogWidth('480px')">
      <div class="space-y-4">
        <p class="text-xs text-gray-500">
          账户「{{ passwordForm.label }}」（{{ passwordForm.loginName }}）。UAA 侧不校验旧密码，
          但这里仍要求填写当前密码：主号需要它登录后再提交改密；改密成功后新密码会写回账户池。
        </p>
        <div>
          <label class="g-label">当前密码</label>
          <GInput v-model="passwordForm.oldPassword" type="password" placeholder="留空则使用账户池里已保存的密码" />
        </div>
        <div>
          <label class="g-label">新密码</label>
          <GInput v-model="passwordForm.newPassword" type="password" placeholder="6-18 位" />
          <span class="mt-1 block text-[11px] text-gray-400">UAA 只校验长度 6–18 位，不校验复杂度</span>
        </div>
        <div>
          <label class="g-label">确认新密码</label>
          <GInput v-model="passwordForm.confirmPassword" type="password" placeholder="再次输入新密码" />
        </div>
      </div>
      <template #footer>
        <GButton @click="passwordDialogVisible = false">取消</GButton>
        <GButton type="primary" :loading="passwordSubmitting" @click="submitPassword">保存</GButton>
      </template>
    </GDialog>

    <!-- 站点配置 -->
    <GDialog v-model="siteDialogVisible" :title="editingSiteCode ? '编辑站点' : '新增站点'" :width="dialogWidth('680px')">
      <div class="g-form-grid">
        <div>
          <label class="g-label">站点代码</label>
          <GInput v-model="siteForm.code" :disabled="!!editingSiteCode" placeholder="例如 uaa" />
          <span class="mt-1 block text-[11px] text-gray-400">小写字母、数字、- 和 _，创建后不可修改</span>
        </div>
        <div>
          <label class="g-label">站点名称</label>
          <GInput v-model="siteForm.name" placeholder="例如 悠哉" />
        </div>
        <div>
          <label class="g-label">站点类型（适配器）</label>
          <GSelect
            v-model="siteForm.adapter"
            :disabled="!!editingSiteCode"
            :options="adapterOptions"
            placeholder="选择站点类型"
            @change="onSiteAdapterChange"
          />
          <span class="mt-1 block text-[11px] text-gray-400">{{ adapterOptions.length ? '来自 worker 上报的适配器注册表' : '适配器注册表为空：请先启动 crawler worker' }}</span>
        </div>
        <div>
          <label class="g-label">浏览器 Profile</label>
          <GInput v-model="siteForm.profileId" placeholder="留空使用 {code}-main" />
        </div>
        <div>
          <label class="g-label">站点代理</label>
          <GSelect
            v-model="siteForm.proxyId"
            clearable
            :options="siteProxyOptions"
            placeholder="不设置（直连）"
          />
          <span class="mt-1 block text-[11px] text-gray-400">任务选择「跟随站点代理」时使用；不配置即直连。任务指定代理优先级更高。</span>
        </div>
        <div>
          <label class="g-label">去重优先级</label>
          <GInputNumber v-model="siteForm.dedupePriority" :min="0" :max="9999" />
          <span class="mt-1 block text-[11px] text-gray-400">数值越小越优先（默认 100）；跨站排重时优先级高的站点为准。</span>
        </div>
        <div class="sm:col-span-2">
          <label class="g-label">站点入口</label>
          <GInput v-model="siteForm.baseUrl" placeholder="https://example.com" />
        </div>
        <div class="sm:col-span-2">
          <label class="g-label">备注</label>
          <GTextarea v-model="siteForm.remark" :rows="2" placeholder="可选，例如账号/线路说明" />
        </div>
        <div>
          <label class="g-label">启用站点</label>
          <div class="flex h-9 items-center gap-2">
            <GSwitch v-model="siteForm.enabled" />
            <span class="text-sm text-gray-500">{{ siteForm.enabled ? '启用' : '停用' }}</span>
          </div>
        </div>
      </div>

      <div class="mt-6">
        <div class="g-form-section-title">站点参数</div>
        <template v-if="hasSiteOptionsSchema">
          <div class="g-form-grid">
            <div
              v-for="field in visibleSiteSchemaFields"
              :key="field.key"
              :class="{ 'sm:col-span-2': field.type === 'tags' }"
            >
              <label class="g-label">
                {{ field.label || field.key }}
                <span v-if="isFieldRequired(field)" class="text-danger-text">*</span>
              </label>
              <GInput v-if="field.type === 'text'" v-model="siteOptions[field.key]" :placeholder="field.placeholder || ''" />
              <GInputNumber v-else-if="field.type === 'number'" v-model="siteOptions[field.key]" />
              <div v-else-if="field.type === 'switch'" class="flex h-9 items-center gap-2">
                <GSwitch v-model="siteOptions[field.key]" />
                <span class="text-sm text-gray-500">{{ siteOptions[field.key] ? '开启' : '关闭' }}</span>
              </div>
              <GSelect v-else-if="field.type === 'select'" v-model="siteOptions[field.key]" :options="schemaFieldOptions(field)" />
              <GSelect v-else-if="field.type === 'multi-select'" v-model="siteOptions[field.key]" multiple :options="schemaFieldOptions(field)" />
              <div v-else-if="field.type === 'tags'" class="space-y-2">
                <div class="flex min-h-9 flex-wrap items-center gap-1 rounded bg-white px-2 py-1.5 shadow-border-light">
                  <span v-for="tag in optionTagList(field)" :key="tag" class="tag-pill">
                    {{ tag }}
                    <button type="button" class="ml-1 text-gray-400 hover:text-gray-900" @click="removeOptionTag(field, tag)">×</button>
                  </span>
                  <span v-if="optionTagList(field).length === 0" class="text-xs text-gray-400">暂无，输入后回车添加</span>
                </div>
                <div class="flex items-center gap-2">
                  <div class="flex-1">
                    <GInput v-model="tagDraft[field.key]" size="small" placeholder="输入后回车添加" @enter="addOptionTag(field)" />
                  </div>
                  <GButton size="small" @click="addOptionTag(field)">添加</GButton>
                </div>
              </div>
              <GInput v-else v-model="siteOptions[field.key]" />
              <span v-if="field.requiredWhen" class="mt-1 block text-[11px] text-gray-400">必填条件：{{ field.requiredWhen }}</span>
            </div>
          </div>
        </template>
        <div v-else>
          <label class="g-label">站点参数 JSON（该站点类型未提供 optionsSchema）</label>
          <GTextarea v-model="siteForm.optionsJson" :rows="6" placeholder="{}" />
        </div>
      </div>
      <template #footer>
        <GButton @click="siteDialogVisible = false">取消</GButton>
        <GButton type="primary" :loading="submitting.site" @click="submitSite">{{ editingSiteCode ? '保存' : '创建' }}</GButton>
      </template>
    </GDialog>

    <!-- 域名池 -->
    <GDialog v-model="domainDialogVisible" :title="editingDomainId ? '编辑域名' : '新增域名'" :width="dialogWidth('560px')">
      <div class="g-form-grid">
        <div>
          <label class="g-label">站点</label>
          <GSelect v-model="domainForm.siteCode" :disabled="!!editingDomainId" :options="domainSiteOptions" placeholder="选择站点" />
        </div>
        <div>
          <label class="g-label">用途</label>
          <GSelect v-model="domainForm.purpose" :options="domainPurposeOptions" />
        </div>
        <div class="sm:col-span-2">
          <label class="g-label">域名</label>
          <GInput v-model="domainForm.url" placeholder="https://example.com" />
        </div>
        <div>
          <label class="g-label">类型</label>
          <GSelect v-model="domainForm.kind" :options="domainKindOptions" />
        </div>
        <div>
          <label class="g-label">优先级（越小越优先）</label>
          <GInputNumber v-model="domainForm.priority" :min="0" :max="9999" />
        </div>
        <div>
          <label class="g-label">启用</label>
          <div class="flex h-9 items-center gap-2">
            <GSwitch v-model="domainForm.enabled" />
            <span class="text-sm text-gray-500">{{ domainForm.enabled ? '启用' : '停用' }}</span>
          </div>
        </div>
      </div>
      <p v-if="editingDomainId" class="mt-4 text-xs text-gray-500">所属站点创建后不可修改；同一站点 + 用途 + URL 不能重复。</p>
      <template #footer>
        <GButton @click="domainDialogVisible = false">取消</GButton>
        <GButton type="primary" :loading="submitting.domain" @click="submitDomain">{{ editingDomainId ? '保存' : '创建' }}</GButton>
      </template>
    </GDialog>

    <!-- 代理配置 -->
    <GDialog v-model="proxyDialogVisible" title="代理配置" :width="dialogWidth('480px')">
      <div class="mb-4">
        <label class="g-label">名称</label>
        <GInput v-model="proxyForm.name" />
      </div>
      <div class="g-form-grid">
        <div>
          <label class="g-label">类型</label>
          <GSelect
            v-model="proxyForm.type"
            :options="[
              { label: 'HTTP', value: 'HTTP' },
              { label: 'HTTPS', value: 'HTTPS' },
              { label: 'SOCKS5', value: 'SOCKS5' }
            ]"
          />
        </div>
        <div>
          <label class="g-label">站点范围</label>
          <GSelect
            v-model="proxyForm.siteScope"
            :options="[
              { label: '全部', value: 'all' },
              { label: 'UAA', value: 'uaa' },
              { label: 'SIS001', value: 'sis001' }
            ]"
          />
        </div>
        <div>
          <label class="g-label">Host</label>
          <GInput v-model="proxyForm.host" />
        </div>
        <div>
          <label class="g-label">Port</label>
          <GInputNumber v-model="proxyForm.port" :min="1" :max="65535" />
        </div>
        <div>
          <label class="g-label">用户名</label>
          <GInput v-model="proxyForm.username" />
        </div>
        <div>
          <label class="g-label">密码</label>
          <GInput v-model="proxyForm.encryptedPassword" type="password" />
        </div>
      </div>
      <div class="mt-4">
        <label class="g-label">启用</label>
        <div class="flex h-9 items-center"><GSwitch v-model="proxyForm.enabled" /></div>
      </div>
      <template #footer>
        <GButton @click="proxyDialogVisible = false">取消</GButton>
        <GButton type="primary" @click="submitProxy">保存</GButton>
      </template>
    </GDialog>

    <!-- 采集黑白名单（全局共用） -->
    <GDialog v-model="filterDialogVisible" title="新增采集名单条目" :width="dialogWidth('480px')">
      <div class="g-form-grid">
        <div>
          <label class="g-label">名单</label>
          <GSelect
            v-model="filterForm.listType"
            :options="[
              { label: '黑名单（不采集）', value: 'BLACKLIST' },
              { label: '白名单（强制采集）', value: 'WHITELIST' }
            ]"
          />
        </div>
        <div>
          <label class="g-label">匹配方式</label>
          <GSelect
            v-model="filterForm.matchType"
            :options="[
              { label: '作品 ID / 链接', value: 'ID' },
              { label: '书名（包含即命中）', value: 'TITLE' }
            ]"
          />
        </div>
      </div>
      <div class="mt-4">
        <label class="g-label">{{ filterForm.matchType === 'TITLE' ? '书名' : '作品 ID 或完整链接' }}</label>
        <GInput
          v-model="filterForm.value"
          :placeholder="filterForm.matchType === 'TITLE' ? '如：五等分的雨姐' : '如：1329267420749238272 或 https://www.uaa.com/novel/intro?id=...'"
        />
      </div>
      <div class="mt-4">
        <label class="g-label">备注（可选）</label>
        <GInput v-model="filterForm.label" placeholder="显示用，不影响匹配" />
      </div>
      <div class="mt-4">
        <label class="g-label">生效站点</label>
        <GSelect v-model="filterForm.siteCode" :options="filterSiteOptions" />
        <p class="mt-1 text-xs text-gray-500">「所有站点」表示对全部采集任务生效。</p>
      </div>
      <div class="mt-4">
        <label class="g-label">原因（可选）</label>
        <GInput v-model="filterForm.reason" placeholder="如：源站稳定 500 / 与书名无关的引流系列" />
      </div>
      <template #footer>
        <GButton @click="filterDialogVisible = false">取消</GButton>
        <GButton type="primary" :loading="submitting.filter" @click="submitFilter">保存</GButton>
      </template>
    </GDialog>

    <!-- 调度状态抽屉 -->
    <GDrawer v-model="schedulerDrawerVisible" title="调度状态" size="720px">
      <GAlert v-if="schedulerStatus?.quartz?.error" type="error" class="mb-4">{{ schedulerStatus.quartz.error }}</GAlert>

      <div v-if="schedulerStatus?.quartz" class="mb-3 rounded-md p-4 shadow-border-light">
        <dl class="grid grid-cols-2 gap-x-6 gap-y-3">
          <div>
            <dt class="text-xs text-gray-500">调度器名称</dt>
            <dd class="mt-0.5 break-all text-sm text-gray-900">{{ schedulerStatus.quartz.schedulerName }}</dd>
          </div>
          <div>
            <dt class="text-xs text-gray-500">实例ID</dt>
            <dd class="mt-0.5 break-all text-sm text-gray-900">{{ schedulerStatus.quartz.schedulerInstanceId }}</dd>
          </div>
          <div>
            <dt class="text-xs text-gray-500">已启动</dt>
            <dd class="mt-0.5 text-sm text-gray-900">{{ schedulerStatus.quartz.started ? '是' : '否' }}</dd>
          </div>
          <div>
            <dt class="text-xs text-gray-500">待机模式</dt>
            <dd class="mt-0.5 text-sm text-gray-900">{{ schedulerStatus.quartz.standbyMode ? '是' : '否' }}</dd>
          </div>
        </dl>
      </div>

      <div v-if="schedulerStatus?.counts" class="mb-3 rounded-md p-4 shadow-border-light">
        <dl class="grid grid-cols-2 gap-x-6 gap-y-3">
          <div>
            <dt class="text-xs text-gray-500">小说采集 启用/已调度</dt>
            <dd class="mt-0.5 text-sm text-gray-900">
              {{ schedulerStatus.counts.crawlerEnabled ?? '-' }}/{{ schedulerStatus.counts.crawlerScheduled ?? '-' }}
            </dd>
          </div>
          <div>
            <dt class="text-xs text-gray-500">全部触发器</dt>
            <dd class="mt-0.5 text-sm text-gray-900">{{ (schedulerStatus.triggers || []).length }} 个</dd>
          </div>
        </dl>
      </div>

      <GTable
        :data="schedulerStatus?.triggers || []"
        :columns="[
          { key: 'jobGroup', label: '任务组', width: '140px' },
          { key: 'jobKey', label: '任务', width: '180px' },
          { key: 'triggerGroup', label: '触发器组', width: '140px' },
          { key: 'triggerKey', label: '触发器', width: '180px' },
          { key: 'state', label: '状态', width: '100px', slot: 'state' },
          { key: 'nextFireTime', label: '下次执行', width: '190px' },
          { key: 'previousFireTime', label: '上次执行', width: '190px' },
          { key: 'cron', label: 'Cron表达式' }
        ]"
        :loading="schedulerLoading"
      >
        <template #cell-state="{ row }">
          <GTag :type="getTriggerStateType(row.state)">{{ getTriggerStateLabel(row.state) }}</GTag>
        </template>
      </GTable>
    </GDrawer>

    <!-- 任务实时详情 -->
    <NovelCrawlerTaskDrawer
      v-model="taskDrawerVisible"
      :task="currentLogTask"
      :account-schedule="scheduleFor(currentLogTask)"
      :logs="taskLogs"
      :connected="wsConnected"
      :loading="loading.logs"
      :site-name="currentLogTask ? getTaskSiteLabel(currentLogTask) : ''"
      :initial-filter="taskDrawerInitialFilter"
      @close="closeTaskDrawer"
      @run="currentLogTask && runTask(currentLogTask)"
      @retry="retryTask(currentLogTask)"
      @skip-verification="skipVerification(currentLogTask)"
      @cancel="cancelTask(currentLogTask)"
    />

    <!-- 导出小说 -->
    <GDialog v-model="exportDialogVisible" title="导出小说" :width="dialogWidth('480px')">
      <div class="mb-4">
        <label class="g-label">已选择</label>
        <span class="text-sm text-gray-900">{{ selectedNovels.length }} 本小说</span>
      </div>
      <div>
        <label class="g-label">格式</label>
        <GSelect
          v-model="exportForm.format"
          :options="[
            { label: 'Markdown', value: 'MARKDOWN' },
            { label: 'TXT', value: 'TXT' },
            { label: 'HTML', value: 'HTML' },
            { label: 'EPUB', value: 'EPUB' },
            { label: 'JSON', value: 'JSON' }
          ]"
        />
      </div>
      <label class="mt-4 flex cursor-pointer items-center justify-between gap-4">
        <span>
          <span class="block text-sm font-medium text-gray-900">启用替换规则</span>
          <span class="block mt-1 text-xs text-gray-500">仅过滤导出的正文，书库原文保持不变。</span>
        </span>
        <GSwitch v-model="exportForm.applyContentRules" aria-label="启用替换规则" />
      </label>
      <p v-if="exportForm.format === 'EPUB'" class="mt-3 text-xs text-gray-500">有封面的小说会自动将封面作为 EPUB 首页。</p>
      <template #footer>
        <GButton @click="exportDialogVisible = false">取消</GButton>
        <GButton type="primary" :loading="submitting.export" @click="submitExport">导出</GButton>
      </template>
    </GDialog>

    <!-- 导入小说 -->
    <GDialog v-model="importDialogVisible" title="导入小说" :width="dialogWidth('600px')">
      <label
        class="flex cursor-pointer flex-col items-center justify-center gap-2 rounded-md border-2 border-dashed border-gray-200 px-6 py-8 text-center transition-colors hover:border-gray-300 hover:bg-gray-50"
        @dragover.prevent
        @drop.prevent="onImportFileChange(null, [...$event.dataTransfer.files].map(f => ({ raw: f, name: f.name })))"
      >
        <LucideIcon name="UploadCloud" :size="28" class="text-gray-400" />
        <div class="text-sm text-gray-600">小说文件</div>
        <input
          type="file"
          multiple
          accept=".txt,.md,.markdown,.json,text/plain,application/json"
          class="hidden"
          @change="onImportFileChange(null, [...$event.target.files].map(f => ({ raw: f, name: f.name }))); $event.target.value = ''"
        />
      </label>
      <ul v-if="importFiles.length" class="mt-3 max-h-[180px] overflow-y-auto rounded-md shadow-border-light">
        <li
          v-for="file in importFiles"
          :key="file.name"
          class="flex items-center justify-between gap-2 px-3 py-2 text-sm text-gray-900 shadow-[0_-1px_0_0_rgba(0,0,0,0.06)] first:shadow-none"
        >
          <span class="truncate">{{ file.name }}</span>
          <button
            type="button"
            class="shrink-0 text-gray-400 transition-colors hover:text-danger-text"
            title="移除"
            @click="onImportFileRemove(null, importFiles.filter(item => item !== file))"
          >
            <LucideIcon name="X" :size="14" />
          </button>
        </li>
      </ul>
      <div v-if="importResult" class="mt-4 rounded-md p-3 shadow-border-light">
        <div class="mb-2 text-sm font-medium text-gray-700">
          共 {{ importResult.totalCount || 0 }} 本，成功 {{ importResult.successCount || 0 }} 本，失败 {{ importResult.failedCount || 0 }} 本
        </div>
        <div class="grid max-h-[220px] gap-2 overflow-auto">
          <div
            v-for="(item, index) in importResult.items || []"
            :key="`${index}-${item.fileName}-${item.title}`"
            class="grid grid-cols-[auto_minmax(0,1fr)_minmax(120px,auto)] items-center gap-2 text-[13px] text-gray-600"
          >
            <span class="status-pill" :class="item.success ? 'status-success' : 'status-failed'">
              {{ item.success ? '成功' : '失败' }}
            </span>
            <span class="truncate">{{ item.title || item.fileName }}</span>
            <span class="truncate">{{ item.message }}</span>
          </div>
        </div>
      </div>
      <template #footer>
        <GButton @click="importDialogVisible = false">取消</GButton>
        <GButton type="primary" :loading="submitting.importNovels" :disabled="importFiles.length === 0" @click="submitImport">导入</GButton>
      </template>
    </GDialog>

    <!-- 新增/编辑采集规则 -->
    <GDialog v-model="ruleDialogVisible" :title="editingRuleId ? '编辑采集规则' : '新增采集规则'" :width="dialogWidth('760px')">
      <div class="g-form-grid">
        <div>
          <label class="g-label">名称</label>
          <GInput v-model="ruleForm.name" />
        </div>
        <div>
          <label class="g-label">启用</label>
          <div class="flex h-9 items-center gap-2">
            <GSwitch v-model="ruleForm.enabled" />
            <span class="text-sm text-gray-500">{{ ruleForm.enabled ? '启用' : '停用' }}</span>
          </div>
        </div>
        <div v-if="isPatternRuleType" class="sm:col-span-2">
          <label class="g-label">规则键（key）</label>
          <GInput v-model="ruleForm.key" placeholder="如 sis001.chapter.statusHeading；worker 按 key 覆盖内置默认值" />
          <p class="mt-1 text-xs text-gray-500">前缀 `sis001.title.` 管书名清洗，`sis001.chapter.` 管章节识别；同名 key 以后端规则为准。</p>
        </div>
        <div>
          <label class="g-label">{{ ruleType === 'replace' ? '排序' : '序号' }}</label>
          <GInputNumber v-model="ruleForm.order" :min="0" :max="10000" />
        </div>
        <div v-if="ruleType === 'replace'">
          <label class="g-label">替换文本</label>
          <GInput v-model="ruleForm.replacement" placeholder="留空表示删除匹配内容" />
        </div>
        <div v-if="ruleType !== 'replace'" class="sm:col-span-2">
          <label class="g-label">示例</label>
          <GInput v-model="ruleForm.example" />
        </div>
        <div class="sm:col-span-2">
          <label class="g-label">正则规则</label>
          <GTextarea v-model="ruleForm.pattern" :rows="5" />
        </div>
        <div v-if="ruleType === 'replace'" class="col-span-full space-y-2">
          <div class="flex items-center gap-2">
            <GSwitch v-model="ruleForm.isRegex" />
            <span>{{ ruleForm.isRegex ? '正则表达式' : '精确文本' }}</span>
          </div>
          <GSelect v-if="ruleForm.isRegex" v-model="ruleForm.regexStage" :options="ruleStages" />
          <p class="text-xs text-gray-500">精确文本按长到短执行，随后执行专用正则和兜底正则。</p>
        </div>
      </div>
      <template #footer>
        <GButton @click="ruleDialogVisible = false">取消</GButton>
        <GButton type="primary" :loading="submitting.rule" @click="submitRule">保存</GButton>
      </template>
    </GDialog>

    <!-- 导入采集规则：先预览，再选「新增 / 覆盖」，默认新增 -->
    <GDialog v-model="ruleImportDialogVisible" title="导入采集规则" :width="dialogWidth('680px')">
      <div class="space-y-4">
        <div class="flex flex-wrap items-center gap-x-4 gap-y-1 text-sm text-gray-600">
          <span class="min-w-0 break-all">文件：<b class="font-medium text-gray-900">{{ ruleImportFile?.name || '-' }}</b></span>
          <span>类型：<b class="font-medium text-gray-900">{{ ruleTypeLabel }}</b></span>
          <span>可导入：<b class="font-medium text-gray-900">{{ ruleImportPreview.length }}</b> 条</span>
          <span v-if="ruleImportSkipped > 0" class="text-warning-text">跳过无效项 {{ ruleImportSkipped }} 条</span>
        </div>

        <div>
          <span class="g-label">导入方式</span>
          <GRadioGroup v-model="ruleImportMode">
            <GRadio value="append" label="新增（保留现有规则，重复规则自动跳过）" />
            <GRadio value="replace" label="覆盖（先清空现有规则，再导入文件内容）" />
          </GRadioGroup>
          <p class="mt-1 text-xs text-gray-500">
            {{ ruleImportMode === 'append'
              ? '推荐：只追加文件里的规则。与现有规则 pattern/key 相同的条目会被跳过。'
              : '危险：当前 ' + rules.length + ' 条规则会被文件内容整份替换，无法撤销。' }}
          </p>
        </div>

        <div>
          <span class="g-label">预览（前 50 条）</span>
          <div class="max-h-[300px] overflow-auto rounded-md shadow-border-light">
            <table class="w-full text-left text-xs">
              <thead class="sticky top-0 bg-gray-50 text-gray-500">
                <tr>
                  <th class="px-3 py-2 font-medium">名称</th>
                  <th v-if="isPatternRuleType" class="px-3 py-2 font-medium">规则键</th>
                  <th class="px-3 py-2 font-medium">规则</th>
                  <th v-if="ruleType === 'replace'" class="px-3 py-2 font-medium">替换为</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="(item, index) in ruleImportPreview.slice(0, 50)" :key="index" class="border-t border-gray-100">
                  <td class="max-w-[140px] truncate px-3 py-2 text-gray-900" :title="item.name">{{ item.name }}</td>
                  <td v-if="isPatternRuleType" class="max-w-[160px] truncate px-3 py-2 font-mono text-gray-600" :title="item.key">{{ item.key || '-' }}</td>
                  <td class="max-w-[240px] truncate px-3 py-2 font-mono text-gray-600" :title="item.pattern">{{ item.pattern || '-' }}</td>
                  <td v-if="ruleType === 'replace'" class="max-w-[100px] truncate px-3 py-2 text-gray-500" :title="item.replacement">{{ item.replacement || '空' }}</td>
                </tr>
              </tbody>
            </table>
          </div>
          <p v-if="ruleImportPreview.length > 50" class="mt-1 text-xs text-gray-400">仅预览前 50 条，其余 {{ ruleImportPreview.length - 50 }} 条同样会按所选方式导入。</p>
        </div>
      </div>
      <template #footer>
        <GButton @click="ruleImportDialogVisible = false">取消</GButton>
        <GButton type="primary" :loading="submitting.ruleImport" @click="confirmRuleImport">
          {{ ruleImportMode === 'replace' ? '覆盖导入' : '新增导入' }}
        </GButton>
      </template>
    </GDialog>
    <!-- 小说详情抽屉 -->
    <GDrawer v-model="detailDrawerVisible" :size="isMobile ? '100%' : '72%'">
      <template #title>{{ currentNovel?.title || '小说详情' }}</template>
      <div v-if="currentNovel" class="space-y-6">
        <div class="flex flex-wrap items-center gap-2">
          <a
            v-if="currentNovel.sourceUrl"
            :href="currentNovel.sourceUrl"
            target="_blank"
            rel="noreferrer"
            class="text-[13px] text-link hover:underline"
          >源站链接</a>
          <GButton size="small" icon="BookOpen" @click="openNovelReader(currentNovel)">阅读</GButton>
          <GButton
            size="small"
            icon="Heart"
            :loading="submitting.favorite === currentNovel.id"
            @click="toggleFavorite(currentNovel)"
          >{{ currentNovel.favorite ? '已收藏' : '收藏' }}</GButton>
          <GButton
            size="small"
            icon="Rss"
            :loading="followPending(currentNovel.id)"
            :title="isNovelFollowed(currentNovel.id) ? '取消追更' : '加入追更（定时检查更新并静默增量入库）'"
            @click="toggleNovelFollow(currentNovel)"
          >{{ isNovelFollowed(currentNovel.id) ? '已追更' : '追更' }}</GButton>
          <GButton size="small" icon="RotateCw" :loading="submitting.recrawl === currentNovel.id" @click="recrawlNovel(currentNovel)">重爬整本</GButton>
          <GButton v-if="currentNovel.contentType !== 'comic'" size="small" @click="toolMode = 'structure'">结构重组</GButton>
          <GButton size="small" icon="ListOrdered" @click="openChapterEditor(currentNovel)">编辑目录</GButton>
        </div>

        <div class="flex gap-4">
          <img v-if="coverSrc" :src="coverSrc" class="h-40 w-[120px] shrink-0 rounded-md object-cover shadow-card" alt="封面" @error="markCoverError(currentNovel)" />
          <div class="min-w-0 flex-1">
            <div class="mb-3 flex flex-wrap gap-3 text-sm text-gray-600">
              <span>作者：{{ currentNovel.author || '-' }}</span>
              <span>分类：{{ formatCategories(currentNovel.category) }}</span>
              <span v-if="currentNovel.siteCode !== 'pixiv'">肉量：{{ formatPornRate(currentNovel.pornRate) }}</span>
              <span>来源：{{ getSiteName(currentNovel.siteCode) }}</span>
              <span v-if="currentNovel.forumName">版块：{{ currentNovel.forumName }}</span>
              <span v-if="currentNovel.wordCount">字数：{{ currentNovel.wordCount.toLocaleString() }}</span>
              <span v-if="currentNovel.chapterCount > 0">章节：{{ currentNovel.chapterCount }} 章</span>
            </div>
            <div class="flex flex-wrap gap-1">
              <button v-for="tag in currentNovel.tags || []" :key="tag" type="button" class="tag-pill" @click.stop="filterByTag(tag)">{{ tag }}</button>
            </div>
          </div>
        </div>

        <section>
          <h4 class="mb-3 text-[15px] font-semibold text-gray-900">简介</h4>
          <p class="leading-[1.8] text-gray-600">{{ currentNovel.intro || '暂无简介' }}</p>
        </section>

        <div class="grid grid-cols-1 items-stretch gap-4 lg:grid-cols-[280px_minmax(0,1fr)]">
          <aside class="flex min-h-[560px] max-h-[calc(100dvh-280px)] flex-col overflow-hidden rounded-md bg-white shadow-border-light max-[768px]:min-h-0 min-[769px]:max-h-[calc(100vh-280px)] max-[768px]:max-h-[calc(100dvh-220px)]">
            <NovelDetailToc
              :key="currentNovel.id"
              :chapters="chapters"
              :selected-id="currentChapter?.id"
              :loading="loading.chapters"
              @select="openChapter"
            >
              <template #default="{ chapter }">
                <span class="flex min-w-0 items-center gap-1">
                  <span class="truncate">{{ formatLatestChapter(chapter) }}</span>
                  <span
                    v-if="chapter.sourceSite"
                    class="shrink-0 rounded bg-gray-50 px-1 py-0.5 text-[10px] leading-4 text-gray-400"
                  >{{ chapter.sourceSite }}</span>
                  <span
                    v-if="chapter.contentState === 'PENDING'"
                    class="shrink-0 rounded bg-gray-100 px-1.5 py-0.5 text-[10px] leading-4 text-gray-500"
                  >未缓存</span>
                </span>
                <span v-if="(chapter.sourceSite || currentNovel.siteCode) !== 'pixiv' && Number(chapter.pornRate) > 0" class="ml-1 shrink-0 text-[11px] text-gray-400">{{ formatPornRate(chapter.pornRate) }}</span>
              </template>
            </NovelDetailToc>
          </aside>

          <section class="flex min-h-[560px] max-h-[calc(100dvh-280px)] flex-col overflow-hidden rounded-md bg-white shadow-border-light max-[768px]:min-h-0 min-[769px]:max-h-[calc(100vh-280px)] max-[768px]:max-h-[calc(100dvh-220px)]">
            <div class="flex flex-wrap items-center justify-between gap-2 p-3 shadow-[0_1px_0_0_rgba(0,0,0,0.08)]">
              <h4 class="text-[15px] font-semibold text-gray-900">{{ currentChapter?.title || '整本正文' }}</h4>
              <div class="flex flex-wrap items-center gap-2">
                <GButton size="small" icon="BookOpen" :loading="loading.chapterContent && !currentChapter" @click="showWholeNovel">整本</GButton>
                <div class="flex items-center gap-2">
                  <GSwitch v-model="readerOptions.applyContentRules" @change="reloadCurrentChapter" />
                  <span class="text-sm text-gray-500">替换规则</span>
                </div>
                <GButton
                  v-if="currentChapter"
                  size="small"
                  icon="RotateCw"
                  :loading="submitting.recrawlChapter === currentChapter.id"
                  @click="recrawlChapter(currentChapter)"
                >重爬章节</GButton>
              </div>
            </div>
            <div class="relative flex-1 overflow-y-auto p-4">
              <div v-if="loading.chapterContent" class="absolute inset-0 z-10 flex items-center justify-center bg-white/70">
                <GSpin text="加载中..." />
              </div>
              <GEmpty v-if="!loading.chapterContent && !readerText" description="点击左侧章节开始阅读" />
              <div v-else class="whitespace-pre-wrap text-sm leading-7 text-gray-700">{{ readerText }}</div>
            </div>
          </section>
        </div>
      </div>
    </GDrawer>

  </div>
</template>

<script setup>
import NovelToolsDialog from '@/components/common/NovelToolsDialog.vue'
import TaskEditorDialog from '@/components/common/TaskEditorDialog.vue'
import { useTaskCreation } from '@/composables/useTaskCreation'
import { computed, defineAsyncComponent, nextTick, onMounted, onUnmounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { Client } from '@stomp/stompjs'
import { toast } from '@/utils/toast'
import { confirmDialog } from '@/utils/confirm'
import { getWsBaseUrl } from '@/utils/desktopRuntime'
import { createCrawlerTaskReader } from '@/utils/crawlerTaskReader'
import LucideIcon from '@/components/LucideIcon'
import NovelCrawlerTaskDrawer from '@/components/common/NovelCrawlerTaskDrawer.vue'
import NovelDetailToc from '@/components/common/NovelDetailToc.vue'
import UaaAccountSchedule from '@/components/common/UaaAccountSchedule.vue'
import GSelectionBar from '@/components/ui/GSelectionBar.vue'
import { useIsMobile } from '@/composables/useIsMobile'
import {
  GAlert, GButton, GCheckbox, GDialog, GDrawer, GDropdown, GEmpty, GInput, GInputNumber, GPagination,
  GRadio, GRadioGroup, GSelect, GSpin, GSwitch, GTable, GTabs, GTag, GTextarea
} from '@/components/ui'
import { crawlerApi, novelReaderApi, novelsApi, readerEngineApi } from '@/api/crawler'
import { imageProxyUrl } from '@/api/readerExtra'
import { useFollow } from '@/composables/useFollow'
import { usePageRefresh } from '@/composables/usePageRefresh'
import { schedulerApi } from '@/api/scheduler'
import { scrollAppToTop } from '@/utils/scroll'

const router = useRouter()
const route = useRoute()
const NOVEL_RETURN_STATE_KEY = 'cloud.novel-crawler.return-state'
const NOVEL_RETURN_STATE_TTL = 24 * 60 * 60 * 1000
const NOVEL_VIEW_STORAGE_KEY = 'cloud.novel-crawler.view-mode'
// 三个侧栏入口共用本页面，按 view 切换可见页签集合；在线搜索为独立页面 /online-search
const props = defineProps({ view: { type: String, default: 'crawler' } })
const TAB_SETS = {
  library: [
    { label: '小说库', name: 'library' },
    { label: '最近观看', name: 'recent' },
    { label: '在线书架', name: 'shelf' },
    { label: '在线搜索', name: 'search' },
    { label: 'RSS 阅读', name: 'rss' }
  ],
  crawler: [
    { label: '采集任务', name: 'tasks' },
    { label: '追更管理', name: 'follow' },
    { label: '在线书架', name: 'shelf' },
    { label: '采集规则', name: 'rules' },
    { label: '灌水检测', name: 'water' },
    { label: '作品排重', name: 'duplicates' },
    { label: '章节去重', name: 'chapter-dedupe' },
    { label: '一致性检查', name: 'consistency' },
    { label: '站点设置', name: 'settings' },
    { label: '书源调试', name: 'debug' },
    { label: '书源管理', name: 'sources' }
  ]
}
const EMBEDDED_COMPONENTS = {
  duplicates: defineAsyncComponent(() => import('@/components/common/NovelDedupeDialog.vue')),
  'chapter-dedupe': defineAsyncComponent(() => import('@/components/common/ChapterDedupe.vue')),
  consistency: defineAsyncComponent(() => import('@/components/common/NovelConsistency.vue')),
  rss: defineAsyncComponent(() => import('./RssReader.vue')),
  debug: defineAsyncComponent(() => import('./ReaderDebug.vue')),
  sources: defineAsyncComponent(() => import('./ReaderSources.vue')),
  follow: defineAsyncComponent(() => import('./FollowManage.vue')),
  shelf: defineAsyncComponent(() => import('@/components/reader/ReaderShelf.vue')),
  search: defineAsyncComponent(() => import('@/components/reader/ReaderSourceSearch.vue'))
}
const visibleTabs = computed(() => TAB_SETS[props.view] || TAB_SETS.crawler)
const embeddedComponent = computed(() => EMBEDDED_COMPONENTS[activeTab.value] || null)
const viewTitle = computed(() => props.view === 'library' ? '小说库' : '小说采集')
const viewSubtitle = computed(() => props.view === 'library'
  ? '小说库与 RSS 阅读'
  : '任务控制、采集规则、站点设置与书源工具')
const isVisibleTab = (tab) => visibleTabs.value.some(item => item.name === tab)
const defaultTab = () => visibleTabs.value[0]?.name || 'tasks'
const NOVEL_TABS = ['tasks', 'library', 'rules', 'water', 'settings']
let restoringCrawlerState = false
const readNovelViewMode = () => {
  try {
    return localStorage.getItem(NOVEL_VIEW_STORAGE_KEY) === 'grid' ? 'grid' : 'list'
  } catch {
    return 'list'
  }
}
const activeTab = ref(defaultTab())
const pageTabs = ref(null)
// 书库深链会直接选中靠后的页签，只移动横向标签栏，不改变页面纵向滚动位置。
watch([pageTabs, activeTab], ([tabs]) => {
  const bar = tabs?.$el?.querySelector('[role="tablist"]')
  const selected = bar?.querySelector('[aria-selected="true"]')
  if (!selected || bar.scrollWidth <= bar.clientWidth) return
  const rect = selected.getBoundingClientRect()
  const bounds = bar.getBoundingClientRect()
  if (rect.left < bounds.left || rect.right > bounds.right) {
    bar.scrollLeft += rect.left - bounds.left - (bar.clientWidth - rect.width) / 2
  }
}, { flush:'post' })
const novelViewMode = ref(readNovelViewMode())
const setNovelView = (mode) => {
  novelViewMode.value = mode === 'grid' ? 'grid' : 'list'
  // 列表↔图标是两种完全不同的排版，保留旧滚动位置只会落到半截卡片上
  scrollAppToTop()
  try {
    localStorage.setItem(NOVEL_VIEW_STORAGE_KEY, novelViewMode.value)
  } catch {
    // 隐私模式等场景下 localStorage 不可写，忽略即可
  }
}
const sites = ref([])
const adapters = ref([])
const domains = ref([])
const domainSiteFilter = ref('')
const typeConfigs = ref([])
const siteDialogVisible = ref(false)
const editingSiteCode = ref(null)
const domainDialogVisible = ref(false)
const editingDomainId = ref(null)
const siteOptions = ref({})
const tagDraft = reactive({})
const siteForm = reactive({
  code: '', name: '', baseUrl: '', adapter: '', profileId: '', remark: '', enabled: true, optionsJson: '',
  proxyId: null, clearProxy: false, dedupePriority: 100
})
const domainForm = reactive({
  siteCode: '', url: '', purpose: 'WEB', kind: 'BACKUP', priority: 100, enabled: true
})
const tasks = ref([])
const novels = ref([])
const tags = ref([])
const authors = ref([])
const proxies = ref([])
// 采集黑白名单（全局共用，复用 file_filter_list 的 scope=CRAWL 条目）
const crawlFilters = ref([])
const filterDialogVisible = ref(false)
const filterForm = reactive({ listType: 'BLACKLIST', matchType: 'ID', value: '', label: '', siteCode: '', reason: '' })
const siteAccounts = ref([])
// 兼容旧版写入的明确 478 错误。冷却期结束不代表人工验证已经完成。
const needsManualVerification = row => row.siteCode === 'uaa' && (
  row.captchaRequired || String(row.lastErrorCode) === '478'
  || /(?:code["']?\s*[:=]\s*["']?|UAA\s*返回\s*)478\b/i.test(row.lastError || '')
)
const pendingVerification = computed(() => siteAccounts.value.filter(needsManualVerification))
const siteAccountDialogVisible = ref(false)
// 478 待人工处理弹窗 / 改密弹窗（需求 3.1 注 / 3.3）
const captchaDialogVisible = ref(false)
const captchaLoading = ref(false)
const captchaSubmitting = ref(false)
const captchaForm = reactive({ accountId: null, label: '', loginName: '', password: '', note: '' })
const passwordDialogVisible = ref(false)
const passwordSubmitting = ref(false)
const passwordForm = reactive({ accountId: null, label: '', loginName: '', oldPassword: '', newPassword: '', confirmPassword: '' })
// 会员信息（会员有效期）查询中的账户 id；首次进「站点设置」自动补查过的账户记在这里
const memberInfoLoading = reactive({})
const autoMemberInfoQueried = new Set()
const siteAccountForm = reactive({
  id: null, siteCode: 'uaa', label: '', loginName: '', password: '',
  memberChapters: true, priority: 100, status: 'ACTIVE', dailyChapterLimit: 0
})
const sessions = ref([])
const selectedNovels = ref([])
const selectedTasks = ref([])
const isMobile = useIsMobile()
const taskLogs = ref([])
const rules = ref([])
const chapters = ref([])
const currentNovel = ref(null)
const currentChapter = ref(null)
const currentLogTask = ref(null)
const taskDrawerVisible = ref(false)
const taskDrawerInitialFilter = ref('all')
const wsConnected = ref(false)
const ruleType = ref('replace')
const editingRuleId = ref(null)
const editingTaskId = ref(null)
const importFiles = ref([])
const importResult = ref(null)
const readerOptions = reactive({ applyContentRules: false })

const loading = reactive({ tasks: false, novels: false, logs: false, rules: false, chapters: false, chapterContent: false, sites: false, domains: false, typeConfigs: false, recent: false })
const submitting = reactive({ task: false, export: false, importNovels: false, retry: false, deleteNovels: false, recrawl: null, recrawlChapter: null, rule: false, skipVerification: null, favorite: null, runBatch: false, deleteTasks: false, proxyTest: null, deleteProxy: null, site: false, domain: false, verifySite: null, typeConfig: null, ruleImport: false, filter: false, deleteFilter: null })

const taskQuery = reactive({ siteCode: '', status: '' })
const taskPage = ref(1)
const taskPageSize = ref(20)
const taskTotal = ref(0)

const schedulerDrawerVisible = ref(false)
const schedulerStatus = ref(null)
const schedulerLoading = ref(false)

const getTriggerStateLabel = (state) => {
  const map = {
    NONE: '无',
    NORMAL: '正常',
    PAUSED: '暂停',
    COMPLETE: '完成',
    ERROR: '错误',
    BLOCKED: '阻塞'
  }
  return map[state] || state
}

const getTriggerStateType = (state) => {
  const map = {
    NORMAL: 'success',
    PAUSED: 'warning',
    ERROR: 'danger',
    BLOCKED: 'danger',
    COMPLETE: 'info'
  }
  return map[state] || ''
}

const openSchedulerStatus = async () => {
  schedulerDrawerVisible.value = true
  schedulerLoading.value = true
  try {
    const res = await schedulerApi.status()
    if (res.success) {
      schedulerStatus.value = res.data || null
    } else {
      toast.error(res.message || '获取调度状态失败')
    }
  } finally {
    schedulerLoading.value = false
  }
}

const novelQuery = reactive({ keyword: '', siteCode: '', contentType: '', tag: '', author: '', forumId: '', favorite: false, sort: '' })
// ≤768 书库筛选墙折叠：首屏只留关键词 + 排序 + 视图切换（视觉规范 §5.3）
const libraryFiltersOpen = ref(false)
const activeLibraryFilterCount = computed(() => [
  novelQuery.siteCode, novelQuery.contentType, novelQuery.tag,
  novelQuery.author, novelQuery.forumId, novelQuery.favorite
].filter(Boolean).length)
// 批量动作条：文案与危险项按交互规范 §3.2；能力复用页面既有 handler
const libraryBatchPrimary = computed(() => ({
  label: '导出', command: 'export', disabled: !!submitting.export
}))
const libraryBatchSecondary = computed(() => undefined)
const libraryBatchMore = computed(() => [
  { label: '批量删除', command: 'delete', danger: true, divided: true, disabled: !!submitting.deleteNovels }
])
const handleLibraryBatchCommand = (command) => {
  if (command === 'export') openExportDialog()
  else if (command === 'delete') deleteSelectedNovels()
}
// 切页签后清空选中，动作条立即消失（交互规范 §3.3）
watch(activeTab, (tab) => { if (tab !== 'library') selectedNovels.value = [] })
// 书库内容类型筛选：空 = 全部；漫画与小说共用同一套书库列表
const novelContentTypeOptions = [
  { label: '小说', value: 'novel' },
  { label: '漫画', value: 'comic' }
]
const novelSortOptions = [
  { label: '默认排序', value: '' },
  { label: '字数从多到少', value: 'wordCountDesc' },
  { label: '字数从少到多', value: 'wordCountAsc' },
  { label: '肉量从高到低', value: 'pornRateDesc' },
  { label: '肉量从低到高', value: 'pornRateAsc' }
]
// 排序下拉值 → 后端 /novels 的 sort + direction；word_count 为 NULL 的排在最后
const novelSortParams = {
  wordCountDesc: { sort: 'wordCount', direction: 'desc' },
  wordCountAsc: { sort: 'wordCount', direction: 'asc' },
  pornRateDesc: { sort: 'pornRate', direction: 'desc' },
  pornRateAsc: { sort: 'pornRate', direction: 'asc' }
}
const novelPage = ref(1)
const novelPageSize = ref(20)
const novelTotal = ref(0)
// 翻页后清空选中：避免动作条停留在已翻走的结果上（交互规范 §3.3）
watch([novelPage, novelPageSize], () => { selectedNovels.value = [] })

const taskDialogVisible = ref(false)
const proxyDialogVisible = ref(false)
const exportDialogVisible = ref(false)
const importDialogVisible = ref(false)
const detailDrawerVisible = ref(false)
const ruleDialogVisible = ref(false)
// 规则导入：文件先解析成预览，用户在弹窗里选「新增 / 覆盖」后才真正写库
const ruleImportInput = ref(null)
const ruleImportDialogVisible = ref(false)
const ruleImportFile = ref(null)
const ruleImportRaw = ref([])
const ruleImportPreview = ref([])
const ruleImportSkipped = ref(0)
const ruleImportMode = ref('append')
const taskFormRef = ref(null)
let crawlerStomp = null
let overviewSubscription = null
let quotaSubscription = null
let logSubscription = null
let logSubscriptionTaskId = null
let fallbackPollTimer = null

// SIS001 纯评论页阈值哨兵：'auto' = 跟随站点参数；'0' = 翻到底；正整数 = 连续 N 页无正文才停。
// 不能用 null / ''：GSelect 把两者都当作「未选择」，会显示占位符而不是选项文案。
const SIS_LIMIT_AUTO = 'auto'

const taskForm = reactive({
  siteCode: 'uaa',
  // 站点下拉的取值：uaa / uaa:comic（同一站点按内容拆成两项），其它站点＝siteCode
  siteOption: 'uaa',
  // novel = 小说 / 文章采集；comic = UAA 漫画（App API 逐话下图片，不走浏览器）
  contentKind: 'novel',
  taskType: 'CRAWL_LIST',
  startUrl: '',
  maxPages: 1,
  fetchAllPages: false,
  skipUnchangedByListUpdatedAt: true,
  skipCrossSiteDuplicate: true,
  // 采集作品的黑/白名单已统一到「设置 → 采集黑白名单」全局维护，任务上不再有该字段
  // 需求 3.1：任务上不再有「抓取会员章节」开关——采集范围由账户池里有没有免费/会员账户自动决定。
  // SIS001：连续多少页「纯评论页」后停止翻页；'auto' = 跟随站点参数（站点没配则用 worker 默认 2），'0' = 翻到底
  detailCommentPageLimit: SIS_LIMIT_AUTO,
  minChapterWords: '',
  browserProfileId: '',
  proxyMode: 'SITE_DEFAULT',
  proxyId: null,
  cdpRecoveryEnabled: true,
  cdpRecoveryMaxAttempts: 1,
  cdpRecoveryRestartWaitSeconds: 3,
  cdpRecoveryBackoffSeconds: 5,
  filters: {},
  cronExpression: '',
  scheduleEnabled: false
})

const taskRules = {
  siteCode: [{ required: true, message: '请选择站点', trigger: 'change' }]
}

const proxyForm = reactive({
  name: '',
  type: 'HTTP',
  host: '',
  port: 8080,
  username: '',
  encryptedPassword: '',
  siteScope: 'all',
  enabled: true
})

const exportForm = reactive({ format: 'MARKDOWN', applyContentRules: false })
// reader 引擎全局浏览器会话配置（A16/G38）：只保存选中的 Profile，不自动创建、不自动启停
const engineConfig = reactive({ browserProfileId: null })
const browserProfiles = ref([])
const ruleStageLabel = row => row.isRegex === false ? '精确文本' : row.regexStage === 'FALLBACK' ? '兜底正则' : '专用正则'
const ruleStages = [
  { label: '专用正则', value: 'SPECIFIC' },
  { label: '兜底正则', value: 'FALLBACK' }
]
const ruleForm = reactive({
  isRegex: false,
  regexStage: 'SPECIFIC',
  name: '',
  key: '',
  enabled: true,
  order: 0,
  pattern: '',
  replacement: '',
  example: ''
})

const ruleTypeOptions = [
  { label: '正文替换', value: 'replace' },
  { label: '章节目录', value: 'toc' },
  { label: 'SIS001 解析', value: 'toc-sis' }
]

// SIS001 专属解析规则（书名清洗 + 章节识别），key 是 worker 里约定的点分键
const isPatternRuleType = computed(() => ruleType.value === 'toc-sis')

const siteNameMap = computed(() => {
  const map = {}
  sites.value.forEach(site => { map[site.code] = site.name })
  return map
})

// 站点类型下拉：选项来自 /crawler/adapters 的 adapter/displayName
const adapterOptions = computed(() => adapters.value.map(adapter => ({
  label: adapter.displayName ? `${adapter.displayName}（${adapter.adapter}）` : adapter.adapter,
  value: adapter.adapter
})))

const domainSiteOptions = computed(() => sites.value.map(site => ({
  label: site.name ? `${site.name}（${site.code}）` : site.code,
  value: site.code
})))

const domainPurposeOptions = [
  { label: 'WEB（页面入口/校验）', value: 'WEB' },
  { label: 'API（登录与业务线路）', value: 'API' }
]
const domainKindOptions = [
  { label: '主键（优先）', value: 'PRIMARY' },
  { label: '备用', value: 'BACKUP' }
]

const schemaFieldsOf = (schema) => (schema && Array.isArray(schema.fields) ? schema.fields.filter(field => field?.key) : [])

// optionsSchema 优先取站点列表返回的那份，其次回落到所选 adapter 的注册表 schema
const siteSchemaFields = computed(() => {
  const site = sites.value.find(item => item.code === editingSiteCode.value)
  const siteFields = schemaFieldsOf(site?.optionsSchema)
  if (siteFields.length) return siteFields
  const adapter = adapters.value.find(item => item.adapter === siteForm.adapter)
  return schemaFieldsOf(adapter?.optionsSchema)
})

const hasSiteOptionsSchema = computed(() => siteSchemaFields.value.length > 0)

// requiredWhen/visibleWhen 统一按 `key=value` 表达式判断
const matchSchemaCondition = (expression) => {
  if (!expression) return true
  const text = String(expression).trim()
  if (!text) return true
  const index = text.indexOf('=')
  if (index < 0) {
    const actual = siteOptions.value[text]
    return Array.isArray(actual) ? actual.length > 0 : Boolean(actual) && String(actual) !== 'false'
  }
  const key = text.slice(0, index).trim()
  const expected = text.slice(index + 1).trim()
  const actual = siteOptions.value[key]
  if (Array.isArray(actual)) return actual.some(item => String(item) === expected)
  if (typeof actual === 'boolean') return String(actual) === expected
  return String(actual ?? '') === expected
}

const visibleSiteSchemaFields = computed(() => siteSchemaFields.value.filter(field => matchSchemaCondition(field.visibleWhen)))

const isFieldRequired = (field) => {
  if (!field) return false
  if (field.required === true) return true
  return field.requiredWhen ? matchSchemaCondition(field.requiredWhen) : false
}

const isOptionEmpty = (value) => value === undefined || value === null || value === ''
  || (Array.isArray(value) && value.length === 0)

const schemaFieldOptions = (field) => {
  const raw = Array.isArray(field?.options) ? field.options : []
  return raw.map(item => {
    if (item && typeof item === 'object') {
      return { label: item.label ?? String(item.value ?? ''), value: item.value ?? item.label }
    }
    return { label: String(item), value: item }
  })
}

const cloneOptionValue = (value) => (Array.isArray(value) ? [...value] : value)

const applySchemaDefaults = (fields, source) => {
  const next = { ...(source || {}) }
  for (const field of fields || []) {
    if (field?.key == null) continue
    if (next[field.key] === undefined) {
      if (field.default !== undefined) {
        next[field.key] = field.type === 'number' && Number.isFinite(Number(field.default))
          ? Number(field.default)
          : cloneOptionValue(field.default)
      } else if (field.type === 'switch') {
        next[field.key] = false
      } else if (field.type === 'multi-select' || field.type === 'tags') {
        next[field.key] = []
      }
    } else if (field.type === 'number' && next[field.key] !== '' && Number.isFinite(Number(next[field.key]))) {
      next[field.key] = Number(next[field.key])
    } else if ((field.type === 'tags' || field.type === 'multi-select') && typeof next[field.key] === 'string') {
      next[field.key] = String(next[field.key]).split(/[,，]/).map(item => item.trim()).filter(Boolean)
    }
  }
  return next
}

const optionTagList = (field) => {
  const value = siteOptions.value?.[field?.key]
  if (Array.isArray(value)) return value.map(item => String(item)).filter(Boolean)
  if (typeof value === 'string' && value.trim()) {
    return value.split(/[,，]/).map(item => item.trim()).filter(Boolean)
  }
  return []
}

const addOptionTag = (field) => {
  if (!field?.key) return
  const text = String(tagDraft[field.key] || '').trim()
  if (!text) return
  const next = optionTagList(field)
  text.split(/[,，]/).map(item => item.trim()).filter(Boolean).forEach(tag => {
    if (!next.includes(tag)) next.push(tag)
  })
  siteOptions.value = { ...siteOptions.value, [field.key]: next }
  tagDraft[field.key] = ''
}

const removeOptionTag = (field, tag) => {
  if (!field?.key) return
  siteOptions.value = { ...siteOptions.value, [field.key]: optionTagList(field).filter(item => item !== tag) }
}

const onSiteAdapterChange = () => {
  if (editingSiteCode.value) return
  siteOptions.value = applySchemaDefaults(siteSchemaFields.value, siteOptions.value)
}

const isLastEnabledUaaApiDomain = (row) => {
  if (!row || row.purpose !== 'API' || row.enabled === false) return false
  const site = sites.value.find(item => item.code === row.siteCode)
  if (!site || site.adapter !== 'uaa' || site.enabled === false) return false
  return domains.value.filter(domain => domain.siteCode === row.siteCode
    && domain.purpose === 'API'
    && domain.enabled !== false).length <= 1
}

const typeConfigChanged = (row) => {
  const original = row?._original
  if (!original) return false
  return Number(row.failureThreshold) !== Number(original.failureThreshold)
    || Number(row.cooldownMinutes) !== Number(original.cooldownMinutes)
    || Number(row.quotaCooldownMinutes) !== Number(original.quotaCooldownMinutes)
}

const getDomainPurposeLabel = (value) => (value === 'API' ? 'API' : value === 'WEB' ? 'WEB' : '-')
const getDomainPurposeClass = (value) => (value === 'API' ? 'status-running' : 'status-pending')
const getDomainKindLabel = (value) => ({ PRIMARY: '主键', BACKUP: '备用' }[value] || value || '-')

const supportsListRange = computed(() => ['sis001', 'uaa', 'pixiv'].includes(taskForm.siteCode))
// 站点下拉：UAA 按内容拆成「小说 / 漫画」两项，其余站点保持一项
const taskSiteOptions = computed(() => (sites.value || []).flatMap(site => site.code === 'uaa'
  ? [
      { label: `${site.name} · 小说`, value: 'uaa' },
      { label: `${site.name} · 漫画`, value: 'uaa:comic' }
    ]
  : [{ label: site.name, value: site.code }]))
// 漫画采集：UAA App API，任务语义与小说一致（列表采集翻页 / 详情采集指定作品）。
const isComicTask = computed(() => taskForm.contentKind === 'comic')
// 漫画详情采集才需要作品地址；列表采集由接口返回作品。
const isComicDetail = computed(() => isComicTask.value && taskForm.taskType === 'CRAWL_DETAIL')
const isSisTask = computed(() => taskForm.siteCode === 'sis001')
// SIS001 站点参数里的默认值（页面「站点设置 → 适配器参数」），用于提示「留空时实际生效多少」
const sisSiteCommentLimit = computed(() => {
  const value = currentTaskSite.value?.options?.detailCommentPageLimit
  return value === undefined || value === null || value === '' ? null : Number(value)
})
// 'auto' = 跟随站点参数；'0' = 关闭提前收工、一直翻到 maxpage；N = 连续 N 页无正文才停。
// 哨兵不能用 null / ''：GSelect 把两者都当作「未选择」，会显示占位符而不是选项文案。
const sisCommentLimitOptions = computed(() => {
  const siteLabel = sisSiteCommentLimit.value === null ? '跟随站点默认（2 页）' : `跟随站点默认（${sisSiteCommentLimit.value} 页）`
  return [
    { label: siteLabel, value: SIS_LIMIT_AUTO },
    ...Array.from({ length: 11 }, (_, index) => ({
      label: index === 0 ? '0 页（关闭提前收工，翻到底）' : `${index} 页`,
      value: String(index)
    }))
  ]
})
const sisCommentLimitCaption = computed(() => {
  const siteValue = sisSiteCommentLimit.value
  const fallback = siteValue === null ? 'worker 默认 2 页' : `站点设置 ${siteValue} 页`
  return `连续 N 页没有任何可入库正文就停止翻页（省掉整段评论区）；「跟随站点默认」= ${fallback}。章节之间夹的一两页回复不会截断。`
})
// 需求 3.1：任务上不再有「抓取会员章节」开关。采集范围完全由账户池决定：
// 免费章节用免费账户取、会员章节用会员账户取；缺哪类账户就少采哪类章节。
const uaaCollectScopeCaption = computed(() => {
  const rows = siteAccounts.value.filter(row => row.siteCode === 'uaa' && row.status === 'ACTIVE' && !needsManualVerification(row))
  const memberCount = rows.filter(row => row.member).length
  const freeCount = rows.filter(row => !row.member).length
  const pendingCaptcha = pendingVerification.value.length
  const parts = [`会员账户 ${memberCount} 个、免费账户 ${freeCount} 个`]
  if (pendingCaptcha > 0) parts.push(`另有 ${pendingCaptcha} 个需手动验证`)
  if (memberCount === 0 && freeCount === 0) {
    return `当前没有可用账户，任务无法采集。${parts.join('，')}。请到「站点设置 → 站点账户」处理验证或添加账户。`
  }
  if (memberCount === 0) {
    return `免费账户抓免费章节，会员账户抓会员章节。当前${parts.join('，')}：没有会员账户，只采集免费章节。`
  }
  return `免费账户抓免费章节，会员账户抓会员章节。当前${parts.join('，')}。`
})
const currentTaskSite = computed(() => sites.value.find(site => site.code === taskForm.siteCode) || null)
const taskSchemaFields = computed(() => {
  const fields = currentTaskSite.value?.taskFormSchema?.fields
  return Array.isArray(fields) ? fields : []
})
const taskSiteFields = computed(() => taskSchemaFields.value.filter(field =>
  !['maxPages', 'skipCrossSiteDuplicate'].includes(field.key)
))
const taskFieldVisible = (field) => {
  if (!field?.visibleWhen) return true
  const [key, expected] = String(field.visibleWhen).split('=')
  return String(taskForm.filters[key] ?? '') === String(expected ?? '')
}
const taskFieldRequired = (field) => {
  if (!field?.requiredWhen) return false
  const [key, expected] = String(field.requiredWhen).split('=')
  return String(taskForm.filters[key] ?? '') === String(expected ?? '')
}
const taskFieldOptions = (field) => {
  const labels = {
    listType: { search: '搜索', new: '最近更新', ranking: '排行榜', user: '用户作品' },
    rankingMode: { daily_r18: '日榜 R-18', weekly_r18: '周榜 R-18' }
  }
  return (Array.isArray(field?.options) ? field.options : []).map(option => {
    if (option && typeof option === 'object') return option
    return { label: labels[field?.key]?.[option] || String(option), value: option }
  })
}
// 全局 Profile 列表：不按名称前缀过滤、不区分来源，running 优先 + 名称升序，标签只显示名称与状态
const allBrowserProfileOptions = computed(() => {
  return [...browserProfiles.value]
    .sort((left, right) => {
      const leftRunning = left.status === 'running' ? 0 : 1
      const rightRunning = right.status === 'running' ? 0 : 1
      if (leftRunning !== rightRunning) return leftRunning - rightRunning
      return String(left.name || '').localeCompare(String(right.name || ''), 'zh-CN')
    })
    .map(profile => ({
      label: `${profile.name || profile.id} · ${profile.status === 'running' ? '运行中' : '已停止'}`,
      value: String(profile.id ?? profile.name)
    }))
})
const hasRunningEngineProfile = computed(() => browserProfiles.value.some(profile => profile.status === 'running'))
const engineProfileOptions = computed(() => {
  const options = allBrowserProfileOptions.value.map(option => ({ ...option }))
  if (engineConfig.browserProfileId && !options.some(option => option.value === engineConfig.browserProfileId)) {
    options.unshift({
      label: `${engineConfig.browserProfileId}（当前配置，未找到对应会话）`,
      value: engineConfig.browserProfileId
    })
  }
  return options
})
const browserProfileOptions = computed(() => {
  const options = allBrowserProfileOptions.value.map(option => ({ ...option }))
  if (taskForm.browserProfileId && !options.some(option => option.value === taskForm.browserProfileId)) {
    options.unshift({
      label: `${taskForm.browserProfileId}（当前配置，未找到对应会话）`,
      value: taskForm.browserProfileId
    })
  }
  return options
})
const syncBrowserProfile = () => {
  const options = browserProfileOptions.value
  if (options.length === 0) {
    return
  }
  if (!options.some(option => option.value === taskForm.browserProfileId)) {
    taskForm.browserProfileId = options[0].value
  }
}
const operationColumnFixed = computed(() => isMobile.value ? false : 'right')
const paginationLayout = computed(() => isMobile.value ? 'prev, pager, next' : 'total, sizes, prev, pager, next')
const taskProxyOptions = computed(() => {
  const siteCode = String(taskForm.siteCode || '').toLowerCase()
  return proxies.value.filter(proxy => proxy.enabled !== false && ['all', siteCode].includes(String(proxy.siteScope || 'all').toLowerCase()))
})

const readerText = computed(() => {
  if (currentChapter.value) return currentChapter.value.contentText || '暂无正文'
  return currentNovel.value?.contentText || ''
})

// 列表接口只投影 coverUrl，详情接口才带 coverBase64。封面统一三级回落：
// ① 本地 base64 → ② /novels/{id}/cover 字节端点（优先读库内 base64，未回填会就地下载并写回）
// → ③ imageProxyUrl 包一层 → ④ 占位图。
// 采集端封面与正文图片全量下载、不设大小/数量上限，展示与传输链路同样不设限。
const coverFallback = reactive({}) // row.id -> 'proxy' | 'placeholder'
const novelCoverSrc = (row) => {
  if (!row || coverFallback[row.id] === 'placeholder') return ''
  if (row.coverBase64) {
    if (row.coverBase64.startsWith('data:')) return row.coverBase64
    return `data:${row.coverMimeType || 'image/jpeg'};base64,${row.coverBase64}`
  }
  if (!row.coverUrl) return ''
  if (row.id != null && coverFallback[row.id] !== 'proxy') return novelsApi.coverUrl(row.id)
  return imageProxyUrl(row.coverUrl, undefined, undefined, row.siteCode)
}
const markCoverError = (row) => {
  if (row?.id == null) return
  if (!row.coverBase64 && row.coverUrl && coverFallback[row.id] !== 'proxy') {
    coverFallback[row.id] = 'proxy'
  } else {
    coverFallback[row.id] = 'placeholder'
  }
}
const coverSrc = computed(() => novelCoverSrc(currentNovel.value) || null)

// 存量封面批量回填：后端按 cover_base64 IS NULL AND cover_url IS NOT NULL 拉图写库。
const coverBackfill = reactive({ running: false, total: 0, scanned: 0, succeeded: 0, failed: 0 })
let coverBackfillTimer = null
let quotaTimer = null
const onVisibilityChange = () => {
  if (document.visibilityState !== 'visible') return
  fetchSiteAccounts()
  if (activeTab.value === 'tasks' || taskDrawerVisible.value) syncTasksFromServer()
}
const applyCoverBackfillProgress = (progress = {}) => {
  coverBackfill.running = Boolean(progress.running)
  coverBackfill.total = Number(progress.total || 0)
  coverBackfill.scanned = Number(progress.scanned || 0)
  coverBackfill.succeeded = Number(progress.succeeded || 0)
  coverBackfill.failed = Number(progress.failed || 0)
}
const stopCoverBackfillPolling = () => {
  if (coverBackfillTimer) {
    clearInterval(coverBackfillTimer)
    coverBackfillTimer = null
  }
}
const pollCoverBackfill = async () => {
  try {
    const res = await novelsApi.coverBackfillProgress()
    if (!res?.success) return
    applyCoverBackfillProgress(res.data)
    if (!coverBackfill.running) {
      stopCoverBackfillPolling()
      toast.success(`封面回填完成：成功 ${coverBackfill.succeeded} 本，失败 ${coverBackfill.failed} 本`)
      Object.keys(coverFallback).forEach(key => delete coverFallback[key])
      await fetchNovels()
    }
  } catch (e) {
    stopCoverBackfillPolling()
  }
}
const resumeCoverBackfillPolling = async () => {
  try {
    const res = await novelsApi.coverBackfillProgress()
    if (!res?.success || !res.data?.running) return
    applyCoverBackfillProgress(res.data)
    if (!coverBackfillTimer) coverBackfillTimer = setInterval(pollCoverBackfill, 3000)
  } catch (e) {
    // 进度接口不可用时不影响页面其它功能
  }
}
const startCoverBackfill = async () => {
  if (coverBackfill.running) return
  try {
    const res = await novelsApi.backfillCovers({ concurrency: 6 })
    if (!res?.success) {
      toast.error(res?.message || '启动封面回填失败')
      return
    }
    if (res.data?.started === false) {
      toast.success(res.data.reason || '封面回填任务已在运行')
    } else {
      toast.success('封面回填已启动，完成后自动刷新列表')
    }
    applyCoverBackfillProgress(res.data?.progress)
    coverBackfill.running = true
    stopCoverBackfillPolling()
    coverBackfillTimer = setInterval(pollCoverBackfill, 3000)
  } catch (e) {
    toast.error('启动封面回填失败')
  }
}


// 顶栏刷新：任务 / 书库 / 规则 / 站点一起重拉（页签切换不影响，一次拉全）
usePageRefresh(() => fetchAll())

const fetchAll = async () => {
  await Promise.all([
    fetchSites(), fetchTasks(), fetchNovels(), fetchLookups(), fetchProxies(), fetchSiteAccounts(),
    fetchSessions(), fetchRules(), fetchEngineConfig(), fetchAdapters(), fetchDomains(), fetchTypeConfigs(),
    fetchCrawlFilters()
  ])
  // 无任何在线会话时全局配置不默认选中；不自动创建、不自动启停会话
  if (!hasRunningEngineProfile.value) engineConfig.browserProfileId = null
}

const dialogWidth = (desktopWidth) => isMobile.value ? 'calc(100vw - 32px)' : desktopWidth

const fetchSites = async () => {
  loading.sites = true
  try {
    const res = await crawlerApi.listSites()
    if (res.success) sites.value = res.data || []
  } finally {
    loading.sites = false
  }
}

const fetchAdapters = async () => {
  try {
    const res = await crawlerApi.listAdapters()
    if (res.success) adapters.value = res.data || []
  } catch (e) { /* 适配器注册表不可用时仍允许编辑站点其他字段 */ }
}

const fetchDomains = async () => {
  loading.domains = true
  try {
    const res = await crawlerApi.listDomains({ siteCode: domainSiteFilter.value || undefined })
    if (res.success) domains.value = res.data || []
  } finally {
    loading.domains = false
  }
}

const fetchTypeConfigs = async () => {
  loading.typeConfigs = true
  try {
    const res = await crawlerApi.listTypeConfigs()
    if (res.success) {
      typeConfigs.value = (res.data || []).map(item => ({
        ...item,
        _original: {
          failureThreshold: item.failureThreshold,
          cooldownMinutes: item.cooldownMinutes,
          quotaCooldownMinutes: item.quotaCooldownMinutes
        }
      }))
    }
  } finally {
    loading.typeConfigs = false
  }
}

const taskReader = createCrawlerTaskReader(crawlerApi.listTasks)
let taskRequest = 0
let duringFetch = null
let lastPush = 0
let refreshing = false

const mergeTask = (old, incoming) => {
  const update = taskReader.normalize(incoming)
  if (old?.updatedAt && update.updatedAt && old.updatedAt > update.updatedAt) return old
  // worker 进度不再查询浏览器管理器，保留列表接口补充的展示字段。
  return {
    ...old, ...update,
    browserMode: update.browserMode ?? old?.browserMode,
    browserProfileName: update.browserProfileName ?? old?.browserProfileName
  }
}

const loadTaskPage = async () => {
  const seq = ++taskRequest
  const pending = new Map()
  duringFetch = pending
  try {
    const res = await taskReader.list({
      siteCode: taskQuery.siteCode || undefined,
      status: taskQuery.status || undefined,
      page: taskPage.value - 1,
      size: taskPageSize.value
    })
    if (seq !== taskRequest || !res.success) return
    const previous = new Map(tasks.value.map(item => [item.id, item]))
    tasks.value = (res.data?.content || []).map(item => mergeTask(previous.get(item.id), item))
    taskTotal.value = res.data?.totalElements || 0
    // 慢请求返回后重放期间收到的每个任务的最后一次推送。
    duringFetch = null
    pending.forEach(item => applyTaskUpdate(item))
    if (taskDrawerVisible.value) {
      const id = currentLogTask.value?.id
      const row = tasks.value.find(item => item.id === id)
      if (row) currentLogTask.value = mergeTask(currentLogTask.value, row)
      else if (id) {
        const detail = await crawlerApi.getTask(id)
        if (detail.success && detail.data && currentLogTask.value?.id === id) {
          currentLogTask.value = mergeTask(currentLogTask.value, detail.data)
        }
      }
    }
  } finally {
    if (seq === taskRequest) duringFetch = null
  }
}

const fetchTasks = async () => {
  loading.tasks = true
  try {
    await loadTaskPage()
  } finally {
    loading.tasks = false
  }
}

const fetchNovels = async () => {
  loading.novels = true
  try {
    const { sort: novelSort, ...filters } = novelQuery
    // 旧版「浏览位置」快照可能残留已下线的分类筛选，恢复后不应再发给后端
    delete filters.category
    const sortParams = novelSortParams[novelSort] || {}
    const res = await novelsApi.list({
      ...Object.fromEntries(Object.entries(filters).filter(([, value]) => value)),
      ...sortParams,
      page: novelPage.value - 1,
      size: novelPageSize.value
    })
    if (res.success) {
      novels.value = res.data?.content || []
      novelTotal.value = res.data?.totalElements || 0
    }
  } finally {
    loading.novels = false
  }
}

const fetchLookups = async () => {
  const [tagRes, authorRes] = await Promise.all([
    novelsApi.tags(),
    novelsApi.authors()
  ])
  if (tagRes.success) tags.value = tagRes.data || []
  if (authorRes.success) authors.value = authorRes.data || []
}

const fetchProxies = async () => {
  const res = await crawlerApi.listProxies()
  if (res.success) proxies.value = res.data || []
}

// 采集黑白名单：全局共用一份（后端 file_filter_list，scope=CRAWL），所有采集任务自动生效。
const fetchCrawlFilters = async () => {
  const res = await crawlerApi.listFilters()
  if (res.success) crawlFilters.value = res.data || []
}

const fetchSessions = async () => {
  const profiles = await crawlerApi.listBrowserProfiles()
  if (profiles.success) {
    browserProfiles.value = profiles.data || []
    sessions.value = profiles.data || []
    return
  }
  const res = await crawlerApi.listSessions()
  if (res.success) sessions.value = res.data || []
}

const fetchEngineConfig = async () => {
  try {
    const res = await readerEngineApi.getConfig()
    if (res.success && res.data) {
      engineConfig.browserProfileId = res.data.browserProfileId ?? null
    }
  } catch (e) { /* ignore */ }
}

const saveEngineConfig = async () => {
  const browserProfileId = engineConfig.browserProfileId || null
  try {
    const res = await readerEngineApi.saveConfig({ browserProfileId })
    if (res.success) toast.success('已保存，约 60 秒内生效')
    else toast.error(res.message || '保存失败')
  } catch (e) {
    toast.error(e?.message || '保存失败')
  }
}


const toggleFavorite = async (row) => {
  if (!row) return
  submitting.favorite = row.id
  try {
    const res = row.favorite
      ? await novelsApi.unfavorite(row.id)
      : await novelsApi.favorite(row.id)
    if (res.success) {
      applyFavoriteState(row.id, res.data || { favorite: !row.favorite, favoritedAt: null })
      toast.success((res.data || row).favorite ? '已收藏' : '已取消收藏')
      if (novelQuery.favorite && !(res.data || {}).favorite) {
        novels.value = novels.value.filter(item => item.id !== row.id)
        novelTotal.value = Math.max(0, novelTotal.value - 1)
      }
    } else {
      toast.error(res.message || '更新收藏失败')
    }
  } finally {
    submitting.favorite = null
  }
}

const applyFavoriteState = (articleId, state) => {
  const favorite = Boolean(state.favorite)
  const favoritedAt = state.favoritedAt || null
  novels.value = novels.value.map(item => item.id === articleId ? { ...item, favorite, favoritedAt } : item)
  selectedNovels.value = selectedNovels.value.map(item => item.id === articleId ? { ...item, favorite, favoritedAt } : item)
  if (currentNovel.value?.id === articleId) {
    currentNovel.value = { ...currentNovel.value, favorite, favoritedAt }
  }
}

// 追更：与阅读页共用同一份 /follow/subscriptions 缓存，详情抽屉里直接切换
const {
  isFollowed: isNovelFollowed,
  isPending: followPending,
  toggle: toggleFollowState,
  ensureLoaded: ensureFollowLoaded
} = useFollow()

const toggleNovelFollow = async (row) => {
  if (!row?.id) return
  await toggleFollowState(row.id)
}



const fetchRules = async () => {
  loading.rules = true
  try {
    const res = await crawlerApi.listRules(ruleType.value)
    if (res.success) rules.value = res.data || []
  } finally {
    loading.rules = false
  }
}

const searchNovels = async () => {
  novelPage.value = 1
  selectedNovels.value = []
  // 搜索结果始终从第一条开始看：手机上筛选区很长，用户往往在页面下半部点搜索，
  // 不回顶的话新结果出来时视野还停在上一屏的页尾
  scrollAppToTop()
  await fetchNovels()
}

const onNovelSiteChange = async () => {
  // SIS001 版块筛选只在 sis001 站点下有效，切走时清空避免隐藏条件残留。
  if (novelQuery.siteCode !== 'sis001') novelQuery.forumId = ''
  await searchNovels()
}

const onNovelContentTypeChange = async () => {
  await searchNovels()
}

const defaultTaskOptions = (siteCode) => {
  if (siteCode === 'sis001') {
    return {
      siteCode: 'sis001',
      browserProfileId: siteProfileId('sis001'),
      fetchAllPages: true,
      skipUnchangedByListUpdatedAt: true,
      skipCrossSiteDuplicate: true,
      filters: { forumIds: ['322', '383', '334'], includeSticky: false }
    }
  }
  if (siteCode === 'pixiv') {
    return {
      siteCode: 'pixiv',
      browserProfileId: siteProfileId('pixiv'),
      fetchAllPages: false,
      skipUnchangedByListUpdatedAt: true,
      skipCrossSiteDuplicate: true,
      filters: { listType: 'new', word: '', rankingMode: 'daily_r18', userId: '' }
    }
  }
  // UAA 单一任务：不再需要「抓取会员章节」开关，采集范围由账户池决定（需求 3.1）
  return {
    siteCode: 'uaa',
    browserProfileId: siteProfileId('uaa'),
    fetchAllPages: false,
    skipUnchangedByListUpdatedAt: true,
    skipCrossSiteDuplicate: true,
    filters: {}
  }
}

const resetTaskForm = (siteCode = 'uaa') => {
  const defaults = defaultTaskOptions(siteCode)
  Object.assign(taskForm, {
    siteCode: defaults.siteCode,
    siteOption: defaults.siteCode,
    contentKind: 'novel',
    taskType: 'CRAWL_LIST',
    startUrl: '',
    maxPages: 1,
    fetchAllPages: defaults.fetchAllPages,
    skipUnchangedByListUpdatedAt: defaults.skipUnchangedByListUpdatedAt,
    browserProfileId: defaults.browserProfileId,
    proxyMode: 'SITE_DEFAULT',
    proxyId: null,
    cdpRecoveryEnabled: true,
    cdpRecoveryMaxAttempts: 1,
    cdpRecoveryRestartWaitSeconds: 3,
    cdpRecoveryBackoffSeconds: 5,
    detailCommentPageLimit: SIS_LIMIT_AUTO,
    minChapterWords: '',
    filters: defaults.filters,
    cronExpression: '',
    scheduleEnabled: false
  })
}

// 采集任务统一从「采集任务」页的「新建任务」进入，站点下拉里选 UAA·小说 / UAA·漫画
const toolMode = ref('')
const startComicTask = comicId => {
  toolMode.value = ''
  openCreateTask()
  onTaskSiteChange('uaa:comic')
  taskForm.taskType = 'CRAWL_DETAIL'
  taskForm.startUrl = 'https://www.uaa.com/comic/' + comicId
}
const refreshToolData = () => {
  if (toolMode.value === 'order') return fetchRules()
  if (toolMode.value === 'structure') detailDrawerVisible.value = false
  selectedNovels.value = []
  return fetchNovels()
}

const openCreateTask = () => {
  editingTaskId.value = null
  resetTaskForm()
  syncBrowserProfile()
  taskDialogVisible.value = true
}

const onTaskSiteChange = (option = taskForm.siteOption) => {
  const comic = option === 'uaa:comic'
  const siteCode = comic ? 'uaa' : option
  taskForm.contentKind = comic ? 'comic' : 'novel'
  taskForm.siteOption = option
  taskForm.cronExpression = ''
  taskForm.scheduleEnabled = false
  taskForm.proxyMode = 'SITE_DEFAULT'
  taskForm.proxyId = null
  const defaults = defaultTaskOptions(siteCode)
  taskForm.siteCode = defaults.siteCode
  if (comic) {
    // 与小说同一套：默认按页数上限翻列表，需要抓单本时切到「详情采集」再填作品地址
    taskForm.maxPages = 1
  }
  taskForm.browserProfileId = defaults.browserProfileId
  taskForm.fetchAllPages = defaults.fetchAllPages
  taskForm.skipUnchangedByListUpdatedAt = defaults.skipUnchangedByListUpdatedAt
  taskForm.detailCommentPageLimit = SIS_LIMIT_AUTO
  taskForm.filters = defaults.filters
  syncBrowserProfile()
}

const parseTaskRequest = (row) => {
  try {
    return row.requestJson ? JSON.parse(row.requestJson) : {}
  } catch {
    return {}
  }
}

const onProxyModeChange = () => {
  if (taskForm.proxyMode !== 'SELECTED') {
    taskForm.proxyId = null
  }
}

const canEditTask = (row) => row?.status !== 'RUNNING' && !(row?.status === 'PENDING' && row?.queueToken)

const openEditTask = (row) => {
  editingTaskId.value = row.id
  const request = parseTaskRequest(row)
  const scope = request.scope || {}
  const options = request.options || {}
  const siteCode = row.siteCode || request.site || 'uaa'
  const defaults = defaultTaskOptions(siteCode)
  const filters = { ...defaults.filters, ...(scope.filters || {}) }
  const maxPages = Number(scope.maxPages ?? 1)
  const comicTask = row.contentType === 'comic' || request.contentType === 'comic'
  Object.assign(taskForm, {
    siteCode: defaults.siteCode,
    siteOption: comicTask ? 'uaa:comic' : defaults.siteCode,
    contentKind: comicTask ? 'comic' : 'novel',
    taskType: row.taskType || String(request.taskType || 'CRAWL_LIST').toUpperCase(),
    startUrl: scope.startUrl || '',
    maxPages: maxPages > 0 ? maxPages : 1,
    fetchAllPages: options.fetchAllListPages === true || maxPages === 0,
    skipUnchangedByListUpdatedAt: options.skipUnchangedByListUpdatedAt !== false,
    skipCrossSiteDuplicate: options.skipCrossSiteDuplicate !== false,
    browserProfileId: row.sessionProfileId || options.browserProfileId || options.sessionProfileId || defaults.browserProfileId,
    proxyMode: row.proxyMode || options.proxyMode || 'SITE_DEFAULT',
    proxyId: row.proxyId || options.proxyId || null,
    cdpRecoveryEnabled: options.cdpRecoveryEnabled !== false,
    cdpRecoveryMaxAttempts: Number(options.cdpRecoveryMaxAttempts ?? 1),
    cdpRecoveryRestartWaitSeconds: Number(options.cdpRecoveryRestartWaitSeconds ?? 3),
    cdpRecoveryBackoffSeconds: Number(options.cdpRecoveryBackoffSeconds ?? 5),
    // 后端建任务时会把站点参数快照进 options，这里回填的就是「本次实际生效」的阈值
    detailCommentPageLimit: options.detailCommentPageLimit === undefined
      || options.detailCommentPageLimit === null ? SIS_LIMIT_AUTO : String(options.detailCommentPageLimit),
    minChapterWords: options.minChapterWords ?? '',
    filters,
    cronExpression: row.cronExpression || '',
    scheduleEnabled: row.scheduleEnabled === true
  })
  taskDialogVisible.value = true
}

const buildTaskPayload = () => {
  const cleanFilters = Object.fromEntries(Object.entries(taskForm.filters || {}).filter(([, value]) => {
    if (Array.isArray(value)) return value.length > 0
    return value !== '' && value !== null && value !== undefined
  }))
  if (taskForm.siteCode === 'uaa') {
    for (const key of Object.keys(cleanFilters)) {
      delete cleanFilters[key]
    }
  }
  const fetchAllListPages = supportsListRange.value && taskForm.fetchAllPages
  const skipUnchangedByListUpdatedAt = supportsListRange.value && taskForm.skipUnchangedByListUpdatedAt
  // SIS001 纯评论页阈值：只有用户显式填了才下发，留空表示沿用站点参数 / worker 默认
  const rawLimit = taskForm.detailCommentPageLimit
  const parsedLimit = rawLimit === SIS_LIMIT_AUTO || rawLimit === '' || rawLimit === null || rawLimit === undefined
    ? null
    : Number(rawLimit)
  const detailCommentPageLimit = isSisTask.value && parsedLimit !== null && Number.isFinite(parsedLimit)
    ? Math.max(0, Math.trunc(parsedLimit))
    : undefined
  const rawMinWords = String(taskForm.minChapterWords ?? '').trim()
  const minChapterWords = isComicTask.value || !rawMinWords ? undefined : Math.max(0, Math.trunc(Number(rawMinWords)))
  return {
    siteCode: taskForm.siteCode,
    contentType: isComicTask.value ? 'comic' : 'novel',
    taskType: taskForm.taskType,
    startUrl: taskForm.startUrl || undefined,
    // 统一口径：0 = 全部列表页（漫画即翻到最后一页），>0 = 列表页上限；作品的话数不设上限
    maxPages: fetchAllListPages ? 0 : taskForm.maxPages,
    filters: cleanFilters,
    sessionProfileId: taskForm.browserProfileId,
    proxyMode: taskForm.proxyMode,
    proxyId: taskForm.proxyMode === 'SELECTED' ? taskForm.proxyId : undefined,
    options: {
      sessionProfileId: taskForm.browserProfileId,
      browserProfileId: taskForm.browserProfileId,
      retryMax: 5,
      saveImages: true,
      fetchAllListPages,
      skipUnchangedByListUpdatedAt,
      skipCrossSiteDuplicate: taskForm.skipCrossSiteDuplicate !== false,
      // 作品黑/白名单统一在「设置 → 采集黑白名单」维护，任务不再下发 skipSourceIds
      // 需求 3.1：不再下发 uaaMemberChapters——采集范围由账户池里的免费/会员账户决定
      cdpRecoveryEnabled: taskForm.cdpRecoveryEnabled,
      cdpRecoveryMaxAttempts: taskForm.cdpRecoveryMaxAttempts,
      cdpRecoveryRestartWaitSeconds: taskForm.cdpRecoveryRestartWaitSeconds,
      cdpRecoveryBackoffSeconds: taskForm.cdpRecoveryBackoffSeconds,
      ...(detailCommentPageLimit === undefined ? {} : { detailCommentPageLimit }),
      ...(minChapterWords === undefined ? {} : { minChapterWords })
    },
    cronExpression: taskForm.scheduleEnabled ? taskForm.cronExpression.trim() : undefined,
    scheduleEnabled: taskForm.scheduleEnabled || undefined
  }
}

const submitTask = async () => {
  await taskFormRef.value?.validate()
  submitting.task = true
  try {
    if (taskForm.proxyMode === 'SELECTED' && !taskForm.proxyId) {
      toast.warning('请选择任务代理')
      return
    }
    if (taskForm.scheduleEnabled && !taskForm.cronExpression?.trim()) {
      toast.warning('请输入 Cron 表达式')
      return
    }
    if (isComicDetail.value && !String(taskForm.startUrl || '').trim()) {
      toast.warning('漫画详情采集请先填写作品链接或 comicId；按列表翻页采集请把任务类型改为「列表采集」')
      return
    }
    const payload = buildTaskPayload()
    const res = editingTaskId.value
      ? await crawlerApi.updateTask(editingTaskId.value, payload)
      : await crawlerApi.createTask(payload)
    if (res.success) {
      toast.success(editingTaskId.value ? '任务已保存' : '任务已创建')
      taskDialogVisible.value = false
      editingTaskId.value = null
      await fetchTasks()
    } else {
      toast.error(res.message || (editingTaskId.value ? '保存失败' : '创建失败'))
    }
  } finally {
    submitting.task = false
  }
}

const retryTask = async (row) => {
  submitting.retry = true
  try {
    const res = await crawlerApi.retryTask(row.id)
    if (res.success) {
      toast.success('已从失败点重试')
      currentLogTask.value = taskReader.normalize(res.data || row)
      await fetchTasks()
    } else {
      toast.error(res.message || '重试失败')
    }
  } finally {
    submitting.retry = false
  }
}

const canSkipVerification = (row) => row?.status === 'RUNNING' && row?.phase === 'verification_required'

const taskActionItems = (row) => [
  { label: '立即执行', command: 'run', disabled: row?.status === 'RUNNING' || !!submitting.runBatch },
  { label: '暂停任务', command: 'pause', disabled: !['RUNNING', 'PENDING'].includes(row?.status) },
  { label: '恢复任务', command: 'resume', disabled: row?.status !== 'PAUSED' },
  { label: '编辑任务', command: 'edit', disabled: !canEditTask(row) },
  { label: '重试任务', command: 'retry', disabled: row?.status !== 'FAILED' || submitting.retry },
  { label: '跳过验证', command: 'skip', disabled: !canSkipVerification(row), divided: true },
  { label: '取消任务', command: 'cancel', disabled: ['SUCCESS', 'FAILED', 'CANCELLED'].includes(row?.status), divided: true },
  { label: '删除任务', command: 'delete', divided: true }
]

const handleTaskCommand = (row, command) => {
  if (!row) return
  if (command === 'run') runTask(row)
  else if (command === 'pause') pauseTask(row)
  else if (command === 'resume') resumeTask(row)
  else if (command === 'edit') openEditTask(row)
  else if (command === 'retry') retryTask(row)
  else if (command === 'skip') skipVerification(row)
  else if (command === 'cancel') cancelTask(row)
  else if (command === 'delete') deleteTask(row)
}

const pauseTask = async (row) => {
  const res = await crawlerApi.pauseTask(row.id, { reason: 'MANUAL', message: '前端手动暂停' })
  if (res.success) {
    toast.success(`任务 #${row.id} 已暂停`)
    await fetchTasks()
  } else {
    toast.error(res.message || '暂停任务失败')
  }
}

const resumeTask = async (row) => {
  const res = await crawlerApi.resumeTask(row.id)
  if (res.success) {
    toast.success(`任务 #${row.id} 已恢复`)
    await fetchTasks()
  } else {
    toast.error(res.message || '恢复任务失败')
  }
}

// 立即执行：定时任务不必等到下一个触发点，后端会重置进度后重新投递
const runTask = async (row) => {
  submitting.runBatch = true
  try {
    const res = await crawlerApi.runTask(row.id)
    if (res.success) {
      toast.success(`任务 #${row.id} 已开始执行`)
      await fetchTasks()
    } else {
      toast.error(res.message || '启动任务失败')
    }
  } finally {
    submitting.runBatch = false
  }
}

const runSelectedTasks = async () => {
  const targets = selectedTasks.value.filter(row => row.status !== 'RUNNING')
  if (targets.length === 0) {
    toast.warning('选中的任务都在运行中')
    return
  }
  await confirmDialog(`确定立即执行选中的 ${targets.length} 个任务吗？`, '提示', { type: 'warning' })
  submitting.runBatch = true
  let ok = 0
  let failed = 0
  try {
    for (const row of targets) {
      const res = await crawlerApi.runTask(row.id)
      if (res.success) ok++
      else failed++
    }
    toast.success(`已启动 ${ok} 个任务${failed ? `，${failed} 个失败` : ''}`)
    selectedTasks.value = []
    await fetchTasks()
  } finally {
    submitting.runBatch = false
  }
}

const deleteSelectedTasks = async () => {
  const targets = [...selectedTasks.value]
  if (targets.length === 0) return
  await confirmDialog(`确定删除选中的 ${targets.length} 个任务吗？运行中的任务会先被取消。`, '提示', { type: 'warning' })
  submitting.deleteTasks = true
  let ok = 0
  let failed = 0
  try {
    for (const row of targets) {
      if (row.status === 'RUNNING') {
        await crawlerApi.cancelTask(row.id)
      }
      const res = await crawlerApi.deleteTask(row.id)
      if (res.success) ok++
      else failed++
    }
    toast.success(`已删除 ${ok} 个任务${failed ? `，${failed} 个失败` : ''}`)
    selectedTasks.value = []
    await fetchTasks()
  } finally {
    submitting.deleteTasks = false
  }
}

const skipVerification = async (row) => {
  await confirmDialog(`确定跳过任务 #${row.id} 当前验证等待吗？`, '提示', { type: 'warning' })
  submitting.skipVerification = row.id
  try {
    const res = await crawlerApi.skipVerification(row.id)
    if (res.success) {
      toast.success('已请求跳过验证')
      currentLogTask.value = taskReader.normalize(res.data || row)
      await fetchTasks()
    } else {
      toast.error(res.message || '跳过验证失败')
    }
  } finally {
    submitting.skipVerification = null
  }
}

const cancelTask = async (row) => {
  await confirmDialog(`确定取消任务 #${row.id} 吗？`, '提示', { type: 'warning' })
  const res = await crawlerApi.cancelTask(row.id)
  if (res.success) {
    toast.success('已取消')
    if (res.data) applyTaskUpdate(res.data)
    await fetchTasks()
  } else {
    toast.error(res.message || '取消失败')
  }
}

const deleteTask = async (row) => {
  await confirmDialog(`确定删除任务 #${row.id} 吗？删除后不可恢复。`, '提示', { type: 'warning' })
  const res = await crawlerApi.deleteTask(row.id)
  if (res.success) {
    toast.success('已删除')
    if (currentLogTask.value?.id === row.id) closeTaskDrawer()
    await fetchTasks()
  } else {
    toast.error(res.message || '删除失败')
  }
}

const deleteNovel = async (row) => {
  await confirmDialog(`确定删除小说「${row.title}」吗？删除后不可恢复。`, '提示', { type: 'warning' })
  const res = await novelsApi.deleteNovel(row.id)
  if (res.success) {
    toast.success('已删除')
    await fetchNovels()
  } else {
    toast.error(res.message || '删除失败')
  }
}

const deleteSelectedNovels = async () => {
  if (selectedNovels.value.length === 0) return
  await confirmDialog(`确定删除选中的 ${selectedNovels.value.length} 本小说吗？删除后不可恢复。`, '提示', { type: 'warning' })
  submitting.deleteNovels = true
  try {
    const res = await novelsApi.batchDelete(selectedNovels.value.map(item => item.id))
    if (res.success) {
      toast.success('已批量删除')
      selectedNovels.value = []
      await fetchNovels()
      await fetchLookups()
    } else {
      toast.error(res.message || '批量删除失败')
    }
  } finally {
    submitting.deleteNovels = false
  }
}

const withLogKey = (log) => ({
  ...log,
  __key: `${log?.time || ''}|${log?.level || ''}|${log?.phase || ''}|${log?.message || ''}`
})

const mergeTaskLogs = (fetchedLogs) => {
  const fetched = (fetchedLogs || []).map(withLogKey)
  const fetchedKeys = new Set(fetched.map((item) => item.__key))
  const live = taskLogs.value.filter((item) => !fetchedKeys.has(item.__key))
  taskLogs.value = [...fetched, ...live].slice(-500)
}

const openTaskDrawer = async (row, filter = 'all') => {
  if (!row) return
  currentLogTask.value = { ...row }
  taskDrawerInitialFilter.value = filter === 'failed' ? 'failed' : 'all'
  taskDrawerVisible.value = true
  taskLogs.value = []
  loading.logs = true
  subscribeTaskLogs(row.id)
  try {
    const res = await crawlerApi.getTaskLogs(row.id)
    if (currentLogTask.value?.id !== row.id) return
    if (res.success) {
      mergeTaskLogs(res.data)
    } else {
      toast.error(res.message || '获取日志失败')
    }
  } catch (error) {
    if (currentLogTask.value?.id === row.id) toast.error('获取日志失败')
  } finally {
    if (currentLogTask.value?.id === row.id) loading.logs = false
  }
}

const closeTaskDrawer = () => {
  taskDrawerVisible.value = false
  unsubscribeTaskLogs()
}

const appendTaskLog = (entry) => {
  if (!entry) return
  const normalized = withLogKey(entry)
  if (taskLogs.value.some((item) => item.__key === normalized.__key)) return
  taskLogs.value.push(normalized)
  if (taskLogs.value.length > 500) {
    taskLogs.value.splice(0, taskLogs.value.length - 500)
  }
}

const unsubscribeTaskLogs = () => {
  if (logSubscription) {
    try {
      logSubscription.unsubscribe()
    } catch (error) {
      // 连接已断开时取消订阅可能失败，忽略即可。
    }
    logSubscription = null
    logSubscriptionTaskId = null
  }
}

const subscribeTaskLogs = (taskId) => {
  if (!crawlerStomp?.connected || !taskId) return
  if (logSubscription && logSubscriptionTaskId === taskId) return
  unsubscribeTaskLogs()
  logSubscriptionTaskId = taskId
  logSubscription = crawlerStomp.subscribe(`/topic/crawler-logs/${taskId}`, (message) => {
    if (currentLogTask.value?.id !== taskId) return
    try {
      appendTaskLog(JSON.parse(message.body))
    } catch (error) {
      console.warn('解析爬虫任务日志失败', error)
    }
  })
}

const refreshDrawerLogs = async () => {
  if (!currentLogTask.value) return
  const taskId = currentLogTask.value.id
  try {
    const res = await crawlerApi.getTaskLogs(taskId)
    if (res.success && currentLogTask.value?.id === taskId) {
      mergeTaskLogs(res.data)
    }
  } catch (error) {
    // WebSocket 断开时轮询失败不打断页面，下一次继续尝试。
  }
}

const syncTasksFromServer = async () => {
  if (refreshing) return
  refreshing = true
  try {
    await Promise.all([loadTaskPage(), taskDrawerVisible.value && refreshDrawerLogs()])
  } catch {
    // 暂时断网时保留现有数据。
  } finally {
    refreshing = false
  }
}

watch(activeTab, tab => {
  if (tab === 'tasks') syncTasksFromServer()
})

const matchesTaskQuery = (task) => {
  if (taskQuery.siteCode && task.siteCode !== taskQuery.siteCode) return false
  if (taskQuery.status && task.status !== taskQuery.status) return false
  return true
}

const applyTaskUpdate = (incoming) => {
  const task = taskReader.normalize(incoming)
  if (!task?.id) return
  const index = tasks.value.findIndex((item) => item.id === task.id)
  const existing = tasks.value[index]
  if (existing?.updatedAt && task.updatedAt && existing.updatedAt > task.updatedAt) return
  duringFetch?.set(task.id, task)
  if (index >= 0) {
    if (!matchesTaskQuery(task)) {
      tasks.value.splice(index, 1)
      taskTotal.value = Math.max(0, taskTotal.value - 1)
    } else {
      tasks.value[index] = mergeTask(existing, task)
    }
  } else if (matchesTaskQuery(task) && taskPage.value === 1) {
    tasks.value = [task, ...tasks.value].slice(0, taskPageSize.value)
    taskTotal.value += 1
  }
  if (currentLogTask.value?.id === task.id) {
    currentLogTask.value = mergeTask(currentLogTask.value, task)
  }
}

const stopFallbackPolling = () => {
  if (fallbackPollTimer) {
    clearInterval(fallbackPollTimer)
    fallbackPollTimer = null
  }
}

const accountSchedules = ref({})
const scheduleFor = task => task?.status === 'RUNNING' ? accountSchedules.value[task.id] : null
let schedulesLoading = false
const refreshAccountSchedules = async () => {
  if (schedulesLoading) return
  const rows = activeTab.value === 'tasks' ? [...tasks.value] : []
  if (taskDrawerVisible.value) rows.push(currentLogTask.value)
  const ids = [...new Set(rows.filter(t => t?.status === 'RUNNING' && t.siteCode === 'uaa').map(t => t.id))]
  if (!ids.length) {
    accountSchedules.value = {}
    return
  }
  schedulesLoading = true
  try {
    const res = await crawlerApi.accountSchedules(ids)
    accountSchedules.value = res.success ? res.data || {} : {}
  } catch {
    accountSchedules.value = {}
  } finally {
    schedulesLoading = false
  }
}

const startFallbackPolling = () => {
  if (fallbackPollTimer) return
  fallbackPollTimer = setInterval(() => {
    if (document.hidden || loading.tasks || (activeTab.value !== 'tasks' && !taskDrawerVisible.value)) return
    // 已建立 STOMP 连接也可能漏消息；连接安静时补一次快照。
    refreshAccountSchedules()
    if (wsConnected.value && Date.now() - lastPush < 10000) return
    lastPush = Date.now()
    syncTasksFromServer()
  }, 1000)
}

const handleWsDisconnected = () => {
  if (!crawlerStomp?.active) return
  wsConnected.value = false
  unsubscribeTaskLogs()
  startFallbackPolling()
}

const connectCrawlerStomp = () => {
  if (crawlerStomp?.active) return
  const token = localStorage.getItem('token') || sessionStorage.getItem('token')
  crawlerStomp = new Client({
    brokerURL: getWsBaseUrl(),
    connectHeaders: {
      Authorization: token ? `Bearer ${token}` : ''
    },
    connectionTimeout: 8000,
    reconnectDelay: 3000,
    heartbeatIncoming: 4000,
    heartbeatOutgoing: 4000,
    onConnect: () => {
      wsConnected.value = true
      lastPush = Date.now()
      if (overviewSubscription) {
        try {
          overviewSubscription.unsubscribe()
        } catch (error) {
          // 忽略旧订阅取消失败。
        }
      }
      overviewSubscription = crawlerStomp.subscribe('/topic/crawler-overview', (message) => {
        try {
          const update = JSON.parse(message.body)
          if (!taskDrawerVisible.value || update.id === currentLogTask.value?.id) lastPush = Date.now()
          applyTaskUpdate(update)
        } catch (error) {
          console.warn('解析爬虫任务进度失败', error)
        }
      })
      // 额度实时推送（F6.2）：每采集完一章后端推到 /topic/quota/{siteCode}，页面无需刷新
      if (quotaSubscription) {
        try {
          quotaSubscription.unsubscribe()
        } catch (error) {
          // 忽略旧订阅取消失败
        }
      }
      quotaSubscription = crawlerStomp.subscribe('/topic/quota/uaa', () => {
        fetchSiteAccounts()
      })
      if (currentLogTask.value && taskDrawerVisible.value) {
        subscribeTaskLogs(currentLogTask.value.id)
      }
      syncTasksFromServer()
    },
    onDisconnect: handleWsDisconnected,
    onWebSocketClose: handleWsDisconnected,
    onStompError: (frame) => {
      console.warn('爬虫任务 WebSocket 错误', frame.headers?.message || frame)
      handleWsDisconnected()
    }
  })
  startFallbackPolling()
  crawlerStomp.activate()
}

const disconnectCrawlerStomp = () => {
  stopFallbackPolling()
  unsubscribeTaskLogs()
  if (overviewSubscription) {
    try {
      overviewSubscription.unsubscribe()
    } catch (error) {
      // 忽略。
    }
    overviewSubscription = null
  }
  if (quotaSubscription) {
    try {
      quotaSubscription.unsubscribe()
    } catch (error) {
      // 忽略
    }
    quotaSubscription = null
  }
  if (crawlerStomp) {
    crawlerStomp.deactivate()
    crawlerStomp = null
  }
  wsConnected.value = false
}

/**
 * 点标签筛同类（需求 #8）：把标签写进筛选条件、切回书库页、回到第一页并重新查询。
 * 详情抽屉如果开着先关掉，否则用户会「筛了却看不到结果」。
 */
const filterByTag = (tag) => {
  const value = String(tag || '').trim()
  if (!value) return
  novelQuery.tag = value
  novelPage.value = 1
  if (detailDrawerVisible.value) detailDrawerVisible.value = false
  searchNovels()
}

const openNovelDetail = async (row) => {
  loading.chapterContent = true
  try {
    const res = await novelsApi.detail(row.id)
    if (res.success) {
      currentNovel.value = res.data
      currentChapter.value = null
      chapters.value = []
      detailDrawerVisible.value = true
      // 追更状态按需拉取，拿不到时降级为「追更」，不阻塞详情展示
      ensureFollowLoaded()
      await fetchChapters(row.id)
    } else {
      toast.error(res.message || '获取详情失败')
    }
  } finally {
    loading.chapterContent = false
  }
}

const fetchChapters = async (novelId) => {
  loading.chapters = true
  try {
    const res = await novelsApi.chapters(novelId)
    if (novelId !== currentNovel.value?.id) return
    if (res.success) {
      chapters.value = res.data || []
    } else {
      chapters.value = []
      toast.error(res.message || '获取章节失败')
    }
  } finally {
    if (novelId === currentNovel.value?.id) loading.chapters = false
  }
}

const openChapter = async (chapter) => {
  if (!currentNovel.value) return
  loading.chapterContent = true
  try {
    const res = await novelsApi.chapter(currentNovel.value.id, chapter.id, {
      applyContentRules: readerOptions.applyContentRules
    })
    if (res.success) {
      currentChapter.value = res.data
    } else {
      toast.error(res.message || '获取章节正文失败')
    }
  } finally {
    loading.chapterContent = false
  }
}

const showWholeNovel = async () => {
  if (!currentNovel.value) return
  currentChapter.value = null
  loading.chapterContent = true
  try {
    const res = await novelsApi.detail(currentNovel.value.id, true)
    if (res.success) {
      currentNovel.value = res.data
    } else {
      toast.error(res.message || '加载整本正文失败')
    }
  } finally {
    loading.chapterContent = false
  }
}

const recrawlNovel = async (row) => {
  submitting.recrawl = row.id
  try {
    const res = await novelsApi.recrawlNovel(row.id, recrawlRecoveryPayload())
    if (res.success) {
      toast.success(`已创建重爬任务 #${res.data?.id}`)
      await fetchTasks()
    } else {
      toast.error(res.message || '创建重爬任务失败')
    }
  } finally {
    submitting.recrawl = null
  }
}

const recrawlChapter = async (chapter) => {
  if (!currentNovel.value || !chapter) return
  submitting.recrawlChapter = chapter.id
  try {
    const res = await novelsApi.recrawlChapter(currentNovel.value.id, chapter.id, recrawlRecoveryPayload())
    if (res.success) {
      toast.success(`已创建章节重爬任务 #${res.data?.id}`)
      await fetchTasks()
    } else {
      toast.error(res.message || '创建章节重爬任务失败')
    }
  } finally {
    submitting.recrawlChapter = null
  }
}

const openExportDialog = () => {
  exportForm.format = 'MARKDOWN'
  exportForm.applyContentRules = false
  exportDialogVisible.value = true
}

const reloadCurrentChapter = async () => {
  if (currentChapter.value) {
    await openChapter(currentChapter.value)
  }
}

const recrawlRecoveryPayload = () => ({
  cdpRecoveryEnabled: true,
  cdpRecoveryMaxAttempts: 1,
  cdpRecoveryRestartWaitSeconds: 3,
  cdpRecoveryBackoffSeconds: 5
})

const isNovelSelected = (row) => selectedNovels.value.some(item => item.id === row.id)

const toggleNovelSelection = (row, checked) => {
  if (checked && !isNovelSelected(row)) {
    selectedNovels.value = [...selectedNovels.value, row]
    return
  }
  if (!checked) {
    selectedNovels.value = selectedNovels.value.filter(item => item.id !== row.id)
  }
}

const allPageNovelsSelected = computed(
  () => novels.value.length > 0 && novels.value.every(item => isNovelSelected(item))
)

const toggleAllPageNovels = (checked) => {
  const pageIds = new Set(novels.value.map(item => item.id))
  const outsidePage = selectedNovels.value.filter(item => !pageIds.has(item.id))
  selectedNovels.value = checked ? [...outsidePage, ...novels.value] : outsidePage
}

// 桌面端滚动容器是 `.cloud-view`，浏览器端（FSS）是页面 `main`。
const getCrawlerScrollContainer = () => document.querySelector('.cloud-view') || document.querySelector('main')

// 从阅读页返回小说采集时恢复页签、分页、筛选和滚动位置（只消费一次，24 小时内有效）。
const readCrawlerReturnState = () => {
  try {
    const raw = sessionStorage.getItem(NOVEL_RETURN_STATE_KEY)
    sessionStorage.removeItem(NOVEL_RETURN_STATE_KEY)
    if (!raw) return null
    const saved = JSON.parse(raw)
    if (!saved || Date.now() - Number(saved.savedAt || 0) > NOVEL_RETURN_STATE_TTL) return null
    return saved
  } catch {
    return null
  }
}

// 进入阅读页前记录当前页签和浏览位置，返回时按快照恢复。
const rememberCrawlerPosition = () => {
  const scroller = getCrawlerScrollContainer()
  try {
    sessionStorage.setItem(NOVEL_RETURN_STATE_KEY, JSON.stringify({
      tab: activeTab.value,
      scrollTop: scroller ? scroller.scrollTop : 0,
      library: {
        page: novelPage.value,
        pageSize: novelPageSize.value,
        query: { ...novelQuery }
      },
      // 记录来源路由与当时打开的详情抽屉，返回时重建「列表 → 详情」这一级
      forRoute: route.name,
      detailArticleId: detailDrawerVisible.value ? (currentNovel.value?.id ?? null) : null,
      savedAt: Date.now()
    }))
  } catch {
    // sessionStorage 不可用时只失去位置记忆，不影响正常跳转
  }
}

const restoreCrawlerState = (saved) => {
  const tab = isVisibleTab(saved?.tab) ? saved.tab : defaultTab()
  activeTab.value = tab
  const library = saved?.library
  if (library && typeof library === 'object') {
    novelPage.value = Number(library.page) || 1
    novelPageSize.value = Number(library.pageSize) || novelPageSize.value
    if (library.query && typeof library.query === 'object') {
      // 兼容旧快照：分类筛选已下线，恢复时丢弃该字段
      const query = { ...library.query }
      delete query.category
      Object.assign(novelQuery, query)
    }
  }
}

// 数据渲染和封面加载会让列表高度变化，滚动位置需要重试几次才能落到底。
const restoreCrawlerScroll = async (top) => {
  const target = Number(top) || 0
  if (target <= 0) return
  await nextTick()
  const apply = () => {
    const scroller = getCrawlerScrollContainer()
    if (!scroller) return false
    // 内容还没渲染到足够高度时先不滚，避免落到列表底部。
    if (scroller.scrollHeight - scroller.clientHeight < target - 2) return false
    scroller.scrollTop = target
    return Math.abs(scroller.scrollTop - target) <= 2
  }
  if (apply()) return
  await new Promise((resolve) => {
    let attempts = 0
    const tick = () => {
      attempts += 1
      if (apply() || attempts >= 20) resolve()
      else window.setTimeout(tick, 50)
    }
    window.setTimeout(tick, 50)
  })
}

const openNovelReader = (row) => {
  rememberCrawlerPosition()
  router.push({ name: 'NovelReader', params: { id: row.id } })
}

/* ---------------- 最近观看（小说 + 漫画共用阅读进度） ---------------- */
const recentReading = ref([])

const fetchRecent = async () => {
  loading.recent = true
  try {
    const res = await novelReaderApi.recentProgress(30)
    if (res.success) recentReading.value = res.data || []
    else toast.error(res.message || '加载最近观看失败')
  } catch (error) {
    toast.error(error.message || '加载最近观看失败')
  } finally {
    loading.recent = false
  }
}

const continueReading = (item) => {
  const query = item?.chapterId ? { chapterId: item.chapterId } : {}
  rememberCrawlerPosition()
  router.push({ name: 'NovelReader', params: { id: item.articleId }, query })
}

/* ---------------- 灌水检测（正文注水 + 规则生成） ---------------- */
const waterForm = reactive({
  mode: 'novel',
  articleId: null,
  text: '',
  maxChapters: 60,
  minLength: 6,
  top: 50,
  skipCovered: true
})
const waterLoading = ref(false)
const waterGenerating = ref(false)
const waterResult = ref(null)
const waterSelected = ref([])

/**
 * 灌水检测自己的小说搜索：与「小说库」共用同一个 GET /novels 接口和同样的搜索语义，
 * 但使用独立的查询状态与结果，避免在灌水检测里搜索时把小说库那一页的列表改掉。
 * 只查小说（contentType=novel），漫画没有可检测的文本正文。
 */
const waterNovelKeyword = ref('')
const waterNovelList = ref([])
const waterNovelLoading = ref(false)
const waterNovelLoaded = ref(false)
/** 小说下拉的组件引用：面板内点选后主动收起，避免挡住下面的检测表单。 */
const waterNovelSelectRef = ref(null)

const searchWaterNovels = async () => {
  waterNovelLoading.value = true
  try {
    const keyword = waterNovelKeyword.value.trim()
    // 排序不传：后端默认按 lastCrawledAt 倒序（最近采集的在前），正是灌水检测最常查的对象
    const res = await novelsApi.list({
      page: 0,
      size: 30,
      contentType: 'novel',
      ...(keyword ? { keyword } : {})
    })
    if (res.success) {
      waterNovelList.value = res.data?.content || []
      waterNovelLoaded.value = true
      // 选中的书不在新结果里时清空，避免下拉显示空白却仍带着旧 id 去检测
      if (waterForm.articleId
        && !waterNovelList.value.some(item => item.id === waterForm.articleId)) {
        waterForm.articleId = null
      }
    } else {
      toast.error(res.message || '搜索小说失败')
    }
  } catch (error) {
    toast.error(error.message || '搜索小说失败')
  } finally {
    waterNovelLoading.value = false
  }
}

/** 进入灌水检测且还没搜过时，先拉一批最近更新的小说作为默认选项。 */
const ensureWaterNovels = () => {
  if (!waterNovelLoaded.value && !waterNovelLoading.value) searchWaterNovels()
}

/** 选中的小说（用于展示章节数/是否有正文等提示）。 */
const waterSelectedNovel = computed(() =>
  waterNovelList.value.find(item => item.id === waterForm.articleId) || null)

/** 触发按钮上显示已选小说的完整名（GSelect 的 label 依赖 options 匹配，这里直接给文本）。 */
const waterNovelSelectedLabel = computed(() => {
  const item = waterSelectedNovel.value
  if (!item) return ''
  const base = `《${item.title}》${item.author ? ` · ${item.author}` : ''}`
  const words = item.wordCount ? ` · ${Number(item.wordCount).toLocaleString()} 字` : ''
  return `${base}${words}`
})

/** 下拉第一次打开且尚无结果时预取。 */
const onWaterSelectVisible = (visible) => {
  if (visible && !waterNovelLoaded.value && !waterNovelLoading.value) searchWaterNovels()
}

/** 选择一本小说（自定义面板用，替代 GSelect 内置的选项点击）。 */
const pickWaterNovel = (id) => {
  waterForm.articleId = id
  cancelWaterEdit()
  waterNovelSelectRef.value?.close?.()
}

/**
 * 候选句的手工编辑：normalized -> 编辑后的文本。
 * 用户可把整句改成一个更通用的片段（例如只留 uaa点com），规则片段化就靠它。
 */
const waterEdits = reactive({})
/** 正在编辑中的 normalized（同一时刻只编辑一行）。 */
const waterEditingKey = ref(null)
const waterEditingText = ref('')

/** 取候选句当前生效的文本（编辑过用编辑后的）。 */
const waterTextOf = (item) => {
  const edited = waterEdits[item.normalized]
  return edited === undefined ? item.text : edited
}
const waterEditedCount = computed(() => Object.keys(waterEdits).length)
const waterIsEdited = (item) => Object.prototype.hasOwnProperty.call(waterEdits, item.normalized)

/** 从句子中提取可做片段规则的关键字（用于「片段化」快捷建议）。 */
const WATER_FRAGMENT_PATTERNS = [
  /(?:u|Ｕ|ｕ)\s*[aａＡ]\s*[aａＡ]\s*[.．点·。]\s*(?:c|ｃ|Ｃ)\s*(?:o|ｏ|Ｏ)\s*(?:m|ｍ|Ｍ)/gi,
  /u+a+\s*点\s*(?:康姆|com)/gi,
  /[有友][爱愛][爱愛](?:小说网|小说|網|网)?/g,
  /uaadizhi/gi,
  /爬站脚本/gi,
  /盗版/gi
]
const waterFragmentSuggestions = (item) => {
  const source = waterTextOf(item)
  const found = []
  for (const pattern of WATER_FRAGMENT_PATTERNS) {
    pattern.lastIndex = 0
    let match
    while ((match = pattern.exec(source)) !== null) {
      const value = match[0].trim()
      if (value && !found.includes(value)) found.push(value)
      if (found.length >= 4) break
    }
    if (found.length >= 4) break
  }
  return found
}

const startWaterEdit = (item) => {
  waterEditingKey.value = item.normalized
  waterEditingText.value = waterTextOf(item)
}
const cancelWaterEdit = () => {
  waterEditingKey.value = null
  waterEditingText.value = ''
}
const confirmWaterEdit = (item) => {
  const value = waterEditingText.value.trim()
  if (!value) {
    toast.warning('规则内容不能为空')
    return
  }
  if (value === item.text) delete waterEdits[item.normalized]
  else waterEdits[item.normalized] = value
  // 编辑后自动勾选，方便直接生成
  if (!waterSelected.value.includes(waterTextOf(item))) {
    waterSelected.value = [...waterSelected.value, waterTextOf(item)]
  }
  cancelWaterEdit()
}
/** 一键片段化：把整句替换成选中的关键字。 */
const applyWaterFragment = (item, fragment) => {
  waterEdits[item.normalized] = fragment
  if (!waterSelected.value.includes(fragment)) {
    waterSelected.value = [...waterSelected.value, fragment]
  }
  toast.success(`已改为关键字规则：${fragment}`)
}
const resetWaterEdit = (item) => {
  delete waterEdits[item.normalized]
}

const waterNovelOptions = computed(() => waterNovelList.value
  .map(item => ({
    label: `《${item.title}》${item.author ? ` · ${item.author}` : ''}`,
    value: item.id
  })))
const waterAllSelected = computed(() => Boolean(waterResult.value?.candidates?.length)
  && waterSelected.value.length === waterResult.value.candidates.length)

const toggleWaterAll = (checked) => {
  cancelWaterEdit()
  waterSelected.value = checked
    ? (waterResult.value?.candidates || []).map(item => waterTextOf(item))
    : []
}
const toggleWaterItem = (item, checked) => {
  const text = waterTextOf(item)
  const next = new Set(waterSelected.value)
  if (checked) next.add(text)
  else next.delete(text)
  waterSelected.value = [...next]
}

const runWaterDetect = async () => {
  if (waterForm.mode === 'novel' && !waterForm.articleId) {
    toast.warning('请先选择要检测的小说')
    return
  }
  if (waterForm.mode === 'text' && !waterForm.text.trim()) {
    toast.warning('请先粘贴要检测的正文')
    return
  }
  waterLoading.value = true
  try {
    const payload = {
      maxChapters: waterForm.maxChapters,
      minLength: waterForm.minLength,
      top: waterForm.top,
      skipCovered: waterForm.skipCovered
    }
    if (waterForm.mode === 'novel') payload.articleId = waterForm.articleId
    else payload.text = waterForm.text
    const res = await novelReaderApi.waterDetect(payload)
    if (!res.success) {
      toast.error(res.message || '灌水检测失败')
      return
    }
    waterResult.value = res.data
    // 新一次检测：清空上一轮的编辑状态，默认全选
    Object.keys(waterEdits).forEach(key => delete waterEdits[key])
    cancelWaterEdit()
    waterSelected.value = (res.data?.candidates || []).map(item => item.text)
    if (!res.data?.candidateCount) toast.success('没有检出可疑句子')
  } catch (error) {
    toast.error(error.message || '灌水检测失败')
  } finally {
    waterLoading.value = false
  }
}

const generateWaterRules = async () => {
  if (!waterSelected.value.length) return
  // 编辑过的句子按「用户已确认」处理：不再被「已被现有规则覆盖」拦掉
  const skipExisting = waterEditedCount.value === 0
  const editTip = waterEditedCount.value > 0
    ? `其中 ${waterEditedCount.value} 条已手工修改（按修改后的内容生成）。`
    : ''
  const ok = await confirmDialog(
    `将为选中的 ${waterSelected.value.length} 条句子生成正文替换规则（替换为空）。${editTip}规则写入后可在「采集规则 → 正文规则」继续调整。`,
    '生成正文规则',
    { type: 'warning' }
  )
  if (!ok) return
  waterGenerating.value = true
  try {
    const res = await novelReaderApi.generateWaterRules(waterSelected.value, skipExisting)
    if (!res.success) {
      toast.error(res.message || '生成规则失败')
      return
    }
    toast.success(`已新增 ${res.data?.created ?? 0} 条正文规则`)
    waterSelected.value = []
    Object.keys(waterEdits).forEach(key => delete waterEdits[key])
    cancelWaterEdit()
    if (waterResult.value?.candidates) {
      waterResult.value.candidates.forEach(item => { item.covered = true })
    }
  } catch (error) {
    toast.error(error.message || '生成规则失败')
  } finally {
    waterGenerating.value = false
  }
}

const formatRecentTime = (value) => {
  if (!value) return '—'
  const time = new Date(String(value).replace(' ', 'T')).getTime()
  if (!Number.isFinite(time)) return String(value).replace('T', ' ').slice(0, 16)
  const diff = Date.now() - time
  if (diff < 60_000) return '刚刚'
  if (diff < 3600_000) return `${Math.floor(diff / 60_000)} 分钟前`
  if (diff < 86400_000) return `${Math.floor(diff / 3600_000)} 小时前`
  if (diff < 7 * 86400_000) return `${Math.floor(diff / 86400_000)} 天前`
  return new Date(time).toLocaleDateString('zh-CN')
}

const openChapterEditor = (row) => {
  rememberCrawlerPosition()
  router.push({ name: 'NovelChapterEditor', params: { id: row.id } })
}

const openImportDialog = () => {
  importFiles.value = []
  importResult.value = null
  importDialogVisible.value = true
}

const onImportFileChange = (uploadFile, uploadFiles) => {
  importFiles.value = uploadFiles
  importResult.value = null
}

const onImportFileRemove = (_uploadFile, uploadFiles) => {
  importFiles.value = uploadFiles
}

const submitImport = async () => {
  const files = importFiles.value.map(item => item.raw).filter(Boolean)
  if (files.length === 0) {
    toast.warning('请选择要导入的小说文件')
    return
  }
  submitting.importNovels = true
  try {
    const res = await novelsApi.importNovels(files)
    if (res.success) {
      importResult.value = res.data
      toast.success(res.message || '导入完成')
      await Promise.all([fetchNovels(), fetchLookups()])
    } else {
      toast.error(res.message || '导入失败')
    }
  } finally {
    submitting.importNovels = false
  }
}

const submitExport = async () => {
  submitting.export = true
  try {
    const res = await novelsApi.export({
      articleIds: selectedNovels.value.map(item => item.id),
      format: exportForm.format,
      applyContentRules: exportForm.applyContentRules
    })
    if (res.success && res.data?.status !== 'FAILED') {
      toast.success('导出已生成')
      exportDialogVisible.value = false
      if (res.data?.status === 'SUCCESS') {
        await downloadExport(res.data.id)
      }
    } else {
      toast.error(res.data?.errorMessage || res.message || '导出失败')
    }
  } finally {
    submitting.export = false
  }
}

const downloadExport = async (jobId) => {
  const res = await novelsApi.downloadExport(jobId)
  const blob = new Blob([res.data])
  const url = URL.createObjectURL(blob)
  const link = document.createElement('a')
  link.href = url
  link.download = filenameFromDisposition(res.headers?.['content-disposition']) || `novel_export_${jobId}`
  link.click()
  URL.revokeObjectURL(url)
}

const filenameFromDisposition = (disposition) => {
  if (!disposition) return ''
  const utf8Match = disposition.match(/filename\*=UTF-8''([^;]+)/i)
  if (utf8Match?.[1]) {
    try {
      return decodeURIComponent(utf8Match[1])
    } catch {
      return utf8Match[1]
    }
  }
  const filenameMatch = disposition.match(/filename="?([^"]+)"?/i)
  return filenameMatch?.[1] || ''
}

const fetchSiteAccounts = async () => {
  const res = await crawlerApi.listSiteAccounts()
  if (res.success) {
    siteAccounts.value = res.data || []
    // 首屏就在「站点设置」时，watch 不会触发，这里补一次静默查询
    if (activeTab.value === 'settings') {
      window.setTimeout(() => { void autoQueryMemberInfo() }, 800)
    }
  }
}

// 页签同步到 URL，浏览器返回阅读页前的历史记录时才能回到同一个页签。
watch(activeTab, (tab) => {
  if (route.name !== 'NovelCrawler' && route.name !== 'NovelLibrary') return
  const isDefault = tab === defaultTab()
  const currentTab = String(route.query.tab || '')
  if ((isDefault && !currentTab) || currentTab === tab) return
  const query = { ...route.query }
  if (isDefault) delete query.tab
  else query.tab = tab
  router.replace({ path: route.path, query })
})

// 书库与采集任务共用组件，跨入口跳转和浏览器前进后退都要读取目标页签。
watch([() => props.view, () => route.query.tab], ([, tab]) => {
  if (route.name !== 'NovelCrawler' && route.name !== 'NovelLibrary') return
  activeTab.value = isVisibleTab(tab) ? tab : defaultTab()
})

const openSiteAccountDialog = (row = null) => {
  Object.assign(siteAccountForm, {
    id: row?.id || null,
    siteCode: row?.siteCode || 'uaa',
    label: row?.label || '',
    loginName: row?.loginName || '',
    password: '',
    memberChapters: row ? row.memberChapters !== false : true,
    priority: row?.priority ?? 100,
    status: row?.status || 'ACTIVE',
    dailyChapterLimit: row?.dailyChapterLimit ?? 0
  })
  siteAccountDialogVisible.value = true
}

const saveSiteAccount = async () => {
  if (!siteAccountForm.siteCode) {
    toast.warning('请选择站点')
    return
  }
  if (!siteAccountForm.label) {
    toast.warning('请填写账号标识')
    return
  }
  const res = await crawlerApi.saveSiteAccount({
    siteCode: siteAccountForm.siteCode,
    label: siteAccountForm.label,
    loginName: siteAccountForm.loginName,
    password: siteAccountForm.password || null,
    memberChapters: siteAccountForm.memberChapters,
    priority: Number(siteAccountForm.priority) || 100,
    dailyChapterLimit: Number(siteAccountForm.dailyChapterLimit) || 0
  }, siteAccountForm.id)
  if (res.success) {
    toast.success('已保存')
    siteAccountDialogVisible.value = false
    await fetchSiteAccounts()
  } else {
    toast.error(res.message || '保存失败')
  }
}

const resetSiteAccount = async (row) => {
  const res = await crawlerApi.resetSiteAccount(row.id)
  if (res.success) {
    toast.success('账号状态已重置')
    await fetchSiteAccounts()
  } else {
    toast.error(res.message || '重置失败')
  }
}

// ---------------------------------------------------------------- 478 待人工处理（需求 3.1 注）
// 2026-12-02 调整：取消自动取图/提交。478 只有提交验证码后才可能解除，而验证码必须在
// 该账户登录态下手动提交，所以页面把账号密码显示出来，由人手动登录 UAA 处理，再点「恢复调度」。

const openCaptchaDialog = (row) => {
  Object.assign(captchaForm, {
    accountId: row.id,
    label: row.label || row.loginName,
    loginName: row.loginName || '',
    canViewCredential: Boolean(row.captchaRequired),
    password: ''
  })
  captchaDialogVisible.value = true
}

watch(captchaDialogVisible, visible => {
  if (!visible) captchaForm.password = ''
})

// 只有「待人工处理」的账户后端才返回密码明文（见 UaaAccountOpsService#loginCredential）。
const loadLoginCredential = async () => {
  if (!captchaForm.accountId || captchaLoading.value) return
  captchaLoading.value = true
  try {
    const id = captchaForm.accountId
    const res = await crawlerApi.siteAccountLoginCredential(id)
    if (!captchaDialogVisible.value || id !== captchaForm.accountId) return
    if (res.success) {
      captchaForm.loginName = res.data?.loginName || captchaForm.loginName
      captchaForm.password = res.data?.password || ''
      if (!captchaForm.password) toast.warning(res.data?.note || '当前无需验证，请刷新账户状态')
    } else {
      toast.error(res.message || '读取账户凭据失败')
    }
  } catch (error) {
    toast.error(error?.message || '读取账户凭据失败')
  } finally {
    captchaLoading.value = false
  }
}

const copyText = async (text, label) => {
  if (!text) {
    toast.warning(`没有可复制的${label}`)
    return
  }
  try {
    await navigator.clipboard.writeText(String(text))
    toast.success(`${label}已复制`)
  } catch {
    toast.warning('浏览器不允许自动复制，请手动选中复制')
  }
}

const resumeAfterManualCaptcha = async () => {
  if (!captchaForm.accountId) return
  captchaSubmitting.value = true
  try {
    const res = await crawlerApi.siteAccountResume(captchaForm.accountId)
    if (res.success) {
      toast.success(res.data?.note || '已恢复调度')
      captchaDialogVisible.value = false
      await fetchSiteAccounts()
    } else {
      toast.error(res.message || '恢复调度失败')
    }
  } catch (error) {
    toast.error(error?.message || '恢复调度失败')
  } finally {
    captchaSubmitting.value = false
  }
}

// ---------------------------------------------------------------- 修改密码（需求 3.3）
const openPasswordDialog = (row) => {
  Object.assign(passwordForm, {
    accountId: row.id,
    label: row.label || row.loginName,
    loginName: row.loginName || '',
    oldPassword: '',
    newPassword: '',
    confirmPassword: ''
  })
  passwordDialogVisible.value = true
}

const submitPassword = async () => {
  if (!passwordForm.accountId) return
  const next = String(passwordForm.newPassword || '')
  if (next.length < 6 || next.length > 18) {
    toast.warning('新密码长度须在 6-18 位之间')
    return
  }
  if (next !== String(passwordForm.confirmPassword || '')) {
    toast.warning('两次输入的新密码不一致')
    return
  }
  passwordSubmitting.value = true
  try {
    const res = await crawlerApi.siteAccountChangePassword(passwordForm.accountId, {
      oldPassword: passwordForm.oldPassword || undefined,
      newPassword: next
    })
    if (res.success) {
      toast.success('密码已修改，账户池已更新')
      passwordDialogVisible.value = false
      await fetchSiteAccounts()
    } else {
      toast.error(res.message || '修改密码失败')
    }
  } catch (error) {
    toast.error(error?.message || '修改密码失败')
  } finally {
    passwordSubmitting.value = false
  }
}

// ---------------------------------------------------------------- 会员信息（会员有效期）
// UAA 的会员到期时间在 /console/app/user/info 的 authTime（不是 vipTime），
// 查询需要真实登录，因此后端把结果缓存在 crawler_site_account，页面默认展示缓存值。

const formatShortTime = (value) => {
  if (!value) return '-'
  const text = String(value).replace('T', ' ')
  const match = text.match(/^(\d{4})-(\d{2})-(\d{2})[ T](\d{2}):(\d{2})/)
  if (!match) return text.slice(0, 16)
  return `${match[2]}-${match[3]} ${match[4]}:${match[5]}`
}

const vipExpireText = (row) => {
  if (!row) return '-'
  const date = row.vipExpireAt ? String(row.vipExpireAt).slice(0, 10) : ''
  if (!date) return row.vipActive ? '长期有效' : '无到期时间'
  return row.vipActive ? `至 ${date}` : `已于 ${date} 到期`
}

const vipTooltip = (row) => {
  if (!row?.vipCheckedAt) return ''
  const parts = []
  if (row.vipRoleNames) parts.push(row.vipRoleNames)
  if (row.vipLevel !== null && row.vipLevel !== undefined) parts.push(`vipLevel ${row.vipLevel}`)
  return parts.join(' · ')
}

const dialogAccountRow = computed(() => siteAccounts.value.find(item => item.id === siteAccountForm.id) || null)

const applyMemberInfo = (info) => {
  if (!info?.accountId) return
  const row = siteAccounts.value.find(item => item.id === info.accountId)
  if (!row) return
  row.vipActive = info.vipActive ?? null
  row.vipExpireAt = info.vipExpireAt || null
  row.vipLevel = info.vipLevel ?? null
  row.vipRoleNames = info.roleNames || row.vipRoleNames || null
  row.vipCheckedAt = info.checkedAt || null
}

const refreshMemberInfo = async (row, options = {}) => {
  const silent = options.silent === true
  if (!row?.id || memberInfoLoading[row.id]) return
  if (row.siteCode !== 'uaa') {
    if (!silent) toast.warning('只有 UAA 账户支持查询会员信息')
    return
  }
  if (row.memberChapters === false) {
    if (!silent) toast.warning('该账户是游客模式（不登录），没有会员信息')
    return
  }
  memberInfoLoading[row.id] = true
  try {
    const res = await crawlerApi.refreshSiteAccountMemberInfo(row.id)
    if (res.success) {
      applyMemberInfo(res.data)
      if (!silent) toast.success(`会员信息已更新：${vipExpireText(res.data)}`)
    } else if (!silent) {
      toast.error(res.message || '查询会员信息失败')
    }
  } catch (error) {
    if (!silent) toast.error(error?.message || '查询会员信息失败')
  } finally {
    memberInfoLoading[row.id] = false
  }
}

const refreshMemberInfoFromDialog = async () => {
  const row = dialogAccountRow.value
  if (!row) return
  await refreshMemberInfo(row)
}

// 打开「站点设置」时，对从未查询过的 UAA 账户静默补一次；每个账户每次进页面只试一次。
const autoQueryMemberInfo = async () => {
  const pending = siteAccounts.value.filter(row => row.siteCode === 'uaa' && !needsManualVerification(row)
    && row.memberChapters !== false
    && !row.vipCheckedAt
    && !autoMemberInfoQueried.has(row.id))
  for (const row of pending) {
    autoMemberInfoQueried.add(row.id)
    await refreshMemberInfo(row, { silent: true })
  }
}

watch(activeTab, (tab) => {
  if (tab !== 'settings') return
  void fetchSiteAccounts().catch(() => toast.error('刷新站点账户失败'))
})

// 最近观看每次进入页签都重新取一次（阅读进度在别的页面/设备上会变）
watch(activeTab, (tab) => {
  if (tab === 'recent') void fetchRecent()
})

// 灌水检测：首次进入时预取一批小说作为默认候选（之后由用户自己搜索）
watch(activeTab, (tab) => {
  if (tab === 'water') ensureWaterNovels()
})

const quotaBarWidth = (row) => {
  const limit = Number(row?.dailyChapterLimit) || 0
  if (!limit) return '0%'
  return `${Math.min(100, Math.round((Number(row.todayUsed || 0) / limit) * 100))}%`
}

const quotaBarClass = (row) => {
  const limit = Number(row?.dailyChapterLimit) || 0
  const used = Number(row?.todayUsed || 0)
  if (!limit) return 'bg-gray-300'
  if (used >= limit) return 'bg-danger'
  if (used / limit >= 0.8) return 'bg-warning'
  return 'bg-gray-900'
}

const resetDailyUsage = async () => {
  if (!siteAccountForm.id) return
  await confirmDialog('确定重置该账户今日已用额度吗？', '提示', { type: 'warning' })
  const res = await crawlerApi.resetSiteAccountDailyUsage(siteAccountForm.id)
  if (res.success) {
    toast.success('今日额度已重置')
    await fetchSiteAccounts()
  } else {
    toast.error(res.message || '重置失败')
  }
}

const toggleSiteAccount = async (row) => {
  const nextStatus = row.status === 'ACTIVE' ? 'DISABLED' : 'ACTIVE'
  const res = await crawlerApi.saveSiteAccount({
    siteCode: row.siteCode,
    label: row.label,
    loginName: row.loginName,
    memberChapters: row.memberChapters !== false,
    priority: row.priority ?? 100,
    status: nextStatus
  }, row.id)
  if (res.success) {
    toast.success(nextStatus === 'ACTIVE' ? '账号已启用' : '账号已停用')
    await fetchSiteAccounts()
  } else {
    toast.error(res.message || '更新账号状态失败')
  }
}

const getAccountStatusLabel = (status) => ({
  ACTIVE: '启用',
  COOLING: '冷却中',
  DISABLED: '停用'
}[status] || status || '-')

const removeSiteAccount = async (row) => {
  await confirmDialog(`确定删除 ${getSiteName(row.siteCode)} 的账户配置吗？`, '提示', { type: 'warning' })
  const res = await crawlerApi.deleteSiteAccount(row.id)
  if (res.success) {
    toast.success('已删除')
    await fetchSiteAccounts()
  }
}
const openProxyDialog = () => {
  Object.assign(proxyForm, {
    name: '',
    type: 'HTTP',
    host: '',
    port: 8080,
    username: '',
    encryptedPassword: '',
    siteScope: 'all',
    enabled: true
  })
  proxyDialogVisible.value = true
}

// ---- 采集黑白名单（全局共用） ----

const filterSiteOptions = computed(() => [
  { label: '所有站点', value: '' },
  ...(sites.value || []).map((site) => ({ label: site.name || site.code, value: site.code }))
])

const openFilterDialog = () => {
  Object.assign(filterForm, {
    listType: 'BLACKLIST',
    matchType: 'ID',
    value: '',
    label: '',
    siteCode: '',
    reason: ''
  })
  filterDialogVisible.value = true
}

const submitFilter = async () => {
  if (!String(filterForm.value || '').trim()) {
    toast.error(filterForm.matchType === 'TITLE' ? '请填写书名' : '请填写作品 ID 或完整链接')
    return
  }
  submitting.filter = true
  try {
    const res = await crawlerApi.addFilter({
      listType: filterForm.listType,
      matchType: filterForm.matchType,
      value: filterForm.value,
      label: filterForm.label,
      siteCode: filterForm.siteCode || null,
      reason: filterForm.reason
    })
    if (res.success) {
      toast.success('已保存，下次采集任务开始时生效')
      filterDialogVisible.value = false
      await fetchCrawlFilters()
    } else {
      toast.error(res.message || '保存失败')
    }
  } finally {
    submitting.filter = false
  }
}

const toggleFilterEnabled = async (row) => {
  const res = await crawlerApi.setFilterEnabled(row.id, !row.enabled)
  if (res.success) {
    toast.success(row.enabled ? '已停用' : '已启用')
    await fetchCrawlFilters()
  } else {
    toast.error(res.message || '操作失败')
  }
}

const removeFilter = async (row) => {
  const confirmed = await confirmAction(
    `确定删除采集名单条目「${row.fileId}」吗？删除后该作品将重新参与采集。`,
    '删除名单条目',
    { confirmButtonText: '删除' }
  )
  if (!confirmed) return
  submitting.deleteFilter = row.id
  try {
    const res = await crawlerApi.deleteFilter(row.id)
    if (res.success) {
      toast.success('已删除')
      await fetchCrawlFilters()
    } else {
      toast.error(res.message || '删除失败')
    }
  } finally {
    submitting.deleteFilter = null
  }
}

const submitProxy = async () => {
  const res = await crawlerApi.saveProxy(proxyForm)
  if (res.success) {
    toast.success('已保存')
    proxyDialogVisible.value = false
    await fetchProxies()
  } else {
    toast.error(res.message || '保存失败')
  }
}

const openRuleDialog = (row = null) => {
  editingRuleId.value = row?.id == null ? null : String(row.id)
  Object.assign(ruleForm, {
    name: row?.name || '',
    key: row?.key || '',
    enabled: row ? ruleEnabled(row) : true,
    isRegex: row ? row.isRegex !== false : false,
    regexStage: row?.regexStage || 'SPECIFIC',
    order: row ? ruleOrder(row) : rules.value.length,
    pattern: row ? rulePattern(row) : '',
    replacement: row?.replacement || '',
    example: row?.example || ''
  })
  ruleDialogVisible.value = true
}

const submitRule = async () => {
  if (!ruleForm.name?.trim()) {
    toast.warning('请输入规则名称')
    return
  }
  if (isPatternRuleType.value && !ruleForm.key?.trim()) {
    toast.warning('请输入规则键（key）')
    return
  }
  if (!ruleForm.pattern?.trim()) {
    toast.warning('请输入正则规则')
    return
  }
  submitting.rule = true
  try {
    const payload = rulePayload()
    const res = editingRuleId.value
      ? await crawlerApi.updateRule(ruleType.value, editingRuleId.value, payload)
      : await crawlerApi.createRule(ruleType.value, payload)
    if (res.success) {
      toast.success('规则已保存')
      ruleDialogVisible.value = false
      await fetchRules()
    } else {
      toast.error(res.message || '保存规则失败')
    }
  } finally {
    submitting.rule = false
  }
}

const rulePayload = () => {
  if (ruleType.value === 'replace') {
    return {
      name: ruleForm.name.trim(),
      isEnabled: ruleForm.enabled,
      isRegex: ruleForm.isRegex,
      regexStage: ruleForm.isRegex ? ruleForm.regexStage : undefined,
      pattern: ruleForm.pattern,
      replacement: ruleForm.replacement,
      order: ruleForm.order,
      ...(editingRuleId.value ? {} : { scopeContent: true, scopeTitle: false, group: '自定义', timeoutMillisecond: 3000 })
    }
  }
  if (isPatternRuleType.value) {
    // SIS001 解析口径：key 是 worker 侧约定的点分键，pattern 命中后覆盖内置正则
    return {
      key: ruleForm.key.trim(),
      name: ruleForm.name.trim(),
      group: 'SIS001 解析口径',
      enable: ruleForm.enabled,
      order: ruleForm.order,
      pattern: ruleForm.pattern,
      example: ruleForm.example
    }
  }
  return {
    name: ruleForm.name.trim(),
    enable: ruleForm.enabled,
    rule: ruleForm.pattern,
    example: ruleForm.example,
    order: ruleForm.order,
    serialNumber: ruleForm.order
  }
}

const toggleRule = async (row, enabled) => {
  const payload = { ...row }
  if (ruleType.value === 'replace') payload.isEnabled = enabled
  else payload.enable = enabled
  const res = await crawlerApi.updateRule(ruleType.value, row.id, payload)
  if (res.success) {
    Object.assign(row, res.data)
  } else {
    toast.error(res.message || '更新规则失败')
    await fetchRules()
  }
}

const deleteRule = async (row) => {
  await confirmDialog(`确定删除规则「${row.name || row.id}」吗？`, '提示', { type: 'warning' })
  const res = await crawlerApi.deleteRule(ruleType.value, row.id)
  if (res.success) {
    toast.success('规则已删除')
    await fetchRules()
  } else {
    toast.error(res.message || '删除规则失败')
  }
}

const triggerRuleImport = () => ruleImportInput.value?.click()

/** 解析导入文件：只做本地预览，不写库。 */
const onRuleImportFile = async (event) => {
  const file = event?.target?.files?.[0]
  if (event?.target) event.target.value = ''
  if (!file) return
  try {
    const text = await file.text()
    const data = JSON.parse(text)
    if (!Array.isArray(data)) {
      toast.error('规则文件必须是 JSON 数组')
      return
    }
    const preview = []
    data.forEach((item, index) => {
      if (!item || typeof item !== 'object' || Array.isArray(item)) return
      const pattern = String(item.pattern ?? item.rule ?? '').trim()
      const key = String(item.key ?? '').trim()
      if (!pattern && !key) return
      preview.push({
        name: String(item.name || `规则 #${index + 1}`),
        key,
        pattern,
        replacement: item.replacement,
        example: item.example
      })
    })
    if (!preview.length) {
      toast.error('文件里没有可导入的规则（pattern / key 都为空）')
      return
    }
    ruleImportFile.value = file
    ruleImportRaw.value = data
    ruleImportPreview.value = preview
    ruleImportSkipped.value = data.length - preview.length
    ruleImportMode.value = 'append'
    ruleImportDialogVisible.value = true
  } catch (e) {
    toast.error(`规则文件解析失败: ${e.message}`)
  }
}

const confirmRuleImport = async () => {
  if (!ruleImportRaw.value.length) return
  if (ruleImportMode.value === 'replace') {
    const ok = await confirmDialog(
      `覆盖导入会用文件里的 ${ruleImportPreview.value.length} 条规则替换当前 ${rules.value.length} 条规则，且无法撤销。确定继续吗？`,
      '覆盖导入',
      { type: 'warning' }
    )
    if (!ok) return
  }
  submitting.ruleImport = true
  try {
    const res = await crawlerApi.importRules(ruleType.value, ruleImportRaw.value, ruleImportMode.value)
    if (res.success) {
      const data = res.data || {}
      const skipped = Number(data.skipped || 0)
      toast.success(`导入完成：新增 ${data.imported ?? 0} 条${skipped ? `，跳过重复 ${skipped} 条` : ''}，当前共 ${data.total ?? 0} 条`)
      ruleImportDialogVisible.value = false
      await fetchRules()
    } else {
      toast.error(res.message || '导入规则失败')
    }
  } catch (e) {
    toast.error(`导入规则失败: ${e.message}`)
  } finally {
    submitting.ruleImport = false
  }
}

const exportRules = async () => {
  const res = await crawlerApi.exportRules(ruleType.value)
  const blob = new Blob([res.data], { type: 'application/json;charset=utf-8' })
  const url = URL.createObjectURL(blob)
  const link = document.createElement('a')
  link.href = url
  link.download = filenameFromDisposition(res.headers?.['content-disposition'])
    || (ruleType.value === 'replace' ? 'exportReplaceRule.json' : (isPatternRuleType.value ? 'exportPatternRule.json' : 'exportTxtTocRule.json'))
  link.click()
  URL.revokeObjectURL(url)
}

const updateSite = async (row) => {
  const res = await crawlerApi.updateSite(row.code, row)
  if (res.success) {
    toast.success('站点已更新')
  } else {
    toast.error(res.message || '更新失败')
    await fetchSites()
  }
}

const confirmAction = async (message, title = '提示', options = {}) => {
  try {
    await confirmDialog(message, title, { type: 'warning', ...options })
    return true
  } catch (e) {
    return false
  }
}

const openSiteDialog = (row = null) => {
  editingSiteCode.value = row?.code || null
  Object.assign(siteForm, {
    code: row?.code || '',
    name: row?.name || '',
    baseUrl: row?.baseUrl || '',
    adapter: row?.adapter || '',
    profileId: row?.profileId || '',
    remark: row?.remark || '',
    enabled: row ? row.enabled !== false : true,
    proxyId: row?.proxyId ?? null,
    clearProxy: false,
    dedupePriority: row?.dedupePriority ?? 100,
    optionsJson: ''
  })
  Object.keys(tagDraft).forEach(key => { tagDraft[key] = '' })
  const fields = siteSchemaFields.value
  siteOptions.value = applySchemaDefaults(fields, row?.options)
  // 没有 optionsSchema 时用 JSON 文本框编辑；编辑已有站点要带出当前 options，避免保存时清空
  if (!fields.length) {
    siteForm.optionsJson = JSON.stringify(row?.options || {}, null, 2)
  }
  siteDialogVisible.value = true
}

const submitSite = async () => {
  const code = String(siteForm.code || '').trim().toLowerCase()
  if (!code) {
    toast.warning('请填写站点代码')
    return
  }
  if (!/^[a-z0-9][a-z0-9_-]{0,31}$/.test(code)) {
    toast.warning('站点代码只能包含小写字母、数字、- 和 _，长度 1-32')
    return
  }
  if (!String(siteForm.name || '').trim()) {
    toast.warning('请填写站点名称')
    return
  }
  if (!String(siteForm.baseUrl || '').trim()) {
    toast.warning('请填写站点入口地址')
    return
  }
  if (!/^https?:\/\/[^\s]+$/i.test(String(siteForm.baseUrl).trim())) {
    toast.warning('站点入口地址必须以 http:// 或 https:// 开头')
    return
  }
  if (!siteForm.adapter) {
    toast.warning('请选择站点类型')
    return
  }
  const profileId = String(siteForm.profileId || '').trim()
  if (profileId && !/^[a-z0-9][a-z0-9-]{0,63}$/.test(profileId)) {
    toast.warning('Profile 只能包含小写字母、数字和 -，长度 1-64')
    return
  }

  let options = { ...siteOptions.value }
  if (!hasSiteOptionsSchema.value) {
    const text = String(siteForm.optionsJson || '').trim()
    if (text) {
      try {
        const parsed = JSON.parse(text)
        if (!parsed || Array.isArray(parsed) || typeof parsed !== 'object') {
          toast.warning('站点参数必须是 JSON 对象')
          return
        }
        options = parsed
      } catch (e) {
        toast.warning(`站点参数不是合法 JSON：${e.message}`)
        return
      }
    } else {
      options = {}
    }
  } else {
    const missing = visibleSiteSchemaFields.value.filter(field => isFieldRequired(field) && isOptionEmpty(siteOptions.value[field.key]))
    if (missing.length) {
      toast.warning(`请填写：${missing.map(field => field.label || field.key).join('、')}`)
      return
    }
  }

  const payload = {
    code,
    name: String(siteForm.name).trim(),
    baseUrl: String(siteForm.baseUrl).trim(),
    adapter: siteForm.adapter,
    profileId,
    remark: siteForm.remark,
    enabled: siteForm.enabled,
    proxyId: siteForm.proxyId ?? null,
    clearProxy: siteForm.proxyId == null,
    dedupePriority: siteForm.dedupePriority ?? 100,
    options
  }
  submitting.site = true
  try {
    const res = editingSiteCode.value
      ? await crawlerApi.updateSite(editingSiteCode.value, payload)
      : await crawlerApi.createSite(payload)
    if (res.success) {
      toast.success(editingSiteCode.value ? '站点已更新' : '站点已创建')
      siteDialogVisible.value = false
      await Promise.all([fetchSites(), fetchDomains()])
    } else {
      toast.error(res.message || '保存失败')
    }
  } finally {
    submitting.site = false
  }
}

const verifySite = async (row) => {
  submitting.verifySite = row.code
  try {
    const res = await crawlerApi.verifySite(row.code)
    if (res.success) {
      const result = res.data?.lastResult
      toast.success(result ? `校验完成：${result}` : '校验完成')
      await Promise.all([fetchSites(), fetchDomains()])
    } else {
      toast.error(res.message || '校验失败')
    }
  } finally {
    submitting.verifySite = null
  }
}

const removeSite = async (row) => {
  const confirmed = await confirmAction(
    `确定删除站点「${row.name || row.code}」吗？会同时删除该站点的域名池与站点账户，且不可恢复。`,
    '删除站点',
    { confirmButtonText: '删除' }
  )
  if (!confirmed) return
  try {
    const res = await crawlerApi.deleteSite(row.code)
    if (res.success) {
      toast.success('站点已删除')
      await Promise.all([fetchSites(), fetchDomains(), fetchSiteAccounts()])
    } else {
      toast.error(res.message || '删除失败')
    }
  } catch (e) {
    // 拦截器已提示：站点仍有未完成任务或启用的定时任务
  }
}

const openDomainDialog = (row = null) => {
  editingDomainId.value = row?.id ?? null
  Object.assign(domainForm, {
    siteCode: row?.siteCode || domainSiteFilter.value || sites.value[0]?.code || '',
    url: row?.url || '',
    purpose: row?.purpose || 'WEB',
    kind: row?.kind || 'BACKUP',
    priority: row?.priority ?? 100,
    enabled: row ? row.enabled !== false : true
  })
  domainDialogVisible.value = true
}

const submitDomain = async () => {
  if (!domainForm.siteCode) {
    toast.warning('请选择站点')
    return
  }
  const url = String(domainForm.url || '').trim()
  if (!url) {
    toast.warning('请填写域名')
    return
  }
  if (!/^https?:\/\/[^\s]+$/i.test(url)) {
    toast.warning('域名必须以 http:// 或 https:// 开头')
    return
  }
  const payload = {
    siteCode: domainForm.siteCode,
    url,
    purpose: domainForm.purpose,
    kind: domainForm.kind,
    priority: Number.isFinite(Number(domainForm.priority)) ? Number(domainForm.priority) : 100,
    enabled: domainForm.enabled
  }
  submitting.domain = true
  try {
    const res = editingDomainId.value
      ? await crawlerApi.updateDomain(editingDomainId.value, payload)
      : await crawlerApi.createDomain(payload)
    if (res.success) {
      toast.success(editingDomainId.value ? '域名已更新' : '域名已新增')
      domainDialogVisible.value = false
      await Promise.all([fetchDomains(), fetchSites()])
    } else {
      toast.error(res.message || '保存失败')
    }
  } finally {
    submitting.domain = false
  }
}

const removeDomain = async (row) => {
  const confirmed = await confirmAction(`确定删除域名 ${row.url} 吗？`, '删除域名', { confirmButtonText: '删除' })
  if (!confirmed) return
  let force = false
  if (isLastEnabledUaaApiDomain(row)) {
    force = await confirmAction(
      '这是 UAA 站点最后一个启用的 API 域名，删除后账号登录与业务请求将不可用。确认强制删除？',
      '需要二次确认',
      { confirmButtonText: '强制删除' }
    )
    if (!force) return
  }
  try {
    const res = await crawlerApi.deleteDomain(row.id, force)
    if (res.success) {
      toast.success('域名已删除')
      await Promise.all([fetchDomains(), fetchSites()])
    } else if (!force && String(res.message || '').includes('force')) {
      const retry = await confirmAction(
        '这是 UAA 站点最后一个启用的 API 域名，删除后账号登录与业务请求将不可用。确认强制删除？',
        '需要二次确认',
        { confirmButtonText: '强制删除' }
      )
      if (retry) {
        const forced = await crawlerApi.deleteDomain(row.id, true)
        if (forced.success) {
          toast.success('域名已删除')
          await Promise.all([fetchDomains(), fetchSites()])
        } else {
          toast.error(forced.message || '删除失败')
        }
      }
    } else {
      toast.error(res.message || '删除失败')
    }
  } catch (e) {
    // 拦截器已提示
  }
}

const saveTypeConfig = async (row) => {
  const failureThreshold = Number(row.failureThreshold)
  const cooldownMinutes = Number(row.cooldownMinutes)
  const quotaCooldownMinutes = Number(row.quotaCooldownMinutes)
  if (!Number.isFinite(failureThreshold) || failureThreshold < 1 || failureThreshold > 10) {
    toast.warning('失败阈值必须在 1-10 之间')
    return
  }
  if (!Number.isFinite(cooldownMinutes) || cooldownMinutes < 1 || cooldownMinutes > 1440) {
    toast.warning('冷却时长必须在 1-1440 分钟之间')
    return
  }
  if (!Number.isFinite(quotaCooldownMinutes) || quotaCooldownMinutes < 1 || quotaCooldownMinutes > 1440) {
    toast.warning('配额冷却时长必须在 1-1440 分钟之间')
    return
  }
  submitting.typeConfig = row.adapter
  try {
    const res = await crawlerApi.saveTypeConfig(row.adapter, { failureThreshold, cooldownMinutes, quotaCooldownMinutes })
    if (res.success) {
      const saved = res.data || {}
      Object.assign(row, saved, {
        failureThreshold: saved.failureThreshold ?? failureThreshold,
        cooldownMinutes: saved.cooldownMinutes ?? cooldownMinutes,
        quotaCooldownMinutes: saved.quotaCooldownMinutes ?? quotaCooldownMinutes,
        _original: { failureThreshold, cooldownMinutes, quotaCooldownMinutes }
      })
      toast.success(`${row.adapter} 阈值已保存`)
    } else {
      toast.error(res.message || '保存失败')
    }
  } finally {
    submitting.typeConfig = null
  }
}

const testProxy = async (row) => {
  const res = await crawlerApi.testProxy(row.id)
  if (res.success) {
    toast.success(res.message || '已提交测试')
    await fetchProxies()
  }
}

// 删除代理：后端会拦截「站点代理 / 未结束任务 / 启用中的定时任务」的引用并返回引用清单。
const removeProxy = async (row) => {
  const label = row?.name || `代理 #${row?.id}`
  const confirmed = await confirmAction(
    `确定删除代理「${label}」吗？删除后引用它的站点/任务会失去代理，且不可恢复。`,
    '删除代理',
    { confirmButtonText: '删除' }
  )
  if (!confirmed) return
  submitting.deleteProxy = row.id
  try {
    const res = await crawlerApi.deleteProxy(row.id)
    if (res.success) {
      toast.success('代理已删除')
      await fetchProxies()
    } else {
      toast.error(res.message || '删除失败')
    }
  } finally {
    submitting.deleteProxy = null
  }
}

const testSession = async (row) => {
  const res = await crawlerApi.testSession(row.id)
  if (res.success) toast.success(res.message || '已提交测试')
}

const revokeSession = async (row) => {
  await confirmDialog('确定撤销该浏览器会话吗？', '提示', { type: 'warning' })
  const res = await crawlerApi.revokeSession(row.id)
  if (res.success) {
    toast.success('已撤销')
    await fetchSessions()
  }
}

const getSiteName = (code) => siteNameMap.value[code] || code || '-'
// 任务展示用站点名：漫画任务把站点名里的「小说」换成「漫画」（如 UAA 小说 → UAA 漫画），
// 其它站点没有「小说」二字就追加「· 漫画」，避免漫画任务在列表/详情里显示成小说。
const getTaskSiteLabel = (row) => {
  const name = getSiteName(row?.siteCode)
  if (row?.contentType !== 'comic') return name
  return name.includes('小说') ? name.replace('小说', '漫画') : `${name} · 漫画`
}
const getTaskTypeLabel = (value) => ({ CRAWL_LIST: '列表采集', CRAWL_DETAIL: '详情采集', EXPORT: '导出' }[value] || value || '-')
const getStatusLabel = (value) => ({ PENDING: '等待', RUNNING: '运行中', PAUSED: '已暂停', SUCCESS: '成功', CANCELLED: '已取消', FAILED: '失败' }[value] || value || '-')
const getProxyModeLabel = (value) => ({ NONE: '直连', SITE_DEFAULT: '跟随站点代理', SELECTED: '指定代理' }[value] || '-')
const getProxySourceLabel = (value) => ({
  TASK: '任务代理',
  SITE: '站点代理',
  LEGACY_SITE: '兼容站点范围',
  DIRECT: '直连'
}[String(value || '').toUpperCase()] || '-')
const proxyOptionLabel = (proxy) => `${proxy.name || proxy.id} · ${proxy.type || 'HTTP'} ${proxy.host}:${proxy.port}`

// 站点默认 profile：以「站点设置 → 浏览器 Profile」为准，不在前端写死 sis001-main 这类名字（R7）。
const siteProfileId = (siteCode) => {
  const site = sites.value.find(item => item.code === siteCode)
  return String(site?.profileId || '').trim()
}

// 站点代理候选：只列启用且站点范围为 all 或当前站点的代理（§A8.1）。
const siteProxyOptions = computed(() => {
  const siteCode = String(siteForm.code || '').trim().toLowerCase()
  return proxies.value
    .filter(proxy => proxy.enabled !== false)
    .filter(proxy => {
      const scope = String(proxy.siteScope || 'all').toLowerCase()
      return scope === 'all' || scope === siteCode
    })
    .map(proxy => ({ label: proxyOptionLabel(proxy), value: proxy.id }))
})

// 任务选择「跟随站点代理」时展示实际会用的代理摘要：只认站点代理，未配置即直连。
const selectedSiteProxySummary = computed(() => {
  const siteCode = String(taskForm.siteCode || '').trim().toLowerCase()
  const site = sites.value.find(item => item.code === siteCode)
  return site?.proxySummary || ''
})
const formatLatestChapter = (chapter) => {
  if (!chapter) return '-'
  const title = chapter.title || '-'
  return chapter.chapterNo ? `${chapter.chapterNo}. ${title}` : title
}
const ruleEnabled = (row) => ruleType.value === 'replace' ? row.isEnabled !== false : row.enable !== false
const rulePattern = (row) => ruleType.value === 'replace' ? row.pattern : (row.pattern || row.rule)
const ruleOrder = (row) => ruleType.value === 'replace'
  ? (row.order ?? 0)
  : (isPatternRuleType.value ? (row.order ?? row.serialNumber ?? 0) : (row.serialNumber ?? row.order ?? 0))
const ruleTypeLabel = computed(() => ruleTypeOptions.find(item => item.value === ruleType.value)?.label || '规则')
const getPhaseLabel = (value) => ({
  paused: '已暂停',
  prune: '清理中',
  queued: '排队',
  scheduled: '已计划',
  browser_starting: '启动浏览器',
  page_loading: '加载页面',
  verification_required: '等待验证',
  verification_skip_requested: '请求跳过验证',
  verification_skipped: '已跳过验证',
  discovering: '发现链接',
  fetching_list: '抓列表',
  fetching_detail: '抓详情',
  fetching_chapter: '抓章节',
  cleaning: '清洗',
  saving: '保存',
  skipped: '跳过',
  retrying: '重试',
  completed: '完成',
  failed: '失败',
  cancelled: '已取消'
}[value] || value || '-')

const activeTaskCount = computed(() => tasks.value.filter((task) => task.status === 'RUNNING').length)
// 需求 #7：会员额度汇总（顶部卡片主指标），随任务列表刷新一起拉取，失败静默降级
const quotaSummary = reactive({ totalRemainingChapters: 0, memberAccounts: 0, nearestExpireAt: null })
const loadQuotaSummary = async () => {
  try {
    const res = await crawlerApi.quotaSummary()
    if (res.success && res.data) Object.assign(quotaSummary, res.data)
  } catch (error) {
    // 额度接口不可用不影响任务操作
  }
}
const formatQuotaExpire = value => {
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return ''
  return `${date.getMonth() + 1}月${date.getDate()}日`
}

// 需求 #5：只统计「运行中任务」的新增章数（后端 insertedChapterCount）。
// 历史任务不再累加；老版本后端没有该字段时回退到 savedChapterCount，并在文案里说明口径。
const pageSavedChapterCount = computed(() => tasks.value
  .filter((task) => task.status === 'RUNNING')
  .reduce((sum, task) => {
    const inserted = task.insertedChapterCount
    return sum + Number(inserted === undefined || inserted === null ? (task.savedChapterCount || 0) : inserted)
  }, 0))
const longestTaskEta = computed(() => tasks.value.reduce((max, task) => (
  task.status === 'RUNNING' ? Math.max(max, Number(task.estimatedRemainingSeconds || 0)) : max
), 0))

const taskIsBatch = (row) => Number(row?.totalCount || 0) > 1
const taskHasChapter = (row) => Number(row?.currentArticleChapterTotal || 0) > 0
const taskChapterSaved = (row) => Number(row?.currentArticleChapterSaved || 0)
const taskChapterTotal = (row) => Number(row?.currentArticleChapterTotal || 0)
const taskBookTitle = (row) => {
  const title = String(row?.currentArticleTitle || '').trim()
  if (title) return `《${title}》`
  if (taskIsBatch(row)) return `第 ${Math.min(Number(row?.successCount || 0) + 1, Number(row.totalCount || 1))} 条详情`
  return '—'
}
const taskBookCountText = (row) => {
  if (Number(row?.totalCount || 0) <= 0) return '—'
  if (taskHasChapter(row)) return `${taskChapterSaved(row)} / ${taskChapterTotal(row)} 章`
  return `${Number(row?.successCount || 0)} / ${Number(row?.totalCount || 0)} 条`
}
const taskRemainText = (row) => {
  if (!row || Number(row.totalCount || 0) <= 0) return ''
  if (row.status === 'SUCCESS') return '已完成'
  if (row.status === 'CANCELLED') return '已取消'
  if (row.status === 'PAUSED') return '已暂停'
  if (row.status === 'FAILED') return '已停止'
  if (taskHasChapter(row)) return `剩 ${Math.max(0, taskChapterTotal(row) - taskChapterSaved(row))} 章`
  return `剩 ${Math.max(0, Number(row.totalCount || 0) - Number(row.successCount || 0))} 条`
}
const taskChapterTitle = (row) => {
  const title = String(row?.currentArticleChapterTitle || '').trim()
  if (title) return title
  const chapterNo = Number(row?.currentArticleChapterNo || 0)
  return chapterNo > 0 ? `第 ${chapterNo} 章` : ''
}
const taskBookPercent = (row) => {
  if (!taskHasChapter(row)) return Number(row?.progressPercent || 0)
  return Math.min(100, Math.round((taskChapterSaved(row) / Math.max(1, taskChapterTotal(row))) * 100))
}
const formatNumber = (value) => Number(value || 0).toLocaleString('zh-CN')
const formatWordCount = (value) => {
  const count = Number(value || 0)
  if (!Number.isFinite(count) || count <= 0) return '-'
  if (count >= 10000) return `${Number((count / 10000).toFixed(1))} 万字`
  return `${count.toLocaleString('zh-CN')} 字`
}
const formatPornRate = (value) => {
  const rate = Number(value)
  if (!Number.isFinite(rate) || rate <= 0) return '-'
  return `${rate.toFixed(2).replace(/\.?0+$/, '')}%`
}
const formatCategories = (value) => {
  const parts = String(value || '')
    .split(/[,，|]/)
    .map(part => part.trim())
    .filter(Boolean)
  return parts.length ? parts.join(' / ') : '-'
}
const formatDuration = (seconds) => {
  const value = Math.max(0, Math.round(Number(seconds) || 0))
  if (value >= 86400) return `${Math.floor(value / 86400)} 天 ${Math.floor((value % 86400) / 3600)} 小时`
  if (value >= 3600) return `${Math.floor(value / 3600)} 小时 ${Math.floor((value % 3600) / 60)} 分`
  if (value >= 60) return `${Math.floor(value / 60)} 分 ${value % 60} 秒`
  return `${value} 秒`
}
const taskOverallText = (row) => {
  if (!row) return ''
  if (Number(row.totalCount || 0) <= 0) {
    return row.status === 'PENDING' ? '等待采集程序领取任务' : getStatusLabel(row.status)
  }
  if (taskHasChapter(row)) {
    return taskIsBatch(row)
      ? `${Number(row.successCount || 0)} / ${Number(row.totalCount || 0)} 本 · 已采 ${formatNumber(row.savedChapterCount)} 章`
      : `本书 ${taskChapterSaved(row)} / ${taskChapterTotal(row)} 章`
  }
  return `${Number(row.successCount || 0)} / ${Number(row.totalCount || 0)} 条详情`
}
const taskEtaText = (row) => {
  if (!row) return '—'
  if (row.status === 'SUCCESS') return '已完成'
  if (['FAILED', 'CANCELLED', 'PAUSED', 'PENDING'].includes(row.status)) return '—'
  const eta = Number(row.estimatedRemainingSeconds)
  return Number.isFinite(eta) && eta > 0 ? formatDuration(eta) : '估算中'
}
const taskEtaDisplay = (row) => {
  const eta = Number(row?.estimatedRemainingSeconds)
  return row?.status === 'RUNNING' && Number.isFinite(eta) && eta > 0
    ? `预计 ${taskEtaText(row)}`
    : taskEtaText(row)
}
const taskEtaSub = (row) => {
  if (row?.status !== 'RUNNING') return ''
  const rate = Number(row?.chapterRatePerMinute || 0)
  if (rate > 0) return `约 ${rate.toFixed(2)} 章/分 · 估算`
  return '等待章节数据'
}
const taskEnvironment = (row) => {
  const parts = []
  const proxyText = row?.effectiveProxySummary || row?.proxySummary || row?.proxyName
  if (proxyText) parts.push(`代理：${proxyText}`)
  const source = row?.effectiveProxySource || row?.proxySource
  if (source) parts.push(`来源：${getProxySourceLabel(source)}`)
  if (row?.browserMode) parts.push(`模式：${row.browserMode}`)
  if (row?.browserProfileName) parts.push(`浏览器：${row.browserProfileName}`)
  if (row?.createdAt) parts.push(`创建：${formatTime(row.createdAt)}`)
  return parts.join(' · ')
}

// 页面显示与实际执行不一致（worker 没按后端结果走）时标红提示。
const taskProxyMismatch = (row) => Boolean(row?.effectiveProxySource
  && row?.proxySource
  && row.effectiveProxySource !== row.proxySource)

const formatTime = (value) => {
  if (!value) return '-'
  return String(value).replace('T', ' ').slice(0, 19)
}

const initCrawlerPage = async () => {
  restoringCrawlerState = true
  const queryTab = String(route.query.tab || '')
  const snapshot = readCrawlerReturnState()
  const saved = isVisibleTab(queryTab) && queryTab !== snapshot?.tab ? null : snapshot
  try {
    // 只接受同来源路由的快照，避免从别的入口残留的快照串台
    if (saved && (!saved.forRoute || saved.forRoute === route.name)) {
      restoreCrawlerState(saved)
    } else if (isVisibleTab(queryTab)) {
      activeTab.value = queryTab
    }
    await fetchAll()
  } finally {
    restoringCrawlerState = false
  }
  if (saved?.scrollTop && (!saved.forRoute || saved.forRoute === route.name)) {
    await restoreCrawlerScroll(saved.scrollTop)
  }
  // 详情不是路由，靠快照把「阅读 → 详情 → 列表」的中间层重建出来：
  // 返回后自动重开当时那本书的详情抽屉，关闭抽屉即回到列表。
  if (saved?.detailArticleId && saved.forRoute === route.name) {
    await openNovelDetail({ id: saved.detailArticleId })
  }
}

onMounted(async () => {
  onTaskSiteChange()
  connectCrawlerStomp()
  await initCrawlerPage()
  const { comicId, ...query } = route.query
  if (route.name === 'NovelCrawler' && typeof comicId === 'string' && /^[\w-]+$/.test(comicId)) {
    await router.replace({ query })
    startComicTask(comicId)
  }
  resumeCoverBackfillPolling()
  // F6.1 额度自动刷新：定时 + 切回页面重拉（STOMP 断连时的兜底通道）
  quotaTimer = setInterval(() => {
    if (document.visibilityState === 'visible') {
      fetchSiteAccounts()
      loadQuotaSummary()
    }
  }, 15000)
  loadQuotaSummary()
  document.addEventListener('visibilitychange', onVisibilityChange)
})

onUnmounted(() => {
  disconnectCrawlerStomp()
  document.removeEventListener('visibilitychange', onVisibilityChange)
  if (quotaTimer) {
    clearInterval(quotaTimer)
    quotaTimer = null
  }
  stopCoverBackfillPolling()
})
useTaskCreation('NovelCrawler', openCreateTask, () => taskForm)
</script>

<style scoped>
.ws-pill {
  @apply inline-flex items-center gap-1.5 rounded-pill bg-success-light px-2.5 py-1 text-[11px] font-medium text-success-text;
}
.ws-pill::before {
  content: '';
  @apply h-1.5 w-1.5 rounded-full bg-current;
  animation: ws-pulse 1.8s ease-in-out infinite;
}
.ws-pill.is-off {
  @apply bg-warning-light text-warning-text;
}
.ws-pill.is-off::before {
  animation: none;
}
.site-mark {
  @apply inline-flex items-center rounded-sm bg-gray-50 px-1.5 py-0.5 text-[11px] font-semibold tracking-wide text-gray-600 shadow-border-light;
}
.remain-pill {
  @apply inline-flex shrink-0 items-center rounded-pill bg-gray-50 px-2 py-0.5 text-[11px] text-gray-500;
}
@keyframes ws-pulse {
  0%, 100% { opacity: 1; }
  50% { opacity: 0.35; }
}

/* 状态/标签 pill —— 类名由 script 计算属性与函数返回，必须保留命名 */
.status-pill,
.tag-pill {
  @apply inline-flex min-h-[22px] items-center whitespace-nowrap rounded-pill px-[9px] py-0.5 text-xs font-medium;
}
.status-pending,
.status-cancelled,
.status-disabled,
.status-unknown {
  @apply bg-gray-50 text-gray-500;
}
.status-running {
  @apply bg-badge-blue-bg text-badge-blue-text;
}
.status-success {
  @apply bg-success-light text-success-text;
}
.status-failed {
  @apply bg-danger-light text-danger-text;
}
.tag-pill {
  @apply bg-gray-50 text-gray-600 shadow-border-light;
}
.tag-pill.muted {
  @apply text-gray-500;
}


/* 表格/卡片圆形图标按钮 */
.task-icon-btn {
  @apply flex h-8 w-8 shrink-0 items-center justify-center rounded bg-white text-gray-600 shadow-border-light transition-colors hover:bg-gray-50 hover:text-gray-900 disabled:cursor-not-allowed disabled:opacity-40;
}
.task-icon-btn--danger {
  @apply text-danger-text hover:bg-danger-light hover:text-danger-text;
}
.task-icon-btn--active {
  @apply bg-gray-50 text-gray-900 shadow-border;
}

/* 列表/图标展示切换 */
.novel-view-tab {
  @apply inline-flex items-center gap-1 rounded-sm px-2.5 py-1 text-[13px] font-medium text-gray-500 transition-colors hover:bg-white hover:text-gray-900;
}
.novel-view-tab--active {
  @apply bg-gray-900 text-white shadow-subtle hover:bg-gray-900 hover:text-white;
}

/* 图标展示的卡片操作按钮（比表格里的 8×8 更紧凑，窄屏一行放得下） */
/* 书库卡片标题：桌面单行截断；手机端最多两行（不复用 .truncate —— 全局 .truncate[title]
   在 ≤768 会被改成 nowrap=normal，长标题在窄卡里会被挤成一行一个字）。 */
.novel-card-title {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  min-width: 0;
}
/* 卡片内的次要信息（作者 / 最新章节）始终保持单行，避免手机端把卡片撑高、行数参差 */
.novel-card-line {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  min-width: 0;
}
@media (max-width: 768px) {
  .novel-card-title {
    display: -webkit-box;
    -webkit-line-clamp: 2;
    -webkit-box-orient: vertical;
    white-space: normal;
    overflow-wrap: anywhere;
    min-height: 2.7em;
  }
}

.novel-card-btn {
  @apply flex h-7 w-7 shrink-0 items-center justify-center rounded bg-white text-gray-600 shadow-border-light transition-colors hover:bg-gray-50 hover:text-gray-900 disabled:cursor-not-allowed disabled:opacity-40;
}
.novel-card-btn--danger {
  @apply text-danger-text hover:bg-danger-light hover:text-danger-text;
}

/* ≤768 视图切换命中盒补到 44px，视觉尺寸不变 */
@media (max-width: 768px) {
  .novel-view-tab {
    min-width: 44px;
    min-height: 44px;
  }
}
</style>
