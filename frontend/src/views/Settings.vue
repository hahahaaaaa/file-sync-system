<template>
  <div class="space-y-6">
    <div>
      <h1 class="text-2xl font-semibold tracking-heading text-gray-900">{{ isLogPage ? '系统日志' : '系统设置' }}</h1>
      <p class="mt-1 text-sm text-gray-500">{{ isLogPage ? '实时推送后端日志' : '管理您的账号、缓存和同步规则' }}</p>
    </div>
    <input
      ref="whitelistImportInputRef"
      type="file"
      accept="application/json"
      class="hidden"
      @change="handleWhitelistImportChange"
    />
    <input
      ref="blacklistImportInputRef"
      type="file"
      accept="application/json"
      class="hidden"
      @change="handleBlacklistImportChange"
    />

    <template v-if="!isLogPage">
    <GAlert
      v-if="rateLimitStatus && rateLimitStatus.rateLimited"
      type="warning"
      :title="'⚠️ API风控中 - 剩余等待 ' + rateLimitStatus.remainingSeconds + ' 秒'"
    >
      <div class="mt-2 flex items-center gap-3">
        <span>待处理请求: {{ rateLimitStatus.pendingCount }} 个</span>
        <GButton size="small" @click="clearRateLimit">手动清除风控</GButton>
        <GButton size="small" @click="clearPendingQueue">清除队列</GButton>
      </div>
    </GAlert>

    <GAlert
      v-if="cloud115IssueStatus.blocked"
      type="error"
      title="115账号异常，需要手机验证激活"
    >
      <div class="mt-1 flex flex-wrap items-center justify-between gap-3">
        <div>
          <div>系统已暂停所有115相关任务的继续执行；请在手机115 App内完成验证/激活。</div>
          <div v-if="cloud115IssueStatus.captchaUrl" class="mt-1">
            验证链接：<a :href="cloud115IssueStatus.captchaUrl" target="_blank" rel="noreferrer" class="break-all underline">{{ cloud115IssueStatus.captchaUrl }}</a>
          </div>
        </div>
        <GButton type="primary" :loading="clearingCloud115Issue" @click="clearCloud115Issue">已完成验证，继续运行</GButton>
      </div>
    </GAlert>

    <!-- Account Management & Cache Management -->
    <div class="grid grid-cols-1 gap-6 md:grid-cols-2">
      <!-- Account Management -->
      <div class="g-card p-5">
        <div class="mb-4 flex flex-wrap items-start justify-between gap-4 max-md:flex-col">
          <div class="flex min-w-0 items-center gap-3">
            <div class="flex h-10 w-10 shrink-0 items-center justify-center rounded-md bg-gray-50 text-gray-600 shadow-border-light">
              <LucideIcon name="User" :size="18" />
            </div>
            <div class="min-w-0">
              <h3 class="text-base font-semibold text-gray-900">云账户</h3>
              <p class="mt-0.5 text-xs text-gray-500">管理115、对象存储与Emby账号</p>
            </div>
          </div>
          <GButton type="primary" icon="Plus" class="shrink-0 max-md:w-full max-md:h-11" @click="handleAddAccount">添加账号</GButton>
        </div>

        <GTabs
          v-model="accountTab"
          :tabs="[
            { label: '115网盘', name: 'cloud115' },
            { label: '百度网盘', name: 'baiduPan' },
            { label: '对象存储', name: 'objectStorage' },
            { label: 'Emby', name: 'emby' },
            { label: 'qBittorrent', name: 'qbittorrent' }
          ]"
        >
          <div v-if="accountTab === 'cloud115'" class="space-y-3">
            <div v-if="!authStatus.authenticated" class="flex items-start gap-3 rounded-md bg-warning-light p-3 text-warning-text">
              <LucideIcon name="AlertTriangle" :size="18" class="mt-0.5 shrink-0" />
              <div>
                <h4 class="text-sm font-medium">未授权</h4>
                <p class="mt-0.5 text-sm opacity-90">{{ cloud115AuthTip }}</p>
              </div>
            </div>

            <div class="space-y-3">
              <div
                v-for="account in accounts"
                :key="account.accountId"
                class="flex items-center gap-3 rounded-md p-3 shadow-border-light transition-colors"
                :class="[isAccountEffectivelyActive(account) ? 'bg-gray-50' : 'bg-white', isAccountInvalid(account) ? 'opacity-60' : '']"
              >
                <div class="flex h-9 w-9 shrink-0 items-center justify-center rounded-pill bg-gray-100 text-gray-500">
                  <LucideIcon name="User" :size="16" />
                </div>
                <div class="min-w-0 flex-1">
                  <div class="truncate text-sm font-medium text-gray-900">{{ account.accountName || account.accountId }}</div>
                  <div class="mt-0.5 flex flex-wrap items-center gap-x-3 gap-y-0.5 text-xs text-gray-500">
                    <span class="truncate">标识: {{ account.accountName || account.accountId }}</span>
                    <span class="inline-flex shrink-0 items-center gap-1">
                      <LucideIcon name="Clock" :size="12" />
                      过期: {{ formatDate(account.expiresAt) }}
                    </span>
                  </div>
                </div>
                <GTag :type="accountStatusType(account)">{{ accountStatusText(account) }}</GTag>
                <div class="flex shrink-0 items-center gap-1.5">
                  <GButton
                    v-if="!isAccountEffectivelyActive(account)"
                    size="small"
                    type="primary"
                    icon="Check"
                    :title="isAccountInvalid(account) ? '重新激活' : '激活'"
                    @click="handleAccountActivation(account)"
                  />
                  <GButton size="small" icon="Pencil" title="编辑账号" @click="openAccountEdit(account)" />
                  <GButton size="small" type="danger" icon="Trash2" title="删除账号" @click="deleteAccount(account)" />
                </div>
              </div>

              <GEmpty v-if="accounts.length === 0" description="暂无账号，请点击上方按钮添加" />
            </div>
          </div>

          <div v-else-if="accountTab === 'baiduPan'" class="space-y-3">
            <div v-if="!baiduAuthStatus.authenticated" class="flex items-start gap-3 rounded-md bg-warning-light p-3 text-warning-text">
              <LucideIcon name="AlertTriangle" :size="18" class="mt-0.5 shrink-0" />
              <div>
                <h4 class="text-sm font-medium">未授权</h4>
                <p class="mt-0.5 text-sm opacity-90">{{ baiduAuthTip }}</p>
              </div>
            </div>

            <div v-else class="flex flex-wrap items-center gap-2">
              <GButton type="primary" :loading="fetchingBaiduUinfo" @click="fetchBaiduUinfo">获取用户信息</GButton>
              <GButton :loading="fetchingBaiduQuota" @click="fetchBaiduQuota">获取容量信息</GButton>
              <div class="flex items-center gap-3 text-sm text-gray-600">
                <span v-if="baiduUinfo?.baidu_name">账号：{{ baiduUinfo.baidu_name }}</span>
                <span v-if="baiduQuota?.total">总容量：{{ formatBytes(baiduQuota.total) }}</span>
                <span v-if="baiduQuota?.used">已用：{{ formatBytes(baiduQuota.used) }}</span>
              </div>
            </div>

            <div class="space-y-3">
              <div
                v-for="account in baiduAccounts"
                :key="account.accountId"
                class="flex items-center gap-3 rounded-md p-3 shadow-border-light transition-colors"
                :class="[isAccountEffectivelyActive(account) ? 'bg-gray-50' : 'bg-white', isAccountInvalid(account) ? 'opacity-60' : '']"
              >
                <div class="flex h-9 w-9 shrink-0 items-center justify-center rounded-pill bg-gray-100 text-gray-500">
                  <LucideIcon name="User" :size="16" />
                </div>
                <div class="min-w-0 flex-1">
                  <div class="truncate text-sm font-medium text-gray-900">{{ account.accountName || account.accountId }}</div>
                  <div class="mt-0.5 flex flex-wrap items-center gap-x-3 gap-y-0.5 text-xs text-gray-500">
                    <span class="truncate">标识: {{ account.accountName || account.accountId }}</span>
                    <span class="inline-flex shrink-0 items-center gap-1">
                      <LucideIcon name="Clock" :size="12" />
                      过期: {{ formatDate(account.expiresAt) }}
                    </span>
                  </div>
                </div>
                <GTag :type="accountStatusType(account)">{{ accountStatusText(account) }}</GTag>
                <div class="flex shrink-0 items-center gap-1.5">
                  <GButton
                    v-if="!isAccountEffectivelyActive(account)"
                    size="small"
                    type="primary"
                    icon="Check"
                    :title="isAccountInvalid(account) ? '重新激活' : '激活'"
                    @click="handleAccountActivation(account)"
                  />
                  <GButton size="small" icon="Pencil" title="编辑账号" @click="openAccountEdit(account)" />
                  <GButton size="small" type="danger" icon="Trash2" title="删除账号" @click="deleteAccount(account)" />
                </div>
              </div>

              <GEmpty v-if="baiduAccounts.length === 0" description="暂无账号，请点击上方按钮添加" />
            </div>
          </div>

          <div v-else-if="accountTab === 'objectStorage'">
            <GTable
              v-if="objectAccounts.length > 0"
              card-on-mobile
              :data="objectAccounts"
              :columns="[
                { key: 'id', label: 'ID', width: '70px', cardPriority: 'hidden' },
                { key: 'name', label: '名称', slot: 'name', cardPriority: 'primary' },
                { key: 'provider', label: '厂商', width: '110px', slot: 'provider' },
                { key: 'bucket', label: 'Bucket/路径', slot: 'bucket' },
                { key: 'prefix', label: 'Prefix', slot: 'prefix', cardPriority: 'hidden' },
                { key: 'enabled', label: '启用', width: '80px', slot: 'enabled' },
                { key: 'policy', label: '风控策略', width: '170px', slot: 'policy' },
                { key: 'wait', label: '等待(秒)', width: '140px', slot: 'wait' },
                { key: 'email', label: '邮件', width: '70px', slot: 'email' },
                { key: 'ops', label: '操作', width: '150px', align: 'center', slot: 'ops' }
              ]"
              row-key="id"
            >
              <template #cell-name="{ row }"><span class="block truncate" :title="row.name">{{ row.name }}</span></template>
              <template #cell-provider="{ row }">
                <GTag :type="row.provider === 'WEBDAV' ? 'warning' : 'info'">{{ getProviderLabel(row.provider) }}</GTag>
              </template>
              <template #cell-bucket="{ row }"><span class="block truncate" :title="row.bucket">{{ row.bucket }}</span></template>
              <template #cell-prefix="{ row }"><span class="block truncate" :title="row.prefix">{{ row.prefix }}</span></template>
              <template #cell-enabled="{ row }">
                <GTag :type="row.enabled ? 'success' : 'info'">{{ row.enabled ? '启用' : '禁用' }}</GTag>
              </template>
              <template #cell-policy="{ row }">
                <GSelect
                  v-if="rateLimitPolicyForms[policyKey(row.provider, null, row.id)]"
                  v-model="rateLimitPolicyForms[policyKey(row.provider, null, row.id)].strategy"
                  :options="rateLimitStrategyOptions"
                  size="small"
                />
                <span v-else>-</span>
              </template>
              <template #cell-wait="{ row }">
                <GInputNumber
                  v-if="rateLimitPolicyForms[policyKey(row.provider, null, row.id)]"
                  v-model="rateLimitPolicyForms[policyKey(row.provider, null, row.id)].waitSeconds"
                  :min="60"
                  :max="7200"
                />
                <span v-else>-</span>
              </template>
              <template #cell-email="{ row }">
                <GSwitch
                  v-if="rateLimitPolicyForms[policyKey(row.provider, null, row.id)]"
                  v-model="rateLimitPolicyForms[policyKey(row.provider, null, row.id)].emailNotify"
                />
                <span v-else>-</span>
              </template>
              <template #cell-ops="{ row }">
                <div class="flex items-center justify-center gap-1.5">
                  <GButton
                    size="small"
                    icon="Check"
                    title="保存风控策略"
                    :loading="rateLimitPolicyForms[policyKey(row.provider, null, row.id)]?.saving"
                    @click="saveRateLimitPolicy(row.provider, null, row.id)"
                  />
                  <GButton size="small" icon="Pencil" title="编辑" @click="openObjectAccountEdit(row)" />
                  <GButton size="small" type="danger" icon="Trash2" title="删除" @click="deleteObjectAccount(row)" />
                </div>
              </template>
            </GTable>

            <GEmpty v-else description="暂无对象存储账号，请点击上方按钮添加" />
          </div>

          <div v-else-if="accountTab === 'emby'">
            <GTable
              v-if="embyAccounts.length > 0"
              :data="embyAccounts"
              :columns="[
                { key: 'id', label: 'ID', width: '70px' },
                { key: 'name', label: '名称', slot: 'name' },
                { key: 'serverUrl', label: '地址', slot: 'serverUrl' },
                { key: 'status', label: '状态', width: '90px', slot: 'status' },
                { key: 'lastProbeTime', label: '探测时间', width: '170px', slot: 'probe' },
                { key: 'errorMessage', label: '异常信息', slot: 'error' },
                { key: 'enabled', label: '启用', width: '80px', slot: 'enabled' },
                { key: 'ops', label: '操作', width: '120px', align: 'center', slot: 'ops', stickyRight: true, cardPriority: 'action' }
              ]"
              row-key="id"
            >
              <template #cell-name="{ row }"><span class="block truncate" :title="row.name">{{ row.name }}</span></template>
              <template #cell-serverUrl="{ row }"><span class="block truncate" :title="row.serverUrl">{{ row.serverUrl }}</span></template>
              <template #cell-status="{ row }">
                <GTag :type="row.status === 'ONLINE' ? 'success' : (row.status === 'OFFLINE' ? 'danger' : 'info')">
                  {{ row.status === 'ONLINE' ? '在线' : (row.status === 'OFFLINE' ? '离线' : '未知') }}
                </GTag>
              </template>
              <template #cell-probe="{ row }">{{ formatDate(row.lastProbeTime) }}</template>
              <template #cell-error="{ row }"><span class="block truncate" :title="row.errorMessage">{{ row.errorMessage }}</span></template>
              <template #cell-enabled="{ row }">
                <GTag :type="row.enabled ? 'success' : 'info'">{{ row.enabled ? '启用' : '禁用' }}</GTag>
              </template>
              <template #cell-ops="{ row }">
                <div class="flex items-center justify-center gap-1.5">
                  <GButton size="small" icon="Pencil" title="编辑" @click="openEmbyAccountEdit(row)" />
                  <GButton size="small" type="danger" icon="Trash2" title="删除" @click="deleteEmbyAccount(row)" />
                </div>
              </template>
            </GTable>

            <GEmpty v-else description="暂无Emby账号，请点击上方按钮添加" />
          </div>

          <div v-else-if="accountTab === 'qbittorrent'">
            <GTable
              v-if="qbAccounts.length > 0"
              :data="qbAccounts"
              :columns="[
                { key: 'id', label: 'ID', width: '70px' },
                { key: 'name', label: '名称', slot: 'name' },
                { key: 'serverUrl', label: '地址', slot: 'serverUrl' },
                { key: 'username', label: '用户名', width: '100px' },
                { key: 'enabled', label: '启用', width: '80px', slot: 'enabled' },
                { key: 'ops', label: '操作', width: '120px', align: 'center', slot: 'ops', stickyRight: true, cardPriority: 'action' }
              ]"
              row-key="id"
            >
              <template #cell-name="{ row }"><span class="block truncate" :title="row.name">{{ row.name }}</span></template>
              <template #cell-serverUrl="{ row }"><span class="block truncate" :title="row.serverUrl">{{ row.serverUrl }}</span></template>
              <template #cell-enabled="{ row }">
                <GTag :type="row.enabled ? 'success' : 'info'">{{ row.enabled ? '启用' : '禁用' }}</GTag>
              </template>
              <template #cell-ops="{ row }">
                <div class="flex items-center justify-center gap-1.5">
                  <GButton size="small" icon="Zap" title="测试连接" :loading="row.testing" @click="testQbAccount(row)" />
                  <GButton size="small" icon="Pencil" title="编辑" @click="openQbEdit(row)" />
                  <GButton size="small" type="danger" icon="Trash2" title="删除" @click="deleteQbAccount(row)" />
                </div>
              </template>
            </GTable>

            <GEmpty v-else description="暂无qBittorrent账号，请点击上方按钮添加" />
          </div>
        </GTabs>
      </div>

      <!-- Cache Management -->
      <div class="g-card p-5">
        <div class="mb-4 flex flex-wrap items-start justify-between gap-4 max-md:flex-col">
          <div class="flex min-w-0 items-center gap-3">
            <div class="flex h-10 w-10 shrink-0 items-center justify-center rounded-md bg-gray-50 text-gray-600 shadow-border-light">
              <LucideIcon name="FolderOpen" :size="18" />
            </div>
            <div class="min-w-0">
              <h3 class="text-base font-semibold text-gray-900">目录树缓存</h3>
              <p class="mt-0.5 text-xs text-gray-500">全量目录结构与文件信息缓存</p>
            </div>
          </div>
          <div class="flex shrink-0 items-center gap-2 max-md:w-full max-md:justify-end max-md:shrink">
            <GButton type="primary" icon="RefreshCw" :loading="treeCacheStatus.refreshing" @click="refreshTreeCache">
              {{ treeCacheStatus.refreshing ? '刷新中' : '立即刷新' }}
            </GButton>
            <GButton type="danger" icon="Trash2" :disabled="treeCacheStatus.refreshing" @click="clearTreeCache">清空缓存</GButton>
          </div>
        </div>

        <div class="grid grid-cols-2 gap-4">
          <div class="rounded-md bg-gray-50 p-3 shadow-border-light">
            <div class="text-xs text-gray-500">{{ treeCacheStatus.ready ? '已缓存目录' : '加载中目录' }}</div>
            <div class="mt-1 text-xl font-semibold text-gray-900">{{ treeCacheStatus.ready ? treeCacheStatus.nodeCount : treeCacheStatus.refreshDiscoveredDirs }}</div>
          </div>
          <div class="rounded-md bg-gray-50 p-3 shadow-border-light">
            <div class="text-xs text-gray-500">{{ treeCacheStatus.ready ? '已缓存文件' : '加载中文件' }}</div>
            <div class="mt-1 text-xl font-semibold text-gray-900">{{ treeCacheStatus.ready ? treeCacheStatus.fileCount : treeCacheStatus.refreshFileCountSoFar }}</div>
          </div>
          <div class="rounded-md bg-gray-50 p-3 shadow-border-light">
            <div class="text-xs text-gray-500">缓存状态</div>
            <div class="mt-1.5 flex items-center gap-1.5">
              <GTag :type="treeCacheStatus.dirty ? 'warning' : 'success'">
                {{ treeCacheStatus.dirty ? '待更新' : '已同步' }}
              </GTag>
              <GTag v-if="treeCacheStatus.refreshing" type="blue">
                <LucideIcon name="RefreshCw" :size="12" class="animate-spin" />
                <span>刷新中</span>
              </GTag>
            </div>
          </div>
          <div class="rounded-md bg-gray-50 p-3 shadow-border-light">
            <div class="text-xs text-gray-500">上次刷新</div>
            <div class="mt-1 text-sm text-gray-900">{{ formatDate(treeCacheStatus.lastSuccessEpochMs) }}</div>
          </div>
        </div>

        <div class="mt-4 flex items-start gap-2 text-xs text-gray-500">
          <LucideIcon name="Info" :size="14" class="mt-0.5 shrink-0" />
          <span>仅缓存/刷新你手动浏览过的目录。目录发生变更会标记为待更新；点击"立即刷新"可强制刷新已加载目录。</span>
        </div>
      </div>
    </div>

    <!-- WebDAV Server Configuration -->
    <div class="g-card p-5">
      <div class="mb-4 flex items-start justify-between gap-4">
        <div class="flex min-w-0 items-center gap-3">
          <div class="flex h-10 w-10 shrink-0 items-center justify-center rounded-md bg-gray-50 text-gray-600 shadow-border-light">
            <LucideIcon name="HardDrive" :size="18" />
          </div>
          <div class="min-w-0">
            <h3 class="text-base font-semibold text-gray-900">WebDAV 服务</h3>
            <p class="mt-0.5 text-xs text-gray-500">管理系统内置 WebDAV 服务端配置</p>
          </div>
        </div>
        <GButton type="primary" icon="Lock" class="shrink-0" @click="showWebdavPasswordDialog">修改账户密码</GButton>
      </div>

      <div class="grid grid-cols-2 gap-3 md:grid-cols-4">
        <div class="rounded-md bg-gray-50 p-3 shadow-border-light">
          <div class="mb-1.5 text-xs text-gray-500">服务状态</div>
          <div class="flex items-center gap-2">
            <GSwitch v-model="webdavConfig.enabled" :disabled="webdavSaving" @change="saveWebdavConfig" />
            <span class="text-sm text-gray-600">{{ webdavConfig.enabled ? '已启用' : '已禁用' }}</span>
            <GSpin v-if="webdavSaving" :size="14" />
          </div>
        </div>
        <div class="rounded-md bg-gray-50 p-3 shadow-border-light">
          <div class="mb-1.5 text-xs text-gray-500">用户名</div>
          <code class="font-mono text-[13px] text-gray-900">{{ webdavConfig.username || 'admin' }}</code>
        </div>
        <div class="rounded-md bg-gray-50 p-3 shadow-border-light">
          <div class="mb-1.5 text-xs text-gray-500">密码</div>
          <code class="font-mono text-[13px] text-gray-900">{{ webdavConfig.password || '无密码' }}</code>
        </div>
        <div class="rounded-md bg-gray-50 p-3 shadow-border-light">
          <div class="mb-1.5 text-xs text-gray-500">Range 请求</div>
          <div class="flex items-center gap-2">
            <GSwitch v-model="webdavConfig.rangeRequestsEnabled" :disabled="webdavSaving" @change="saveWebdavConfig" />
            <span class="text-sm text-gray-600">{{ webdavConfig.rangeRequestsEnabled ? '已启用' : '已禁用' }}</span>
            <GSpin v-if="webdavSaving" :size="14" />
          </div>
        </div>
      </div>
      <div class="mt-3 flex items-center gap-1.5 text-xs text-gray-500">
        <LucideIcon name="Info" :size="12" class="shrink-0" />
        <span>WebDAV 服务端允许其他应用通过网络访问同步系统的本地文件</span>
      </div>
    </div>

    <!-- Alert Configuration -->
    <div class="g-card p-5">
      <div class="mb-4 flex items-start justify-between gap-4">
        <div class="flex min-w-0 items-center gap-3">
          <div class="flex h-10 w-10 shrink-0 items-center justify-center rounded-md bg-gray-50 text-gray-600 shadow-border-light">
            <LucideIcon name="Bell" :size="18" />
          </div>
          <div class="min-w-0">
            <h3 class="text-base font-semibold text-gray-900">告警配置</h3>
            <p class="mt-0.5 text-xs text-gray-500">管理系统告警通知规则</p>
          </div>
        </div>
        <GDropdown
          :items="[
            { label: '机器人通知', command: 'ROBOT' },
            { label: '邮件告警', command: 'EMAIL' },
            { label: 'ES日志', command: 'ELASTICSEARCH' }
          ]"
          placement="bottom-end"
          @command="handleAddAlertConfig"
        >
          <template #trigger>
            <GButton type="primary" icon="Plus">
              添加配置
              <LucideIcon name="ChevronDown" :size="14" />
            </GButton>
          </template>
        </GDropdown>
      </div>

      <GTable
        :data="alertConfigs"
        card-on-mobile
        :columns="[
          { key: 'name', label: '名称', slot: 'name', cardPriority: 'primary' },
          { key: 'type', label: '类型', width: '100px', slot: 'type' },
          { key: 'info', label: '配置信息', slot: 'info' },
          { key: 'enabled', label: '状态', width: '80px', slot: 'enabled' },
          { key: 'ops', label: '操作', width: '120px', align: 'center', slot: 'ops', stickyRight: true, cardPriority: 'action' }
        ]"
        empty-text="暂无告警配置"
      >
        <template #cell-name="{ row }"><span class="block truncate" :title="row.name">{{ row.name }}</span></template>
        <template #cell-type="{ row }">
          <GTag :type="getAlertTypeTag(row.type) === 'primary' ? 'blue' : getAlertTypeTag(row.type)">
            {{ getAlertTypeText(row.type) }}
          </GTag>
        </template>
        <template #cell-info="{ row }">
          <span v-if="row.type === 'ROBOT'" class="block truncate" :title="row.webhookUrl">{{ row.webhookUrl }}</span>
          <span v-else-if="row.type === 'EMAIL'">{{ row.smtpHost }}:{{ row.smtpPort }}</span>
          <span v-else-if="row.type === 'ELASTICSEARCH'" class="block truncate" :title="row.hosts">{{ row.hosts }}</span>
        </template>
        <template #cell-enabled="{ row }">
          <GSwitch v-model="row.enabled" @change="toggleAlertConfig(row)" />
        </template>
        <template #cell-ops="{ row }">
          <div class="flex items-center justify-center gap-1.5">
            <GButton size="small" icon="Zap" title="测试" :loading="row.testing" @click="testAlertConfigItem(row)" />
            <GButton size="small" icon="Pencil" title="编辑" @click="editAlertConfig(row)" />
            <GButton
              size="small"
              type="danger"
              icon="Trash2"
              title="删除"
              :style="{ visibility: row.type === 'EMAIL' ? 'hidden' : 'visible' }"
              @click="removeAlertConfig(row)"
            />
          </div>
        </template>
      </GTable>

      <GDialog v-model="alertDialogVisible" :title="alertDialogTitle" width="600px">
        <div v-if="alertForm.type === 'ROBOT'" class="space-y-4">
          <div>
            <label class="g-label">名称</label>
            <GInput v-model="alertForm.name" placeholder="如：运维告警群" />
          </div>
          <div>
            <label class="g-label">类型</label>
            <GSelect
              v-model="alertForm.robotType"
              :options="[
                { label: '飞书', value: 'FEISHU' },
                { label: '钉钉', value: 'DINGTALK' },
                { label: 'QQ', value: 'QQ' }
              ]"
            />
          </div>
          <div>
            <label class="g-label">Webhook URL</label>
            <GInput v-model="alertForm.webhookUrl" placeholder="机器人Webhook地址（例如：https://www.feishu.cn/flow/api/trigger-webhook/xxxx）" />
          </div>
          <div>
            <label class="g-label">签名密钥</label>
            <GInput v-model="alertForm.secret" type="password" placeholder="可选，加签密钥" />
          </div>
          <div>
            <label class="g-label">启用</label>
            <GSwitch v-model="alertForm.enabled" />
          </div>
          <div>
            <label class="g-label">通知时段</label>
            <div class="flex items-center gap-2">
              <GInput v-model="alertForm.notifyStartTime" type="time" placeholder="开始时间" />
              <span class="shrink-0 text-gray-400">-</span>
              <GInput v-model="alertForm.notifyEndTime" type="time" placeholder="结束时间" />
            </div>
          </div>
          <div>
            <label class="g-label">通知间隔</label>
            <div class="flex items-center gap-2">
              <GInputNumber v-model="alertForm.notifyIntervalMinutes" :min="1" :max="1440" />
              <span class="shrink-0 text-sm text-gray-600">分钟</span>
            </div>
          </div>
        </div>

        <div v-else-if="alertForm.type === 'EMAIL'" class="space-y-4">
          <div>
            <label class="g-label">任务失败告警</label>
            <div class="flex items-center gap-2">
              <GSwitch v-model="alertForm.taskFailureNotifyEnabled" />
              <span class="text-sm text-gray-600">{{ alertForm.taskFailureNotifyEnabled ? '开启' : '关闭' }}</span>
            </div>
          </div>
          <div>
            <label class="g-label">通知时段</label>
            <div class="flex items-center gap-2">
              <GInput v-model="alertForm.notifyStartTime" type="time" placeholder="开始时间" />
              <span class="shrink-0 text-gray-400">-</span>
              <GInput v-model="alertForm.notifyEndTime" type="time" placeholder="结束时间" />
            </div>
          </div>
          <div>
            <label class="g-label">通知间隔</label>
            <div class="flex items-center gap-2">
              <GInputNumber v-model="alertForm.notifyIntervalMinutes" :min="0" :max="1440" />
              <span class="shrink-0 text-sm text-gray-600">分钟</span>
            </div>
          </div>
          <div>
            <label class="g-label">收件人</label>
            <GInput v-model="alertForm.toAddress" placeholder="例如：2434537952@qq.com" />
          </div>
          <div>
            <label class="g-label">SMTP服务器</label>
            <GInput v-model="alertForm.smtpHost" placeholder="例如：smtp.163.com" />
          </div>
          <div>
            <label class="g-label">端口</label>
            <GInputNumber v-model="alertForm.smtpPort" :min="1" :max="65535" />
          </div>
          <div>
            <label class="g-label">用户名</label>
            <GInput v-model="alertForm.smtpUsername" placeholder="例如：xxx@163.com" />
          </div>
          <div>
            <label class="g-label">发件人(可选)</label>
            <GInput v-model="alertForm.fromAddress" placeholder="不填则使用用户名" />
          </div>
          <div>
            <label class="g-label">授权码</label>
            <GInput v-model="alertForm.smtpPassword" type="password" placeholder="请输入邮箱授权码" />
          </div>
          <div>
            <label class="g-label">授权码环境变量</label>
            <GInput v-model="alertForm.smtpPasswordEnv" placeholder="例如：SMTP_PASSWORD" />
          </div>
          <div>
            <label class="g-label">SSL</label>
            <div class="flex items-center gap-2">
              <GSwitch v-model="alertForm.sslEnabled" />
              <span class="text-sm text-gray-600">{{ alertForm.sslEnabled ? '开启' : '关闭' }}</span>
            </div>
          </div>
          <div>
            <label class="g-label">STARTTLS</label>
            <div class="flex items-center gap-2">
              <GSwitch v-model="alertForm.startTlsEnabled" />
              <span class="text-sm text-gray-600">{{ alertForm.startTlsEnabled ? '开启' : '关闭' }}</span>
            </div>
          </div>
          <div>
            <label class="g-label">启用</label>
            <GSwitch v-model="alertForm.enabled" />
          </div>
        </div>

        <div v-else-if="alertForm.type === 'ELASTICSEARCH'" class="space-y-4">
          <div>
            <label class="g-label">配置名称</label>
            <GInput v-model="alertForm.name" placeholder="如：生产ES" />
          </div>
          <div>
            <label class="g-label">ES地址</label>
            <GInput v-model="alertForm.hosts" placeholder="多个地址用逗号分隔" />
          </div>
          <div>
            <label class="g-label">API Key</label>
            <GInput v-model="alertForm.apiKey" type="password" placeholder="可选，ES API Key认证" />
          </div>
          <div>
            <label class="g-label">用户名</label>
            <GInput v-model="alertForm.username" placeholder="可选，基本认证用户名" />
          </div>
          <div>
            <label class="g-label">密码</label>
            <GInput v-model="alertForm.password" type="password" placeholder="可选，基本认证密码" />
          </div>
          <div>
            <label class="g-label">启用</label>
            <div class="flex items-center gap-2">
              <GSwitch v-model="alertForm.enabled" />
              <span class="text-sm text-gray-600">{{ alertForm.enabled ? '启用' : '禁用' }}</span>
            </div>
          </div>
          <div>
            <label class="g-label">验证证书</label>
            <div class="flex items-center gap-2">
              <GSwitch v-model="alertForm.verifyCerts" />
              <span class="text-sm text-gray-600">{{ alertForm.verifyCerts ? '验证' : '不验证' }}</span>
            </div>
          </div>
          <div>
            <label class="g-label">超时(秒)</label>
            <GInputNumber v-model="alertForm.timeout" :min="5" :max="120" />
          </div>
          <div>
            <label class="g-label">最大重试</label>
            <GInputNumber v-model="alertForm.maxRetries" :min="0" :max="10" />
          </div>
          <div>
            <label class="g-label">索引前缀</label>
            <GInput v-model="alertForm.indexPrefix" placeholder="如：filesync" />
          </div>
          <div>
            <label class="g-label">缓冲区大小</label>
            <GInputNumber v-model="alertForm.bufferSize" :min="10" :max="1000" />
          </div>
          <div>
            <label class="g-label">刷新间隔(秒)</label>
            <GInputNumber v-model="alertForm.flushIntervalSeconds" :min="1" :max="60" />
          </div>
        </div>

        <template #footer>
          <GButton @click="alertDialogVisible = false">取消</GButton>
          <GButton type="primary" :loading="savingAlertConfig" @click="saveAlertConfig">保存</GButton>
        </template>
      </GDialog>
    </div>

    <div v-if="desktopClient" class="g-card p-5">
      <div class="mb-4 flex items-start justify-between gap-4">
        <div class="flex min-w-0 items-center gap-3">
          <div class="flex h-10 w-10 shrink-0 items-center justify-center rounded-md bg-gray-50 text-gray-600 shadow-border-light">
            <LucideIcon name="MonitorCog" :size="18" />
          </div>
          <div class="min-w-0">
            <h3 class="text-base font-semibold text-gray-900">Windows 客户端</h3>
            <p class="mt-0.5 text-xs text-gray-500">管理客户端下载、代理与后台常驻</p>
          </div>
        </div>
        <GButton type="primary" icon="Save" class="shrink-0" :loading="desktopConfigSaving" @click="saveDesktopSettings">保存配置</GButton>
      </div>
      <div class="grid grid-cols-1 gap-4 md:grid-cols-2">
        <div>
          <label class="g-label">默认下载目录</label>
          <div class="flex items-center gap-1.5">
            <GInput v-model="desktopConfig.defaultDownloadDir" placeholder="选择默认下载目录" />
            <GButton icon="FolderOpen" title="选择目录" @click="pickDesktopDirectory('defaultDownloadDir')" />
          </div>
        </div>
        <div>
          <label class="g-label">同步工作目录</label>
          <div class="flex items-center gap-1.5">
            <GInput v-model="desktopConfig.syncWorkDir" placeholder="选择同步工作目录" />
            <GButton icon="FolderOpen" title="选择目录" @click="pickDesktopDirectory('syncWorkDir')" />
          </div>
        </div>
        <div>
          <label class="g-label">下载并发数</label>
          <GInputNumber v-model="desktopConfig.downloadConcurrency" :min="1" :max="16" />
        </div>
        <div>
          <label class="g-label">单任务线程数</label>
          <GInputNumber v-model="desktopConfig.perTaskThreads" :min="1" :max="16" />
        </div>
        <div>
          <label class="g-label">代理模式</label>
          <GSelect
            v-model="desktopConfig.proxyMode"
            :options="[
              { label: '使用系统代理', value: 'system' },
              { label: '不使用代理', value: 'none' },
              { label: '手动代理', value: 'manual' }
            ]"
          />
        </div>
        <div>
          <label class="g-label">代理地址</label>
          <GInput v-model="desktopConfig.proxyUrl" :disabled="desktopConfig.proxyMode !== 'manual'" placeholder="http://127.0.0.1:7890" />
        </div>
        <div>
          <label class="g-label">开机启动</label>
          <GSwitch v-model="desktopConfig.startOnBoot" />
        </div>
        <div>
          <label class="g-label">最小化到托盘</label>
          <GSwitch v-model="desktopConfig.minimizeToTray" />
        </div>
      </div>
    </div>

    <!-- Whitelist & Blacklist -->
    <div class="grid grid-cols-1 gap-6 md:grid-cols-2">
      <!-- Whitelist -->
      <div class="g-card p-5">
        <div class="mb-4 flex items-start justify-between gap-4">
          <div class="flex min-w-0 items-center gap-3">
            <div class="flex h-10 w-10 shrink-0 items-center justify-center rounded-md bg-gray-50 text-gray-600 shadow-border-light">
              <LucideIcon name="CheckCircle" :size="18" />
            </div>
            <div class="min-w-0">
              <h3 class="text-base font-semibold text-gray-900">白名单</h3>
              <p class="mt-0.5 text-xs text-gray-500">跳过排重检查的文件</p>
            </div>
          </div>
          <div class="flex shrink-0 items-center gap-2 max-md:w-full max-md:flex-wrap max-md:justify-end max-md:shrink">
            <span class="inline-flex items-center rounded-pill bg-gray-50 px-2.5 py-0.5 text-xs font-medium text-gray-600 shadow-border-light">{{ whitelist.length }} 条</span>
            <GButton size="small" icon="Download" @click="exportWhitelist">导出</GButton>
            <GButton size="small" icon="UploadCloud" @click="triggerImportWhitelist">导入</GButton>
          </div>
        </div>

        <!-- 白名单搜索 -->
        <div class="mb-3 flex flex-wrap items-center gap-2">
          <div class="flex min-w-[200px] flex-1 items-center gap-1.5">
            <GInput
              v-model="whitelistSearch.keyword"
              placeholder="搜索文件名、番号..."
              size="small"
              clearable
              @enter="searchWhitelist"
            />
            <GButton size="small" icon="Search" title="搜索" @click="searchWhitelist" />
          </div>
          <div class="flex items-center gap-1.5">
            <input
              v-model="whitelistStartDate"
              type="date"
              class="h-8 rounded bg-white px-2 text-[13px] text-gray-900 shadow-border-light outline-none transition-shadow focus:shadow-[0_0_0_1px_#0072f5_inset,0_0_0_3px_rgba(0,114,245,0.1)]"
              @change="searchWhitelist"
            />
            <span class="text-xs text-gray-400">至</span>
            <input
              v-model="whitelistEndDate"
              type="date"
              class="h-8 rounded bg-white px-2 text-[13px] text-gray-900 shadow-border-light outline-none transition-shadow focus:shadow-[0_0_0_1px_#0072f5_inset,0_0_0_3px_rgba(0,114,245,0.1)]"
              @change="searchWhitelist"
            />
          </div>
        </div>

        <div class="max-h-[320px] overflow-y-auto max-md:max-h-none max-md:overflow-visible">
          <GTable
            :data="whitelist"
            card-on-mobile
            :columns="[
              { key: 'fileName', label: '文件名', slot: 'file', cardPriority: 'primary' },
              { key: 'baseCode', label: '番号', width: '100px', slot: 'code' },
              { key: 'ops', label: '操作', width: '120px', align: 'center', slot: 'ops', stickyRight: true, cardPriority: 'action' }
            ]"
            empty-text="白名单为空"
          >
            <template #cell-file="{ row }">
              <div class="flex items-center gap-2">
                <LucideIcon name="File" :size="16" class="shrink-0 text-gray-400" />
                <span class="truncate" :title="row.fileName">{{ row.fileName }}</span>
              </div>
            </template>
            <template #cell-code="{ row }">
              <GTag v-if="row.baseCode">{{ row.baseCode }}</GTag>
            </template>
            <template #cell-ops="{ row }">
              <GButton size="small" type="danger" icon="X" title="移除" @click="removeFromList(row.id)" />
            </template>
          </GTable>
        </div>
      </div>

      <!-- Blacklist -->
      <div class="g-card p-5">
        <div class="mb-4 flex items-start justify-between gap-4">
          <div class="flex min-w-0 items-center gap-3">
            <div class="flex h-10 w-10 shrink-0 items-center justify-center rounded-md bg-gray-50 text-gray-600 shadow-border-light">
              <LucideIcon name="AlertCircle" :size="18" />
            </div>
            <div class="min-w-0">
              <h3 class="text-base font-semibold text-gray-900">黑名单</h3>
              <p class="mt-0.5 text-xs text-gray-500">排除在同步范围外的文件</p>
            </div>
          </div>
          <div class="flex shrink-0 items-center gap-2">
            <span class="inline-flex items-center rounded-pill bg-gray-50 px-2.5 py-0.5 text-xs font-medium text-gray-600 shadow-border-light">{{ blacklist.length }} 条</span>
            <GButton size="small" icon="Download" @click="exportBlacklist">导出</GButton>
            <GButton size="small" icon="UploadCloud" @click="triggerImportBlacklist">导入</GButton>
            <GButton
              v-if="selectedBlacklistIds.length > 0"
              type="primary"
              size="small"
              icon="Download"
              :disabled="selectedBlacklistIds.length === 0"
              @click="showBatchDownloadDialog"
            >
              批量下载 ({{ selectedBlacklistIds.length }})
            </GButton>
          </div>
        </div>

        <!-- 黑名单搜索 -->
        <div class="mb-3 flex flex-wrap items-center gap-2">
          <div class="flex min-w-[200px] flex-1 items-center gap-1.5">
            <GInput
              v-model="blacklistSearch.keyword"
              placeholder="搜索文件名、番号..."
              size="small"
              clearable
              @enter="searchBlacklist"
            />
            <GButton size="small" icon="Search" title="搜索" @click="searchBlacklist" />
          </div>
          <div class="flex items-center gap-1.5">
            <input
              v-model="blacklistStartDate"
              type="date"
              class="h-8 rounded bg-white px-2 text-[13px] text-gray-900 shadow-border-light outline-none transition-shadow focus:shadow-[0_0_0_1px_#0072f5_inset,0_0_0_3px_rgba(0,114,245,0.1)]"
              @change="searchBlacklist"
            />
            <span class="text-xs text-gray-400">至</span>
            <input
              v-model="blacklistEndDate"
              type="date"
              class="h-8 rounded bg-white px-2 text-[13px] text-gray-900 shadow-border-light outline-none transition-shadow focus:shadow-[0_0_0_1px_#0072f5_inset,0_0_0_3px_rgba(0,114,245,0.1)]"
              @change="searchBlacklist"
            />
          </div>
        </div>

        <div class="max-h-[320px] overflow-y-auto">
          <GTable
            :data="blacklist"
            :columns="[
              { key: 'fileName', label: '文件名', slot: 'file' },
              { key: 'ops', label: '操作', width: '120px', align: 'center', slot: 'ops', stickyRight: true, cardPriority: 'action' }
            ]"
            row-key="id"
            selection
            empty-text="黑名单为空"
            @selection-change="handleBlacklistSelection"
          >
            <template #cell-file="{ row }">
              <div class="flex items-center gap-2">
                <LucideIcon name="File" :size="16" class="shrink-0 text-gray-400" />
                <span class="truncate" :title="row.fileName">{{ row.fileName }}</span>
              </div>
            </template>
            <template #cell-ops="{ row }">
              <div class="flex items-center justify-center gap-1.5">
                <GButton size="small" type="primary" icon="Download" title="下载" @click="showSingleDownloadDialog(row)" />
                <GButton size="small" type="danger" icon="X" title="移除" @click="removeFromList(row.id)" />
              </div>
            </template>
          </GTable>
        </div>
      </div>
    </div>

    </template>

    <div v-if="isLogPage" class="g-card p-5">
      <div class="mb-4 flex items-start justify-between gap-4">
        <div class="flex min-w-0 items-center gap-3">
          <div class="flex h-10 w-10 shrink-0 items-center justify-center rounded-md bg-gray-50 text-gray-600 shadow-border-light">
            <LucideIcon name="File" :size="18" />
          </div>
          <div class="min-w-0">
            <h3 class="text-base font-semibold text-gray-900">系统日志</h3>
            <p class="mt-0.5 text-xs text-gray-500">实时推送后端日志</p>
          </div>
        </div>
        <div class="flex shrink-0 items-center gap-2">
          <GTag :type="logConnected ? 'success' : 'info'">{{ logConnected ? '已连接' : '未连接' }}</GTag>
          <GButton size="small" icon="RefreshCw" :loading="logLoading" @click="fetchRecentLogs">刷新</GButton>
          <GButton size="small" @click="clearLogs">清空</GButton>
        </div>
      </div>
      <div class="mb-3 flex items-center justify-between gap-4">
        <div class="flex items-center gap-2">
          <GSwitch v-model="autoScrollLogs" />
          <span class="text-sm text-gray-600">{{ autoScrollLogs ? '自动滚动' : '手动查看' }}</span>
        </div>
        <div class="w-32">
          <GInputNumber v-model="logLimit" :min="50" :max="1000" :step="50" />
        </div>
      </div>
      <div ref="logListRef" class="h-[480px] space-y-1.5 overflow-y-auto rounded-md bg-gray-50 p-3">
        <div v-for="(item, index) in logItems" :key="index" class="flex items-baseline gap-2 text-xs">
          <span class="shrink-0 font-mono text-gray-400">{{ formatLogTime(item.timestamp) }}</span>
          <GTag :type="getLogLevelType(item.level)">{{ item.level || 'INFO' }}</GTag>
          <span class="break-all text-gray-700">{{ item.message }}</span>
        </div>
        <GEmpty v-if="logItems.length === 0" description="暂无日志" />
      </div>
    </div>

    <template v-if="!isLogPage">
    <!-- Authorization Dialog -->
    <GDialog
      v-model="authDialogVisible"
      :title="(isReauthMode ? '重新授权（' : '添加云账户（') + (authProvider === 'BAIDU_PAN' ? '百度网盘' : '115网盘') + '）'"
      width="480px"
    >
      <GTabs
        v-model="activeAuthTab"
        :tabs="[
          { label: '账号配置', name: 'accountConfig' },
          { label: '风控设置', name: 'riskControl' }
        ]"
      >
        <div v-if="activeAuthTab === 'accountConfig'" class="space-y-4">
          <div v-if="quick115Auth" class="space-y-3">
            <p class="break-words text-sm text-gray-600">请用「{{ accountName }}」对应的 115 账号登录，授权后粘贴 code 或完整回调地址。</p>
            <p v-if="!authUrl" class="text-sm text-gray-500">正在获取授权链接…</p>
            <div v-else class="flex flex-wrap items-center gap-2">
              <a :href="authUrl" target="_blank" rel="noopener noreferrer"
                 class="inline-flex min-h-11 flex-1 items-center justify-center rounded-md bg-gray-900 px-3 text-sm font-medium text-white hover:bg-gray-800">
                打开 115 授权页
              </a>
              <GButton class="min-h-11" icon="Copy" @click="copyAuthUrl">复制链接</GButton>
            </div>
            <button type="button" class="min-h-11 text-sm text-gray-600 underline" @click="quick115Auth = false; authUrl = ''; authCode = ''">修改应用配置</button>
          </div>
          <div v-else-if="!authCode" class="space-y-4">
            <div>
              <label class="g-label">Client ID</label>
              <GInput v-model="authConfig.clientId" :placeholder="authProvider === 'BAIDU_PAN' ? '百度网盘AppKey' : '115应用AppID'" />
            </div>
            <div>
              <label class="g-label">Client Secret</label>
              <GInput
                v-model="authConfig.clientSecret"
                :placeholder="authProvider === 'BAIDU_PAN' ? '百度网盘SecretKey' : '115应用AppSecret'"
                type="password"
              />
            </div>
            <div>
              <label class="g-label">回调地址</label>
              <GInput v-model="authConfig.redirectUri" placeholder="回调URL" />
            </div>

            <div class="rounded-md bg-gray-50 p-3 shadow-border-light">
              <button type="button" class="flex w-full items-center justify-between text-sm font-medium text-gray-900" @click="showAuthSteps = !showAuthSteps">
                <span class="inline-flex items-center gap-1.5">
                  <LucideIcon name="Info" :size="16" class="text-gray-500" />
                  授权步骤
                </span>
                <LucideIcon :name="showAuthSteps ? 'ChevronDown' : 'ChevronRight'" :size="16" class="text-gray-500" />
              </button>
              <ol v-show="showAuthSteps" class="mt-2 list-decimal space-y-1 pl-5 text-sm text-gray-600">
                <li>确认上方配置信息正确（默认使用系统配置）</li>
                <li>点击下方按钮获取授权链接</li>
                <li>在浏览器中打开链接并登录{{ authProvider === 'BAIDU_PAN' ? '百度网盘' : '115' }}账号</li>
                <li>授权成功后，复制回调URL中的code参数</li>
                <li>将code粘贴到下方输入框</li>
              </ol>
            </div>

            <GButton type="primary" icon="Link" class="w-full" :loading="loadingAuthUrl" @click="getAuthUrl">获取授权链接</GButton>

            <div v-if="authUrl" class="flex items-center gap-2">
              <input :value="authUrl" readonly class="h-9 min-w-0 flex-1 rounded bg-gray-50 px-3 text-sm text-gray-600 shadow-border-light outline-none" />
              <GButton type="primary" icon="Copy" @click="copyAuthUrl">复制</GButton>
            </div>
          </div>

          <div class="space-y-4">
            <div v-if="isReauthMode && !quick115Auth">
              <label class="g-label">账号标识</label>
              <GInput :model-value="accountId" disabled />
            </div>
            <div>
              <label class="g-label">授权码</label>
              <GInput
                v-model="authCode"
                :placeholder="quick115Auth ? '粘贴 code 或完整回调地址' : '请输入授权码(code参数)'"
                clearable
              />
            </div>
            <div v-if="!quick115Auth">
              <label class="g-label">账号名称</label>
              <GInput
                v-model="accountName"
                placeholder="显示名称（建议填写）"
              />
            </div>
          </div>
        </div>

        <div v-else-if="activeAuthTab === 'riskControl'" class="space-y-4">
          <div>
            <label class="g-label">风控策略</label>
            <GSelect v-model="authRateLimitPolicy.strategy" :options="rateLimitStrategyOptions" />
          </div>
          <div>
            <label class="g-label">启用风控</label>
            <div class="flex items-center gap-2">
              <GSwitch v-model="authRateLimitPolicy.enabled" />
              <span class="text-sm text-gray-600">{{ authRateLimitPolicy.enabled ? '开启' : '关闭' }}</span>
            </div>
          </div>
          <div>
            <label class="g-label">等待秒数</label>
            <GInputNumber v-model="authRateLimitPolicy.waitSeconds" :min="60" :max="7200" />
          </div>
          <div>
            <label class="g-label">邮件通知</label>
            <div class="flex items-center gap-2">
              <GSwitch v-model="authRateLimitPolicy.emailNotify" />
              <span class="text-sm text-gray-600">{{ authRateLimitPolicy.emailNotify ? '开启' : '关闭' }}</span>
            </div>
          </div>
        </div>
      </GTabs>

      <template #footer>
        <GButton @click="authDialogVisible = false">取消</GButton>
        <GButton
          type="primary"
          :loading="submittingAuth"
          :disabled="!authCode.trim() || (quick115Auth && !authUrl)"
          @click="submitAuth"
        >
          确认授权
        </GButton>
      </template>
    </GDialog>

    <GDialog
      v-model="cloud115EditDialogVisible"
      :title="'编辑' + (cloud115EditForm.provider === 'BAIDU_PAN' ? '百度网盘' : '115') + '账号'"
      width="600px"
    >
      <div class="space-y-4">
        <div>
          <label class="g-label">账号标识</label>
          <GInput v-model="cloud115EditForm.accountId" disabled />
        </div>
        <div>
          <label class="g-label">账号名称</label>
          <GInput v-model="cloud115EditForm.accountName" placeholder="显示名称（可选）" />
        </div>
        <div>
          <label class="g-label">风控策略</label>
          <GSelect v-model="cloud115EditForm.policy.strategy" :options="rateLimitStrategyOptions" />
        </div>
        <div>
          <label class="g-label">启用风控</label>
          <div class="flex items-center gap-2">
            <GSwitch v-model="cloud115EditForm.policy.enabled" />
            <span class="text-sm text-gray-600">{{ cloud115EditForm.policy.enabled ? '开启' : '关闭' }}</span>
          </div>
        </div>
        <div>
          <label class="g-label">等待秒数</label>
          <GInputNumber v-model="cloud115EditForm.policy.waitSeconds" :min="60" :max="7200" />
        </div>
        <div>
          <label class="g-label">邮件通知</label>
          <div class="flex items-center gap-2">
            <GSwitch v-model="cloud115EditForm.policy.emailNotify" />
            <span class="text-sm text-gray-600">{{ cloud115EditForm.policy.emailNotify ? '开启' : '关闭' }}</span>
          </div>
        </div>
      </div>
      <template #footer>
        <GButton @click="cloud115EditDialogVisible = false">取消</GButton>
        <GButton type="primary" :loading="cloud115EditForm.saving" @click="saveCloud115Edit">保存</GButton>
      </template>
    </GDialog>

    <GDialog
      v-model="objectAccountDialogVisible"
      :title="objectAccountIsEdit ? '编辑存储账号' : '新增存储账号'"
      width="600px"
    >
      <div class="space-y-4">
        <div>
          <label class="g-label">名称</label>
          <GInput v-model="objectAccountForm.name" placeholder="如：生产OSS / 坚果云" />
        </div>
        <div>
          <label class="g-label">厂商</label>
          <GSelect
            v-model="objectAccountForm.provider"
            :options="[
              { label: '阿里云OSS', value: 'ALIYUN_OSS' },
              { label: '腾讯云COS', value: 'TENCENT_COS' },
              { label: 'AWS S3', value: 'AWS_S3' },
              { label: 'WebDAV', value: 'WEBDAV' }
            ]"
          />
        </div>
        <!-- WebDAV 专用字段 -->
        <template v-if="objectAccountForm.provider === 'WEBDAV'">
          <div>
            <label class="g-label">服务器地址</label>
            <GInput v-model="objectAccountForm.endpoint" placeholder="如：https://dav.jianguoyun.com/dav" />
            <p class="mt-1 text-xs text-gray-500">支持坚果云、Nextcloud、ownCloud 等标准 WebDAV 服务</p>
          </div>
          <div>
            <label class="g-label">用户名</label>
            <GInput v-model="objectAccountForm.accessKeyId" placeholder="WebDAV 用户名" />
          </div>
          <div>
            <label class="g-label">密码</label>
            <GInput v-model="objectAccountForm.accessKeySecret" type="password" placeholder="WebDAV 密码或应用密码" />
          </div>
          <div>
            <label class="g-label">基础路径</label>
            <GInput v-model="objectAccountForm.bucket" placeholder="服务器上的基础路径，如：/backup（留空为根目录）" />
          </div>
          <div>
            <label class="g-label">路径前缀</label>
            <GInput v-model="objectAccountForm.prefix" placeholder="可选，如：sync/" />
          </div>
        </template>
        <!-- 对象存储字段 -->
        <template v-else>
          <div v-if="objectAccountForm.provider === 'ALIYUN_OSS' || objectAccountForm.provider === 'AWS_S3'">
            <label class="g-label">Endpoint</label>
            <GInput v-model="objectAccountForm.endpoint" :placeholder="objectAccountForm.provider === 'AWS_S3' ? '如：https://s3.amazonaws.com 或自定义' : '如：https://oss-cn-shenzhen.aliyuncs.com'" />
          </div>
          <div v-if="objectAccountForm.provider === 'TENCENT_COS' || objectAccountForm.provider === 'AWS_S3'">
            <label class="g-label">Region</label>
            <GInput v-model="objectAccountForm.region" :placeholder="objectAccountForm.provider === 'AWS_S3' ? '如：us-east-1' : '如：ap-guangzhou'" />
          </div>
          <div>
            <label class="g-label">Bucket</label>
            <GInput v-model="objectAccountForm.bucket" placeholder="Bucket 名称" />
          </div>
          <div>
            <label class="g-label">Prefix</label>
            <GInput v-model="objectAccountForm.prefix" placeholder="可为空，如：projectA/" />
          </div>
          <div>
            <label class="g-label">AccessKeyId</label>
            <GInput v-model="objectAccountForm.accessKeyId" />
          </div>
          <div>
            <label class="g-label">Secret(明文)</label>
            <GInput v-model="objectAccountForm.accessKeySecret" type="password" placeholder="编辑时留空表示不变" />
          </div>
          <div>
            <label class="g-label">Secret(环境变量)</label>
            <GInput v-model="objectAccountForm.accessKeySecretEnv" placeholder="如：COS_SECRET_KEY / OSS_ACCESS_KEY_SECRET" />
          </div>
          <div>
            <label class="g-label">SessionToken(明文)</label>
            <GInput v-model="objectAccountForm.sessionToken" type="password" placeholder="可选，编辑时留空表示不变" />
          </div>
          <div>
            <label class="g-label">SessionToken(环境变量)</label>
            <GInput v-model="objectAccountForm.sessionTokenEnv" />
          </div>
        </template>
        <div>
          <label class="g-label">启用</label>
          <GSwitch v-model="objectAccountForm.enabled" />
        </div>
      </div>
      <template #footer>
        <GButton @click="objectAccountDialogVisible = false">取消</GButton>
        <GButton type="primary" :loading="objectAccountSaving" @click="submitObjectAccount">保存</GButton>
      </template>
    </GDialog>

    <GDialog
      v-model="embyAccountDialogVisible"
      :title="embyAccountIsEdit ? '编辑Emby账号' : '新增Emby账号'"
      width="600px"
    >
      <div class="space-y-4">
        <div>
          <label class="g-label">名称</label>
          <GInput v-model="embyAccountForm.name" placeholder="如：家庭Emby" />
        </div>
        <div>
          <label class="g-label">地址</label>
          <GInput v-model="embyAccountForm.serverUrl" placeholder="如：http://127.0.0.1:8096 或 https://example.com/emby" />
        </div>
        <div>
          <label class="g-label">ApiKey(明文)</label>
          <GInput v-model="embyAccountForm.apiKey" type="password" placeholder="编辑时留空表示不变" />
        </div>
        <div>
          <label class="g-label">ApiKey(环境变量)</label>
          <GInput v-model="embyAccountForm.apiKeyEnv" placeholder="如：EMBY_API_KEY" />
        </div>
        <div>
          <label class="g-label">启用</label>
          <GSwitch v-model="embyAccountForm.enabled" />
        </div>
      </div>
      <template #footer>
        <GButton @click="embyAccountDialogVisible = false">取消</GButton>
        <GButton type="primary" :loading="embyAccountSaving" @click="submitEmbyAccount">保存</GButton>
      </template>
    </GDialog>

    <GDialog
      v-model="qbDialogVisible"
      :title="qbIsEdit ? '编辑qBittorrent账号' : '新增qBittorrent账号'"
      width="480px"
    >
      <div class="space-y-4">
        <div>
          <label class="g-label">名称</label>
          <GInput v-model="qbForm.name" placeholder="如：本地QB" />
        </div>
        <div>
          <label class="g-label">服务器地址</label>
          <GInput v-model="qbForm.serverUrl" placeholder="如：http://localhost:8080" />
        </div>
        <div>
          <label class="g-label">用户名</label>
          <GInput v-model="qbForm.username" placeholder="如：admin" />
        </div>
        <div>
          <label class="g-label">密码</label>
          <GInput v-model="qbForm.password" type="password" placeholder="编辑时留空表示不变" />
        </div>
        <div>
          <label class="g-label">启用</label>
          <GSwitch v-model="qbForm.enabled" />
        </div>
        <div>
          <label class="g-label">自动处理排除</label>
          <div class="flex items-center gap-2">
            <GSwitch v-model="qbForm.autoProcessExcluded" />
            <span class="text-sm text-gray-600">{{ qbForm.autoProcessExcluded ? '开启' : '关闭' }}</span>
          </div>
        </div>
        <div v-if="qbForm.autoProcessExcluded">
          <label class="g-label">处理周期(分)</label>
          <GInputNumber v-model="qbForm.processExcludedIntervalMinutes" :min="1" :max="10080" />
        </div>
      </div>
      <template #footer>
        <GButton @click="qbDialogVisible = false">取消</GButton>
        <GButton type="primary" :loading="qbSaving" @click="saveQbAccount">保存</GButton>
      </template>
    </GDialog>

    <!-- Download Dialog -->
    <GDialog
      v-model="downloadDialogVisible"
      :title="downloadDialogTitle"
      width="480px"
    >
      <div class="space-y-4">
        <div>
          <label class="g-label">下载路径</label>
          <div class="relative">
            <LucideIcon name="FolderOpen" :size="16" class="pointer-events-none absolute left-3 top-1/2 z-10 -translate-y-1/2 text-gray-400" />
            <GInput
              v-model="downloadPath"
              placeholder="输入本地目录路径，如: C:/Downloads"
              class="[&_input]:pl-9"
            />
          </div>
        </div>
        <div v-if="downloadItems.length > 1">
          <label class="g-label">文件列表</label>
          <div class="max-h-[200px] space-y-1 overflow-y-auto rounded-md bg-gray-50 p-2 shadow-border-light">
            <div v-for="item in downloadItems" :key="item.id" class="flex items-center gap-2 px-2 py-1.5 text-sm text-gray-600">
              <LucideIcon name="File" :size="16" class="shrink-0 text-gray-400" />
              <span class="truncate">{{ item.fileName }}</span>
            </div>
          </div>
        </div>
      </div>

      <template #footer>
        <GButton @click="downloadDialogVisible = false">取消</GButton>
        <GButton type="primary" :loading="downloading" @click="executeDownload">开始下载</GButton>
      </template>
    </GDialog>

    <!-- WebDAV Password Dialog -->
    <GDialog
      v-model="webdavPasswordDialogVisible"
      title="修改 WebDAV 账户密码"
      width="480px"
    >
      <div class="space-y-4">
        <div>
          <label class="g-label">当前用户名</label>
          <GInput
            v-model="webdavPasswordForm.currentUsername"
            placeholder="请输入当前用户名"
          />
        </div>
        <div>
          <label class="g-label">新用户名</label>
          <GInput
            v-model="webdavPasswordForm.newUsername"
            placeholder="请输入新用户名"
          />
        </div>
        <div>
          <label class="g-label">新密码</label>
          <GInput
            v-model="webdavPasswordForm.newPassword"
            type="password"
            placeholder="请输入新密码"
          />
        </div>
        <div>
          <label class="g-label">确认新密码</label>
          <GInput
            v-model="webdavPasswordForm.confirmPassword"
            type="password"
            placeholder="请再次输入新密码"
          />
        </div>
      </div>

      <template #footer>
        <GButton @click="webdavPasswordDialogVisible = false">取消</GButton>
        <GButton
          type="primary"
          :loading="webdavSaving"
          @click="changeWebdavPassword"
        >
          确认修改
        </GButton>
      </template>
    </GDialog>
    </template>
  </div>
</template>

<script setup>
import { ref, onUnmounted, nextTick, computed, watch, reactive } from 'vue'
import { toast } from '@/utils/toast'
import { confirmDialog } from '@/utils/confirm'
import { GAlert, GButton, GDialog, GDropdown, GEmpty, GInput, GInputNumber, GSelect, GSpin, GSwitch, GTable, GTabs, GTag } from '@/components/ui'
import LucideIcon from '@/components/LucideIcon'
import { useRoute } from 'vue-router'
import { authApi } from '@/api/auth'
import { baiduPanAccountApi } from '@/api/baiduPan'
import { cacheApi } from '@/api/cache'
import { syncApi } from '@/api/sync'
import { cloudAccountsApi } from '@/api/cloudAccounts'
import { embyAccountsApi } from '@/api/embyAccounts'
import { notificationEmailApi } from '@/api/notificationEmail'
import { getElasticsearchConfigs, createElasticsearchConfig, updateElasticsearchConfig, getElasticsearchStatus, testElasticsearchConnection, reloadElasticsearchConfig, getActiveElasticsearchConfig } from '@/api/elasticsearchApi'
import { getRobotConfigs, createRobotConfig, updateRobotConfig, deleteRobotConfig, testRobotConfig } from '@/api/robotApi'
import alertConfigApi from '@/api/alertConfigApi'
import { getQBAccounts, createQBAccount, updateQBAccount, deleteQBAccount, testQBConnection } from '@/api/qbittorrentApi'
import logsApi from '@/api/logs'
import { webdavApi } from '@/api/webdav'
import { Client } from '@stomp/stompjs'
import { formatDate, formatBytes } from '@/utils/format'
import {
  defaultDesktopConfig,
  getAuthCallbackUrl,
  getWsBaseUrl,
  isDesktopClient,
  loadDesktopConfig,
  openDesktopDirectoryDialog,
  saveDesktopConfig as persistDesktopConfig
} from '@/utils/desktopRuntime'
import { stripWindowsVerbatimPrefix } from '@/utils/path'

const route = useRoute()
const isLogPage = computed(() => route.path === '/system-logs')
const authStatus = ref({ authenticated: false })
const baiduAuthStatus = ref({ authenticated: false })
const baiduAccounts = ref([])
const baiduUinfo = ref(null)
const baiduQuota = ref(null)
const fetchingBaiduUinfo = ref(false)
const fetchingBaiduQuota = ref(false)
const rateLimitStatus = ref(null)
let rateLimitPollingTimer = null
const rateLimitPolicies = ref([])
const rateLimitPolicyForms = reactive({})
const cloud115IssueStatus = ref({ blocked: false, captchaUrl: '', errorCode: '', detectedAt: null, reason: '' })
const clearingCloud115Issue = ref(false)
let cloud115IssuePollTimer = null
const accounts = ref([])
const accountTab = ref('cloud115')

// 网盘空间监控
const spaceInfoList = ref([])
const spaceInfoLoading = ref(false)

// 并发控制
const concurrencyStatus = ref(null)
const concurrencyLoading = ref(false)
const concurrencyConfig = ref({ maxConcurrentTasks: 5 })
const updatingConcurrency = ref(false)
const authProvider = ref('CLOUD115')
const emailConfigSaving = ref(false)
const sendingTestEmail = ref(false)
const emailConfig = ref({
  id: 1,
  enabled: false,
  taskFailureNotifyEnabled: true,
  notifyStartTime: '',
  notifyEndTime: '',
  notifyIntervalMinutes: 30,
  smtpHost: 'smtp.163.com',
  smtpPort: 465,
  smtpUsername: '',
  smtpPassword: '',
  smtpPasswordEnv: '',
  sslEnabled: true,
  startTlsEnabled: false,
  fromAddress: '',
  toAddress: '2434537952@qq.com',
  passwordConfigured: false
})
const esConfig = ref({
  id: null,
  name: '',
  hosts: '',
  apiKey: '',
  username: '',
  password: '',
  enabled: true,
  verifyCerts: false,
  timeout: 30,
  maxRetries: 3,
  indexPrefix: 'filesync',
  bufferSize: 200,
  flushIntervalSeconds: 10
})
const esStatus = ref({ enabled: false, bufferSize: 0 })
const esConfigSaving = ref(false)
const testingEsConnection = ref(false)
const reloadingEsConfig = ref(false)
const robotConfigs = ref([])
const robotDialogVisible = ref(false)
const editingRobot = ref(null)
const robotForm = ref({
  name: '',
  type: 'FEISHU',
  webhookUrl: '',
  secret: '',
  enabled: true,
  notifyStartTime: '',
  notifyEndTime: '',
  notifyIntervalMinutes: 30
})
const savingRobot = ref(false)

const alertConfigs = ref([])
const alertDialogVisible = ref(false)
const alertDialogTitle = ref('添加告警配置')
const alertForm = ref({
  type: 'ROBOT',
  id: null,
  name: '',
  enabled: true,
  robotType: 'FEISHU',
  webhookUrl: '',
  secret: '',
  notifyStartTime: '',
  notifyEndTime: '',
  notifyIntervalMinutes: 30,
  taskFailureNotifyEnabled: true,
  toAddress: '',
  smtpHost: 'smtp.163.com',
  smtpPort: 465,
  smtpUsername: '',
  smtpPassword: '',
  smtpPasswordEnv: '',
  fromAddress: '',
  sslEnabled: true,
  startTlsEnabled: false,
  hosts: '',
  apiKey: '',
  username: '',
  password: '',
  verifyCerts: false,
  timeout: 30,
  maxRetries: 3,
  indexPrefix: 'filesync',
  bufferSize: 200,
  flushIntervalSeconds: 10
})
const savingAlertConfig = ref(false)

const qbAccounts = ref([])
const qbDialogVisible = ref(false)
const qbIsEdit = ref(false)
const qbSaving = ref(false)
const qbForm = ref({
  id: null,
  name: '',
  serverUrl: 'http://localhost:8080',
  username: 'admin',
  password: '',
  enabled: true,
  autoProcessExcluded: false,
  processExcludedIntervalMinutes: 60
})
const objectAccounts = ref([])
const embyAccounts = ref([])
const objectAccountDialogVisible = ref(false)
const objectAccountIsEdit = ref(false)
const objectAccountSaving = ref(false)
const objectAccountForm = ref({
  id: null,
  name: '',
  provider: 'ALIYUN_OSS',
  enabled: true,
  endpoint: '',
  region: '',
  bucket: '',
  prefix: '',
  accessKeyId: '',
  accessKeySecret: '',
  accessKeySecretEnv: '',
  sessionToken: '',
  sessionTokenEnv: ''
})

const embyAccountDialogVisible = ref(false)
const embyAccountIsEdit = ref(false)
const embyAccountSaving = ref(false)
const embyAccountForm = ref({
  id: null,
  name: '',
  serverUrl: '',
  apiKey: '',
  apiKeyEnv: '',
  enabled: true
})
const logItems = ref([])
const logLoading = ref(false)
const logLimit = ref(200)
const autoScrollLogs = ref(true)
const logConnected = ref(false)
const logListRef = ref(null)
let logStompClient = null
const treeCacheStatus = ref({
  nodeCount: 0,
  fileCount: 0,
  lastSuccessEpochMs: 0,
  refreshing: false,
  dirty: false,
  ready: false,
  refreshPhase: '',
  refreshStartedEpochMs: 0,
  refreshCurrentDirId: '',
  refreshProcessedDirs: 0,
  refreshPendingDirs: 0,
  refreshDiscoveredDirs: 0,
  refreshFileCountSoFar: 0
})
const whitelist = ref([])
const blacklist = ref([])

// 黑白名单搜索
const whitelistSearch = ref({
  keyword: '',
  dateRange: null
})
const blacklistSearch = ref({
  keyword: '',
  dateRange: null
})

// 视图适配：原生 date 输入 ↔ dateRange 数组（替代 el-date-picker daterange）
const makeDateRangeAdapter = (searchRef, index) => computed({
  get: () => searchRef.value.dateRange?.[index] || '',
  set: (v) => {
    const pair = [...(searchRef.value.dateRange || ['', ''])]
    pair[index] = v || ''
    searchRef.value.dateRange = pair[0] || pair[1] ? pair : null
  }
})
const whitelistStartDate = makeDateRangeAdapter(whitelistSearch, 0)
const whitelistEndDate = makeDateRangeAdapter(whitelistSearch, 1)
const blacklistStartDate = makeDateRangeAdapter(blacklistSearch, 0)
const blacklistEndDate = makeDateRangeAdapter(blacklistSearch, 1)

const rateLimitStrategyOptions = [
  { label: '不启用', value: 'NONE' },
  { label: '阻止(直接失败)', value: 'BLOCK' },
  { label: '排队等待(推荐)', value: 'QUEUE' }
]

const policyKey = (provider, accountId, cloudAccountId) =>
  `${provider}:${accountId ?? 'none'}:${cloudAccountId ?? 'none'}`

const defaultPolicyForm = (provider, accountId, cloudAccountId) => ({
  id: null,
  provider,
  accountId: accountId ?? null,
  cloudAccountId: cloudAccountId ?? null,
  enabled: true,
  strategy: 'QUEUE',
  waitSeconds: 1800,
  emailNotify: true,
  saving: false
})

const initRateLimitPolicyForms = () => {
  const getSaved = (provider, accountId, cloudAccountId) =>
    (rateLimitPolicies.value || []).find(p =>
      p.provider === provider &&
      (p.accountId ?? null) === (accountId ?? null) &&
      (p.cloudAccountId ?? null) === (cloudAccountId ?? null)
    )

  const ensure = (provider, accountId, cloudAccountId) => {
    const key = policyKey(provider, accountId, cloudAccountId)
    const saved = getSaved(provider, accountId, cloudAccountId)
    rateLimitPolicyForms[key] = {
      ...defaultPolicyForm(provider, accountId, cloudAccountId),
      ...(saved || {}),
      provider,
      accountId: accountId ?? null,
      cloudAccountId: cloudAccountId ?? null,
      saving: false
    }
  }

  ;(accounts.value || []).forEach(acc => ensure(acc.provider || 'CLOUD115', acc.accountId, null))
  ;(baiduAccounts.value || []).forEach(acc => ensure(acc.provider || 'BAIDU_PAN', acc.accountId, null))
  ;(objectAccounts.value || []).forEach(acc => ensure(acc.provider, null, acc.id))
}

const fetchRateLimitPolicies = async () => {
  try {
    const res = await syncApi.listRateLimitPolicies()
    if (res.success) {
      rateLimitPolicies.value = res.data || []
      initRateLimitPolicyForms()
    }
  } catch (e) {
    console.error('获取风控策略失败', e)
  }
}

const saveRateLimitPolicy = async (provider, accountId, cloudAccountId) => {
  const key = policyKey(provider, accountId, cloudAccountId)
  const form = rateLimitPolicyForms[key]
  if (!form) return
  try {
    form.saving = true
    const payload = { ...form }
    delete payload.saving
    const res = await syncApi.upsertRateLimitPolicy(payload)
    if (res.success) {
      toast.success(res.message || '保存成功')
      await fetchRateLimitPolicies()
    } else {
      toast.error(res.message || '保存失败')
    }
  } catch (e) {
    console.error('保存风控策略失败', e)
  } finally {
    form.saving = false
  }
}

const loadDesktopSettings = async () => {
  if (!desktopClient) return
  try {
    Object.assign(desktopConfig, await loadDesktopConfig())
  } catch (e) {
    console.error('读取 Windows 客户端配置失败', e)
  }
}

const saveDesktopSettings = async () => {
  if (!desktopClient) return
  try {
    desktopConfigSaving.value = true
    Object.assign(desktopConfig, await persistDesktopConfig({ ...desktopConfig }))
    toast.success('Windows 客户端配置已保存')
  } catch (e) {
    toast.error(e?.message || '保存 Windows 客户端配置失败')
  } finally {
    desktopConfigSaving.value = false
  }
}

const pickDesktopDirectory = async (field) => {
  if (!desktopClient) return
  const dir = await openDesktopDirectoryDialog()
  if (dir) {
    desktopConfig[field] = stripWindowsVerbatimPrefix(dir)
  }
}

const authDialogVisible = ref(false)
const isReauthMode = ref(false)
const quick115Auth = ref(false)
let authSession = 0
const showAuthSteps = ref(false)
const activeAuthTab = ref('accountConfig')
const authUrl = ref('')
const authCode = ref('')
const accountId = ref('default')
const accountName = ref('')
const authRateLimitPolicy = ref({
  enabled: true,
  strategy: 'QUEUE',
  waitSeconds: 1800,
  emailNotify: true
})
const loadingAuthUrl = ref(false)
const submittingAuth = ref(false)
const authConfig = ref({
  clientId: '',
  clientSecret: '',
  redirectUri: ''
})

const cloud115EditDialogVisible = ref(false)
const cloud115EditForm = ref({
  accountId: '',
  accountName: '',
  policy: {
    enabled: true,
    strategy: 'QUEUE',
    waitSeconds: 1800,
    emailNotify: true
  },
  saving: false
})

const downloadDialogVisible = ref(false)
const downloadDialogTitle = ref('下载文件')
const downloadPath = ref('')
const downloadItems = ref([])
const downloading = ref(false)
const selectedBlacklistIds = ref([])
const desktopClient = isDesktopClient()
const desktopConfigSaving = ref(false)
const desktopConfig = reactive({ ...defaultDesktopConfig })

// WebDAV 配置
const webdavConfig = ref({
  enabled: false,
  username: 'admin',
  password: '',
  rangeRequestsEnabled: true
})
const webdavLoading = ref(false)
const webdavSaving = ref(false)
const webdavPasswordDialogVisible = ref(false)
const webdavPasswordForm = ref({
  currentUsername: '',
  newUsername: '',
  newPassword: '',
  confirmPassword: ''
})

const handleAddAccount = () => {
  if (accountTab.value === 'cloud115') {
    showAuthDialog()
    return
  }
  if (accountTab.value === 'baiduPan') {
    showAuthDialog()
    return
  }
  if (accountTab.value === 'emby') {
    openEmbyAccountCreate()
    return
  }
  if (accountTab.value === 'qbittorrent') {
    openQbCreate()
    return
  }
  openObjectAccountCreate()
}

const resetObjectAccountForm = () => {
  objectAccountForm.value = {
    id: null,
    name: '',
    provider: 'ALIYUN_OSS',
    enabled: true,
    endpoint: '',
    region: '',
    bucket: '',
    prefix: '',
    accessKeyId: '',
    accessKeySecret: '',
    accessKeySecretEnv: '',
    sessionToken: '',
    sessionTokenEnv: ''
  }
}

const getProviderLabel = (provider) => {
  const labels = {
    'CLOUD115': '115网盘',
    'BAIDU_PAN': '百度网盘',
    'ALIYUN_OSS': '阿里云OSS',
    'TENCENT_COS': '腾讯云COS',
    'AWS_S3': 'AWS S3',
    'WEBDAV': 'WebDAV'
  }
  return labels[provider] || provider
}

const openObjectAccountCreate = () => {
  resetObjectAccountForm()
  objectAccountIsEdit.value = false
  objectAccountDialogVisible.value = true
}

const openObjectAccountEdit = (row) => {
  resetObjectAccountForm()
  objectAccountForm.value = { ...objectAccountForm.value, ...row, accessKeySecret: '', sessionToken: '' }
  objectAccountIsEdit.value = true
  objectAccountDialogVisible.value = true
}

const submitObjectAccount = async () => {
  objectAccountSaving.value = true
  try {
    const payload = { ...objectAccountForm.value }
    const res = objectAccountIsEdit.value
      ? await cloudAccountsApi.update(payload.id, payload)
      : await cloudAccountsApi.create(payload)
    if (res.success) {
      toast.success(res.message || '保存成功')
      objectAccountDialogVisible.value = false
      await fetchData()
    }
  } finally {
    objectAccountSaving.value = false
  }
}

const deleteObjectAccount = async (row) => {
  await confirmDialog(`确认删除对象存储账号「${row.name}」？`, '提示', { type: 'warning' })
  const res = await cloudAccountsApi.delete(row.id)
  if (res.success) {
    toast.success('删除成功')
    await fetchData()
  }
}

const resetEmbyAccountForm = () => {
  embyAccountForm.value = {
    id: null,
    name: '',
    serverUrl: '',
    apiKey: '',
    apiKeyEnv: '',
    enabled: true
  }
}

const fetchCloud115IssueStatus = async () => {
  try {
    const res = await syncApi.getCloud115IssueStatus()
    if (res.success) {
      cloud115IssueStatus.value = res.data || { blocked: false }
    }
  } catch (e) {
  }
}

const fetchBaiduUinfo = async () => {
  try {
    fetchingBaiduUinfo.value = true
    const res = await baiduPanAccountApi.uinfo(true)
    if (res.success) {
      baiduUinfo.value = res.data || null
    } else {
      toast.error(res.message || '获取用户信息失败')
    }
  } finally {
    fetchingBaiduUinfo.value = false
  }
}

const fetchBaiduQuota = async () => {
  try {
    fetchingBaiduQuota.value = true
    const res = await baiduPanAccountApi.quota(1, 1)
    if (res.success) {
      baiduQuota.value = res.data || null
    } else {
      toast.error(res.message || '获取容量信息失败')
    }
  } finally {
    fetchingBaiduQuota.value = false
  }
}

const fetchEmailConfig = async () => {
  try {
    const res = await notificationEmailApi.getConfig()
    if (res.success) {
      const data = res.data || {}
      emailConfig.value = {
        ...emailConfig.value,
        ...data,
        smtpPassword: ''
      }
    }
  } catch (e) {
  }
}

const saveEmailConfig = async () => {
  emailConfigSaving.value = true
  try {
    const payload = { ...emailConfig.value }
    const res = await notificationEmailApi.saveConfig(payload)
    if (res.success) {
      toast.success(res.message || '保存成功')
      const data = res.data || {}
      emailConfig.value = { ...emailConfig.value, ...data, smtpPassword: '' }
    } else {
      toast.error(res.message || '保存失败')
    }
  } finally {
    emailConfigSaving.value = false
  }
}

const sendTestEmail = async () => {
  sendingTestEmail.value = true
  try {
    const res = await notificationEmailApi.sendTest({ toAddress: emailConfig.value.toAddress })
    if (res.success) {
      toast.success(res.message || '发送成功')
    } else {
      toast.error(res.message || '发送失败')
    }
  } finally {
    sendingTestEmail.value = false
  }
}

const fetchEsConfig = async () => {
  try {
    const res = await getActiveElasticsearchConfig()
    if (res.success && res.data) {
      esConfig.value = { ...esConfig.value, ...res.data, password: '', apiKey: '' }
    }
    const statusRes = await getElasticsearchStatus()
    if (statusRes.success) {
      esStatus.value = statusRes.data || { enabled: false, bufferSize: 0 }
    }
  } catch (e) {
    console.error('获取ES配置失败', e)
  }
}

const saveEsConfig = async () => {
  esConfigSaving.value = true
  try {
    const payload = { ...esConfig.value }
    const res = esConfig.value.id
      ? await updateElasticsearchConfig(esConfig.value.id, payload)
      : await createElasticsearchConfig(payload)
    if (res.success) {
      toast.success(res.message || '保存成功')
      if (res.data) {
        esConfig.value = { ...esConfig.value, ...res.data, password: '', apiKey: '' }
      }
      await fetchEsConfig()
    } else {
      toast.error(res.message || '保存失败')
    }
  } finally {
    esConfigSaving.value = false
  }
}

const testEsConnection = async () => {
  testingEsConnection.value = true
  try {
    const res = await testElasticsearchConnection(esConfig.value)
    if (res.success) {
      toast.success('连接成功')
    } else {
      toast.error(res.message || '连接失败')
    }
  } finally {
    testingEsConnection.value = false
  }
}

const reloadEsConfig = async () => {
  reloadingEsConfig.value = true
  try {
    const res = await reloadElasticsearchConfig()
    if (res.success) {
      toast.success('配置已重载')
      await fetchEsConfig()
    } else {
      toast.error(res.message || '重载失败')
    }
  } finally {
    reloadingEsConfig.value = false
  }
}

const fetchRobotConfigs = async () => {
  try {
    const res = await getRobotConfigs()
    if (res.success) {
      robotConfigs.value = (res.data || []).map(r => ({ ...r, testing: false }))
    }
  } catch (e) {
    console.error('获取机器人配置失败', e)
  }
}

const showRobotDialog = (robot = null) => {
  editingRobot.value = robot
  if (robot) {
    robotForm.value = { ...robot, secret: '' }
  } else {
    robotForm.value = {
      name: '',
      type: 'FEISHU',
      webhookUrl: '',
      secret: '',
      enabled: true,
      notifyStartTime: '',
      notifyEndTime: '',
      notifyIntervalMinutes: 30
    }
  }
  robotDialogVisible.value = true
}

const saveRobot = async () => {
  savingRobot.value = true
  try {
    const res = editingRobot.value?.id
      ? await updateRobotConfig(editingRobot.value.id, robotForm.value)
      : await createRobotConfig(robotForm.value)
    if (res.success) {
      toast.success('保存成功')
      robotDialogVisible.value = false
      await fetchRobotConfigs()
    } else {
      toast.error(res.message || '保存失败')
    }
  } finally {
    savingRobot.value = false
  }
}

const testRobot = async (robot) => {
  robot.testing = true
  try {
    const res = await testRobotConfig(robot.id)
    if (res.success && res.data) {
      toast.success('测试消息发送成功')
    } else {
      toast.error(res.message || '发送失败')
    }
  } finally {
    robot.testing = false
  }
}

const removeRobot = async (robot) => {
  try {
    await confirmDialog('确定要删除这个机器人配置吗？', '确认删除', { type: 'warning' })
    const res = await deleteRobotConfig(robot.id)
    if (res.success) {
      toast.success('删除成功')
      await fetchRobotConfigs()
    }
  } catch (e) {
    if (e !== 'cancel') console.error(e)
  }
}

const getRobotTypeTag = (type) => {
  const tags = { FEISHU: 'success', DINGTALK: 'primary', QQ: 'warning' }
  return tags[type] || 'info'
}

const getRobotTypeText = (type) => {
  const texts = { FEISHU: '飞书', DINGTALK: '钉钉', QQ: 'QQ' }
  return texts[type] || type
}

const getAlertTypeTag = (type) => {
  const tags = { ROBOT: 'success', EMAIL: 'primary', ELASTICSEARCH: 'warning' }
  return tags[type] || 'info'
}

const getAlertTypeText = (type) => {
  const texts = { ROBOT: '机器人', EMAIL: '邮件', ELASTICSEARCH: 'ES日志' }
  return texts[type] || type
}

const fetchAlertConfigs = async () => {
  try {
    const res = await alertConfigApi.getAlertConfigs()
    if (res.success) {
      alertConfigs.value = (res.data || []).map(c => ({ ...c, testing: false }))
    }
  } catch (e) {
    console.error('获取告警配置失败', e)
  }
}

const handleAddAlertConfig = (type) => {
  alertForm.value = {
    type,
    id: null,
    name: '',
    enabled: true,
    robotType: 'FEISHU',
    webhookUrl: '',
    secret: '',
    notifyStartTime: '',
    notifyEndTime: '',
    notifyIntervalMinutes: 30,
    taskFailureNotifyEnabled: true,
    toAddress: '',
    smtpHost: 'smtp.163.com',
    smtpPort: 465,
    smtpUsername: '',
    smtpPassword: '',
    smtpPasswordEnv: '',
    fromAddress: '',
    sslEnabled: true,
    startTlsEnabled: false,
    hosts: '',
    apiKey: '',
    username: '',
    password: '',
    verifyCerts: false,
    timeout: 30,
    maxRetries: 3,
    indexPrefix: 'filesync',
    bufferSize: 200,
    flushIntervalSeconds: 10
  }
  alertDialogTitle.value = type === 'ROBOT' ? '添加机器人通知' : (type === 'EMAIL' ? '邮件告警配置' : '添加ES日志配置')
  alertDialogVisible.value = true
}

const editAlertConfig = (row) => {
  alertForm.value = {
    type: row.type,
    id: row.id,
    name: row.name || '',
    enabled: row.enabled ?? true,
    robotType: row.robotType || row.type || 'FEISHU',
    webhookUrl: row.webhookUrl || '',
    secret: '',
    notifyStartTime: row.notifyStartTime || '',
    notifyEndTime: row.notifyEndTime || '',
    notifyIntervalMinutes: row.notifyIntervalMinutes || 30,
    taskFailureNotifyEnabled: row.taskFailureNotifyEnabled ?? true,
    toAddress: row.toAddress || '',
    smtpHost: row.smtpHost || 'smtp.163.com',
    smtpPort: row.smtpPort || 465,
    smtpUsername: row.smtpUsername || '',
    smtpPassword: '',
    smtpPasswordEnv: row.smtpPasswordEnv || '',
    fromAddress: row.fromAddress || '',
    sslEnabled: row.sslEnabled ?? true,
    startTlsEnabled: row.startTlsEnabled ?? false,
    hosts: row.hosts || '',
    apiKey: '',
    username: row.username || '',
    password: '',
    verifyCerts: row.verifyCerts ?? false,
    timeout: row.timeout || 30,
    maxRetries: row.maxRetries || 3,
    indexPrefix: row.indexPrefix || 'filesync',
    bufferSize: row.bufferSize || 200,
    flushIntervalSeconds: row.flushIntervalSeconds || 10
  }
  alertDialogTitle.value = row.type === 'ROBOT' ? '编辑机器人通知' : (row.type === 'EMAIL' ? '邮件告警配置' : '编辑ES日志配置')
  alertDialogVisible.value = true
}

const saveAlertConfig = async () => {
  savingAlertConfig.value = true
  try {
    let payload = { ...alertForm.value }
    if (alertForm.value.type === 'ROBOT') {
      payload = {
        id: alertForm.value.id,
        name: alertForm.value.name,
        type: alertForm.value.robotType,
        robotType: alertForm.value.robotType,
        webhookUrl: alertForm.value.webhookUrl,
        secret: alertForm.value.secret,
        enabled: alertForm.value.enabled,
        notifyStartTime: alertForm.value.notifyStartTime,
        notifyEndTime: alertForm.value.notifyEndTime,
        notifyIntervalMinutes: alertForm.value.notifyIntervalMinutes
      }
    } else if (alertForm.value.type === 'EMAIL') {
      payload = {
        id: alertForm.value.id,
        enabled: alertForm.value.enabled,
        taskFailureNotifyEnabled: alertForm.value.taskFailureNotifyEnabled,
        toAddress: alertForm.value.toAddress,
        smtpHost: alertForm.value.smtpHost,
        smtpPort: alertForm.value.smtpPort,
        smtpUsername: alertForm.value.smtpUsername,
        smtpPassword: alertForm.value.smtpPassword,
        smtpPasswordEnv: alertForm.value.smtpPasswordEnv,
        fromAddress: alertForm.value.fromAddress,
        sslEnabled: alertForm.value.sslEnabled,
        startTlsEnabled: alertForm.value.startTlsEnabled
      }
    } else if (alertForm.value.type === 'ELASTICSEARCH') {
      payload = {
        id: alertForm.value.id,
        name: alertForm.value.name,
        hosts: alertForm.value.hosts,
        apiKey: alertForm.value.apiKey,
        username: alertForm.value.username,
        password: alertForm.value.password,
        enabled: alertForm.value.enabled,
        verifyCerts: alertForm.value.verifyCerts,
        timeout: alertForm.value.timeout,
        maxRetries: alertForm.value.maxRetries,
        indexPrefix: alertForm.value.indexPrefix,
        bufferSize: alertForm.value.bufferSize,
        flushIntervalSeconds: alertForm.value.flushIntervalSeconds
      }
    }
    const res = alertForm.value.id
      ? await alertConfigApi.updateAlertConfig(alertForm.value.type, alertForm.value.id, payload)
      : await alertConfigApi.createAlertConfig(alertForm.value.type, payload)
    if (res.success) {
      toast.success('保存成功')
      alertDialogVisible.value = false
      await fetchAlertConfigs()
    } else {
      toast.error(res.message || '保存失败')
    }
  } finally {
    savingAlertConfig.value = false
  }
}

const testAlertConfigItem = async (row) => {
  row.testing = true
  try {
    const res = await alertConfigApi.testAlertConfig(row.type, row.id)
    if (res.success) {
      toast.success('测试成功')
    } else {
      toast.error(res.message || '测试失败')
    }
  } finally {
    row.testing = false
  }
}

const toggleAlertConfig = async (row) => {
  try {
    const res = await alertConfigApi.toggleAlertConfig(row.type, row.id, row.enabled)
    if (res.success) {
      toast.success(row.enabled ? '已启用' : '已禁用')
    } else {
      row.enabled = !row.enabled
      toast.error(res.message || '操作失败')
    }
  } catch (e) {
    row.enabled = !row.enabled
    toast.error('操作失败')
  }
}

const removeAlertConfig = async (row) => {
  try {
    await confirmDialog('确定要删除这个告警配置吗？', '确认删除', { type: 'warning' })
    const res = await alertConfigApi.deleteAlertConfig(row.type, row.id)
    if (res.success) {
      toast.success('删除成功')
      await fetchAlertConfigs()
    }
  } catch (e) {
    if (e !== 'cancel') console.error(e)
  }
}

const fetchQbAccounts = async () => {
  try {
    const res = await getQBAccounts()
    if (res.success) {
      qbAccounts.value = (res.data || []).map(a => ({ ...a, testing: false }))
    }
  } catch (e) {
    console.error('获取QB账户失败', e)
  }
}

const resetQbForm = () => {
  qbForm.value = {
    id: null,
    name: '',
    serverUrl: 'http://localhost:8080',
    username: 'admin',
    password: '',
    enabled: true,
    autoProcessExcluded: false,
    processExcludedIntervalMinutes: 60
  }
}

const openQbCreate = () => {
  resetQbForm()
  qbIsEdit.value = false
  qbDialogVisible.value = true
}

const openQbEdit = (row) => {
  qbForm.value = { ...row, password: '' }
  qbIsEdit.value = true
  qbDialogVisible.value = true
}

const saveQbAccount = async () => {
  qbSaving.value = true
  try {
    const payload = { ...qbForm.value }
    const res = qbIsEdit.value
      ? await updateQBAccount(payload.id, payload)
      : await createQBAccount(payload)
    if (res.success) {
      toast.success('保存成功')
      qbDialogVisible.value = false
      await fetchQbAccounts()
    } else {
      toast.error(res.message || '保存失败')
    }
  } finally {
    qbSaving.value = false
  }
}

const testQbAccount = async (row) => {
  row.testing = true
  try {
    const res = await testQBConnection(row.id)
    if (res.success && res.data) {
      toast.success('连接成功')
    } else {
      toast.error(res.success ? '连接失败，请检查地址和账号密码' : (res.message || '连接失败'))
    }
  } finally {
    row.testing = false
  }
}

const deleteQbAccount = async (row) => {
  try {
    await confirmDialog(`确认删除qBittorrent账号「${row.name}」？`, '提示', { type: 'warning' })
    const res = await deleteQBAccount(row.id)
    if (res.success) {
      toast.success('删除成功')
      await fetchQbAccounts()
    }
  } catch (e) {
    if (e !== 'cancel') console.error(e)
  }
}

const clearCloud115Issue = async () => {
  try {
    clearingCloud115Issue.value = true
    const res = await syncApi.clearCloud115Issue()
    if (res.success) {
      toast.success(res.message || '已解除账号异常状态')
      await fetchCloud115IssueStatus()
    } else {
      toast.error(res.message || '解除失败')
    }
  } finally {
    clearingCloud115Issue.value = false
  }
}

const openEmbyAccountCreate = () => {
  resetEmbyAccountForm()
  embyAccountIsEdit.value = false
  embyAccountDialogVisible.value = true
}

const openEmbyAccountEdit = (row) => {
  resetEmbyAccountForm()
  embyAccountForm.value = { ...embyAccountForm.value, ...row, apiKey: '' }
  embyAccountIsEdit.value = true
  embyAccountDialogVisible.value = true
}

const submitEmbyAccount = async () => {
  embyAccountSaving.value = true
  try {
    const payload = { ...embyAccountForm.value }
    const res = embyAccountIsEdit.value
      ? await embyAccountsApi.update(payload.id, payload)
      : await embyAccountsApi.create(payload)
    if (res.success) {
      toast.success(res.message || '保存成功')
      embyAccountDialogVisible.value = false
      await fetchData()
    }
  } finally {
    embyAccountSaving.value = false
  }
}

const deleteEmbyAccount = async (row) => {
  await confirmDialog(`确认删除Emby账号「${row.name}」？`, '提示', { type: 'warning' })
  const res = await embyAccountsApi.delete(row.id)
  if (res.success) {
    toast.success('删除成功')
    await fetchData()
  }
}

const formatLogTime = (timestamp) => {
  if (!timestamp) return '--'
  const date = new Date(timestamp)
  return date.toLocaleString('zh-CN', { 
    year: 'numeric', 
    month: '2-digit', 
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
    second: '2-digit'
  })
}

const getLogLevelType = (level) => {
  switch (level) {
    case 'ERROR':
      return 'danger'
    case 'WARN':
      return 'warning'
    case 'DEBUG':
      return 'info'
    default:
      return 'success'
  }
}

const appendLog = (item) => {
  if (!item) return
  logItems.value.push(item)
  if (logItems.value.length > 1000) {
    logItems.value.splice(0, logItems.value.length - 1000)
  }
  if (autoScrollLogs.value) {
    nextTick(() => {
      if (logListRef.value) {
        logListRef.value.scrollTop = logListRef.value.scrollHeight
      }
    })
  }
}

const fetchRecentLogs = async () => {
  try {
    logLoading.value = true
    const res = await logsApi.recent(logLimit.value)
    if (res.success) {
      logItems.value = res.data || []
      if (autoScrollLogs.value) {
        nextTick(() => {
          if (logListRef.value) {
            logListRef.value.scrollTop = logListRef.value.scrollHeight
          }
        })
      }
    }
  } catch (error) {
    console.error('获取日志失败', error)
  } finally {
    logLoading.value = false
  }
}

const clearLogs = () => {
  logItems.value = []
}

const connectLogSocket = () => {
  logStompClient = new Client({
    brokerURL: getWsBaseUrl(),
    reconnectDelay: 2000
  })
  logStompClient.onConnect = () => {
    logConnected.value = true
    logStompClient.subscribe('/topic/system-logs', (msg) => {
      try {
        const data = JSON.parse(msg.body)
        appendLog(data)
      } catch (e) {}
    })
  }
  logStompClient.onDisconnect = () => {
    logConnected.value = false
  }
  logStompClient.onStompError = () => {
    logConnected.value = false
  }
  logStompClient.activate()
}

const isAccountExpired = (account) => {
  if (!account.expiresAt) return false
  const expiresAt = new Date(account.expiresAt)
  const now = new Date()
  return now > expiresAt
}

const isAccountInvalid = (account) => isAccountExpired(account) || Boolean(account?.requiresReauth)

const isAccountEffectivelyActive = (account) => Boolean(account?.active) && !isAccountInvalid(account)

const accountStatusText = (account) => {
  if (account?.requiresReauth) return '需重新授权'
  if (isAccountExpired(account)) return '已过期'
  return account?.active ? '默认' : '未激活'
}

const accountStatusType = (account) => {
  if (isAccountInvalid(account)) return 'danger'
  return account?.active ? 'success' : 'info'
}

const cloud115AuthTip = computed(() => {
  if ((accounts.value || []).length === 0) return '请先添加115账号授权以使用网盘相关功能'
  const active = (accounts.value || []).find(a => a?.active)
  if (!active) return '请先设置一个115默认账号以使用网盘相关功能'
  if (active?.requiresReauth) return '当前默认账号已失效，需要重新授权'
  if (isAccountExpired(active)) return '当前默认账号已过期，请重新激活或重新授权'
  return '授权状态异常，请刷新页面重试'
})

const notifyAuthStatusUpdated = () => {
  window.dispatchEvent(new CustomEvent('auth-status-updated'))
}

const baiduAuthTip = computed(() => {
  if ((baiduAccounts.value || []).length === 0) return '请先添加百度网盘账号授权以使用网盘相关功能'
  const active = (baiduAccounts.value || []).find(a => a?.active)
  if (!active) return '请先设置一个百度网盘默认账号以使用网盘相关功能'
  if (active?.requiresReauth) return '当前默认账号已失效，需要重新授权'
  if (isAccountExpired(active)) return '当前默认账号已过期，请重新激活或重新授权'
  return '授权状态异常，请刷新页面重试'
})

const fetchData = async () => {
  try {
    const statusRes = await authApi.getStatus('CLOUD115')
    if (statusRes.success) authStatus.value = statusRes.data

    const baiduStatusRes = await authApi.getStatus('BAIDU_PAN')
    if (baiduStatusRes.success) baiduAuthStatus.value = baiduStatusRes.data
    
    const accountsRes = await authApi.getAccounts('CLOUD115')
    if (accountsRes.success) accounts.value = accountsRes.data || []

    const baiduAccountsRes = await authApi.getAccounts('BAIDU_PAN')
    if (baiduAccountsRes.success) baiduAccounts.value = baiduAccountsRes.data || []

    const objectAccountsRes = await cloudAccountsApi.list()
    if (objectAccountsRes.success) objectAccounts.value = objectAccountsRes.data || []

    const embyAccountsRes = await embyAccountsApi.list()
    if (embyAccountsRes.success) embyAccounts.value = embyAccountsRes.data || []
    
    const treeStatusRes = await cacheApi.getDirectoryTreeStatus()
    if (treeStatusRes.success) {
      treeCacheStatus.value = treeStatusRes.data
    }
    
    await fetchWhitelist()
    await fetchBlacklist()
    await fetchWebdavConfig()

    await fetchCloud115IssueStatus()
    await fetchEmailConfig()
    await fetchEsConfig()
    await fetchRobotConfigs()
    await fetchAlertConfigs()
    await fetchQbAccounts()
    await fetchRateLimitPolicies()
  } catch (error) {
    console.error('获取数据失败', error)
  }
}

// 黑白名单获取与搜索
const fetchWhitelist = async () => {
  try {
    const params = {}
    if (whitelistSearch.value.keyword) params.keyword = whitelistSearch.value.keyword
    if (whitelistSearch.value.dateRange && whitelistSearch.value.dateRange.length === 2) {
      params.startDate = whitelistSearch.value.dateRange[0]
      params.endDate = whitelistSearch.value.dateRange[1]
    }
    const res = await syncApi.getWhitelist(
      params.keyword,
      params.startDate,
      params.endDate
    )
    if (res.success) whitelist.value = res.data || []
  } catch (error) {
    console.error('获取白名单失败', error)
  }
}

const fetchBlacklist = async () => {
  try {
    const params = {}
    if (blacklistSearch.value.keyword) params.keyword = blacklistSearch.value.keyword
    if (blacklistSearch.value.dateRange && blacklistSearch.value.dateRange.length === 2) {
      params.startDate = blacklistSearch.value.dateRange[0]
      params.endDate = blacklistSearch.value.dateRange[1]
    }
    const res = await syncApi.getBlacklist(
      params.keyword,
      params.startDate,
      params.endDate
    )
    if (res.success) blacklist.value = res.data || []
  } catch (error) {
    console.error('获取黑名单失败', error)
  }
}

// WebDAV 配置方法
const fetchWebdavConfig = async () => {
  try {
    webdavLoading.value = true
    const res = await webdavApi.getConfig()
    if (res.success) {
      webdavConfig.value = res.data
    }
  } catch (error) {
    console.error('获取WebDAV配置失败', error)
  } finally {
    webdavLoading.value = false
  }
}

const saveWebdavConfig = async () => {
  try {
    webdavSaving.value = true
    const res = await webdavApi.updateConfig({
      enabled: webdavConfig.value.enabled,
      rangeRequestsEnabled: webdavConfig.value.rangeRequestsEnabled
    })
    if (res.success) {
      toast.success('WebDAV配置已保存')
      await fetchWebdavConfig()
    } else {
      toast.error(res.message || '保存失败')
    }
  } catch (error) {
    console.error('保存WebDAV配置失败', error)
    toast.error('保存失败')
  } finally {
    webdavSaving.value = false
  }
}

const showWebdavPasswordDialog = () => {
  webdavPasswordForm.value = {
    currentUsername: webdavConfig.value.username,
    newUsername: webdavConfig.value.username,
    newPassword: '',
    confirmPassword: ''
  }
  webdavPasswordDialogVisible.value = true
}

const changeWebdavPassword = async () => {
  const { currentUsername, newUsername, newPassword, confirmPassword } = webdavPasswordForm.value
  
  if (!currentUsername) {
    toast.error('当前用户名不能为空')
    return
  }
  if (!newUsername) {
    toast.error('新用户名不能为空')
    return
  }
  if (!newPassword) {
    toast.error('新密码不能为空')
    return
  }
  if (newPassword !== confirmPassword) {
    toast.error('两次输入的密码不一致')
    return
  }
  
  try {
    webdavSaving.value = true
    const res = await webdavApi.changePassword({
      currentUsername,
      newUsername,
      newPassword
    })
    if (res.success) {
      toast.success('账户密码已修改')
      webdavPasswordDialogVisible.value = false
      await fetchWebdavConfig()
    } else {
      toast.error(res.message || '修改失败')
    }
  } catch (error) {
    console.error('修改WebDAV密码失败', error)
    toast.error('修改失败')
  } finally {
    webdavSaving.value = false
  }
}

const searchWhitelist = () => {
  fetchWhitelist()
}

const searchBlacklist = () => {
  fetchBlacklist()
}

const showAuthDialog = async () => {
  const session = ++authSession
  quick115Auth.value = false
  activeAuthTab.value = 'accountConfig'
  showAuthSteps.value = false
  isReauthMode.value = false
  authUrl.value = ''
  authCode.value = ''
  authProvider.value = accountTab.value === 'baiduPan' ? 'BAIDU_PAN' : 'CLOUD115'
  accountId.value = authProvider.value === 'BAIDU_PAN' ? 'baidu_default' : ''
  accountName.value = ''
  authRateLimitPolicy.value = {
    enabled: true,
    strategy: 'QUEUE',
    waitSeconds: 1800,
    emailNotify: true
  }
  authDialogVisible.value = true
  
  try {
    const res = await authApi.getDefaultConfig(authProvider.value)
    if (session !== authSession) return
    if (res.success) {
      authConfig.value = {
        clientId: res.data.clientId || '',
        clientSecret: res.data.clientSecret || '',
        redirectUri: res.data.redirectUri || ''
      }
      if (authProvider.value === 'BAIDU_PAN') {
        const current = String(authConfig.value.redirectUri || '').trim()
        if (!current) {
          try {
            authConfig.value.redirectUri = getAuthCallbackUrl()
          } catch (e) {}
        }
      }
    }
  } catch (error) {
    console.error('获取默认配置失败', error)
  }
}

const normalizeBaiduRedirectUri = (input) => {
  const raw = String(input || '').trim()
  if (!raw) return ''
  if (raw.includes('#')) {
    throw new Error('redirectUri 不能包含 #')
  }
  let u = raw
  if (!u.includes('://')) {
    u = `https://${u}`
  }
  const url = new URL(u)
  if (!url.pathname || url.pathname === '/') {
    url.pathname = '/api/auth/baidu/callback'
  }
  return url.toString()
}

const normalizeCloud115AccountId = (input) => {
  const raw = String(input || '').trim()
  if (!raw) return ''
  let s = raw.replace(/[^a-zA-Z0-9._-]+/g, '_')
  s = s.replace(/_+/g, '_')
  s = s.replace(/^[_\-.]+|[_\-.]+$/g, '')
  return s
}

const makeUniqueOAuthAccountId = (base) => {
  const b = String(base || '').trim()
  if (!b) return `cloud115_${Date.now()}`
  const existing = new Set([
    ...(accounts.value || []).map(a => a.accountId),
    ...(baiduAccounts.value || []).map(a => a.accountId)
  ].filter(Boolean))
  if (!existing.has(b)) return b
  let n = 2
  while (existing.has(`${b}_${n}`)) n++
  return `${b}_${n}`
}

const getAuthUrl = async () => {
  const session = authSession
  try {
    loadingAuthUrl.value = true
    if (authProvider.value === 'BAIDU_PAN') {
      const normalized = normalizeBaiduRedirectUri(authConfig.value.redirectUri)
      if (normalized && normalized !== String(authConfig.value.redirectUri || '').trim()) {
        authConfig.value.redirectUri = normalized
        toast.warning('已自动规范化 redirectUri（补全 https 与回调路径）')
      }
    }
    const res = await authApi.getAuthUrl('filesync', authConfig.value.clientId, authConfig.value.redirectUri, authProvider.value)
    if (session !== authSession) return
    if (res.success && /^https?:\/\//i.test(res.data?.authUrl)) {
      authUrl.value = res.data.authUrl
    } else {
      toast.error(res.message || '获取授权链接失败，请检查应用配置')
    }
  } catch (error) {
    console.error('获取授权URL失败', error)
  } finally {
    loadingAuthUrl.value = false
  }
}

const copyAuthUrl = async () => {
  try {
    if (navigator.clipboard && window.isSecureContext) {
      await navigator.clipboard.writeText(authUrl.value)
      toast.success('已复制到剪贴板')
    } else {
      const textArea = document.createElement('textarea')
      textArea.value = authUrl.value
      textArea.style.position = 'fixed'
      textArea.style.left = '-9999px'
      textArea.style.top = '0'
      document.body.appendChild(textArea)
      textArea.focus()
      textArea.select()
      try {
        const successful = document.execCommand('copy')
        if (successful) {
          toast.success('已复制到剪贴板')
        } else {
          toast.error('复制失败，请手动复制')
        }
      } catch (err) {
        toast.error('复制失败，请手动复制')
      }
      document.body.removeChild(textArea)
    }
  } catch (error) {
    console.error('复制失败:', error)
    toast.error('复制失败，请手动复制')
  }
}

const submitAuth = async () => {
  try {
    submittingAuth.value = true
    if (authProvider.value === 'BAIDU_PAN') {
      const normalized = normalizeBaiduRedirectUri(authConfig.value.redirectUri)
      if (normalized && normalized !== String(authConfig.value.redirectUri || '').trim()) {
        authConfig.value.redirectUri = normalized
        toast.warning('已自动规范化 redirectUri（补全 https 与回调路径）')
      }
    }
    let finalAccountId = (accountId.value || '').trim()
    if (!finalAccountId && authProvider.value === 'CLOUD115') {
      const base = normalizeCloud115AccountId(accountName.value)
      finalAccountId = makeUniqueOAuthAccountId(base)
    }
    if (!finalAccountId) {
      finalAccountId = authProvider.value === 'BAIDU_PAN' ? `baidu_${Date.now()}` : `cloud115_${Date.now()}`
    }
    const finalAccountName = accountName.value || (authProvider.value === 'BAIDU_PAN' ? '百度网盘' : '115网盘')
    const res = await authApi.exchangeToken(authCode.value, finalAccountId, finalAccountName, { ...authConfig.value, provider: authProvider.value })
    if (res.success) {
      toast.success('授权成功')
      await syncApi.upsertRateLimitPolicy({
        provider: authProvider.value,
        accountId: finalAccountId,
        enabled: authRateLimitPolicy.value.enabled,
        strategy: authRateLimitPolicy.value.strategy,
        waitSeconds: authRateLimitPolicy.value.waitSeconds,
        emailNotify: authRateLimitPolicy.value.emailNotify
      })
      authDialogVisible.value = false
      await fetchData()
      notifyAuthStatusUpdated()
    } else {
      toast.error(res.message || '授权失败，请检查授权码是否有效')
    }
  } catch (error) {
    console.error('授权失败', error)
    toast.error(error?.message || '授权失败，请重试')
  } finally {
    submittingAuth.value = false
  }
}

const handleAccountActivation = async (account) => {
  try {
    const provider = account?.provider || (accountTab.value === 'baiduPan' ? 'BAIDU_PAN' : 'CLOUD115')
    if (isAccountInvalid(account)) {
      const result = await authApi.reactivateAccount(account.accountId, provider)
      if (result.success) {
        toast.success(result.message || '账号重新激活成功')
      } else {
        if (provider === 'CLOUD115' && !result.data?.requiresReauth) {
          if (result.data?.requiresReauth !== false) {
            toast.error(result.message || '重新激活失败')
            return
          }
          const proceed = await confirmDialog(result.message, '刷新失败', {
            confirmButtonText: '重新授权', cancelButtonText: '稍后重试'
          }).then(() => true, () => false)
          if (!proceed) return
        }
        await showReauthDialog(account, provider)
        return
      }
    } else {
      await authApi.setActiveAccount(account.accountId, provider)
      toast.success('已激活')
    }
    await fetchData()
    notifyAuthStatusUpdated()
  } catch (error) {
    console.error('激活失败', error)
    toast.error('激活失败，请重试')
  }
}

const showReauthDialog = async (account, provider) => {
  const session = ++authSession
  quick115Auth.value = provider === 'CLOUD115'
  activeAuthTab.value = 'accountConfig'
  showAuthSteps.value = false
  isReauthMode.value = true
  authUrl.value = ''
  authCode.value = ''
  authProvider.value = provider || 'CLOUD115'
  accountId.value = account.accountId || ''
  accountName.value = account.accountName || account.accountId || ''
  const key = policyKey(provider, account.accountId, null)
  authRateLimitPolicy.value = { ...(rateLimitPolicyForms[key] || defaultPolicyForm(provider, account.accountId, null)) }
  authConfig.value = { clientId: '', clientSecret: '', redirectUri: '' }
  authDialogVisible.value = true

  if (quick115Auth.value) {
    let defaults = {}
    if (!account.clientId || !account.clientSecret || !account.redirectUri) {
      try {
        defaults = (await authApi.getDefaultConfig(provider)).data || {}
      } catch (error) {
        console.error('获取默认配置失败', error)
      }
    }
    if (session !== authSession || !quick115Auth.value) return
    const clientId = account.clientId || defaults.clientId || ''
    authConfig.value = {
      clientId,
      clientSecret: account.clientSecret || (clientId === defaults.clientId && defaults.clientSecret) || '',
      redirectUri: account.redirectUri || defaults.redirectUri || ''
    }
    if (clientId && authConfig.value.clientSecret && authConfig.value.redirectUri) await getAuthUrl()
    if (session === authSession && !authUrl.value) quick115Auth.value = false
    return
  }

  try {
    const res = await authApi.getDefaultConfig(authProvider.value)
    if (res.success) {
      authConfig.value = {
        clientId: res.data.clientId || '',
        clientSecret: res.data.clientSecret || '',
        redirectUri: res.data.redirectUri || ''
      }
      if (authProvider.value === 'BAIDU_PAN') {
        const current = String(authConfig.value.redirectUri || '').trim()
        if (!current) {
          try {
            authConfig.value.redirectUri = getAuthCallbackUrl()
          } catch (e) {}
        }
      }
    }
  } catch (error) {
    console.error('获取默认配置失败', error)
  }
}

const openAccountEdit = (account) => {
  const provider = account?.provider || (accountTab.value === 'baiduPan' ? 'BAIDU_PAN' : 'CLOUD115')
  const key = policyKey(provider, account.accountId, null)
  const form = rateLimitPolicyForms[key] || defaultPolicyForm(provider, account.accountId, null)
  cloud115EditForm.value = {
    provider,
    accountId: account.accountId,
    accountName: account.accountName || account.accountId,
    policy: {
      enabled: form.enabled ?? true,
      strategy: form.strategy || 'QUEUE',
      waitSeconds: form.waitSeconds || 1800,
      emailNotify: form.emailNotify ?? true
    },
    saving: false
  }
  cloud115EditDialogVisible.value = true
}

const saveCloud115Edit = async () => {
  const form = cloud115EditForm.value
  if (!form.accountId) return
  try {
    form.saving = true
    const namePayload = { accountName: form.accountName }
    const res = await authApi.updateAccount(form.accountId, namePayload, form.provider || 'CLOUD115')
    if (!res.success) {
      toast.error(res.message || '保存失败')
      return
    }
    const policyPayload = {
      provider: form.provider || 'CLOUD115',
      accountId: form.accountId,
      enabled: form.policy.enabled,
      strategy: form.policy.strategy,
      waitSeconds: form.policy.waitSeconds,
      emailNotify: form.policy.emailNotify
    }
    const policyRes = await syncApi.upsertRateLimitPolicy(policyPayload)
    if (policyRes.success) {
      toast.success(policyRes.message || '保存成功')
      cloud115EditDialogVisible.value = false
      await fetchData()
      notifyAuthStatusUpdated()
    } else {
      toast.error(policyRes.message || '保存失败')
    }
  } catch (error) {
    console.error('保存失败', error)
  } finally {
    form.saving = false
  }
}

const deleteAccount = async (account) => {
  try {
    await confirmDialog('确定要删除该账号吗？', '确认删除', { type: 'warning' })
    const provider = account?.provider || (accountTab.value === 'baiduPan' ? 'BAIDU_PAN' : 'CLOUD115')
    await authApi.deleteAccount(account.accountId, provider)
    toast.success('已删除')
    await fetchData()
    notifyAuthStatusUpdated()
  } catch (error) {
    if (error !== 'cancel') {
      console.error('删除失败', error)
    }
  }
}

const refreshTreeCache = async () => {
  try {
    const res = await cacheApi.refreshDirectoryTree()
    if (!res?.success) {
      toast.error(res?.message || '刷新缓存失败')
      return
    }
    toast.success(res?.message || '已触发缓存刷新')
    const poll = async (count) => {
      if (count <= 0) return
      await fetchData()
      if (treeCacheStatus.value.refreshing) {
        setTimeout(() => poll(count), 1000)
      } else {
        setTimeout(() => poll(count - 1), 1000)
      }
    }
    poll(5)
  } catch (error) {
    console.error('刷新缓存失败', error)
    toast.error('刷新请求失败')
  }
}

const clearTreeCache = async () => {
  try {
    await confirmDialog('确定要清空目录树缓存吗？清空后需要重新浏览目录以重新建立缓存。', '确认清空', { type: 'warning' })
    const res = await cacheApi.clearDirectoryTree()
    if (!res?.success) {
      toast.error(res?.message || '清空缓存失败')
      return
    }
    toast.success(res?.message || '已清空目录树缓存')
    await fetchData()
  } catch (error) {
    if (error !== 'cancel') {
      console.error('清空目录树缓存失败', error)
      toast.error('清空缓存失败')
    }
  }
}

const removeFromList = async (id) => {
  try {
    await syncApi.removeFromFilterList(id)
    toast.success('已移除')
    fetchData()
  } catch (error) {
    console.error('移除失败', error)
  }
}

const whitelistImportInputRef = ref(null)
const blacklistImportInputRef = ref(null)

const exportWhitelist = async () => {
  try {
    const res = await syncApi.exportWhitelist()
    const blob = new Blob([res?.data || res], { type: 'application/json' })
    const url = URL.createObjectURL(blob)
    const a = document.createElement('a')
    a.href = url
    a.download = 'whitelist.json'
    a.click()
    URL.revokeObjectURL(url)
  } catch (error) {
    console.error('导出白名单失败', error)
    toast.error('导出失败')
  }
}

const triggerImportWhitelist = () => {
  if (!whitelistImportInputRef.value) return
  whitelistImportInputRef.value.value = ''
  whitelistImportInputRef.value.click()
}

const handleWhitelistImportChange = async (event) => {
  const file = event?.target?.files?.[0]
  if (!file) return
  try {
    const text = await file.text()
    const items = JSON.parse(text)
    if (!Array.isArray(items)) {
      toast.error('文件格式无效')
      return
    }
    const res = await syncApi.importWhitelist(items)
    if (!res?.success) {
      toast.error(res?.message || '导入失败')
      return
    }
    toast.success(res?.message || '导入成功')
    fetchData()
  } catch (error) {
    console.error('导入白名单失败', error)
    toast.error('导入失败')
  }
}

// 黑名单导入导出
const exportBlacklist = async () => {
  try {
    const res = await syncApi.exportBlacklist()
    const blob = new Blob([res?.data || res], { type: 'application/json' })
    const url = URL.createObjectURL(blob)
    const a = document.createElement('a')
    a.href = url
    a.download = 'blacklist.json'
    a.click()
    URL.revokeObjectURL(url)
  } catch (error) {
    console.error('导出黑名单失败', error)
    toast.error('导出失败')
  }
}

const triggerImportBlacklist = () => {
  if (!blacklistImportInputRef.value) return
  blacklistImportInputRef.value.value = ''
  blacklistImportInputRef.value.click()
}

const handleBlacklistImportChange = async (event) => {
  const file = event?.target?.files?.[0]
  if (!file) return
  try {
    const text = await file.text()
    const items = JSON.parse(text)
    if (!Array.isArray(items)) {
      toast.error('文件格式无效')
      return
    }
    const res = await syncApi.importBlacklist(items)
    if (!res?.success) {
      toast.error(res?.message || '导入失败')
      return
    }
    toast.success(res?.message || '导入成功')
    fetchData()
  } catch (error) {
    console.error('导入黑名单失败', error)
    toast.error('导入失败')
  }
}

const handleBlacklistSelection = (selection) => {
  selectedBlacklistIds.value = selection.map(item => item.id)
}

const showSingleDownloadDialog = (item) => {
  downloadDialogTitle.value = '下载文件'
  downloadItems.value = [item]
  downloadPath.value = stripWindowsVerbatimPrefix(downloadPath.value)
  downloadDialogVisible.value = true
}

const showBatchDownloadDialog = () => {
  downloadDialogTitle.value = `批量下载 (${selectedBlacklistIds.value.length} 个文件)`
  downloadItems.value = blacklist.value.filter(item => selectedBlacklistIds.value.includes(item.id))
  downloadPath.value = stripWindowsVerbatimPrefix(downloadPath.value)
  downloadDialogVisible.value = true
}

const executeDownload = async () => {
  if (!downloadPath.value.trim()) {
    toast.warning('请输入下载目录')
    return
  }
  
  try {
    downloading.value = true
    const targetPath = stripWindowsVerbatimPrefix(downloadPath.value)
    
    if (downloadItems.value.length === 1) {
      const res = await syncApi.downloadBlacklistFile(downloadItems.value[0], targetPath)
      if (res.success) {
        toast.success('下载成功')
        downloadDialogVisible.value = false
        fetchData()
      }
    } else {
      const payload = desktopClient ? downloadItems.value : downloadItems.value.map(item => item.id)
      const res = await syncApi.batchDownloadBlacklistFiles(payload, targetPath)
      if (res.success) {
        toast.success(`成功下载 ${res.data} 个文件`)
        downloadDialogVisible.value = false
        fetchData()
      }
    }
  } catch (error) {
    console.error('下载失败', error)
    toast.error('下载失败')
  } finally {
    downloading.value = false
  }
}

const startSettingsView = () => {
  loadDesktopSettings()
  fetchData()
  startRateLimitPolling()
  if (cloud115IssuePollTimer) clearInterval(cloud115IssuePollTimer)
  cloud115IssuePollTimer = setInterval(() => {
    fetchCloud115IssueStatus()
  }, 5000)
}

const stopSettingsView = () => {
  if (cloud115IssuePollTimer) {
    clearInterval(cloud115IssuePollTimer)
    cloud115IssuePollTimer = null
  }
  stopRateLimitPolling()
}

const getRateLimitParams = () => {
  if (accountTab.value === 'baiduPan') {
    return { provider: 'BAIDU_PAN' }
  }
  if (accountTab.value === 'cloud115') {
    return { provider: 'CLOUD115' }
  }
  return undefined
}

const fetchRateLimitStatus = async () => {
  try {
    const res = await syncApi.getRateLimitStatus(getRateLimitParams())
    if (res.success) {
      rateLimitStatus.value = res.data
    }
  } catch (error) {
    console.error('获取风控状态失败', error)
  }
}

const clearRateLimit = async () => {
  try {
    await syncApi.clearRateLimit(getRateLimitParams())
    toast.success('风控状态已清除')
    fetchRateLimitStatus()
  } catch (error) {
    console.error('清除风控失败', error)
  }
}

const clearPendingQueue = async () => {
  try {
    const res = await syncApi.clearPendingQueue(getRateLimitParams())
    if (res.success) {
      toast.success(res.message)
      fetchRateLimitStatus()
    }
  } catch (error) {
    console.error('清除队列失败', error)
  }
}

const startRateLimitPolling = () => {
  fetchRateLimitStatus()
  rateLimitPollingTimer = setInterval(fetchRateLimitStatus, 1000)
}

const stopRateLimitPolling = () => {
  if (rateLimitPollingTimer) {
    clearInterval(rateLimitPollingTimer)
    rateLimitPollingTimer = null
  }
}

const startLogView = () => {
  fetchRecentLogs()
  connectLogSocket()
}

const stopLogView = () => {
  if (logStompClient) {
    try { logStompClient.deactivate() } catch (e) {}
    logStompClient = null
  }
  logConnected.value = false
}

watch(isLogPage, (value) => {
  if (value) {
    stopSettingsView()
    startLogView()
  } else {
    stopLogView()
    startSettingsView()
  }
}, { immediate: true })

// 网盘空间监控方法
const fetchSpaceInfo = async () => {
  spaceInfoLoading.value = true
  try {
    const { spaceInfoApi } = await import('@/api/spaceInfo')
    const res = await spaceInfoApi.getAllSpaceInfo()
    if (res.success) {
      const list = []
      Object.entries(res.data || {}).forEach(([provider, accounts]) => {
        Object.entries(accounts).forEach(([accountId, info]) => {
          list.push({
            key: `${provider}-${accountId}`,
            provider,
            accountId,
            accountName: info.accountName,
            used: info.used,
            total: info.total,
            free: info.free,
            usagePercent: info.total > 0 ? (info.used / info.total) * 100 : 0
          })
        })
      })
      spaceInfoList.value = list
    }
  } catch (error) {
    console.error('获取空间信息失败', error)
  } finally {
    spaceInfoLoading.value = false
  }
}

const getProviderTagType = (provider) => {
  const types = {
    'CLOUD115': 'success',
    'BAIDU_PAN': 'primary',
    'ALIYUN_OSS': 'warning',
    'TENCENT_COS': 'warning',
    'AWS_S3': 'warning',
    'WEBDAV': 'info'
  }
  return types[provider] || 'info'
}

const getSpaceProgressColor = (percent) => {
  if (percent >= 90) return '#ef4444'
  if (percent >= 70) return '#f59e0b'
  return '#10b981'
}

// 并发控制方法
const fetchConcurrencyStatus = async () => {
  concurrencyLoading.value = true
  try {
    const res = await syncApi.getConcurrencyStatus()
    if (res.success) {
      concurrencyStatus.value = res.data
      concurrencyConfig.value.maxConcurrentTasks = res.data.maxConcurrent || 5
    }
  } catch (error) {
    console.error('获取并发状态失败', error)
  } finally {
    concurrencyLoading.value = false
  }
}

const updateConcurrency = async () => {
  updatingConcurrency.value = true
  try {
    const res = await syncApi.updateConcurrencyConfig(concurrencyConfig.value.maxConcurrentTasks)
    if (res.success) {
      toast.success('并发配置已更新')
      await fetchConcurrencyStatus()
    } else {
      toast.error(res.message || '更新失败')
    }
  } catch (error) {
    console.error('更新并发配置失败', error)
    toast.error('更新失败')
  } finally {
    updatingConcurrency.value = false
  }
}

onUnmounted(() => {
  stopSettingsView()
  stopLogView()
})
</script>
