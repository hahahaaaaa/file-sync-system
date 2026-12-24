<template>
  <div class="space-y-6 max-md:space-y-3">
    <!-- Page Header -->
    <div class="flex flex-wrap items-center justify-between gap-4">
      <div>
        <h1 class="text-2xl font-semibold tracking-heading text-gray-900">BT下载管理</h1>
        <p class="text-sm text-gray-500 mt-1">qBittorrent Manager</p>
      </div>
      <div class="flex flex-wrap items-center gap-2 max-md:w-full">
        <div class="w-[260px] max-md:w-full">
          <GSelect
            v-model="selectedAccountId"
            :options="accounts.map(acc => ({ label: getAccountDisplayLabel(acc), value: acc.id }))"
            placeholder="选择账户"
            :disabled="loading"
            @change="handleAccountChange"
          />
        </div>
        <GButton type="primary" icon="Plus" :disabled="!selectedAccount" @click="showAddTorrentDialog">添加任务</GButton>
        <GButton icon="RefreshCw" :loading="loading" :disabled="!selectedAccount" @click="refreshTorrents">刷新</GButton>
        <GButton icon="Settings" @click="settingsDrawerVisible = true">设置</GButton>
      </div>
    </div>

    <!-- Stats Grid -->
    <div v-if="selectedAccount" class="grid grid-cols-2 md:grid-cols-4 gap-4">
      <div class="g-card p-4 flex items-center gap-3">
        <div class="w-10 h-10 rounded-md bg-gray-100 text-gray-600 flex items-center justify-center shrink-0">
          <LucideIcon name="ArrowDown" :size="20" />
        </div>
        <div class="min-w-0">
          <div class="text-xs text-gray-500">下载速度</div>
          <div class="text-lg font-semibold text-gray-900 truncate">{{ formatSpeed(transferInfo?.dl_info_speed) }}</div>
        </div>
      </div>
      <div class="g-card p-4 flex items-center gap-3">
        <div class="w-10 h-10 rounded-md bg-gray-100 text-gray-600 flex items-center justify-center shrink-0">
          <LucideIcon name="ArrowUp" :size="20" />
        </div>
        <div class="min-w-0">
          <div class="text-xs text-gray-500">上传速度</div>
          <div class="text-lg font-semibold text-gray-900 truncate">{{ formatSpeed(transferInfo?.up_info_speed) }}</div>
        </div>
      </div>
      <div
        class="g-card p-4 flex items-center gap-3 cursor-pointer"
        :class="{ 'ring-2 ring-gray-300': statusFilter === 'all' }"
        @click="statusFilter = 'all'"
      >
        <div class="w-10 h-10 rounded-md bg-gray-100 text-gray-600 flex items-center justify-center shrink-0">
          <LucideIcon name="Layers" :size="20" />
        </div>
        <div class="min-w-0">
          <div class="text-xs text-gray-500">任务总数</div>
          <div class="text-lg font-semibold text-gray-900 truncate">{{ torrents.length }}</div>
        </div>
      </div>
      <div
        class="g-card p-4 flex items-center gap-3 cursor-pointer"
        :class="{ 'ring-2 ring-gray-300': statusFilter === 'completed' }"
        @click="statusFilter = 'completed'"
      >
        <div class="w-10 h-10 rounded-md bg-gray-100 text-gray-600 flex items-center justify-center shrink-0">
          <LucideIcon name="CheckCircle" :size="20" />
        </div>
        <div class="min-w-0">
          <div class="text-xs text-gray-500">已完成</div>
          <div class="text-lg font-semibold text-gray-900 truncate">{{ completedCount }}</div>
        </div>
      </div>
    </div>

    <!-- Task List Card -->
    <div class="g-card p-5 max-md:p-3">
      <div class="flex flex-wrap items-center justify-between gap-3 mb-4 px-4 py-3 bg-gray-50 rounded-md">
        <div class="flex items-center flex-wrap rounded bg-white shadow-border-light p-0.5">
          <button
            v-for="opt in [
              { value: 'all', label: '全部' },
              { value: 'downloading', label: '下载中' },
              { value: 'seeding', label: '做种' },
              { value: 'queued', label: '排队' },
              { value: 'paused', label: '暂停' },
              { value: 'completed', label: '完成' },
              { value: 'error', label: '错误' }
            ]"
            :key="opt.value"
            type="button"
            class="h-7 px-3 max-md:h-11 max-md:min-w-11 rounded text-[13px] font-medium transition-colors whitespace-nowrap"
            :class="statusFilter === opt.value ? 'bg-gray-900 text-white' : 'text-gray-600 hover:text-gray-900'"
            @click="statusFilter = opt.value"
          >{{ opt.label }}</button>
        </div>
        <div class="flex items-center gap-2">
          <div v-if="categories.length > 0" class="w-[140px]">
            <GSelect
              v-model="categoryFilter"
              :options="categories.map(c => ({ label: c, value: c }))"
              placeholder="分类筛选"
              clearable
              size="small"
            />
          </div>
          <div class="w-[200px]">
            <GInput v-model="searchKeyword" placeholder="搜索任务名称..." clearable size="small" />
          </div>
        </div>
      </div>

      <div class="overflow-y-auto" :style="{ maxHeight: tableHeight }">
        <GTable
          card-on-mobile
          :data="filteredTorrents"
          :columns="[
            { key: 'name', label: '名称', slot: 'name', cardPriority: 'primary' },
            { key: 'size', label: '大小', width: '100px', slot: 'size' },
            { key: 'progress', label: '进度', width: '180px', slot: 'progress' },
            { key: 'dlspeed', label: '下载速度', width: '120px', slot: 'dlspeed' },
            { key: 'state', label: '状态', width: '110px', slot: 'state' },
            { key: 'ops', label: '操作', width: '200px', align: 'center', slot: 'ops' }
          ]"
          row-key="hash"
          :loading="loading"
          empty-text="暂无下载任务"
          class="[&_thead_th]:sticky [&_thead_th]:top-0 [&_thead_th]:z-10 [&_thead_th]:bg-gray-50"
        >
          <template #cell-name="{ row }">
            <div class="flex items-center gap-2 min-w-0">
              <LucideIcon name="File" :size="16" class="text-gray-500 shrink-0" />
              <span class="truncate" :title="row.name">{{ row.name }}</span>
            </div>
          </template>
          <template #cell-size="{ row }">{{ formatBytes(row.size) }}</template>
          <template #cell-progress="{ row }">
            <GProgress :percentage="Math.round(row.progress * 100)" :status="getProgressStatus(row)" />
          </template>
          <template #cell-dlspeed="{ row }">
            <span :class="{ 'text-success font-medium': row.dlspeed > 0 }">{{ formatSpeed(row.dlspeed) }}</span>
          </template>
          <template #cell-state="{ row }">
            <GTag :type="{ primary: 'blue', success: 'success', warning: 'warning', info: 'info', danger: 'danger' }[getStateType(row.state)] || 'info'">
              {{ getStateText(row.state) }}
            </GTag>
          </template>
          <template #cell-ops="{ row }">
            <div v-if="isMobile" class="flex items-center justify-center gap-2">
              <button
                type="button"
                class="h-11 min-w-11 inline-flex items-center justify-center rounded bg-white shadow-border-light text-gray-500 transition-colors"
                :class="isPaused(row) ? 'text-success-text' : 'text-warning-text'"
                :aria-label="isPaused(row) ? '继续种子' : '暂停种子'"
                @click="toggleTorrent(row)"
              >
                <LucideIcon :name="isPaused(row) ? 'Play' : 'Pause'" :size="16" />
              </button>
              <GDropdown
                placement="bottom-end"
                :items="[
                  { label: '查看种子文件', command: 'files' },
                  { label: '重命名种子', command: 'rename' },
                  { label: isPaused(row) ? '继续' : '暂停', command: 'toggle' },
                  { label: '删除', command: 'delete', danger: true, divided: true }
                ]"
                @command="(cmd) => onTorrentMobileCommand(cmd, row)"
              >
                <template #trigger>
                  <button type="button" class="w-11 h-11 inline-flex items-center justify-center rounded bg-white shadow-border-light text-gray-500" aria-label="更多种子操作">
                    <LucideIcon name="MoreHorizontal" :size="18" />
                  </button>
                </template>
              </GDropdown>
            </div>
            <div v-else class="flex items-center justify-center gap-2">
              <button
                type="button"
                class="w-8 h-8 inline-flex items-center justify-center rounded bg-white shadow-border-light text-gray-500 hover:bg-gray-50 hover:text-gray-900 transition-colors"
                aria-label="查看种子文件"
                @click="showFilesDialog(row)"
              >
                <LucideIcon name="File" :size="14" />
              </button>
              <button
                type="button"
                class="w-8 h-8 inline-flex items-center justify-center rounded bg-white shadow-border-light text-gray-500 hover:bg-gray-50 hover:text-gray-900 transition-colors"
                aria-label="重命名种子"
                @click="showRenameDialog(row)"
              >
                <LucideIcon name="Pencil" :size="14" />
              </button>
              <button
                type="button"
                class="w-8 h-8 inline-flex items-center justify-center rounded bg-white shadow-border-light text-gray-500 transition-colors"
                :class="isPaused(row) ? 'hover:bg-success-light hover:text-success-text' : 'hover:bg-warning-light hover:text-warning-text'"
                aria-label="暂停或继续种子"
                @click="toggleTorrent(row)"
              >
                <LucideIcon :name="isPaused(row) ? 'Play' : 'Pause'" :size="14" />
              </button>
              <button
                type="button"
                class="w-8 h-8 inline-flex items-center justify-center rounded bg-white shadow-border-light text-gray-500 hover:bg-danger-light hover:text-danger-text transition-colors"
                aria-label="删除种子"
                @click="confirmDeleteTorrent(row)"
              >
                <LucideIcon name="Trash2" :size="14" />
              </button>
            </div>
          </template>
        </GTable>
      </div>
    </div>

    <!-- 添加任务弹窗 -->
    <GDialog v-model="addTorrentDialogVisible" title="添加下载任务" width="760px">
      <GTabs v-model="addTorrentTab" :tabs="[{ label: '链接', name: 'url' }, { label: '文件', name: 'file' }]">
        <div v-if="addTorrentTab === 'url'">
          <label class="g-label">链接</label>
          <GTextarea v-model="addTorrentForm.url" :rows="3" placeholder="磁力链接、ed2k链接或种子URL" />
        </div>
        <div v-else>
          <label
            class="flex flex-col items-center justify-center gap-2 px-4 py-8 rounded-lg bg-gray-50 border-2 border-dashed border-gray-100 text-center cursor-pointer transition-colors hover:border-link"
            @dragover.prevent
            @drop.prevent="onTorrentFileSelected($event.dataTransfer.files[0])"
          >
            <input type="file" accept=".torrent" class="hidden" @change="onTorrentFileSelected($event.target.files[0]); $event.target.value = ''" />
            <LucideIcon name="CloudUpload" :size="24" class="text-gray-400" />
            <span class="text-sm text-gray-600"><span class="desktop-only-hint">拖拽种子文件到这里，或</span>点击选择</span>
          </label>
          <div v-if="addTorrentForm.file" class="mt-2 flex items-center gap-2 text-sm text-gray-600">
            <LucideIcon name="File" :size="14" class="text-gray-400 shrink-0" />
            <span class="truncate">{{ addTorrentForm.file.name }}</span>
            <button type="button" class="text-link hover:text-link-hover shrink-0" @click="onTorrentFileRemoved">移除</button>
          </div>
        </div>
      </GTabs>
      <div class="mt-4 space-y-4">
        <div class="flex gap-4 max-sm:flex-col">
          <div class="flex-1">
            <label class="g-label">保存路径</label>
            <GInput v-model="addTorrentForm.savePath" placeholder="留空使用默认路径" />
          </div>
          <div class="sm:w-[160px] sm:flex-none">
            <label class="g-label">分类</label>
            <input
              v-model="addTorrentForm.category"
              list="qb-add-category-options"
              placeholder="可选"
              class="w-full h-9 px-3 text-sm bg-white text-gray-900 placeholder:text-gray-400 rounded shadow-border-light"
            />
            <datalist id="qb-add-category-options">
              <option v-for="c in categories" :key="c" :value="c" />
            </datalist>
          </div>
        </div>
        <div class="flex gap-4 max-sm:flex-col">
          <div class="flex-1">
            <label class="g-label">内容布局</label>
            <GSelect
              v-model="addTorrentForm.contentLayout"
              :options="[
                { label: '原始(Original)', value: 'Original' },
                { label: '子文件夹(Subfolder)', value: 'Subfolder' },
                { label: '不建文件夹(NoSubfolder)', value: 'NoSubfolder' }
              ]"
              placeholder="可选"
            />
          </div>
          <div class="flex-1">
            <label class="g-label">标签</label>
            <GInput v-model="addTorrentForm.tags" placeholder="可选，多个标签用逗号分隔" />
          </div>
        </div>
        <div class="grid grid-cols-2 lg:grid-cols-4 gap-4">
          <div>
            <label class="g-label">下载限速</label>
            <GInputNumber v-model="addTorrentForm.dlLimitKib" :min="0" :max="10485760" />
          </div>
          <div>
            <label class="g-label">上传限速</label>
            <GInputNumber v-model="addTorrentForm.upLimitKib" :min="0" :max="10485760" />
          </div>
          <div>
            <label class="g-label">做种比率</label>
            <GInputNumber v-model="addTorrentForm.ratioLimit" :min="0" :max="999" :step="0.1" />
          </div>
          <div>
            <label class="g-label">做种时间(分)</label>
            <GInputNumber v-model="addTorrentForm.seedingTimeLimitMinutes" :min="0" :max="525600" />
          </div>
        </div>
        <div class="flex flex-wrap gap-x-6 gap-y-2 pt-2">
          <div class="flex items-center gap-2">
            <GSwitch v-model="addTorrentForm.paused" />
            <span class="text-sm text-gray-600">{{ addTorrentForm.paused ? '暂停添加' : '立即下载' }}</span>
          </div>
          <div class="flex items-center gap-2">
            <GSwitch v-model="addTorrentForm.skipChecking" />
            <span class="text-sm text-gray-600">{{ addTorrentForm.skipChecking ? '跳过校验' : '需要校验' }}</span>
          </div>
          <div class="flex items-center gap-2">
            <GSwitch v-model="addTorrentForm.sequentialDownload" />
            <span class="text-sm text-gray-600">{{ addTorrentForm.sequentialDownload ? '顺序下载' : '同时下载' }}</span>
          </div>
          <div class="flex items-center gap-2">
            <GSwitch v-model="addTorrentForm.firstLastPiecePrio" />
            <span class="text-sm text-gray-600">{{ addTorrentForm.firstLastPiecePrio ? '首末优先' : '普通' }}</span>
          </div>
        </div>
      </div>
      <template #footer>
        <GButton @click="addTorrentDialogVisible = false">取消</GButton>
        <GButton type="primary" :loading="addingTorrent" @click="addTorrent">添加</GButton>
      </template>
    </GDialog>

    <!-- 文件列表弹窗 -->
    <GDialog v-model="filesDialogVisible" title="文件列表" width="760px">
      <div class="max-h-[400px] overflow-y-auto">
        <GTable
          :data="torrentFiles"
          :columns="[
            { key: 'name', label: '文件名', slot: 'name' },
            { key: 'size', label: '大小', width: '100px', slot: 'size' },
            { key: 'progress', label: '进度', width: '120px', slot: 'progress' },
            { key: 'priority', label: '优先级', width: '100px', slot: 'priority' },
            { key: 'ops', label: '操作', width: '120px', align: 'center', slot: 'ops', stickyRight: true }
          ]"
          row-key="index"
          class="[&_thead_th]:sticky [&_thead_th]:top-0 [&_thead_th]:z-10 [&_thead_th]:bg-gray-50"
        >
          <template #cell-name="{ row }">
            <span class="block truncate" :title="row.name">{{ row.name }}</span>
          </template>
          <template #cell-size="{ row }">{{ formatBytes(row.size) }}</template>
          <template #cell-progress="{ row }">
            <GProgress :percentage="Math.round(row.progress * 100)" />
          </template>
          <template #cell-priority="{ row }">
            <GTag :type="getPriorityType(row.priority)">{{ getPriorityText(row.priority) }}</GTag>
          </template>
          <template #cell-ops="{ row }">
            <GButton size="small" @click="toggleFileDownload(row)">{{ row.priority === 0 ? '恢复下载' : '暂停下载' }}</GButton>
          </template>
        </GTable>
      </div>
    </GDialog>

    <!-- 重命名弹窗 -->
    <GDialog v-model="renameDialogVisible" title="重命名任务" width="480px">
      <label class="g-label">新名称</label>
      <GInput v-model="renameForm.name" placeholder="请输入新名称" />
      <template #footer>
        <GButton @click="renameDialogVisible = false">取消</GButton>
        <GButton type="primary" :loading="renamingTorrent" @click="submitRenameTorrent">保存</GButton>
      </template>
    </GDialog>

    <!-- 设置抽屉 -->
    <GDrawer v-model="settingsDrawerVisible" title="设置" size="680px">
      <div class="flex gap-5">
        <nav class="w-24 shrink-0 flex flex-col gap-1">
          <button
            v-for="tab in [
              { name: 'accounts', label: '账户管理' },
              { name: 'excluded', label: '排除规则' },
              { name: 'emby', label: 'Emby联动' },
              { name: 'speed', label: '全局限速' },
              { name: 'preferences', label: '全局设置' },
              { name: 'logs', label: 'qB日志' }
            ]"
            :key="tab.name"
            type="button"
            class="px-3 py-2 rounded text-sm text-left transition-colors whitespace-nowrap"
            :class="settingsTab === tab.name ? 'bg-gray-100 text-gray-900 font-semibold' : 'text-gray-600 hover:bg-gray-50'"
            @click="settingsTab = tab.name"
          >{{ tab.label }}</button>
        </nav>
        <div class="flex-1 min-w-0">
          <!-- 账户管理 -->
          <div v-if="settingsTab === 'accounts'">
            <div class="flex justify-end mb-4">
              <GButton type="primary" size="small" icon="Plus" @click="showAccountDialog()">添加账户</GButton>
            </div>
            <GTable
              :data="accounts"
              :columns="[
                { key: 'name', label: '名称' },
                { key: 'serverUrl', label: '服务器', slot: 'serverUrl' },
                { key: 'enabled', label: '状态', width: '80px', slot: 'enabled' },
                { key: 'ops', label: '操作', width: '120px', align: 'center', slot: 'ops', stickyRight: true }
              ]"
              row-key="id"
            >
              <template #cell-serverUrl="{ row }">
                <span class="block truncate" :title="row.serverUrl">{{ row.serverUrl }}</span>
              </template>
              <template #cell-enabled="{ row }">
                <GTag :type="row.enabled ? 'success' : 'info'">{{ row.enabled ? '启用' : '禁用' }}</GTag>
              </template>
              <template #cell-ops="{ row }">
                <button
                  type="button"
                  class="w-8 h-8 inline-flex items-center justify-center rounded bg-white shadow-border-light text-gray-500 hover:bg-gray-50 hover:text-gray-900 transition-colors"
                  @click="showAccountDialog(row)"
                >
                  <LucideIcon name="Pencil" :size="14" />
                </button>
              </template>
            </GTable>
          </div>

          <!-- 排除规则 -->
          <div v-else-if="settingsTab === 'excluded'">
            <div class="flex flex-wrap items-center gap-2 mb-4">
              <div class="w-[200px]">
                <GInput v-model="newExcludedTerm" placeholder="输入排除关键词" @enter="addExcludedTerm" />
              </div>
              <GButton type="primary" size="small" :disabled="!newExcludedTerm.trim()" @click="addExcludedTerm">添加</GButton>
              <div class="flex-1"></div>
              <GButton size="small" :disabled="!selectedAccount" :loading="processingExcluded" @click="processExcluded">执行排除</GButton>
              <GButton size="small" @click="exportExcludedTermsToFile">导出</GButton>
              <GButton size="small" @click="triggerImportExcludedTerms">导入</GButton>
            </div>
            <input ref="excludedImportInputRef" type="file" accept="application/json" class="hidden" @change="handleExcludedImportChange" />
            <div class="max-h-[400px] overflow-y-auto">
              <GTable
                :data="excludedTerms"
                :columns="[
                  { key: 'term', label: '关键词' },
                  { key: 'description', label: '描述' },
                  { key: 'ops', label: '操作', width: '120px', align: 'center', slot: 'ops', stickyRight: true }
                ]"
                row-key="id"
                class="[&_thead_th]:sticky [&_thead_th]:top-0 [&_thead_th]:z-10 [&_thead_th]:bg-gray-50"
              >
                <template #cell-ops="{ row }">
                  <button
                    type="button"
                    class="w-8 h-8 inline-flex items-center justify-center rounded bg-white shadow-border-light text-gray-500 hover:bg-danger-light hover:text-danger-text transition-colors"
                    @click="removeExcludedTerm(row.id)"
                  >
                    <LucideIcon name="Trash2" :size="14" />
                  </button>
                </template>
              </GTable>
            </div>
          </div>

          <!-- Emby联动 -->
          <div v-else-if="settingsTab === 'emby'">
            <div class="mb-4">
              <h4 class="text-sm font-semibold text-gray-900 mb-3">映射列表</h4>
              <div class="max-h-[240px] overflow-y-auto">
                <GTable
                  :data="embyMappings"
                  :columns="[
                    { key: 'libraryName', label: '媒体库', slot: 'libraryName' },
                    { key: 'qbCategory', label: '分类', slot: 'qbCategory' },
                    { key: 'downloadPath', label: '下载路径', slot: 'downloadPath' },
                    { key: 'autoRefresh', label: '刷新', width: '60px', slot: 'autoRefresh' },
                    { key: 'syncDelete', label: '联删', width: '60px', slot: 'syncDelete' },
                    { key: 'ops', label: '', width: '120px', align: 'center', slot: 'ops', stickyRight: true }
                  ]"
                  row-key="id"
                  class="[&_thead_th]:sticky [&_thead_th]:top-0 [&_thead_th]:z-10 [&_thead_th]:bg-gray-50"
                >
                  <template #cell-libraryName="{ row }">
                    <span class="block truncate" :title="row.libraryName">{{ row.libraryName }}</span>
                  </template>
                  <template #cell-qbCategory="{ row }">
                    <span class="block truncate" :title="row.qbCategory">{{ row.qbCategory }}</span>
                  </template>
                  <template #cell-downloadPath="{ row }">
                    <span class="block truncate" :title="row.downloadPath">{{ row.downloadPath }}</span>
                  </template>
                  <template #cell-autoRefresh="{ row }">
                    <GTag :type="row.autoRefresh ? 'success' : 'info'">{{ row.autoRefresh ? '是' : '否' }}</GTag>
                  </template>
                  <template #cell-syncDelete="{ row }">
                    <GTag :type="row.syncDelete ? 'warning' : 'info'">{{ row.syncDelete ? '是' : '否' }}</GTag>
                  </template>
                  <template #cell-ops="{ row }">
                    <button
                      type="button"
                      class="w-8 h-8 inline-flex items-center justify-center rounded bg-white shadow-border-light text-gray-500 hover:bg-danger-light hover:text-danger-text transition-colors"
                      @click="deleteEmbyMapping(row.id)"
                    >
                      <LucideIcon name="Trash2" :size="14" />
                    </button>
                  </template>
                </GTable>
              </div>
            </div>
            <h4 class="text-sm font-semibold text-gray-900 mb-3">新增映射</h4>
            <div class="space-y-4">
              <div>
                <label class="g-label">Emby账号</label>
                <GSelect
                  v-model="embyMappingForm.embyAccountId"
                  :options="embyAccounts.map(a => ({ label: `${a.name} (${a.status || ''})`, value: a.id }))"
                  @change="handleEmbyAccountChange"
                />
              </div>
              <div>
                <label class="g-label">Emby用户</label>
                <GSelect
                  v-model="embyMappingForm.userId"
                  :options="embyUsers.map(u => ({ label: u.name || u.id, value: u.id }))"
                  :disabled="!embyMappingForm.embyAccountId"
                  @change="handleEmbyUserChange"
                />
              </div>
              <div>
                <label class="g-label">媒体库</label>
                <GSelect
                  v-model="embyMappingForm.libraryId"
                  :options="embyLibraries.map(l => ({ label: l.name || l.id, value: l.id }))"
                  :disabled="!embyMappingForm.userId"
                  @change="handleLibraryChange"
                />
              </div>
              <div>
                <label class="g-label">分类</label>
                <input
                  v-model="embyMappingForm.qbCategory"
                  list="qb-emby-category-options"
                  placeholder="可选"
                  class="w-full h-9 px-3 text-sm bg-white text-gray-900 placeholder:text-gray-400 rounded shadow-border-light"
                />
                <datalist id="qb-emby-category-options">
                  <option v-for="c in categories" :key="c" :value="c" />
                </datalist>
              </div>
              <div>
                <label class="g-label">下载路径</label>
                <GInput v-model="embyMappingForm.downloadPath" placeholder="例如：D:\Downloads\Movies" />
              </div>
              <div class="flex gap-6">
                <div>
                  <label class="g-label">完成刷新</label>
                  <GSwitch v-model="embyMappingForm.autoRefresh" />
                </div>
                <div>
                  <label class="g-label">联删种子</label>
                  <GSwitch v-model="embyMappingForm.syncDelete" />
                </div>
              </div>
            </div>
            <div class="flex justify-end gap-2 mt-3">
              <GButton size="small" @click="resetEmbyMappingForm">重置</GButton>
              <GButton type="primary" size="small" :disabled="!selectedAccount" @click="createEmbyMapping">保存</GButton>
            </div>
          </div>

          <!-- 全局限速 -->
          <div v-else-if="settingsTab === 'speed'">
            <div class="space-y-4">
              <div>
                <label class="g-label">限速模式</label>
                <div class="flex items-center gap-2.5">
                  <GTag :type="transferLimits.speedLimitsMode === 1 ? 'success' : 'info'">
                    {{ transferLimits.speedLimitsMode === 1 ? '已开启' : '已关闭' }}
                  </GTag>
                  <GButton size="small" @click="toggleGlobalSpeedMode">切换</GButton>
                </div>
              </div>
              <div>
                <label class="g-label">下载限速(KiB/s)</label>
                <GInputNumber v-model="globalSpeedForm.downloadLimitKib" :min="0" :max="10485760" />
              </div>
              <div>
                <label class="g-label">上传限速(KiB/s)</label>
                <GInputNumber v-model="globalSpeedForm.uploadLimitKib" :min="0" :max="10485760" />
              </div>
              <div>
                <GButton type="primary" @click="applyGlobalSpeedLimits">保存</GButton>
              </div>
            </div>
          </div>

          <!-- 全局设置 -->
          <div v-else-if="settingsTab === 'preferences'" class="relative">
            <div v-if="preferencesLoading" class="absolute inset-0 z-10 flex items-center justify-center bg-white/70">
              <GSpin text="加载中..." />
            </div>
            <div class="space-y-4">
              <div>
                <label class="g-label">启用队列</label>
                <GSwitch v-model="preferencesForm.queueing_enabled" />
              </div>
              <div>
                <label class="g-label">最大活动下载数</label>
                <GInputNumber v-model="preferencesForm.max_active_downloads" :min="0" :max="999" />
              </div>
              <div>
                <label class="g-label">最大活动上传数</label>
                <GInputNumber v-model="preferencesForm.max_active_uploads" :min="0" :max="999" />
              </div>
              <div>
                <label class="g-label">最大活动Torrent数</label>
                <GInputNumber v-model="preferencesForm.max_active_torrents" :min="0" :max="999" />
              </div>
              <div>
                <label class="g-label">做种比率限制</label>
                <GSwitch v-model="preferencesForm.max_ratio_enabled" />
              </div>
              <div v-if="preferencesForm.max_ratio_enabled">
                <label class="g-label">最大做种比率</label>
                <GInputNumber v-model="preferencesForm.max_ratio" :min="0" :max="999" :step="0.1" />
              </div>
              <div>
                <label class="g-label">做种时间限制</label>
                <GSwitch v-model="preferencesForm.max_seeding_time_enabled" />
              </div>
              <div v-if="preferencesForm.max_seeding_time_enabled">
                <label class="g-label">最大做种时间(分)</label>
                <GInputNumber v-model="preferencesForm.max_seeding_time" :min="0" :max="525600" />
              </div>
              <div>
                <GButton type="primary" :loading="preferencesSaving" @click="savePreferences">保存</GButton>
              </div>
            </div>
          </div>

          <!-- qB日志 -->
          <div v-else-if="settingsTab === 'logs'">
            <div class="flex flex-wrap items-center gap-2.5 mb-2.5">
              <div class="flex items-center gap-2">
                <GSwitch v-model="qbLogAutoRefresh" />
                <span class="text-sm text-gray-600">{{ qbLogAutoRefresh ? '自动刷新' : '手动' }}</span>
              </div>
              <GCheckbox v-model="qbLogLevels.normal" label="普通" />
              <GCheckbox v-model="qbLogLevels.info" label="信息" />
              <GCheckbox v-model="qbLogLevels.warning" label="警告" />
              <GCheckbox v-model="qbLogLevels.critical" label="严重" />
              <GButton size="small" :loading="qbLogLoading" @click="fetchQbLogs">拉取</GButton>
              <GButton size="small" @click="clearQbLogs">清空</GButton>
            </div>
            <div class="max-h-[420px] overflow-y-auto">
              <GTable
                card-on-mobile
                :data="qbLogs"
                :columns="[
                  { key: 'timestamp', label: '时间', width: '170px' },
                  { key: 'type', label: '级别', width: '70px', slot: 'type' },
                  { key: 'message', label: '内容', slot: 'message', cardPriority: 'primary' }
                ]"
                row-key="id"
                class="[&_thead_th]:sticky [&_thead_th]:top-0 [&_thead_th]:z-10 [&_thead_th]:bg-gray-50"
              >
                <template #cell-type="{ row }">
                  <GTag :type="getLogTypeTag(row.type)">{{ getLogTypeText(row.type) }}</GTag>
                </template>
                <template #cell-message="{ row }">
                  <span class="block truncate" :title="row.message">{{ row.message }}</span>
                </template>
              </GTable>
            </div>
          </div>
        </div>
      </div>
    </GDrawer>

    <!-- 账户编辑弹窗 -->
    <GDialog v-model="accountDialogVisible" :title="editingAccount?.id ? '编辑账户' : '添加账户'" width="480px" :close-on-overlay="false">
      <div class="space-y-4">
        <div class="flex gap-4 max-sm:flex-col">
          <div class="flex-1">
            <label class="g-label">名称</label>
            <GInput v-model="accountForm.name" placeholder="如：主下载器" />
          </div>
          <div class="sm:w-[100px] sm:flex-none">
            <label class="g-label">启用</label>
            <div class="flex items-center gap-2 h-9">
              <GSwitch v-model="accountForm.enabled" />
              <span class="text-sm text-gray-600">{{ accountForm.enabled ? '启用' : '禁用' }}</span>
            </div>
          </div>
        </div>
        <div>
          <label class="g-label">服务器地址</label>
          <GInput v-model="accountForm.serverUrl" placeholder="如：http://proxy.example.com:8080" />
        </div>
        <div class="flex gap-4 max-sm:flex-col">
          <div class="flex-1">
            <label class="g-label">用户名</label>
            <GInput v-model="accountForm.username" placeholder="qBittorrent用户名" />
          </div>
          <div class="flex-1">
            <label class="g-label">密码</label>
            <GInput v-model="accountForm.password" type="password" placeholder="qBittorrent密码" />
          </div>
        </div>
        <div>
          <label class="g-label">默认保存路径</label>
          <GInput v-model="accountForm.defaultSavePath" placeholder="如：/downloads" />
        </div>
        <div>
          <label class="g-label">自动处理排除</label>
          <div class="flex items-center gap-2.5">
            <GSwitch v-model="accountForm.autoProcessExcluded" />
            <span class="text-sm text-gray-600">{{ accountForm.autoProcessExcluded ? '开启' : '关闭' }}</span>
            <template v-if="accountForm.autoProcessExcluded">
              <div class="w-[140px]">
                <GInputNumber v-model="accountForm.processExcludedIntervalMinutes" :min="1" :max="10080" />
              </div>
              <span class="text-[13px] text-gray-500">分钟</span>
            </template>
          </div>
        </div>
      </div>
      <template #footer>
        <GButton @click="accountDialogVisible = false">取消</GButton>
        <GButton type="primary" :loading="savingAccount" @click="saveAccount">保存</GButton>
      </template>
    </GDialog>
  </div>
</template>

<script setup>
import { ref, onMounted, onUnmounted, computed, watch } from 'vue'
import { toast } from '@/utils/toast'
import { confirmDialog } from '@/utils/confirm'
import {
  GButton, GCheckbox, GDialog, GDrawer, GInput, GInputNumber, GProgress, GSelect,
  GSpin, GSwitch, GTable, GTabs, GTag, GTextarea
} from '@/components/ui'
import GDropdown from '@/components/ui/GDropdown.vue'
import { useIsMobile } from '@/composables/useIsMobile'
import LucideIcon from '@/components/LucideIcon'
import { Client } from '@stomp/stompjs'
import {
  getQBAccounts, createQBAccount, updateQBAccount, deleteQBAccount, testQBConnection,
  getTorrents, getTorrentFiles, addTorrent as apiAddTorrent, addTorrentAdvanced as apiAddTorrentAdvanced, addTorrentFromFile as apiAddTorrentFromFile, deleteTorrent,
  pauseTorrent, resumeTorrent, renameTorrent as apiRenameTorrent, setFilePriority,
  processExcludedTerms as apiProcessExcluded, getExcludedTerms, addExcludedTerm as apiAddExcludedTerm, deleteExcludedTerm,
  importExcludedTerms, exportExcludedTerms, getCategories,
  getTransferLimits, setGlobalDownloadLimit, setGlobalUploadLimit, toggleSpeedLimitsMode,
  getPreferences, setPreferences, getMainLog
} from '@/api/qbittorrentApi'
import { embyAccountsApi } from '@/api/embyAccounts'
import { embyToolsApi } from '@/api/embyTools'
import { getWsBaseUrl } from '@/utils/desktopRuntime'
import { embyLibraryMappingsApi } from '@/api/embyLibraryMappings'
import { usePageRefresh } from '@/composables/usePageRefresh'

const getAccountDisplayLabel = (acc) => {
  if (!acc) return ''
  const name = String(acc.name || '').trim()
  const url = String(acc.serverUrl || '').trim()
  if (name && url) return `${name} (${url})`
  return name || url
}

const isMobile = useIsMobile()

const accounts = ref([])
const selectedAccount = ref(null)
const selectedAccountId = ref(null)
const torrents = ref([])
const torrentFiles = ref([])
const excludedTerms = ref([])
const categories = ref([])
const transferInfo = ref(null)
const transferLimits = ref({ downloadLimit: null, uploadLimit: null, speedLimitsMode: null })
const globalSpeedForm = ref({ downloadLimitKib: 0, uploadLimitKib: 0 })
const loading = ref(false)
const savingAccount = ref(false)
const addingTorrent = ref(false)
const processingExcluded = ref(false)
const statusFilter = ref('all')
const categoryFilter = ref('')

const settingsDrawerVisible = ref(false)
const settingsTab = ref('accounts')
const searchKeyword = ref('')
const tableHeight = computed(() => (isMobile.value ? undefined : 'calc(100dvh - 420px)'))

// 移动端卡片行尾只留「主操作 + ⋯」，其余入口与桌面按钮共用同一批 handler。
const onTorrentMobileCommand = (command, row) => {
  if (command === 'files') showFilesDialog(row)
  else if (command === 'rename') showRenameDialog(row)
  else if (command === 'toggle') toggleTorrent(row)
  else if (command === 'delete') confirmDeleteTorrent(row)
}

const accountDialogVisible = ref(false)
const addTorrentDialogVisible = ref(false)
const addTorrentTab = ref('url')
const filesDialogVisible = ref(false)
const renameDialogVisible = ref(false)
const renamingTorrent = ref(false)
const excludedImportInputRef = ref(null)
const embyAccounts = ref([])
const embyUsers = ref([])
const embyLibraries = ref([])
const embyMappings = ref([])
const embyMappingForm = ref({
  embyAccountId: null,
  userId: '',
  libraryId: '',
  libraryName: '',
  downloadPath: '',
  qbCategory: '',
  autoRefresh: true,
  syncDelete: true
})

const preferencesLoading = ref(false)
const preferencesSaving = ref(false)
const preferencesForm = ref({
  queueing_enabled: true,
  max_active_downloads: 3,
  max_active_uploads: 3,
  max_active_torrents: 5,
  max_ratio_enabled: false,
  max_ratio: 2,
  max_seeding_time_enabled: false,
  max_seeding_time: 60
})

const qbLogLoading = ref(false)
const qbLogAutoRefresh = ref(true)
const qbLogLevels = ref({ normal: true, info: true, warning: true, critical: true })
const qbLogLastKnownId = ref(0)
const qbLogs = ref([])
let qbLogTimer = null

const editingAccount = ref(null)
const accountForm = ref({
  name: '',
  serverUrl: '',
  username: '',
  password: '',
  defaultSavePath: '',
  enabled: true,
  autoProcessExcluded: false,
  processExcludedIntervalMinutes: 60
})

const addTorrentForm = ref({
  url: '',
  savePath: '',
  category: '',
  file: null,
  tags: '',
  paused: false,
  contentLayout: '',
  dlLimitKib: null,
  upLimitKib: null,
  ratioLimit: null,
  seedingTimeLimitMinutes: null,
  skipChecking: false,
  sequentialDownload: false,
  firstLastPiecePrio: false
})

const newExcludedTerm = ref('')
const currentTorrent = ref(null)
const renameTarget = ref(null)
const renameForm = ref({ name: '' })

let stompClient = null
let progressSubscription = null

const fetchAccounts = async () => {
  const res = await getQBAccounts()
  if (res.success) {
    accounts.value = res.data || []
    if (accounts.value.length > 0 && !selectedAccount.value) {
      selectAccount(accounts.value[0])
    }
  }
}

const selectAccount = (account) => {
  selectedAccount.value = account
  selectedAccountId.value = account.id
  loadCategories()
  loadTransferLimits()
  refreshTorrents()
}

const handleAccountChange = (val) => {
  const acc = accounts.value.find(a => a.id === val)
  if (acc) {
    selectAccount(acc)
  }
}

const loadEmbyAccounts = async () => {
  const res = await embyAccountsApi.list()
  if (res.success) {
    embyAccounts.value = res.data || []
  }
}

const loadEmbyMappings = async () => {
  if (!selectedAccount.value) return
  const res = await embyLibraryMappingsApi.list({ qbittorrentAccountId: selectedAccount.value.id })
  if (res.success) {
    embyMappings.value = res.data || []
  }
}

const resetEmbyMappingForm = () => {
  embyUsers.value = []
  embyLibraries.value = []
  embyMappingForm.value = {
    embyAccountId: null,
    userId: '',
    libraryId: '',
    libraryName: '',
    downloadPath: selectedAccount.value?.defaultSavePath || '',
    qbCategory: '',
    autoRefresh: true,
    syncDelete: true
  }
}

const handleEmbyAccountChange = async () => {
  embyMappingForm.value.userId = ''
  embyMappingForm.value.libraryId = ''
  embyMappingForm.value.libraryName = ''
  embyLibraries.value = []
  if (!embyMappingForm.value.embyAccountId) {
    embyUsers.value = []
    return
  }
  const res = await embyToolsApi.listUsers({ embyAccountId: embyMappingForm.value.embyAccountId })
  if (res.success) {
    embyUsers.value = res.data || []
  }
}

const handleEmbyUserChange = async () => {
  embyMappingForm.value.libraryId = ''
  embyMappingForm.value.libraryName = ''
  embyLibraries.value = []
  if (!embyMappingForm.value.embyAccountId || !embyMappingForm.value.userId) return
  const res = await embyToolsApi.listLibraries({
    embyAccountId: embyMappingForm.value.embyAccountId,
    userId: embyMappingForm.value.userId
  })
  if (res.success) {
    embyLibraries.value = res.data || []
  }
}

const handleLibraryChange = () => {
  const lib = (embyLibraries.value || []).find(l => l.id === embyMappingForm.value.libraryId)
  embyMappingForm.value.libraryName = lib?.name || lib?.id || ''
}

const createEmbyMapping = async () => {
  if (!selectedAccount.value) return
  const f = embyMappingForm.value
  if (!f.embyAccountId || !f.libraryId || !f.libraryName) {
    toast.warning('请完善映射信息')
    return
  }
  if (!String(f.qbCategory || '').trim() && !String(f.downloadPath || '').trim()) {
    toast.warning('请填写分类或下载路径')
    return
  }
  const res = await embyLibraryMappingsApi.create({
    embyAccountId: f.embyAccountId,
    qbittorrentAccountId: selectedAccount.value.id,
    libraryId: f.libraryId,
    libraryName: f.libraryName,
    downloadPath: f.downloadPath,
    qbCategory: f.qbCategory,
    autoRefresh: f.autoRefresh,
    syncDelete: f.syncDelete
  })
  if (res.success) {
    toast.success('保存成功')
    await loadEmbyMappings()
    resetEmbyMappingForm()
  } else {
    toast.error(res.message || '保存失败')
  }
}

const deleteEmbyMapping = async (id) => {
  try {
    await confirmDialog('确定删除该映射吗？', '确认删除', { type: 'warning' })
    const res = await embyLibraryMappingsApi.delete(id)
    if (res.success) {
      toast.success('已删除')
      loadEmbyMappings()
    }
  } catch (e) {}
}

const loadCategories = async () => {
  if (!selectedAccount.value) return
  const res = await getCategories(selectedAccount.value.id)
  if (res.success) {
    categories.value = (res.data || []).filter(Boolean)
  }
}

const loadTransferLimits = async () => {
  if (!selectedAccount.value) return
  const res = await getTransferLimits(selectedAccount.value.id)
  if (res.success) {
    transferLimits.value = {
      downloadLimit: res.data?.downloadLimit ?? null,
      uploadLimit: res.data?.uploadLimit ?? null,
      speedLimitsMode: res.data?.speedLimitsMode ?? null
    }
  }
}

const toggleGlobalSpeedMode = async () => {
  if (!selectedAccount.value) return
  const res = await toggleSpeedLimitsMode(selectedAccount.value.id)
  if (res.success) {
    await loadTransferLimits()
    toast.success('已切换')
  } else {
    toast.error(res.message || '切换失败')
  }
}

const applyGlobalSpeedLimits = async () => {
  if (!selectedAccount.value) return
  const accountId = selectedAccount.value.id
  const dl = Math.max(0, Number(globalSpeedForm.value.downloadLimitKib || 0)) * 1024
  const ul = Math.max(0, Number(globalSpeedForm.value.uploadLimitKib || 0)) * 1024
  const r1 = await setGlobalDownloadLimit(accountId, dl)
  if (!r1.success) {
    toast.error(r1.message || '设置下载限速失败')
    return
  }
  const r2 = await setGlobalUploadLimit(accountId, ul)
  if (!r2.success) {
    toast.error(r2.message || '设置上传限速失败')
    return
  }
  toast.success('已保存')
  await loadTransferLimits()
}

const loadPreferencesData = async () => {
  if (!selectedAccount.value) return
  preferencesLoading.value = true
  try {
    const res = await getPreferences(selectedAccount.value.id)
    if (res.success) {
      const d = res.data || {}
      preferencesForm.value = {
        ...preferencesForm.value,
        queueing_enabled: d.queueing_enabled ?? preferencesForm.value.queueing_enabled,
        max_active_downloads: d.max_active_downloads ?? preferencesForm.value.max_active_downloads,
        max_active_uploads: d.max_active_uploads ?? preferencesForm.value.max_active_uploads,
        max_active_torrents: d.max_active_torrents ?? preferencesForm.value.max_active_torrents,
        max_ratio_enabled: d.max_ratio_enabled ?? preferencesForm.value.max_ratio_enabled,
        max_ratio: d.max_ratio ?? preferencesForm.value.max_ratio,
        max_seeding_time_enabled: d.max_seeding_time_enabled ?? preferencesForm.value.max_seeding_time_enabled,
        max_seeding_time: d.max_seeding_time ?? preferencesForm.value.max_seeding_time
      }
    } else {
      toast.error(res.message || '获取设置失败')
    }
  } finally {
    preferencesLoading.value = false
  }
}

const savePreferences = async () => {
  if (!selectedAccount.value) return
  preferencesSaving.value = true
  try {
    const payload = { ...preferencesForm.value }
    const res = await setPreferences(selectedAccount.value.id, payload)
    if (res.success) {
      toast.success('保存成功')
    } else {
      toast.error(res.message || '保存失败')
    }
  } finally {
    preferencesSaving.value = false
  }
}

const clearQbLogs = () => {
  qbLogs.value = []
  qbLogLastKnownId.value = 0
}

const startQbLogPolling = () => {
  stopQbLogPolling()
  qbLogTimer = setInterval(() => {
    if (!settingsDrawerVisible.value) return
    if (!qbLogAutoRefresh.value) return
    fetchQbLogs()
  }, 2000)
}

const stopQbLogPolling = () => {
  if (qbLogTimer) {
    clearInterval(qbLogTimer)
    qbLogTimer = null
  }
}

const fetchQbLogs = async () => {
  if (!selectedAccount.value) return
  qbLogLoading.value = true
  try {
    const res = await getMainLog(selectedAccount.value.id, {
      lastKnownId: qbLogLastKnownId.value,
      normal: qbLogLevels.value.normal,
      info: qbLogLevels.value.info,
      warning: qbLogLevels.value.warning,
      critical: qbLogLevels.value.critical
    })
    if (res.success) {
      const items = Array.isArray(res.data) ? res.data : []
      if (items.length) {
        qbLogs.value.push(...items)
        const maxId = items.reduce((m, it) => Math.max(m, Number(it.id || 0)), qbLogLastKnownId.value)
        qbLogLastKnownId.value = maxId
        if (qbLogs.value.length > 2000) {
          qbLogs.value.splice(0, qbLogs.value.length - 2000)
        }
      }
    } else {
      toast.error(res.message || '拉取日志失败')
    }
  } finally {
    qbLogLoading.value = false
  }
}

const getLogTypeText = (t) => {
  const v = Number(t)
  if (v === 1) return 'N'
  if (v === 2) return 'I'
  if (v === 4) return 'W'
  if (v === 8) return 'C'
  return String(t ?? '')
}

const getLogTypeTag = (t) => {
  const v = Number(t)
  if (v === 8) return 'danger'
  if (v === 4) return 'warning'
  if (v === 2) return 'info'
  return ''
}

const refreshTorrents = async () => {
  if (!selectedAccount.value) return
  loading.value = true
  try {
    const res = await getTorrents(selectedAccount.value.id)
    if (res.success) {
      torrents.value = res.data || []
    }
  } finally {
    loading.value = false
  }
}

const showAccountDialog = (account = null) => {
  editingAccount.value = account
  if (account) {
    accountForm.value = { ...account, password: '' }
  } else {
    accountForm.value = {
      name: '',
      serverUrl: '',
      username: '',
      password: '',
      defaultSavePath: '',
      enabled: true,
      autoProcessExcluded: false,
      processExcludedIntervalMinutes: 60
    }
  }
  accountDialogVisible.value = true
}

const saveAccount = async () => {
  savingAccount.value = true
  try {
    const res = editingAccount.value?.id
      ? await updateQBAccount(editingAccount.value.id, accountForm.value)
      : await createQBAccount(accountForm.value)
    if (res.success) {
      toast.success('保存成功')
      accountDialogVisible.value = false
      await fetchAccounts()
    } else {
      toast.error(res.message || '保存失败')
    }
  } finally {
    savingAccount.value = false
  }
}

const showAddTorrentDialog = () => {
  addTorrentForm.value = {
    url: '',
    savePath: selectedAccount.value?.defaultSavePath || '',
    category: '',
    file: null,
    tags: '',
    paused: false,
    contentLayout: '',
    dlLimitKib: null,
    upLimitKib: null,
    ratioLimit: null,
    seedingTimeLimitMinutes: null,
    skipChecking: false,
    sequentialDownload: false,
    firstLastPiecePrio: false
  }
  addTorrentTab.value = 'url'
  addTorrentDialogVisible.value = true
}

const onTorrentFileSelected = (uploadFile) => {
  const raw = uploadFile?.raw || uploadFile
  addTorrentForm.value.file = raw || null
}

const onTorrentFileRemoved = () => {
  addTorrentForm.value.file = null
}

const addTorrent = async () => {
  if (!selectedAccount.value) return
  const isUrlMode = addTorrentTab.value === 'url'
  if (isUrlMode && !addTorrentForm.value.url.trim()) {
    toast.warning('请输入下载链接')
    return
  }
  if (!isUrlMode && !addTorrentForm.value.file) {
    toast.warning('请选择种子文件')
    return
  }
  addingTorrent.value = true
  try {
    const base = {
      savePath: addTorrentForm.value.savePath,
      category: addTorrentForm.value.category,
      tags: addTorrentForm.value.tags,
      paused: addTorrentForm.value.paused,
      contentLayout: addTorrentForm.value.contentLayout,
      dlLimit: addTorrentForm.value.dlLimitKib != null ? Math.max(0, Number(addTorrentForm.value.dlLimitKib)) * 1024 : undefined,
      upLimit: addTorrentForm.value.upLimitKib != null ? Math.max(0, Number(addTorrentForm.value.upLimitKib)) * 1024 : undefined,
      ratioLimit: addTorrentForm.value.ratioLimit != null ? Number(addTorrentForm.value.ratioLimit) : undefined,
      seedingTimeLimit: addTorrentForm.value.seedingTimeLimitMinutes != null ? Math.max(0, Number(addTorrentForm.value.seedingTimeLimitMinutes)) : undefined,
      skipChecking: addTorrentForm.value.skipChecking,
      sequentialDownload: addTorrentForm.value.sequentialDownload,
      firstLastPiecePrio: addTorrentForm.value.firstLastPiecePrio
    }
    const accountId = selectedAccount.value.id
    const res = isUrlMode
      ? await apiAddTorrentAdvanced(accountId, { ...base, urls: addTorrentForm.value.url })
      : await apiAddTorrentFromFile(accountId, addTorrentForm.value.file, base)

    if (res.success) {
      toast.success('添加成功')
      addTorrentDialogVisible.value = false
      refreshTorrents()
    } else {
      toast.error(res.message || '添加失败')
    }
  } finally {
    addingTorrent.value = false
  }
}

const toggleTorrent = async (torrent) => {
  const state = String(torrent?.state || '')
  const isPaused = state.startsWith('paused') || state.startsWith('stopped')
  const res = isPaused
    ? await resumeTorrent(selectedAccount.value.id, torrent.hash)
    : await pauseTorrent(selectedAccount.value.id, torrent.hash)
  if (res.success && res.data) {
    toast.success(isPaused ? '已恢复' : '已暂停')
    refreshTorrents()
  }
}

const confirmDeleteTorrent = (torrent) => {
  confirmDialog('确定要删除这个任务吗？', '确认删除', {
    type: 'warning',
    showCloseButton: false
  }).then(async () => {
    const res = await deleteTorrent(selectedAccount.value.id, torrent.hash, false)
    if (res.success) {
      toast.success('删除成功')
      refreshTorrents()
    }
  }).catch(() => {})
}

const showFilesDialog = async (torrent) => {
  currentTorrent.value = torrent
  const res = await getTorrentFiles(selectedAccount.value.id, torrent.hash)
  if (res.success) {
    torrentFiles.value = res.data || []
    filesDialogVisible.value = true
  }
}

const toggleFileDownload = async (file) => {
  if (!selectedAccount.value || !currentTorrent.value) return
  const newPriority = file.priority === 0 ? 1 : 0
  const res = await setFilePriority(selectedAccount.value.id, currentTorrent.value.hash, [file.index], newPriority)
  if (res.success && res.data) {
    file.priority = newPriority
    toast.success(newPriority === 0 ? '已暂停' : '已恢复')
  } else {
    toast.error(res.message || '操作失败')
  }
}

const showRenameDialog = (torrent) => {
  renameTarget.value = torrent
  renameForm.value = { name: torrent?.name || '' }
  renameDialogVisible.value = true
}

const submitRenameTorrent = async () => {
  if (!selectedAccount.value || !renameTarget.value) return
  const name = String(renameForm.value?.name || '').trim()
  if (!name) {
    toast.warning('请输入新名称')
    return
  }
  renamingTorrent.value = true
  try {
    const res = await apiRenameTorrent(selectedAccount.value.id, renameTarget.value.hash, name)
    if (res.success && res.data) {
      toast.success('保存成功')
      renameDialogVisible.value = false
      refreshTorrents()
    } else {
      toast.error(res.message || '保存失败')
    }
  } finally {
    renamingTorrent.value = false
  }
}

const addExcludedTerm = async () => {
  if (!newExcludedTerm.value.trim() || !selectedAccount.value) return
  const res = await apiAddExcludedTerm(selectedAccount.value.id, {
    term: newExcludedTerm.value.trim(),
    description: ''
  })
  if (res.success) {
    excludedTerms.value.push(res.data)
    newExcludedTerm.value = ''
  }
}

const removeExcludedTerm = async (termId) => {
  const res = await deleteExcludedTerm(termId)
  if (res.success) {
    excludedTerms.value = excludedTerms.value.filter(t => t.id !== termId)
  }
}

const exportExcludedTermsToFile = async () => {
  if (!selectedAccount.value) return
  const res = await exportExcludedTerms(selectedAccount.value.id)
  if (!res.success) {
    toast.error(res.message || '导出失败')
    return
  }
  const json = JSON.stringify(res.data || [], null, 2)
  const blob = new Blob([json], { type: 'application/json' })
  const url = URL.createObjectURL(blob)
  const a = document.createElement('a')
  a.href = url
  a.download = `qb_excluded_terms_${selectedAccount.value.id}.json`
  a.click()
  URL.revokeObjectURL(url)
}

const triggerImportExcludedTerms = () => {
  if (!excludedImportInputRef.value) return
  excludedImportInputRef.value.value = ''
  excludedImportInputRef.value.click()
}

const handleExcludedImportChange = async (event) => {
  const file = event?.target?.files?.[0]
  if (!file || !selectedAccount.value) return
  try {
    const text = await file.text()
    const items = JSON.parse(text)
    if (!Array.isArray(items)) {
      toast.error('文件格式无效')
      return
    }
    const res = await importExcludedTerms(selectedAccount.value.id, items)
    if (!res.success) {
      toast.error(res.message || '导入失败')
      return
    }
    toast.success('导入成功')
    const latest = await getExcludedTerms(selectedAccount.value.id)
    if (latest.success) excludedTerms.value = latest.data || []
  } catch (e) {
    toast.error('导入失败')
  }
}

const processExcluded = async () => {
  processingExcluded.value = true
  try {
    await apiProcessExcluded(selectedAccount.value.id)
    toast.success('处理完成')
    refreshTorrents()
  } finally {
    processingExcluded.value = false
  }
}

const connectWebSocket = () => {
  stompClient = new Client({
    brokerURL: getWsBaseUrl(),
    reconnectDelay: 5000
  })
  stompClient.onConnect = () => {
    progressSubscription = stompClient.subscribe('/topic/qbittorrent-progress', (message) => {
      const data = JSON.parse(message.body)
      if (selectedAccount.value && data.accountId === selectedAccount.value.id) {
        torrents.value = data.torrents || []
        transferInfo.value = data.transferInfo
        if (Array.isArray(data.categories)) {
          categories.value = data.categories.filter(Boolean)
        }
      }
    })
  }
  stompClient.activate()
}

const disconnectWebSocket = () => {
  if (progressSubscription) {
    progressSubscription.unsubscribe()
  }
  if (stompClient) {
    stompClient.deactivate()
  }
}

const formatBytes = (bytes) => {
  const b = Number(bytes || 0)
  if (!b) return '0 B'
  const units = ['B', 'KB', 'MB', 'GB', 'TB']
  let v = b
  let i = 0
  while (v >= 1024 && i < units.length - 1) {
    v /= 1024
    i++
  }
  return `${v.toFixed(i === 0 ? 0 : 2)} ${units[i]}`
}

const formatSpeed = (bytesPerSec) => {
  return formatBytes(bytesPerSec) + '/s'
}

const getStateType = (state) => {
  const types = {
    downloading: 'primary',
    uploading: 'success',
    stalledDL: 'warning',
    stalledUP: 'info',
    pausedDL: 'info',
    pausedUP: 'info',
    stoppedDL: 'info',
    stoppedUP: 'info',
    error: 'danger',
    missingFiles: 'danger'
  }
  return types[state] || 'info'
}

const getStateText = (state) => {
  const texts = {
    downloading: '下载中',
    uploading: '上传中',
    stalledDL: '等待下载',
    stalledUP: '等待上传',
    pausedDL: '已暂停',
    pausedUP: '已暂停(完成)',
    stoppedDL: '已停止',
    stoppedUP: '已停止(完成)',
    error: '错误',
    missingFiles: '文件丢失'
  }
  return texts[state] || state
}

const getProgressStatus = (torrent) => {
  if (torrent.progress >= 1) return 'success'
  if (torrent.state === 'error' || torrent.state === 'missingFiles') return 'exception'
  return ''
}

const getPriorityType = (priority) => {
  if (priority === 0) return 'danger'
  if (priority === 1) return 'info'
  if (priority >= 6) return 'success'
  return 'warning'
}

const getPriorityText = (priority) => {
  if (priority === 0) return '不下载'
  if (priority === 1) return '正常'
  if (priority >= 6) return '高优先级'
  return '优先级 ' + priority
}

const getStateGroup = (torrent) => {
  const state = String(torrent?.state || '').trim()
  const p = Number(torrent?.progress || 0)
  if (state === 'error' || state === 'missingFiles') return 'error'
  if (state.startsWith('paused') || state.startsWith('stopped')) return p >= 1 ? 'completed' : 'paused'
  if (state.startsWith('queued')) return 'queued'
  if (state.includes('downloading') || state.endsWith('DL') || state.includes('metaDL') || state.includes('forcedDL') || state.includes('stalledDL')) return 'downloading'
  if (state.includes('uploading') || state.endsWith('UP') || state.includes('forcedUP') || state.includes('stalledUP')) return 'seeding'
  if (p >= 1) return 'completed'
  return 'other'
}

const filteredTorrents = computed(() => {
  let result = torrents.value
  if (statusFilter.value !== 'all') {
    result = result.filter(t => getStateGroup(t) === statusFilter.value)
  }
  if (categoryFilter.value) {
    result = result.filter(t => t.category === categoryFilter.value)
  }
  if (searchKeyword.value) {
    const kw = searchKeyword.value.toLowerCase()
    result = result.filter(t => t.name?.toLowerCase().includes(kw))
  }
  return result
})

const completedCount = computed(() => {
  return torrents.value.filter(t => getStateGroup(t) === 'completed').length
})

const isPaused = (row) => {
  const state = String(row?.state || '')
  return state.startsWith('paused') || state.startsWith('stopped')
}

watch(settingsTab, async (tab) => {
  if (tab === 'excluded' && selectedAccount.value) {
    const res = await getExcludedTerms(selectedAccount.value.id)
    if (res.success) excludedTerms.value = res.data || []
  } else if (tab === 'emby' && selectedAccount.value) {
    await Promise.all([loadEmbyAccounts(), loadEmbyMappings()])
    resetEmbyMappingForm()
  } else if (tab === 'speed' && selectedAccount.value) {
    await loadTransferLimits()
    globalSpeedForm.value = {
      downloadLimitKib: transferLimits.value.downloadLimit != null ? Math.round(Number(transferLimits.value.downloadLimit) / 1024) : 0,
      uploadLimitKib: transferLimits.value.uploadLimit != null ? Math.round(Number(transferLimits.value.uploadLimit) / 1024) : 0
    }
  } else if (tab === 'preferences' && selectedAccount.value) {
    await loadPreferencesData()
  } else if (tab === 'logs' && selectedAccount.value) {
    qbLogs.value = []
    qbLogLastKnownId.value = 0
    await fetchQbLogs()
    startQbLogPolling()
  }
})

watch(settingsDrawerVisible, (visible) => {
  if (!visible) {
    stopQbLogPolling()
  }
})

// 顶栏刷新：BT 账号 + 分类（种子列表由 WebSocket 实时推送，无需手动重拉）
usePageRefresh(() => Promise.all([fetchAccounts(), loadCategories()]))

onMounted(() => {
  fetchAccounts()
  connectWebSocket()
})

onUnmounted(() => {
  disconnectWebSocket()
  stopQbLogPolling()
})
</script>
