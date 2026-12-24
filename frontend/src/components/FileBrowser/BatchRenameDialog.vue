<template>
  <GDialog
    v-model="dialogVisible"
    :title="files.length > 1 ? '批量重命名' : '重命名'"
    width="760px"
    :close-on-overlay="false"
    @close="handleClose"
  >
    <div class="flex h-[520px] -m-5 max-md:flex-col max-md:h-auto max-[768px]:max-h-[70dvh] max-md:overflow-y-auto">
      <!-- 左侧面板：规则配置 -->
      <div class="w-[45%] max-md:w-full p-5 shadow-[1px_0_0_0_rgba(0,0,0,0.08)] max-md:shadow-[0_1px_0_0_rgba(0,0,0,0.08)] overflow-y-auto bg-white">
        <div v-if="renameRules.length > 0" class="mb-4">
          <div class="text-xs text-gray-500 mb-2 uppercase tracking-wider font-semibold">常用组合</div>
          <div class="flex flex-wrap gap-2">
            <span
              v-for="(rule, index) in renameRules.slice(0, 5)"
              :key="rule.id"
              class="inline-flex items-center gap-1 rounded-pill bg-badge-blue-bg text-badge-blue-text text-xs font-medium pl-2.5 pr-1.5 py-0.5 cursor-pointer transition-all hover:-translate-y-px hover:shadow-subtle"
              @click="handleApplyQuickRule(rule)"
            >
              {{ rule.name.length > 12 ? rule.name.slice(0, 12) + '...' : rule.name }}
              <button
                type="button"
                class="flex items-center justify-center w-3.5 h-3.5 rounded-pill transition-colors hover:bg-badge-blue-text/10"
                @click.stop="handleDeleteRule(index)"
              >
                <X :size="10" />
              </button>
            </span>
          </div>
        </div>

        <div class="mt-4">
          <div
            v-for="(rule, index) in ruleList"
            :key="rule.id"
            class="rounded-md shadow-border mb-5 bg-white overflow-hidden transition-shadow hover:shadow-card"
          >
            <div class="flex items-center justify-between px-4 py-3 bg-gray-50 shadow-[0_1px_0_0_rgba(0,0,0,0.08)]">
              <span class="text-sm font-semibold text-gray-900">规则 {{ index + 1 }}</span>
              <button
                type="button"
                class="inline-flex items-center px-2 py-1 h-7 text-[13px] rounded-sm text-gray-500 transition-colors hover:text-danger-text hover:bg-danger-light disabled:opacity-60 disabled:cursor-not-allowed disabled:hover:bg-transparent disabled:hover:text-gray-500"
                :disabled="ruleList.length === 1"
                @click="handleRemoveRule(index)"
              >
                <Trash2 :size="13" class="mr-1" /> 删除
              </button>
            </div>

            <div class="p-4">
              <div class="mb-3">
                <label class="g-label">选择重命名规则</label>
                <GSelect
                  v-model="rule.type"
                  :options="[
                    { label: '查找替换', value: 'replace' },
                    { label: '添加字符', value: 'add' },
                    { label: '删除字符', value: 'delete' },
                    { label: '编号规则', value: 'numbering' },
                    { label: '大小写转换', value: 'case' }
                  ]"
                  placeholder="选择规则类型"
                  @change="onRuleTypeChange(rule)"
                />
              </div>

              <template v-if="rule.type === 'replace'">
                <div class="mb-3">
                  <label class="g-label">查找类型</label>
                  <GSelect
                    v-model="rule.config.scope"
                    :options="[
                      { label: '常规查找', value: 'name' },
                      { label: '正则查找', value: 'regex' },
                      { label: '扩展名查找', value: 'ext' }
                    ]"
                    placeholder="选择查找类型"
                    @change="buildPreview"
                  />
                </div>
                <div class="mb-3">
                  <label class="g-label">查找字符</label>
                  <GInput
                    v-model="rule.config.find"
                    placeholder="最多输入 255 个字"
                    @input="buildPreview"
                  />
                </div>
                <div class="mb-3">
                  <label class="g-label">替换为</label>
                  <GInput
                    v-model="rule.config.replace"
                    placeholder="最多输入 255 个字"
                    @input="buildPreview"
                  />
                </div>
                <div class="flex flex-col gap-2.5 mt-3">
                  <GCheckbox v-model="rule.config.matchCase" @change="buildPreview">
                    匹配大小写字母
                  </GCheckbox>
                  <GCheckbox v-model="rule.config.matchFirst" @change="buildPreview">
                    仅匹配第一个 (文件名中如有多个)
                  </GCheckbox>
                </div>
              </template>

              <template v-else-if="rule.type === 'add'">
                <div class="mb-3">
                  <label class="g-label">插入位置</label>
                  <GSelect
                    v-model="rule.config.position"
                    :options="[
                      { label: '开头', value: 'start' },
                      { label: '结尾', value: 'end' },
                      { label: '指定位置', value: 'index' }
                    ]"
                    placeholder="选择位置"
                    @change="buildPreview"
                  />
                </div>
                <div class="mb-3" v-if="rule.config.position === 'index'">
                  <label class="g-label">插入索引</label>
                  <GInputNumber v-model="rule.config.index" :min="0" @change="buildPreview" />
                </div>
                <div class="mb-3">
                  <label class="g-label">添加内容</label>
                  <GInput
                    v-model="rule.config.content"
                    placeholder="输入要添加的字符"
                    @input="buildPreview"
                  />
                </div>
              </template>

              <template v-else-if="rule.type === 'delete'">
                <div class="mb-3">
                  <label class="g-label">删除位置</label>
                  <GSelect
                    v-model="rule.config.position"
                    :options="[
                      { label: '开头 N 个', value: 'start' },
                      { label: '结尾 N 个', value: 'end' },
                      { label: '指定范围', value: 'index' }
                    ]"
                    placeholder="选择位置"
                    @change="buildPreview"
                  />
                </div>
                <div class="mb-3" v-if="rule.config.position === 'index'">
                  <label class="g-label">起始位置</label>
                  <GInputNumber v-model="rule.config.index" :min="0" @change="buildPreview" />
                </div>
                <div class="mb-3">
                  <label class="g-label">删除数量</label>
                  <GInputNumber v-model="rule.config.deleteCount" :min="1" @change="buildPreview" />
                </div>
              </template>

              <template v-else-if="rule.type === 'numbering'">
                <div class="mb-3">
                  <label class="g-label">模板</label>
                  <div class="flex items-center gap-2">
                    <GInput
                      v-model="rule.config.template"
                      class="flex-1"
                      placeholder="{name}-{index}"
                      @input="buildPreview"
                    />
                    <Info
                      :size="15"
                      class="text-gray-400 shrink-0 cursor-help"
                      title="可用变量：{name} 原名，{index} 编号"
                    />
                  </div>
                </div>
                <div class="grid grid-cols-2 gap-4 mb-3">
                  <div>
                    <label class="g-label">起始编号</label>
                    <GInputNumber v-model="rule.config.start" :min="0" @change="buildPreview" />
                  </div>
                  <div>
                    <label class="g-label">位数</label>
                    <GInputNumber v-model="rule.config.digit" :min="1" :max="6" @change="buildPreview" />
                  </div>
                </div>
              </template>

              <template v-else-if="rule.type === 'case'">
                <div class="mb-3">
                  <label class="g-label">转换类型</label>
                  <GRadioGroup v-model="rule.config.type" @change="buildPreview">
                    <GRadio value="lower" label="全部小写" />
                    <GRadio value="upper" label="全部大写" />
                  </GRadioGroup>
                </div>
              </template>
            </div>
          </div>

          <button
            type="button"
            class="mt-3 w-full h-10 inline-flex items-center justify-center rounded-sm border border-dashed border-gray-200 bg-gray-50 text-gray-600 text-[13px] transition-colors hover:border-link hover:text-link hover:bg-info-light/50"
            @click="handleAddRule('replace')"
          >
            <Plus :size="14" class="mr-1.5" /> 继续添加规则
          </button>
        </div>

        <div class="mt-4">
          <GCheckbox v-model="ignoreExtension" @change="buildPreview">
            忽略扩展名（保持后缀不变）
          </GCheckbox>
        </div>

        <div class="mt-5 pt-4 border-t border-dashed border-gray-200">
          <button
            type="button"
            class="w-full h-9 inline-flex items-center justify-center gap-2 rounded-sm text-[13px] font-medium bg-info-light text-link border border-link/20 transition-colors hover:bg-link hover:border-link hover:text-white"
            @click="showSaveRuleDialog = true"
          >
            <Plus :size="14" />
            <span>将规则添加到常用组合</span>
          </button>
        </div>
      </div>

      <!-- 右侧面板：预览 -->
      <div class="w-[55%] max-md:w-full flex flex-col bg-gray-50">
        <div class="flex items-center justify-between px-4 py-3 bg-white shadow-[0_1px_0_0_rgba(0,0,0,0.08)]">
          <span class="text-sm font-semibold text-gray-900">预览</span>
          <span class="text-xs text-gray-500">{{ previewList.length }} 个文件</span>
        </div>

        <div v-if="previewList.length > 0" class="flex-1 overflow-y-auto p-4 max-md:max-h-[50vh]">
          <div
            v-for="(item, index) in previewList"
            :key="item.id"
            class="bg-white rounded-md px-4 py-3 mb-2 shadow-border transition-all hover:bg-gray-50"
            :class="{ 'ring-1 ring-link bg-info-light/40 hover:bg-info-light/40': item.from !== item.to }"
          >
            <div class="flex items-center gap-3">
              <Folder v-if="item.isDir" :size="18" class="text-gray-500 shrink-0" />
              <FileIcon v-else :size="18" class="text-gray-500 shrink-0" />
              <div class="flex-1 flex items-center gap-3 min-w-0">
                <span class="flex-1 text-[13px] text-gray-500 truncate line-through opacity-70" :title="item.from">{{ item.from }}</span>
                <ArrowRight
                  :size="14"
                  class="shrink-0"
                  :class="item.from !== item.to ? 'text-link' : 'text-gray-500'"
                />
                <GInput
                  v-model="item.to"
                  size="small"
                  class="flex-1 min-w-0"
                  placeholder="输入新文件名"
                  @change="handleManualRename(index, item.to)"
                />
              </div>
            </div>
          </div>
        </div>

        <GEmpty v-else description="暂无文件" />
      </div>
    </div>

    <template #footer>
      <GButton @click="handleCancel">取消</GButton>
      <GButton type="primary" :disabled="!hasChanges" @click="handleSubmit">确定</GButton>
    </template>
  </GDialog>

  <!-- Save Rule Dialog -->
  <GDialog v-model="showSaveRuleDialog" title="保存重命名规则" width="480px">
    <label class="g-label">规则名称</label>
    <GInput v-model="ruleNameInput" placeholder="输入规则名称，如：删除前缀" @enter="handleSaveRule" />
    <template #footer>
      <GButton @click="showSaveRuleDialog = false">取消</GButton>
      <GButton type="primary" @click="handleSaveRule">保存</GButton>
    </template>
  </GDialog>
</template>

<script setup>
import { ref, computed, watch } from 'vue'
import {
  Folder, File as FileIcon, Info, Plus, Trash2, X, ArrowRight
} from 'lucide-vue-next'
import { toast } from '@/utils/toast'
import {
  GButton, GCheckbox, GDialog, GEmpty, GInput, GInputNumber, GRadio, GRadioGroup, GSelect
} from '@/components/ui'
import { renameRuleApi } from '@/api/renameRules'

const props = defineProps({
  modelValue: {
    type: Boolean,
    default: false
  },
  mode: {
    type: String,
    required: true
  },
  files: {
    type: Array,
    default: () => []
  }
})

const emit = defineEmits(['update:modelValue', 'confirm', 'close'])

const dialogVisible = ref(false)
const ignoreExtension = ref(true)
const ruleList = ref([{
  id: 1,
  type: 'replace',
  config: {
    find: '',
    replace: '',
    useRegex: false,
    scope: 'name',
    matchCase: false,
    matchFirst: false
  }
}])
const previewList = ref([])
const renameRules = ref([])
const ruleNameInput = ref('')
const showSaveRuleDialog = ref(false)
const currentRuleId = ref(null)

const hasChanges = computed(() => {
  return previewList.value.some(item => item.from !== item.to)
})

watch(() => props.modelValue, (val) => {
  dialogVisible.value = val
  if (val) {
    loadRenameRules()
    buildPreview()
  }
})

watch(dialogVisible, (val) => {
  emit('update:modelValue', val)
})

watch(() => props.files, () => {
  if (dialogVisible.value) {
    buildPreview()
  }
}, { deep: true })

const loadRenameRules = async () => {
  try {
    const res = await renameRuleApi.getAll()
    if (res && res.data) {
      renameRules.value = res.data
    }
  } catch (e) {
    console.error('加载重命名规则失败:', e)
    renameRules.value = []
  }
}

const handleSaveRule = async () => {
  if (!ruleNameInput.value.trim()) {
    toast.warning('请输入规则名称')
    return
  }

  const rule = {
    name: ruleNameInput.value.trim(),
    rules: ruleList.value.map(r => ({
      type: r.type,
      config: { ...r.config }
    })),
    ignoreExtension: ignoreExtension.value
  }

  try {
    const res = await renameRuleApi.create(rule)
    if (res && res.success) {
      await loadRenameRules()
      showSaveRuleDialog.value = false
      ruleNameInput.value = ''
      toast.success('规则保存成功')
    } else {
      toast.error(res?.message || '保存失败')
    }
  } catch (e) {
    console.error('保存重命名规则失败:', e)
    toast.error('保存失败：' + (e?.message || '网络错误'))
  }
}

const handleApplyRule = (rule) => {
  if (rule.rules && Array.isArray(rule.rules)) {
    ruleList.value = rule.rules.map((r, index) => ({
      id: Date.now() + index,
      type: r.type,
      config: { ...r.config }
    }))
  } else {
    ruleList.value = [{
      id: Date.now(),
      type: rule.mode || rule.type,
      config: {
        ...rule.replaceConfig,
        ...rule.addDeleteConfig,
        ...rule.numberingConfig,
        ...rule.caseConfig
      }
    }]
  }
  ignoreExtension.value = rule.ignoreExtension
  buildPreview()
  toast.success(`已应用规则：${rule.name}`)
}

const handleApplyQuickRule = (rule) => {
  handleApplyRule(rule)
  toast.success(`已应用规则: ${rule.name}`)
}

const handleDeleteRule = async (index) => {
  const rule = renameRules.value[index]
  if (!rule || !rule.id) return

  try {
    const res = await renameRuleApi.delete(rule.id)
    if (res && res.success) {
      await loadRenameRules()
    } else {
      toast.error(res?.message || '删除失败')
    }
  } catch (e) {
    console.error('删除重命名规则失败:', e)
    toast.error('删除失败：' + (e?.message || '网络错误'))
  }
}

const handleAddRule = (type) => {
  const newRule = {
    id: Date.now(),
    type: type,
    config: getDefaultConfigForType(type)
  }
  ruleList.value.push(newRule)
  buildPreview()
}

const onRuleTypeChange = (rule) => {
  if (!rule.config) {
    rule.config = getDefaultConfigForType(rule.type)
  }
  buildPreview()
}

const getDefaultConfigForType = (type) => {
  switch (type) {
    case 'replace':
      return { find: '', replace: '', useRegex: false, scope: 'name', matchCase: false, matchFirst: false }
    case 'add':
      return { content: '', position: 'start', index: 0 }
    case 'delete':
      return { position: 'start', index: 0, deleteCount: 1 }
    case 'numbering':
      return { template: '{name}-{index}', start: 1, step: 1, digit: 1 }
    case 'case':
      return { type: 'lower' }
    default:
      return {}
  }
}

const handleRemoveRule = (index) => {
  if (ruleList.value.length <= 1) return
  const removedRule = ruleList.value[index]
  ruleList.value.splice(index, 1)
  if (currentRuleId.value === removedRule.id) {
    currentRuleId.value = ruleList.value[Math.min(index, ruleList.value.length - 1)].id
  }
  buildPreview()
}

const buildPreview = () => {
  const files = props.files.filter(f => f)
  previewList.value = files.map((f, i) => {
    const fullName = String(f.name || '')
    const isDir = !!f.isDir
    const extIndex = !isDir ? fullName.lastIndexOf('.') : -1
    let nameBody = fullName
    let ext = ''

    if (!isDir && extIndex > 0 && extIndex < fullName.length - 1) {
      nameBody = fullName.slice(0, extIndex)
      ext = fullName.slice(extIndex + 1)
    }

    let resultStr = nameBody
    let processedExt = ext

    for (const rule of ruleList.value) {
      try {
        if (rule.type === 'replace') {
          const { find, replace, scope, matchCase, matchFirst } = rule.config
          if (find) {
            const target = (ignoreExtension.value || scope === 'name') ? nameBody :
                          (scope === 'ext' ? ext : fullName)
            let regexFlags = 'g'
            if (!matchCase) regexFlags += 'i'

            if (scope === 'regex' || rule.config.useRegex) {
              const regex = new RegExp(find, regexFlags)
              if (scope === 'ext') {
                processedExt = processedExt.replace(regex, replace)
              } else if (ignoreExtension.value || scope === 'name') {
                resultStr = resultStr.replace(regex, replace)
              } else {
                resultStr = resultStr.replace(regex, replace)
              }
            } else {
              if (matchFirst) {
                if (scope === 'ext') {
                  processedExt = processedExt.split(find).join(replace)
                } else if (ignoreExtension.value || scope === 'name') {
                  resultStr = resultStr.split(find).join(replace)
                } else {
                  resultStr = resultStr.replace(find, replace)
                }
              } else {
                if (scope === 'ext') {
                  processedExt = processedExt.split(find).join(replace)
                } else if (ignoreExtension.value || scope === 'name') {
                  resultStr = resultStr.split(find).join(replace)
                } else {
                  resultStr = resultStr.split(find).join(replace)
                }
              }
            }
          }
        } else if (rule.type === 'add') {
          const { content, position, index } = rule.config
          const base = resultStr
          let s = base
          if (position === 'start') s = (content || '') + s
          else if (position === 'end') s = s + (content || '')
          else {
            const safeIndex = Math.min(Math.max(Number(index) || 0, 0), s.length)
            s = s.slice(0, safeIndex) + (content || '') + s.slice(safeIndex)
          }
          resultStr = s
        } else if (rule.type === 'delete') {
          const { position, index, deleteCount } = rule.config
          const base = resultStr
          let s = base
          const n = Math.max(Number(deleteCount) || 1, 1)
          if (position === 'start') s = s.slice(n)
          else if (position === 'end') s = s.slice(0, Math.max(0, s.length - n))
          else {
            const safeIndex = Math.min(Math.max(Number(index) || 0, 0), s.length)
            s = s.slice(0, safeIndex) + s.slice(safeIndex + n)
          }
          resultStr = s
        } else if (rule.type === 'numbering') {
          const { template, start, step, digit } = rule.config
          const idx = (Number(start) || 0) + i * (Number(step) || 1)
          const idxStr = String(idx).padStart(Math.max(Number(digit) || 1, 1), '0')
          resultStr = String(template || '{name}-{index}')
            .replaceAll('{index}', idxStr)
            .replaceAll('{name}', nameBody)
        } else if (rule.type === 'case') {
          const base = resultStr
          resultStr = rule.config.type === 'upper' ? base.toUpperCase() : base.toLowerCase()
        }
      } catch (e) {
        console.error('规则应用失败:', rule.type, e)
      }
    }

    let finalName
    if (isDir) {
      finalName = resultStr
    } else if (ignoreExtension.value) {
      finalName = resultStr + (ext ? '.' + ext : '')
    } else {
      finalName = resultStr + (processedExt ? '.' + processedExt : '')
    }

    return { id: f.id, from: fullName, to: finalName, path: f.path, isDir }
  })
}

const handleManualRename = (index, newName) => {
  if (previewList.value[index]) {
    previewList.value[index].to = newName
  }
}

const handleSubmit = async () => {
  const items = previewList.value.filter(i => i && i.from !== i.to)
  if (!items.length) {
    toast.info('没有需要重命名的文件')
    dialogVisible.value = false
    return
  }
  emit('confirm', { items, mode: props.mode })
  dialogVisible.value = false
}

const handleCancel = () => {
  dialogVisible.value = false
}

const handleClose = () => {
  emit('close')
}
</script>
