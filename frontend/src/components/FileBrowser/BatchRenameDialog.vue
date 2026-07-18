<template>
  <el-dialog
    v-model="dialogVisible"
    width="900px"
    class="batch-rename-dialog vercel-dialog"
    :show-close="false"
    :close-on-click-modal="false"
    @close="handleClose"
  >
    <template #header>
      <div class="dialog-header">
        <span class="dialog-title">批量重命名</span>
        <div class="dialog-actions">
          <el-button link @click="handleCancel" class="close-btn">
            <el-icon><Close /></el-icon>
          </el-button>
        </div>
      </div>
    </template>

    <div class="batch-rename-body">
      <div class="left-panel">
        <div class="quick-rules-section" v-if="renameRules.length > 0">
          <div class="section-label">常用组合</div>
          <div class="quick-rule-tags">
            <el-tag
              v-for="(rule, index) in renameRules.slice(0, 5)"
              :key="rule.id"
              class="quick-rule-tag vercel-tag-blue"
              @click="handleApplyQuickRule(rule)"
              closable
              @close.stop="handleDeleteRule(index)"
            >
              {{ rule.name.length > 12 ? rule.name.slice(0, 12) + '...' : rule.name }}
            </el-tag>
          </div>
        </div>

        <div class="rules-vertical-list">
          <div
            v-for="(rule, index) in ruleList"
            :key="rule.id"
            class="rule-card vercel-card"
          >
            <div class="rule-card-header">
              <span class="rule-index">规则 {{ index + 1 }}</span>
              <el-button
                link
                size="small"
                class="remove-rule-btn"
                @click="handleRemoveRule(index)"
                :disabled="ruleList.length === 1"
              >
                <el-icon><Delete /></el-icon> 删除
              </el-button>
            </div>

            <div class="rule-card-body">
              <div class="form-row">
                <label class="form-label">选择重命名规则</label>
                <div class="form-control">
                  <el-select v-model="rule.type" @change="onRuleTypeChange(rule)" placeholder="选择规则类型">
                    <el-option label="查找替换" value="replace" />
                    <el-option label="添加字符" value="add" />
                    <el-option label="删除字符" value="delete" />
                    <el-option label="编号规则" value="numbering" />
                    <el-option label="大小写转换" value="case" />
                  </el-select>
                </div>
              </div>

              <template v-if="rule.type === 'replace'">
                <div class="form-row">
                  <label class="form-label">查找类型</label>
                  <div class="form-control">
                    <el-select v-model="rule.config.scope" @change="buildPreview" placeholder="选择查找类型">
                      <el-option label="常规查找" value="name" />
                      <el-option label="正则查找" value="regex" />
                      <el-option label="扩展名查找" value="ext" />
                    </el-select>
                  </div>
                </div>
                <div class="form-row">
                  <label class="form-label">查找字符</label>
                  <div class="form-control">
                    <el-input
                      v-model="rule.config.find"
                      placeholder="最多输入 255 个字"
                      @input="buildPreview"
                    />
                  </div>
                </div>
                <div class="form-row">
                  <label class="form-label">替换为</label>
                  <div class="form-control">
                    <el-input
                      v-model="rule.config.replace"
                      placeholder="最多输入 255 个字"
                      @input="buildPreview"
                    />
                  </div>
                </div>
                <div class="checkbox-row">
                  <el-checkbox v-model="rule.config.matchCase" @change="buildPreview">
                    匹配大小写字母
                  </el-checkbox>
                  <el-checkbox v-model="rule.config.matchFirst" @change="buildPreview">
                    仅匹配第一个 (文件名中如有多个)
                  </el-checkbox>
                </div>
              </template>

              <template v-else-if="rule.type === 'add'">
                <div class="form-row">
                  <label class="form-label">插入位置</label>
                  <div class="form-control">
                    <el-select v-model="rule.config.position" @change="buildPreview" placeholder="选择位置">
                      <el-option label="开头" value="start" />
                      <el-option label="结尾" value="end" />
                      <el-option label="指定位置" value="index" />
                    </el-select>
                  </div>
                </div>
                <div class="form-row" v-if="rule.config.position === 'index'">
                  <label class="form-label">插入索引</label>
                  <div class="form-control">
                    <el-input-number v-model="rule.config.index" :min="0" @change="buildPreview" controls-position="right" />
                  </div>
                </div>
                <div class="form-row">
                  <label class="form-label">添加内容</label>
                  <div class="form-control">
                    <el-input
                      v-model="rule.config.content"
                      placeholder="输入要添加的字符"
                      @input="buildPreview"
                    />
                  </div>
                </div>
              </template>

              <template v-else-if="rule.type === 'delete'">
                <div class="form-row">
                  <label class="form-label">删除位置</label>
                  <div class="form-control">
                    <el-select v-model="rule.config.position" @change="buildPreview" placeholder="选择位置">
                      <el-option label="开头 N 个" value="start" />
                      <el-option label="结尾 N 个" value="end" />
                      <el-option label="指定范围" value="index" />
                    </el-select>
                  </div>
                </div>
                <div class="form-row" v-if="rule.config.position === 'index'">
                  <label class="form-label">起始位置</label>
                  <div class="form-control">
                    <el-input-number v-model="rule.config.index" :min="0" @change="buildPreview" controls-position="right" />
                  </div>
                </div>
                <div class="form-row">
                  <label class="form-label">删除数量</label>
                  <div class="form-control">
                    <el-input-number v-model="rule.config.deleteCount" :min="1" @change="buildPreview" controls-position="right" />
                  </div>
                </div>
              </template>

              <template v-else-if="rule.type === 'numbering'">
                <div class="form-row">
                  <label class="form-label">模板</label>
                  <div class="form-control">
                    <el-input
                      v-model="rule.config.template"
                      placeholder="{name}-{index}"
                      @input="buildPreview"
                    >
                      <template #append>
                        <el-tooltip content="可用变量：{name} 原名，{index} 编号" placement="top">
                          <el-icon><InfoFilled /></el-icon>
                        </el-tooltip>
                      </template>
                    </el-input>
                  </div>
                </div>
                <div class="form-row-inline">
                  <div class="form-row-half">
                    <label class="form-label">起始编号</label>
                    <div class="form-control">
                      <el-input-number v-model="rule.config.start" :min="0" @change="buildPreview" controls-position="right" />
                    </div>
                  </div>
                  <div class="form-row-half">
                    <label class="form-label">位数</label>
                    <div class="form-control">
                      <el-input-number v-model="rule.config.digit" :min="1" :max="6" @change="buildPreview" controls-position="right" />
                    </div>
                  </div>
                </div>
              </template>

              <template v-else-if="rule.type === 'case'">
                <div class="form-row">
                  <label class="form-label">转换类型</label>
                  <div class="form-control">
                    <el-radio-group v-model="rule.config.type" @change="buildPreview">
                      <el-radio label="lower">全部小写</el-radio>
                      <el-radio label="upper">全部大写</el-radio>
                    </el-radio-group>
                  </div>
                </div>
              </template>
            </div>
          </div>

          <el-button class="add-rule-btn-bottom vercel-btn-secondary" @click="handleAddRule('replace')" block>
            <el-icon><Plus /></el-icon> 继续添加规则
          </el-button>
        </div>

        <div class="form-item checkbox-group" style="margin-top: 16px;">
          <el-checkbox v-model="ignoreExtension" @change="buildPreview">
            忽略扩展名（保持后缀不变）
          </el-checkbox>
        </div>

        <div class="rule-extension">
          <el-button
            type="primary"
            plain
            size="default"
            @click="showSaveRuleDialog = true"
            class="save-rule-btn vercel-btn-secondary"
          >
            <el-icon><Plus /></el-icon>
            <span>将规则添加到常用组合</span>
          </el-button>
        </div>
      </div>

      <div class="right-panel">
        <div class="preview-header">
          <span class="preview-title">预览</span>
          <span class="preview-count">{{ previewList.length }} 个文件</span>
        </div>

        <div class="preview-list" v-if="previewList.length > 0">
          <div
            v-for="(item, index) in previewList"
            :key="item.id"
            class="preview-item vercel-card"
            :class="{ 'is-modified': item.from !== item.to }"
          >
            <div class="preview-file-info">
              <el-icon class="file-icon"><Folder v-if="item.isDir" /><Document v-else /></el-icon>
              <div class="name-comparison">
                <span class="old-name" :title="item.from">{{ item.from }}</span>
                <el-icon class="arrow-icon"><Right /></el-icon>
                <el-input
                  v-model="item.to"
                  size="small"
                  class="new-name-input"
                  placeholder="输入新文件名"
                  @change="handleManualRename(index, item.to)"
                />
              </div>
            </div>
          </div>
        </div>

        <el-empty v-else description="暂无文件" />
      </div>
    </div>

    <template #footer>
      <div class="dialog-footer">
        <el-button @click="handleCancel" class="vercel-btn-secondary">取消</el-button>
        <el-button type="primary" @click="handleSubmit" :disabled="!hasChanges" class="vercel-btn-primary">
          确定
        </el-button>
      </div>
    </template>

    <!-- Save Rule Dialog -->
    <el-dialog v-model="showSaveRuleDialog" title="保存重命名规则" width="400px" append-to-body class="vercel-dialog">
      <el-form label-width="80px">
        <el-form-item label="规则名称">
          <el-input v-model="ruleNameInput" placeholder="输入规则名称，如：删除前缀" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="showSaveRuleDialog = false" class="vercel-btn-secondary">取消</el-button>
        <el-button type="primary" @click="handleSaveRule" class="vercel-btn-primary">保存</el-button>
      </template>
    </el-dialog>
  </el-dialog>
</template>

<script setup>
import { ref, computed, watch } from 'vue'
import {
  Folder, Document, InfoFilled, Plus, Delete, Close, Right
} from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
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
    ElMessage.warning('请输入规则名称')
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
      ElMessage.success('规则保存成功')
    } else {
      ElMessage.error(res?.message || '保存失败')
    }
  } catch (e) {
    console.error('保存重命名规则失败:', e)
    ElMessage.error('保存失败：' + (e?.message || '网络错误'))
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
  ElMessage.success(`已应用规则：${rule.name}`)
}

const handleApplyQuickRule = (rule) => {
  handleApplyRule(rule)
  ElMessage.success(`已应用规则: ${rule.name}`)
}

const handleDeleteRule = async (index) => {
  const rule = renameRules.value[index]
  if (!rule || !rule.id) return

  try {
    const res = await renameRuleApi.delete(rule.id)
    if (res && res.success) {
      await loadRenameRules()
    } else {
      ElMessage.error(res?.message || '删除失败')
    }
  } catch (e) {
    console.error('删除重命名规则失败:', e)
    ElMessage.error('删除失败：' + (e?.message || '网络错误'))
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
    ElMessage.info('没有需要重命名的文件')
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

<style scoped lang="scss">
.batch-rename-dialog {
  :deep(.el-dialog__header) {
    margin: 0;
    padding: 0;
    border-bottom: var(--shadow-border);
  }

  :deep(.el-dialog__body) {
    padding: 0;
  }

  :deep(.el-dialog__footer) {
    border-top: var(--shadow-border);
    padding: var(--space-4) var(--space-5);
  }

  .dialog-header {
    display: flex;
    justify-content: space-between;
    align-items: center;
    padding: var(--space-4) var(--space-5);
    background: var(--pure-white);

    .dialog-title {
      font-size: 1rem;
      font-weight: 600;
      color: var(--gray-900);
    }

    .dialog-actions {
      display: flex;
      align-items: center;
      gap: var(--space-3);
      
      .close-btn {
        color: var(--gray-500);
        
        &:hover {
          color: var(--gray-900);
        }
      }
    }
  }

  .batch-rename-body {
    display: flex;
    height: 520px;
    overflow: hidden;
  }

  .left-panel {
    width: 45%;
    padding: var(--space-5);
    border-right: var(--shadow-border);
    overflow-y: auto;
    background: var(--pure-white);

    .quick-rules-section {
      margin-bottom: var(--space-4);

      .section-label {
        font-size: 0.75rem;
        color: var(--gray-500);
        margin-bottom: var(--space-2);
        text-transform: uppercase;
        letter-spacing: 0.05em;
        font-weight: 600;
      }

      .quick-rule-tags {
        display: flex;
        flex-wrap: wrap;
        gap: var(--space-2);

        .quick-rule-tag {
          cursor: pointer;
          transition: all var(--transition-fast);

          &:hover {
            transform: translateY(-1px);
            box-shadow: var(--shadow-subtle);
          }
        }
      }
    }

    .rules-vertical-list {
      margin-top: var(--space-4);

      .rule-card {
        border: var(--shadow-border);
        border-radius: var(--radius-md);
        padding: 0;
        margin-bottom: var(--space-5);
        background: var(--pure-white);
        transition: all var(--transition-fast);
        overflow: hidden;

        &:hover {
          border-color: var(--link-blue);
          box-shadow: var(--shadow-card);
        }

        .rule-card-header {
          display: flex;
          justify-content: space-between;
          align-items: center;
          padding: var(--space-3) var(--space-4);
          background: var(--gray-50);
          border-bottom: var(--shadow-border);

          .rule-index {
            font-size: 0.875rem;
            font-weight: 600;
            color: var(--gray-900);
          }

          .remove-rule-btn {
            color: var(--gray-500);
            padding: 4px 8px;
            height: 28px;
            font-size: 0.8125rem;
            border-radius: var(--radius-sm);
            transition: all var(--transition-fast);

            &:hover:not(.is-disabled) {
              color: var(--color-error);
              background-color: var(--color-error-light);
            }

            &.is-disabled {
              color: var(--gray-400);
              opacity: 0.6;
              cursor: not-allowed;
            }

            .el-icon {
              margin-right: 4px;
            }
          }
        }

        .rule-card-body {
          padding: var(--space-4);

          .form-row {
            display: flex;
            flex-direction: row;
            align-items: center;
            height: 40px;
            margin-bottom: var(--space-3);

            .form-label {
              width: 110px;
              font-size: 0.8125rem;
              color: var(--gray-600);
              text-align: left;
              flex-shrink: 0;
              white-space: nowrap;
              padding-right: var(--space-3);
            }

            .form-control {
              flex: 1;
              max-width: 240px;

              .el-select,
              .el-input,
              .el-input-number {
                width: 100%;
              }
            }
          }

          .form-row-inline {
            display: flex;
            gap: var(--space-4);
            margin-bottom: var(--space-3);
            padding-left: 0;

            .form-row-half {
              display: flex;
              align-items: center;

              .form-label {
                width: 50px;
                font-size: 0.8125rem;
                color: var(--gray-600);
                text-align: right;
                flex-shrink: 0;
                white-space: nowrap;
                padding-right: var(--space-2);
              }

              .form-control {
                width: 80px;

                .el-input-number {
                  width: 100%;
                }
              }
            }
          }

          .checkbox-row {
            padding-left: 0;
            display: flex;
            flex-direction: column;
            gap: 10px;
            margin-top: var(--space-3);

            .el-checkbox {
              margin-right: 0;
              font-size: 0.8125rem;
              height: 24px;
              display: flex;
              align-items: center;
              padding-left: 4px;

              .el-checkbox__label {
                font-size: 0.8125rem;
                color: var(--gray-600);
              }
            }
          }
        }
      }

      .add-rule-btn-bottom {
        margin-top: var(--space-3);
        height: 40px;
        border: 1px dashed var(--gray-200);
        background: var(--gray-50);
        color: var(--gray-600);
        font-size: 0.8125rem;
        border-radius: var(--radius-sm);
        transition: all var(--transition-fast);

        &:hover {
          border-color: var(--link-blue);
          color: var(--link-blue);
          background: rgba(0, 114, 245, 0.05);
        }

        .el-icon {
          margin-right: 6px;
        }
      }
    }

    .rule-extension {
      margin-top: var(--space-5);
      padding-top: var(--space-4);
      border-top: 1px dashed var(--gray-200);

      .save-rule-btn {
        width: 100%;
        height: 36px;
        display: flex;
        align-items: center;
        justify-content: center;
        gap: var(--space-2);
        border-radius: var(--radius-sm);
        font-size: 0.8125rem;
        font-weight: 500;
        transition: all var(--transition-fast);
        background: rgba(0, 114, 245, 0.08);
        border: 1px solid rgba(0, 114, 245, 0.2);
        color: var(--link-blue);

        &:hover {
          background: var(--link-blue);
          border-color: var(--link-blue);
          color: var(--pure-white);
        }
      }
    }
  }

  .right-panel {
    width: 55%;
    display: flex;
    flex-direction: column;
    background: var(--gray-50);

    .preview-header {
      display: flex;
      justify-content: space-between;
      align-items: center;
      padding: var(--space-3) var(--space-4);
      background: var(--pure-white);
      border-bottom: var(--shadow-border);

      .preview-title {
        font-size: 0.875rem;
        font-weight: 600;
        color: var(--gray-900);
      }

      .preview-count {
        font-size: 0.75rem;
        color: var(--gray-500);
      }
    }

    .preview-list {
      flex: 1;
      overflow-y: auto;
      padding: var(--space-4);

      .preview-item {
        background: var(--pure-white);
        border-radius: var(--radius-md);
        padding: var(--space-3) var(--space-4);
        margin-bottom: var(--space-2);
        border: var(--shadow-border);
        transition: all var(--transition-fast);

        &:hover {
          border-color: var(--gray-200);
          background: var(--gray-50);
        }

        &.is-modified {
          border-color: var(--link-blue);
          background: rgba(0, 114, 245, 0.04);

          .arrow-icon {
            color: var(--link-blue);
          }
        }

        .preview-file-info {
          display: flex;
          align-items: center;
          gap: var(--space-3);

          .file-icon {
            font-size: 1.125rem;
            color: var(--gray-500);
            flex-shrink: 0;
          }

          .name-comparison {
            flex: 1;
            display: flex;
            align-items: center;
            gap: var(--space-3);
            min-width: 0;

            .old-name {
              flex: 1;
              font-size: 0.8125rem;
              color: var(--gray-500);
              overflow: hidden;
              text-overflow: ellipsis;
              white-space: nowrap;
              text-decoration: line-through;
              opacity: 0.7;
            }

            .arrow-icon {
              font-size: 0.875rem;
              color: var(--gray-500);
              flex-shrink: 0;
            }

            .new-name-input {
              flex: 1;
              min-width: 0;

              :deep(.el-input__inner) {
                font-size: 0.8125rem;
                color: var(--gray-900);
                font-weight: 500;
              }
            }
          }
        }
      }
    }
  }
}

.dialog-footer {
  display: flex;
  justify-content: flex-end;
  gap: var(--space-3);
}

// Mobile responsive
@media (max-width: 768px) {
  .batch-rename-dialog {
    :deep(.el-dialog) {
      width: 95% !important;
      margin: 0 auto;
    }
    
    .batch-rename-body {
      flex-direction: column;
      height: auto;
      max-height: 70vh;
      overflow-y: auto;
    }
    
    .left-panel,
    .right-panel {
      width: 100%;
      border-right: none;
      border-bottom: var(--shadow-border);
      max-height: 50vh;
    }
    
    .right-panel {
      border-bottom: none;
    }
  }
}
</style>
