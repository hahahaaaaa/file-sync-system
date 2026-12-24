# Geist UI 组件库（`src/components/ui`）

Vercel Geist 设计系统的基础组件库，供视图重写使用。全部基于 Tailwind 类（令牌见 `tailwind.config.js`），图标统一用 `lucide-vue-next`。所有组件为 `<script setup>`，带 `v-model` 的组件均基于 `defineModel`。

统一导入：

```js
import { GButton, GInput, GTable /* ... */ } from '@/components/ui'
```

演示页：`/playground`（`src/views/Playground.vue`）。

通用约定：

- `size` 仅取 `'default' | 'small'`（default：h-9 text-sm；small：h-8 text-[13px]）。
- 所有可输入组件禁用态统一为 `disabled` prop。
- 弹层类组件（GSelect/GDropdown）点击外部自动关闭；GDialog/GDrawer 额外支持 Esc 关闭与 body 滚动锁定。

---

## GButton

Props：`type`(`primary|secondary|danger|text`，默认 `secondary`)、`size`、`loading`、`disabled`、`icon`(lucide 图标名字符串，如 `'Plus'`)。
Events：`click`。Slots：默认（按钮文本）。

```vue
<GButton type="primary" icon="Plus" :loading="saving" @click="save">新建任务</GButton>
```

## GInput

`v-model`（String|Number）。Props：`placeholder`、`disabled`、`clearable`、`size`、`type`(默认 `text`)。
Events：`input` / `change`(值) / `focus` / `blur` / `enter`(值)。

```vue
<GInput v-model="keyword" placeholder="搜索文件" clearable @enter="search" />
```

## GTextarea

`v-model`。Props：`rows`(默认 3)、`placeholder`、`disabled`。Events：`input` / `change`。

```vue
<GTextarea v-model="remark" :rows="4" placeholder="备注" />
```

## GSelect

`v-model`（单选为 option 的 `value`；`multiple` 时为 value 数组）。
Props：`options`(`[{ label, value }]`)、`placeholder`(默认 `'请选择'`)、`disabled`、`clearable`、`multiple`、`size`。
Events：`change`(值) / `visible-change`(bool)。
Slots：默认（完全自定义下拉面板内容；不传则按 `options` 渲染）。

```vue
<GSelect v-model="cloud" :options="[{ label: '115 网盘', value: '115' }]" clearable @change="load" />
```

## GInputNumber

`v-model`（Number，可清空为 `undefined`）。Props：`min`(默认 -Infinity)、`max`(默认 Infinity)、`step`(默认 1)、`disabled`。
Events：`change`(值)。输入文本失焦/回车时收敛到 [min, max]；右侧上下步进按钮。

```vue
<GInputNumber v-model="concurrency" :min="1" :max="10" />
```

## GSwitch

`v-model`（Boolean）。Props：`disabled`。Events：`change`(bool)。

```vue
<GSwitch v-model="enabled" />
```

## GCheckbox

`v-model`（Boolean）。Props：`label`、`indeterminate`、`disabled`。Events：`change`(bool)。Slots：默认（替代 label）。

```vue
<GCheckbox v-model="checkedAll" :indeterminate="someChecked" label="全选" />
```

## GRadioGroup + GRadio

`GRadioGroup`：`v-model`（选中的 value）。Props：`disabled`（整组禁用）。Events：`change`(值)。Slots：默认（放 GRadio）。
`GRadio` Props：`value`(必填)、`label`、`disabled`。Slots：默认（替代 label）。**GRadio 必须放在 GRadioGroup 内使用。**

```vue
<GRadioGroup v-model="mode">
  <GRadio value="sync" label="同步" />
  <GRadio value="backup" label="备份" />
</GRadioGroup>
```

## GSlider

`v-model`（Number）。Props：`min`(0)、`max`(100)、`step`(1)、`disabled`、`showValue`(右侧显示当前值)。Events：`change`(值)。支持拖拽与键盘方向键。

```vue
<GSlider v-model="percent" :step="10" show-value />
```

## GDialog

`v-model`（Boolean，控制显示）。Props：`title`、`width`(默认 `'600px'`，max-width 自动限制为 `calc(100vw - 32px)`)、`showClose`(默认 true)、`closeOnOverlay`(默认 true)。
Events：`close`（任何途径关闭时触发，含 Esc/遮罩/X）。
Slots：默认（body）/ `title` / `footer`（提供才渲染，自带右对齐 gap-3 布局）。
Teleport 到 body，遮罩 `hsla(0,0%,98%,0.8)` + backdrop-blur。

```vue
<GDialog v-model="visible" title="编辑任务" width="520px">
  <GInput v-model="name" placeholder="任务名称" />
  <template #footer>
    <GButton @click="visible = false">取消</GButton>
    <GButton type="primary" @click="save">保存</GButton>
  </template>
</GDialog>
```

## GDrawer

API 同 GDialog，差异：Props `size`(默认 `'480px'`，抽屉宽度)、`direction`(`rtl` 默认 / `ltr`)。

```vue
<GDrawer v-model="visible" title="详情" size="420px">
  <p>内容</p>
  <template #footer><GButton @click="visible = false">关闭</GButton></template>
</GDrawer>
```

## GTag

Props：`type`(`success|warning|danger|info|blue`，默认 `info`)。Slots：默认。

```vue
<GTag type="success">运行中</GTag>
```

## GProgress

Props：`percentage`(Number)、`status`(`''|success|exception`，默认 `''` 为 link 蓝)、`showText`(默认 true)。

```vue
<GProgress :percentage="62" status="exception" />
```

## GAlert

Props：`type`(`success|warning|error|info`，默认 `info`)、`title`。Slots：默认（补充说明文本）。

```vue
<GAlert type="warning" title="空间不足">云盘剩余空间不足 10%。</GAlert>
```

## GEmpty

Props：`description`(默认 `'暂无数据'`)。Slots：默认（替代文字）/ `icon`（替代图标）。

```vue
<GEmpty description="暂无同步任务" />
```

## GSpin

Props：`size`(默认 20)、`text`。

```vue
<GSpin text="加载中..." />
```

## GTabs

`v-model`（激活 tab 的 `name`）。Props：`tabs`(`[{ label, name }]`)。Events：`change`(name)。
Slots：`nav`（不传 `tabs` 时完全自定义导航）/ 默认（导航下方内容区，父组件按 `v-model` 值自行条件渲染）。

```vue
<GTabs v-model="tab" :tabs="[{ label: '概览', name: 'a' }, { label: '记录', name: 'b' }]">
  <div v-if="tab === 'a'">概览内容</div>
</GTabs>
```

## GTable

Props：

- `data`（行数组）
- `columns`（必填）：`[{ key, label, width?, align?: 'left'|'center'|'right', sortable?, slot? }]`
  - `slot` 配置后，该列单元格通过作用域插槽 `#cell-<slot>` 自定义
- `rowKey`（行唯一键字段名，勾选/排序需要）
- `selection`（Boolean，显示勾选列，含表头全选/半选）
- `loading`（表体加载态）
- `emptyText`（默认 `'暂无数据'`）

Events：

- `selection-change`(rows) — 勾选变化，抛出选中行数组
- `sort-change`({ key, order }) — order 为 `'asc' | 'desc' | ''`；**组件不本地排序**，由调用方重新取数或自行排序

Slots：`cell-<columns[].slot>`，作用域参数 `{ row, index, value }`。
Expose：`clearSelection()`（通过 ref 调用）。

```vue
<GTable
  :data="rows"
  :columns="[
    { key: 'name', label: '名称', sortable: true },
    { key: 'status', label: '状态', width: '100px', slot: 'status' },
    { key: 'ops', label: '操作', width: '120px', align: 'right', slot: 'ops' }
  ]"
  row-key="id"
  selection
  :loading="loading"
  @selection-change="sel = $event"
  @sort-change="fetchList"
>
  <template #cell-status="{ row }"><GTag type="success">{{ row.status }}</GTag></template>
  <template #cell-ops="{ row }"><GButton size="small" type="text" @click="edit(row)">编辑</GButton></template>
</GTable>
```

## GPagination

`v-model`（当前页，Number）+ `v-model:page-size`（每页条数，默认 20）。
Props：`total`(默认 0)、`layout`（逗号分隔字符串，支持 `total, prev, pager, next`，默认全含）。
Events：`change`({ page, pageSize })。页码窗口自动折叠为 `…`。

```vue
<GPagination v-model="page" v-model:page-size="size" :total="total" @change="fetchList" />
```

## GDropdown

Props：`items`(`[{ label, command, disabled?, divided? }]`，`divided` 在该项上方画分隔线)、`placement`(`bottom-start` 默认 / `bottom-end`)。
Events：`command`(item.command)。Slots：`trigger`（触发元素，点击切换）。

```vue
<GDropdown :items="[{ label: '编辑', command: 'edit' }, { label: '删除', command: 'del', divided: true }]" @command="onCmd">
  <template #trigger><GButton icon="ChevronDown">更多</GButton></template>
</GDropdown>
```

## GBreadcrumb

Props：`items`(`[{ label, to? }]`)。最后一项自动渲染为当前页（灰 900 加粗，不跳转）；中间项带 `to` 时用 `router-link`。

```vue
<GBreadcrumb :items="[{ label: '文件', to: '/files' }, { label: '电影' }]" />
```

## GToast（host 组件）

读取 `@/utils/toast` 的 `toastState` 渲染全局消息。**每个应用只需挂载一次**（App 外壳内）。业务代码不直接使用本组件，调用：

```js
import { toast } from '@/utils/toast'
toast.success('已保存')            // 默认 3s
toast.error('失败', 5000)          // error 默认 4s，可传 duration 覆盖
toast.warning('注意')
toast.info('提示')
```

## GConfirm（host 组件）

读取 `@/utils/confirm` 的 `confirmState`，内部用 GDialog 渲染。**每个应用只需挂载一次**（App 外壳内）。业务代码调用：

```js
import { confirmDialog } from '@/utils/confirm'
try {
  await confirmDialog('确定删除？此操作不可恢复。', '删除确认')
  // 用户点了确定
} catch {
  // 用户取消 / 关闭（reject('cancel')）
}
```

`confirmDialog(message, title?, options?)`：options 支持 `type`（`'warning'` 时确定按钮为 danger 红，其余为 primary）、`confirmButtonText`、`cancelButtonText`。
