<template>
  <div class="novel-chapter-editor -m-4 flex h-[calc(100dvh-3.5rem)] min-h-[36rem] flex-col bg-white md:m-0 md:h-[calc(100dvh-120px)] md:min-h-[600px]">
    <header class="shrink-0 border-b border-[color:rgba(0,0,0,0.08)] px-4 py-3 md:px-6">
      <div class="flex items-start gap-3 max-md:flex-wrap max-md:gap-1">
        <button type="button" class="mt-0.5 flex h-8 w-8 shrink-0 items-center justify-center rounded text-gray-500 transition-colors hover:bg-gray-50 hover:text-gray-900" aria-label="返回" @click="goBack">
          <LucideIcon name="ArrowLeft" :size="18" />
        </button>
        <div class="min-w-0 flex-1">
          <h1 class="truncate text-[17px] font-semibold leading-6 text-gray-900">{{ novel?.title || '章节编辑' }}</h1>
          <div class="mt-0.5 flex flex-wrap items-center gap-x-3 gap-y-1 text-[12px] text-gray-500">
            <span>{{ novel?.author || '未知作者' }}</span>
            <span v-if="novel?.siteCode">书源：{{ novel.siteCode }}</span>
            <span>章节 <b class="font-medium text-gray-900">{{ rows.length }}</b></span>
            <span>未缓存 <b class="font-medium text-gray-900">{{ pendingCount }}</b></span>
            <span>字数 <b class="font-medium text-gray-900">{{ totalWords.toLocaleString() }}</b></span>
          </div>
        </div>
        <div class="flex shrink-0 items-center gap-2 max-md:w-full max-md:justify-end">
          <GButton size="small" icon="RefreshCw" :loading="loading.page" @click="loadAll">刷新</GButton>
          <GButton size="small" icon="BookOpen" @click="openReader">返回阅读</GButton>
        </div>
      </div>
    </header>

    <div class="shrink-0 border-b border-[color:rgba(0,0,0,0.08)] px-4 py-2.5 md:px-6">
      <div class="flex flex-wrap items-center gap-2">
        <div class="w-full sm:w-[220px]">
          <GInput v-model="keyword" size="small" clearable placeholder="过滤标题或章号" @update:model-value="resetPage" />
        </div>
        <div class="w-full sm:w-[140px]">
          <GSelect v-model="stateFilter" size="small" :options="stateOptions" placeholder="全部状态" @change="resetPage" />
        </div>
        <span class="flex-1"></span>
        <label class="inline-flex min-h-8 items-center gap-2 text-xs text-gray-600 max-md:min-h-11">
          <input type="checkbox" class="h-4 w-4 accent-black" :checked="allChecked" :disabled="!pageRows.length || deleting"
            :indeterminate="selectedRows.length > 0 && !allChecked" @change="togglePage($event.target.checked)" />
          全选本页
        </label>
        <GButton v-if="selectedRows.length" size="small" type="danger" :loading="deleting"
          :disabled="loading.saving || loading.page" @click="deleteRows(selectedRows)">删除选中（{{ selectedRows.length }}）</GButton>
        <GButton size="small" icon="ScanSearch" :loading="scan.loading" @click="openScan">扫描可拆分</GButton>
        <GButton size="small" icon="CopyX" :loading="dup.loading" @click="openDuplicates">重复检测</GButton>
        <GButton size="small" icon="ListOrdered" @click="openRenumber">批量重编号</GButton>
        <GButton size="small" icon="Save" type="primary" :disabled="!dirtyCount || deleting" :loading="loading.saving" @click="saveChanges">
          {{ dirtyCount ? `保存修改（${dirtyCount}）` : '保存修改' }}
        </GButton>
      </div>
    </div>

    <div class="relative min-h-0 flex-1 overflow-hidden">
      <div v-if="loading.page" class="absolute inset-0 z-10 flex items-center justify-center bg-white/70">
        <GSpin text="加载章节..." />
      </div>
      <GEmpty v-if="!loading.page && !rows.length" description="这本小说还没有章节" />
      <GEmpty v-else-if="!loading.page && !filtered.length" description="没有匹配的章节" />
      <div v-else class="h-full overflow-y-auto">
        <!-- 结构性双形态：isMobile 唯一真相，768 整像素不会两形态并存（视觉规范 §2.2） -->
        <table v-if="!isMobile" class="w-full table-fixed border-collapse text-[13px]">
          <thead class="sticky top-0 z-[1] bg-white shadow-[0_1px_0_0_rgba(0,0,0,0.08)]">
            <tr class="text-left text-[12px] text-gray-500">
              <th class="w-9 px-2 py-2 font-normal" aria-label="选择章节"></th>
              <th class="w-[34px] px-1 py-2" aria-label="拖动排序"></th>
              <th class="w-[92px] px-3 py-2 font-normal">序号</th>
              <th class="px-3 py-2 font-normal">标题</th>
              <th class="w-[86px] px-3 py-2 text-right font-normal">字数</th>
              <th class="w-[92px] px-3 py-2 font-normal">状态</th>
              <th class="w-[236px] px-3 py-2 font-normal">操作</th>
            </tr>
          </thead>
          <tbody>
            <template v-for="row in pageRows" :key="row.id">
              <tr v-if="volumeStart[row.id]" class="bg-gray-50">
                <td colspan="7" class="px-3 py-1.5">
                  <span class="text-[12px] font-semibold text-gray-700">{{ volumeStart[row.id].label }}</span>
                  <span v-if="volumeStart[row.id].title" class="ml-2 text-[12px] font-normal text-gray-500">{{ volumeStart[row.id].title }}</span>
                  <span class="ml-2 text-[11px] text-gray-400">{{ volumeChapterCount(volumeStart[row.id].label) }} 章</span>
                </td>
              </tr>
              <tr
                class="border-b border-[color:rgba(0,0,0,0.05)] align-middle last:border-0 hover:bg-gray-50/60"
                :data-row-id="row.id"
                :class="[
                  volumeOf[row.id] ? 'bg-white' : '',
                  dragOverId === row.id && dragId !== row.id ? 'ring-1 ring-inset ring-link' : '',
                  dragId === row.id ? 'opacity-40' : ''
                ]"
                @dragover.prevent="onRowDragOver(row)"
                @dragleave="onRowDragLeave(row)"
                @drop.prevent="onRowDrop(row)"
              >
                <td class="px-2 py-1.5">
                  <input v-model="checkedIds" type="checkbox" :value="row.id" :aria-label="'选择 ' + row.title"
                    class="h-4 w-4 accent-black" :disabled="deleting" />
                </td>
                <td class="px-1 py-1.5">
                  <button
                    type="button"
                    class="flex h-8 w-7 cursor-grab items-center justify-center rounded text-gray-300 hover:bg-gray-100 hover:text-gray-600 active:cursor-grabbing"
                    title="拖动调整章节位置与编号"
                    aria-label="拖动调整章节位置与编号"
                    draggable="true"
                    @dragstart="onRowDragStart(row, $event)"
                    @dragend="onRowDragEnd"
                    @pointerdown="onGripPointerDown(row, $event)"
                  >
                    <LucideIcon name="GripVertical" :size="14" />
                  </button>
                </td>
                <td class="px-3 py-1.5">
                  <input
                    :value="rowNo(row)"
                    type="number"
                    inputmode="numeric"
                    class="h-8 w-full rounded border border-transparent bg-transparent px-2 text-[13px] tabular-nums text-gray-900 outline-none transition-colors hover:border-[color:rgba(0,0,0,0.12)] focus:border-gray-900 focus:bg-white"
                    @input="onDraftNo(row, $event.target.value)"
                  />
                </td>
              <td class="px-3 py-1.5">
                <input
                  :value="rowTitle(row)"
                  type="text"
                  class="h-8 w-full rounded border border-transparent bg-transparent px-2 text-[13px] text-gray-900 outline-none transition-colors hover:border-[color:rgba(0,0,0,0.12)] focus:border-gray-900 focus:bg-white"
                  @input="onDraftTitle(row, $event.target.value)"
                />
              </td>
              <td class="px-3 py-1.5 text-right tabular-nums text-gray-500">{{ (Number(row.wordCount) || 0).toLocaleString() }}</td>
              <td class="px-3 py-1.5">
                <GTag :type="row.contentState === 'PENDING' ? 'warning' : 'info'">{{ row.contentState === 'PENDING' ? '未缓存' : '已缓存' }}</GTag>
              </td>
              <td class="px-3 py-1.5">
                <div class="flex items-center gap-1">
                  <GButton size="small" @click="openEdit(row)">编辑</GButton>
                  <GButton size="small" @click="openPreview(row)">预览</GButton>
                  <GButton size="small" :disabled="!row.contentLength" @click="openSplit(row)">拆分</GButton>
                  <GButton size="small" type="text" class="text-danger-text" :disabled="deleting || loading.saving" @click="deleteRows([row])">删除</GButton>
                </div>
              </td>
            </tr>
            </template>
          </tbody>
        </table>
        <!-- ≤768：两行卡片（① 序号+标题+状态 ② 字数+操作），不保留 446px 固定列 -->
        <div v-else class="grid gap-3 p-3 max-[768px]:grid max-[768px]:gap-3 max-[768px]:p-3">
          <template v-for="row in pageRows" :key="row.id">
            <div v-if="volumeStart[row.id]" class="px-1 pt-1 text-[12px] font-semibold text-gray-700">
              {{ volumeStart[row.id].label }}
              <span v-if="volumeStart[row.id].title" class="ml-1.5 font-normal text-gray-500">{{ volumeStart[row.id].title }}</span>
              <span class="ml-1.5 text-[11px] font-normal text-gray-400">{{ volumeChapterCount(volumeStart[row.id].label) }} 章</span>
            </div>
            <article
              class="rounded-md bg-white p-3 shadow-border-light min-w-0 max-[768px]:min-w-0 max-[768px]:rounded-md max-[768px]:p-3"
              :data-row-id="row.id"
              :class="[
                drafts[row.id] ? 'ring-1 ring-link' : '',
                dragOverId === row.id && dragId !== row.id ? 'ring-1 ring-link' : '',
                dragId === row.id ? 'opacity-40' : ''
              ]"
              @dragover.prevent="onRowDragOver(row)"
              @dragleave="onRowDragLeave(row)"
              @drop.prevent="onRowDrop(row)"
            >
            <div class="flex items-start gap-2 min-w-0 max-[768px]:flex max-[768px]:items-start max-[768px]:gap-2">
              <button
                type="button"
                class="flex h-11 w-7 shrink-0 cursor-grab items-center justify-center rounded text-gray-300 hover:text-gray-600 active:cursor-grabbing"
                title="拖动调整章节位置与编号"
                aria-label="拖动调整章节位置与编号"
                draggable="true"
                @dragstart="onRowDragStart(row, $event)"
                @dragend="onRowDragEnd"
                @pointerdown="onGripPointerDown(row, $event)"
              >
                <LucideIcon name="GripVertical" :size="16" />
              </button>
              <input
                :value="rowNo(row)"
                type="number"
                inputmode="numeric"
                aria-label="章号"
                class="h-11 w-14 shrink-0 rounded border border-gray-100 bg-white px-2 text-base tabular-nums text-gray-900 outline-none max-[768px]:h-11 max-[768px]:w-14"
                @input="onDraftNo(row, $event.target.value)"
              />
              <input
                :value="rowTitle(row)"
                type="text"
                aria-label="章节标题"
                class="h-11 min-w-0 flex-1 rounded border border-gray-100 bg-white px-2 text-base text-gray-900 outline-none max-[768px]:h-11"
                @input="onDraftTitle(row, $event.target.value)"
              />
              <GTag :type="row.contentState === 'PENDING' ? 'warning' : 'info'" class="shrink-0">
                {{ row.contentState === 'PENDING' ? '未缓存' : '已缓存' }}
              </GTag>
            </div>
            <div class="mt-2 flex flex-wrap items-center justify-between gap-2 max-[768px]:mt-2 max-[768px]:flex-wrap">
              <label class="inline-flex min-h-11 items-center gap-2 text-sm tabular-nums text-gray-500">
                <input v-model="checkedIds" type="checkbox" :value="row.id" :aria-label="'选择 ' + row.title"
                  class="h-4 w-4 accent-black" :disabled="deleting" />
                {{ (Number(row.wordCount) || 0).toLocaleString() }} 字
              </label>
              <div class="flex flex-wrap items-center gap-2 max-[768px]:flex-wrap max-[768px]:gap-2">
                <GButton size="small" class="max-[768px]:min-h-11" aria-label="编辑章节" @click="openEdit(row)">编辑</GButton>
                <GButton size="small" class="max-[768px]:min-h-11" aria-label="预览章节" @click="openPreview(row)">预览</GButton>
                <GButton size="small" class="max-[768px]:min-h-11" aria-label="拆分章节" :disabled="!row.contentLength" @click="openSplit(row)">拆分</GButton>
                <GButton size="small" type="text" class="min-h-11 text-danger-text" aria-label="删除章节"
                  :disabled="deleting || loading.saving" @click="deleteRows([row])">删除</GButton>
              </div>
            </div>
            </article>
          </template>
        </div>
      </div>
    </div>

    <footer class="flex shrink-0 items-center justify-between border-t border-[color:rgba(0,0,0,0.08)] px-4 py-2 text-[12px] text-gray-500 md:px-6">
      <span>共 {{ filtered.length }} 章 · 第 {{ page }} / {{ pageCount }} 页</span>
      <div class="flex items-center gap-2">
        <GButton size="small" :disabled="page <= 1" @click="goPrevPage">上一页</GButton>
        <GButton size="small" :disabled="page >= pageCount" @click="goNextPage">下一页</GButton>
      </div>
    </footer>

    <!-- 单章编辑 -->
    <!-- 表单类弹层：桌面 GDrawer 640px；≤768 走 GDialog 底部 sheet（含长表单全屏形态） -->
    <component
      :is="isMobile ? GDialog : GDrawer"
      v-model="edit.visible"
      v-bind="isMobile ? { title: '编辑章节', 'bottom-sheet-on-mobile': true } : { size: '640px' }"
    >
      <template #title>编辑章节</template>
      <div v-if="edit.row" class="grid gap-4">
        <div class="rounded bg-gray-50 px-3 py-2 text-[12px] leading-5 text-gray-500">
          正文保存后会覆盖已入库正文并重算字数；清空正文会把本章置为未缓存。
        </div>
        <div class="grid grid-cols-1 gap-3 min-[769px]:grid-cols-2">
          <label class="grid gap-1.5">
            <span class="text-[12px] text-gray-500">章号</span>
            <GInput v-model="edit.form.chapterNo" type="number" />
          </label>
          <label class="grid gap-1.5">
            <span class="text-[12px] text-gray-500">标题</span>
            <GInput v-model="edit.form.title" />
          </label>
        </div>
        <div class="grid grid-cols-1 gap-3 min-[769px]:grid-cols-2">
          <label class="grid gap-1.5">
            <span class="text-[12px] text-gray-500">来源章节 ID</span>
            <GInput v-model="edit.form.sourceId" placeholder="ch:xxxx" />
          </label>
          <label class="grid gap-1.5">
            <span class="text-[12px] text-gray-500">源站链接</span>
            <GInput v-model="edit.form.sourceUrl" placeholder="https://…" />
          </label>
        </div>
        <label class="grid gap-1.5">
          <span class="flex items-center justify-between text-[12px] text-gray-500">
            <span>正文</span>
            <span class="tabular-nums">{{ edit.form.contentText.length }} 字</span>
          </span>
          <div class="relative">
            <div v-if="edit.loading" class="absolute inset-0 z-10 flex items-center justify-center rounded bg-white/80">
              <GSpin text="读取正文..." />
            </div>
            <GTextarea v-model="edit.form.contentText" :rows="16" class="max-h-[46vh] overflow-y-auto max-[768px]:max-h-[46dvh]" placeholder="本章正文" />
          </div>
        </label>
        <div class="flex justify-end gap-2">
          <GButton @click="edit.visible = false">取消</GButton>
          <GButton type="primary" :loading="edit.saving" @click="saveEdit">保存</GButton>
        </div>
      </div>
    </component>

    <!-- 批量重编号 -->
    <GDialog v-model="renumber.visible" title="批量重编号" :width="dialogWidth('620px')">
      <div class="grid gap-4">
        <div class="grid grid-cols-1 gap-3 min-[769px]:grid-cols-[minmax(0,1fr)_140px]">
          <label class="grid gap-1.5">
            <span class="text-[12px] text-gray-500">模式</span>
            <GSelect v-model="renumber.mode" :options="renumberModes" />
          </label>
          <label v-if="renumber.mode === 'OFFSET'" class="grid gap-1.5">
            <span class="text-[12px] text-gray-500">偏移量</span>
            <GInput v-model="renumber.delta" type="number" />
          </label>
          <label v-else-if="renumber.mode === 'SEQUENTIAL'" class="grid gap-1.5">
            <span class="text-[12px] text-gray-500">起始章号</span>
            <GInput v-model="renumber.start" type="number" />
          </label>
          <div v-else></div>
        </div>
        <p class="text-[12px] leading-5 text-gray-500">{{ renumberHint }}</p>

        <div v-if="renumber.preview" class="grid gap-2">
          <div class="flex flex-wrap gap-3 text-[12px] text-gray-600">
            <span>共 {{ renumber.preview.total }} 章</span>
            <span>将修改 <b class="font-medium text-gray-900">{{ renumber.preview.changed }}</b> 章</span>
            <span>跳过 {{ renumber.preview.skipped }} 章</span>
          </div>
          <div class="max-h-[38vh] overflow-y-auto rounded shadow-border-light max-[768px]:max-h-[38dvh]">
            <table class="w-full table-fixed text-[13px]">
              <thead class="sticky top-0 bg-white text-left text-[12px] text-gray-500">
                <tr>
                  <th class="w-[80px] px-3 py-2 font-normal">原章号</th>
                  <th class="w-[100px] px-3 py-2 font-normal">新章号</th>
                  <th class="px-3 py-2 font-normal">标题</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="change in renumber.preview.changes.slice(0, 200)" :key="change.id" class="border-t border-[color:rgba(0,0,0,0.05)]">
                  <td class="px-3 py-1.5 tabular-nums text-gray-500">{{ change.oldChapterNo ?? '—' }}</td>
                  <td class="px-3 py-1.5 tabular-nums text-gray-900">→ {{ change.newChapterNo }}</td>
                  <td class="truncate px-3 py-1.5 text-gray-600">{{ change.title }}</td>
                </tr>
                <tr v-if="!renumber.preview.changes.length">
                  <td colspan="3" class="px-3 py-6 text-center text-gray-400">无需修改</td>
                </tr>
              </tbody>
            </table>
          </div>
        </div>
      </div>
      <template #footer>
        <GButton @click="renumber.visible = false">取消</GButton>
        <GButton :loading="renumber.loading" @click="previewRenumber">预览</GButton>
        <GButton type="primary" :disabled="!renumber.preview?.changed" :loading="renumber.applying" @click="applyRenumber">应用</GButton>
      </template>
    </GDialog>

    <!-- 拆分预览 -->
    <GDialog v-model="split.visible" title="重新拆分目录" :width="dialogWidth('760px')">
      <div class="grid gap-3">
        <div v-if="split.loading" class="flex items-center justify-center py-10"><GSpin text="解析正文..." /></div>
        <template v-else-if="split.data">
          <div class="flex flex-wrap gap-x-4 gap-y-1 text-[12px] text-gray-600">
            <span>原章节：<b class="font-medium text-gray-900">{{ split.data.title }}</b></span>
            <span>正文 {{ (split.data.textLength || 0).toLocaleString() }} 字</span>
            <span>{{ split.data.message }}</span>
          </div>
          <GAlert v-if="!split.data.splittable" type="warning" title="无法拆分">{{ splitHint }}</GAlert>
          <div v-else class="max-h-[46vh] overflow-y-auto rounded shadow-border-light max-[768px]:max-h-[46dvh]">
            <table class="w-full table-fixed text-[13px]">
              <thead class="sticky top-0 bg-white text-left text-[12px] text-gray-500">
                <tr>
                  <th class="w-[44px] px-3 py-2 font-normal">#</th>
                  <th class="w-[180px] px-3 py-2 font-normal">新章标题</th>
                  <th class="w-[96px] px-3 py-2 font-normal">解析章号</th>
                  <th class="w-[76px] px-3 py-2 text-right font-normal">字数</th>
                  <th class="px-3 py-2 font-normal">正文开头</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="part in split.data.parts" :key="part.index" class="border-t border-[color:rgba(0,0,0,0.05)]">
                  <td class="px-3 py-1.5 tabular-nums text-gray-400">{{ part.index }}</td>
                  <td class="truncate px-3 py-1.5 text-gray-900">{{ part.title }}</td>
                  <td class="px-3 py-1.5 tabular-nums text-gray-500">{{ part.chapterNo ?? '—' }}</td>
                  <td class="px-3 py-1.5 text-right tabular-nums text-gray-500">{{ (part.words || 0).toLocaleString() }}</td>
                  <td class="truncate px-3 py-1.5 text-gray-500">{{ part.preview }}</td>
                </tr>
              </tbody>
            </table>
          </div>
          <p v-if="split.data.splittable" class="text-[12px] leading-5 text-gray-500">
            原章保留第一段（阅读进度不丢），其余各建一章；拆分后按目录顺序把全书章号重排为 1..N。
          </p>
        </template>
      </div>
      <template #footer>
        <GButton @click="split.visible = false">取消</GButton>
        <GButton type="primary" :disabled="!split.data?.splittable" :loading="split.applying" @click="applySplit">应用拆分</GButton>
      </template>
    </GDialog>

    <!-- 重复检测（需求 #2）：先看分组，再预演，最后确认删除 -->
    <GDialog v-model="dup.visible" title="目录重复检测" :width="dialogWidth('760px')">
      <div v-if="dup.loading" class="flex items-center justify-center py-10"><GSpin text="比对全书章节..." /></div>
      <div v-else class="grid gap-3">
        <div class="flex flex-wrap gap-4 text-[12px] text-gray-600">
          <span>重复分组 <b class="font-medium text-gray-900">{{ dup.groups.length }}</b> 组</span>
          <span>可删除 <b class="font-medium text-gray-900">{{ dupDuplicateCount }}</b> 章</span>
          <span v-if="dupCollectionGroups.length">合集 <b class="font-medium text-gray-900">{{ dupCollectionGroups.length }}</b> 个待切分</span>
          <span class="text-gray-500">UAA 优先。同名且短文覆盖率至少 80% 的双向最佳匹配可删除。疑似重复仅供核对。删除不可恢复，书签和进度转到保留章。</span>
        </div>
        <div v-if="dup.groups.length" class="max-h-[50vh] overflow-y-auto rounded shadow-border-light max-[768px]:max-h-[50dvh]">
          <table class="w-full table-fixed text-[13px]">
            <thead class="sticky top-0 bg-white text-left text-[12px] text-gray-500">
              <tr>
                <th class="w-[112px] px-3 py-2 font-normal">判定依据</th>
                <th class="px-3 py-2 font-normal">保留</th>
                <th class="px-3 py-2 font-normal">重复</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="group in dup.groups" :key="group.groupId" class="border-t border-[color:rgba(0,0,0,0.05)]">
                <td class="px-3 py-1.5 text-gray-500">
                  {{ dupReasonLabel(group.reason) }}
                  <span v-if="group.reason === 'title_coverage'" class="ml-1 tabular-nums text-gray-500">{{ (group.duplicates[0].coverage * 100).toFixed(1) }}%</span>
                  <span v-else-if="group.dice" class="ml-1 tabular-nums text-gray-400">{{ (group.dice * 100).toFixed(1) }}%</span>
                </td>
                <td class="truncate px-3 py-1.5 text-gray-900">
                  {{ dupRowKeep(group).title }}
                  <span v-if="dupRowKeep(group).site" class="ml-1 rounded bg-gray-100 px-1 text-[10px] text-gray-500">{{ dupRowKeep(group).site }}</span>
                </td>
                <td class="truncate px-3 py-1.5 text-gray-600">
                  <span v-if="group.reason === 'collection_span'" class="text-gray-400">含多章正文，切分后与单章对齐</span>
                  <span v-else class="truncate">{{ dupRowDups(group).map(item => item.title).join(' / ') }}</span>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
        <GEmpty v-else description="没有检测到重复章节" />
        <div v-if="dup.result" class="rounded bg-gray-50 px-3 py-2 text-[12px] text-gray-600">
          预计永久删除 {{ dup.result.merged }} 章
        </div>
        <div class="flex items-center justify-end gap-2">
          <GButton
            v-if="dupCollectionGroups.length"
            size="small"
            :loading="dup.running"
            @click="splitCollectionsInside"
          >切分 {{ dupCollectionGroups.length }} 个合集</GButton>
          <GButton size="small" :loading="dup.running" :disabled="!dupDuplicateCount" @click="runDedupe(true)">预览删除</GButton>
          <GButton
            size="small"
            type="primary"
            :loading="dup.running"
            :disabled="!dupDuplicateCount"
            @click="runDedupe(false)"
          >确认删除</GButton>
        </div>
      </div>
    </GDialog>

    <!-- 扫描结果 -->
    <GDialog v-model="scan.visible" title="可拆分的合并章节" :width="dialogWidth('680px')">
      <div v-if="scan.loading" class="flex items-center justify-center py-10"><GSpin text="扫描全书正文..." /></div>
      <div v-else class="grid gap-3">
        <div class="flex flex-wrap gap-4 text-[12px] text-gray-600">
          <span>扫描有正文的章节 <b class="font-medium text-gray-900">{{ scan.data?.scanned || 0 }}</b> 章</span>
          <span>可拆分 <b class="font-medium text-gray-900">{{ scan.data?.candidates || 0 }}</b> 章</span>
        </div>
        <div v-if="scan.data?.items?.length" class="max-h-[52vh] overflow-y-auto rounded shadow-border-light max-[768px]:max-h-[52dvh]">
          <table class="w-full table-fixed text-[13px]">
            <thead class="sticky top-0 bg-white text-left text-[12px] text-gray-500">
              <tr>
                <th class="w-[70px] px-3 py-2 font-normal">章号</th>
                <th class="px-3 py-2 font-normal">标题</th>
                <th class="w-[80px] px-3 py-2 font-normal">检出标题</th>
                <th class="w-[90px] px-3 py-2 text-right font-normal">正文长度</th>
                <th class="w-[76px] px-3 py-2"></th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="item in scan.data.items" :key="item.id" class="border-t border-[color:rgba(0,0,0,0.05)]">
                <td class="px-3 py-1.5 tabular-nums text-gray-500">{{ item.chapterNo ?? '—' }}</td>
                <td class="truncate px-3 py-1.5 text-gray-900">{{ item.title }}</td>
                <td class="px-3 py-1.5 tabular-nums text-gray-600">{{ item.detected }}</td>
                <td class="px-3 py-1.5 text-right tabular-nums text-gray-500">{{ (item.textLength || 0).toLocaleString() }}</td>
                <td class="px-3 py-1.5 text-right"><GButton size="small" @click="splitFromScan(item)">拆分</GButton></td>
              </tr>
            </tbody>
          </table>
        </div>
        <GEmpty v-else description="没有检测到可拆分的合并章节" />
      </div>
    </GDialog>

    <!-- 正文预览 -->
    <GDialog v-model="preview.visible" :title="`正文预览 · ${preview.title || ''}`" :width="dialogWidth('760px')">
      <div v-if="preview.loading" class="flex items-center justify-center py-10"><GSpin text="读取正文..." /></div>
      <div v-else class="grid gap-3">
        <div class="flex flex-wrap gap-4 text-[12px] text-gray-600">
          <span>状态：{{ preview.data?.contentState === 'PENDING' ? '未缓存' : '已缓存' }}</span>
          <span>字数：{{ (preview.data?.wordCount || 0).toLocaleString() }}</span>
          <span class="truncate">来源：{{ preview.data?.sourceUrl || '—' }}</span>
        </div>
        <div class="max-h-[56vh] overflow-y-auto whitespace-pre-wrap rounded bg-gray-50 px-4 py-3 text-[13px] leading-7 text-gray-700 max-[768px]:max-h-[56dvh]">
          {{ preview.data?.contentText || '（本章暂无正文）' }}
        </div>
      </div>
    </GDialog>
  </div>
</template>

<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useIsMobile } from '@/composables/useIsMobile'
import { confirmDialog } from '@/utils/confirm'
import { toast } from '@/utils/toast'
import LucideIcon from '@/components/LucideIcon'
import { GAlert, GButton, GDialog, GDrawer, GEmpty, GInput, GSelect, GSpin, GTag, GTextarea } from '@/components/ui'
import { novelsApi } from '@/api/crawler'
import { annotateVolumes } from '@/utils/chapterVolume'

const route = useRoute()
const router = useRouter()
const articleId = computed(() => Number(route.params.id))
const isMobile = useIsMobile()

const novel = ref(null)
const rows = ref([])
const keyword = ref('')
const stateFilter = ref('')
const page = ref(1)
const pageSize = 100
const drafts = ref({})
const loading = reactive({ page: false, saving: false })

const stateOptions = [
  { label: '已缓存', value: 'READY' },
  { label: '未缓存', value: 'PENDING' }
]
const renumberModes = [
  { label: '顺序重排 1..N', value: 'SEQUENTIAL' },
  { label: '按标题解析章号', value: 'TITLE' },
  { label: '整体偏移', value: 'OFFSET' }
]

const filtered = computed(() => {
  const key = keyword.value.trim().toLowerCase()
  return rows.value.filter(row => {
    if (stateFilter.value && row.contentState !== stateFilter.value) return false
    if (!key) return true
    return String(row.chapterNo ?? '').includes(key) || String(row.title || '').toLowerCase().includes(key)
  })
})
const pageCount = computed(() => Math.max(1, Math.ceil(filtered.value.length / pageSize)))
const pageRows = computed(() => filtered.value.slice((page.value - 1) * pageSize, page.value * pageSize))
// 分卷：worker 会把卷名并进该卷首章标题，编辑目录同样按卷分组展示
const volumeIndex = computed(() => annotateVolumes(filtered.value))
// 模板里用 volumeStart[row.id] / volumeOf[row.id] 取值，Map 不支持下标访问，转成普通对象
const volumeOf = computed(() => Object.fromEntries(volumeIndex.value.volumeOf))
const volumeStart = computed(() => Object.fromEntries(volumeIndex.value.volumeStart))
const volumeCounts = computed(() => {
  const counts = new Map()
  volumeIndex.value.volumeOf.forEach((label) => {
    counts.set(label, (counts.get(label) || 0) + 1)
  })
  return counts
})
const volumeChapterCount = (label) => volumeCounts.value.get(label) || 0

// 拖动排序：只调整被移动区间内的章号，区间外保持原号，避免一次拖动把全书编号全改掉
const dragId = ref(null)
const dragOverId = ref(null)
const onRowDragStart = (row, event) => {
  dragId.value = row.id
  dragOverId.value = null
  if (event?.dataTransfer) {
    event.dataTransfer.effectAllowed = 'move'
    event.dataTransfer.setData('text/plain', String(row.id))
  }
}
const onRowDragOver = (row) => {
  if (!dragId.value || dragId.value === row.id) return
  dragOverId.value = row.id
}
const onRowDragLeave = (row) => {
  if (dragOverId.value === row.id) dragOverId.value = null
}
const onRowDragEnd = () => {
  dragId.value = null
  dragOverId.value = null
}
const onRowDrop = (row) => {
  const fromId = dragId.value
  onRowDragEnd()
  if (!fromId || fromId === row.id) return
  reorderRows(fromId, row.id)
}

/**
 * 触屏没有 HTML5 dragstart：手机端用指针事件做「按住把手 → 拖到目标卡片松手」。
 * 桌面仍走原生 drag，避免和文本选择/点击冲突。
 */
const onGripPointerDown = (row, event) => {
  if (!isMobile.value || event.pointerType === 'mouse') return
  event.preventDefault()
  dragId.value = row.id
  const move = (ev) => {
    const el = document.elementFromPoint(ev.clientX, ev.clientY)?.closest('[data-row-id]')
    const overId = el ? Number(el.dataset.rowId) : null
    dragOverId.value = overId && overId !== row.id ? overId : null
  }
  const up = (ev) => {
    document.removeEventListener('pointermove', move)
    if (ev.type === 'pointercancel') {
      onRowDragEnd()
      return
    }
    const el = document.elementFromPoint(ev.clientX, ev.clientY)?.closest('[data-row-id]')
    const targetId = el ? Number(el.dataset.rowId) : null
    onRowDragEnd()
    if (targetId && targetId !== row.id) reorderRows(row.id, targetId)
  }
  document.addEventListener('pointermove', move)
  document.addEventListener('pointerup', up, { once: true })
  document.addEventListener('pointercancel', up, { once: true })
}

const reorderRows = (fromId, toId) => {
  const list = [...rows.value]
  const from = list.findIndex(item => item.id === fromId)
  const to = list.findIndex(item => item.id === toId)
  if (from < 0 || to < 0 || from === to) return
  const [moved] = list.splice(from, 1)
  list.splice(to, 0, moved)
  rows.value = list

  const start = Math.min(from, to)
  const end = Math.max(from, to)
  const range = list.slice(start, end + 1)
  const numbers = range
    .map(item => Number(rowNo(item)))
    .filter(value => Number.isFinite(value) && value > 0)
  const base = numbers.length ? Math.min(...numbers) : start + 1

  const next = { ...drafts.value }
  range.forEach((item, index) => {
    const chapterNo = base + index
    const current = next[item.id] || { chapterNo: item.chapterNo, title: item.title }
    next[item.id] = { ...current, chapterNo }
    if (next[item.id].chapterNo === item.chapterNo && next[item.id].title === item.title) {
      delete next[item.id]
    }
  })
  drafts.value = next
  const movedNo = next[moved.id]?.chapterNo ?? rowNo(moved)
  toast.info(`已移动《${moved.title || moved.id}》到第 ${start + 1} 位，新章号 ${movedNo}，记得保存修改`)
}
const dirtyCount = computed(() => Object.keys(drafts.value).length)
const pendingCount = computed(() => rows.value.filter(row => row.contentState === 'PENDING').length)
const totalWords = computed(() => rows.value.reduce((sum, row) => sum + (Number(row.wordCount) || 0), 0))

const dialogWidth = width => (isMobile.value ? 'calc(100vw - 32px)' : width)
const checkedIds = ref([])
const deleting = ref(false)
const selectedRows = computed(() => pageRows.value.filter(row => checkedIds.value.includes(row.id)))
const allChecked = computed(() => pageRows.value.length > 0 && selectedRows.value.length === pageRows.value.length)
const togglePage = checked => { checkedIds.value = checked ? pageRows.value.map(row => row.id) : [] }
const resetPage = () => { checkedIds.value = []; page.value = 1 }
const goPrevPage = () => { checkedIds.value = []; if (page.value > 1) page.value -= 1 }
const goNextPage = () => { checkedIds.value = []; if (page.value < pageCount.value) page.value += 1 }

const rowNo = row => {
  const draft = drafts.value[row.id]
  return draft && draft.chapterNo !== undefined ? draft.chapterNo : row.chapterNo
}
const rowTitle = row => {
  const draft = drafts.value[row.id]
  return draft && draft.title !== undefined ? draft.title : row.title
}
const setDraft = (row, patch) => {
  const current = drafts.value[row.id] || { chapterNo: row.chapterNo, title: row.title }
  const next = { ...current, ...patch }
  if (next.chapterNo === row.chapterNo && next.title === row.title) {
    const clone = { ...drafts.value }
    delete clone[row.id]
    drafts.value = clone
    return
  }
  drafts.value = { ...drafts.value, [row.id]: next }
}
const onDraftNo = (row, value) => setDraft(row, { chapterNo: value === '' ? null : Number(value) })
const onDraftTitle = (row, value) => setDraft(row, { title: value })

const loadAll = async () => {
  if (!Number.isFinite(articleId.value)) return
  loading.page = true
  try {
    const [detailRes, chaptersRes] = await Promise.all([
      novelsApi.detail(articleId.value),
      novelsApi.chapterManage(articleId.value)
    ])
    if (detailRes.success) novel.value = detailRes.data
    if (!chaptersRes.success) throw new Error(chaptersRes.message || '获取章节失败')
    checkedIds.value = []
    rows.value = chaptersRes.data || []
    drafts.value = {}
    page.value = Math.min(page.value, pageCount.value)
  } catch (error) {
    toast.error(error.message || '加载章节失败')
  } finally {
    loading.page = false
  }
}

const deleteRows = async targets => {
  if (deleting.value || loading.saving || loading.page || !targets.length) return
  const id = articleId.value
  const ids = targets.map(row => row.id)
  const names = targets.slice(0, 3).map(row => '《' + row.title + '》').join('、')
  const label = names + (ids.length > 3 ? '等 ' + ids.length + ' 章' : '')
  const progress = ids.length === rows.value.length
    ? '这将清空本书目录和阅读进度，保留书籍。'
    : '受影响的阅读进度将移至下一章，没有下一章时移至上一章。'
  deleting.value = true
  try {
    await confirmDialog('永久删除' + label + '的目录条目、正文和关联书签？' + progress +
      '操作无法撤销，重新采集可能补回章节。', '确认删除章节')
    if (articleId.value !== id) return
    const res = await novelsApi.deleteChapters(id, ids)
    if (!res.success) throw new Error(res.message || '删除章节失败')
    if (articleId.value !== id) return
    const removed = new Set(ids)
    rows.value = rows.value.filter(row => !removed.has(row.id))
    for (const key of ids) delete drafts.value[key]
    checkedIds.value = []
    page.value = Math.min(page.value, pageCount.value)
    toast.success('已删除 ' + res.data.deleted + ' 章')
  } catch (error) {
    if (error !== 'cancel' && error !== 'close') toast.error(error?.response?.data?.message || error?.message || '删除章节失败')
  } finally {
    deleting.value = false
  }
}

const saveChanges = async () => {
  const entries = Object.entries(drafts.value)
  if (!entries.length) return
  loading.saving = true
  let saved = 0
  try {
    for (const [id, draft] of entries) {
      const row = rows.value.find(item => item.id === Number(id))
      if (!row) continue
      const payload = {}
      if (draft.chapterNo !== row.chapterNo) payload.chapterNo = draft.chapterNo
      if (draft.title !== row.title) payload.title = draft.title
      if (!Object.keys(payload).length) continue
      const res = await novelsApi.updateChapter(articleId.value, Number(id), payload)
      if (!res.success) throw new Error(res.message || '保存失败')
      saved += 1
    }
    await loadAll()
    if (saved) toast.success(`已保存 ${saved} 章的修改`)
  } catch (error) {
    toast.error(error.message || '保存失败')
  } finally {
    loading.saving = false
  }
}

// ---------------------------------------------------------------- 单章编辑
const edit = reactive({
  visible: false,
  row: null,
  loading: false,
  saving: false,
  form: { chapterNo: null, title: '', sourceId: '', sourceUrl: '', contentText: '' },
  origin: null
})

const openEdit = async row => {
  edit.row = row
  edit.visible = true
  edit.loading = true
  edit.form = {
    chapterNo: row.chapterNo,
    title: row.title || '',
    sourceId: row.sourceId || '',
    sourceUrl: row.sourceUrl || '',
    contentText: ''
  }
  edit.origin = null
  try {
    const res = await novelsApi.chapter(articleId.value, row.id, { applyContentRules: false })
    if (!res.success) throw new Error(res.message || '读取正文失败')
    edit.form.contentText = res.data?.contentText || ''
    edit.origin = { ...edit.form }
  } catch (error) {
    toast.error(error.message || '读取正文失败')
  } finally {
    edit.loading = false
  }
}

const saveEdit = async () => {
  if (!edit.row || !edit.origin) return
  const payload = {}
  const chapterNo = edit.form.chapterNo === '' || edit.form.chapterNo === null ? null : Number(edit.form.chapterNo)
  if (chapterNo !== edit.origin.chapterNo) payload.chapterNo = chapterNo
  if (edit.form.title !== edit.origin.title) payload.title = edit.form.title
  if (edit.form.sourceId !== edit.origin.sourceId) payload.sourceId = edit.form.sourceId
  if (edit.form.sourceUrl !== edit.origin.sourceUrl) payload.sourceUrl = edit.form.sourceUrl
  if (edit.form.contentText !== edit.origin.contentText) payload.contentText = edit.form.contentText
  if (!Object.keys(payload).length) {
    edit.visible = false
    toast.info('没有改动')
    return
  }
  edit.saving = true
  try {
    const res = await novelsApi.updateChapter(articleId.value, edit.row.id, payload)
    if (!res.success) throw new Error(res.message || '保存失败')
    if (res.data) {
      rows.value = rows.value.map(item => (item.id === res.data.id ? { ...item, ...res.data } : item))
    }
    edit.visible = false
    toast.success('已保存')
  } catch (error) {
    toast.error(error.message || '保存失败')
  } finally {
    edit.saving = false
  }
}

// ---------------------------------------------------------------- 批量重编号
const renumber = reactive({
  visible: false,
  mode: 'SEQUENTIAL',
  start: 1,
  delta: 0,
  loading: false,
  applying: false,
  preview: null
})
const renumberHint = computed(() => {
  if (renumber.mode === 'TITLE') return '按标题里的「第N章 / 第N回 / 第N卷」重新赋章号，解析不出的章节保留原号。'
  if (renumber.mode === 'OFFSET') return '在现有章号上整体加减，最小为 0。'
  return '按当前章号顺序重排成连续章号，用于合并或拆分后把目录拉直。'
})
const openRenumber = () => {
  renumber.preview = null
  renumber.visible = true
}
const renumberBody = () => {
  if (renumber.mode === 'OFFSET') return { mode: renumber.mode, delta: Number(renumber.delta) || 0 }
  if (renumber.mode === 'TITLE') return { mode: renumber.mode }
  return { mode: renumber.mode, start: Number(renumber.start) || 1 }
}
const previewRenumber = async () => {
  renumber.loading = true
  try {
    const res = await novelsApi.renumberChapters(articleId.value, renumberBody(), true)
    if (!res.success) throw new Error(res.message || '预览失败')
    renumber.preview = res.data
  } catch (error) {
    toast.error(error.message || '预览失败')
  } finally {
    renumber.loading = false
  }
}
const applyRenumber = async () => {
  renumber.applying = true
  try {
    const res = await novelsApi.renumberChapters(articleId.value, renumberBody(), false)
    if (!res.success) throw new Error(res.message || '重编号失败')
    await loadAll()
    renumber.visible = false
    toast.success(`已重编号 ${res.data?.changed ?? 0} 章`)
  } catch (error) {
    toast.error(error.message || '重编号失败')
  } finally {
    renumber.applying = false
  }
}

// ---------------------------------------------------------------- 拆分
const split = reactive({ visible: false, row: null, data: null, loading: false, applying: false })
const splitHint = '未检测到章节标题。可以先用「编辑」修正本章正文，或在阅读页读完本章产生正文后再拆分。'
const openSplit = async row => {
  split.row = row
  split.data = null
  split.visible = true
  split.loading = true
  try {
    const res = await novelsApi.previewChapterSplit(articleId.value, row.id)
    if (!res.success) throw new Error(res.message || '拆分预览失败')
    split.data = res.data
  } catch (error) {
    toast.error(error.message || '拆分预览失败')
  } finally {
    split.loading = false
  }
}
const applySplit = async () => {
  if (!split.row) return
  split.applying = true
  try {
    const res = await novelsApi.splitChapter(articleId.value, split.row.id, { renumber: true })
    if (!res.success) throw new Error(res.message || '拆分失败')
    await loadAll()
    split.visible = false
    toast.success(`已拆分为 ${(res.data?.created ?? 0) + 1} 章`)
  } catch (error) {
    toast.error(error.message || '拆分失败')
  } finally {
    split.applying = false
  }
}

// ---------------------------------------------------------------- 重复检测（需求 #2）
const dup = reactive({
  visible: false, loading: false, running: false, groups: [], result: null,
})
// 同名但缺少正文证据的分组只提示。
const dupMergeableGroups = computed(() => dup.groups.filter(
  group => ['content_dice', 'title_coverage', 'content_hash'].includes(group.reason)))

/** 组内所有成员（保留方 + 重复方），带来源站点。 */
const dupMembers = group => ([
  { id: group.keepId, title: group.keepTitle || `#${group.keepId}`, site: group.keepSite || '' },
  ...(group.duplicates || []).map(item => ({ id: item.id, title: item.title, site: item.sourceSite || '' }))
])

const dupRowKeep = group => dupMembers(group)[0]
const dupRowDups = group => dupMembers(group).slice(1)
const dupMergePairs = computed(() => {
  const targets = new Map()
  for (const group of dupMergeableGroups.value) {
    for (const { id } of group.duplicates) {
      if (!targets.has(id)) targets.set(id, { keepId: group.keepId, duplicateId: id })
    }
  }
  return [...targets.values()]
})
const dupDuplicateCount = computed(() => dupMergePairs.value.length)

const dupReasonLabel = reason => ({
  content_dice: '正文相似',
  content_hash: '正文相同',
  title_coverage: '同名 · 短文覆盖',
  title_key: '疑似重复（仅提示）',
  collection_span: '合集章（待切分）'
}[reason] || reason)

// 合集章：单章判重覆盖不到「1-6章」这种把多章并成一行的行，单独提示切分
const dupCollectionGroups = computed(() => dup.groups.filter(group => group.reason === 'collection_span'))

// 切分合集：把「1-6章」拆成与单章对齐的段，再重新扫描重复
const splitCollectionsInside = async () => {
  dup.running = true
  try {
    const res = await novelsApi.splitCollections(articleId.value, false)
    if (!res.success) throw new Error(res.message || '切分合集失败')
    const data = res.data || {}
    toast.success(`已切分 ${data.collections ?? 0} 个合集，新增 ${data.created ?? 0} 章，追加 ${data.appendedChars ?? 0} 字`)
    await openDuplicates()
  } catch (error) {
    toast.error(error.message || '切分合集失败')
  } finally {
    dup.running = false
  }
}

const openDuplicates = async () => {
  dup.visible = true
  dup.loading = true
  dup.groups = []
  dup.result = null
  try {
    const res = await novelsApi.findChapterDuplicates(articleId.value)
    if (!res.success) throw new Error(res.message || '检测失败')
    dup.groups = res.data || []
  } catch (error) {
    toast.error(error.message || '检测失败')
  } finally {
    dup.loading = false
  }
}

const runDedupe = async dryRun => {
  if (!dupMergePairs.value.length) {
    toast.warning('没有可删除的重复章节')
    return
  }
  dup.running = true
  try {
    if (!dryRun) {
      try {
        await confirmDialog('将永久删除 ' + dupDuplicateCount.value + ' 个重复章节，UAA 优先。此操作无法撤销。', '确认删除')
      } catch { return }
    }
    const res = await novelsApi.mergeChapterDuplicates(articleId.value, dupMergePairs.value, dryRun)
    if (!res.success) throw new Error(res.message || '合并失败')
    dup.result = res.data
    if (!dryRun) {
      toast.success('已删除 ' + res.data.deleted + ' 个重复章')
      dup.visible = false
      await loadAll()
    }
  } catch (error) {
    toast.error(error.message || '合并失败')
  } finally {
    dup.running = false
  }
}

// ---------------------------------------------------------------- 扫描
const scan = reactive({ visible: false, loading: false, data: null })
const openScan = async () => {
  scan.visible = true
  scan.loading = true
  scan.data = null
  try {
    const res = await novelsApi.scanSplittableChapters(articleId.value)
    if (!res.success) throw new Error(res.message || '扫描失败')
    scan.data = res.data
  } catch (error) {
    toast.error(error.message || '扫描失败')
  } finally {
    scan.loading = false
  }
}
const splitFromScan = item => {
  const row = rows.value.find(entry => entry.id === item.id)
  scan.visible = false
  if (row) openSplit(row)
}

// ---------------------------------------------------------------- 预览
const preview = reactive({ visible: false, loading: false, title: '', data: null })
const openPreview = async row => {
  preview.title = row.title
  preview.data = null
  preview.visible = true
  preview.loading = true
  try {
    const res = await novelsApi.chapter(articleId.value, row.id, { applyContentRules: false })
    if (!res.success) throw new Error(res.message || '读取正文失败')
    preview.data = res.data
  } catch (error) {
    toast.error(error.message || '读取正文失败')
  } finally {
    preview.loading = false
  }
}

// 显式返回与系统返回同语义：先关最上层面板，面板全关后才退路由（交互规范 §5.2）
const closeTopPanel = () => {
  const panels = [preview, split, renumber, scan, dup, edit]
  const top = panels.find(panel => panel.visible)
  if (!top) return false
  top.visible = false
  return true
}
const goBack = () => {
  if (closeTopPanel()) return
  router.push({ name: 'NovelLibrary' })
}
const openReader = () => router.push({ name: 'NovelReader', params: { id: articleId.value } })

onMounted(loadAll)
</script>
