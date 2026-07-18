<template>
  <div class="page-container fade-in">
    <div class="page-header">
      <div class="header-title">
        <h1 class="display-hero">{{ isLogPage ? '系统日志' : '系统设置' }}</h1>
        <p class="header-subtitle text-secondary">{{ isLogPage ? '实时推送后端日志' : '管理您的账号、缓存和同步规则' }}</p>
      </div>
    </div>
    <input
      ref="whitelistImportInputRef"
      type="file"
      accept="application/json"
      style="display: none"
      @change="handleWhitelistImportChange"
    />
    <input
      ref="blacklistImportInputRef"
      type="file"
      accept="application/json"
      style="display: none"
      @change="handleBlacklistImportChange"
    />

    <template v-if="!isLogPage">
    <div v-if="rateLimitStatus && rateLimitStatus.rateLimited" class="rate-limit-warning" style="margin-bottom: 16px;">
      <el-alert type="warning" :closable="false">
        <template #title>
          <span>⚠️ API风控中 - 剩余等待 {{ rateLimitStatus.remainingSeconds }} 秒</span>
        </template>
        <template #default>
          <div class="rate-limit-actions" style="margin-top: 8px; display: flex; align-items: center; gap: 12px;">
            <span>待处理请求: {{ rateLimitStatus.pendingCount }} 个</span>
            <el-button size="small" type="warning" @click="clearRateLimit">手动清除风控</el-button>
            <el-button size="small" @click="clearPendingQueue">清除队列</el-button>
          </div>
        </template>
      </el-alert>
    </div>

    <el-alert
      v-if="cloud115IssueStatus.blocked"
      type="error"
      show-icon
      :closable="false"
      style="margin-bottom: 16px;"
    >
      <template #title>
        115账号异常，需要手机验证激活
      </template>
      <template #default>
        <div style="display: flex; align-items: center; justify-content: space-between; gap: 12px; flex-wrap: wrap;">
          <div>
            <div>系统已暂停所有115相关任务的继续执行；请在手机115 App内完成验证/激活。</div>
            <div v-if="cloud115IssueStatus.captchaUrl" style="margin-top: 4px;">
              验证链接：<a :href="cloud115IssueStatus.captchaUrl" target="_blank" rel="noreferrer">{{ cloud115IssueStatus.captchaUrl }}</a>
            </div>
          </div>
          <div style="display: flex; gap: 8px;">
            <el-button type="primary" @click="clearCloud115Issue" :loading="clearingCloud115Issue">已完成验证，继续运行</el-button>
          </div>
        </div>
      </template>
    </el-alert>

    <!-- Account Management & Cache Management -->
    <el-row :gutter="24" class="main-section">
      <!-- Account Management -->
      <el-col :xs="24" :sm="24" :md="12">
        <div class="vercel-card">
          <div class="card-header">
            <div class="header-left">
              <div class="header-icon account-icon">
                <LucideIcon name="User" size="18" />
              </div>
              <div class="header-text">
                <h3>云账户</h3>
                <span class="header-desc">管理115、对象存储与Emby账号</span>
              </div>
            </div>
            <el-button type="primary" size="default" @click="handleAddAccount" class="btn-primary">
              <LucideIcon name="Plus" size="18" />
              <span>添加账号</span>
            </el-button>
          </div>
          
          <el-tabs v-model="accountTab" class="vercel-tabs">
            <el-tab-pane label="115网盘" name="cloud115">
              <div v-if="!authStatus.authenticated" class="auth-warning">
                <div class="warning-icon">
                  <LucideIcon name="AlertTriangle" size="18" />
                </div>
                <div class="warning-content">
                  <h4>未授权</h4>
                  <p>{{ cloud115AuthTip }}</p>
                </div>
              </div>
              
              <div class="accounts-list">
                <div 
                  v-for="account in accounts" 
                  :key="account.accountId" 
                  class="account-item"
                  :class="{ active: isAccountEffectivelyActive(account), expired: isAccountInvalid(account) }"
                >
                  <div class="account-avatar">
                    <LucideIcon name="User" size="18" />
                  </div>
                  <div class="account-info">
                    <div class="account-name">{{ account.accountName || account.accountId }}</div>
                    <div class="account-meta">
                      <span class="meta-item">标识: {{ account.accountName || account.accountId }}</span>
                      <span class="meta-item">
                        <LucideIcon name="Clock" size="18" />
                        过期: {{ formatDate(account.expiresAt) }}
                      </span>
                    </div>
                  </div>
                  <div class="account-status">
                    <el-tag 
                      :type="accountStatusType(account)"
                      size="small"
                    >
                      {{ accountStatusText(account) }}
                    </el-tag>
                  </div>
                  <div class="account-actions">
                    <el-button 
                      v-if="!isAccountEffectivelyActive(account)"
                      size="small" 
                      type="primary" 
                      @click="handleAccountActivation(account)"
                      circle
                      :title="isAccountInvalid(account) ? '重新激活' : '激活'"
                    >
                      <LucideIcon name="Check" size="18" />
                    </el-button>
                    <el-button
                      size="small"
                      type="success"
                      @click="openAccountEdit(account)"
                      circle
                      title="编辑账号"
                    >
                      <LucideIcon name="Pencil" size="18" />
                    </el-button>
                    <el-button 
                      size="small" 
                      class="btn-danger-light" 
                      @click="deleteAccount(account)"
                      circle
                      title="删除账号"
                    >
                      <LucideIcon name="Trash2" size="18" />
                    </el-button>
                  </div>
                </div>
                
                <div v-if="accounts.length === 0" class="empty-state-inline">
                  <LucideIcon name="Info" size="40" />
                  <p>暂无账号，请点击上方按钮添加</p>
                </div>
              </div>
            </el-tab-pane>

            <el-tab-pane label="百度网盘" name="baiduPan">
              <div v-if="!baiduAuthStatus.authenticated" class="auth-warning">
                <div class="warning-icon">
                  <LucideIcon name="AlertTriangle" size="18" />
                </div>
                <div class="warning-content">
                  <h4>未授权</h4>
                  <p>{{ baiduAuthTip }}</p>
                </div>
              </div>

              <div v-else class="action-bar">
                <el-button type="primary" @click="fetchBaiduUinfo" :loading="fetchingBaiduUinfo">获取用户信息</el-button>
                <el-button @click="fetchBaiduQuota" :loading="fetchingBaiduQuota">获取容量信息</el-button>
                <div class="info-items">
                  <span v-if="baiduUinfo?.baidu_name" class="info-text">账号：{{ baiduUinfo.baidu_name }}</span>
                  <span v-if="baiduQuota?.total" class="info-text">总容量：{{ formatBytes(baiduQuota.total) }}</span>
                  <span v-if="baiduQuota?.used" class="info-text">已用：{{ formatBytes(baiduQuota.used) }}</span>
                </div>
              </div>

              <div class="accounts-list">
                <div
                  v-for="account in baiduAccounts"
                  :key="account.accountId"
                  class="account-item"
                  :class="{ active: isAccountEffectivelyActive(account), expired: isAccountInvalid(account) }"
                >
                  <div class="account-avatar">
                    <LucideIcon name="User" size="18" />
                  </div>
                  <div class="account-info">
                    <div class="account-name">{{ account.accountName || account.accountId }}</div>
                    <div class="account-meta">
                      <span class="meta-item">标识: {{ account.accountName || account.accountId }}</span>
                      <span class="meta-item">
                        <LucideIcon name="Clock" size="18" />
                        过期: {{ formatDate(account.expiresAt) }}
                      </span>
                    </div>
                  </div>
                  <div class="account-status">
                    <el-tag
                      :type="accountStatusType(account)"
                      size="small"
                    >
                      {{ accountStatusText(account) }}
                    </el-tag>
                  </div>
                  <div class="account-actions">
                    <el-button
                      v-if="!isAccountEffectivelyActive(account)"
                      size="small"
                      type="primary"
                      @click="handleAccountActivation(account)"
                      circle
                      :title="isAccountInvalid(account) ? '重新激活' : '激活'"
                    >
                      <LucideIcon name="Check" size="18" />
                    </el-button>
                    <el-button
                      size="small"
                      type="success"
                      @click="openAccountEdit(account)"
                      circle
                      title="编辑账号"
                    >
                      <LucideIcon name="Pencil" size="18" />
                    </el-button>
                    <el-button
                      size="small"
                      type="danger"
                      @click="deleteAccount(account)"
                      circle
                      title="删除账号"
                    >
                      <LucideIcon name="Trash2" size="18" />
                    </el-button>
                  </div>
                </div>

                <div v-if="baiduAccounts.length === 0" class="empty-state-inline">
                  <LucideIcon name="Info" size="40" />
                  <p>暂无账号，请点击上方按钮添加</p>
                </div>
              </div>
            </el-tab-pane>

            <el-tab-pane label="对象存储" name="objectStorage">
              <div class="accounts-list">
                <el-table v-if="objectAccounts.length > 0" :data="objectAccounts" stripe style="width: 100%">
                  <el-table-column prop="id" label="ID" width="70" />
                  <el-table-column prop="name" label="名称" min-width="140" show-overflow-tooltip />
                  <el-table-column prop="provider" label="厂商" width="120">
                    <template #default="{ row }">
                      <el-tag :type="row.provider === 'WEBDAV' ? 'warning' : 'info'" size="small">
                        {{ getProviderLabel(row.provider) }}
                      </el-tag>
                    </template>
                  </el-table-column>
                  <el-table-column prop="bucket" label="Bucket/路径" min-width="140" show-overflow-tooltip />
                  <el-table-column prop="prefix" label="Prefix" min-width="140" show-overflow-tooltip />
                  <el-table-column prop="enabled" label="启用" width="90">
                    <template #default="{ row }">
                      <el-tag :type="row.enabled ? 'success' : 'info'" size="small">
                        {{ row.enabled ? '启用' : '禁用' }}
                      </el-tag>
                    </template>
                  </el-table-column>
                  <el-table-column label="风控策略" width="170">
                    <template #default="{ row }">
                      <template v-if="rateLimitPolicyForms[policyKey(row.provider, null, row.id)]">
                        <el-select
                          v-model="rateLimitPolicyForms[policyKey(row.provider, null, row.id)].strategy"
                          size="small"
                          style="width: 160px;"
                        >
                          <el-option v-for="opt in rateLimitStrategyOptions" :key="opt.value" :label="opt.label" :value="opt.value" />
                        </el-select>
                      </template>
                      <span v-else>-</span>
                    </template>
                  </el-table-column>
                  <el-table-column label="等待(秒)" width="120">
                    <template #default="{ row }">
                      <template v-if="rateLimitPolicyForms[policyKey(row.provider, null, row.id)]">
                        <el-input-number
                          v-model="rateLimitPolicyForms[policyKey(row.provider, null, row.id)].waitSeconds"
                          size="small"
                          :min="60"
                          :max="7200"
                        />
                      </template>
                      <span v-else>-</span>
                    </template>
                  </el-table-column>
                  <el-table-column label="邮件" width="90">
                    <template #default="{ row }">
                      <template v-if="rateLimitPolicyForms[policyKey(row.provider, null, row.id)]">
                        <el-switch
                          v-model="rateLimitPolicyForms[policyKey(row.provider, null, row.id)].emailNotify"
                        />
                      </template>
                      <span v-else>-</span>
                    </template>
                  </el-table-column>
                  <el-table-column label="操作" width="120" align="center">
                    <template #default="{ row }">
                      <el-button
                        size="small"
                        type="success"
                        circle
                        :loading="rateLimitPolicyForms[policyKey(row.provider, null, row.id)]?.saving"
                        @click="saveRateLimitPolicy(row.provider, null, row.id)"
                        title="保存风控策略"
                      >
                        <LucideIcon name="Check" size="18" />
                      </el-button>
                      <el-button size="small" type="primary" circle @click="openObjectAccountEdit(row)">
                        <LucideIcon name="Pencil" size="18" />
                      </el-button>
                      <el-button size="small" class="btn-danger-light" circle @click="deleteObjectAccount(row)">
                        <LucideIcon name="Trash2" size="18" />
                      </el-button>
                    </template>
                  </el-table-column>
                </el-table>

                <div v-if="objectAccounts.length === 0" class="empty-state-inline">
                  <LucideIcon name="Info" size="40" />
                  <p>暂无对象存储账号，请点击上方按钮添加</p>
                </div>
              </div>
            </el-tab-pane>

            <el-tab-pane label="Emby" name="emby">
              <div class="accounts-list">
                <el-table v-if="embyAccounts.length > 0" :data="embyAccounts" stripe style="width: 100%">
                  <el-table-column prop="id" label="ID" width="70" />
                  <el-table-column prop="name" label="名称" min-width="140" show-overflow-tooltip />
                  <el-table-column prop="serverUrl" label="地址" min-width="220" show-overflow-tooltip />
                  <el-table-column prop="status" label="状态" width="90">
                    <template #default="{ row }">
                      <el-tag :type="row.status === 'ONLINE' ? 'success' : (row.status === 'OFFLINE' ? 'danger' : 'info')" size="small">
                        {{ row.status === 'ONLINE' ? '在线' : (row.status === 'OFFLINE' ? '离线' : '未知') }}
                      </el-tag>
                    </template>
                  </el-table-column>
                  <el-table-column prop="lastProbeTime" label="探测时间" width="170">
                    <template #default="{ row }">{{ formatDate(row.lastProbeTime) }}</template>
                  </el-table-column>
                  <el-table-column prop="errorMessage" label="异常信息" min-width="220" show-overflow-tooltip />
                  <el-table-column prop="enabled" label="启用" width="90">
                    <template #default="{ row }">
                      <el-tag :type="row.enabled ? 'success' : 'info'" size="small">
                        {{ row.enabled ? '启用' : '禁用' }}
                      </el-tag>
                    </template>
                  </el-table-column>
                  <el-table-column label="操作" width="120" align="center">
                    <template #default="{ row }">
                      <el-button size="small" type="primary" circle @click="openEmbyAccountEdit(row)">
                        <LucideIcon name="Pencil" size="18" />
                      </el-button>
                      <el-button size="small" class="btn-danger-light" circle @click="deleteEmbyAccount(row)">
                        <LucideIcon name="Trash2" size="18" />
                      </el-button>
                    </template>
                  </el-table-column>
                </el-table>

                <div v-if="embyAccounts.length === 0" class="empty-state-inline">
                  <LucideIcon name="Info" size="40" />
                  <p>暂无Emby账号，请点击上方按钮添加</p>
                </div>
              </div>
            </el-tab-pane>

            <el-tab-pane label="qBittorrent" name="qbittorrent">
              <div class="accounts-list">
                <el-table v-if="qbAccounts.length > 0" :data="qbAccounts" stripe style="width: 100%">
                  <el-table-column prop="id" label="ID" width="70" />
                  <el-table-column prop="name" label="名称" min-width="120" show-overflow-tooltip />
                  <el-table-column label="地址" min-width="180">
                    <template #default="{ row }">{{ row.serverUrl }}</template>
                  </el-table-column>
                  <el-table-column prop="username" label="用户名" width="100" />
                  <el-table-column prop="enabled" label="启用" width="80">
                    <template #default="{ row }">
                      <el-tag :type="row.enabled ? 'success' : 'info'" size="small">
                        {{ row.enabled ? '启用' : '禁用' }}
                      </el-tag>
                    </template>
                  </el-table-column>
                  <el-table-column label="操作" width="150" align="center">
                    <template #default="{ row }">
                      <el-tooltip content="测试连接" placement="top">
                        <el-button size="small" @click="testQbAccount(row)" :loading="row.testing" circle>
                          <LucideIcon name="Zap" size="18" />
                        </el-button>
                      </el-tooltip>
                      <el-tooltip content="编辑" placement="top">
                        <el-button size="small" type="primary" circle @click="openQbEdit(row)">
                          <LucideIcon name="Pencil" size="18" />
                        </el-button>
                      </el-tooltip>
                      <el-tooltip content="删除" placement="top">
                        <el-button size="small" class="btn-danger-light" circle @click="deleteQbAccount(row)">
                          <LucideIcon name="Trash2" size="18" />
                        </el-button>
                      </el-tooltip>
                    </template>
                  </el-table-column>
                </el-table>

                <div v-if="qbAccounts.length === 0" class="empty-state-inline">
                  <LucideIcon name="Info" size="40" />
                  <p>暂无qBittorrent账号，请点击上方按钮添加</p>
                </div>
              </div>
            </el-tab-pane>
          </el-tabs>
        </div>
      </el-col>

      <!-- Cache Management -->
      <el-col :xs="24" :sm="24" :md="12">
        <div class="vercel-card">
          <div class="card-header">
            <div class="header-left">
              <div class="header-icon cache-icon">
                <LucideIcon name="FolderOpen" size="18" />
              </div>
              <div class="header-text">
                <h3>目录树缓存</h3>
                <span class="header-desc">全量目录结构与文件信息缓存</span>
              </div>
            </div>
            <div class="header-actions">
              <el-button 
                type="primary" 
                size="default" 
                @click="refreshTreeCache" 
                :loading="treeCacheStatus.refreshing"
                class="btn-primary"
              >
                <LucideIcon name="RefreshCw" size="18" />
                <span>{{ treeCacheStatus.refreshing ? '刷新中' : '立即刷新' }}</span>
              </el-button>
              <el-button
                class="btn-danger-light"
                size="default"
                @click="clearTreeCache"
                :disabled="treeCacheStatus.refreshing"
              >
                <LucideIcon name="Trash2" size="18" />
                <span>清空缓存</span>
              </el-button>
            </div>
          </div>
          
          <div class="cache-status-container">
            <el-row :gutter="24">
              <el-col :span="12">
                <div class="status-item">
                  <div class="status-label">{{ treeCacheStatus.ready ? '已缓存目录' : '加载中目录' }}</div>
                  <div class="status-value primary-text">{{ treeCacheStatus.ready ? treeCacheStatus.nodeCount : treeCacheStatus.refreshDiscoveredDirs }}</div>
                </div>
              </el-col>
              <el-col :span="12">
                <div class="status-item">
                  <div class="status-label">{{ treeCacheStatus.ready ? '已缓存文件' : '加载中文件' }}</div>
                  <div class="status-value primary-text">{{ treeCacheStatus.ready ? treeCacheStatus.fileCount : treeCacheStatus.refreshFileCountSoFar }}</div>
                </div>
              </el-col>
              <el-col :span="12">
                <div class="status-item">
                  <div class="status-label">缓存状态</div>
                  <div class="status-value status-tags">
                     <el-tag :type="treeCacheStatus.dirty ? 'warning' : 'success'" size="small" effect="light">
                        {{ treeCacheStatus.dirty ? '待更新' : '已同步' }}
                     </el-tag>
                     <el-tag v-if="treeCacheStatus.refreshing" type="primary" size="small" effect="light">
                        <div class="tag-content">
                          <LucideIcon name="RefreshCw" size="18" className="animate-spin" />
                          <span>刷新中</span>
                        </div>
                     </el-tag>
                  </div>
                </div>
              </el-col>
              <el-col :span="12">
                <div class="status-item">
                  <div class="status-label">上次刷新</div>
                  <div class="status-value time-text">{{ formatDate(treeCacheStatus.lastSuccessEpochMs) }}</div>
                </div>
              </el-col>
            </el-row>

            <div class="cache-info-tip">
               <LucideIcon name="Info" size="18" />
               <span>仅缓存/刷新你手动浏览过的目录。目录发生变更会标记为待更新；点击"立即刷新"可强制刷新已加载目录。</span>
            </div>
          </div>
        </div>
      </el-col>
    </el-row>

    <!-- WebDAV Server Configuration -->
    <el-row :gutter="24" class="webdav-section" style="margin-bottom: 24px;">
      <el-col :xs="24" :sm="24" :md="24">
        <div class="vercel-card">
          <div class="card-header">
            <div class="header-left">
              <div class="header-icon webdav-icon">
                <LucideIcon name="HardDrive" size="18" />
              </div>
              <div class="header-text">
                <h3>WebDAV 服务</h3>
                <span class="header-desc">管理系统内置 WebDAV 服务端配置</span>
              </div>
            </div>
            <div class="header-actions">
              <el-button 
                type="primary" 
                size="default" 
                @click="showWebdavPasswordDialog" 
                class="btn-primary"
              >
                <LucideIcon name="Lock" size="18" />
                <span>修改账户密码</span>
              </el-button>
            </div>
          </div>
          
          <div class="webdav-config-panel compact" style="padding: 12px 16px;">
            <el-row :gutter="12">
              <el-col :xs="12" :sm="6" :md="6">
                <div class="config-item compact">
                  <div class="config-label compact">服务状态</div>
                  <div class="config-value compact">
                    <el-switch 
                      v-model="webdavConfig.enabled" 
                      @change="saveWebdavConfig"
                      :loading="webdavSaving"
                      size="small"
                    />
                    <span class="status-text compact">{{ webdavConfig.enabled ? '已启用' : '已禁用' }}</span>
                  </div>
                </div>
              </el-col>
              <el-col :xs="12" :sm="6" :md="6">
                <div class="config-item compact">
                  <div class="config-label compact">用户名</div>
                  <div class="config-value compact">
                    <code class="username-code compact">{{ webdavConfig.username || 'admin' }}</code>
                  </div>
                </div>
              </el-col>
              <el-col :xs="12" :sm="6" :md="6">
                <div class="config-item compact">
                  <div class="config-label compact">密码</div>
                  <div class="config-value compact">
                    <code class="password-code compact">{{ webdavConfig.password || '无密码' }}</code>
                  </div>
                </div>
              </el-col>
              <el-col :xs="12" :sm="6" :md="6">
                <div class="config-item compact">
                  <div class="config-label compact">Range 请求</div>
                  <div class="config-value compact">
                    <el-switch 
                      v-model="webdavConfig.rangeRequestsEnabled" 
                      @change="saveWebdavConfig"
                      :loading="webdavSaving"
                      size="small"
                    />
                    <span class="status-text compact">{{ webdavConfig.rangeRequestsEnabled ? '已启用' : '已禁用' }}</span>
                  </div>
                </div>
              </el-col>
            </el-row>
            <el-row :gutter="12" style="margin-top: 8px;">
              <el-col :xs="24" :sm="24" :md="24">
                <div class="webdav-info-tip compact">
                  <LucideIcon name="Info" size="12" />
                  <span>WebDAV 服务端允许其他应用通过网络访问同步系统的本地文件</span>
                </div>
              </el-col>
            </el-row>
          </div>
        </div>
      </el-col>
    </el-row>

    <!-- Alert Configuration -->
    <el-row :gutter="24" class="alert-section" style="margin-bottom: 24px;">
      <el-col :xs="24" :sm="24" :md="24">
        <div class="vercel-card">
          <div class="card-header">
            <div class="header-left">
              <div class="header-icon alert-icon">
                <LucideIcon name="Bell" size="18" />
              </div>
              <div class="header-text">
                <h3>告警配置</h3>
                <span class="header-desc">管理系统告警通知规则</span>
              </div>
            </div>
            <el-dropdown @command="handleAddAlertConfig" style="margin-left: auto;">
              <el-button type="primary" size="default" class="btn-primary">
                <LucideIcon name="Plus" size="18" />
                <span>添加配置</span>
                <LucideIcon name="ChevronDown" size="14" class="el-icon--right" />
              </el-button>
              <template #dropdown>
                <el-dropdown-menu>
                  <el-dropdown-item command="ROBOT">机器人通知</el-dropdown-item>
                  <el-dropdown-item command="EMAIL">邮件告警</el-dropdown-item>
                  <el-dropdown-item command="ELASTICSEARCH">ES日志</el-dropdown-item>
                </el-dropdown-menu>
              </template>
            </el-dropdown>
          </div>
          
              <div class="alert-config-panel" style="padding: 20px;">
                <el-table :data="alertConfigs" style="width: 100%">
                  <el-table-column prop="name" label="名称" min-width="140" />
                  <el-table-column prop="type" label="类型" width="100">
                    <template #default="{ row }">
                      <el-tag :type="getAlertTypeTag(row.type)" size="small">
                        {{ getAlertTypeText(row.type) }}
                      </el-tag>
                    </template>
                  </el-table-column>
                  <el-table-column label="配置信息" min-width="200">
                    <template #default="{ row }">
                      <span v-if="row.type === 'ROBOT'">{{ row.webhookUrl }}</span>
                      <span v-else-if="row.type === 'EMAIL'">{{ row.smtpHost }}:{{ row.smtpPort }}</span>
                      <span v-else-if="row.type === 'ELASTICSEARCH'">{{ row.hosts }}</span>
                    </template>
                  </el-table-column>
                  <el-table-column prop="enabled" label="状态" width="80">
                    <template #default="{ row }">
                      <el-switch v-model="row.enabled" @change="toggleAlertConfig(row)" />
                    </template>
                  </el-table-column>
                  <el-table-column label="操作" width="150" align="center">
                    <template #default="{ row }">
                      <el-tooltip content="测试" placement="top">
                        <el-button size="small" @click="testAlertConfigItem(row)" :loading="row.testing" circle>
                          <LucideIcon name="Zap" size="18" />
                        </el-button>
                      </el-tooltip>
                      <el-tooltip content="编辑" placement="top">
                        <el-button size="small" type="primary" @click="editAlertConfig(row)" circle>
                          <LucideIcon name="Pencil" size="18" />
                        </el-button>
                      </el-tooltip>
                      <el-tooltip content="删除" placement="top" :disabled="row.type === 'EMAIL'">
                        <el-button 
                          size="small" 
                          class="btn-danger-light" 
                          @click="removeAlertConfig(row)" 
                          circle
                          :style="{ visibility: row.type === 'EMAIL' ? 'hidden' : 'visible' }"
                        >
                          <LucideIcon name="Trash2" size="18" />
                        </el-button>
                      </el-tooltip>
                    </template>
                  </el-table-column>
                </el-table>

                <el-dialog v-model="alertDialogVisible" :title="alertDialogTitle" width="550px" append-to-body class="vercel-dialog">
                  <el-form :model="alertForm" label-width="110px" v-if="alertForm.type === 'ROBOT'">
                    <el-form-item label="名称">
                      <el-input v-model="alertForm.name" placeholder="如：运维告警群" />
                    </el-form-item>
                    <el-form-item label="类型">
                      <el-select v-model="alertForm.robotType" style="width: 100%">
                        <el-option label="飞书" value="FEISHU" />
                        <el-option label="钉钉" value="DINGTALK" />
                        <el-option label="QQ" value="QQ" />
                      </el-select>
                    </el-form-item>
                    <el-form-item label="Webhook URL">
                      <el-input v-model="alertForm.webhookUrl" placeholder="机器人Webhook地址（例如：https://www.feishu.cn/flow/api/trigger-webhook/xxxx）" />
                    </el-form-item>
                    <el-form-item label="签名密钥">
                      <el-input v-model="alertForm.secret" type="password" show-password placeholder="可选，加签密钥" />
                    </el-form-item>
                    <el-form-item label="启用">
                      <el-switch v-model="alertForm.enabled" />
                    </el-form-item>
                    <el-form-item label="通知时段">
                      <el-col :span="11">
                        <el-time-select v-model="alertForm.notifyStartTime" placeholder="开始时间" :max-time="alertForm.notifyEndTime" />
                      </el-col>
                      <el-col :span="2" style="text-align: center">-</el-col>
                      <el-col :span="11">
                        <el-time-select v-model="alertForm.notifyEndTime" placeholder="结束时间" :min-time="alertForm.notifyStartTime" />
                      </el-col>
                    </el-form-item>
                    <el-form-item label="通知间隔">
                      <el-input-number v-model="alertForm.notifyIntervalMinutes" :min="1" :max="1440" />
                      <span style="margin-left: 8px">分钟</span>
                    </el-form-item>
                  </el-form>
                  
                  <el-form :model="alertForm" label-width="110px" v-else-if="alertForm.type === 'EMAIL'">
                    <el-form-item label="任务失败告警">
                      <el-switch v-model="alertForm.taskFailureNotifyEnabled" active-text="开启" inactive-text="关闭" />
                    </el-form-item>
                    <el-form-item label="通知时段">
                      <el-col :span="11">
                        <el-time-select v-model="alertForm.notifyStartTime" placeholder="开始时间" :max-time="alertForm.notifyEndTime" />
                      </el-col>
                      <el-col :span="2" style="text-align: center">-</el-col>
                      <el-col :span="11">
                        <el-time-select v-model="alertForm.notifyEndTime" placeholder="结束时间" :min-time="alertForm.notifyStartTime" />
                      </el-col>
                    </el-form-item>
                    <el-form-item label="通知间隔">
                      <el-input-number v-model="alertForm.notifyIntervalMinutes" :min="0" :max="1440" />
                      <span style="margin-left: 8px">分钟</span>
                    </el-form-item>
                    <el-form-item label="收件人">
                      <el-input v-model="alertForm.toAddress" placeholder="例如：2434537952@qq.com" />
                    </el-form-item>
                    <el-form-item label="SMTP服务器">
                      <el-input v-model="alertForm.smtpHost" placeholder="例如：smtp.163.com" />
                    </el-form-item>
                    <el-form-item label="端口">
                      <el-input v-model.number="alertForm.smtpPort" placeholder="例如：465" />
                    </el-form-item>
                    <el-form-item label="用户名">
                      <el-input v-model="alertForm.smtpUsername" placeholder="例如：xxx@163.com" />
                    </el-form-item>
                    <el-form-item label="发件人(可选)">
                      <el-input v-model="alertForm.fromAddress" placeholder="不填则使用用户名" />
                    </el-form-item>
                    <el-form-item label="授权码">
                      <el-input
                        v-model="alertForm.smtpPassword"
                        type="password"
                        show-password
                        placeholder="请输入邮箱授权码"
                      />
                    </el-form-item>
                    <el-form-item label="授权码环境变量">
                      <el-input v-model="alertForm.smtpPasswordEnv" placeholder="例如：SMTP_PASSWORD" />
                    </el-form-item>
                    <el-form-item label="SSL">
                      <el-switch v-model="alertForm.sslEnabled" active-text="开启" inactive-text="关闭" />
                    </el-form-item>
                    <el-form-item label="STARTTLS">
                      <el-switch v-model="alertForm.startTlsEnabled" active-text="开启" inactive-text="关闭" />
                    </el-form-item>
                    <el-form-item label="启用">
                      <el-switch v-model="alertForm.enabled" />
                    </el-form-item>
                  </el-form>
                  
                  <el-form :model="alertForm" label-width="120px" v-else-if="alertForm.type === 'ELASTICSEARCH'">
                    <el-form-item label="配置名称">
                      <el-input v-model="alertForm.name" placeholder="如：生产ES" />
                    </el-form-item>
                    <el-form-item label="ES地址">
                      <el-input v-model="alertForm.hosts" placeholder="多个地址用逗号分隔" />
                    </el-form-item>
                    <el-form-item label="API Key">
                      <el-input v-model="alertForm.apiKey" type="password" show-password placeholder="可选，ES API Key认证" />
                    </el-form-item>
                    <el-form-item label="用户名">
                      <el-input v-model="alertForm.username" placeholder="可选，基本认证用户名" />
                    </el-form-item>
                    <el-form-item label="密码">
                      <el-input v-model="alertForm.password" type="password" show-password placeholder="可选，基本认证密码" />
                    </el-form-item>
                    <el-form-item label="启用">
                      <el-switch v-model="alertForm.enabled" active-text="启用" inactive-text="禁用" />
                    </el-form-item>
                    <el-form-item label="验证证书">
                      <el-switch v-model="alertForm.verifyCerts" active-text="验证" inactive-text="不验证" />
                    </el-form-item>
                    <el-form-item label="超时(秒)">
                      <el-input-number v-model="alertForm.timeout" :min="5" :max="120" />
                    </el-form-item>
                    <el-form-item label="最大重试">
                      <el-input-number v-model="alertForm.maxRetries" :min="0" :max="10" />
                    </el-form-item>
                    <el-form-item label="索引前缀">
                      <el-input v-model="alertForm.indexPrefix" placeholder="如：filesync" />
                    </el-form-item>
                    <el-form-item label="缓冲区大小">
                      <el-input-number v-model="alertForm.bufferSize" :min="10" :max="1000" />
                    </el-form-item>
                    <el-form-item label="刷新间隔(秒)">
                      <el-input-number v-model="alertForm.flushIntervalSeconds" :min="1" :max="60" />
                    </el-form-item>
                  </el-form>
                  
                  <template #footer>
                    <el-button @click="alertDialogVisible = false">取消</el-button>
                    <el-button type="primary" @click="saveAlertConfig" :loading="savingAlertConfig">保存</el-button>
                  </template>
                </el-dialog>
              </div>

        </div>
      </el-col>
    </el-row>

    <el-row v-if="desktopClient" :gutter="24" class="desktop-client-section">
      <el-col :xs="24" :sm="24" :md="24">
        <div class="vercel-card">
          <div class="card-header">
            <div class="header-left">
              <div class="header-icon desktop-icon">
                <LucideIcon name="MonitorCog" size="18" />
              </div>
              <div class="header-text">
                <h3>Windows 客户端</h3>
                <span class="header-desc">管理客户端下载、代理与后台常驻</span>
              </div>
            </div>
            <el-button type="primary" class="btn-primary" :loading="desktopConfigSaving" @click="saveDesktopSettings">
              <LucideIcon name="Save" size="18" />
              保存配置
            </el-button>
          </div>
          <div class="desktop-config-panel">
            <el-form :model="desktopConfig" label-width="130px">
              <el-row :gutter="20">
                <el-col :xs="24" :md="12">
                  <el-form-item label="默认下载目录">
                    <el-input v-model="desktopConfig.defaultDownloadDir" placeholder="选择默认下载目录">
                      <template #append>
                        <el-button @click="pickDesktopDirectory('defaultDownloadDir')">
                          <LucideIcon name="FolderOpen" size="16" />
                        </el-button>
                      </template>
                    </el-input>
                  </el-form-item>
                </el-col>
                <el-col :xs="24" :md="12">
                  <el-form-item label="同步工作目录">
                    <el-input v-model="desktopConfig.syncWorkDir" placeholder="选择同步工作目录">
                      <template #append>
                        <el-button @click="pickDesktopDirectory('syncWorkDir')">
                          <LucideIcon name="FolderOpen" size="16" />
                        </el-button>
                      </template>
                    </el-input>
                  </el-form-item>
                </el-col>
                <el-col :xs="24" :md="12">
                  <el-form-item label="下载并发数">
                    <el-input-number v-model="desktopConfig.downloadConcurrency" :min="1" :max="16" />
                  </el-form-item>
                </el-col>
                <el-col :xs="24" :md="12">
                  <el-form-item label="单任务线程数">
                    <el-input-number v-model="desktopConfig.perTaskThreads" :min="1" :max="16" />
                  </el-form-item>
                </el-col>
                <el-col :xs="24" :md="12">
                  <el-form-item label="代理模式">
                    <el-select v-model="desktopConfig.proxyMode" style="width: 100%;">
                      <el-option label="使用系统代理" value="system" />
                      <el-option label="不使用代理" value="none" />
                      <el-option label="手动代理" value="manual" />
                    </el-select>
                  </el-form-item>
                </el-col>
                <el-col :xs="24" :md="12">
                  <el-form-item label="代理地址">
                    <el-input v-model="desktopConfig.proxyUrl" :disabled="desktopConfig.proxyMode !== 'manual'" placeholder="http://127.0.0.1:7890" />
                  </el-form-item>
                </el-col>
                <el-col :xs="24" :md="12">
                  <el-form-item label="开机启动">
                    <el-switch v-model="desktopConfig.startOnBoot" />
                  </el-form-item>
                </el-col>
                <el-col :xs="24" :md="12">
                  <el-form-item label="最小化到托盘">
                    <el-switch v-model="desktopConfig.minimizeToTray" />
                  </el-form-item>
                </el-col>
              </el-row>
            </el-form>
          </div>
        </div>
      </el-col>
    </el-row>

    <!-- Whitelist & Blacklist -->
    <el-row :gutter="24" class="filter-section">
      <!-- Whitelist -->
      <el-col :xs="24" :sm="24" :md="12">
        <div class="vercel-card">
          <div class="card-header">
            <div class="header-left">
              <div class="header-icon whitelist-icon">
                <LucideIcon name="CheckCircle" size="18" />
              </div>
              <div class="header-text">
                <h3>白名单</h3>
                <span class="header-desc">跳过排重检查的文件</span>
              </div>
            </div>
            <div class="header-actions">
              <div class="count-badge">{{ whitelist.length }} 条</div>
              <el-button size="small" @click="exportWhitelist" class="btn-secondary">
                <LucideIcon name="Download" size="18" />
                导出
              </el-button>
              <el-button size="small" @click="triggerImportWhitelist" class="btn-secondary">
                <LucideIcon name="UploadCloud" size="18" />
                导入
              </el-button>
            </div>
          </div>
          
          <!-- 白名单搜索 -->
          <div class="filter-search-bar">
            <el-input
              v-model="whitelistSearch.keyword"
              placeholder="搜索文件名、番号..."
              size="small"
              clearable
              @keyup.enter="searchWhitelist"
            >
              <template #append>
                <el-button size="small" @click="searchWhitelist">
                  <LucideIcon name="Search" size="14" />
                </el-button>
              </template>
            </el-input>
            <el-date-picker
              v-model="whitelistSearch.dateRange"
              type="daterange"
              size="small"
              range-separator="至"
              start-placeholder="开始日期"
              end-placeholder="结束日期"
              value-format="YYYY-MM-DD"
              @change="searchWhitelist"
            />
          </div>
          
          <div class="filter-list">
            <el-table :data="whitelist" class="vercel-table" max-height="320">
              <el-table-column prop="fileName" label="文件名" min-width="180" show-overflow-tooltip>
                <template #default="{ row }">
                  <div class="file-cell">
                    <LucideIcon name="File" size="18" class="file-icon" />
                    <span>{{ row.fileName }}</span>
                  </div>
                </template>
              </el-table-column>
              <el-table-column prop="baseCode" label="番号" width="100">
                <template #default="{ row }">
                  <el-tag v-if="row.baseCode" size="small" type="info">{{ row.baseCode }}</el-tag>
                </template>
              </el-table-column>
              <el-table-column label="操作" width="80" align="center">
                <template #default="{ row }">
                  <el-button 
                    size="small" 
                    @click="removeFromList(row.id)"
                    circle
                    class="btn-icon-delete"
                  >
                    <LucideIcon name="X" size="16" />
                  </el-button>
                </template>
              </el-table-column>
            </el-table>
            
            <div v-if="whitelist.length === 0" class="empty-state-inline">
              <LucideIcon name="Info" size="40" />
              <p>白名单为空</p>
            </div>
          </div>
        </div>
      </el-col>
      
      <!-- Blacklist -->
      <el-col :xs="24" :sm="24" :md="12">
        <div class="vercel-card">
          <div class="card-header">
            <div class="header-left">
              <div class="header-icon blacklist-icon">
                <LucideIcon name="AlertCircle" size="18" />
              </div>
              <div class="header-text">
                <h3>黑名单</h3>
                <span class="header-desc">排除在同步范围外的文件</span>
              </div>
            </div>
            <div class="header-actions">
              <div class="count-badge">{{ blacklist.length }} 条</div>
              <el-button size="small" @click="exportBlacklist" class="btn-secondary">
                <LucideIcon name="Download" size="18" />
                导出
              </el-button>
              <el-button size="small" @click="triggerImportBlacklist" class="btn-secondary">
                <LucideIcon name="UploadCloud" size="18" />
                导入
              </el-button>
              <el-button 
                type="primary" 
                size="small" 
                @click="showBatchDownloadDialog" 
                :disabled="selectedBlacklistIds.length === 0"
                v-if="selectedBlacklistIds.length > 0"
                class="btn-primary"
              >
                <LucideIcon name="Download" size="18" />
                批量下载 ({{ selectedBlacklistIds.length }})
              </el-button>
            </div>
          </div>
          
          <!-- 黑名单搜索 -->
          <div class="filter-search-bar">
            <el-input
              v-model="blacklistSearch.keyword"
              placeholder="搜索文件名、番号..."
              size="small"
              clearable
              @keyup.enter="searchBlacklist"
            >
              <template #append>
                <el-button size="small" @click="searchBlacklist">
                  <LucideIcon name="Search" size="14" />
                </el-button>
              </template>
            </el-input>
            <el-date-picker
              v-model="blacklistSearch.dateRange"
              type="daterange"
              size="small"
              range-separator="至"
              start-placeholder="开始日期"
              end-placeholder="结束日期"
              value-format="YYYY-MM-DD"
              @change="searchBlacklist"
            />
          </div>
          
          <div class="filter-list">
            <el-table 
              :data="blacklist" 
              class="vercel-table" 
              max-height="320"
              @selection-change="handleBlacklistSelection"
            >
              <el-table-column type="selection" width="45" />
              <el-table-column prop="fileName" label="文件名" min-width="150" show-overflow-tooltip>
                <template #default="{ row }">
                  <div class="file-cell">
                    <LucideIcon name="File" size="18" class="file-icon" />
                    <span>{{ row.fileName }}</span>
                  </div>
                </template>
              </el-table-column>
              <el-table-column label="操作" width="120" align="center">
                <template #default="{ row }">
                  <el-button-group>
                    <el-button 
                      size="small" 
                      type="primary" 
                      @click="showSingleDownloadDialog(row)"
                      plain
                    >
                      <LucideIcon name="Download" size="18" />
                    </el-button>
                    <el-button 
                      size="small" 
                      class="btn-danger-light" 
                      @click="removeFromList(row.id)"
                    >
                      <LucideIcon name="X" size="18" />
                    </el-button>
                  </el-button-group>
                </template>
              </el-table-column>
            </el-table>
            
            <div v-if="blacklist.length === 0" class="empty-state-inline">
              <LucideIcon name="Info" size="40" />
              <p>黑名单为空</p>
            </div>
          </div>
        </div>
      </el-col>
    </el-row>

    </template>

    <el-row v-if="isLogPage" :gutter="24" class="log-section">
      <el-col :xs="24" :sm="24" :md="24">
        <div class="vercel-card log-card">
          <div class="card-header">
            <div class="header-left">
              <div class="header-icon log-icon">
                <LucideIcon name="File" size="18" />
              </div>
              <div class="header-text">
                <h3>系统日志</h3>
                <span class="header-desc">实时推送后端日志</span>
              </div>
            </div>
            <div class="header-actions">
              <el-tag size="small" :type="logConnected ? 'success' : 'info'">{{ logConnected ? '已连接' : '未连接' }}</el-tag>
              <el-button size="small" @click="fetchRecentLogs" :loading="logLoading" class="btn-secondary">
                <LucideIcon name="RefreshCw" size="18" />
                刷新
              </el-button>
              <el-button size="small" @click="clearLogs" class="btn-secondary">清空</el-button>
            </div>
          </div>
          <div class="log-toolbar">
            <el-switch v-model="autoScrollLogs" active-text="自动滚动" inactive-text="手动查看" />
            <el-input-number v-model="logLimit" :min="50" :max="1000" :step="50" size="small" controls-position="right" />
          </div>
          <div class="log-list" ref="logListRef">
            <div v-for="(item, index) in logItems" :key="index" class="log-item">
              <span class="log-time">{{ formatLogTime(item.timestamp) }}</span>
              <el-tag size="small" :type="getLogLevelType(item.level)" class="log-level">{{ item.level || 'INFO' }}</el-tag>
              <span class="log-message">{{ item.message }}</span>
            </div>
            <div v-if="logItems.length === 0" class="empty-state-inline">
              <LucideIcon name="Info" size="40" />
              <p>暂无日志</p>
            </div>
          </div>
        </div>
      </el-col>
    </el-row>

    <template v-if="!isLogPage">
    <!-- Authorization Dialog -->
    <el-dialog
      v-model="authDialogVisible"
      :title="(isReauthMode ? '重新授权（' : '添加云账户（') + (authProvider === 'BAIDU_PAN' ? '百度网盘' : '115网盘') + '）'"
      width="480px"
      class="vercel-dialog"
    >
      <div class="auth-dialog-content">
        <el-tabs v-model="activeAuthTab" type="card" class="vercel-tabs">
          <el-tab-pane label="账号配置" name="accountConfig">
            <div v-if="!authCode" class="auth-step-one">
              <el-form label-position="right" label-width="100px" size="default">
                <el-form-item label="Client ID">
                  <el-input v-model="authConfig.clientId" :placeholder="authProvider === 'BAIDU_PAN' ? '百度网盘AppKey' : '115应用AppID'" />
                </el-form-item>
                <el-form-item label="Client Secret">
                  <el-input 
                    v-model="authConfig.clientSecret" 
                    :placeholder="authProvider === 'BAIDU_PAN' ? '百度网盘SecretKey' : '115应用AppSecret'" 
                    type="password" 
                    show-password 
                  />
                </el-form-item>
                <el-form-item label="回调地址">
                  <el-input v-model="authConfig.redirectUri" placeholder="回调URL" />
                </el-form-item>
              </el-form>
              
              <div class="auth-steps-card">
                <div class="auth-steps-header" @click="showAuthSteps = !showAuthSteps">
                  <h4><LucideIcon name="Info" size="16" /> 授权步骤</h4>
                  <LucideIcon :name="showAuthSteps ? 'ChevronDown' : 'ChevronRight'" size="16" />
                </div>
                <ol v-show="showAuthSteps">
                  <li>确认上方配置信息正确（默认使用系统配置）</li>
                  <li>点击下方按钮获取授权链接</li>
                  <li>在浏览器中打开链接并登录{{ authProvider === 'BAIDU_PAN' ? '百度网盘' : '115' }}账号</li>
                  <li>授权成功后，复制回调URL中的code参数</li>
                  <li>将code粘贴到下方输入框</li>
                </ol>
              </div>
              
              <el-button type="primary" @click="getAuthUrl" :loading="loadingAuthUrl" class="btn-primary btn-full">
                <LucideIcon name="Link" size="18" />
                获取授权链接
              </el-button>
              
              <div v-if="authUrl" class="auth-url-section">
                <el-input v-model="authUrl" readonly>
                  <template #append>
                    <el-button type="primary" @click="copyAuthUrl" style="pointer-events: auto;" class="btn-primary">
                      <LucideIcon name="Copy" size="18" />
                      复制
                    </el-button>
                  </template>
                </el-input>
              </div>
            </div>
            
            <div class="auth-step-two">
              <el-form label-position="right" label-width="100px" size="default">
                <el-form-item v-if="isReauthMode" label="账号标识">
                  <el-input
                    :model-value="accountId"
                    readonly
                    disabled
                  />
                </el-form-item>
                <el-form-item label="授权码">
                  <el-input 
                    v-model="authCode" 
                    placeholder="请输入授权码(code参数)" 
                    clearable
                  />
                </el-form-item>
                <el-form-item label="账号名称">
                  <el-input
                    v-model="accountName"
                    placeholder="显示名称（建议填写）"
                  />
                </el-form-item>
              </el-form>
            </div>
          </el-tab-pane>
          
          <el-tab-pane label="风控设置" name="riskControl">
            <div class="auth-step-two">
              <el-form label-position="right" label-width="100px" size="default">
                <el-form-item label="风控策略">
                  <el-select v-model="authRateLimitPolicy.strategy" style="width: 100%;">
                    <el-option v-for="opt in rateLimitStrategyOptions" :key="opt.value" :label="opt.label" :value="opt.value" />
                  </el-select>
                </el-form-item>
                <el-form-item label="启用风控">
                  <el-switch v-model="authRateLimitPolicy.enabled" active-text="开启" inactive-text="关闭" />
                </el-form-item>
                <el-form-item label="等待秒数">
                  <el-input-number v-model="authRateLimitPolicy.waitSeconds" :min="60" :max="7200" style="width: 100%;" />
                </el-form-item>
                <el-form-item label="邮件通知">
                  <el-switch v-model="authRateLimitPolicy.emailNotify" active-text="开启" inactive-text="关闭" />
                </el-form-item>
              </el-form>
            </div>
          </el-tab-pane>
        </el-tabs>
      </div>
      
      <template #footer>
        <div class="dialog-footer">
          <el-button @click="authDialogVisible = false">取消</el-button>
          <el-button 
            type="primary" 
            @click="submitAuth" 
            :loading="submittingAuth" 
            :disabled="!authCode"
            class="btn-primary"
          >
            <LucideIcon name="Check" size="18" />
            确认授权
          </el-button>
        </div>
      </template>
    </el-dialog>

    <el-dialog
      v-model="cloud115EditDialogVisible"
      :title="'编辑' + (cloud115EditForm.provider === 'BAIDU_PAN' ? '百度网盘' : '115') + '账号'"
      width="600px"
      class="vercel-dialog"
    >
      <el-form label-position="top">
        <el-form-item label="账号标识">
          <el-input v-model="cloud115EditForm.accountId" readonly size="large" />
        </el-form-item>
        <el-form-item label="账号名称">
          <el-input v-model="cloud115EditForm.accountName" placeholder="显示名称（可选）" size="large" />
        </el-form-item>
        <el-form-item label="风控策略">
          <el-select v-model="cloud115EditForm.policy.strategy" style="width: 100%;">
            <el-option v-for="opt in rateLimitStrategyOptions" :key="opt.value" :label="opt.label" :value="opt.value" />
          </el-select>
        </el-form-item>
        <el-form-item label="启用风控">
          <el-switch v-model="cloud115EditForm.policy.enabled" active-text="开启" inactive-text="关闭" />
        </el-form-item>
        <el-form-item label="等待秒数">
          <el-input-number v-model="cloud115EditForm.policy.waitSeconds" :min="60" :max="7200" />
        </el-form-item>
        <el-form-item label="邮件通知">
          <el-switch v-model="cloud115EditForm.policy.emailNotify" active-text="开启" inactive-text="关闭" />
        </el-form-item>
      </el-form>
      <template #footer>
        <div class="dialog-footer">
          <el-button @click="cloud115EditDialogVisible = false" size="large">取消</el-button>
          <el-button type="primary" :loading="cloud115EditForm.saving" @click="saveCloud115Edit" size="large" class="btn-primary">
            <LucideIcon name="Check" size="18" />
            保存
          </el-button>
        </div>
      </template>
    </el-dialog>

    <el-dialog
      v-model="objectAccountDialogVisible"
      :title="objectAccountIsEdit ? '编辑存储账号' : '新增存储账号'"
      width="640px"
      class="vercel-dialog"
    >
      <el-form :model="objectAccountForm" label-width="120px">
        <el-form-item label="名称">
          <el-input v-model="objectAccountForm.name" placeholder="如：生产OSS / 坚果云" />
        </el-form-item>
        <el-form-item label="厂商">
          <el-select v-model="objectAccountForm.provider" style="width: 100%">
            <el-option label="阿里云OSS" value="ALIYUN_OSS" />
            <el-option label="腾讯云COS" value="TENCENT_COS" />
            <el-option label="AWS S3" value="AWS_S3" />
            <el-option label="WebDAV" value="WEBDAV" />
          </el-select>
        </el-form-item>
        <!-- WebDAV 专用字段 -->
        <template v-if="objectAccountForm.provider === 'WEBDAV'">
          <el-form-item label="服务器地址">
            <el-input v-model="objectAccountForm.endpoint" placeholder="如：https://dav.jianguoyun.com/dav" />
            <div class="form-tip">支持坚果云、Nextcloud、ownCloud 等标准 WebDAV 服务</div>
          </el-form-item>
          <el-form-item label="用户名">
            <el-input v-model="objectAccountForm.accessKeyId" placeholder="WebDAV 用户名" />
          </el-form-item>
          <el-form-item label="密码">
            <el-input v-model="objectAccountForm.accessKeySecret" show-password placeholder="WebDAV 密码或应用密码" />
          </el-form-item>
          <el-form-item label="基础路径">
            <el-input v-model="objectAccountForm.bucket" placeholder="服务器上的基础路径，如：/backup（留空为根目录）" />
          </el-form-item>
          <el-form-item label="路径前缀">
            <el-input v-model="objectAccountForm.prefix" placeholder="可选，如：sync/" />
          </el-form-item>
        </template>
        <!-- 对象存储字段 -->
        <template v-else>
          <el-form-item label="Endpoint" v-if="objectAccountForm.provider === 'ALIYUN_OSS' || objectAccountForm.provider === 'AWS_S3'">
            <el-input v-model="objectAccountForm.endpoint" :placeholder="objectAccountForm.provider === 'AWS_S3' ? '如：https://s3.amazonaws.com 或自定义' : '如：https://oss-cn-shenzhen.aliyuncs.com'" />
          </el-form-item>
          <el-form-item label="Region" v-if="objectAccountForm.provider === 'TENCENT_COS' || objectAccountForm.provider === 'AWS_S3'">
            <el-input v-model="objectAccountForm.region" :placeholder="objectAccountForm.provider === 'AWS_S3' ? '如：us-east-1' : '如：ap-guangzhou'" />
          </el-form-item>
          <el-form-item label="Bucket">
            <el-input v-model="objectAccountForm.bucket" placeholder="Bucket 名称" />
          </el-form-item>
          <el-form-item label="Prefix">
            <el-input v-model="objectAccountForm.prefix" placeholder="可为空，如：projectA/" />
          </el-form-item>
          <el-form-item label="AccessKeyId">
            <el-input v-model="objectAccountForm.accessKeyId" />
          </el-form-item>
          <el-form-item label="Secret(明文)">
            <el-input v-model="objectAccountForm.accessKeySecret" show-password placeholder="编辑时留空表示不变" />
          </el-form-item>
          <el-form-item label="Secret(环境变量)">
            <el-input v-model="objectAccountForm.accessKeySecretEnv" placeholder="如：COS_SECRET_KEY / OSS_ACCESS_KEY_SECRET" />
          </el-form-item>
          <el-form-item label="SessionToken(明文)">
            <el-input v-model="objectAccountForm.sessionToken" show-password placeholder="可选，编辑时留空表示不变" />
          </el-form-item>
          <el-form-item label="SessionToken(环境变量)">
            <el-input v-model="objectAccountForm.sessionTokenEnv" />
          </el-form-item>
        </template>
        <el-form-item label="启用">
          <el-switch v-model="objectAccountForm.enabled" />
        </el-form-item>
      </el-form>
      <template #footer>
        <div class="dialog-footer">
          <el-button @click="objectAccountDialogVisible = false" size="large">取消</el-button>
          <el-button type="primary" @click="submitObjectAccount" :loading="objectAccountSaving" size="large" class="btn-primary">
            <LucideIcon name="Check" size="18" />
            保存
          </el-button>
        </div>
      </template>
    </el-dialog>

    <el-dialog
      v-model="embyAccountDialogVisible"
      :title="embyAccountIsEdit ? '编辑Emby账号' : '新增Emby账号'"
      width="640px"
      class="vercel-dialog"
    >
      <el-form :model="embyAccountForm" label-width="120px">
        <el-form-item label="名称">
          <el-input v-model="embyAccountForm.name" placeholder="如：家庭Emby" />
        </el-form-item>
        <el-form-item label="地址">
          <el-input v-model="embyAccountForm.serverUrl" placeholder="如：http://127.0.0.1:8096 或 https://example.com/emby" />
        </el-form-item>
        <el-form-item label="ApiKey(明文)">
          <el-input v-model="embyAccountForm.apiKey" show-password placeholder="编辑时留空表示不变" />
        </el-form-item>
        <el-form-item label="ApiKey(环境变量)">
          <el-input v-model="embyAccountForm.apiKeyEnv" placeholder="如：EMBY_API_KEY" />
        </el-form-item>
        <el-form-item label="启用">
          <el-switch v-model="embyAccountForm.enabled" />
        </el-form-item>
      </el-form>
      <template #footer>
        <div class="dialog-footer">
          <el-button @click="embyAccountDialogVisible = false" size="large">取消</el-button>
          <el-button type="primary" @click="submitEmbyAccount" :loading="embyAccountSaving" size="large" class="btn-primary">
            <LucideIcon name="Check" size="18" />
            保存
          </el-button>
        </div>
      </template>
    </el-dialog>

    <el-dialog
      v-model="qbDialogVisible"
      :title="qbIsEdit ? '编辑qBittorrent账号' : '新增qBittorrent账号'"
      width="500px"
      class="vercel-dialog"
    >
      <el-form :model="qbForm" label-width="100px">
        <el-form-item label="名称">
          <el-input v-model="qbForm.name" placeholder="如：本地QB" />
        </el-form-item>
        <el-form-item label="服务器地址">
          <el-input v-model="qbForm.serverUrl" placeholder="如：http://localhost:8080" />
        </el-form-item>
        <el-form-item label="用户名">
          <el-input v-model="qbForm.username" placeholder="如：admin" />
        </el-form-item>
        <el-form-item label="密码">
          <el-input v-model="qbForm.password" type="password" show-password placeholder="编辑时留空表示不变" />
        </el-form-item>
        <el-form-item label="启用">
          <el-switch v-model="qbForm.enabled" />
        </el-form-item>
        <el-form-item label="自动处理排除">
          <el-switch v-model="qbForm.autoProcessExcluded" active-text="开启" inactive-text="关闭" />
        </el-form-item>
        <el-form-item label="处理周期(分)" v-if="qbForm.autoProcessExcluded">
          <el-input-number v-model="qbForm.processExcludedIntervalMinutes" :min="1" :max="10080" />
        </el-form-item>
      </el-form>
      <template #footer>
        <div class="dialog-footer">
          <el-button @click="qbDialogVisible = false" size="large">取消</el-button>
          <el-button type="primary" @click="saveQbAccount" :loading="qbSaving" size="large" class="btn-primary">
            <LucideIcon name="Check" size="18" />
            保存
          </el-button>
        </div>
      </template>
    </el-dialog>
    
    <!-- Download Dialog -->
    <el-dialog 
      v-model="downloadDialogVisible" 
      :title="downloadDialogTitle" 
      width="500px"
      class="vercel-dialog"
    >
      <el-form label-position="top">
        <el-form-item label="下载路径">
          <el-input 
            v-model="downloadPath" 
            placeholder="输入本地目录路径，如: C:/Downloads" 
            size="large"
          >
            <template #prefix>
              <LucideIcon name="FolderOpen" size="18" />
            </template>
          </el-input>
        </el-form-item>
        <el-form-item v-if="downloadItems.length > 1" label="文件列表">
          <div class="download-files-list">
            <div v-for="item in downloadItems" :key="item.id" class="download-file-item">
              <LucideIcon name="File" size="18" />
              <span>{{ item.fileName }}</span>
            </div>
          </div>
        </el-form-item>
      </el-form>
      
      <template #footer>
        <div class="dialog-footer">
          <el-button @click="downloadDialogVisible = false" size="large">取消</el-button>
          <el-button type="primary" @click="executeDownload" :loading="downloading" size="large" class="btn-primary">
            <LucideIcon name="Download" size="18" />
            开始下载
          </el-button>
        </div>
      </template>
    </el-dialog>

    <!-- WebDAV Password Dialog -->
    <el-dialog
      v-model="webdavPasswordDialogVisible"
      title="修改 WebDAV 账户密码"
      width="500px"
      class="vercel-dialog"
    >
      <el-form label-position="top">
        <el-form-item label="当前用户名">
          <el-input 
            v-model="webdavPasswordForm.currentUsername" 
            placeholder="请输入当前用户名"
            size="large"
          />
        </el-form-item>
        <el-form-item label="新用户名">
          <el-input 
            v-model="webdavPasswordForm.newUsername" 
            placeholder="请输入新用户名"
            size="large"
          />
        </el-form-item>
        <el-form-item label="新密码">
          <el-input 
            v-model="webdavPasswordForm.newPassword" 
            type="password"
            show-password
            placeholder="请输入新密码"
            size="large"
          />
        </el-form-item>
        <el-form-item label="确认新密码">
          <el-input 
            v-model="webdavPasswordForm.confirmPassword" 
            type="password"
            show-password
            placeholder="请再次输入新密码"
            size="large"
          />
        </el-form-item>
      </el-form>
      
      <template #footer>
        <div class="dialog-footer">
          <el-button @click="webdavPasswordDialogVisible = false" size="large">取消</el-button>
          <el-button 
            type="primary" 
            @click="changeWebdavPassword" 
            :loading="webdavSaving" 
            size="large" 
            class="btn-primary"
          >
            <LucideIcon name="Check" size="18" />
            确认修改
          </el-button>
        </div>
      </template>
    </el-dialog>
    </template>
  </div>
</template>

<script setup>
import { ref, onUnmounted, nextTick, computed, watch, reactive } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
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
      ElMessage.success(res.message || '保存成功')
      await fetchRateLimitPolicies()
    } else {
      ElMessage.error(res.message || '保存失败')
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
    ElMessage.success('Windows 客户端配置已保存')
  } catch (e) {
    ElMessage.error(e?.message || '保存 Windows 客户端配置失败')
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
      ElMessage.success(res.message || '保存成功')
      objectAccountDialogVisible.value = false
      await fetchData()
    }
  } finally {
    objectAccountSaving.value = false
  }
}

const deleteObjectAccount = async (row) => {
  await ElMessageBox.confirm(`确认删除对象存储账号「${row.name}」？`, '提示', { type: 'warning' })
  const res = await cloudAccountsApi.delete(row.id)
  if (res.success) {
    ElMessage.success('删除成功')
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
      ElMessage.error(res.message || '获取用户信息失败')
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
      ElMessage.error(res.message || '获取容量信息失败')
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
      ElMessage.success(res.message || '保存成功')
      const data = res.data || {}
      emailConfig.value = { ...emailConfig.value, ...data, smtpPassword: '' }
    } else {
      ElMessage.error(res.message || '保存失败')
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
      ElMessage.success(res.message || '发送成功')
    } else {
      ElMessage.error(res.message || '发送失败')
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
      ElMessage.success(res.message || '保存成功')
      if (res.data) {
        esConfig.value = { ...esConfig.value, ...res.data, password: '', apiKey: '' }
      }
      await fetchEsConfig()
    } else {
      ElMessage.error(res.message || '保存失败')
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
      ElMessage.success('连接成功')
    } else {
      ElMessage.error(res.message || '连接失败')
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
      ElMessage.success('配置已重载')
      await fetchEsConfig()
    } else {
      ElMessage.error(res.message || '重载失败')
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
      ElMessage.success('保存成功')
      robotDialogVisible.value = false
      await fetchRobotConfigs()
    } else {
      ElMessage.error(res.message || '保存失败')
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
      ElMessage.success('测试消息发送成功')
    } else {
      ElMessage.error(res.message || '发送失败')
    }
  } finally {
    robot.testing = false
  }
}

const removeRobot = async (robot) => {
  try {
    await ElMessageBox.confirm('确定要删除这个机器人配置吗？', '确认删除', { type: 'warning' })
    const res = await deleteRobotConfig(robot.id)
    if (res.success) {
      ElMessage.success('删除成功')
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
      ElMessage.success('保存成功')
      alertDialogVisible.value = false
      await fetchAlertConfigs()
    } else {
      ElMessage.error(res.message || '保存失败')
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
      ElMessage.success('测试成功')
    } else {
      ElMessage.error(res.message || '测试失败')
    }
  } finally {
    row.testing = false
  }
}

const toggleAlertConfig = async (row) => {
  try {
    const res = await alertConfigApi.toggleAlertConfig(row.type, row.id, row.enabled)
    if (res.success) {
      ElMessage.success(row.enabled ? '已启用' : '已禁用')
    } else {
      row.enabled = !row.enabled
      ElMessage.error(res.message || '操作失败')
    }
  } catch (e) {
    row.enabled = !row.enabled
    ElMessage.error('操作失败')
  }
}

const removeAlertConfig = async (row) => {
  try {
    await ElMessageBox.confirm('确定要删除这个告警配置吗？', '确认删除', { type: 'warning' })
    const res = await alertConfigApi.deleteAlertConfig(row.type, row.id)
    if (res.success) {
      ElMessage.success('删除成功')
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
      ElMessage.success('保存成功')
      qbDialogVisible.value = false
      await fetchQbAccounts()
    } else {
      ElMessage.error(res.message || '保存失败')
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
      ElMessage.success('连接成功')
    } else {
      ElMessage.error(res.success ? '连接失败，请检查地址和账号密码' : (res.message || '连接失败'))
    }
  } finally {
    row.testing = false
  }
}

const deleteQbAccount = async (row) => {
  try {
    await ElMessageBox.confirm(`确认删除qBittorrent账号「${row.name}」？`, '提示', { type: 'warning' })
    const res = await deleteQBAccount(row.id)
    if (res.success) {
      ElMessage.success('删除成功')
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
      ElMessage.success(res.message || '已解除账号异常状态')
      await fetchCloud115IssueStatus()
    } else {
      ElMessage.error(res.message || '解除失败')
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
      ElMessage.success(res.message || '保存成功')
      embyAccountDialogVisible.value = false
      await fetchData()
    }
  } finally {
    embyAccountSaving.value = false
  }
}

const deleteEmbyAccount = async (row) => {
  await ElMessageBox.confirm(`确认删除Emby账号「${row.name}」？`, '提示', { type: 'warning' })
  const res = await embyAccountsApi.delete(row.id)
  if (res.success) {
    ElMessage.success('删除成功')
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
      ElMessage.success('WebDAV配置已保存')
      await fetchWebdavConfig()
    } else {
      ElMessage.error(res.message || '保存失败')
    }
  } catch (error) {
    console.error('保存WebDAV配置失败', error)
    ElMessage.error('保存失败')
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
    ElMessage.error('当前用户名不能为空')
    return
  }
  if (!newUsername) {
    ElMessage.error('新用户名不能为空')
    return
  }
  if (!newPassword) {
    ElMessage.error('新密码不能为空')
    return
  }
  if (newPassword !== confirmPassword) {
    ElMessage.error('两次输入的密码不一致')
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
      ElMessage.success('账户密码已修改')
      webdavPasswordDialogVisible.value = false
      await fetchWebdavConfig()
    } else {
      ElMessage.error(res.message || '修改失败')
    }
  } catch (error) {
    console.error('修改WebDAV密码失败', error)
    ElMessage.error('修改失败')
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
  try {
    loadingAuthUrl.value = true
    if (authProvider.value === 'BAIDU_PAN') {
      const normalized = normalizeBaiduRedirectUri(authConfig.value.redirectUri)
      if (normalized && normalized !== String(authConfig.value.redirectUri || '').trim()) {
        authConfig.value.redirectUri = normalized
        ElMessage.warning('已自动规范化 redirectUri（补全 https 与回调路径）')
      }
    }
    const res = await authApi.getAuthUrl('filesync', authConfig.value.clientId, authConfig.value.redirectUri, authProvider.value)
    if (res.success) {
      authUrl.value = res.data.authUrl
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
      ElMessage.success('已复制到剪贴板')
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
          ElMessage.success('已复制到剪贴板')
        } else {
          ElMessage.error('复制失败，请手动复制')
        }
      } catch (err) {
        ElMessage.error('复制失败，请手动复制')
      }
      document.body.removeChild(textArea)
    }
  } catch (error) {
    console.error('复制失败:', error)
    ElMessage.error('复制失败，请手动复制')
  }
}

const submitAuth = async () => {
  try {
    submittingAuth.value = true
    if (authProvider.value === 'BAIDU_PAN') {
      const normalized = normalizeBaiduRedirectUri(authConfig.value.redirectUri)
      if (normalized && normalized !== String(authConfig.value.redirectUri || '').trim()) {
        authConfig.value.redirectUri = normalized
        ElMessage.warning('已自动规范化 redirectUri（补全 https 与回调路径）')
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
      ElMessage.success('授权成功')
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
    }
  } catch (error) {
    console.error('授权失败', error)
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
        ElMessage.success(result.message || '账号重新激活成功')
      } else {
        ElMessage.warning('令牌已失效，请通过授权链接重新获取授权码')
        showReauthDialog(account, provider)
        return
      }
    } else {
      await authApi.setActiveAccount(account.accountId, provider)
      ElMessage.success('已激活')
    }
    await fetchData()
    notifyAuthStatusUpdated()
  } catch (error) {
    console.error('激活失败', error)
    ElMessage.error('激活失败，请重试')
  }
}

const showReauthDialog = async (account, provider) => {
  activeAuthTab.value = 'accountConfig'
  showAuthSteps.value = false
  isReauthMode.value = true
  authUrl.value = ''
  authCode.value = ''
  authProvider.value = provider || 'CLOUD115'
  accountId.value = account.accountId || ''
  accountName.value = account.accountName || account.accountId || ''
  authRateLimitPolicy.value = {
    enabled: true,
    strategy: 'QUEUE',
    waitSeconds: 1800,
    emailNotify: true
  }
  authDialogVisible.value = true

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
      ElMessage.error(res.message || '保存失败')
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
      ElMessage.success(policyRes.message || '保存成功')
      cloud115EditDialogVisible.value = false
      await fetchData()
      notifyAuthStatusUpdated()
    } else {
      ElMessage.error(policyRes.message || '保存失败')
    }
  } catch (error) {
    console.error('保存失败', error)
  } finally {
    form.saving = false
  }
}

const deleteAccount = async (account) => {
  try {
    await ElMessageBox.confirm('确定要删除该账号吗？', '确认删除', { type: 'warning' })
    const provider = account?.provider || (accountTab.value === 'baiduPan' ? 'BAIDU_PAN' : 'CLOUD115')
    await authApi.deleteAccount(account.accountId, provider)
    ElMessage.success('已删除')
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
      ElMessage.error(res?.message || '刷新缓存失败')
      return
    }
    ElMessage.success(res?.message || '已触发缓存刷新')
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
    ElMessage.error('刷新请求失败')
  }
}

const clearTreeCache = async () => {
  try {
    await ElMessageBox.confirm('确定要清空目录树缓存吗？清空后需要重新浏览目录以重新建立缓存。', '确认清空', { type: 'warning' })
    const res = await cacheApi.clearDirectoryTree()
    if (!res?.success) {
      ElMessage.error(res?.message || '清空缓存失败')
      return
    }
    ElMessage.success(res?.message || '已清空目录树缓存')
    await fetchData()
  } catch (error) {
    if (error !== 'cancel') {
      console.error('清空目录树缓存失败', error)
      ElMessage.error('清空缓存失败')
    }
  }
}

const removeFromList = async (id) => {
  try {
    await syncApi.removeFromFilterList(id)
    ElMessage.success('已移除')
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
    ElMessage.error('导出失败')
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
      ElMessage.error('文件格式无效')
      return
    }
    const res = await syncApi.importWhitelist(items)
    if (!res?.success) {
      ElMessage.error(res?.message || '导入失败')
      return
    }
    ElMessage.success(res?.message || '导入成功')
    fetchData()
  } catch (error) {
    console.error('导入白名单失败', error)
    ElMessage.error('导入失败')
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
    ElMessage.error('导出失败')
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
      ElMessage.error('文件格式无效')
      return
    }
    const res = await syncApi.importBlacklist(items)
    if (!res?.success) {
      ElMessage.error(res?.message || '导入失败')
      return
    }
    ElMessage.success(res?.message || '导入成功')
    fetchData()
  } catch (error) {
    console.error('导入黑名单失败', error)
    ElMessage.error('导入失败')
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
    ElMessage.warning('请输入下载目录')
    return
  }
  
  try {
    downloading.value = true
    const targetPath = stripWindowsVerbatimPrefix(downloadPath.value)
    
    if (downloadItems.value.length === 1) {
      const res = await syncApi.downloadBlacklistFile(downloadItems.value[0], targetPath)
      if (res.success) {
        ElMessage.success('下载成功')
        downloadDialogVisible.value = false
        fetchData()
      }
    } else {
      const payload = desktopClient ? downloadItems.value : downloadItems.value.map(item => item.id)
      const res = await syncApi.batchDownloadBlacklistFiles(payload, targetPath)
      if (res.success) {
        ElMessage.success(`成功下载 ${res.data} 个文件`)
        downloadDialogVisible.value = false
        fetchData()
      }
    }
  } catch (error) {
    console.error('下载失败', error)
    ElMessage.error('下载失败')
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
    ElMessage.success('风控状态已清除')
    fetchRateLimitStatus()
  } catch (error) {
    console.error('清除风控失败', error)
  }
}

const clearPendingQueue = async () => {
  try {
    const res = await syncApi.clearPendingQueue(getRateLimitParams())
    if (res.success) {
      ElMessage.success(res.message)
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
      ElMessage.success('并发配置已更新')
      await fetchConcurrencyStatus()
    } else {
      ElMessage.error(res.message || '更新失败')
    }
  } catch (error) {
    console.error('更新并发配置失败', error)
    ElMessage.error('更新失败')
  } finally {
    updatingConcurrency.value = false
  }
}

onUnmounted(() => {
  stopSettingsView()
  stopLogView()
})
</script>

<style lang="scss" scoped>
// Vercel Design System Variables
.page-container {
  max-width: 1400px;
  margin: 0 auto;
  padding: 24px;
  background-color: var(--gray-50, #fafafa);
  min-height: 100vh;
}

.page-header {
  margin-bottom: 32px;
  
  .header-title {
    .display-hero {
      font-size: 2.5rem;
      font-weight: 700;
      color: var(--gray-900, #171717);
      margin: 0 0 8px 0;
      letter-spacing: -0.02em;
      line-height: 1.2;
    }
    
    .header-subtitle {
      font-size: 1rem;
      color: var(--gray-600, #666);
      margin: 0;
    }
  }
}

.text-secondary {
  color: var(--gray-600, #666);
}

// Vercel Card Style
.vercel-card {
  background: var(--pure-white, #ffffff);
  border-radius: 12px;
  box-shadow: var(--shadow-card, 0 1px 2px rgba(0,0,0,0.04), 0 4px 8px rgba(0,0,0,0.04));
  border: 1px solid var(--gray-100, #ebebeb);
  height: 100%;
  display: flex;
  flex-direction: column;
  overflow: hidden;
  min-height: 480px;
  transition: box-shadow 0.2s ease;
  
  &:hover {
    box-shadow: var(--shadow-card-hover, 0 4px 12px rgba(0,0,0,0.08), 0 8px 24px rgba(0,0,0,0.04));
  }
}

// Card Header
.card-header {
  padding: 20px 24px;
  border-bottom: 1px solid var(--gray-100, #ebebeb);
  display: flex;
  justify-content: space-between;
  align-items: center;
  background: var(--pure-white, #ffffff);
  flex-shrink: 0;
  
  .header-left {
    display: flex;
    align-items: center;
    gap: 16px;
    flex: 1;
    
    .header-icon {
      width: 44px;
      height: 44px;
      border-radius: 10px;
      display: flex;
      align-items: center;
      justify-content: center;
      color: white;
      flex-shrink: 0;
      
      &.account-icon {
        background: linear-gradient(135deg, #000000, #333333);
      }
      
      &.cache-icon {
        background: linear-gradient(135deg, #0070f3, #3291ff);
      }
      
      &.whitelist-icon {
        background: linear-gradient(135deg, #0070f3, #76e3ea);
      }
      
      &.blacklist-icon {
        background: linear-gradient(135deg, #ff4d4d, #ff6b6b);
      }
      
      &.alert-icon {
        background: linear-gradient(135deg, #f5a623, #ffc940);
      }
      
      &.log-icon {
        background: linear-gradient(135deg, #7928ca, #ff0080);
      }
      
      &.webdav-icon {
        background: linear-gradient(135deg, #00c9a7, #00d9a3);
      }
    }
    
    .header-text {
      h3 {
        font-size: 1rem;
        font-weight: 600;
        color: var(--gray-900, #171717);
        margin: 0 0 4px 0;
      }
      
      .header-desc {
        font-size: 0.875rem;
        color: var(--gray-600, #666);
      }
    }
  }
  
  .header-actions {
    display: flex;
    align-items: center;
    gap: 12px;
  }
  
  .count-badge {
    background: var(--gray-100, #ebebeb);
    color: var(--gray-900, #171717);
    padding: 4px 12px;
    border-radius: 9999px;
    font-weight: 500;
    font-size: 0.875rem;
  }
}

// Vercel Tabs Style
.vercel-tabs {
  :deep(.el-tabs__nav-wrap::after) {
    height: 1px;
    background-color: var(--gray-100, #ebebeb);
  }
  
  :deep(.el-tabs__nav) {
    padding-left: var(--space-4);
  }

  :deep(.el-tabs__item) {
    font-size: 0.875rem;
    color: var(--gray-600, #666);
    height: 44px;
    line-height: 44px;
    padding: 0 16px;
    font-weight: 500;
    
    &.is-active {
      color: var(--gray-900, #171717);
      font-weight: 600;
    }
    
    &:hover {
      color: var(--gray-900, #171717);
    }
  }
  
  :deep(.el-tabs__active-bar) {
    background-color: var(--gray-900, #171717);
    height: 2px;
    border-radius: 1px;
  }
  
  :deep(.el-tabs__content) {
    padding: 0;
  }
}

// Auth Warning
.auth-warning {
  margin: 20px 24px;
  padding: 16px 20px;
  background: rgba(255, 77, 77, 0.06);
  border: 1px solid rgba(255, 77, 77, 0.2);
  border-radius: 8px;
  display: flex;
  align-items: center;
  gap: 16px;
  
  .warning-icon {
    width: 40px;
    height: 40px;
    background: #ff4d4d;
    border-radius: 8px;
    display: flex;
    align-items: center;
    justify-content: center;
    color: white;
    flex-shrink: 0;
  }
  
  .warning-content {
    h4 {
      font-size: 0.9375rem;
      margin: 0 0 4px 0;
      color: #e00;
      font-weight: 600;
    }
    
    p {
      margin: 0;
      font-size: 0.875rem;
      color: var(--gray-600, #666);
    }
  }
}

// Action Bar
.action-bar {
  padding: 20px 24px 0;
  display: flex;
  gap: 12px;
  flex-wrap: wrap;
  align-items: center;
  
  .info-items {
    display: flex;
    gap: 20px;
    align-items: center;
    
    .info-text {
      color: var(--gray-600, #666);
      font-size: 0.875rem;
    }
  }
}

// Lists
.accounts-list,
.filter-list {
  flex: 1;
  overflow-y: auto;
  padding: 16px 24px;
}

// 黑白名单搜索栏
.filter-search-bar {
  display: flex;
  gap: 12px;
  padding: 12px 24px;
  border-bottom: 1px solid var(--gray-100);
  
  .el-input {
    flex: 1;
  }
  
  .el-date-picker {
    width: 220px;
  }
  
  @media (max-width: 768px) {
    flex-direction: column;
    padding: 12px 16px;
    
    .el-date-picker {
      width: 100%;
    }
  }
}

// Account Item
.account-item {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 12px 16px;
  background: var(--gray-50, #fafafa);
  border-radius: 8px;
  margin-bottom: 12px;
  border: 1px solid transparent;
  transition: all 0.2s ease;
  box-shadow: var(--shadow-border, 0px 0px 0px 1px rgba(0, 0, 0, 0.04));
  
  &:hover {
    background: var(--pure-white, #ffffff);
    box-shadow: var(--shadow-card, 0 1px 2px rgba(0,0,0,0.04), 0 4px 8px rgba(0,0,0,0.04));
    border-color: var(--gray-100, #ebebeb);
  }
  
  &.active {
    border-color: #0070f3;
    background: rgba(0, 112, 243, 0.04);
  }
  
  &.expired {
    border-color: #ff4d4d;
    background: rgba(255, 77, 77, 0.04);
    
    .account-name {
      color: #e00;
    }
  }
  
  .account-avatar {
    width: 40px;
    height: 40px;
    background: linear-gradient(135deg, #000000, #333333);
    border-radius: 8px;
    display: flex;
    align-items: center;
    justify-content: center;
    color: white;
    flex-shrink: 0;
  }
  
  .account-info {
    flex: 1;
    min-width: 0;
    
    .account-name {
      font-weight: 600;
      font-size: 0.9375rem;
      color: var(--gray-900, #171717);
      margin-bottom: 4px;
    }
    
    .account-meta {
      display: flex;
      gap: 16px;
      flex-wrap: wrap;
      
      .meta-item {
        font-size: 0.75rem;
        color: var(--gray-600, #666);
        display: flex;
        align-items: center;
        gap: 4px;
      }
    }
  }
  
  .account-status {
    flex-shrink: 0;
  }
  
  .account-actions {
    display: flex;
    gap: 8px;
    opacity: 0;
    transition: opacity 0.2s ease;
  }
  
  &:hover .account-actions {
    opacity: 1;
  }
}

// Status Items
.status-item {
  background: var(--gray-50, #fafafa);
  padding: 16px;
  border-radius: 8px;
  margin-bottom: 12px;
  height: 100%;
  display: flex;
  flex-direction: column;
  justify-content: center;
  transition: all 0.2s ease;
  border: 1px solid var(--gray-100, #ebebeb);
  
  &:hover {
    background: var(--pure-white, #ffffff);
    box-shadow: var(--shadow-border, 0px 0px 0px 1px rgba(0, 0, 0, 0.04));
  }
  
  .status-label {
    font-size: 0.8125rem;
    color: var(--gray-600, #666);
    margin-bottom: 6px;
    font-weight: 500;
  }
  
  .status-value {
    font-size: 1.25rem;
    font-weight: 700;
    color: var(--gray-900, #171717);
    display: flex;
    align-items: center;
    
    &.status-tags {
      gap: 8px;
      
      .el-tag {
        display: inline-flex;
        align-items: center;
        height: 24px;
      }
      
      .tag-content {
        display: flex;
        align-items: center;
        gap: 4px;
      }
    }
    
    &.primary-text {
      color: #0070f3;
    }
    
    &.time-text {
      font-size: 1rem;
      font-weight: 500;
    }
  }
}

// Cache Info Tip
.cache-info-tip {
  margin-top: auto;
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 12px 16px;
  background: var(--gray-50, #fafafa);
  border-radius: 8px;
  color: var(--gray-600, #666);
  font-size: 0.875rem;
  border: 1px solid var(--gray-100, #ebebeb);
}

// Empty State
.empty-state-inline {
  text-align: center;
  padding: 48px 24px;
  color: var(--gray-500, #888);
  
  .el-icon, svg {
    opacity: 0.5;
    margin-bottom: 12px;
  }
  
  p {
    margin: 0;
    font-size: 0.9375rem;
  }
}

// Vercel Table
.vercel-table {
  :deep(.el-table__header) {
    th {
      background-color: var(--gray-50, #fafafa);
      color: var(--gray-900, #171717);
      font-weight: 600;
      font-size: 0.8125rem;
      border-bottom: 1px solid var(--gray-100, #ebebeb);
    }
  }
  
  :deep(.el-table__row) {
    td {
      border-bottom: 1px solid var(--gray-100, #ebebeb);
    }
    
    &:hover td {
      background-color: var(--gray-50, #fafafa);
    }
  }
  
  .file-cell {
    display: flex;
    align-items: center;
    gap: 8px;
    
    .file-icon {
      color: #0070f3;
    }
  }
}

// Button Styles
.btn-primary {
  background-color: var(--gray-900, #171717);
  border-color: var(--gray-900, #171717);
  
  &:hover {
    background-color: #333;
    border-color: #333;
  }
}

.btn-secondary {
  background-color: var(--pure-white, #ffffff);
  border-color: var(--gray-200, #e5e5e5);
  color: var(--gray-900, #171717);
  
  &:hover {
    background-color: var(--gray-50, #fafafa);
    border-color: var(--gray-300, #d4d4d4);
  }
}

.btn-danger {
  background-color: #ff4d4d;
  border-color: #ff4d4d;
  
  &:hover {
    background-color: #e60000;
    border-color: #e60000;
  }
}

.btn-full {
  width: 100%;
}

// Cache Status Container
.cache-status-container {
  flex: 1;
  padding: 20px 24px;
  display: flex;
  flex-direction: column;
  
  .el-col {
    margin-bottom: 16px;
  }
}

// Main Section
.main-section,
.filter-section,
.log-section {
  margin-bottom: 24px;
}

// Alert Section
.alert-section {
  margin-bottom: 24px;
}

// Alert Config Panel
.alert-config-panel {
  padding: 20px;
}

// WebDAV Config Panel
.webdav-config-panel {
  padding: 20px;
  
  &.compact {
    padding: 10px 14px;
  }
  
  .config-item {
    background: var(--gray-50, #fafafa);
    padding: 16px;
    border-radius: 8px;
    border: 1px solid var(--gray-100, #ebebeb);
    
    &.compact {
      padding: 6px 10px;
      border-radius: 6px;
    }
    
    .config-label {
      font-size: 0.8125rem;
      color: var(--gray-600, #666);
      margin-bottom: 8px;
      font-weight: 500;
      
      &.compact {
        font-size: 0.7rem;
        margin-bottom: 4px;
      }
    }
    
    .config-value {
      display: flex;
      align-items: center;
      gap: 12px;
      
      &.compact {
        gap: 6px;
      }
      
      .status-text {
        font-size: 0.875rem;
        color: var(--gray-900, #171717);
        font-weight: 500;
        
        &.compact {
          font-size: 0.7rem;
        }
      }
      
      .username-code {
        background: var(--gray-100, #ebebeb);
        padding: 4px 12px;
        border-radius: 6px;
        font-family: 'Geist Mono', monospace;
        font-size: 0.875rem;
        color: var(--gray-900, #171717);
        
        &.compact {
          padding: 2px 6px;
          font-size: 0.7rem;
          font-size: 0.75rem;
          border-radius: 4px;
        }
      }
      
      .password-code {
        background: var(--gray-100, #ebebeb);
        padding: 4px 12px;
        border-radius: 6px;
        font-family: 'Geist Mono', monospace;
        font-size: 0.875rem;
        color: var(--gray-900, #171717);
        
        &.compact {
          padding: 2px 6px;
          font-size: 0.7rem;
          border-radius: 4px;
        }
      }
    }
  }
  
  .webdav-info-tip {
    display: flex;
    align-items: center;
    gap: 8px;
    padding: 12px 16px;
    background: var(--gray-50, #fafafa);
    border-radius: 8px;
    color: var(--gray-600, #666);
    font-size: 0.875rem;
    border: 1px solid var(--gray-100, #ebebeb);
    
    &.compact {
      padding: 6px 10px;
      font-size: 0.7rem;
      border-radius: 6px;
      margin-top: 0;
    }
  }
}

// WebDAV Section
.webdav-section {
  margin-bottom: 24px;
}

// Log Card
.log-card {
  .log-toolbar {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 16px;
    margin-bottom: 12px;
    padding: 0 12px;
    
    :deep(.el-switch__label) {
      color: var(--gray-600, #666);
      font-size: 12px;
      margin-right: 8px;
    }
    
    :deep(.el-switch__label.is-active) {
      color: #0070f3;
      font-weight: 600;
    }
  }
  
  .log-list {
    max-height: 360px;
    overflow: auto;
    background: var(--gray-50, #fafafa);
    border-radius: 8px;
    padding: 12px;
    border: 1px solid var(--gray-100, #ebebeb);
  }
  
  .log-item {
    display: flex;
    align-items: center;
    gap: 10px;
    padding: 6px 0;
    font-size: 12px;
    color: var(--gray-900, #171717);
    border-bottom: 1px dashed var(--gray-200, #e5e5e5);
    
    &:last-child {
      border-bottom: none;
    }
  }
  
  .log-time {
    color: var(--gray-600, #666);
    white-space: nowrap;
    min-width: 140px;
  }
  
  .log-level {
    min-width: 60px;
    text-align: center;
  }
  
  .log-message {
    flex: 1;
    white-space: pre-wrap;
    word-break: break-all;
  }
}

// Vercel Dialog
.vercel-dialog {
  :deep(.el-dialog__header) {
    border-bottom: 1px solid var(--gray-100, #ebebeb);
    padding: 20px 24px;
    margin: 0;
    
    .el-dialog__title {
      font-weight: 600;
      color: var(--gray-900, #171717);
    }
  }
  
  :deep(.el-dialog__body) {
    padding: 24px;
  }
  
  :deep(.el-dialog__footer) {
    border-top: 1px solid var(--gray-100, #ebebeb);
    padding: 16px 24px;
  }
}

// Dialog Content
.auth-dialog-content {
  .auth-step-one {
    margin-bottom: 20px;
  }
  
  .auth-steps-card {
    background: var(--gray-50, #fafafa);
    border-radius: 8px;
    padding: 16px;
    margin: 16px 0;
    border: 1px solid var(--gray-100, #ebebeb);
    
    .auth-steps-header {
      display: flex;
      align-items: center;
      justify-content: space-between;
      cursor: pointer;
      padding: 8px 0;
      
      h4 {
        margin: 0;
        font-size: 14px;
        color: var(--gray-900, #171717);
        font-weight: 600;
        display: flex;
        align-items: center;
        gap: 8px;
      }
    }
    
    ol {
      margin: 8px 0 0 0;
      padding-left: 20px;
      
      li {
        margin-bottom: 8px;
        font-size: 13px;
        color: var(--gray-600, #666);
        line-height: 1.5;
      }
    }
  }
  
  .auth-url-section {
    margin-top: 12px;
  }
}

.dialog-footer {
  display: flex;
  justify-content: flex-end;
  gap: 12px;
}

// Download Files List
.download-files-list {
  max-height: 200px;
  overflow-y: auto;
  background: var(--gray-50, #fafafa);
  border-radius: 8px;
  padding: 8px;
  border: 1px solid var(--gray-100, #ebebeb);
  
  .download-file-item {
    display: flex;
    align-items: center;
    gap: 8px;
    padding: 8px 12px;
    font-size: 0.875rem;
    color: var(--gray-600, #666);
    
    &:nth-child(odd) {
      background: var(--pure-white, #ffffff);
      border-radius: 4px;
    }
  }
}

// Responsive Design
@media (max-width: 768px) {
  .page-container {
    padding: 16px;
  }
  
  .page-header {
    .display-hero {
      font-size: 1.875rem;
    }
  }
  
  .card-header {
    flex-direction: column;
    gap: 16px;
    align-items: flex-start;
    
    .header-actions {
      width: 100%;
      justify-content: flex-end;
    }
  }
  
  .account-item {
    flex-wrap: wrap;
    
    .account-actions {
      opacity: 1;
      width: 100%;
      justify-content: flex-end;
      margin-top: 8px;
    }
  }
  
  .action-bar {
    flex-direction: column;
    align-items: flex-start;
    
    .info-items {
      flex-direction: column;
      gap: 8px;
    }
  }
  
  .status-item {
    margin-bottom: 12px;
  }
  
  .vercel-card {
    min-height: auto;
  }
}

// Fade In Animation
.fade-in {
  animation: fadeIn 0.3s ease-in-out;
}

@keyframes fadeIn {
  from {
    opacity: 0;
    transform: translateY(10px);
  }
  to {
    opacity: 1;
    transform: translateY(0);
  }
}

// Icon delete button - light style
.btn-icon-delete {
  background: var(--pure-white) !important;
  border: 1px solid var(--gray-100) !important;
  color: var(--gray-500) !important;
  transition: all var(--transition-fast) !important;
  
  &:hover {
    background: var(--color-error-light) !important;
    border-color: var(--color-error) !important;
    color: var(--color-error) !important;
    transform: scale(1.1);
  }
  
  &:active {
    transform: scale(0.95);
  }
}

// 网盘空间监控样式
.space-info-section {
  .space-info-list {
    padding: 16px;
    
    .space-info-card {
      background: var(--gray-50);
      border: 1px solid var(--gray-100);
      border-radius: var(--radius-md);
      padding: 16px;
      margin-bottom: 16px;
      transition: all var(--transition-fast);
      
      &:hover {
        box-shadow: var(--shadow-card);
      }
      
      &.warning {
        border-color: var(--color-warning);
        background: rgba(245, 158, 11, 0.05);
      }
      
      .space-header {
        display: flex;
        align-items: center;
        gap: 8px;
        margin-bottom: 12px;
        
        .account-name {
          font-weight: 500;
          color: var(--gray-700);
        }
      }
      
      .space-progress {
        margin-bottom: 12px;
      }
      
      .space-stats {
        .stat-row {
          display: flex;
          justify-content: space-between;
          padding: 4px 0;
          font-size: 0.875rem;
          
          .stat-label {
            color: var(--gray-500);
          }
          
          .stat-value {
            font-weight: 500;
            
            &.used { color: var(--color-error); }
            &.total { color: var(--gray-700); }
            &.free { color: var(--color-success); }
          }
        }
      }
    }
  }
  
  .header-icon.space-icon {
    background: linear-gradient(135deg, #3b82f6 0%, #2563eb 100%);
  }
}

// 并发控制样式
.concurrency-section {
  .header-icon.concurrency-icon {
    background: linear-gradient(135deg, #8b5cf6 0%, #7c3aed 100%);
  }
  
  .concurrency-content {
    padding: 16px;
    
    .concurrency-status {
      .status-row {
        display: flex;
        justify-content: space-between;
        padding: 8px 0;
        
        .status-label {
          color: var(--gray-600);
        }
        
        .status-value {
          font-weight: 600;
          color: var(--gray-900);
        }
      }
    }
  }
}
</style>
