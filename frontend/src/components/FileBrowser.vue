<template>
  <div ref="rootRef" class="file-browser flex flex-col h-full bg-white rounded-md shadow-card overflow-hidden"
       @dragover.prevent
       @drop.prevent="onDropContainer">

    <!-- Modern Browser Header -->
    <div class="flex flex-row items-center flex-wrap gap-2 px-4 py-3 bg-gray-50 shadow-[0_1px_0_0_rgba(0,0,0,0.08)] max-md:px-3 max-md:py-2">
      <!-- Breadcrumb Navigation -->
      <div class="flex items-center gap-3 min-h-[32px] flex-1 min-w-[200px]">
        <button
          type="button"
          class="flex items-center justify-center w-8 h-8 rounded-full bg-white shadow-border-light text-gray-900 transition-colors hover:bg-gray-900 hover:text-white shrink-0"
          title="返回根目录"
          @click="navigateToRoot"
        >
          <HomeFilled :size="15" />
        </button>
        <div class="hidden-xs-only flex items-center flex-1 min-w-0 overflow-x-auto text-sm">
          <template v-for="(item, index) in pathSegments" :key="index">
            <span v-if="index > 0" class="text-gray-400 mx-1 shrink-0 select-none">/</span>
            <span
              class="cursor-pointer px-1.5 py-0.5 rounded-sm font-medium whitespace-nowrap transition-colors"
              :class="index === pathSegments.length - 1 ? 'text-gray-900 font-semibold' : 'text-gray-500 hover:text-link'"
              @click="navigateToIndex(index)"
              @dragover.prevent
              @drop.stop="onDropOnPath($event, item)"
            >
              {{ item.name }}
            </span>
          </template>
        </div>
        <div class="hidden-sm-and-up flex items-center gap-2 flex-1 min-w-0">
          <Folder :size="16" class="text-link shrink-0" />
          <span class="text-[15px] font-semibold text-gray-900 truncate">{{ currentPathName }}</span>
        </div>
      </div>

      <!-- Action Buttons Bar -->
      <div class="flex items-center gap-2 flex-wrap max-md:w-full">
        <!-- View Mode Toggle -->
        <div class="hidden-xs-only flex rounded shadow-border-light overflow-hidden bg-white">
          <button
            type="button"
            class="flex items-center justify-center w-9 h-9 transition-colors max-[768px]:min-w-11 max-[768px]:min-h-11"
            :class="viewMode === 'list' ? 'bg-gray-900 text-white' : 'text-gray-600 hover:bg-gray-50'"
            title="列表视图"
            aria-label="列表视图"
            @click="viewMode = 'list'; userPickedView = true"
          >
            <Menu :size="15" />
          </button>
          <button
            type="button"
            class="flex items-center justify-center w-9 h-9 transition-colors max-[768px]:min-w-11 max-[768px]:min-h-11"
            :class="viewMode === 'grid' ? 'bg-gray-900 text-white' : 'text-gray-600 hover:bg-gray-50'"
            title="网格视图"
            aria-label="网格视图"
            @click="viewMode = 'grid'; userPickedView = true"
          >
            <GridIcon :size="15" />
          </button>
        </div>

        <!-- Rename Actions -->
        <div class="hidden-xs-only">
          <GButton @click="openRollbackDialog">
            <RefreshLeft :size="14" class="mr-1" />
            <span>回滚</span>
          </GButton>
        </div>

        <!-- 页面级操作 ⋯（与行级文件操作语义分离） -->
        <GDropdown class="hidden-sm-and-up" :items="mobileMenuItems" placement="bottom-end" @command="triggerAction">
          <template #trigger>
            <button
              type="button"
              class="flex items-center justify-center w-9 h-9 rounded-full bg-white shadow-border-light text-gray-600 transition-colors hover:bg-gray-50 max-[768px]:min-w-11 max-[768px]:min-h-11"
              aria-label="页面操作"
            >
              <More :size="16" />
            </button>
          </template>
        </GDropdown>

        <!-- Search Input -->
        <div class="relative flex-1 min-w-[200px] max-w-[320px] max-md:max-w-none max-md:order-first max-md:w-full [&_input]:pl-8">
          <Search :size="14" class="absolute left-3 top-1/2 -translate-y-1/2 text-gray-400 pointer-events-none z-10" />
          <GInput
            v-model="searchKeyword"
            placeholder="搜索文件..."
            clearable
            @enter="handleSearch"
          />
        </div>

        <div v-if="showCloudFilter" class="inline-flex items-center gap-2">
          <GSelect
            v-model="filterType"
            clearable
            placeholder="类型"
            class="w-[120px]"
            :options="filterTypeOptions"
            @change="applyFilter"
          />
          <GInput
            v-model="filterSuffix"
            clearable
            placeholder="后缀，如: mkv,mp4"
            class="w-[160px]"
            @enter="applyFilter"
          />
          <GButton v-if="filterType || filterSuffix" type="text" @click="clearFilter">清除</GButton>
        </div>

        <!-- Utility Buttons -->
        <div class="flex gap-2">
          <button
            type="button"
            class="flex items-center justify-center w-9 h-9 rounded-full bg-white shadow-border-light text-gray-600 transition-colors hover:bg-gray-900 hover:text-white"
            title="刷新"
            @click="mode === 'cloud' ? refreshCloud(true) : refresh()"
          >
            <Refresh :size="15" />
          </button>
          <button
            v-if="mode === 'cloud'"
            type="button"
            class="flex items-center justify-center w-9 h-9 rounded-full bg-white shadow-border-light text-gray-600 transition-colors hover:bg-gray-900 hover:text-white disabled:opacity-50 disabled:cursor-not-allowed"
            title="上传文件"
            :disabled="uploading"
            @click="triggerUpload"
          >
            <Upload :size="15" :class="{ 'animate-spin': uploading }" />
          </button>
          <button
            v-if="mode === 'local'"
            type="button"
            class="hidden-xs-only flex items-center justify-center w-9 h-9 rounded-full bg-white shadow-border-light text-gray-600 transition-colors hover:bg-gray-900 hover:text-white"
            title="新建文件夹"
            @click="showMkdir"
          >
            <FolderAdd :size="15" />
          </button>
          <button
            v-if="mode === 'local' && currentPath && currentPath !== 'root'"
            type="button"
            class="hidden-xs-only flex items-center justify-center w-9 h-9 rounded-full bg-white shadow-border-light text-gray-600 transition-colors hover:bg-gray-900 hover:text-white"
            title="提取当前目录视频文件"
            @click="triggerAction('extract-videos-current')"
          >
            <VideoPlay :size="15" />
          </button>
        </div>
      </div>
    </div>

    <input
      ref="uploadInputRef"
      type="file"
      multiple
      style="display: none"
      @change="handleUploadChange"
    />

    <!-- File List -->
    <div
      class="relative flex-1 w-full overflow-hidden select-none bg-white"
      ref="tableContainer"
      @mousedown="handleContainerMouseDown"
      @scroll.passive="onRowPointerCancel"
    >
      <template v-if="viewMode === 'list'">
        <div class="h-full overflow-auto">
          <table class="w-full border-collapse">
            <thead class="fb-thead sticky top-0 z-10">
              <tr class="bg-gray-50 shadow-[0_1px_0_0_rgba(0,0,0,0.08)]">
                <th class="w-10 px-3 py-2.5">
                  <span class="fb-checkbox inline-flex" @click.stop @mousedown.stop>
                    <GCheckbox
                      :model-value="isAllSelected"
                      :indeterminate="isSomeSelected"
                      @update:model-value="toggleSelectAll"
                    />
                  </span>
                </th>
                <th
                  class="px-3 py-2.5 text-left text-[11px] uppercase tracking-wider font-semibold text-gray-500 whitespace-nowrap cursor-pointer select-none hover:text-gray-900 min-w-[200px]"
                  @click="toggleSortCol('name')"
                >
                  <span class="inline-flex items-center gap-1">
                    名称
                    <ArrowUp v-if="sortField === 'name' && sortOrder === 'asc'" :size="12" class="text-link" />
                    <ArrowDown v-else-if="sortField === 'name' && sortOrder === 'desc'" :size="12" class="text-link" />
                    <ArrowUpDown v-else :size="12" class="text-gray-400" />
                  </span>
                </th>
                <th
                  class="w-[100px] px-3 py-2.5 text-left text-[11px] uppercase tracking-wider font-semibold text-gray-500 whitespace-nowrap cursor-pointer select-none hover:text-gray-900"
                  @click="toggleSortCol('size')"
                >
                  <span class="inline-flex items-center gap-1">
                    大小
                    <ArrowUp v-if="sortField === 'size' && sortOrder === 'asc'" :size="12" class="text-link" />
                    <ArrowDown v-else-if="sortField === 'size' && sortOrder === 'desc'" :size="12" class="text-link" />
                    <ArrowUpDown v-else :size="12" class="text-gray-400" />
                  </span>
                </th>
                <th
                  class="w-[160px] px-3 py-2.5 text-left text-[11px] uppercase tracking-wider font-semibold text-gray-500 whitespace-nowrap cursor-pointer select-none hover:text-gray-900"
                  @click="toggleSortCol('updated')"
                >
                  <span class="inline-flex items-center gap-1">
                    修改时间
                    <ArrowUp v-if="sortField === 'updated' && sortOrder === 'asc'" :size="12" class="text-link" />
                    <ArrowDown v-else-if="sortField === 'updated' && sortOrder === 'desc'" :size="12" class="text-link" />
                    <ArrowUpDown v-else :size="12" class="text-gray-400" />
                  </span>
                </th>
                <th class="w-[100px] px-3 py-2.5 text-left text-[11px] uppercase tracking-wider font-semibold text-gray-500 whitespace-nowrap">操作</th>
              </tr>
            </thead>
            <tbody class="divide-y divide-gray-100">
              <tr
                v-for="(row, rowIndex) in fileList"
                :key="row.id"
                class="fb-row transition-colors"
                :class="[tableRowClassName({ row, rowIndex }), isSelected(row) ? 'bg-info-light/60' : 'hover:bg-gray-50']"
                data-longpress-select
                @click="handleRowClick(row, null, $event)"
                @dblclick="handleDoubleClick(row)"
                @contextmenu="handleContextMenu(row, null, $event)"
                @pointerdown="onRowPointerDown($event, row)"
                @pointermove="onRowPointerMove"
                @pointerup="onRowPointerUp"
                @pointercancel="onRowPointerCancel"
              >
                <td class="px-3 py-2.5">
                  <span class="fb-checkbox inline-flex" @click.stop @mousedown.stop>
                    <GCheckbox
                      :model-value="isSelected(row)"
                      @update:model-value="toggleRowSelected(row)"
                    />
                  </span>
                </td>
                <td class="px-3 py-2.5">
                  <div class="file-name-cell flex items-center cursor-pointer"
                       draggable="true"
                       @dragstart="onDragStart($event, row)"
                       @drop.stop="onDropOnRow($event, row)"
                       @click="handleFileClick(row)">
                    <component :is="getFileIcon(row)" :size="18" class="text-warning mr-2 shrink-0" />
                    <span v-if="!row.renaming" class="text-sm font-medium text-gray-900 truncate">{{ row.name }}</span>
                    <span v-else class="fb-rename-input flex-1" @click.stop @mousedown.stop>
                      <GInput
                        v-model="row.renameValue"
                        size="small"
                        ref="renameInput"
                        @blur="finishRename(row)"
                        @enter="finishRename(row)"
                      />
                    </span>
                    <span v-if="row.isDir && isMobile" class="ml-auto" @click.stop>
                      <GButton size="small" type="text" @click="handleDoubleClick(row)">进入</GButton>
                    </span>
                  </div>
                </td>
                <td class="px-3 py-2.5 text-sm text-gray-600">{{ formatSize(row) }}</td>
                <td class="px-3 py-2.5 text-sm text-gray-600">{{ formatDate(row) }}</td>
                <td class="px-3 py-2.5">
                  <!-- 行尾常显 ⋯：手机端文件操作的唯一可靠入口（交互规范 §2.2） -->
                  <GDropdown
                    class="hidden max-[768px]:block"
                    :items="fileActions"
                    placement="bottom-end"
                    @click.stop
                    @pointerdown.stop="setActiveRow(row)"
                    @focusin="setActiveRow(row)"
                    @command="command => { setActiveRow(row); triggerAction(command) }"
                  >
                    <template #trigger>
                      <button
                        type="button"
                        class="flex h-11 w-11 items-center justify-center rounded text-gray-600 transition-colors hover:bg-gray-50 active:bg-gray-50"
                        aria-label="文件操作"
                      >
                        <More :size="16" />
                      </button>
                    </template>
                  </GDropdown>
                </td>
              </tr>
            </tbody>
          </table>
          <div v-if="!loading && fileList.length === 0" class="py-12">
            <GEmpty description="暂无文件" />
          </div>
        </div>
      </template>

      <template v-else>
        <div class="h-full overflow-y-auto p-4 bg-white max-md:p-3">
          <div v-if="fileList.length === 0" class="h-full flex items-center justify-center">
            <GEmpty description="暂无文件" />
          </div>
          <div v-else class="grid content-start pb-5 gap-4 max-md:gap-2 grid-cols-[repeat(auto-fill,minmax(140px,1fr))] max-md:grid-cols-[repeat(auto-fill,minmax(100px,1fr))]">
            <div
              v-for="file in fileList"
              :key="file.id"
              class="file-card group relative flex flex-col items-center p-4 max-md:p-3 rounded-lg cursor-pointer transition-all bg-white h-[160px] max-md:h-[130px] select-none border"
              :class="isSelected(file) ? 'border-link bg-info-light/60' : 'border-transparent hover:bg-gray-50 hover:shadow-card'"
              @click.exact="handleGridClick(file, false, false)"
              @click.ctrl.exact="handleGridClick(file, true, false)"
              @click.shift.exact="handleGridClick(file, false, true)"
              @dblclick="handleDoubleClick(file)"
              @contextmenu.prevent="handleContextMenu(file, null, $event)"
              @pointerdown="onRowPointerDown($event, file)"
              @pointermove="onRowPointerMove"
              @pointerup="onRowPointerUp"
              @pointercancel="onRowPointerCancel"
              data-longpress-select
              draggable="true"
              @dragstart="onDragStart($event, file)"
              @drop.stop="onDropOnRow($event, file)"
            >
              <div class="w-16 h-16 max-md:w-12 max-md:h-12 mb-3 max-md:mb-2 flex items-center justify-center shrink-0">
                <component :is="getFileIcon(file)" :size="48" class="text-gray-500 max-md:w-10 max-md:h-10" />
              </div>
              <div class="w-full text-center flex-1 flex flex-col min-w-0">
                <div class="w-full mb-1 flex justify-center items-start flex-1">
                  <span
                    v-if="!file.renaming"
                    class="text-[15px] max-md:text-[13px] leading-snug overflow-hidden line-clamp-2 break-all"
                    :class="isSelected(file) ? 'text-link font-semibold' : 'text-gray-900 group-hover:text-link'"
                    :title="file.name"
                  >{{ file.name }}</span>
                  <span v-else class="fb-rename-input w-full" @click.stop @mousedown.stop>
                    <GInput
                      v-model="file.renameValue"
                      size="small"
                      ref="renameInput"
                      @blur="finishRename(file)"
                      @enter="finishRename(file)"
                    />
                  </span>
                </div>
                <div class="text-xs text-gray-500 mt-auto" v-if="!file.isDir">
                  {{ formatSize(file) }}
                </div>
              </div>
              <div v-if="isSelected(file)" class="absolute top-2 right-2 w-5 h-5 bg-link rounded-full flex items-center justify-center text-white max-[768px]:left-2 max-[768px]:right-auto">
                <Check :size="12" :stroke-width="3" />
              </div>
              <!-- 卡片行尾 ⋯：与右键菜单共用 fileActions -->
              <!-- 定位 class 必须挂在包裹层：GDropdown 根节点自带 relative，直接在组件上加 absolute 会被 relative 覆盖，导致按钮掉进正常流、面板锚点错位 -->
              <span class="hidden max-[768px]:block absolute top-1 right-1">
                <GDropdown
                  :items="fileActions"
                  placement="bottom-end"
                  @click.stop
                  @pointerdown.stop="setActiveRow(file)"
                  @focusin="setActiveRow(file)"
                  @command="command => { setActiveRow(file); triggerAction(command) }"
                >
                  <template #trigger>
                    <button
                      type="button"
                      class="flex h-11 w-11 items-center justify-center rounded text-gray-600 transition-colors active:bg-gray-50"
                      aria-label="文件操作"
                    >
                      <More :size="16" />
                    </button>
                  </template>
                </GDropdown>
              </span>
            </div>
          </div>
        </div>
      </template>

      <!-- Loading Overlay -->
      <div v-if="loading" class="absolute inset-0 z-20 flex items-center justify-center bg-white/70">
        <GSpin text="加载中..." />
      </div>

      <!-- Selection Box -->
      <div
        v-show="selectionBox.visible"
        class="absolute border border-link bg-info-light/60 z-[9999] pointer-events-none rounded-sm"
        :style="{
          left: selectionBox.left + 'px',
          top: selectionBox.top + 'px',
          width: selectionBox.width + 'px',
          height: selectionBox.height + 'px'
        }"
      ></div>
    </div>

    <!-- Pagination -->
    <div class="px-4 py-3 bg-gray-50 shadow-[0_-1px_0_0_rgba(0,0,0,0.08)] flex justify-center" v-if="totalFiles > 0">
      <GPagination
        v-model="currentPage"
        v-model:page-size="pageSize"
        :total="totalFiles"
        @change="handlePageChange"
      />
    </div>

    <!-- Context Menu -->
    <div
      v-show="contextMenuVisible"
      ref="contextMenuRef"
      :style="{ left: menuLeft + 'px', top: menuTop + 'px' }"
      class="context-menu fixed bg-white shadow-elevated rounded-md py-2 z-[2000] min-w-[160px] max-w-[250px] max-[768px]:min-w-[184px] max-[768px]:max-w-[calc(100vw-16px)]"
    >
      <div
        v-for="(item, index) in fileActions"
        :key="item.command + '-' + index"
        class="px-5 py-2.5 text-sm whitespace-nowrap select-none transition-colors max-[768px]:min-h-11 max-[768px]:flex max-[768px]:items-center"
        :class="[
          item.divided && index > 0 ? 'mt-1 pt-2 shadow-[0_-1px_0_0_rgba(0,0,0,0.06)]' : '',
          item.danger ? 'text-danger-text cursor-pointer hover:bg-danger-light' : '',
          !item.danger && item.disabled ? 'text-gray-400 cursor-not-allowed opacity-50' : '',
          !item.danger && !item.disabled ? 'text-gray-600 cursor-pointer hover:bg-info-light/60 hover:text-link' : ''
        ]"
        @click="triggerAction(item.command)"
      >
        {{ item.label }}
      </div>
    </div>

    <!-- Move To Dialog -->
    <MoveDialog
      v-model="moveDialogVisible"
      :mode="props.mode"
      :custom-api="props.customApi"
      :files="selection.length ? selection : (activeRow ? [activeRow] : [])"
      @confirm="handleMoveConfirm"
    />

    <!-- 批量重命名对话框 -->
    <BatchRenameDialog
      v-model="batchRenameVisible"
      :mode="props.mode"
      :files="selection.length ? selection : (activeRow ? [activeRow] : [])"
      @confirm="handleBatchRenameConfirm"
    />
    <RollbackDialog
      v-model="rollbackDialogVisible"
      :mode="props.mode"
      @confirm="handleRollbackConfirm"
    />

    <!-- 提取视频文件对话框 -->
    <GDialog v-model="extractVideoVisible" title="提取视频文件" width="480px" :close-on-overlay="false">
      <div class="mb-4">
        <p class="text-sm text-gray-600">将递归扫描以下目录中的所有视频文件，移动到该目录根层并重命名为所在文件夹名：</p>
        <GTag class="mt-2 max-w-full overflow-hidden text-ellipsis" :title="extractVideoPath" type="info">
          {{ extractVideoPath }}
        </GTag>
      </div>
      <div>
        <label class="g-label">删除空目录</label>
        <div class="flex items-center">
          <GSwitch v-model="extractDeleteEmptyDirs" />
          <span class="text-sm text-gray-500 ml-2">提取后自动删除变空的子目录</span>
        </div>
      </div>
      <template #footer>
        <GButton @click="extractVideoVisible = false">取消</GButton>
        <GButton type="primary" :loading="extractVideoLoading" @click="handleExtractVideos">开始提取</GButton>
      </template>
    </GDialog>

    <!-- 新建文件夹对话框 -->
    <GDialog v-model="mkdirVisible" title="新建文件夹" width="480px">
      <label class="g-label">文件夹名称</label>
      <GInput v-model="mkdirName" placeholder="请输入文件夹名称" @enter="handleMkdirConfirm" />
      <template #footer>
        <GButton @click="mkdirVisible = false">取消</GButton>
        <GButton type="primary" @click="handleMkdirConfirm">确定</GButton>
      </template>
    </GDialog>

    <!-- 提取结果对话框（确定=关闭，撤销操作=回滚） -->
    <GDialog v-model="extractResultVisible" title="提取视频文件" width="480px">
      <p class="text-sm text-gray-600 whitespace-pre-wrap">{{ extractResultMsg }}</p>
      <template #footer>
        <GButton @click="handleExtractResultRollback">撤销操作</GButton>
        <GButton type="primary" @click="extractResultVisible = false">确定</GButton>
      </template>
    </GDialog>

    <!-- Download Progress Dialog (Removed - moved to global Download Manager) -->
  </div>
</template>

<script setup>
import { ref, computed, onMounted, onBeforeUnmount, nextTick, watch } from 'vue'
import { useIsMobile } from '@/composables/useIsMobile'
import {
  Home as HomeFilled, Folder, File as Document, Search, RefreshCw as Refresh, FolderPlus as FolderAdd,
  Play as VideoPlay, Image as Picture, Headphones as Headset, MoreHorizontal as More,
  Undo2 as RefreshLeft, List as Menu, LayoutGrid as GridIcon, Check, Upload,
  ArrowUp, ArrowDown, ArrowUpDown
} from 'lucide-vue-next'
import { toast } from '@/utils/toast'
import { confirmDialog } from '@/utils/confirm'
import {
  GButton, GCheckbox, GDialog, GDropdown, GEmpty, GInput, GPagination, GSelect, GSpin, GSwitch, GTag
} from '@/components/ui'
import { fileApi } from '@/api/files'
import { downloadManager } from '@/utils/downloadManager'
import { getApiBaseUrl, isDesktopClient, openDesktopDirectoryDialog } from '@/utils/desktopRuntime'
import dayjs from 'dayjs'
import { formatSize as _formatSize } from '@/utils/format'
import MoveDialog from '@/components/FileBrowser/MoveDialog.vue'
import BatchRenameDialog from '@/components/FileBrowser/BatchRenameDialog.vue'
import RollbackDialog from '@/components/FileBrowser/RollbackDialog.vue'

const props = defineProps({
  mode: { type: String, required: true }, // 'local' or 'cloud'
  customApi: { type: Object, default: null }, // Optional custom API provider
  clipboard: { type: Object, default: () => ({}) } // { op: 'copy'|'cut', files: [], sourceMode: '' }
})

const emit = defineEmits(['update:path', 'copy-files', 'move-files', 'clipboard-copy', 'clipboard-cut', 'paste-files', 'drag-drop'])

// 唯一 isMobile 口径（≤768）：取代散落的 window.innerWidth 判断（视觉规范 §2.3）
const isMobile = useIsMobile()

const loading = ref(false)
let loadRequestSeq = 0
const fileList = ref([])
const currentPath = ref('') // ID for cloud, Path for local
const pathHistory = ref([]) // [{name: 'root', id: ''}, ...]
const searchKeyword = ref('')
const selection = ref([])
// 首次进入（含 ≤768）一律卡片网格；用户显式切过视图后尊重本次会话选择。
const viewMode = ref('grid') // 'list' or 'grid'
const userPickedView = ref(false)
const filterType = ref('')
const filterSuffix = ref('')
const uploading = ref(false)
const uploadInputRef = ref(null)

// Pagination state
const totalFiles = ref(0)
const currentPage = ref(1)
const pageSize = ref(100)
const offset = computed(() => (currentPage.value - 1) * pageSize.value)
const loadingMore = ref(false)

// Sorting state
const sortField = ref('')
const sortOrder = ref('')

const batchRenameVisible = ref(false)

// Context Menu
const contextMenuVisible = ref(false)
const contextMenuRef = ref(null)
const menuLeft = ref(0)
const menuTop = ref(0)
const activeRow = ref(null)

// Move To Dialog
const moveDialogVisible = ref(false)
const moving = ref(false)

// 提取视频文件
const extractVideoVisible = ref(false)
const extractVideoPath = ref('')
const extractDeleteEmptyDirs = ref(true)
const extractVideoLoading = ref(false)
const lastExtractHistoryIds = ref([])
const extractResultVisible = ref(false)
const extractResultMsg = ref('')

const hasSelectedDir = computed(() => {
  const files = selection.value.length ? selection.value : (activeRow.value ? [activeRow.value] : [])
  return files.some(f => f.isDir)
})

const canPaste = computed(() => props.clipboard && props.clipboard.files && props.clipboard.files.length > 0)

// 行级操作唯一数据源：右键菜单与卡片/行尾 ⋯ 共用（交互规范 §2.3）
const setActiveRow = (row) => {
  activeRow.value = row || null
  if (!activeRow.value) return
  // 未选中的行被操作时先选中，避免「⋯ 操作 A、对话框里却是 B」
  if (!selection.value.some(s => s.id === activeRow.value.id)) {
    if (viewMode.value === 'grid') {
      selection.value = [activeRow.value]
    } else {
      fileTable.value.clearSelection()
      fileTable.value.toggleRowSelection(activeRow.value, true)
    }
  }
}

const fileActions = computed(() => {
  const row = activeRow.value
  const many = selection.value.length > 1 || (selection.value.length === 1 && !row)
  const items = [
    { label: many ? '批量重命名' : '重命名', command: 'batch-rename' }
  ]
  if (props.mode === 'cloud' && row && !row.isDir && !many) {
    items.push({ label: '下载', command: 'download-one' })
  }
  items.push(
    { label: '复制', command: 'copy' },
    { label: '剪切', command: 'cut' },
    { label: '移动到…', command: 'move' },
    { label: '粘贴', command: 'paste', disabled: !canPaste.value }
  )
  if (props.mode === 'local' && hasSelectedDir.value) {
    items.push({ label: '提取视频文件（选中目录）', command: 'extract-videos', divided: true })
  }
  if (props.mode === 'local' && currentPath.value && currentPath.value !== 'root') {
    items.push({ label: '提取视频文件（当前目录）', command: 'extract-videos-current' })
  }
  items.push({ label: '删除', command: 'delete', divided: true, danger: true })
  return items
})

// Path logic
const pathSegments = computed(() => {
  if (props.mode === 'local') {
    if (!currentPath.value || currentPath.value === 'root') return [{ name: '此电脑', id: 'root' }]
    const parts = currentPath.value.split(/[/\\]/).filter(p => p)
    let paths = [{ name: '此电脑', id: 'root' }]
    let accum = ''
    // 检测是否为 Linux 绝对路径（以 / 开头）
    const isUnixAbsolute = currentPath.value.startsWith('/')
    if (isUnixAbsolute) {
      accum = ''
      // 添加根目录段（Linux）
      paths.push({ name: '根目录', id: '/' })
    }
    parts.forEach(p => {
      // Windows drive logic
      if (p.includes(':') && !accum) {
        accum = p + '\\' // Keep trailing slash for drive root
      } else if (isUnixAbsolute) {
        accum = accum + '/' + p
      } else {
        accum = accum ? (accum.endsWith('\\') ? accum + p : accum + '/' + p) : p
      }
      paths.push({ name: p, id: accum })
    })
    return paths
  } else {
    // Cloud path logic (needs breadcrumb info from API or maintain history)
    // 115 API doesn't return full path easily in list, but we can maintain history
    // For simplicity, we assume pathHistory is maintained manually on navigation
    return pathHistory.value.length ? pathHistory.value : [{ name: '根目录', id: '0' }]
  }
})

const currentPathName = computed(() => {
    const segments = pathSegments.value
    return segments.length > 0 ? segments[segments.length - 1].name : ''
})

const cloudKind = computed(() => props.customApi && props.customApi.__cloudKind ? props.customApi.__cloudKind : '115')
const cloudRootId = computed(() => props.mode === 'local' ? 'root' : (props.customApi?.__rootId || '0'))
const showCloudFilter = computed(() => props.mode === 'cloud' && cloudKind.value !== 'oss')
const filterTypeOptions = computed(() => {
  if (cloudKind.value === 'baidu') {
    return [
      { label: '视频', value: 'video' },
      { label: '音频', value: 'audio' },
      { label: '图片', value: 'image' },
      { label: '文档', value: 'doc' },
      { label: '应用', value: 'app' },
      { label: '其他', value: 'other' },
      { label: '种子', value: 'torrent' }
    ]
  }
  return [
    { label: '文档', value: 'doc' },
    { label: '图片', value: 'image' },
    { label: '音乐', value: 'music' },
    { label: '视频', value: 'video' },
    { label: '压缩包', value: 'zip' },
    { label: '应用', value: 'app' },
    { label: '书籍', value: 'book' }
  ]
})

const map115Type = (value) => {
  const map = {
    doc: '1',
    image: '2',
    music: '3',
    video: '4',
    zip: '5',
    app: '6',
    book: '7'
  }
  return map[value] || undefined
}

const mapBaiduCategory = (value) => {
  const map = {
    video: '1',
    audio: '2',
    image: '3',
    doc: '4',
    app: '5',
    other: '6',
    torrent: '7'
  }
  return map[value] || undefined
}

const normalizeSuffix = (value) => {
  const raw = value || ''
  return raw
    .split(/[,\s，]+/)
    .map(s => s.trim().replace(/^\./, ''))
    .filter(Boolean)
    .join(',')
}

const applyFilter = () => {
  loadFiles(currentPath.value)
}

const clearFilter = () => {
  filterType.value = ''
  filterSuffix.value = ''
  loadFiles(currentPath.value)
}

// MoveDialog 子组件 confirm 事件处理
const handleMoveConfirm = async ({ files, targetPath }) => {
  moving.value = true
  try {
    const api = props.customApi || (props.mode === 'cloud' ? fileApi.cloud : fileApi.local)
    if (props.mode === 'local') {
      await api.move({ paths: files.map(f => f.path), targetDir: targetPath })
    } else {
      await api.move({ file_ids: files.map(f => f.id).join(','), to_cid: targetPath, files })
    }
    toast.success('移动成功')
    moveDialogVisible.value = false
    if (props.mode === 'cloud') await refreshCloud(true); else refresh()
  } catch (e) {
    toast.error('移动失败: ' + (e.message || '未知错误'))
  } finally {
    moving.value = false
  }
}

// Icons
const getFileIcon = (row) => {
  if (row.isDir || row.fc === '0') return Folder
  // Simple type check
  const name = row.name || row.fn
  if (!name) return Document
  const ext = name.split('.').pop().toLowerCase()
  if (['mp4', 'mkv', 'avi'].includes(ext)) return VideoPlay
  if (['jpg', 'png', 'gif'].includes(ext)) return Picture
  if (['mp3', 'flac'].includes(ext)) return Headset
  return Document
}

// Formatting
const formatSize = (row) => {
  const size = row.size || row.fs || 0
  return _formatSize(size)
}

const formatDate = (row) => {
  const time = row.updated || row.upt
  if (!time) return '-'
  // Cloud time is unix timestamp (seconds usually), local is ms
  const ts = props.mode === 'cloud' ? time * 1000 : time
  return dayjs(ts).format('YYYY-MM-DD HH:mm')
}

// Actions
const loadFiles = async (path, opts = {}) => {
  const requestSeq = ++loadRequestSeq
  loading.value = true
  fileList.value = []

  try {
    const api = props.customApi || (props.mode === 'cloud' ? fileApi.cloud : fileApi.local)
    const force = !!opts.force
    
    // Use current path if not provided
    const targetPath = path !== undefined ? path : currentPath.value

    let res
    const currentLimit = pageSize.value
    const currentOffset = offset.value // computed
    
    // Sort params
    let orderParam = undefined
    let descParam = undefined
    
    if (sortField.value) {
      if (sortField.value === 'name') orderParam = 'file_name' // 115 convention
      else if (sortField.value === 'size') orderParam = 'file_size'
      else if (sortField.value === 'updated') orderParam = 'user_utime'
      
      if (sortOrder.value === 'desc') descParam = 1
      else if (sortOrder.value === 'asc') descParam = 0
    }
    
    if (props.mode === 'local') {
      const p = targetPath === 'root' ? '' : targetPath
      res = await api.list({ path: p, limit: currentLimit, offset: currentOffset })
    } else {
      const cid = targetPath || '0'
      if (cloudKind.value === 'baidu' && (filterType.value || filterSuffix.value)) {
        const parentPath = cid === '0' ? '/' : cid
        const ext = normalizeSuffix(filterSuffix.value) || undefined
        const category = filterType.value ? mapBaiduCategory(filterType.value) : '1,2,3,4,5,6,7'
        
        let baiduOrder = 'time'
        if (sortField.value === 'name') baiduOrder = 'name'
        else if (sortField.value === 'size') baiduOrder = 'size'
        
        res = await api.categorylist({ 
          category, 
          parent_path: parentPath, 
          recursion: 0, 
          ext, 
          start: currentOffset, 
          limit: currentLimit, 
          order: baiduOrder, 
          desc: descParam !== undefined ? descParam : 1 
        })
      } else {
        const typeParam = cloudKind.value !== 'oss' ? map115Type(filterType.value) : undefined
        const suffixParam = cloudKind.value !== 'oss' ? normalizeSuffix(filterSuffix.value) || undefined : undefined
        res = await api.list({ 
          cid, 
          limit: currentLimit, 
          offset: currentOffset, 
          type: typeParam, 
          suffix: suffixParam,
          order: orderParam,
          desc: descParam,
          force: force ? true : undefined
        })
      }
    }

    // 导航切换期间允许新请求启动，旧响应不能覆盖当前目录。
    if (requestSeq !== loadRequestSeq) return
    
    let list = []
    let total = 0
    
    if (res.data && Array.isArray(res.data.data)) {
        list = res.data.data
        total = res.data.total || 0
    } else if (Array.isArray(res.data)) {
        // Fallback
        list = res.data
        total = list.length 
    } else if (res.data && Array.isArray(res.data)) {
         // Direct array in data
         list = res.data
         total = list.length
    }

    const formattedList = list.map(f => ({ 
        ...f, 
        name: f.fn || f.name, // Support both 115(fn) and standard(name)
        id: f.fid || f.id || f.key || f.path, // Support 115(fid) and standard(id/key)
        isDir: f.isDir !== undefined ? f.isDir : (f.fc === '0'),
        size: f.fs !== undefined ? f.fs : f.size,
        updated: f.upt !== undefined ? f.upt : f.updated,
        pid: f.pid || f.parent_id || null,
        parent_id: f.pid || f.parent_id || null
    }))

    let sortedList = formattedList
    if (sortField.value && sortOrder.value) {
      const dirFirst = (a, b) => {
        if (!!a.isDir === !!b.isDir) return 0
        return a.isDir ? -1 : 1
      }
      const compare = (a, b) => {
        const d = dirFirst(a, b)
        if (d !== 0) return d
        if (sortField.value === 'name') {
          const an = String(a.name || '')
          const bn = String(b.name || '')
          return an.localeCompare(bn, 'zh-Hans-CN', { numeric: true, sensitivity: 'base' })
        }
        if (sortField.value === 'size') {
          const av = Number(a.size || 0)
          const bv = Number(b.size || 0)
          return av - bv
        }
        if (sortField.value === 'updated') {
          const av = Number(a.updated || 0)
          const bv = Number(b.updated || 0)
          return av - bv
        }
        return 0
      }
      sortedList = [...formattedList].sort((a, b) => {
        const r = compare(a, b)
        return sortOrder.value === 'desc' ? -r : r
      })
    }

    fileList.value = sortedList
    totalFiles.value = total

    // Only update path/history on initial load (when changing path)
    // If path argument is provided and different from current, we assume navigation
    if (path !== undefined && path !== currentPath.value) {
        if (props.mode === 'local') {
          currentPath.value = targetPath || 'root'
        } else {
          const cid = targetPath || '0'
          currentPath.value = cid
          
          // Update history if moving forward
          if (cid === '0' && (!pathHistory.value.length || pathHistory.value[0].id !== '0')) {
            pathHistory.value = [{ name: '根目录', id: '0' }]
          } else {
            if (!props.customApi) {
              try {
                const idx = pathHistory.value.findIndex(p => p.id === cid)
                if (idx >= 0) {
                   // history exists
                } else {
                   // push to history?
                }
              } catch (e) { }
            } else {
                const idx = pathHistory.value.findIndex(p => p.id === cid)
                if (idx === -1) {
                    let name = cid
                    if (name.endsWith('/')) name = name.slice(0, -1)
                    const parts = name.split('/')
                    name = parts[parts.length - 1] || cid
                    pathHistory.value.push({ name, id: cid })
                }
            }
          }
        }
        // Reset page on path change
        currentPage.value = 1
    }
  } catch (e) {
    console.error(e)
    toast.error('加载失败')
  } finally {
    if (requestSeq === loadRequestSeq) {
      loading.value = false
      loadingMore.value = false
    }
  }
}

const resetToRoot = async () => {
  const rootId = cloudRootId.value
  currentPath.value = rootId
  pathHistory.value = props.mode === 'cloud'
    ? [{ name: '根目录', id: rootId }]
    : []
  currentPage.value = 1
  selection.value = []
  searchKeyword.value = ''
  filterType.value = ''
  filterSuffix.value = ''
  sortField.value = ''
  sortOrder.value = ''
  contextMenuVisible.value = false
  activeRow.value = null
  return loadFiles(rootId, { force: true })
}



const navigateToRoot = () => {
  loadFiles(props.mode === 'local' ? 'root' : '0')
  if (props.mode === 'cloud') pathHistory.value = [{ name: '根目录', id: '0' }]
}

const navigateToIndex = (index) => {
  if (props.mode === 'local') {
    const item = pathSegments.value[index]
    loadFiles(item.id)
  } else {
    // Cloud: truncate history
    const item = pathHistory.value[index]
    pathHistory.value = pathHistory.value.slice(0, index + 1)
    loadFiles(item.id)
  }
}



const refresh = () => loadFiles(currentPath.value)
const refreshCloud = async (force = false) => {
  await loadFiles(currentPath.value, { force })
}

const triggerUpload = () => {
  if (props.mode !== 'cloud') return
  if (cloudKind.value === 'oss' && props.customApi && props.customApi.__accountId == null) {
    toast.warning('请先选择对象存储账号')
    return
  }
  if (uploadInputRef.value) {
    uploadInputRef.value.value = ''
    uploadInputRef.value.click()
  }
}

const handleUploadChange = async (event) => {
  const files = Array.from(event.target.files || [])
  if (!files.length) return
  uploading.value = true
  try {
    const api = props.customApi || fileApi.cloud
    const isOss = cloudKind.value === 'oss'
    const isBaidu = cloudKind.value === 'baidu'
    const base = currentPath.value && currentPath.value !== '0' ? currentPath.value : ''
    for (const file of files) {
      const task = downloadManager.addTask(file.name, file.size, 'upload')
      try {
        if (isOss) {
          const prefix = base ? (base.endsWith('/') ? base : base + '/') : ''
          const key = prefix + file.name
          await api.upload(file, key, {
            onUploadProgress: (evt) => {
              if (!evt) return
              const loaded = evt.loaded || 0
              const total = evt.total || file.size
              downloadManager.updateTask(task.id, loaded, total)
            }
          })
        } else if (isBaidu) {
          await api.upload(file, currentPath.value || '0', undefined, undefined, {
            onUploadProgress: (evt) => {
              if (!evt) return
              const loaded = evt.loaded || 0
              const total = evt.total || file.size
              downloadManager.updateTask(task.id, loaded, total)
            }
          })
        } else {
          await api.upload(file, currentPath.value || '0', undefined, undefined, {
            onUploadProgress: (evt) => {
              if (!evt) return
              const loaded = evt.loaded || 0
              const total = evt.total || file.size
              downloadManager.updateTask(task.id, loaded, total)
            }
          })
        }
        downloadManager.completeTask(task.id)
      } catch (err) {
        downloadManager.failTask(task.id, err?.message || '未知错误')
        throw err
      }
    }
    toast.success('上传完成')
    if (props.mode === 'cloud') {
      await refreshCloud(true)
    }
  } catch (e) {
    toast.error('上传失败: ' + (e.message || '未知错误'))
  } finally {
    uploading.value = false
  }
}

const handleSortChange = ({ prop, order }) => {
  sortField.value = prop
  // 排序值约定：ascending / descending / null
  if (order === 'ascending') {
    sortOrder.value = 'asc'
  } else if (order === 'descending') {
    sortOrder.value = 'desc'
  } else {
    sortField.value = ''
    sortOrder.value = ''
  }
  currentPage.value = 1 // Reset to first page on sort
  loadFiles(currentPath.value)
}

// 手写表头排序：循环 asc -> desc -> 取消，复用 handleSortChange
const toggleSortCol = (prop) => {
  if (sortField.value !== prop) {
    handleSortChange({ prop, order: 'ascending' })
  } else if (sortOrder.value === 'asc') {
    handleSortChange({ prop, order: 'descending' })
  } else {
    handleSortChange({ prop, order: null })
  }
}

// 手写表格全选
const isAllSelected = computed(() => fileList.value.length > 0 && fileList.value.every(f => selection.value.some(s => s.id === f.id)))
const isSomeSelected = computed(() => !isAllSelected.value && fileList.value.some(f => selection.value.some(s => s.id === f.id)))
const toggleSelectAll = () => {
  selection.value = isAllSelected.value ? [] : [...fileList.value]
}
const toggleRowSelected = (row) => {
  fileTable.value.toggleRowSelection(row)
}

// GPagination change 适配
const handlePageChange = ({ page, pageSize: size }) => {
  if (size !== pageSize.value) handleSizeChange(size)
  else handleCurrentChange(page)
}

// 工具栏 ⋯：只承载页面级操作，文件级操作一律走行尾 ⋯
const mobileMenuItems = computed(() => {
  const items = [
    { label: '列表视图', command: 'view-list' },
    { label: '网格视图', command: 'view-grid' },
    { label: '回滚重命名', command: 'rollback', divided: true },
    { label: '刷新', command: 'refresh' }
  ]
  if (props.mode === 'local') {
    items.push({ label: '新建文件夹', command: 'mkdir' })
    items.push({ label: '提取当前目录视频文件', command: 'extract-videos-current' })
  }
  return items
})

const handleSizeChange = (val) => {
  pageSize.value = val
  currentPage.value = 1
  loadFiles(currentPath.value)
}

const handleCurrentChange = (val) => {
  currentPage.value = val
  loadFiles(currentPath.value)
}

const rollbackDialogVisible = ref(false)

const openRollbackDialog = () => {
  rollbackDialogVisible.value = true
}

const handleRollbackConfirm = async ({ ids }) => {
  if (!ids || !ids.length) return
  try {
    const api = props.mode === 'cloud' ? fileApi.cloud : fileApi.local
    const res = await api.rollbackBatch(ids)
    const data = res.data || res
    toast.success(`回滚完成：成功 ${data.success || 0} 个，失败 ${data.failed || 0} 个`)
    rollbackDialogVisible.value = false
    if (props.mode === 'cloud') await refreshCloud(true)
    else refresh()
  } catch (e) {
    toast.error('回滚失败: ' + (e.message || '未知错误'))
  }
}

const handleSearch = async () => {
  if (!searchKeyword.value) {
    refresh()
    return
  }
  loading.value = true
  try {
    // Search implementation depends on backend support
    // Cloud supports search, local partly
    const api = props.customApi || (props.mode === 'cloud' ? fileApi.cloud : fileApi.local)
    // For local, if backend search not ready, we might just filter current list or show error
    // Assuming backend endpoint exists as defined in previous step
    const res = await api.search({ search_value: searchKeyword.value, cid: currentPath.value })
    if (res.data.data) {
        fileList.value = res.data.data.map(f => ({
            ...f,
            name: f.fn || f.name,
            id: f.fid || f.path,
            isDir: (f.fc === '0') || f.isDir,
            size: f.fs || f.size,
            updated: f.upt || f.updated
        }))
    } else {
        // Local search fallback if returns list directly
         fileList.value = res.data.map(f => ({ ...f, id: f.path }))
    }
  } catch (e) {
    toast.error('搜索失败')
  } finally {
    loading.value = false
  }
}

// Rename
const triggerRename = (row) => {
  row.renaming = true
  row.renameValue = row.name
  nextTick(() => {
    // focus input
  })
}

const finishRename = async (row) => {
  if (!row.renaming) return
  row.renaming = false
  if (!row.renameValue || row.renameValue === row.name) return
  
  try {
    const api = props.customApi || (props.mode === 'cloud' ? fileApi.cloud : fileApi.local)
    if (props.mode === 'local') {
      await api.rename({ path: row.path, newName: row.renameValue })
    } else {
      await api.rename({ file_id: row.id, file_name: row.renameValue, parent_cid: currentPath.value, old_name: row.name })
    }
    toast.success('重命名成功')
    if (props.mode === 'cloud') await refreshCloud(true); else refresh()
  } catch (e) {
    toast.error('重命名失败')
  }
}

// Selection
const handleSelectionChange = (val) => {
  selection.value = val
}

const isSelected = (file) => {
  return selection.value.some(s => s.id === file.id)
}

const handleGridClick = (file, isCtrl, isShift) => {
  const index = fileList.value.findIndex(f => f.id === file.id)
  
  if (isShift && lastSelectedIndex.value !== -1) {
    const start = Math.min(lastSelectedIndex.value, index)
    const end = Math.max(lastSelectedIndex.value, index)
    
    if (!isCtrl) {
      selection.value = []
    }
    
    const newSelection = [...selection.value]
    for (let i = start; i <= end; i++) {
      const item = fileList.value[i]
      if (!newSelection.some(s => s.id === item.id)) {
        newSelection.push(item)
      }
    }
    selection.value = newSelection
  } else if (isCtrl) {
    const idx = selection.value.findIndex(s => s.id === file.id)
    if (idx !== -1) {
      selection.value.splice(idx, 1)
    } else {
      selection.value.push(file)
    }
    lastSelectedIndex.value = index
  } else {
    selection.value = [file]
    lastSelectedIndex.value = index
  }
}

// 长按进多选（仅增强；重命名/删除仍走常显 ⋯）——交互规范 §6.4
let longPressTimer = null
let longPressStart = null
const longPressFired = { value: false }

const onRowPointerDown = (event, row) => {
  if (!isMobile.value || event.pointerType !== 'touch' || !row) return
  longPressFired.value = false
  longPressStart = { x: event.clientX, y: event.clientY }
  clearTimeout(longPressTimer)
  longPressTimer = setTimeout(() => {
    longPressFired.value = true
    if (!selection.value.some(s => s.id === row.id)) {
      selection.value = [...selection.value, row]
    }
    navigator.vibrate?.(10)
  }, 500)
}
const onRowPointerMove = (event) => {
  if (!longPressStart) return
  if (Math.hypot(event.clientX - longPressStart.x, event.clientY - longPressStart.y) > 10) {
    clearTimeout(longPressTimer)
  }
}
const onRowPointerUp = () => {
  clearTimeout(longPressTimer)
  longPressStart = null
  setTimeout(() => { longPressFired.value = false }, 700)
}
const onRowPointerCancel = () => {
  clearTimeout(longPressTimer)
  longPressStart = null
}

// Context Menu
const handleContextMenu = (row, column, event) => {
  // 兼容 grid view 的 contextmenu (column is null)
  const e = event || column // if grid, 3rd arg is event
  // 长按进多选后吞掉 Android 系统菜单，不再叠加应用菜单；鼠标右键行为不变
  if (e) e.preventDefault()
  if (longPressFired.value) {
    longPressFired.value = false
    return
  }

  setActiveRow(row)

  // 先显示菜单（在视口外），以便获取实际尺寸
  menuLeft.value = -9999
  menuTop.value = -9999
  contextMenuVisible.value = true
  
  nextTick(() => {
    // 获取菜单实际尺寸
    const menuElement = contextMenuRef.value
    if (!menuElement) return
    
    const menuRect = menuElement.getBoundingClientRect()
    const menuWidth = menuRect.width || 200
    const menuHeight = menuRect.height || 250
    const viewportWidth = window.innerWidth
    const viewportHeight = window.innerHeight
    
    // Grid view event target
    const clientX = e ? e.clientX : 0
    const clientY = e ? e.clientY : 0
    
    let left = clientX
    let top = clientY
    
    // 检查右边界，如果超出则向左调整
    if (left + menuWidth > viewportWidth) {
      left = viewportWidth - menuWidth - 10 // 留10px边距
    }
    
    // 检查底部边界，如果超出则向上调整
    if (top + menuHeight > viewportHeight) {
      top = viewportHeight - menuHeight - 10 // 留10px边距
    }
    
    // 确保不会超出左边界和上边界
    left = Math.max(10, left)
    top = Math.max(10, top)
    
    menuLeft.value = left
    menuTop.value = top
  })
  
  document.addEventListener('click', closeContextMenu)
}

const closeContextMenu = () => {
  contextMenuVisible.value = false
  document.removeEventListener('click', closeContextMenu)
}

// BatchRenameDialog 子组件 confirm 事件处理
const handleBatchRenameConfirm = async ({ items, mode }) => {
  try {
    if (!items.length) return
    if (mode === 'local') {
      for (const item of items) {
        await fileApi.local.rename({ path: item.path, newName: item.to })
      }
    } else {
      const payload = items.map(item => ({
        file_id: item.id,
        file_name: item.to,
        parent_cid: currentPath.value,
        old_name: item.from
      }))
      await fileApi.cloud.batchRename(payload)
    }
    batchRenameVisible.value = false
    toast.success('批量重命名完成')
    if (props.mode === 'cloud') await refreshCloud(true)
    else refresh()
  } catch (e) {
    toast.error(e?.message || '批量重命名失败')
  }
}

const triggerAction = (action) => {
  contextMenuVisible.value = false
  const pageActions = ['view-list', 'view-grid', 'rollback', 'refresh', 'mkdir', 'extract-videos-current']
  if (!activeRow.value && !selection.value.length && !pageActions.includes(action)) return

  const target = activeRow.value

  if (action === 'view-list' || action === 'view-grid') {
    viewMode.value = action === 'view-list' ? 'list' : 'grid'
    userPickedView.value = true
  } else if (action === 'rollback') {
    openRollbackDialog()
  } else if (action === 'refresh') {
    props.mode === 'cloud' ? refreshCloud(true) : refresh()
  } else if (action === 'mkdir') {
    showMkdir()
  } else if (action === 'batch-rename') {
    // 统一使用批量重命名对话框，支持单个或多个文件
    batchRenameVisible.value = true
  } else if (action === 'download-one') {
    if (target) downloadSingle(target)
  } else if (action === 'move') {
    moveDialogVisible.value = true
  } else if (action === 'delete') {
    handleDelete()
  } else if (action === 'copy') {
    const files = selection.value.length ? selection.value : [target]
    emit('clipboard-copy', files, props.mode)
  } else if (action === 'cut') {
    const files = selection.value.length ? selection.value : [target]
    emit('clipboard-cut', files, props.mode)
  } else if (action === 'paste') {
    // 粘贴在剪贴板为空时置灰，不执行
    if (!canPaste.value) return
    // Paste to current directory
    emit('paste-files', currentPath.value)
  } else if (action === 'extract-videos') {
    const files = selection.value.length ? selection.value : [target]
    const dir = files.find(f => f.isDir)
    if (dir) {
      extractVideoPath.value = dir.path
      extractDeleteEmptyDirs.value = true
      extractVideoVisible.value = true
    }
  } else if (action === 'extract-videos-current') {
    extractVideoPath.value = currentPath.value
    extractDeleteEmptyDirs.value = true
    extractVideoVisible.value = true
  }
}

const handleDelete = async () => {
  const files = selection.value.length ? selection.value : [activeRow.value]
  if (!files.length) return
  
  try {
    await confirmDialog(`确定删除 ${files.length} 个文件吗?`, '提示', { type: 'warning' })
    const api = props.customApi || (props.mode === 'cloud' ? fileApi.cloud : fileApi.local)
    if (props.mode === 'local') {
      const res = await api.delete({ paths: files.map(f => f.path) })
      if (res && res.success === false) throw new Error(res.message || '删除失败')
    } else {
      const res = await api.delete({ file_ids: files.map(f => f.id).join(','), files })
      if (res && res.success === false) throw new Error(res.message || '删除失败')
    }
    toast.success('删除成功')
    if (props.mode === 'cloud') await refreshCloud(true); else refresh()
  } catch (e) {
    if (e !== 'cancel') toast.error(e?.message || '删除失败')
  }
}

const handleExtractVideos = async () => {
  if (!extractVideoPath.value) return
  extractVideoLoading.value = true
  try {
    const res = await fileApi.local.extractVideos({
      path: extractVideoPath.value,
      deleteEmptyDirs: extractDeleteEmptyDirs.value
    })
    extractVideoVisible.value = false
    const data = res.data || res
    lastExtractHistoryIds.value = data.historyIds || []
    const msg = `提取完成：找到 ${data.totalFound} 个视频，成功移动 ${data.movedCount} 个` +
      (data.skippedCount > 0 ? `，跳过 ${data.skippedCount} 个` : '') +
      (data.deletedDirs > 0 ? `，清理 ${data.deletedDirs} 个空目录` : '')

    if (data.movedCount > 0 && lastExtractHistoryIds.value.length > 0) {
      extractResultMsg.value = msg
      extractResultVisible.value = true
    } else {
      toast.success(msg)
    }
    refresh()
  } catch (e) {
    toast.error(e?.response?.data?.message || e?.message || '提取视频文件失败')
  } finally {
    extractVideoLoading.value = false
  }
}

const handleRollbackExtract = async () => {
  if (!lastExtractHistoryIds.value.length) return
  try {
    await confirmDialog('确定要撤销本次提取操作吗？视频文件将被移回原位', '确认撤销', { type: 'warning' })
    const res = await fileApi.local.rollbackExtractVideos(lastExtractHistoryIds.value)
    const data = res.data || res
    toast.success(`撤销完成：成功 ${data.success} 个，失败 ${data.failed} 个`)
    lastExtractHistoryIds.value = []
    refresh()
  } catch (e) {
    if (e !== 'cancel') toast.error(e?.message || '撤销失败')
  }
}

const handleExtractResultRollback = () => {
  extractResultVisible.value = false
  handleRollbackExtract()
}

const downloadSingle = async (row) => {
  if (!row || props.mode !== 'cloud' || row.isDir) return

  if (isDesktopClient()) {
    const targetDir = await openDesktopDirectoryDialog()
    if (!targetDir) return

    try {
      const api = props.customApi || fileApi.cloud
      const desktopOptions = {
        targetDir,
        fileName: row.name,
        conflictStrategy: 'AUTO_RENAME'
      }
      if (cloudKind.value === 'oss') {
        desktopOptions.accountId = props.customApi?.__accountId
      }
      await api.download(row.id, null, desktopOptions)
      toast.success(`文件「${row.name}」已加入下载队列`)
    } catch (e) {
      toast.error('下载失败: ' + (e.message || '未知错误'))
    }
    return
  }

  const BIG_FILE_THRESHOLD = 100 * 1024 * 1024 // 100MB

  // 大文件或未知大小文件走浏览器原生下载，避免 axios 50s 超时和内存溢出
  if (!row.size || row.size >= BIG_FILE_THRESHOLD) {
    const url = `${getApiBaseUrl()}/cloud/file/download?file_id=${encodeURIComponent(row.id)}`
    const link = document.createElement('a')
    link.href = url
    link.style.display = 'none'
    document.body.appendChild(link)
    link.click()
    document.body.removeChild(link)

    toast.success(`文件「${row.name}」已开始下载`, 3000)
    return
  }

  // 小文件走 axios blob，保留进度条体验
  const task = downloadManager.addTask(row.name, row.size || 0)

  try {
    const onProgress = (progressEvent) => {
      downloadManager.updateTask(task.id, progressEvent.loaded, progressEvent.total || row.size || 0)
    }

    const api = props.customApi || fileApi.cloud
    const res = await api.download(row.id, onProgress)

    // Check for blob error
    if (res.data && res.data.type === 'application/json') {
      const text = await res.data.text()
      try {
        const json = JSON.parse(text)
        downloadManager.failTask(task.id, json.message || '下载失败')
        toast.error(json.message || '下载失败')
      } catch(e) {
        downloadManager.failTask(task.id, '下载失败')
        toast.error('下载失败')
      }
      return
    }

    const blob = new Blob([res.data], { type: 'application/octet-stream' })
    const url = window.URL.createObjectURL(blob)
    const link = document.createElement('a')
    link.href = url

    // Try to extract filename from content-disposition
    let filename = row.name
    const disposition = res.headers['content-disposition']
    if (disposition) {
      if (disposition.includes("filename*=UTF-8''")) {
        try {
          filename = decodeURIComponent(disposition.split("filename*=UTF-8''")[1])
        } catch(e) {}
      } else if (disposition.includes('filename=')) {
        filename = disposition.split('filename=')[1].replace(/"/g, '')
      }
    }

    link.setAttribute('download', filename)
    document.body.appendChild(link)
    link.click()
    document.body.removeChild(link)
    window.URL.revokeObjectURL(url)

    downloadManager.completeTask(task.id)
    toast.success(`文件「${row.name}」下载已开始`, 3000)
  } catch (e) {
    downloadManager.failTask(task.id, e.message || '未知错误')
    toast.error('下载失败: ' + (e.message || '未知错误'))
  }
}
const mkdirVisible = ref(false)
const mkdirName = ref('')
const showMkdir = () => {
  mkdirName.value = ''
  mkdirVisible.value = true
}
const handleMkdirConfirm = async () => {
  const value = mkdirName.value
  if (!value) return
  try {
    await fileApi.local.mkdir({ path: currentPath.value, name: value })
    mkdirVisible.value = false
    refresh()
  } catch(e) {
    toast.error('创建失败')
  }
}

// Drag & Drop
// 手写文件表格的选择适配层：API 对齐原 el-table
const fileTable = ref({
  clearSelection: () => { selection.value = [] },
  toggleRowSelection: (row, selected) => {
    const idx = selection.value.findIndex(s => s.id === row.id)
    const shouldSelect = selected === undefined ? idx === -1 : !!selected
    if (shouldSelect && idx === -1) selection.value.push(row)
    else if (!shouldSelect && idx !== -1) selection.value.splice(idx, 1)
  }
})
const tableContainer = ref(null)
const rootRef = ref(null)
const selectionBox = ref({
  visible: false,
  startX: 0,
  startY: 0,
  left: 0,
  top: 0,
  width: 0,
  height: 0,
  isCtrl: false
})
const boxDragBaseSelection = ref([])
const boxDragToggledIds = ref(new Set())
const boxDragEverIds = ref(new Set())
const lastSelectedIndex = ref(-1)

// Add class to rows for identification
const tableRowClassName = ({ row, rowIndex }) => {
  return 'file-row-' + rowIndex
}

const handleFileClick = (row) => {
    // 统一改为双击进入，移动端或桌面端点击文件本身只是选中
    // 如果需要进入目录，必须双击，或者点击移动端的"进入"按钮
}

const handleDoubleClick = (row) => {
  if (row.isDir) {
    const isBaidu = props.mode === 'cloud' && props.customApi && props.customApi.__cloudKind === 'baidu'
    const nextCid = isBaidu && row.path ? row.path : row.id
    if (props.mode === 'cloud') {
      pathHistory.value.push({ name: row.name, id: nextCid })
    }
    loadFiles(nextCid)
  }
}

const handleRowClick = (row, column, event) => {
  const index = fileList.value.findIndex(f => f.id === row.id)
  
  // Shift + Click Range Selection
  if (event.shiftKey && lastSelectedIndex.value !== -1) {
    const start = Math.min(lastSelectedIndex.value, index)
    const end = Math.max(lastSelectedIndex.value, index)
    
    if (!event.ctrlKey) {
        fileTable.value.clearSelection()
    }
    
    for (let i = start; i <= end; i++) {
      fileTable.value.toggleRowSelection(fileList.value[i], true)
    }
  } 
  // Ctrl + Click
  else if (event.ctrlKey) {
    fileTable.value.toggleRowSelection(row)
    lastSelectedIndex.value = index
  } 
  // Normal Click
  else {
    fileTable.value.clearSelection()
    fileTable.value.toggleRowSelection(row, true)
    lastSelectedIndex.value = index
  }
}

const handleContainerMouseDown = (event) => {
  if (event.button !== 0) return // Only left click
  
  // Ignore clicks on interactive elements
  if (event.target.closest('.file-name-cell') || 
      event.target.closest('.file-card') || 
      event.target.closest('.fb-checkbox') ||
      event.target.closest('.fb-rename-input') ||
      event.target.closest('.fb-thead') ||
      event.target.tagName === 'INPUT' ||
      event.target.tagName === 'BUTTON') {
      return
  }
  
  event.preventDefault()
  
  const containerRect = tableContainer.value.getBoundingClientRect()
  
  selectionBox.value.startX = event.clientX - containerRect.left
  selectionBox.value.startY = event.clientY - containerRect.top
  selectionBox.value.left = selectionBox.value.startX
  selectionBox.value.top = selectionBox.value.startY
  selectionBox.value.width = 0
  selectionBox.value.height = 0
  selectionBox.value.visible = true
  selectionBox.value.isCtrl = event.ctrlKey
  
  if (!event.ctrlKey && !event.shiftKey) {
     if (viewMode.value === 'list' && fileTable.value) {
        fileTable.value.clearSelection()
     } else {
        selection.value = []
     }
  }

  // Snapshot selection state for box-drag (fixes items lost on scroll)
  boxDragBaseSelection.value = [...selection.value]
  boxDragToggledIds.value = new Set()
  boxDragEverIds.value = new Set()

  document.addEventListener('mousemove', handleMouseMove)
  document.addEventListener('mouseup', handleMouseUp)
}

const handleMouseMove = (event) => {
  if (!selectionBox.value.visible) return
  
  const containerRect = tableContainer.value.getBoundingClientRect()
  const currentX = event.clientX - containerRect.left
  const currentY = event.clientY - containerRect.top
  
  const width = currentX - selectionBox.value.startX
  const height = currentY - selectionBox.value.startY
  
  selectionBox.value.left = width < 0 ? currentX : selectionBox.value.startX
  selectionBox.value.top = height < 0 ? currentY : selectionBox.value.startY
  selectionBox.value.width = Math.abs(width)
  selectionBox.value.height = Math.abs(height)
  
  updateSelectionByBox()
}

const handleMouseUp = () => {
  selectionBox.value.visible = false
  boxDragBaseSelection.value = []
  boxDragToggledIds.value = new Set()
  boxDragEverIds.value = new Set()
  document.removeEventListener('mousemove', handleMouseMove)
  document.removeEventListener('mouseup', handleMouseUp)
}

const updateSelectionByBox = () => {
  const container = tableContainer.value
  const isGrid = viewMode.value === 'grid'
  const rows = isGrid ? container.querySelectorAll('.file-card') : container.querySelectorAll('.fb-row')
  const containerRect = container.getBoundingClientRect()

  // Box rect in viewport coordinates
  const absBox = {
      left: containerRect.left + selectionBox.value.left,
      top: containerRect.top + selectionBox.value.top,
      right: containerRect.left + selectionBox.value.left + selectionBox.value.width,
      bottom: containerRect.top + selectionBox.value.top + selectionBox.value.height
  }

  // IDs currently intersecting the box
  const currentIds = new Set()
  rows.forEach((rowEl) => {
      const rowRect = rowEl.getBoundingClientRect()
      const isIntersecting = !(rowRect.right < absBox.left ||
                             rowRect.left > absBox.right ||
                             rowRect.bottom < absBox.top ||
                             rowRect.top > absBox.bottom)
      if (isIntersecting) {
          const item = fileList.value[Array.from(rows).indexOf(rowEl)]
          if (item) currentIds.add(item.id)
      }
  })

  if (selectionBox.value.isCtrl) {
    // Ctrl+drag: toggle each item once when it first enters the box
    currentIds.forEach((id) => {
      if (!boxDragToggledIds.value.has(id)) {
        boxDragToggledIds.value.add(id)
        const idx = selection.value.findIndex(s => s.id === id)
        if (idx !== -1) {
          selection.value.splice(idx, 1)
        } else {
          const item = fileList.value.find(f => f.id === id)
          if (item) selection.value.push(item)
        }
      }
    })
  } else {
    // Normal drag: accumulate any item that ever entered the box on top of base selection
    currentIds.forEach((id) => boxDragEverIds.value.add(id))
    const baseMap = new Set(boxDragBaseSelection.value.map(s => s.id))
    const everMap = boxDragEverIds.value
    selection.value = [
      ...boxDragBaseSelection.value.filter(s => !everMap.has(s.id)),
      ...fileList.value.filter(f => everMap.has(f.id))
    ]
  }

  // Sync with table if list view
  if (!isGrid && fileTable.value) {
      fileTable.value.clearSelection()
      selection.value.forEach(row => {
          fileTable.value.toggleRowSelection(row, true)
      })
  }
}

// Drag & Drop
const onDragStart = (event, row) => {
  // If row is in selection, drag all selected. Else drag row.
  const draggingFiles = selection.value.find(s => s.id === row.id) ? selection.value : [row]
  event.dataTransfer.setData('application/json', JSON.stringify({
    sourceMode: props.mode,
    files: draggingFiles
  }))
  event.dataTransfer.effectAllowed = 'copyMove'
}

const onDropOnRow = (event, targetRow) => {
  if (!targetRow.isDir) return // Can only drop into folder
  const data = event.dataTransfer.getData('application/json')
  if (data) {
    const payload = JSON.parse(data)
    
    // Check if dropping onto a subfolder within the current view
    if (payload.files && payload.files.length > 0) {
      const sourceFiles = payload.files
      const targetPath = targetRow.path
      const targetId = targetRow.id
      
      // Prevent dropping into itself or its own subfolder
      const isSelfDrop = sourceFiles.some(f => f.id === targetId || f.path === targetPath)
      if (isSelfDrop) {
        toast.warning('不能将文件夹移动到自身或其子文件夹中')
        return
      }
      
      emit('drag-drop', payload, { 
        targetMode: props.mode, 
        targetId: targetId, 
        targetPath: targetPath 
      })
    }
  }
}

const onDropContainer = (event) => {
  // Drop on current directory
  const data = event.dataTransfer.getData('application/json')
  if (data) {
    const payload = JSON.parse(data)
    
    // If dropping in the same directory, ignore
    if (payload.sourceMode === props.mode) {
      const sourceIds = payload.files.map(f => f.id)
      const currentId = currentPath.value
      // This check is a bit complex depending on how local/cloud paths are structured
      // For now, let the backend handle or emit event for user to decide
    }
    
    emit('drag-drop', payload, { 
      targetMode: props.mode, 
      targetId: currentPath.value, 
      targetPath: currentPath.value 
    })
  }
}

const onDropOnPath = (event, targetPathItem) => {
  const data = event.dataTransfer.getData('application/json')
  if (data) {
    const payload = JSON.parse(data)
    emit('drag-drop', payload, { 
      targetMode: props.mode, 
      targetId: targetPathItem.id, 
      targetPath: targetPathItem.id // For local mode, id is path
    })
  }
}

// Expose refresh
defineExpose({ refresh, loadFiles, refreshCloud, resetToRoot })

const onKeyDown = (event) => {
  if (event.key === 'a' && event.ctrlKey) {
    // Don't steal Ctrl+A from text inputs
    const tag = event.target?.tagName
    if (tag === 'INPUT' || tag === 'TEXTAREA' || tag === 'SELECT') return
    event.preventDefault()
    toggleSelectAll()
  }
}

onMounted(() => {
  document.addEventListener('keydown', onKeyDown, true)
  loadFiles(props.mode === 'local' ? 'root' : '0')
})
// 断点切回手机且用户未显式选过视图时回到卡片；首次进入本来就是 grid（视觉规范 §4.5）
watch(isMobile, (mobile) => {
  if (mobile && !userPickedView.value) viewMode.value = 'grid'
})
watch(
  () => `${props.customApi?.__cloudKind || ''}:${props.customApi?.__accountId || ''}:${props.customApi?.__rootId || ''}`,
  (next, previous) => {
    if (props.mode === 'cloud' && previous && next !== previous) resetToRoot()
  }
)
onBeforeUnmount(() => {
  clearTimeout(longPressTimer)
  document.removeEventListener('keydown', onKeyDown, true)
})
</script>
<style scoped>
.context-menu[style*="-9999"] {
  opacity: 0;
  pointer-events: none;
}

@media (max-width: 768px) {
  .hidden-xs-only {
    display: none !important;
  }
  /* 长按多选：抑制 iOS 长按拷贝/查询气泡；桌面端不生效 */
  [data-longpress-select] {
    -webkit-touch-callout: none;
    user-select: none;
  }
}

@media (min-width: 769px) {
  .hidden-sm-and-up {
    display: none !important;
  }
}
</style>
