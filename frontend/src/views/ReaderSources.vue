<template>
  <div class="space-y-6">
    <!-- Page Header -->
    <div class="flex flex-col gap-4 md:flex-row md:items-center md:justify-between">
      <div v-if="!embedded" class="flex items-center gap-4">
        <div class="flex h-12 w-12 shrink-0 items-center justify-center rounded-md bg-gray-900 text-white">
          <LucideIcon name="Library" :size="24" />
        </div>
        <div>
          <h1 class="text-2xl font-semibold tracking-heading text-gray-900">书源管理</h1>
          <p class="mt-1 text-sm text-gray-500">书源校验、分组管理与删除，以及基于书源的小说搜索（仅内网使用）</p>
        </div>
      </div>
      <div class="flex flex-wrap items-center gap-2">
        <router-link :to="{ name: 'ReaderDebug' }"><GButton icon="Bug">书源调试</GButton></router-link>
        <GButton icon="Upload" @click="importDialogVisible = true">导入书源</GButton>
        <GButton icon="RefreshCw" :loading="loading" @click="refreshAll" />
      </div>
    </div>

    <GTabs
      v-model="activeTab"
      :tabs="[
        { label: '书源列表', name: 'sources' },
        { label: '小说搜索', name: 'search' }
      ]"
    >
      <!-- 书源列表 -->
      <div v-if="activeTab === 'sources'" class="space-y-4">
        <!-- 统计 -->
        <div class="grid grid-cols-2 gap-3 sm:grid-cols-3 lg:grid-cols-6">
          <div v-for="card in statCards" :key="card.label" class="g-card p-4">
            <p class="text-xs text-gray-500">{{ card.label }}</p>
            <p class="mt-2 text-2xl font-semibold tabular-nums text-gray-900">{{ card.value }}</p>
          </div>
        </div>

        <!-- 筛选 -->
        <div class="g-card flex flex-wrap items-end gap-3 p-4">
          <div class="w-full sm:w-[150px]">
            <label class="g-label">书源类型</label>
            <GSelect v-model="filters.type" clearable placeholder="全部类型" :options="typeOptions" />
          </div>
          <div class="w-full sm:w-[180px]">
            <label class="g-label">书源分组</label>
            <GSelect v-model="filters.group" clearable placeholder="全部分组" :options="groupOptions" />
          </div>
          <div class="min-w-[200px] flex-1">
            <label class="g-label">关键字</label>
            <GInput v-model="filters.keyword" clearable placeholder="名称或书源 URL" @keyup.enter="applyFilter" />
          </div>
          <div class="flex h-9 items-center gap-2 pb-1">
            <GSwitch :model-value="filters.enabledOnly" @update:model-value="onEnabledToggle" />
            <span class="text-sm text-gray-600">只看已启用</span>
          </div>
          <GButton type="primary" icon="Search" @click="applyFilter">查询</GButton>
        </div>

        <!-- 批量操作 -->
        <div class="g-card flex flex-wrap items-center gap-2 p-3">
          <GCheckbox
            :model-value="allSelected"
            :indeterminate="someSelected"
            :disabled="!sources.length"
            @update:model-value="toggleSelectAll"
          />
          <span class="mr-2 text-sm text-gray-600">已选 {{ selected.length }} 条</span>
          <GButton size="small" icon="Trash2" :disabled="!selected.length" :loading="deleting" @click="deleteSelected">删除</GButton>
          <span class="mx-1 h-5 w-px bg-gray-200" />
          <GButton size="small" icon="Layers" :loading="validating" @click="openValidate([])">校验全部书源</GButton>
          <GButton size="small" icon="FolderMinus" :loading="deleting" @click="groupDeleteVisible = true">删除分组</GButton>
          <div class="ml-auto flex items-center gap-2">
            <GSwitch v-model="forceDelete" />
            <span class="text-xs text-gray-500">强制删除（清理书架引用）</span>
          </div>
        </div>

        <!-- 列表 -->
        <div class="g-card overflow-hidden">
          <div v-if="!isMobile" class="min-h-[240px] overflow-x-auto">
            <table class="w-full border-collapse">
              <thead>
                <tr class="bg-gray-50 shadow-[0_1px_0_0_rgba(0,0,0,0.08)]">
                  <th class="w-[44px] px-3 py-2.5"></th>
                  <th class="px-3 py-2.5 text-left text-[11px] font-semibold uppercase tracking-wider text-gray-500">书源</th>
                  <th class="w-[140px] px-3 py-2.5 text-left text-[11px] font-semibold uppercase tracking-wider text-gray-500">分组</th>
                  <th class="w-[100px] px-3 py-2.5 text-left text-[11px] font-semibold uppercase tracking-wider text-gray-500">类型</th>
                  <th class="w-[110px] px-3 py-2.5 text-left text-[11px] font-semibold uppercase tracking-wider text-gray-500">状态</th>
                  <th class="w-[90px] px-3 py-2.5 text-left text-[11px] font-semibold uppercase tracking-wider text-gray-500">启用</th>
                  <th class="w-[220px] px-3 py-2.5 text-right text-[11px] font-semibold uppercase tracking-wider text-gray-500">操作</th>
                </tr>
              </thead>
              <tbody>
                <tr v-if="!sources.length && !loading">
                  <td colspan="7"><GEmpty description="暂无书源，可从本地文件、网络地址或服务器路径导入" /></td>
                </tr>
                <tr
                  v-for="row in sources"
                  :key="row.id"
                  class="shadow-[0_1px_0_0_rgba(0,0,0,0.08)] transition-colors hover:bg-gray-50"
                >
                  <td class="px-3 py-2.5">
                    <GCheckbox
                      :model-value="selected.includes(row.id)"
                      @update:model-value="value => toggleRow(row.id, value)"
                    />
                  </td>
                  <td class="px-3 py-2.5">
                    <p class="truncate text-sm font-medium text-gray-900">{{ row.name || row.bookSourceUrl }}</p>
                    <p class="truncate text-xs text-gray-500">{{ row.bookSourceUrl }}</p>
                    <p v-if="row.lastError" class="truncate text-xs text-danger-text">{{ row.lastError }}</p>
                  </td>
                  <td class="px-3 py-2.5">
                    <GTag v-if="row.bookSourceGroup" type="info">{{ row.bookSourceGroup }}</GTag>
                    <span v-else class="text-xs text-gray-400">未分组</span>
                  </td>
                  <td class="px-3 py-2.5"><GTag :type="tagType(row.bookSourceType)">{{ typeLabel(row.bookSourceType) }}</GTag></td>
                  <td class="px-3 py-2.5"><GTag :type="statusType(row.status)">{{ statusLabel(row.status) }}</GTag></td>
                  <td class="px-3 py-2.5">
                    <GSwitch :model-value="Boolean(row.enabled)" @update:model-value="value => toggle(row, value)" />
                  </td>
                  <td class="px-3 py-2.5 text-right">
                    <div class="inline-flex flex-wrap items-center justify-end gap-1">
                      <GButton size="small" icon="Pencil" @click="openEdit(row)">编辑</GButton>
                      <GButton size="small" icon="Bug" @click="debugOne(row)">调试</GButton>
                      <GButton size="small" icon="CheckCircle" @click="openValidate([row.id])">校验</GButton>
                      <GButton size="small" icon="Trash2" @click="deleteOne(row)">删除</GButton>
                    </div>
                  </td>
                </tr>
              </tbody>
            </table>
          </div>

          <!-- ≤768 卡片形态：结构由 useIsMobile 唯一决定，768 整像素不会表格/卡片并存 -->
          <div v-else class="flex flex-col gap-3 p-3">
            <div
              v-for="row in sources"
              :key="row.id"
              class="min-w-0 rounded-md bg-white p-3 shadow-border-light"
              :class="selected.includes(row.id) ? 'ring-1 ring-link' : ''"
            >
              <div class="flex min-w-0 items-start gap-2">
                <label class="flex min-h-11 min-w-11 shrink-0 items-center">
                  <GCheckbox
                    :model-value="selected.includes(row.id)"
                    aria-label="选择书源"
                    @update:model-value="value => toggleRow(row.id, value)"
                  />
                </label>
                <div class="min-w-0 flex-1">
                  <p class="break-words text-base font-semibold text-gray-900">{{ row.name || row.bookSourceUrl }}</p>
                  <p class="mt-1 break-all text-[13px] text-gray-600">{{ row.bookSourceUrl }}</p>
                  <p v-if="row.lastError" class="mt-1 break-all text-xs text-danger-text">{{ row.lastError }}</p>
                </div>
                <GSwitch
                  class="mt-2 shrink-0"
                  :model-value="Boolean(row.enabled)"
                  :aria-label="`${row.enabled ? '停用' : '启用'}${row.name || '书源'}`"
                  @update:model-value="value => toggle(row, value)"
                />
              </div>
              <div class="mt-2 flex flex-wrap items-center gap-2 text-xs text-gray-500">
                <GTag v-if="row.bookSourceGroup" type="info">{{ row.bookSourceGroup }}</GTag>
                <span v-else>未分组</span>
                <GTag :type="tagType(row.bookSourceType)">{{ typeLabel(row.bookSourceType) }}</GTag>
                <GTag :type="statusType(row.status)">{{ statusLabel(row.status) }}</GTag>
              </div>
              <div class="mt-2 flex flex-wrap items-center justify-end gap-2">
                <GButton size="small" icon="Pencil" @click="openEdit(row)">编辑</GButton>
                <GDropdown
                  placement="bottom-end"
                  :items="sourceRowActions"
                  @command="command => onSourceRowCommand(command, row)"
                >
                  <template #trigger>
                    <button
                      type="button"
                      class="flex h-11 w-11 items-center justify-center rounded text-gray-600 active:bg-gray-50"
                      aria-label="更多书源操作"
                    >
                      <LucideIcon name="MoreHorizontal" :size="18" />
                    </button>
                  </template>
                </GDropdown>
              </div>
            </div>
            <GEmpty v-if="!sources.length && !loading" description="暂无书源，可从本地文件、网络地址或服务器路径导入" />
          </div>
          <div class="flex justify-end border-t border-gray-100 px-3 py-3">
            <GPagination v-model="page" v-model:page-size="pageSize" :total="total" />
          </div>
        </div>
      </div>

      <!-- 小说搜索：G15 四阶段链路 -->
      <div v-else-if="activeTab === 'search'" class="min-w-0">
        <ReaderSourceSearch />
      </div>
    </GTabs>

    <!-- 导入书源 -->
    <GDialog v-model="importDialogVisible" title="导入书源" width="520px">
      <div class="grid gap-4">
        <GTabs v-model="importMode" :tabs="importModeTabs" />
        <template v-if="importMode === 'file'">
          <p class="text-sm text-gray-500">
            从本机选择书源 JSON 上传。支持顶层数组与含 <code class="rounded bg-gray-100 px-1">bookSources</code> 的备份包，上限 20MB。
          </p>
          <label class="inline-flex min-h-[44px] w-full cursor-pointer items-center justify-center gap-2 rounded-md bg-white px-4 text-sm text-gray-600 shadow-border-light hover:bg-gray-50">
            <LucideIcon name="Upload" :size="14" />
            选择 JSON 文件
            <input type="file" accept=".json,application/json,.txt" class="hidden" @change="onImportFileChange">
          </label>
          <p class="truncate text-xs text-gray-500">{{ importFileName || '未选择文件' }}</p>
        </template>
        <template v-else-if="importMode === 'url'">
          <p class="text-sm text-gray-500">填写书源 JSON 下载地址，由服务端拉取后导入（会做内网地址与重定向校验，响应上限 5MB）。</p>
          <div>
            <label class="g-label">JSON 地址</label>
            <GInput v-model="importUrl" clearable placeholder="https://example.com/bookSource.json" />
          </div>
        </template>
        <template v-else>
          <p class="text-sm text-gray-500">
            按 A9 约定，书源 JSON 放在服务器仓库根 <code class="rounded bg-gray-100 px-1">.tmp/</code> 下；
            留空则使用默认 <code class="rounded bg-gray-100 px-1">.tmp/bookSource.json</code>。
          </p>
          <div>
            <label class="g-label">服务器文件路径</label>
            <GInput v-model="importPath" clearable placeholder=".tmp/bookSource.json" />
          </div>
        </template>
        <p class="text-xs text-gray-500">导入幂等，重复 URL 会更新而非新增。</p>
        <div v-if="importResult" class="rounded bg-gray-50 p-3 text-sm text-gray-700">
          共 {{ importResult.total }} 条，新增 {{ importResult.inserted }} 条，更新 {{ importResult.updated }} 条，
          跳过 {{ importResult.skipped }} 条。
          <p v-if="importResult.duplicateUrls" class="mt-1 text-xs text-gray-500">
            文件内重复 URL {{ importResult.duplicateUrls }} 条，已按后者覆盖。
          </p>
          <p v-for="(message, index) in importResult.errors || []" :key="index" class="mt-1 text-xs text-amber-700">{{ message }}</p>
        </div>
      </div>
      <template #footer>
        <GButton @click="importDialogVisible = false">关闭</GButton>
        <GButton type="primary" icon="Upload" :loading="importing" :disabled="!canImport" @click="doImport">开始导入</GButton>
      </template>
    </GDialog>

    <!-- 编辑书源 -->
    <GDialog v-model="editDialogVisible" title="编辑书源" width="720px">
      <div class="grid gap-4">
        <p class="break-all text-sm text-gray-500">
          书源地址 <code class="rounded bg-gray-100 px-1">{{ editForm.bookSourceUrl }}</code> 是唯一键，不可修改；换地址请重新导入。
          修改「原始规则 JSON」会立即影响引擎搜索与分组并发结果。
        </p>
        <div class="grid gap-3 sm:grid-cols-2">
          <div>
            <label class="g-label">名称</label>
            <GInput v-model="editForm.name" clearable placeholder="书源名称" />
          </div>
          <div>
            <label class="g-label">分组</label>
            <GInput v-model="editForm.bookSourceGroup" clearable placeholder="留空为未分组" />
          </div>
          <div>
            <label class="g-label">类型</label>
            <GSelect v-model="editForm.bookSourceType" :options="typeOptions" />
          </div>
          <div class="flex items-center">
            <GCheckbox v-model="editForm.enabled" label="启用书源（即启用 reader 引擎）" />
          </div>
        </div>

        <!-- 默认结构化显示：字段改动会在保存时合并回 rule_json，引擎立即生效 -->
        <div class="rounded-md bg-gray-50 p-3">
          <div class="mb-3 flex flex-wrap items-center justify-between gap-2">
            <p class="text-xs font-semibold text-gray-700">结构化规则字段</p>
            <p class="text-xs text-gray-500">保存时自动同步到规则 JSON，改这里就能直接改引擎行为</p>
          </div>
          <div class="grid gap-3 sm:grid-cols-2">
            <div><label class="g-label">搜索地址 searchUrl</label><GInput v-model="editForm.searchUrl" /></div>
            <div><label class="g-label">发现地址 exploreUrl</label><GInput v-model="editForm.exploreUrl" /></div>
            <div><label class="g-label">搜索规则 ruleSearch</label><GInput v-model="editForm.ruleSearch" /></div>
            <div><label class="g-label">详情规则 ruleBookInfo</label><GInput v-model="editForm.ruleBookInfo" /></div>
            <div><label class="g-label">目录规则 ruleToc</label><GInput v-model="editForm.ruleToc" /></div>
            <div><label class="g-label">正文规则 ruleContent</label><GInput v-model="editForm.ruleContent" /></div>
            <div><label class="g-label">请求头 header</label><GInput v-model="editForm.header" /></div>
            <div><label class="g-label">登录地址 loginUrl</label><GInput v-model="editForm.loginUrl" /></div>
            <div><label class="g-label">书籍 URL 规则 bookUrlPattern</label><GInput v-model="editForm.bookUrlPattern" /></div>
            <div><label class="g-label">并发频率 concurrentRate</label><GInput v-model="editForm.concurrentRate" /></div>
          </div>
        </div>

        <details>
          <summary class="cursor-pointer py-1 text-xs text-gray-500">
            原始规则 JSON（高级：手动编辑后以这里的内容为准）
          </summary>
          <textarea
            v-model="editForm.ruleJson"
            class="mt-2 h-40 w-full rounded border border-gray-200 p-2 font-mono text-xs outline-none focus:border-link"
            placeholder="粘贴完整书源 JSON"
            @input="rawJsonDirty = true"
          />
        </details>
      </div>
      <template #footer>
        <GButton @click="editDialogVisible = false">取消</GButton>
        <GButton type="primary" icon="Save" :loading="savingSource" @click="doEdit">保存</GButton>
      </template>
    </GDialog>

    <!-- 校验参数 -->
    <GDialog v-model="validateDialogVisible" title="校验书源" width="520px">
      <div class="grid gap-4">
        <p class="text-sm text-gray-500">
          静态校验检查书源地址、搜索/目录/正文规则与 rule_json 完整性，结果会写回列表「状态」列。
          校验覆盖全部书源，不区分启用状态，也没有条数上限；在线校验对所有书源执行真实网络探测。
          需要逐条实时日志，请点该行的「调试」按钮，会打开调试页并自动建立 SSE 会话。
        </p>
        <div>
          <label class="g-label">范围</label>
          <p class="text-sm text-gray-700">{{ validateScopeLabel }}</p>
        </div>
        <div>
          <label class="g-label">在线校验</label>
          <div class="flex items-center gap-2">
            <GSwitch v-model="validateForm.online" />
            <span class="text-sm text-gray-600">对所有书源执行真实网络探测</span>
          </div>
        </div>
        <div v-if="validating" class="rounded-md bg-gray-50 p-3">
          <div class="flex items-center justify-between gap-2 text-xs text-gray-600">
            <span class="font-medium text-gray-900">正在校验书源</span>
            <span class="tabular-nums">{{ validateProgress?.percent ?? 0 }}%</span>
          </div>
          <div class="mt-2 h-1.5 w-full overflow-hidden rounded-full bg-gray-200">
            <div
              class="h-full rounded-full bg-gray-900 transition-[width] duration-200 ease-out"
              :style="{ width: `${validateProgress?.percent ?? 0}%` }"
            />
          </div>
          <p class="mt-2 truncate text-xs text-gray-500">
            <template v-if="validateProgress?.current">最近完成：{{ validateProgress.current }}</template>
            <template v-else>正在建立连接…</template>
          </p>
        </div>
        <div v-if="validateForm.online" class="grid gap-4 sm:grid-cols-2">
          <div>
            <label class="g-label">搜索关键字</label>
            <GInput v-model="validateForm.keyword" clearable placeholder="测试" />
          </div>
          <div>
            <label class="g-label">探测深度</label>
            <GSelect v-model="validateForm.depth" :options="depthOptions" />
          </div>
        </div>
      </div>
      <template #footer>
        <GButton @click="validateDialogVisible = false">取消</GButton>
        <GButton type="primary" icon="CheckCircle" :loading="validating" @click="doValidate">开始校验</GButton>
      </template>
    </GDialog>

    <!-- 校验结果 -->
    <GDialog v-model="resultDialogVisible" title="校验结果" width="760px">
      <div v-if="validationResult" class="space-y-3">
        <div class="rounded-md bg-gray-50 p-3">
          <div class="flex items-center justify-between gap-2 text-xs text-gray-600">
            <span class="font-medium text-gray-900">校验完成</span>
            <span>已覆盖全部书源</span>
          </div>
          <div class="mt-2 h-1.5 w-full overflow-hidden rounded-full bg-gray-200">
            <div class="h-full rounded-full bg-gray-900" :style="{ width: `${validationPassRate}%` }" />
          </div>
        </div>
        <p class="text-sm text-gray-600">{{ validationResult.note }}</p>
        <div class="max-h-[360px] space-y-2 overflow-y-auto pr-1">
          <details v-for="item in validationResult.items" :key="`${item.id}-${item.name}`" class="rounded-md border border-gray-100 p-3" :open="!item.ok">
            <summary class="flex cursor-pointer flex-wrap items-center gap-2 text-sm">
              <GTag :type="item.ok ? 'success' : 'danger'">{{ item.ok ? '通过' : '失败' }}</GTag>
              <span class="font-medium text-gray-900">{{ item.name || '未命名书源' }}</span>
              <span v-if="item.group" class="text-xs text-gray-500">{{ item.group }}</span>
              <span class="ml-auto text-xs tabular-nums text-gray-400">{{ item.elapsedMs }} ms</span>
            </summary>
            <p class="mt-2 text-sm" :class="item.ok ? 'text-gray-600' : 'text-danger-text'">{{ item.message }}</p>
            <ul class="mt-2 space-y-1">
              <li v-for="(check, index) in item.checks" :key="index" class="flex gap-2 text-xs">
                <span :class="check.ok ? 'text-gray-400' : 'text-danger-text'">{{ check.ok ? '✓' : '✕' }}</span>
                <span class="w-[72px] shrink-0 text-gray-500">{{ check.stage }}</span>
                <span :class="check.ok ? 'text-gray-600' : 'text-danger-text'">{{ check.message }}</span>
              </li>
            </ul>
          </details>
        </div>
      </div>
      <template #footer>
        <GButton type="primary" @click="resultDialogVisible = false">关闭</GButton>
      </template>
    </GDialog>

    <!-- 删除分组 -->
    <GDialog v-model="groupDeleteVisible" title="删除书源分组" width="560px">
      <div class="grid gap-4">
        <p class="text-sm text-gray-500">
          选择分组后按模式处理：<b>连同书源删除</b>会删除组内全部书源；<b>仅解散分组</b>只清空分组标记、书源保留为「未分组」。
        </p>
        <div class="max-h-[220px] space-y-2 overflow-y-auto rounded-md border border-gray-100 p-3">
          <div v-for="group in groups" :key="group.name" class="flex items-center gap-2">
            <GCheckbox
              :model-value="groupDeleteForm.names.includes(group.name)"
              @update:model-value="value => toggleGroupName(group.name, value)"
            />
            <span class="text-sm text-gray-800">{{ group.label }}</span>
            <span class="text-xs text-gray-400">{{ group.total }} 条</span>
            <span v-if="group.enabledForReader" class="text-xs text-gray-400">· 已启用 {{ group.enabledForReader }}</span>
          </div>
          <p v-if="!groups.length" class="text-sm text-gray-400">暂无分组</p>
        </div>
        <div>
          <label class="g-label">处理模式</label>
          <GSelect v-model="groupDeleteForm.mode" :options="groupModeOptions" />
        </div>
        <div v-if="groupDeleteForm.mode === 'all'" class="flex items-center gap-2">
          <GSwitch v-model="groupDeleteForm.force" />
          <span class="text-sm text-gray-600">强制删除被书架/小说引用的书源（会清理书架记录，小说与进度保留）</span>
        </div>
      </div>
      <template #footer>
        <GButton @click="groupDeleteVisible = false">取消</GButton>
        <GButton type="danger" icon="FolderMinus" :loading="deleting" @click="doDeleteGroups">确定删除</GButton>
      </template>
    </GDialog>
  </div>
</template>

<script setup>
defineProps({ embedded: { type: Boolean, default: false } })
import { computed, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import LucideIcon from '@/components/LucideIcon'
import {
  GButton, GCheckbox, GDialog, GDropdown, GEmpty, GInput, GPagination, GSelect, GSwitch, GTag, GTabs
} from '@/components/ui'
import { useIsMobile } from '@/composables/useIsMobile'
import ReaderSourceSearch from '@/components/reader/ReaderSourceSearch.vue'
import { toast } from '@/utils/toast'
import { confirmDialog } from '@/utils/confirm'
import { readerSourcesApi } from '@/api/readerExtra'

const route = useRoute()
const router = useRouter()
const isMobile = useIsMobile()

// 卡片行内只常显「编辑」，其余进 ⋯；与表格列共用同一批 handler。
const sourceRowActions = [
  { label: '调试', command: 'debug' },
  { label: '校验', command: 'validate' },
  { label: '删除', command: 'delete', divided: true, danger: true }
]
const onSourceRowCommand = (command, row) => {
  if (command === 'debug') debugOne(row)
  else if (command === 'validate') openValidate([row.id])
  else if (command === 'delete') deleteOne(row)
}

const typeOptions = [
  { label: '文本', value: 'text' },
  { label: '音频', value: 'audio' },
  { label: '图片', value: 'image' },
  { label: '仅下载', value: 'download' }
]
const depthOptions = [
  { label: '仅搜索', value: 'search' },
  { label: '搜索 / 详情 / 目录 / 正文', value: 'full' }
]
const groupModeOptions = [
  { label: '连同书源一起删除', value: 'all' },
  { label: '仅解散分组（保留书源）', value: 'detach' }
]

const filters = reactive({ type: '', group: '', keyword: '', enabledOnly: false })
const sources = ref([])
const groups = ref([])
const stats = ref(null)
const total = ref(0)
const page = ref(1)
const pageSize = ref(20)
const loading = ref(false)
const importing = ref(false)
const validating = ref(false)
const deleting = ref(false)
const importDialogVisible = ref(false)
const importMode = ref('file')
const importModeTabs = [
  { label: '本地文件', name: 'file' },
  { label: '网络地址', name: 'url' },
  { label: '服务器路径', name: 'path' }
]
const importPath = ref('')
const importUrl = ref('')
const importFile = ref(null)
const importFileName = ref('')
const importResult = ref(null)

const onImportFileChange = (event) => {
  const file = event.target.files?.[0] || null
  importFile.value = file
  importFileName.value = file ? `${file.name}（${(file.size / 1024 / 1024).toFixed(2)} MB）` : ''
  importResult.value = null
}

const canImport = computed(() => {
  if (importing.value) return false
  if (importMode.value === 'file') return Boolean(importFile.value)
  if (importMode.value === 'url') return Boolean(importUrl.value.trim())
  return true // 服务器路径留空时后端用默认 .tmp/bookSource.json
})

const editDialogVisible = ref(false)
const savingSource = ref(false)
const editId = ref(null)
/** 用户在高级区手动改过原始 JSON 时，以文本为准，不再用结构化字段覆盖。 */
const rawJsonDirty = ref(false)
const editForm = reactive({
  bookSourceUrl: '', name: '', bookSourceGroup: '', bookSourceType: 'text',
  enabled: true, ruleJson: '',
  searchUrl: '', exploreUrl: '', ruleSearch: '', ruleBookInfo: '',
  ruleToc: '', ruleContent: '', header: '', loginUrl: '',
  bookUrlPattern: '', concurrentRate: ''
})

/** 结构化字段与规则 JSON 的键名映射（legado 书源字段）。 */
const STRUCTURED_KEYS = {
  searchUrl: 'searchUrl', exploreUrl: 'exploreUrl',
  ruleSearch: 'ruleSearch', ruleBookInfo: 'ruleBookInfo',
  ruleToc: 'ruleToc', ruleContent: 'ruleContent',
  header: 'header', loginUrl: 'loginUrl',
  bookUrlPattern: 'bookUrlPattern', concurrentRate: 'concurrentRate'
}

/** 规则字段在库里可能是 JSON 字符串，也可能是普通文本，尽量还原成对象/数组。 */
const normalizeRuleValue = (value) => {
  const text = String(value ?? '').trim()
  if (!text) return ''
  if (text.startsWith('{') || text.startsWith('[')) {
    try { return JSON.parse(text) } catch { return text }
  }
  return text
}

const structuredFromRuleJson = (raw) => {
  const result = {}
  if (!raw) return result
  try {
    const parsed = JSON.parse(raw)
    const node = Array.isArray(parsed) ? parsed[0] : parsed
    if (!node || typeof node !== 'object') return result
    for (const [formKey, jsonKey] of Object.entries(STRUCTURED_KEYS)) {
      const value = node[jsonKey]
      if (value === undefined || value === null) continue
      result[formKey] = typeof value === 'string' ? value : JSON.stringify(value)
    }
  } catch {
    // 规则 JSON 损坏时保留库里的结构化列值，不阻断编辑
  }
  return result
}

/** 把结构化字段合并回 rule_json，保证引擎搜索/详情/目录/正文都用最新规则。 */
const mergeStructuredIntoRuleJson = (raw, form) => {
  let base
  try { base = JSON.parse(raw || '{}') } catch { return raw }
  if (!base || typeof base !== 'object' || Array.isArray(base)) return raw
  for (const [formKey, jsonKey] of Object.entries(STRUCTURED_KEYS)) {
    const value = normalizeRuleValue(form[formKey])
    if (value === '') delete base[jsonKey]
    else base[jsonKey] = value
  }
  return JSON.stringify(base, null, 2)
}

const openEdit = async (row) => {
  editId.value = row.id
  const res = await readerSourcesApi.getSource(row.id)
  if (!res.success) {
    toast.error(res.message || '书源明细加载失败')
    return
  }
  const d = res.data || {}
  // 结构化显示优先：库里结构化列为空时，从原始 JSON 回填，避免打开就是一片空白
  const structured = structuredFromRuleJson(d.ruleJson)
  const valueOf = (key) => d[key] || structured[key] || ''
  Object.assign(editForm, {
    bookSourceUrl: d.bookSourceUrl || '',
    name: d.name || '',
    bookSourceGroup: d.bookSourceGroup || '',
    bookSourceType: d.bookSourceType || 'text',
    enabled: Boolean(d.enabled),
    ruleJson: d.ruleJson || '',
    searchUrl: valueOf('searchUrl'),
    exploreUrl: valueOf('exploreUrl'),
    ruleSearch: valueOf('ruleSearch'),
    ruleBookInfo: valueOf('ruleBookInfo'),
    ruleToc: valueOf('ruleToc'),
    ruleContent: valueOf('ruleContent'),
    header: valueOf('header'),
    loginUrl: valueOf('loginUrl'),
    bookUrlPattern: valueOf('bookUrlPattern'),
    concurrentRate: valueOf('concurrentRate')
  })
  rawJsonDirty.value = false
  editDialogVisible.value = true
}

const doEdit = async () => {
  savingSource.value = true
  try {
    const payload = { ...editForm }
    delete payload.bookSourceUrl // 唯一键只读，后端不接受修改
    if (!rawJsonDirty.value) {
      payload.ruleJson = mergeStructuredIntoRuleJson(editForm.ruleJson, editForm)
    }
    const res = await readerSourcesApi.updateSource(editId.value, payload)
    if (res.success) {
      toast.success('书源已保存')
      editDialogVisible.value = false
      await refreshAll()
    } else {
      toast.error(res.message || '保存失败')
    }
  } catch (e) {
    toast.error(e?.message || '保存失败')
  } finally {
    savingSource.value = false
  }
}

/** 单源实时调试：跳到调试页并带上 sourceId，页面会自动建立 SSE 会话并选中该书源。 */
const debugOne = (row) => {
  router.push({ name: 'ReaderDebug', query: { sourceId: row.id } })
}
const activeTab = ref(route.query.tab === 'search' ? 'search' : 'sources')

const selected = ref([])
const forceDelete = ref(false)
const validateDialogVisible = ref(false)
const validateIds = ref([])
const validateForm = reactive({ keyword: '测试', online: false, depth: 'search' })
const resultDialogVisible = ref(false)
const validationResult = ref(null)
const groupDeleteVisible = ref(false)
const groupDeleteForm = reactive({ names: [], mode: 'all', force: false })

const groupOptions = computed(() => groups.value.map(group => ({ label: `${group.label}（${group.total}）`, value: group.name })))
const allSelected = computed(() => sources.value.length > 0 && sources.value.every(row => selected.value.includes(row.id)))
const someSelected = computed(() => selected.value.length > 0 && !allSelected.value)
/** 校验范围固定为「全部书源」，不再展示条数与上限；进度由实时进度条表达。 */
const validateScopeLabel = computed(() => validateIds.value.length ? '指定书源' : '全部书源')
const validationPassRate = computed(() => {
  const r = validationResult.value || {}
  const total = Number(r.total || 0)
  return total > 0 ? Math.round(Number(r.passed || 0) * 100 / total) : 0
})
const validateProgress = ref(null)
let activeValidateStream = null

const statCards = computed(() => {
  const s = stats.value || {}
  return [
    { label: '书源总数', value: s.total ?? 0 },
    { label: '已启用', value: s.enabledForReader ?? 0 },
    { label: '文本', value: s.text ?? 0 },
    { label: '音频', value: s.audio ?? 0 },
    { label: '图片', value: s.image ?? 0 },
    { label: '异常', value: s.error ?? 0 }
  ]
})

const typeLabel = (type) => ({ text: '文本', audio: '音频', image: '图片', download: '下载' }[type] || type || '文本')
const tagType = (type) => ({ audio: 'blue', image: 'warning', download: 'info' }[type] || 'success')
const statusType = (status) => ({ OK: 'success', ERROR: 'danger' }[status] || 'info')
const statusLabel = (status) => ({ OK: '正常', ERROR: '异常', IMPORTED: '待校验' }[status] || status || '—')

const fetchList = async () => {
  loading.value = true
  try {
    const params = {
      page: page.value,
      size: pageSize.value,
      type: filters.type || undefined,
      group: filters.group || undefined,
      keyword: filters.keyword || undefined,
      enabled: filters.enabledOnly ? true : undefined
    }
    const res = await readerSourcesApi.list(params)
    if (res.success) {
      sources.value = res.data?.items || []
      total.value = Number(res.data?.total || 0)
      const visible = new Set(sources.value.map(row => row.id))
      selected.value = selected.value.filter(id => visible.has(id))
    } else {
      toast.error(res.message || '书源列表加载失败')
    }
  } finally {
    loading.value = false
  }
}

const fetchStats = async () => {
  const res = await readerSourcesApi.stats()
  if (res.success) stats.value = res.data
}

const fetchGroups = async () => {
  const res = await readerSourcesApi.groups()
  if (res.success) groups.value = res.data || []
}

const refreshAll = async () => {
  await Promise.all([fetchList(), fetchStats(), fetchGroups()])
}

const applyFilter = () => {
  page.value = 1
  fetchList()
}

const onEnabledToggle = (value) => {
  filters.enabledOnly = Boolean(value)
  applyFilter()
}

const toggleRow = (id, value) => {
  selected.value = value
    ? [...new Set([...selected.value, id])]
    : selected.value.filter(item => item !== id)
}

const toggleSelectAll = (value) => {
  const visible = sources.value.map(row => row.id)
  selected.value = value
    ? [...new Set([...selected.value, ...visible])]
    : selected.value.filter(id => !visible.includes(id))
}

const toggleGroupName = (name, value) => {
  groupDeleteForm.names = value
    ? [...new Set([...groupDeleteForm.names, name])]
    : groupDeleteForm.names.filter(item => item !== name)
}

const toggle = async (row, value) => {
  const res = await readerSourcesApi.setEnabled(row.id, Boolean(value))
  if (res.success) {
    row.enabled = Boolean(value)
    toast.success(Boolean(value) ? '已启用该书源' : '已关闭该书源')
    fetchStats()
  } else {
    toast.error(res.message || '操作失败')
  }
}

const doImport = async () => {
  if (!canImport.value) return
  importing.value = true
  importResult.value = null
  try {
    let res
    if (importMode.value === 'file') {
      res = await readerSourcesApi.importSourcesFile(importFile.value)
    } else if (importMode.value === 'url') {
      res = await readerSourcesApi.importSourcesUrl(importUrl.value.trim())
    } else {
      res = await readerSourcesApi.importSources(importPath.value.trim())
    }
    if (res.success) {
      importResult.value = res.data
      toast.success('书源导入完成')
      await refreshAll()
    } else {
      toast.error(res.message || '导入失败')
    }
  } catch (e) {
    toast.error(e?.message || '导入失败')
  } finally {
    importing.value = false
  }
}

const openValidate = (ids) => {
  validateIds.value = Array.isArray(ids) ? [...ids] : []
  validateDialogVisible.value = true
}

/** 全量校验 SSE：逐条推 progress，结束推 result；连接不可用时回退到同步 POST /validate。 */
const streamValidate = (params) => new Promise((resolve, reject) => {
  let es
  try {
    if (typeof EventSource === 'undefined') throw new Error('EventSource unavailable')
    es = new EventSource(readerSourcesApi.validateStreamUrl(params))
  } catch (e) {
    const err = new Error('实时进度不可用')
    err.sseFallback = true
    reject(err)
    return
  }
  activeValidateStream = es
  let settled = false
  let timer = null
  const cleanup = () => {
    clearTimeout(timer)
    try { es.close() } catch {}
    if (activeValidateStream === es) activeValidateStream = null
  }
  const rejectWithFallback = (message) => {
    if (settled) return
    settled = true
    cleanup()
    const err = new Error(message)
    err.sseFallback = true
    reject(err)
  }
  es.addEventListener('progress', (event) => {
    try { validateProgress.value = JSON.parse(event.data) } catch {}
  })
  es.addEventListener('result', (event) => {
    if (settled) return
    settled = true
    cleanup()
    try {
      resolve(JSON.parse(event.data))
    } catch (e) {
      const err = new Error('校验结果解析失败')
      err.sseFallback = true
      reject(err)
    }
  })
  es.addEventListener('failed', (event) => {
    if (settled) return
    settled = true
    cleanup()
    let message = '校验失败'
    try { message = JSON.parse(event.data)?.message || message } catch {}
    reject(new Error(message))
  })
  es.onerror = () => rejectWithFallback('实时进度连接中断，已切换为普通校验')
  timer = setTimeout(() => rejectWithFallback('校验超时，已切换为普通校验'), 345000)
})

const doValidate = async () => {
  validating.value = true
  validateProgress.value = null
  try {
    const params = {
      keyword: validateForm.keyword,
      online: validateForm.online,
      depth: validateForm.depth
    }
    let data
    // 行内单条校验仍走同步接口；主按钮（ids 为空）走全量 SSE 并显示实时进度
    if (validateIds.value.length) {
      const res = await readerSourcesApi.validate({ ...params, ids: validateIds.value })
      if (!res.success) throw new Error(res.message || '校验失败')
      data = res.data
    } else {
      try {
        data = await streamValidate(params)
      } catch (e) {
        if (!e?.sseFallback) throw e
        const res = await readerSourcesApi.validate(params)
        if (!res.success) throw new Error(res.message || '校验失败')
        data = res.data
      }
    }
    validationResult.value = data
    validateDialogVisible.value = false
    resultDialogVisible.value = true
    toast.success('校验完成')
    await Promise.all([fetchList(), fetchStats()])
  } catch (e) {
    toast.error(e?.message || '校验失败')
  } finally {
    validating.value = false
    validateProgress.value = null
  }
}

const reportSkipped = (skipped) => {
  if (!skipped?.length) return ''
  return `，跳过 ${skipped.length} 条（${skipped[0].reason}）`
}

const doDelete = async (ids, confirmText) => {
  try {
    await confirmDialog(confirmText, '删除书源', { type: 'warning', confirmButtonText: '确定删除' })
  } catch (e) {
    return
  }
  deleting.value = true
  try {
    const res = await readerSourcesApi.deleteSources({ ids, force: forceDelete.value })
    if (!res.success) {
      toast.error(res.message || '删除失败')
      return
    }
    const data = res.data
    toast.success(`已删除 ${data.deleted} 个书源${reportSkipped(data.skipped)}`)
    selected.value = selected.value.filter(id => !ids.includes(id))
    await refreshAll()
  } finally {
    deleting.value = false
  }
}

const deleteSelected = () => {
  if (!selected.value.length) return
  doDelete([...selected.value],
    `确定删除选中的 ${selected.value.length} 个书源？\n被书架或小说引用的书源会默认跳过；已入库小说与阅读进度不受影响。${forceDelete.value ? '\n已勾选强制删除：会清理对应书架记录。' : ''}`)
}

const deleteOne = (row) => {
  doDelete([row.id],
    `确定删除书源「${row.name || row.bookSourceUrl}」？\n被书架或小说引用的书源会默认跳过；已入库小说与阅读进度不受影响。`)
}

const doDeleteGroups = async () => {
  if (!groupDeleteForm.names.length) {
    toast.error('请先选择分组')
    return
  }
  const modeText = groupDeleteForm.mode === 'detach' ? '解散分组（书源保留）' : '连同组内书源一起删除'
  try {
    await confirmDialog(`确定对选中的 ${groupDeleteForm.names.length} 个分组执行「${modeText}」？`,
      '删除书源分组', { type: 'warning', confirmButtonText: '确定删除' })
  } catch (e) {
    return
  }
  deleting.value = true
  try {
    const res = await readerSourcesApi.deleteGroups({
      names: groupDeleteForm.names,
      mode: groupDeleteForm.mode,
      force: groupDeleteForm.force
    })
    if (!res.success) {
      toast.error(res.message || '分组删除失败')
      return
    }
    const data = res.data
    toast.success(data.mode === 'detach'
      ? `已解散 ${data.names.length} 个分组，${data.detached} 个书源保留为「未分组」`
      : `匹配 ${data.matched} 个书源，已删除 ${data.deleted} 个${reportSkipped(data.skipped)}`)
    if (filters.group && groupDeleteForm.names.includes(filters.group)) filters.group = ''
    groupDeleteForm.names = []
    groupDeleteVisible.value = false
    await refreshAll()
  } finally {
    deleting.value = false
  }
}

// 页签写进 query，便于直接分享「小说搜索」链接（/reader-sources?tab=search）
watch(activeTab, (tab) => {
  router.replace({ query: { ...route.query, tab } })
})

watch([page, pageSize, () => filters.type, () => filters.group], fetchList)
onMounted(refreshAll)
onBeforeUnmount(() => {
  if (activeValidateStream) {
    try { activeValidateStream.close() } catch {}
    activeValidateStream = null
  }
})
</script>
