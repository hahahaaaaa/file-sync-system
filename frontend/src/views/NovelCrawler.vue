<template>
  <div class="novel-crawler-page page-container">
    <div class="toolbar-band">
      <div class="toolbar-title">
        <h1>小说采集</h1>
        <span>任务控制、小说检索、导出与站点配置</span>
      </div>
      <div class="toolbar-actions">
        <el-button @click="fetchAll" :loading="loading.tasks || loading.novels">
          <LucideIcon name="RefreshCw" size="16" />刷新
        </el-button>
        <el-button type="primary" @click="openCreateTask">
          <LucideIcon name="Plus" size="16" />新建任务
        </el-button>
      </div>
    </div>

    <el-tabs v-model="activeTab" class="crawler-tabs">
      <el-tab-pane label="采集任务" name="tasks">
        <div class="content-band">
          <div class="filter-row">
            <el-select v-model="taskQuery.siteCode" clearable placeholder="站点" style="width: 140px" @change="fetchTasks">
              <el-option v-for="site in sites" :key="site.code" :label="site.name" :value="site.code" />
            </el-select>
            <el-select v-model="taskQuery.status" clearable placeholder="状态" style="width: 140px" @change="fetchTasks">
              <el-option label="等待" value="PENDING" />
              <el-option label="运行中" value="RUNNING" />
              <el-option label="成功" value="SUCCESS" />
              <el-option label="失败" value="FAILED" />
            </el-select>
            <el-button @click="fetchTasks">
              <LucideIcon name="Search" size="16" />查询
            </el-button>
          </div>

          <el-table :data="tasks" class="vercel-table hidden-xs-only" v-loading="loading.tasks">
            <el-table-column prop="id" label="ID" width="80" />
            <el-table-column label="站点" width="120">
              <template #default="{ row }">{{ getSiteName(row.siteCode) }}</template>
            </el-table-column>
            <el-table-column prop="taskType" label="类型" width="120">
              <template #default="{ row }">{{ getTaskTypeLabel(row.taskType) }}</template>
            </el-table-column>
            <el-table-column label="状态" width="120">
              <template #default="{ row }">
                <span class="status-pill" :class="`status-${row.status?.toLowerCase()}`">{{ getStatusLabel(row.status) }}</span>
              </template>
            </el-table-column>
            <el-table-column prop="phase" label="阶段" width="150">
              <template #default="{ row }">{{ getPhaseLabel(row.phase) }}</template>
            </el-table-column>
            <el-table-column label="代理" width="170" show-overflow-tooltip>
              <template #default="{ row }">{{ row.proxyName || row.proxySummary || getProxyModeLabel(row.proxyMode) }}</template>
            </el-table-column>
            <el-table-column label="浏览器" width="170" show-overflow-tooltip>
              <template #default="{ row }">{{ row.browserInstanceName || '-' }}</template>
            </el-table-column>
            <el-table-column label="进度" min-width="180">
              <template #default="{ row }">
                <div class="progress-cell">
                  <el-progress :percentage="row.progressPercent || 0" :stroke-width="8" :show-text="false" />
                  <span>{{ formatTaskProgress(row) }}</span>
                </div>
              </template>
            </el-table-column>
            <el-table-column label="计数" width="160">
              <template #default="{ row }">
                <div class="count-cell">
                  <span class="mono-count">{{ row.successCount || 0 }}/{{ row.totalCount || 0 }}</span>
                  <el-tooltip v-if="row.failedCount" :content="row.errorMessage || '查看失败日志'" placement="top">
                    <el-button link class="failed-count-button" @click="openTaskLogs(row, 'failed')">
                      失败 {{ row.failedCount }}
                    </el-button>
                  </el-tooltip>
                </div>
              </template>
            </el-table-column>
            <el-table-column prop="currentUrl" label="当前地址" min-width="240" show-overflow-tooltip />
            <el-table-column label="创建时间" width="170">
              <template #default="{ row }">{{ formatTime(row.createdAt) }}</template>
            </el-table-column>
            <el-table-column label="操作" width="268" :fixed="operationColumnFixed">
              <template #default="{ row }">
                <div class="action-buttons task-action-buttons">
                  <el-tooltip content="查看日志" placement="top">
                    <el-button size="small" circle @click="openTaskLogs(row)">
                      <LucideIcon name="ListOrdered" size="14" />
                    </el-button>
                  </el-tooltip>
                  <el-tooltip content="编辑" placement="top">
                    <el-button size="small" circle :disabled="!canEditTask(row)" @click="openEditTask(row)">
                      <LucideIcon name="Pencil" size="14" />
                    </el-button>
                  </el-tooltip>
                  <el-tooltip content="重试" placement="top">
                    <el-button size="small" circle :disabled="row.status !== 'FAILED' || submitting.retry" @click="retryTask(row)">
                      <LucideIcon name="RotateCcw" size="14" />
                    </el-button>
                  </el-tooltip>
                  <el-tooltip content="跳过验证" placement="top">
                    <el-button size="small" circle :loading="submitting.skipVerification === row.id" :disabled="!canSkipVerification(row)" @click="skipVerification(row)">
                      <LucideIcon name="ShieldOff" size="14" />
                    </el-button>
                  </el-tooltip>
                  <el-tooltip content="取消" placement="top">
                    <el-button size="small" circle class="btn-danger-light" :disabled="['SUCCESS', 'FAILED'].includes(row.status)" @click="cancelTask(row)">
                      <LucideIcon name="Square" size="14" />
                    </el-button>
                  </el-tooltip>
                  <el-tooltip content="删除" placement="top">
                    <el-button size="small" circle class="btn-danger-light" @click="deleteTask(row)">
                      <LucideIcon name="Trash2" size="14" />
                    </el-button>
                  </el-tooltip>
                </div>
              </template>
            </el-table-column>
          </el-table>

          <div class="mobile-card-list hidden-sm-and-up" v-loading="loading.tasks">
            <el-empty v-if="!loading.tasks && tasks.length === 0" description="暂无采集任务" />
            <article v-for="row in tasks" :key="row.id" class="mobile-data-card">
              <div class="mobile-card-header">
                <div class="mobile-card-title">
                  <span>任务 #{{ row.id }}</span>
                  <small>{{ getSiteName(row.siteCode) }} / {{ getTaskTypeLabel(row.taskType) }}</small>
                </div>
                <span class="status-pill" :class="`status-${row.status?.toLowerCase()}`">{{ getStatusLabel(row.status) }}</span>
              </div>

              <div class="mobile-info-grid">
                <div>
                  <span>阶段</span>
                  <strong>{{ getPhaseLabel(row.phase) }}</strong>
                </div>
                <div>
                  <span>计数</span>
                  <strong>{{ row.successCount || 0 }}/{{ row.totalCount || 0 }}</strong>
                </div>
                <div>
                  <span>代理</span>
                  <strong>{{ row.proxyName || row.proxySummary || getProxyModeLabel(row.proxyMode) }}</strong>
                </div>
                <div>
                  <span>创建时间</span>
                  <strong>{{ formatTime(row.createdAt) }}</strong>
                </div>
              </div>

              <div class="mobile-progress">
                <el-progress :percentage="row.progressPercent || 0" :stroke-width="8" :show-text="false" />
                <span>{{ formatTaskProgress(row) }}</span>
              </div>

              <div v-if="row.currentUrl" class="mobile-card-text">
                <span>当前地址</span>
                <strong>{{ row.currentUrl }}</strong>
              </div>

              <div class="mobile-card-actions">
                <el-button size="small" circle @click="openTaskLogs(row)">
                  <LucideIcon name="ListOrdered" size="14" />
                </el-button>
                <el-button size="small" circle :disabled="!canEditTask(row)" @click="openEditTask(row)">
                  <LucideIcon name="Pencil" size="14" />
                </el-button>
                <el-button size="small" circle :disabled="row.status !== 'FAILED' || submitting.retry" @click="retryTask(row)">
                  <LucideIcon name="RotateCcw" size="14" />
                </el-button>
                <el-button size="small" circle :loading="submitting.skipVerification === row.id" :disabled="!canSkipVerification(row)" @click="skipVerification(row)">
                  <LucideIcon name="ShieldOff" size="14" />
                </el-button>
                <el-button size="small" circle class="btn-danger-light" :disabled="['SUCCESS', 'FAILED'].includes(row.status)" @click="cancelTask(row)">
                  <LucideIcon name="Square" size="14" />
                </el-button>
                <el-button size="small" circle class="btn-danger-light" @click="deleteTask(row)">
                  <LucideIcon name="Trash2" size="14" />
                </el-button>
              </div>
            </article>
          </div>

          <div class="pagination-wrapper">
            <el-pagination
              v-model:current-page="taskPage"
              v-model:page-size="taskPageSize"
              :page-sizes="[10, 20, 50]"
              :total="taskTotal"
              :layout="paginationLayout"
              :small="isMobile"
              :pager-count="isMobile ? 5 : 7"
              @size-change="fetchTasks"
              @current-change="fetchTasks"
            />
          </div>
        </div>
      </el-tab-pane>

      <el-tab-pane label="小说库" name="library">
        <div class="content-band">
          <div class="filter-grid library-filter-grid">
            <el-input class="library-search-input" v-model="novelQuery.keyword" clearable placeholder="标题、作者、简介或标签" @keyup.enter="searchNovels">
              <template #prefix><LucideIcon name="Search" size="16" /></template>
            </el-input>
            <el-select class="library-filter-select" v-model="novelQuery.siteCode" clearable placeholder="站点" @change="searchNovels">
              <el-option v-for="site in sites" :key="site.code" :label="site.name" :value="site.code" />
            </el-select>
            <el-select class="library-filter-select" v-model="novelQuery.category" clearable filterable placeholder="分类" @change="searchNovels">
              <el-option v-for="item in categories" :key="item" :label="item" :value="item" />
            </el-select>
            <el-select class="library-filter-select" v-model="novelQuery.tag" clearable filterable placeholder="标签" @change="searchNovels">
              <el-option v-for="tag in tags" :key="tag.id" :label="tag.name" :value="tag.name" />
            </el-select>
            <el-select class="library-filter-select" v-model="novelQuery.author" clearable filterable placeholder="作者" @change="searchNovels">
              <el-option v-for="item in authors" :key="item" :label="item" :value="item" />
            </el-select>
            <el-select class="library-filter-select library-filter-select--forum" v-model="novelQuery.forumId" clearable placeholder="SIS001版块" @change="searchNovels">
              <el-option label="文学作者区" value="322" />
              <el-option label="原创人生区" value="383" />
              <el-option label="长篇收藏区" value="334" />
            </el-select>
            <el-switch
              v-model="novelQuery.favorite"
              class="favorite-filter-switch"
              active-text="只看收藏"
              @change="searchNovels"
            />
            <el-button type="primary" @click="searchNovels">
              <LucideIcon name="Search" size="16" />搜索
            </el-button>
            <el-button :disabled="selectedNovels.length === 0" @click="openExportDialog">
              <LucideIcon name="Download" size="16" />导出
            </el-button>
            <el-button :disabled="selectedNovels.length === 0 || submitting.reparse" :loading="submitting.reparseBatch" @click="batchReparseSelected">
              <LucideIcon name="RefreshCw" size="16" />批量重解析
            </el-button>
            <el-button @click="openImportDialog">
              <LucideIcon name="Upload" size="16" />导入
            </el-button>
            <el-button :loading="submitting.readerPushAll" @click="pushAllToReader">
              <LucideIcon name="Send" size="16" />全部推送
            </el-button>
            <el-button class="btn-danger-light" :disabled="selectedNovels.length === 0 || submitting.deleteNovels" @click="deleteSelectedNovels">
              <LucideIcon name="Trash2" size="16" />批量删除
            </el-button>
          </div>

          <el-table
            :data="novels"
            class="vercel-table hidden-xs-only"
            v-loading="loading.novels"
            @selection-change="selectedNovels = $event"
          >
            <el-table-column type="selection" width="44" />
            <el-table-column label="收藏" width="70" align="center">
              <template #default="{ row }">
                <el-tooltip :content="row.favorite ? '取消收藏' : '收藏'" placement="top">
                  <el-button
                    size="small"
                    circle
                    class="favorite-button"
                    :class="{ active: row.favorite }"
                    :loading="submitting.favorite === row.id"
                    @click="toggleFavorite(row)"
                  >
                    <LucideIcon name="Heart" size="14" />
                  </el-button>
                </el-tooltip>
              </template>
            </el-table-column>
            <el-table-column prop="title" label="标题" min-width="220" show-overflow-tooltip />
            <el-table-column label="最新章节" min-width="180" show-overflow-tooltip>
              <template #default="{ row }">{{ formatLatestChapter(row.latestChapter) }}</template>
            </el-table-column>
            <el-table-column prop="author" label="作者" width="130" show-overflow-tooltip />
            <el-table-column label="站点" width="110">
              <template #default="{ row }">{{ getSiteName(row.siteCode) }}</template>
            </el-table-column>
            <el-table-column prop="category" label="分类" width="120" show-overflow-tooltip />
            <el-table-column label="标签" min-width="160">
              <template #default="{ row }">
                <div class="tag-list">
                  <span v-for="tag in (row.tags || []).slice(0, 3)" :key="tag" class="tag-pill">{{ tag }}</span>
                  <span v-if="(row.tags || []).length > 3" class="tag-pill muted">+{{ row.tags.length - 3 }}</span>
                </div>
              </template>
            </el-table-column>
            <el-table-column label="Reader" width="110">
              <template #default="{ row }">
                <span v-if="!readerStatusMap[row.id]" class="status-pill status-unknown">-</span>
                <span v-else class="status-pill" :class="readerStatusClass(readerStatusMap[row.id])">
                  {{ readerStatusLabel(readerStatusMap[row.id]) }}
                </span>
              </template>
            </el-table-column>
            <el-table-column prop="forumName" label="版块" width="120" show-overflow-tooltip />
            <el-table-column label="简介" min-width="240" show-overflow-tooltip>
              <template #default="{ row }">{{ row.intro || '-' }}</template>
            </el-table-column>
            <el-table-column label="更新" width="170">
              <template #default="{ row }">{{ formatTime(row.lastCrawledAt) }}</template>
            </el-table-column>
            <el-table-column label="操作" width="250" :fixed="operationColumnFixed">
              <template #default="{ row }">
                <div class="action-buttons">
                  <el-tooltip content="查看" placement="top">
                    <el-button size="small" circle @click="openNovelDetail(row)">
                      <LucideIcon name="Eye" size="14" />
                    </el-button>
                  </el-tooltip>
                  <el-tooltip content="阅读" placement="top">
                    <el-button size="small" circle @click="openNovelReader(row)">
                      <LucideIcon name="BookOpen" size="14" />
                    </el-button>
                  </el-tooltip>
                  <el-tooltip content="推送到 Reader" placement="top">
                    <el-button size="small" circle :loading="submitting.readerPush === row.id" @click="pushToReader(row)">
                      <LucideIcon name="Send" size="13" />
                    </el-button>
                  </el-tooltip>
                  <el-tooltip content="重爬整本" placement="top">
                    <el-button size="small" circle :loading="submitting.recrawl === row.id" @click="recrawlNovel(row)">
                      <LucideIcon name="RotateCw" size="14" />
                    </el-button>
                  </el-tooltip>
                  <el-tooltip content="删除" placement="top">
                    <el-button size="small" circle class="btn-danger-light" @click="deleteNovel(row)">
                      <LucideIcon name="Trash2" size="14" />
                    </el-button>
                  </el-tooltip>
                </div>
              </template>
            </el-table-column>
          </el-table>

          <div class="mobile-card-list hidden-sm-and-up" v-loading="loading.novels">
            <el-empty v-if="!loading.novels && novels.length === 0" description="暂无小说" />
            <article v-for="row in novels" :key="row.id" class="mobile-data-card mobile-novel-card">
              <div class="mobile-card-header">
                <el-checkbox :model-value="isNovelSelected(row)" @change="checked => toggleNovelSelection(row, checked)" />
                <div class="mobile-card-title">
                  <span>{{ row.title || '未命名小说' }}</span>
                  <small>{{ row.author || '未知作者' }} / {{ getSiteName(row.siteCode) }}</small>
                </div>
                <el-button
                  size="small"
                  circle
                  class="favorite-button"
                  :class="{ active: row.favorite }"
                  :loading="submitting.favorite === row.id"
                  @click="toggleFavorite(row)"
                >
                  <LucideIcon name="Heart" size="14" />
                </el-button>
              </div>

              <div class="mobile-info-grid">
                <div>
                  <span>最新章节</span>
                  <strong>{{ formatLatestChapter(row.latestChapter) }}</strong>
                </div>
                <div>
                  <span>分类</span>
                  <strong>{{ row.category || '-' }}</strong>
                </div>
                <div>
                  <span>Reader</span>
                  <strong>{{ readerStatusLabel(readerStatusMap[row.id]) }}</strong>
                </div>
                <div>
                  <span>更新</span>
                  <strong>{{ formatTime(row.lastCrawledAt) }}</strong>
                </div>
              </div>

              <div v-if="row.forumName || row.intro" class="mobile-card-text">
                <span>{{ row.forumName || '简介' }}</span>
                <strong>{{ row.intro || '-' }}</strong>
              </div>

              <div v-if="(row.tags || []).length" class="tag-list">
                <span v-for="tag in (row.tags || []).slice(0, 4)" :key="tag" class="tag-pill">{{ tag }}</span>
                <span v-if="(row.tags || []).length > 4" class="tag-pill muted">+{{ row.tags.length - 4 }}</span>
              </div>

              <div class="mobile-card-actions">
                <el-button size="small" circle @click="openNovelDetail(row)">
                  <LucideIcon name="Eye" size="14" />
                </el-button>
                <el-button size="small" circle @click="openNovelReader(row)">
                  <LucideIcon name="BookOpen" size="14" />
                </el-button>
                <el-button size="small" circle :loading="submitting.readerPush === row.id" @click="pushToReader(row)">
                  <LucideIcon name="Send" size="13" />
                </el-button>
                <el-button size="small" circle :loading="submitting.recrawl === row.id" @click="recrawlNovel(row)">
                  <LucideIcon name="RotateCw" size="14" />
                </el-button>
                <el-button size="small" circle class="btn-danger-light" @click="deleteNovel(row)">
                  <LucideIcon name="Trash2" size="14" />
                </el-button>
              </div>
            </article>
          </div>

          <div class="pagination-wrapper">
            <el-pagination
              v-model:current-page="novelPage"
              v-model:page-size="novelPageSize"
              :page-sizes="[10, 20, 50]"
              :total="novelTotal"
              :layout="paginationLayout"
              :small="isMobile"
              :pager-count="isMobile ? 5 : 7"
              @size-change="fetchNovels"
              @current-change="fetchNovels"
            />
          </div>
        </div>
      </el-tab-pane>

      <el-tab-pane label="采集规则" name="rules">
        <div class="content-band">
          <div class="band-header">
            <h3>章节与正文规则</h3>
            <div class="toolbar-actions">
              <el-button @click="fetchRules" :loading="loading.rules">
                <LucideIcon name="RefreshCw" size="16" />刷新
              </el-button>
              <el-button @click="exportRules">
                <LucideIcon name="Download" size="16" />导出
              </el-button>
              <el-upload :show-file-list="false" accept="application/json,.json" :before-upload="importRules">
                <el-button>
                  <LucideIcon name="Upload" size="16" />导入
                </el-button>
              </el-upload>
              <el-button type="primary" @click="openRuleDialog()">
                <LucideIcon name="Plus" size="16" />新增规则
              </el-button>
            </div>
          </div>

          <div class="rule-toolbar">
            <el-radio-group v-model="ruleType" size="small" @change="fetchRules">
              <el-radio-button v-for="item in ruleTypeOptions" :key="item.value" :label="item.value">
                {{ item.label }}
              </el-radio-button>
            </el-radio-group>
          </div>

          <el-table :data="rules" class="vercel-table hidden-xs-only" v-loading="loading.rules">
            <el-table-column label="启用" width="76">
              <template #default="{ row }">
                <el-switch :model-value="ruleEnabled(row)" @change="toggleRule(row, $event)" />
              </template>
            </el-table-column>
            <el-table-column prop="name" label="名称" min-width="180" show-overflow-tooltip />
            <el-table-column label="排序" width="90">
              <template #default="{ row }">{{ ruleOrder(row) }}</template>
            </el-table-column>
            <el-table-column label="规则" min-width="360" show-overflow-tooltip>
              <template #default="{ row }">
                <span class="mono-text">{{ rulePattern(row) || '-' }}</span>
              </template>
            </el-table-column>
            <el-table-column v-if="ruleType === 'replace'" label="替换为" min-width="140" show-overflow-tooltip>
              <template #default="{ row }">{{ row.replacement || '空' }}</template>
            </el-table-column>
            <el-table-column v-if="ruleType === 'toc'" prop="example" label="示例" min-width="180" show-overflow-tooltip />
            <el-table-column label="操作" width="130" :fixed="operationColumnFixed">
              <template #default="{ row }">
                <div class="action-buttons">
                  <el-tooltip content="编辑" placement="top">
                    <el-button size="small" circle @click="openRuleDialog(row)">
                      <LucideIcon name="Pencil" size="14" />
                    </el-button>
                  </el-tooltip>
                  <el-tooltip content="删除" placement="top">
                    <el-button size="small" circle class="btn-danger-light" @click="deleteRule(row)">
                      <LucideIcon name="Trash2" size="14" />
                    </el-button>
                  </el-tooltip>
                </div>
              </template>
            </el-table-column>
          </el-table>

          <div class="mobile-card-list hidden-sm-and-up" v-loading="loading.rules">
            <el-empty v-if="!loading.rules && rules.length === 0" description="暂无采集规则" />
            <article v-for="row in rules" :key="row.id" class="mobile-data-card">
              <div class="mobile-card-header">
                <div class="mobile-card-title">
                  <span>{{ row.name || `规则 #${row.id}` }}</span>
                  <small>{{ ruleType === 'replace' ? '正文替换' : '章节目录' }} / 排序 {{ ruleOrder(row) }}</small>
                </div>
                <el-switch :model-value="ruleEnabled(row)" @change="toggleRule(row, $event)" />
              </div>

              <div class="mobile-card-text">
                <span>规则</span>
                <strong class="mono-text">{{ rulePattern(row) || '-' }}</strong>
              </div>
              <div v-if="ruleType === 'replace'" class="mobile-card-text">
                <span>替换为</span>
                <strong>{{ row.replacement || '空' }}</strong>
              </div>
              <div v-if="ruleType === 'toc'" class="mobile-card-text">
                <span>示例</span>
                <strong>{{ row.example || '-' }}</strong>
              </div>

              <div class="mobile-card-actions">
                <el-button size="small" circle @click="openRuleDialog(row)">
                  <LucideIcon name="Pencil" size="14" />
                </el-button>
                <el-button size="small" circle class="btn-danger-light" @click="deleteRule(row)">
                  <LucideIcon name="Trash2" size="14" />
                </el-button>
              </div>
            </article>
          </div>
        </div>
      </el-tab-pane>

      <el-tab-pane label="站点设置" name="settings">
        <div class="settings-layout">
          <div class="content-band">
            <div class="band-header">
              <h3>站点配置</h3>
              <el-button @click="fetchSites">
                <LucideIcon name="RefreshCw" size="16" />刷新
              </el-button>
            </div>
            <el-table :data="sites" class="vercel-table hidden-xs-only">
              <el-table-column prop="code" label="代码" width="100" />
              <el-table-column prop="name" label="名称" width="160" />
              <el-table-column prop="baseUrl" label="基础地址" min-width="220" show-overflow-tooltip />
              <el-table-column prop="adapter" label="适配器" width="220" />
              <el-table-column label="启用" width="90">
                <template #default="{ row }">
                  <el-switch v-model="row.enabled" @change="updateSite(row)" />
                </template>
              </el-table-column>
            </el-table>
            <div class="mobile-card-list hidden-sm-and-up">
              <el-empty v-if="sites.length === 0" description="暂无站点配置" />
              <article v-for="row in sites" :key="row.code" class="mobile-data-card">
                <div class="mobile-card-header">
                  <div class="mobile-card-title">
                    <span>{{ row.name || row.code }}</span>
                    <small>{{ row.code }}</small>
                  </div>
                  <el-switch v-model="row.enabled" @change="updateSite(row)" />
                </div>
                <div class="mobile-card-text">
                  <span>基础地址</span>
                  <strong>{{ row.baseUrl || '-' }}</strong>
                </div>
                <div class="mobile-card-text">
                  <span>适配器</span>
                  <strong>{{ row.adapter || '-' }}</strong>
                </div>
              </article>
            </div>
          </div>

          <div class="content-band">
            <div class="band-header">
              <h3>代理配置</h3>
              <el-button type="primary" @click="openProxyDialog">
                <LucideIcon name="Plus" size="16" />新增代理
              </el-button>
            </div>
            <el-table :data="proxies" class="vercel-table hidden-xs-only">
              <el-table-column prop="name" label="名称" min-width="130" />
              <el-table-column prop="type" label="类型" width="90" />
              <el-table-column label="地址" min-width="180">
                <template #default="{ row }"><span class="mono-text">{{ row.host }}:{{ row.port }}</span></template>
              </el-table-column>
              <el-table-column prop="siteScope" label="站点" width="100" />
              <el-table-column label="启用" width="80">
                <template #default="{ row }">{{ row.enabled ? '是' : '否' }}</template>
              </el-table-column>
              <el-table-column prop="lastTestResult" label="测试" width="140" />
              <el-table-column label="操作" width="90">
                <template #default="{ row }">
                  <el-button size="small" @click="testProxy(row)">测试</el-button>
                </template>
              </el-table-column>
            </el-table>
            <div class="mobile-card-list hidden-sm-and-up">
              <el-empty v-if="proxies.length === 0" description="暂无代理配置" />
              <article v-for="row in proxies" :key="row.id" class="mobile-data-card">
                <div class="mobile-card-header">
                  <div class="mobile-card-title">
                    <span>{{ row.name || `代理 #${row.id}` }}</span>
                    <small>{{ row.type || 'HTTP' }} / {{ row.siteScope || 'all' }}</small>
                  </div>
                  <span class="status-pill" :class="row.enabled ? 'status-success' : 'status-disabled'">{{ row.enabled ? '启用' : '停用' }}</span>
                </div>
                <div class="mobile-card-text">
                  <span>地址</span>
                  <strong class="mono-text">{{ row.host }}:{{ row.port }}</strong>
                </div>
                <div class="mobile-card-text">
                  <span>测试</span>
                  <strong>{{ row.lastTestResult || '-' }}</strong>
                </div>
                <div class="mobile-card-actions">
                  <el-button size="small" @click="testProxy(row)">测试</el-button>
                </div>
              </article>
            </div>
          </div>

          <div class="content-band">
            <div class="band-header">
              <h3>浏览器会话</h3>
              <el-button @click="fetchSessions">
                <LucideIcon name="RefreshCw" size="16" />刷新
              </el-button>
            </div>
            <el-table :data="sessions" class="vercel-table hidden-xs-only">
              <el-table-column prop="siteCode" label="站点" width="100" />
              <el-table-column prop="profileId" label="Profile" min-width="160" />
              <el-table-column prop="status" label="状态" width="100" />
              <el-table-column prop="userAgent" label="User-Agent" min-width="240" show-overflow-tooltip />
              <el-table-column label="同步时间" width="170">
                <template #default="{ row }">{{ formatTime(row.lastSyncedAt) }}</template>
              </el-table-column>
              <el-table-column label="操作" width="150">
                <template #default="{ row }">
                  <el-button size="small" @click="testSession(row)">测试</el-button>
                  <el-button size="small" class="btn-danger-light" @click="revokeSession(row)">撤销</el-button>
                </template>
              </el-table-column>
            </el-table>
            <div class="mobile-card-list hidden-sm-and-up">
              <el-empty v-if="sessions.length === 0" description="暂无浏览器会话" />
              <article v-for="row in sessions" :key="row.id || `${row.siteCode}-${row.profileId}`" class="mobile-data-card">
                <div class="mobile-card-header">
                  <div class="mobile-card-title">
                    <span>{{ row.profileId || '-' }}</span>
                    <small>{{ row.siteCode || '-' }}</small>
                  </div>
                  <span class="status-pill status-pending">{{ row.status || '-' }}</span>
                </div>
                <div class="mobile-card-text">
                  <span>User-Agent</span>
                  <strong>{{ row.userAgent || '-' }}</strong>
                </div>
                <div class="mobile-card-text">
                  <span>同步时间</span>
                  <strong>{{ formatTime(row.lastSyncedAt) }}</strong>
                </div>
                <div class="mobile-card-actions">
                  <el-button size="small" @click="testSession(row)">测试</el-button>
                  <el-button size="small" class="btn-danger-light" @click="revokeSession(row)">撤销</el-button>
                </div>
              </article>
            </div>
          </div>

          <div class="content-band">
            <div class="band-header">
              <h3>Reader 联动</h3>
              <div class="toolbar-actions">
                <el-button @click="fetchReaderConfig" :loading="loading.readerConfig">
                  <LucideIcon name="RefreshCw" size="16" />刷新
                </el-button>
                <el-button @click="testReaderConnection" :loading="submitting.readerTest">
                  <LucideIcon name="Wifi" size="16" />测试连接
                </el-button>
                <el-button @click="importReaderBookSource" :loading="submitting.readerImport" :disabled="!readerConfig.enabled">
                  <LucideIcon name="Upload" size="16" />导入书源
                </el-button>
                <el-button type="primary" @click="saveReaderConfig" :loading="submitting.readerSave">
                  <LucideIcon name="Save" size="16" />保存配置
                </el-button>
              </div>
            </div>
            <el-form :model="readerConfig" label-position="top" class="reader-form">
              <div class="form-grid">
                <el-form-item label="启用 Reader 推送">
                  <el-switch v-model="readerConfig.enabled" active-text="启用" inactive-text="关闭" />
                </el-form-item>
                <el-form-item label="书源状态">
                  <span class="status-pill" :class="readerBookSourceClass">{{ readerBookSourceLabel }}</span>
                </el-form-item>
                <el-form-item label="Reader 服务地址" class="wide">
                  <el-input v-model="readerConfig.readerBaseUrl" placeholder="http://<server-ip>:8080" />
                </el-form-item>
                <el-form-item label="API 前缀">
                  <el-input v-model="readerConfig.apiPrefix" placeholder="/reader3" />
                </el-form-item>
                <el-form-item label="本系统公网地址">
                  <el-input v-model="readerConfig.backendPublicBaseUrl" placeholder="http://<server-ip>:8080" />
                </el-form-item>
                <el-form-item label="书源名称">
                  <el-input v-model="readerConfig.bookSourceName" placeholder="File Sync System 小说书源" />
                </el-form-item>
                <el-form-item label="鉴权模式">
                  <el-select v-model="readerConfig.authMode" style="width: 100%">
                    <el-option label="无鉴权" value="NONE" />
                    <el-option label="用户名密码" value="BASIC" />
                    <el-option label="自定义 Header" value="HEADER" />
                  </el-select>
                </el-form-item>
                <el-form-item v-if="readerConfig.authMode === 'BASIC'" label="用户名">
                  <el-input v-model="readerConfig.username" />
                </el-form-item>
                <el-form-item v-if="readerConfig.authMode === 'BASIC'" label="密码">
                  <el-input v-model="readerConfig.encryptedPassword" type="password" show-password />
                </el-form-item>
                <el-form-item v-if="readerConfig.authMode === 'HEADER'" label="自定义 Header" class="wide">
                  <el-input v-model="readerConfig.customHeader" placeholder="Authorization: Bearer xxx" />
                </el-form-item>
                <el-form-item label="新增小说自动推送">
                  <el-switch v-model="readerConfig.autoPushNewNovel" />
                </el-form-item>
                <el-form-item label="章节更新自动推送">
                  <el-switch v-model="readerConfig.autoPushChapterUpdate" />
                </el-form-item>
                <el-form-item label="自动导入书源">
                  <el-switch v-model="readerConfig.autoImportBookSource" />
                </el-form-item>
              </div>
              <div v-if="readerTestResultLabel" class="reader-test-result" :class="readerTestResultClass">
                {{ readerTestResultLabel }}
              </div>
            </el-form>
          </div>
        </div>
      </el-tab-pane>
    </el-tabs>

    <el-dialog v-model="taskDialogVisible" :title="editingTaskId ? '编辑采集任务' : '新建采集任务'" :width="dialogWidth('720px')" class="task-dialog" destroy-on-close>
      <el-form ref="taskFormRef" :model="taskForm" :rules="taskRules" label-position="top">
        <div class="form-grid">
          <el-form-item label="站点" prop="siteCode">
            <el-select v-model="taskForm.siteCode" style="width: 100%" @change="onTaskSiteChange">
              <el-option v-for="site in sites" :key="site.code" :label="site.name" :value="site.code" />
            </el-select>
          </el-form-item>
          <el-form-item label="任务类型">
            <el-select v-model="taskForm.taskType" style="width: 100%">
              <el-option label="列表采集" value="CRAWL_LIST" />
              <el-option label="详情采集" value="CRAWL_DETAIL" />
            </el-select>
          </el-form-item>
          <el-form-item label="起始地址" class="wide">
            <el-input v-model="taskForm.startUrl" placeholder="留空使用站点默认入口" />
          </el-form-item>
          <el-form-item label="页数上限">
            <el-input-number
              v-model="taskForm.maxPages"
              :min="1"
              :max="500"
              :disabled="supportsListRange && taskForm.fetchAllPages"
              style="width: 100%"
            />
          </el-form-item>
          <el-form-item label="浏览器 Profile">
            <el-input v-model="taskForm.browserProfileId" placeholder="例如 uaa-main" />
          </el-form-item>
          <el-form-item label="代理模式">
            <el-select v-model="taskForm.proxyMode" style="width: 100%" @change="onProxyModeChange">
              <el-option label="跟随站点默认" value="SITE_DEFAULT" />
              <el-option label="指定代理" value="SELECTED" />
              <el-option label="不使用代理" value="NONE" />
              <el-option label="环境变量兜底" value="ENV_FALLBACK" />
            </el-select>
          </el-form-item>
          <el-form-item v-if="taskForm.proxyMode === 'SELECTED'" label="任务代理">
            <el-select v-model="taskForm.proxyId" clearable filterable style="width: 100%">
              <el-option
                v-for="proxy in taskProxyOptions"
                :key="proxy.id"
                :label="proxyOptionLabel(proxy)"
                :value="proxy.id"
              />
            </el-select>
          </el-form-item>
        </div>

        <div v-if="taskForm.siteCode === 'sis001'" class="form-section">
          <div class="section-title">SIS001 参数</div>
          <el-form-item label="版块">
            <el-checkbox-group v-model="taskForm.filters.forumIds">
              <el-checkbox label="322">文学作者区</el-checkbox>
              <el-checkbox label="383">原创人生区</el-checkbox>
              <el-checkbox label="334">长篇收藏区</el-checkbox>
            </el-checkbox-group>
          </el-form-item>
          <el-form-item label="抓取置顶帖">
            <el-switch v-model="taskForm.filters.includeSticky" active-text="包含" inactive-text="跳过" />
          </el-form-item>
        </div>

        <div v-if="supportsListRange" class="form-section">
          <div class="section-title">采集策略</div>
          <el-form-item label="列表页范围">
            <el-switch v-model="taskForm.fetchAllPages" active-text="全部" inactive-text="按上限" />
          </el-form-item>
          <el-form-item label="跳过未更新正文">
            <el-switch v-model="taskForm.skipUnchangedByListUpdatedAt" active-text="开启" inactive-text="关闭" />
          </el-form-item>
        </div>

        <div class="form-section">
          <div class="section-title">CDP 自动恢复</div>
          <div class="form-grid">
            <el-form-item label="启用恢复">
              <el-switch v-model="taskForm.cdpRecoveryEnabled" active-text="启用" inactive-text="关闭" />
            </el-form-item>
            <el-form-item label="最大重启次数">
              <el-input-number v-model="taskForm.cdpRecoveryMaxAttempts" :min="0" :max="5" style="width: 100%" />
            </el-form-item>
            <el-form-item label="重启等待秒数">
              <el-input-number v-model="taskForm.cdpRecoveryRestartWaitSeconds" :min="0" :max="60" style="width: 100%" />
            </el-form-item>
            <el-form-item label="失败退避秒数">
              <el-input-number v-model="taskForm.cdpRecoveryBackoffSeconds" :min="0" :max="60" style="width: 100%" />
            </el-form-item>
          </div>
        </div>

        <div class="form-section">
          <div class="section-title">定时执行</div>
          <el-form-item label="启用定时">
            <el-switch v-model="taskForm.scheduleEnabled" active-text="启用" inactive-text="仅执行一次" />
          </el-form-item>
          <el-form-item label="Cron 表达式" v-if="taskForm.scheduleEnabled">
            <div class="cron-row">
              <el-input v-model="taskForm.cronExpression" placeholder="0 0 2 * * ?" style="flex:1" />
              <el-button-group size="small">
                <el-button :type="taskForm.cronExpression === '0 0 * * * ?' ? 'primary' : ''" @click="taskForm.cronExpression = '0 0 * * * ?'">每小时</el-button>
                <el-button :type="taskForm.cronExpression === '0 0 2 * * ?' ? 'primary' : ''" @click="taskForm.cronExpression = '0 0 2 * * ?'">每天</el-button>
                <el-button :type="taskForm.cronExpression === '0 0 2 ? * SUN' ? 'primary' : ''" @click="taskForm.cronExpression = '0 0 2 ? * SUN'">每周</el-button>
              </el-button-group>
            </div>
            <span class="cron-hint">Quartz cron 格式：秒 分 时 日 月 周</span>
          </el-form-item>
        </div>
      </el-form>
      <template #footer>
        <el-button @click="taskDialogVisible = false">取消</el-button>
        <el-button type="primary" @click="submitTask" :loading="submitting.task">{{ editingTaskId ? '保存' : '创建' }}</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="proxyDialogVisible" title="代理配置" :width="dialogWidth('520px')">
      <el-form :model="proxyForm" label-position="top">
        <el-form-item label="名称"><el-input v-model="proxyForm.name" /></el-form-item>
        <div class="form-grid">
          <el-form-item label="类型">
            <el-select v-model="proxyForm.type" style="width: 100%">
              <el-option label="HTTP" value="HTTP" />
              <el-option label="HTTPS" value="HTTPS" />
              <el-option label="SOCKS5" value="SOCKS5" />
            </el-select>
          </el-form-item>
          <el-form-item label="站点范围">
            <el-select v-model="proxyForm.siteScope" style="width: 100%">
              <el-option label="全部" value="all" />
              <el-option label="UAA" value="uaa" />
              <el-option label="SIS001" value="sis001" />
            </el-select>
          </el-form-item>
          <el-form-item label="Host"><el-input v-model="proxyForm.host" /></el-form-item>
          <el-form-item label="Port"><el-input-number v-model="proxyForm.port" :min="1" :max="65535" style="width: 100%" /></el-form-item>
          <el-form-item label="用户名"><el-input v-model="proxyForm.username" /></el-form-item>
          <el-form-item label="密码"><el-input v-model="proxyForm.encryptedPassword" type="password" show-password /></el-form-item>
        </div>
        <el-form-item label="启用"><el-switch v-model="proxyForm.enabled" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="proxyDialogVisible = false">取消</el-button>
        <el-button type="primary" @click="submitProxy">保存</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="logsDialogVisible" :title="currentLogTask ? `任务 #${currentLogTask.id} 日志` : '任务日志'" :width="dialogWidth('860px')">
      <div class="logs-toolbar">
        <div class="logs-summary">
          <span v-if="currentLogTask">状态：{{ getStatusLabel(currentLogTask.status) }}</span>
          <span v-if="currentLogTask">阶段：{{ getPhaseLabel(currentLogTask.phase) }}</span>
          <span v-if="currentLogTask?.failedCount">失败：{{ currentLogTask.failedCount }}</span>
          <span v-if="currentLogTask?.errorMessage" class="log-error">{{ currentLogTask.errorMessage }}</span>
        </div>
        <div class="logs-actions">
          <el-radio-group v-model="logFilter" size="small">
            <el-radio-button label="all">全部</el-radio-button>
            <el-radio-button label="failed">失败相关</el-radio-button>
          </el-radio-group>
          <el-button v-if="currentLogTask?.status === 'FAILED'" type="primary" size="small" :loading="submitting.retry" @click="retryTask(currentLogTask)">
            <LucideIcon name="RotateCcw" size="14" />重试任务
          </el-button>
          <el-button v-if="canSkipVerification(currentLogTask)" size="small" :loading="submitting.skipVerification === currentLogTask.id" @click="skipVerification(currentLogTask)">
            <LucideIcon name="ShieldOff" size="14" />跳过验证
          </el-button>
        </div>
      </div>
      <el-empty v-if="!loading.logs && filteredTaskLogs.length === 0" description="暂无匹配日志" />
      <el-table v-else :data="filteredTaskLogs" class="vercel-table" max-height="420" v-loading="loading.logs">
        <el-table-column label="时间" width="170"><template #default="{ row }">{{ formatTime(row.time) }}</template></el-table-column>
        <el-table-column prop="level" label="级别" width="90" />
        <el-table-column prop="phase" label="阶段" width="130" />
        <el-table-column prop="message" label="消息" min-width="220" show-overflow-tooltip />
        <el-table-column prop="currentUrl" label="URL" min-width="220" show-overflow-tooltip />
      </el-table>
    </el-dialog>

    <el-dialog v-model="exportDialogVisible" title="导出小说" :width="dialogWidth('420px')">
      <el-form label-position="top">
        <el-form-item label="已选择">
          <span>{{ selectedNovels.length }} 本小说</span>
        </el-form-item>
        <el-form-item label="格式">
          <el-select v-model="exportForm.format" style="width: 100%">
            <el-option label="Markdown" value="MARKDOWN" />
            <el-option label="TXT" value="TXT" />
            <el-option label="HTML" value="HTML" />
            <el-option label="EPUB" value="EPUB" />
            <el-option label="JSON" value="JSON" />
          </el-select>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="exportDialogVisible = false">取消</el-button>
        <el-button type="primary" @click="submitExport" :loading="submitting.export">导出</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="importDialogVisible" title="导入小说" :width="dialogWidth('620px')" destroy-on-close>
      <el-upload
        drag
        multiple
        :auto-upload="false"
        :file-list="importFiles"
        accept=".txt,.md,.markdown,.json,text/plain,application/json"
        :on-change="onImportFileChange"
        :on-remove="onImportFileRemove"
      >
        <LucideIcon name="UploadCloud" size="28" />
        <div class="el-upload__text">小说文件</div>
      </el-upload>
      <div v-if="importResult" class="import-result">
        <div class="import-summary">
          共 {{ importResult.totalCount || 0 }} 本，成功 {{ importResult.successCount || 0 }} 本，失败 {{ importResult.failedCount || 0 }} 本
        </div>
        <div class="import-result-list">
          <div v-for="(item, index) in importResult.items || []" :key="`${index}-${item.fileName}-${item.title}`" class="import-result-item">
            <span class="status-pill" :class="item.success ? 'status-success' : 'status-failed'">
              {{ item.success ? '成功' : '失败' }}
            </span>
            <span class="import-result-title">{{ item.title || item.fileName }}</span>
            <span class="import-result-message">{{ item.message }}</span>
          </div>
        </div>
      </div>
      <template #footer>
        <el-button @click="importDialogVisible = false">关闭</el-button>
        <el-button type="primary" :loading="submitting.importNovels" :disabled="importFiles.length === 0" @click="submitImport">
          导入
        </el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="ruleDialogVisible" :title="editingRuleId ? '编辑采集规则' : '新增采集规则'" :width="dialogWidth('720px')" destroy-on-close>
      <el-form :model="ruleForm" label-position="top">
        <div class="form-grid">
          <el-form-item label="名称">
            <el-input v-model="ruleForm.name" />
          </el-form-item>
          <el-form-item label="启用">
            <el-switch v-model="ruleForm.enabled" active-text="启用" inactive-text="停用" />
          </el-form-item>
          <el-form-item :label="ruleType === 'replace' ? '排序' : '序号'">
            <el-input-number v-model="ruleForm.order" :min="-1000" :max="10000" style="width: 100%" />
          </el-form-item>
          <el-form-item v-if="ruleType === 'replace'" label="替换文本">
            <el-input v-model="ruleForm.replacement" placeholder="留空表示删除匹配内容" />
          </el-form-item>
          <el-form-item v-if="ruleType === 'toc'" label="示例" class="wide">
            <el-input v-model="ruleForm.example" />
          </el-form-item>
          <el-form-item label="正则规则" class="wide">
            <el-input v-model="ruleForm.pattern" type="textarea" :rows="5" />
          </el-form-item>
        </div>
      </el-form>
      <template #footer>
        <el-button @click="ruleDialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="submitting.rule" @click="submitRule">保存</el-button>
      </template>
    </el-dialog>

    <el-drawer v-model="detailDrawerVisible" :size="isMobile ? '100%' : '72%'" class="novel-detail-drawer">
      <template #header>
        <div class="drawer-title">
          <h3>{{ currentNovel?.title || '小说详情' }}</h3>
          <div class="drawer-links">
            <a v-if="currentNovel?.sourceUrl" :href="currentNovel.sourceUrl" target="_blank" rel="noreferrer">源站链接</a>
            <el-button
              v-if="currentNovel"
              size="small"
              class="favorite-button"
              :class="{ active: currentNovel.favorite }"
              :loading="submitting.favorite === currentNovel.id"
              @click="toggleFavorite(currentNovel)"
            >
              <LucideIcon name="Heart" size="14" />{{ currentNovel.favorite ? '已收藏' : '收藏' }}
            </el-button>
            <el-button v-if="currentNovel" size="small" :loading="submitting.recrawl === currentNovel.id" @click="recrawlNovel(currentNovel)">
              <LucideIcon name="RotateCw" size="14" />重爬整本
            </el-button>
            <el-button v-if="currentNovel" size="small" :loading="submitting.reparse === currentNovel.id" @click="confirmReparseNovel(currentNovel)">
              <LucideIcon name="RefreshCw" size="14" />重解析
            </el-button>
            <el-button v-if="currentNovel" size="small" :loading="submitting.reparsePreview === currentNovel.id" @click="previewReparseNovel(currentNovel)">
              <LucideIcon name="FileSearch" size="14" />预览
            </el-button>
          </div>
        </div>
      </template>
      <div v-if="currentNovel" class="novel-detail">
        <div class="novel-detail-header">
          <img v-if="coverSrc" :src="coverSrc" class="novel-cover-img" alt="封面" />
          <div class="novel-detail-meta">
            <div class="meta-row">
              <span>作者：{{ currentNovel.author || '-' }}</span>
              <span>分类：{{ currentNovel.category || '-' }}</span>
              <span>来源：{{ getSiteName(currentNovel.siteCode) }}</span>
              <span v-if="currentNovel.forumName">版块：{{ currentNovel.forumName }}</span>
              <span v-if="currentNovel.wordCount">字数：{{ currentNovel.wordCount.toLocaleString() }}</span>
              <span v-if="currentNovel.chapterCount > 0">章节：{{ currentNovel.chapterCount }} 章</span>
            </div>
          <div class="tag-list detail-tags">
            <span v-for="tag in currentNovel.tags || []" :key="tag" class="tag-pill">{{ tag }}</span>
          </div>
          </div>
        </div>
        <section>
          <h4>简介</h4>
          <p>{{ currentNovel.intro || '暂无简介' }}</p>
        </section>
        <div class="reader-layout">
          <aside class="chapter-sidebar">
            <div class="chapter-sidebar-header">
              <h4>章节</h4>
              <span>{{ filteredChapters.length }} / {{ chapters.length }} 章</span>
            </div>
            <div v-if="chapters.length > 20" class="chapter-search">
              <el-input v-model="chapterSearch" size="small" clearable placeholder="搜索章节标题或序号..." />
            </div>
            <el-empty v-if="!loading.chapters && chapters.length === 0" description="暂无章节" />
            <el-empty v-else-if="!loading.chapters && chapters.length > 0 && filteredChapters.length === 0" description="无匹配章节" />
            <div v-else class="chapter-list" v-loading="loading.chapters">
              <button
                v-for="chapter in filteredChapters"
                :key="chapter.id"
                class="chapter-item"
                :class="{ active: currentChapter?.id === chapter.id }"
                @click="openChapter(chapter)"
              >
                <span>{{ formatLatestChapter(chapter) }}</span>
              </button>
            </div>
          </aside>
          <section class="reader-panel">
            <div class="reader-header">
              <h4>{{ currentChapter?.title || '整本正文' }}</h4>
              <div class="toolbar-actions">
                <el-button size="small" @click="showWholeNovel" :loading="loading.chapterContent && !currentChapter">
                  <LucideIcon name="BookOpen" size="14" />整本
                </el-button>
                <el-switch
                  v-model="readerOptions.applyContentRules"
                  size="small"
                  active-text="替换规则"
                  @change="reloadCurrentChapter"
                />
                <el-button
                  v-if="currentChapter"
                  size="small"
                  :loading="submitting.reparseChapter === currentChapter.id"
                  @click="confirmReparseChapter(currentChapter)"
                >
                  <LucideIcon name="RefreshCw" size="14" />重解析章节
                </el-button>
                <el-button
                  v-if="currentChapter"
                  size="small"
                  :loading="submitting.reparsePreview === currentChapter.id"
                  @click="previewReparseChapter(currentChapter)"
                >
                  <LucideIcon name="FileSearch" size="14" />预览
                </el-button>
                <el-button
                  v-if="currentChapter"
                  size="small"
                  :loading="submitting.recrawlChapter === currentChapter.id"
                  @click="recrawlChapter(currentChapter)"
                >
                  <LucideIcon name="RotateCw" size="14" />重爬章节
                </el-button>
              </div>
            </div>
            <div class="reader-content" v-loading="loading.chapterContent">
              <el-empty v-if="!loading.chapterContent && !readerText" description="点击左侧章节开始阅读" />
              <template v-else>{{ readerText }}</template>
            </div>
          </section>
        </div>
      </div>
    </el-drawer>

    <el-dialog v-model="reparsePreviewVisible" title="重解析预览" :width="dialogWidth('620px')">
      <div v-if="reparsePreviewResult" class="reparse-preview">
        <div class="mobile-info-grid">
          <div><span>变更</span><strong>{{ reparsePreviewResult.changed ? '有变化' : '无变化' }}</strong></div>
          <div><span>字数</span><strong>{{ reparsePreviewResult.oldWordCount || 0 }} → {{ reparsePreviewResult.newWordCount || 0 }}</strong></div>
          <div><span>旧 Hash</span><strong>{{ shortHash(reparsePreviewResult.oldContentHash) }}</strong></div>
          <div><span>新 Hash</span><strong>{{ shortHash(reparsePreviewResult.newContentHash) }}</strong></div>
        </div>
        <div v-if="(reparsePreviewResult.warnings || []).length" class="reparse-warnings">
          <span v-for="warning in reparsePreviewResult.warnings" :key="warning">{{ warning }}</span>
        </div>
      </div>
      <template #footer>
        <el-button @click="reparsePreviewVisible = false">关闭</el-button>
        <el-button type="primary" :disabled="!reparsePreviewTarget" :loading="submitting.reparsePreviewSave" @click="applyPreviewReparse">
          执行重解析
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { computed, onMounted, onUnmounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import LucideIcon from '@/components/LucideIcon'
import { crawlerApi, novelsApi, readerApi } from '@/api/crawler'

const router = useRouter()
const MOBILE_MEDIA_QUERY = '(max-width: 768px)'
const activeTab = ref('tasks')
const sites = ref([])
const tasks = ref([])
const novels = ref([])
const tags = ref([])
const categories = ref([])
const authors = ref([])
const proxies = ref([])
const sessions = ref([])
const selectedNovels = ref([])
const isMobile = ref(typeof window !== 'undefined' && window.matchMedia(MOBILE_MEDIA_QUERY).matches)
const taskLogs = ref([])
const rules = ref([])
const chapters = ref([])
const currentNovel = ref(null)
const currentChapter = ref(null)
const chapterSearch = ref('')
const currentLogTask = ref(null)
const logFilter = ref('all')
const ruleType = ref('replace')
const editingRuleId = ref(null)
const editingTaskId = ref(null)
const importFiles = ref([])
const importResult = ref(null)
const reparsePreviewVisible = ref(false)
const reparsePreviewResult = ref(null)
const reparsePreviewTarget = ref(null)
const readerOptions = reactive({ applyContentRules: false })

const loading = reactive({ tasks: false, novels: false, logs: false, rules: false, chapters: false, chapterContent: false, readerConfig: false })
const submitting = reactive({ task: false, export: false, importNovels: false, retry: false, deleteNovels: false, recrawl: null, recrawlChapter: null, reparse: null, reparseChapter: null, reparseBatch: false, reparsePreview: null, reparsePreviewSave: false, rule: false, readerSave: false, readerTest: false, readerImport: false, readerPush: null, readerPushAll: false, skipVerification: null, favorite: null })

const taskQuery = reactive({ siteCode: '', status: '' })
const taskPage = ref(1)
const taskPageSize = ref(20)
const taskTotal = ref(0)

const novelQuery = reactive({ keyword: '', siteCode: '', category: '', tag: '', author: '', forumId: '', favorite: false })
const novelPage = ref(1)
const novelPageSize = ref(20)
const novelTotal = ref(0)

const taskDialogVisible = ref(false)
const proxyDialogVisible = ref(false)
const logsDialogVisible = ref(false)
const exportDialogVisible = ref(false)
const importDialogVisible = ref(false)
const detailDrawerVisible = ref(false)
const ruleDialogVisible = ref(false)
const taskFormRef = ref(null)
let pollTimer = null

const taskForm = reactive({
  siteCode: 'uaa',
  taskType: 'CRAWL_LIST',
  startUrl: '',
  maxPages: 1,
  fetchAllPages: false,
  skipUnchangedByListUpdatedAt: true,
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

const exportForm = reactive({ format: 'MARKDOWN' })
const readerConfig = reactive({
  enabled: false, readerBaseUrl: '', apiPrefix: '/reader3', backendPublicBaseUrl: '',
  bookSourceName: 'File Sync System 小说书源', bookSourceStatus: 'NOT_IMPORTED',
  authMode: 'NONE', username: '', encryptedPassword: '', customHeader: '',
  autoPushNewNovel: true, autoPushChapterUpdate: true, autoImportBookSource: true,
  lastTestResult: ''
})
const readerStatusMap = reactive({})
const ruleForm = reactive({
  name: '',
  enabled: true,
  order: 0,
  pattern: '',
  replacement: '',
  example: ''
})

const ruleTypeOptions = [
  { label: '正文替换', value: 'replace' },
  { label: '章节目录', value: 'toc' }
]

const siteNameMap = computed(() => {
  const map = {}
  sites.value.forEach(site => { map[site.code] = site.name })
  return map
})

const supportsListRange = computed(() => ['sis001', 'uaa'].includes(taskForm.siteCode))
const operationColumnFixed = computed(() => isMobile.value ? false : 'right')
const paginationLayout = computed(() => isMobile.value ? 'prev, pager, next' : 'total, sizes, prev, pager, next')
const taskProxyOptions = computed(() => {
  const siteCode = String(taskForm.siteCode || '').toLowerCase()
  return proxies.value.filter(proxy => proxy.enabled !== false && ['all', siteCode].includes(String(proxy.siteScope || 'all').toLowerCase()))
})

const filteredTaskLogs = computed(() => {
  if (logFilter.value !== 'failed') return taskLogs.value
  return taskLogs.value.filter(isFailureLog)
})

const readerText = computed(() => {
  if (currentChapter.value) return currentChapter.value.contentText || '暂无正文'
  return currentNovel.value?.contentText || ''
})

const coverSrc = computed(() => {
  const novel = currentNovel.value
  if (!novel) return null
  if (novel.coverBase64) {
    const mime = novel.coverMimeType || 'image/jpeg'
    return novel.coverBase64.startsWith('data:')
      ? novel.coverBase64
      : `data:${mime};base64,${novel.coverBase64}`
  }
  return novel.coverUrl || null
})

const readerBookSourceLabel = computed(() => {
  if (!readerConfig.enabled) return '已关闭'
  const map = { NOT_IMPORTED: '未导入', IMPORTED: '已导入', IMPORT_FAILED: '导入失败', NEED_UPDATE: '需更新' }
  return map[readerConfig.bookSourceStatus] || readerConfig.bookSourceStatus || '未知'
})
const readerBookSourceClass = computed(() => {
  if (!readerConfig.enabled) return 'status-disabled'
  const map = { NOT_IMPORTED: 'status-pending', IMPORTED: 'status-success', IMPORT_FAILED: 'status-failed', NEED_UPDATE: 'status-running' }
  return map[readerConfig.bookSourceStatus] || 'status-pending'
})
const readerTestResultLabel = computed(() => {
  if (!readerConfig.enabled) return 'Reader 推送已关闭，未进行连接检查'
  return readerConfig.lastTestResult || ''
})
const readerTestResultClass = computed(() => {
  if (!readerConfig.enabled) return 'disabled'
  return {
    success: readerConfig.lastTestResult?.startsWith('OK'),
    fail: readerConfig.lastTestResult?.startsWith('FAIL')
  }
})
const readerStatusLabel = (s) => {
  const map = { NEVER_SYNCED: '未推送', PENDING: '待推送', SYNCING: '推送中', SUCCESS: '已推送', FAILED: '推送失败', PARTIAL_PENDING: '有更新待推' }
  return map[s?.status] || s?.status || '未推送'
}
const readerStatusClass = (s) => {
  const map = { NEVER_SYNCED: '', PENDING: 'status-pending', SYNCING: 'status-running', SUCCESS: 'status-success', FAILED: 'status-failed', PARTIAL_PENDING: 'status-running' }
  return map[s?.status] || ''
}

const filteredChapters = computed(() => {
  const search = chapterSearch.value.trim().toLowerCase()
  if (!search) return chapters.value
  return chapters.value.filter(chapter => {
    const title = (chapter.title || '').toLowerCase()
    const no = String(chapter.chapterNo ?? '')
    return title.includes(search) || no.includes(search)
  })
})

const fetchAll = async () => {
  await Promise.all([fetchSites(), fetchTasks(), fetchNovels(), fetchLookups(), fetchProxies(), fetchSessions(), fetchRules(), fetchReaderConfig()])
}

const syncMobileState = () => {
  isMobile.value = typeof window !== 'undefined' && window.matchMedia(MOBILE_MEDIA_QUERY).matches
}

const dialogWidth = (desktopWidth) => isMobile.value ? 'calc(100vw - 32px)' : desktopWidth

const fetchSites = async () => {
  const res = await crawlerApi.listSites()
  if (res.success) sites.value = res.data || []
}

const fetchTasks = async () => {
  loading.tasks = true
  try {
    const res = await crawlerApi.listTasks({
      siteCode: taskQuery.siteCode || undefined,
      status: taskQuery.status || undefined,
      page: taskPage.value - 1,
      size: taskPageSize.value
    })
    if (res.success) {
      tasks.value = res.data?.content || []
      taskTotal.value = res.data?.totalElements || 0
    }
  } finally {
    loading.tasks = false
  }
}

const fetchNovels = async () => {
  loading.novels = true
  try {
    const res = await novelsApi.list({
      ...Object.fromEntries(Object.entries(novelQuery).filter(([, value]) => value)),
      page: novelPage.value - 1,
      size: novelPageSize.value
    })
    if (res.success) {
      novels.value = res.data?.content || []
      novelTotal.value = res.data?.totalElements || 0
      await fetchReaderStatuses()
    }
  } finally {
    loading.novels = false
  }
}

const fetchLookups = async () => {
  const [tagRes, categoryRes, authorRes] = await Promise.all([
    novelsApi.tags(),
    novelsApi.categories(),
    novelsApi.authors()
  ])
  if (tagRes.success) tags.value = tagRes.data || []
  if (categoryRes.success) categories.value = categoryRes.data || []
  if (authorRes.success) authors.value = authorRes.data || []
}

const fetchProxies = async () => {
  const res = await crawlerApi.listProxies()
  if (res.success) proxies.value = res.data || []
}

const fetchSessions = async () => {
  const res = await crawlerApi.listSessions()
  if (res.success) sessions.value = res.data || []
}

const fetchReaderConfig = async () => {
  loading.readerConfig = true
  try {
    const res = await readerApi.getConfig()
    if (res.success && res.data) Object.assign(readerConfig, res.data)
  } catch (e) { /* ignore */ }
  finally { loading.readerConfig = false }
}
const saveReaderConfig = async () => {
  submitting.readerSave = true
  try {
    const res = await readerApi.saveConfig(readerConfig)
    if (res.success) { ElMessage.success('Reader 配置已保存'); await fetchReaderConfig() }
    else ElMessage.error(res.message || '保存失败')
  } finally { submitting.readerSave = false }
}
const testReaderConnection = async () => {
  submitting.readerTest = true
  try {
    const res = await readerApi.testConnection()
    if (res.success) { ElMessage.success(res.data || '连接成功'); await fetchReaderConfig() }
    else ElMessage.error(res.message || '连接失败')
  } finally { submitting.readerTest = false }
}
const importReaderBookSource = async () => {
  submitting.readerImport = true
  try {
    const res = await readerApi.importBookSource()
    if (res.success) { ElMessage.success('书源导入成功'); await fetchReaderConfig() }
    else ElMessage.error(res.message || '导入失败')
  } finally { submitting.readerImport = false }
}
const pushToReader = async (row) => {
  submitting.readerPush = row.id
  try {
    const res = await readerApi.manualSyncArticle(row.id)
    if (res.success) { ElMessage.success('推送成功'); await fetchReaderStatuses() }
    else ElMessage.error(res.message || '推送失败')
  } finally { submitting.readerPush = null }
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
      ElMessage.success((res.data || row).favorite ? '已收藏' : '已取消收藏')
      if (novelQuery.favorite && !(res.data || {}).favorite) {
        novels.value = novels.value.filter(item => item.id !== row.id)
        novelTotal.value = Math.max(0, novelTotal.value - 1)
      }
    } else {
      ElMessage.error(res.message || '更新收藏失败')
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

const pushAllToReader = async () => {
  await ElMessageBox.confirm('确定将小说库全部推送到 Reader 吗？', '提示', { type: 'warning' })
  submitting.readerPushAll = true
  try {
    const res = await readerApi.manualSyncAllArticles()
    if (res.success) {
      ElMessage.success(res.data || res.message || '已提交全部推送')
      await fetchReaderStatuses()
    } else {
      ElMessage.error(res.message || '全部推送失败')
    }
  } finally {
    submitting.readerPushAll = false
  }
}

const fetchReaderStatuses = async () => {
  const ids = novels.value.map(n => n.id)
  if (ids.length === 0) return
  try {
    const res = await readerApi.getSyncStatuses(ids)
    if (res.success && res.data) {
      res.data.forEach(s => { readerStatusMap[s.articleId] = s })
    }
  } catch (e) { /* ignore */ }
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
  await fetchNovels()
}

const defaultTaskOptions = (siteCode) => {
  if (siteCode === 'sis001') {
    return {
      siteCode: 'sis001',
      browserProfileId: 'sis001-main',
      fetchAllPages: true,
      skipUnchangedByListUpdatedAt: true,
      filters: { forumIds: ['322', '383', '334'], includeSticky: false }
    }
  }
  return {
    siteCode: 'uaa',
    browserProfileId: 'uaa-main',
    fetchAllPages: false,
    skipUnchangedByListUpdatedAt: true,
    filters: {}
  }
}

const resetTaskForm = (siteCode = 'uaa') => {
  const defaults = defaultTaskOptions(siteCode)
  Object.assign(taskForm, {
    siteCode: defaults.siteCode,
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
    filters: defaults.filters,
    cronExpression: '',
    scheduleEnabled: false
  })
}

const openCreateTask = () => {
  editingTaskId.value = null
  resetTaskForm()
  taskDialogVisible.value = true
}

const onTaskSiteChange = (siteCode = taskForm.siteCode) => {
  taskForm.cronExpression = ''
  taskForm.scheduleEnabled = false
  taskForm.proxyMode = 'SITE_DEFAULT'
  taskForm.proxyId = null
  const defaults = defaultTaskOptions(siteCode)
  taskForm.siteCode = defaults.siteCode
  taskForm.browserProfileId = defaults.browserProfileId
  taskForm.fetchAllPages = defaults.fetchAllPages
  taskForm.skipUnchangedByListUpdatedAt = defaults.skipUnchangedByListUpdatedAt
  taskForm.filters = defaults.filters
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
  Object.assign(taskForm, {
    siteCode: defaults.siteCode,
    taskType: row.taskType || String(request.taskType || 'CRAWL_LIST').toUpperCase(),
    startUrl: scope.startUrl || '',
    maxPages: maxPages > 0 ? maxPages : 1,
    fetchAllPages: options.fetchAllListPages === true || maxPages === 0,
    skipUnchangedByListUpdatedAt: options.skipUnchangedByListUpdatedAt !== false,
    browserProfileId: row.sessionProfileId || options.browserProfileId || options.sessionProfileId || defaults.browserProfileId,
    proxyMode: row.proxyMode || options.proxyMode || 'SITE_DEFAULT',
    proxyId: row.proxyId || options.proxyId || null,
    cdpRecoveryEnabled: options.cdpRecoveryEnabled !== false,
    cdpRecoveryMaxAttempts: Number(options.cdpRecoveryMaxAttempts ?? 1),
    cdpRecoveryRestartWaitSeconds: Number(options.cdpRecoveryRestartWaitSeconds ?? 3),
    cdpRecoveryBackoffSeconds: Number(options.cdpRecoveryBackoffSeconds ?? 5),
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
  return {
    siteCode: taskForm.siteCode,
    taskType: taskForm.taskType,
    startUrl: taskForm.startUrl || undefined,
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
      cdpRecoveryEnabled: taskForm.cdpRecoveryEnabled,
      cdpRecoveryMaxAttempts: taskForm.cdpRecoveryMaxAttempts,
      cdpRecoveryRestartWaitSeconds: taskForm.cdpRecoveryRestartWaitSeconds,
      cdpRecoveryBackoffSeconds: taskForm.cdpRecoveryBackoffSeconds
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
      ElMessage.warning('请选择任务代理')
      return
    }
    if (taskForm.scheduleEnabled && !taskForm.cronExpression?.trim()) {
      ElMessage.warning('请输入 Cron 表达式')
      return
    }
    const payload = buildTaskPayload()
    const res = editingTaskId.value
      ? await crawlerApi.updateTask(editingTaskId.value, payload)
      : await crawlerApi.createTask(payload)
    if (res.success) {
      ElMessage.success(editingTaskId.value ? '任务已保存' : '任务已创建')
      taskDialogVisible.value = false
      editingTaskId.value = null
      await fetchTasks()
    } else {
      ElMessage.error(res.message || (editingTaskId.value ? '保存失败' : '创建失败'))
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
      ElMessage.success('已从失败点重试')
      currentLogTask.value = res.data || row
      await fetchTasks()
    } else {
      ElMessage.error(res.message || '重试失败')
    }
  } finally {
    submitting.retry = false
  }
}

const canSkipVerification = (row) => row?.status === 'RUNNING' && row?.phase === 'verification_required'

const skipVerification = async (row) => {
  await ElMessageBox.confirm(`确定跳过任务 #${row.id} 当前验证等待吗？`, '提示', { type: 'warning' })
  submitting.skipVerification = row.id
  try {
    const res = await crawlerApi.skipVerification(row.id)
    if (res.success) {
      ElMessage.success('已请求跳过验证')
      currentLogTask.value = res.data || row
      await fetchTasks()
    } else {
      ElMessage.error(res.message || '跳过验证失败')
    }
  } finally {
    submitting.skipVerification = null
  }
}

const cancelTask = async (row) => {
  await ElMessageBox.confirm(`确定取消任务 #${row.id} 吗？`, '提示', { type: 'warning' })
  const res = await crawlerApi.cancelTask(row.id)
  if (res.success) {
    ElMessage.success('已取消')
    await fetchTasks()
  } else {
    ElMessage.error(res.message || '取消失败')
  }
}

const deleteTask = async (row) => {
  await ElMessageBox.confirm(`确定删除任务 #${row.id} 吗？删除后不可恢复。`, '提示', { type: 'warning' })
  const res = await crawlerApi.deleteTask(row.id)
  if (res.success) {
    ElMessage.success('已删除')
    await fetchTasks()
  } else {
    ElMessage.error(res.message || '删除失败')
  }
}

const deleteNovel = async (row) => {
  await ElMessageBox.confirm(`确定删除小说「${row.title}」吗？删除后不可恢复。`, '提示', { type: 'warning' })
  const res = await novelsApi.deleteNovel(row.id)
  if (res.success) {
    ElMessage.success('已删除')
    await fetchNovels()
  } else {
    ElMessage.error(res.message || '删除失败')
  }
}

const deleteSelectedNovels = async () => {
  if (selectedNovels.value.length === 0) return
  await ElMessageBox.confirm(`确定删除选中的 ${selectedNovels.value.length} 本小说吗？删除后不可恢复。`, '提示', { type: 'warning' })
  submitting.deleteNovels = true
  try {
    const res = await novelsApi.batchDelete(selectedNovels.value.map(item => item.id))
    if (res.success) {
      ElMessage.success('已批量删除')
      selectedNovels.value = []
      await fetchNovels()
      await fetchLookups()
    } else {
      ElMessage.error(res.message || '批量删除失败')
    }
  } finally {
    submitting.deleteNovels = false
  }
}

const openTaskLogs = async (row, filter = 'all') => {
  currentLogTask.value = row
  logFilter.value = filter
  logsDialogVisible.value = true
  loading.logs = true
  try {
    const res = await crawlerApi.getTaskLogs(row.id)
    if (res.success) {
      taskLogs.value = res.data || []
    } else {
      taskLogs.value = []
      ElMessage.error(res.message || '获取日志失败')
    }
  } finally {
    loading.logs = false
  }
}

const openNovelDetail = async (row) => {
  loading.chapterContent = true
  try {
    const res = await novelsApi.detail(row.id)
    if (res.success) {
      currentNovel.value = res.data
      currentChapter.value = null
      chapters.value = []
      chapterSearch.value = ''
      detailDrawerVisible.value = true
      await fetchChapters(row.id)
    } else {
      ElMessage.error(res.message || '获取详情失败')
    }
  } finally {
    loading.chapterContent = false
  }
}

const fetchChapters = async (novelId) => {
  loading.chapters = true
  try {
    const res = await novelsApi.chapters(novelId)
    if (res.success) {
      chapters.value = res.data || []
    } else {
      chapters.value = []
      ElMessage.error(res.message || '获取章节失败')
    }
  } finally {
    loading.chapters = false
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
      ElMessage.error(res.message || '获取章节正文失败')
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
      ElMessage.error(res.message || '加载整本正文失败')
    }
  } finally {
    loading.chapterContent = false
  }
}

const recrawlNovel = async (row) => {
  submitting.recrawl = row.id
  try {
    const res = await novelsApi.recrawlNovel(row.id, recrawlRecoveryPayload(row.siteCode))
    if (res.success) {
      ElMessage.success(`已创建重爬任务 #${res.data?.id}`)
      await fetchTasks()
    } else {
      ElMessage.error(res.message || '创建重爬任务失败')
    }
  } finally {
    submitting.recrawl = null
  }
}

const recrawlChapter = async (chapter) => {
  if (!currentNovel.value || !chapter) return
  submitting.recrawlChapter = chapter.id
  try {
    const res = await novelsApi.recrawlChapter(currentNovel.value.id, chapter.id, recrawlRecoveryPayload(currentNovel.value.siteCode))
    if (res.success) {
      ElMessage.success(`已创建章节重爬任务 #${res.data?.id}`)
      await fetchTasks()
    } else {
      ElMessage.error(res.message || '创建章节重爬任务失败')
    }
  } finally {
    submitting.recrawlChapter = null
  }
}

const openExportDialog = () => {
  exportForm.format = 'MARKDOWN'
  exportDialogVisible.value = true
}

const defaultReparsePayload = () => ({
  source: 'HTML',
  applyReplaceRules: true,
  refreshMarkdown: true,
  refreshHtml: false,
  fallbackToText: false,
  publishReaderEvent: true,
  dryRun: false
})

const confirmReparseNovel = async (row) => {
  await ElMessageBox.confirm('重解析只基于已保存 HTML，不访问原站；如果 HTML 已错误或缺失，则无法修复。', '重解析小说', { type: 'warning' })
  submitting.reparse = row.id
  try {
    const res = await novelsApi.reparseNovel(row.id, defaultReparsePayload())
    handleReparseResponse(res)
    if (res.success) await refreshAfterReparse(row.id)
  } finally {
    submitting.reparse = null
  }
}

const confirmReparseChapter = async (chapter) => {
  if (!currentNovel.value || !chapter) return
  await ElMessageBox.confirm('重解析章节只基于已保存 HTML，不访问原站；如果 HTML 已错误或缺失，则无法修复。', '重解析章节', { type: 'warning' })
  submitting.reparseChapter = chapter.id
  try {
    const res = await novelsApi.reparseChapter(currentNovel.value.id, chapter.id, defaultReparsePayload())
    handleReparseResponse(res)
    if (res.success) await refreshAfterReparse(currentNovel.value.id, chapter.id)
  } finally {
    submitting.reparseChapter = null
  }
}

const previewReparseNovel = async (row) => {
  submitting.reparsePreview = row.id
  try {
    const res = await novelsApi.previewReparseNovel(row.id, defaultReparsePayload())
    showReparsePreview(res, { type: 'article', articleId: row.id })
  } finally {
    submitting.reparsePreview = null
  }
}

const previewReparseChapter = async (chapter) => {
  if (!currentNovel.value || !chapter) return
  submitting.reparsePreview = chapter.id
  try {
    const res = await novelsApi.previewReparseChapter(currentNovel.value.id, chapter.id, defaultReparsePayload())
    showReparsePreview(res, { type: 'chapter', articleId: currentNovel.value.id, chapterId: chapter.id })
  } finally {
    submitting.reparsePreview = null
  }
}

const showReparsePreview = (res, target) => {
  if (res.success) {
    reparsePreviewResult.value = res.data
    reparsePreviewTarget.value = target
    reparsePreviewVisible.value = true
  } else {
    ElMessage.error(res.message || '预览重解析失败')
  }
}

const applyPreviewReparse = async () => {
  const target = reparsePreviewTarget.value
  if (!target) return
  submitting.reparsePreviewSave = true
  try {
    const payload = defaultReparsePayload()
    const res = target.type === 'chapter'
      ? await novelsApi.reparseChapter(target.articleId, target.chapterId, payload)
      : await novelsApi.reparseNovel(target.articleId, payload)
    handleReparseResponse(res)
    if (res.success) {
      reparsePreviewVisible.value = false
      await refreshAfterReparse(target.articleId, target.chapterId)
    }
  } finally {
    submitting.reparsePreviewSave = false
  }
}

const batchReparseSelected = async () => {
  if (selectedNovels.value.length === 0) return
  await ElMessageBox.confirm(`确定重解析选中的 ${selectedNovels.value.length} 本小说吗？该操作不访问原站。`, '批量重解析', { type: 'warning' })
  submitting.reparseBatch = true
  try {
    const res = await novelsApi.batchReparse(selectedNovels.value.map(item => item.id), defaultReparsePayload())
    if (res.success) {
      const changed = (res.data || []).filter(item => item.changed).length
      ElMessage.success(`批量重解析完成，变更 ${changed} 项`)
      await fetchNovels()
      if (currentNovel.value) await refreshAfterReparse(currentNovel.value.id, currentChapter.value?.id)
    } else {
      ElMessage.error(res.message || '批量重解析失败')
    }
  } finally {
    submitting.reparseBatch = false
  }
}

const handleReparseResponse = (res) => {
  if (res.success) {
    const warnings = collectReparseWarnings(res.data)
    ElMessage.success(warnings.length ? `重解析完成，${warnings.length} 条提示` : '重解析完成')
  } else {
    ElMessage.error(res.message || '重解析失败')
  }
}

const collectReparseWarnings = (result) => {
  if (!result) return []
  const warnings = [...(result.warnings || [])]
  for (const chapter of result.chapters || []) warnings.push(...(chapter.warnings || []))
  return warnings
}

const refreshAfterReparse = async (articleId, chapterId = null) => {
  await fetchNovels()
  if (currentNovel.value?.id === articleId) {
    const detailRes = await novelsApi.detail(articleId)
    if (detailRes.success) currentNovel.value = detailRes.data
    await fetchChapters(articleId)
    if (chapterId) {
      const chapter = chapters.value.find(item => item.id === chapterId) || currentChapter.value
      if (chapter) await openChapter(chapter)
    }
  }
}

const reloadCurrentChapter = async () => {
  if (currentChapter.value) {
    await openChapter(currentChapter.value)
  }
}

const recrawlRecoveryPayload = (siteCode) => ({
  browserProfileId: `${siteCode || 'crawler'}-main`,
  cdpRecoveryEnabled: true,
  cdpRecoveryMaxAttempts: 1,
  cdpRecoveryRestartWaitSeconds: 3,
  cdpRecoveryBackoffSeconds: 5
})

const shortHash = (value) => value ? String(value).slice(0, 10) : '-'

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

const openNovelReader = (row) => {
  router.push({ name: 'NovelReader', params: { id: row.id } })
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
    ElMessage.warning('请选择要导入的小说文件')
    return
  }
  submitting.importNovels = true
  try {
    const res = await novelsApi.importNovels(files)
    if (res.success) {
      importResult.value = res.data
      ElMessage.success(res.message || '导入完成')
      await Promise.all([fetchNovels(), fetchLookups()])
    } else {
      ElMessage.error(res.message || '导入失败')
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
      format: exportForm.format
    })
    if (res.success) {
      ElMessage.success('导出已生成')
      exportDialogVisible.value = false
      if (res.data?.status === 'SUCCESS') {
        await downloadExport(res.data.id)
      }
    } else {
      ElMessage.error(res.message || '导出失败')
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

const submitProxy = async () => {
  const res = await crawlerApi.saveProxy(proxyForm)
  if (res.success) {
    ElMessage.success('已保存')
    proxyDialogVisible.value = false
    await fetchProxies()
  } else {
    ElMessage.error(res.message || '保存失败')
  }
}

const openRuleDialog = (row = null) => {
  editingRuleId.value = row?.id == null ? null : String(row.id)
  Object.assign(ruleForm, {
    name: row?.name || '',
    enabled: row ? ruleEnabled(row) : true,
    order: row ? ruleOrder(row) : rules.value.length,
    pattern: row ? rulePattern(row) : '',
    replacement: row?.replacement || '',
    example: row?.example || ''
  })
  ruleDialogVisible.value = true
}

const submitRule = async () => {
  if (!ruleForm.name?.trim()) {
    ElMessage.warning('请输入规则名称')
    return
  }
  if (!ruleForm.pattern?.trim()) {
    ElMessage.warning('请输入正则规则')
    return
  }
  submitting.rule = true
  try {
    const payload = rulePayload()
    const res = editingRuleId.value
      ? await crawlerApi.updateRule(ruleType.value, editingRuleId.value, payload)
      : await crawlerApi.createRule(ruleType.value, payload)
    if (res.success) {
      ElMessage.success('规则已保存')
      ruleDialogVisible.value = false
      await fetchRules()
    } else {
      ElMessage.error(res.message || '保存规则失败')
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
      isRegex: true,
      pattern: ruleForm.pattern,
      replacement: ruleForm.replacement,
      order: ruleForm.order,
      scopeContent: true,
      scopeTitle: false,
      group: '自定义',
      timeoutMillisecond: 3000
    }
  }
  return {
    name: ruleForm.name.trim(),
    enable: ruleForm.enabled,
    rule: ruleForm.pattern,
    example: ruleForm.example,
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
    ElMessage.error(res.message || '更新规则失败')
    await fetchRules()
  }
}

const deleteRule = async (row) => {
  await ElMessageBox.confirm(`确定删除规则「${row.name || row.id}」吗？`, '提示', { type: 'warning' })
  const res = await crawlerApi.deleteRule(ruleType.value, row.id)
  if (res.success) {
    ElMessage.success('规则已删除')
    await fetchRules()
  } else {
    ElMessage.error(res.message || '删除规则失败')
  }
}

const importRules = async (file) => {
  try {
    const text = await file.text()
    const data = JSON.parse(text)
    if (!Array.isArray(data)) {
      ElMessage.error('规则文件必须是 JSON 数组')
      return false
    }
    const res = await crawlerApi.importRules(ruleType.value, data)
    if (res.success) {
      ElMessage.success('规则已导入')
      await fetchRules()
    } else {
      ElMessage.error(res.message || '导入规则失败')
    }
  } catch (e) {
    ElMessage.error(`导入规则失败: ${e.message}`)
  }
  return false
}

const exportRules = async () => {
  const res = await crawlerApi.exportRules(ruleType.value)
  const blob = new Blob([res.data], { type: 'application/json;charset=utf-8' })
  const url = URL.createObjectURL(blob)
  const link = document.createElement('a')
  link.href = url
  link.download = filenameFromDisposition(res.headers?.['content-disposition']) || (ruleType.value === 'replace' ? 'exportReplaceRule.json' : 'exportTxtTocRule.json')
  link.click()
  URL.revokeObjectURL(url)
}

const updateSite = async (row) => {
  const res = await crawlerApi.updateSite(row.code, row)
  if (res.success) {
    ElMessage.success('站点已更新')
  } else {
    ElMessage.error(res.message || '更新失败')
  }
}

const testProxy = async (row) => {
  const res = await crawlerApi.testProxy(row.id)
  if (res.success) {
    ElMessage.success(res.message || '已提交测试')
    await fetchProxies()
  }
}

const testSession = async (row) => {
  const res = await crawlerApi.testSession(row.id)
  if (res.success) ElMessage.success(res.message || '已提交测试')
}

const revokeSession = async (row) => {
  await ElMessageBox.confirm('确定撤销该浏览器会话吗？', '提示', { type: 'warning' })
  const res = await crawlerApi.revokeSession(row.id)
  if (res.success) {
    ElMessage.success('已撤销')
    await fetchSessions()
  }
}

const getSiteName = (code) => siteNameMap.value[code] || code || '-'
const getTaskTypeLabel = (value) => ({ CRAWL_LIST: '列表采集', CRAWL_DETAIL: '详情采集', EXPORT: '导出' }[value] || value || '-')
const getStatusLabel = (value) => ({ PENDING: '等待', RUNNING: '运行中', SUCCESS: '成功', FAILED: '失败' }[value] || value || '-')
const getProxyModeLabel = (value) => ({ NONE: '不使用代理', SITE_DEFAULT: '站点默认', SELECTED: '指定代理', ENV_FALLBACK: '环境变量' }[value] || '-')
const proxyOptionLabel = (proxy) => `${proxy.name || proxy.id} · ${proxy.type || 'HTTP'} ${proxy.host}:${proxy.port}`
const failurePhases = new Set(['verification_required', 'retrying', 'failed'])
const isFailureLog = (log) => {
  const level = String(log?.level || '').toUpperCase()
  const phase = String(log?.phase || '')
  const message = String(log?.message || '')
  return level === 'ERROR' || level === 'WARN' || failurePhases.has(phase) || /失败|验证|error|failed|exception/i.test(message)
}
const formatLatestChapter = (chapter) => {
  if (!chapter) return '-'
  const title = chapter.title || '-'
  return chapter.chapterNo ? `${chapter.chapterNo}. ${title}` : title
}
const ruleEnabled = (row) => ruleType.value === 'replace' ? row.isEnabled !== false : row.enable !== false
const rulePattern = (row) => ruleType.value === 'replace' ? row.pattern : (row.rule || row.pattern)
const ruleOrder = (row) => ruleType.value === 'replace' ? (row.order ?? 0) : (row.serialNumber ?? row.order ?? 0)
const getPhaseLabel = (value) => ({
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
  cleaning: '清洗',
  saving: '保存',
  skipped: '跳过',
  retrying: '重试',
  completed: '完成',
  failed: '失败',
  cancelled: '已取消'
}[value] || value || '-')

const formatTaskProgress = (row) => {
  const message = String(row?.message || '')
  if (message.startsWith('抓取列表页 ')) return message
  return `${row?.progressPercent || 0}%`
}

const formatTime = (value) => {
  if (!value) return '-'
  return String(value).replace('T', ' ').slice(0, 19)
}

onMounted(async () => {
  syncMobileState()
  window.addEventListener('resize', syncMobileState)
  onTaskSiteChange()
  await fetchAll()
  pollTimer = setInterval(fetchTasks, 5000)
})

onUnmounted(() => {
  if (pollTimer) clearInterval(pollTimer)
  window.removeEventListener('resize', syncMobileState)
})
</script>

<style lang="scss" scoped>
.novel-crawler-page {
  max-width: 1440px;
}

.toolbar-band,
.content-band {
  background: var(--pure-white);
  border-radius: var(--radius-md);
  box-shadow: var(--shadow-card);
}

.toolbar-band {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: var(--space-4);
  padding: var(--space-4) var(--space-5);
  margin-bottom: var(--space-5);

  h1 {
    font-size: 1.25rem;
    font-weight: 600;
    color: var(--gray-900);
    margin: 0;
  }

  span {
    color: var(--gray-500);
    font-size: 0.875rem;
  }
}

.toolbar-actions,
.action-buttons,
.band-header {
  display: flex;
  align-items: center;
  gap: var(--space-2);
}

.task-action-buttons {
  gap: var(--space-1);

  :deep(.el-button + .el-button) {
    margin-left: 0;
  }
}

.band-header {
  justify-content: space-between;
  margin-bottom: var(--space-4);

  h3 {
    font-size: 1rem;
    font-weight: 600;
    color: var(--gray-900);
    margin: 0;
  }
}

.crawler-tabs {
  :deep(.el-tabs__header) {
    margin-bottom: var(--space-4);
  }
}

.content-band {
  padding: var(--space-5);
  margin-bottom: var(--space-5);
}

.filter-row,
.filter-grid {
  display: flex;
  gap: var(--space-3);
  flex-wrap: wrap;
  margin-bottom: var(--space-4);
}

.filter-grid {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
}

.library-filter-grid {
  gap: var(--space-2);
}

.library-search-input {
  flex: 0 0 240px;
  width: 240px;
}

.library-filter-select {
  flex: 0 0 148px;
  width: 148px;
}

.library-filter-select--forum {
  flex-basis: 168px;
  width: 168px;
}

.rule-toolbar {
  margin-bottom: var(--space-4);
}

.progress-cell {
  display: grid;
  grid-template-columns: minmax(0, 1fr);
  gap: var(--space-1);
  align-items: start;

  span {
    color: var(--gray-600);
    font-size: 0.75rem;
    line-height: 1.4;
    min-width: 0;
    word-break: break-word;
  }
}

.status-pill,
.tag-pill {
  display: inline-flex;
  align-items: center;
  min-height: 22px;
  border-radius: var(--radius-pill);
  padding: 2px 9px;
  font-size: 0.75rem;
  font-weight: 500;
  white-space: nowrap;
}

.status-pending,
.status-cancelled,
.status-disabled {
  background: var(--gray-50);
  color: var(--gray-500);
}

.status-running {
  background: var(--color-info-light);
  color: var(--link-blue);
}

.status-success {
  background: var(--color-success-light);
  color: #16a34a;
}

.status-failed {
  background: var(--color-error-light);
  color: #c73f35;
}

.tag-list {
  display: flex;
  gap: var(--space-1);
  flex-wrap: wrap;
}

.tag-pill {
  background: var(--gray-50);
  color: var(--gray-600);
  box-shadow: var(--shadow-border-light);

  &.muted {
    color: var(--gray-500);
  }
}

.cron-row {
  display: flex;
  gap: var(--space-2);
  align-items: center;
}

.cron-hint {
  font-size: 0.75rem;
  color: var(--gray-500);
}

.mono-count,
.mono-text {
  font-family: var(--font-mono);
  font-size: 0.8125rem;
}

.count-cell {
  display: flex;
  align-items: center;
  gap: var(--space-2);
  min-height: 28px;
}

.failed-count-button {
  height: 24px;
  padding: 0 9px;
  font-size: 0.75rem;
  font-weight: 500;
  border-radius: var(--radius-pill);
  background: var(--color-error-light);
  color: #c73f35;

  &:hover {
    background: #ffd4cf;
    color: #a83229;
  }
}

.logs-toolbar {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--space-4);
  margin-bottom: var(--space-4);
}

.logs-summary {
  display: flex;
  flex-wrap: wrap;
  gap: var(--space-2);
  color: var(--gray-600);
  font-size: 0.8125rem;
  line-height: 28px;
}

.log-error {
  color: var(--color-error);
}

.logs-actions {
  display: flex;
  align-items: center;
  gap: var(--space-2);
  flex-shrink: 0;
}

.pagination-wrapper {
  margin-top: var(--space-4);
  display: flex;
  justify-content: flex-end;
}

.favorite-filter-switch {
  min-height: 32px;
}

.favorite-button.active {
  color: var(--gray-900);
  background: var(--gray-50);
  border-color: var(--gray-900);
}

.import-result {
  margin-top: var(--space-4);
  padding: var(--space-3);
  border-radius: var(--radius-md);
  box-shadow: var(--shadow-border-light);
}

.import-summary {
  color: var(--gray-700);
  font-size: 0.875rem;
  font-weight: 500;
  margin-bottom: var(--space-2);
}

.import-result-list {
  display: grid;
  gap: var(--space-2);
  max-height: 220px;
  overflow: auto;
}

.import-result-item {
  display: grid;
  grid-template-columns: auto minmax(0, 1fr) minmax(120px, auto);
  gap: var(--space-2);
  align-items: center;
  color: var(--gray-600);
  font-size: 0.8125rem;
}

.import-result-title,
.import-result-message {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.settings-layout {
  display: grid;
  gap: var(--space-5);
}

.form-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: var(--space-4);

  .wide {
    grid-column: 1 / -1;
  }
}

.form-section {
  margin-top: var(--space-5);
  padding-top: var(--space-4);
  border-top: var(--shadow-border);
}

.section-title {
  font-size: 0.875rem;
  font-weight: 600;
  color: var(--gray-900);
  margin-bottom: var(--space-3);
}

.drawer-title {
  display: flex;
  flex-direction: column;
  gap: var(--space-1);

  h3 {
    margin: 0;
    color: var(--gray-900);
    font-size: 1.125rem;
  }

  a {
    color: var(--link-blue);
    font-size: 0.8125rem;
    text-decoration: none;
  }
}

.drawer-links {
  display: flex;
  align-items: center;
  gap: var(--space-2);
  flex-wrap: wrap;
}

.novel-detail {
  .novel-detail-header {
    display: flex;
    gap: var(--space-4);
    margin-bottom: var(--space-4);
  }

  .novel-cover-img {
    width: 120px;
    height: 160px;
    object-fit: cover;
    border-radius: var(--radius-md);
    box-shadow: var(--shadow-card);
    flex-shrink: 0;
  }

  .novel-detail-meta {
    flex: 1;
    min-width: 0;
  }

  .meta-row {
    display: flex;
    flex-wrap: wrap;
    gap: var(--space-3);
    color: var(--gray-600);
    font-size: 0.875rem;
    margin-bottom: var(--space-3);
  }

  .detail-tags {
    margin-bottom: var(--space-5);
  }

  section {
    margin-bottom: var(--space-6);

    h4 {
      font-size: 0.9375rem;
      font-weight: 600;
      color: var(--gray-900);
      margin: 0 0 var(--space-3);
    }

    p {
      color: var(--gray-600);
      line-height: 1.8;
    }
  }
}

.reader-layout {
  display: grid;
  grid-template-columns: 280px minmax(0, 1fr);
  gap: var(--space-4);
  align-items: stretch;
}

.chapter-sidebar,
.reader-panel {
  min-height: 560px;
  max-height: calc(100vh - 280px);
}

.chapter-sidebar {
  display: flex;
  flex-direction: column;
  box-shadow: var(--shadow-border-light);
  border-radius: var(--radius-md);
  overflow: hidden;
  background: var(--pure-white);
}

.chapter-sidebar-header,
.reader-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: var(--space-2);
  padding: var(--space-3);
  border-bottom: var(--shadow-border);

  h4 {
    margin: 0;
    font-size: 0.9375rem;
    font-weight: 600;
    color: var(--gray-900);
  }
}

.chapter-sidebar-header span {
  color: var(--gray-500);
  font-size: 0.75rem;
}

.chapter-search {
  padding: var(--space-2);
  border-bottom: var(--shadow-border);
}

.chapter-list {
  overflow: auto;
  padding: var(--space-2);
}

.chapter-item {
  width: 100%;
  min-height: 34px;
  display: flex;
  align-items: center;
  text-align: left;
  border: 0;
  border-radius: var(--radius-sm);
  background: transparent;
  color: var(--gray-700);
  padding: 6px 8px;
  cursor: pointer;
  font-size: 0.8125rem;
  line-height: 1.45;

  span {
    min-width: 0;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }

  &:hover,
  &.active {
    background: var(--gray-50);
    color: var(--gray-900);
  }
}

.reader-panel {
  display: flex;
  flex-direction: column;
  min-width: 0;
  box-shadow: var(--shadow-border-light);
  border-radius: var(--radius-md);
  overflow: hidden;
}

.reader-header {
  padding: var(--space-3) var(--space-4);
}

.reader-content {
  flex: 1;
  overflow: auto;
  white-space: pre-wrap;
  color: var(--gray-900);
  line-height: 1.9;
  font-size: 1rem;
  padding: var(--space-4);
  background: var(--gray-50);
  border-radius: var(--radius-md);
  box-shadow: var(--shadow-border-light);
}

.reader-form {
  margin-top: var(--space-3);
}

.reader-test-result {
  margin-top: var(--space-3);
  padding: var(--space-2) var(--space-3);
  border-radius: var(--radius-sm);
  font-size: 0.8125rem;
  &.success { background: var(--color-success-light); color: #16a34a; }
  &.fail { background: var(--color-error-light); color: #c73f35; }
  &.disabled { background: var(--gray-50); color: var(--gray-500); }
}

.status-unknown {
  background: transparent;
  color: var(--gray-400);
}

.hidden-sm-and-up {
  display: none !important;
}

@media (max-width: 768px) {
  .novel-crawler-page {
    max-width: 100%;
    padding: var(--space-3);
  }

  .toolbar-band {
    align-items: flex-start;
    flex-direction: column;
    gap: var(--space-3);
    padding: var(--space-4);
    margin-bottom: var(--space-4);
  }

  .toolbar-band,
  .content-band {
    border-radius: var(--radius-md);
  }

  .toolbar-title {
    width: 100%;

    span {
      display: block;
      margin-top: var(--space-1);
      line-height: 1.5;
    }
  }

  .toolbar-actions,
  .band-header {
    width: 100%;
    flex-wrap: wrap;
  }

  .band-header {
    align-items: flex-start;
    flex-direction: column;
    gap: var(--space-3);
  }

  .form-grid {
    grid-template-columns: 1fr;
  }

  .content-band {
    padding: var(--space-3);
    margin-bottom: var(--space-4);
    overflow: hidden;
  }

  .hidden-xs-only {
    display: none !important;
  }

  .mobile-card-list.hidden-sm-and-up {
    display: grid !important;
    gap: var(--space-3);
  }

  .crawler-tabs {
    :deep(.el-tabs__header) {
      margin-bottom: var(--space-3);
      overflow: hidden;
    }

    :deep(.el-tabs__nav-wrap) {
      overflow-x: auto;
      scrollbar-width: none;

      &::after {
        display: none;
      }
    }

    :deep(.el-tabs__nav-wrap::-webkit-scrollbar) {
      display: none;
    }

    :deep(.el-tabs__nav-scroll) {
      overflow: visible;
    }

    :deep(.el-tabs__item) {
      padding: 0 var(--space-3);
      white-space: nowrap;
    }
  }

  .filter-row,
  .filter-grid {
    display: grid;
    grid-template-columns: 1fr;
    gap: var(--space-2);
  }

  .filter-row :deep(.el-select),
  .filter-grid :deep(.el-select),
  .filter-grid :deep(.el-input),
  .filter-row :deep(.el-button),
  .filter-grid :deep(.el-button) {
    width: 100% !important;
  }

  .toolbar-actions :deep(.el-button),
  .band-header > :deep(.el-button),
  .toolbar-actions :deep(.el-upload),
  .toolbar-actions :deep(.el-upload .el-button) {
    width: 100%;
  }

  :deep(.el-button + .el-button) {
    margin-left: 0;
  }

  .library-search-input,
  .library-filter-select,
  .library-filter-select--forum {
    flex: 1 1 100%;
    width: 100%;
  }

  .rule-toolbar {
    overflow-x: auto;
    padding-bottom: var(--space-1);

    :deep(.el-radio-group) {
      flex-wrap: nowrap;
      white-space: nowrap;
    }
  }

  .mobile-data-card {
    display: grid;
    gap: var(--space-3);
    padding: var(--space-3);
    background: var(--pure-white);
    border-radius: var(--radius-md);
    box-shadow: var(--shadow-card);
    min-width: 0;
  }

  .mobile-card-header {
    display: flex;
    align-items: flex-start;
    justify-content: space-between;
    gap: var(--space-3);
    min-width: 0;
  }

  .mobile-novel-card .mobile-card-header {
    justify-content: flex-start;
  }

  .mobile-card-title {
    display: grid;
    gap: 2px;
    min-width: 0;
    flex: 1;

    span {
      color: var(--gray-900);
      font-size: 0.9375rem;
      font-weight: 600;
      line-height: 1.45;
      overflow: hidden;
      text-overflow: ellipsis;
      white-space: nowrap;
    }

    small {
      color: var(--gray-500);
      font-size: 0.75rem;
      line-height: 1.4;
      overflow: hidden;
      text-overflow: ellipsis;
      white-space: nowrap;
    }
  }

  .mobile-info-grid {
    display: grid;
    grid-template-columns: repeat(2, minmax(0, 1fr));
    gap: var(--space-2);

    div {
      min-width: 0;
      padding: var(--space-2);
      border-radius: var(--radius-sm);
      background: var(--gray-50);
      box-shadow: var(--shadow-border-light);
    }

    span,
    strong {
      display: block;
      min-width: 0;
      overflow: hidden;
      text-overflow: ellipsis;
      white-space: nowrap;
    }

    span {
      color: var(--gray-500);
      font-size: 0.6875rem;
      margin-bottom: 3px;
    }

    strong {
      color: var(--gray-800);
      font-size: 0.8125rem;
      font-weight: 500;
    }
  }

  .mobile-progress {
    display: grid;
    gap: var(--space-1);

    span {
      color: var(--gray-600);
      font-size: 0.75rem;
      line-height: 1.4;
      word-break: break-word;
    }
  }

  .mobile-card-text {
    display: grid;
    gap: 4px;
    min-width: 0;

    span {
      color: var(--gray-500);
      font-size: 0.75rem;
    }

    strong {
      color: var(--gray-700);
      font-size: 0.8125rem;
      font-weight: 500;
      line-height: 1.55;
      word-break: break-word;
    }
  }

  .mobile-card-actions {
    display: flex;
    justify-content: flex-end;
    flex-wrap: wrap;
    gap: var(--space-2);
    padding-top: var(--space-2);
    box-shadow: inset 0 1px 0 rgba(0, 0, 0, 0.08);

    :deep(.el-button) {
      margin-left: 0;
    }
  }

  .pagination-wrapper {
    justify-content: center;
    overflow-x: auto;
    padding-bottom: var(--space-1);
  }

  .cron-row {
    align-items: stretch;
    flex-direction: column;

    :deep(.el-button-group) {
      display: grid;
      grid-template-columns: repeat(3, minmax(0, 1fr));
      width: 100%;
    }

    :deep(.el-button) {
      width: 100%;
    }
  }

  .logs-toolbar {
    flex-direction: column;
  }

  .logs-actions {
    width: 100%;
    justify-content: space-between;
    flex-wrap: wrap;
  }

  .logs-actions :deep(.el-radio-group) {
    width: 100%;
  }

  .logs-actions :deep(.el-button) {
    flex: 1 1 calc(50% - var(--space-1));
  }

  .reader-layout {
    grid-template-columns: 1fr;
  }

  .novel-detail {
    .novel-detail-header {
      flex-direction: column;
    }

    .novel-cover-img {
      width: 96px;
      height: 128px;
    }

    section p {
      line-height: 1.75;
    }
  }

  .drawer-links,
  .reader-header {
    align-items: flex-start;
    flex-direction: column;
  }

  .reader-header .toolbar-actions {
    display: grid;
    grid-template-columns: 1fr;
  }

  .import-result-item {
    grid-template-columns: auto minmax(0, 1fr);
  }

  .import-result-message {
    grid-column: 1 / -1;
  }

  .chapter-sidebar,
  .reader-panel {
    min-height: 320px;
    max-height: none;
  }
}
</style>

<style lang="scss">
.task-dialog {
  margin-top: 4vh !important;

  .el-dialog__header {
    padding: var(--space-4) var(--space-5);
  }

  .el-dialog__body {
    max-height: calc(90vh - 126px);
    overflow-y: auto;
    padding: var(--space-4) var(--space-5);
  }

  .el-dialog__footer {
    padding: var(--space-3) var(--space-5);
  }

  .el-form-item {
    margin-bottom: var(--space-3);
  }

  .form-grid {
    gap: var(--space-3);
  }

  .form-section {
    margin-top: var(--space-4);
    padding-top: var(--space-3);
  }

  .section-title {
    margin-bottom: var(--space-2);
  }
}
</style>
