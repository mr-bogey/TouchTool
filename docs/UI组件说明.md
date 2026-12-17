# TouchTool 界面与交互组件说明

想找按钮或核对操作结果，可以从下表跳到对应截图。红框编号与图下说明对应，点击图片可查看原图。本文适用于 261214_0013 及以后的版本。

<a name="ui-index"></a>

## 按操作查找

| 我想做什么 | 去哪里找 | 操作提示 |
|---|---|---|
| 创建任务、开关触发器 | [任务页](#tasks) | 点右下角新增任务。点卡片进蓝图，点开关只改变对应的启动入口 |
| 把任务文件导入指定版本 | [打开方式与分享](#task-open-with) | 先看入口开头的版本标识，再选「导入任务」 |
| 找撤销、重做或辅助工具 | [蓝图顶栏](#toolbar) | 屏幕较窄时看第二行或更多菜单。搜索期间先退出搜索 |
| 查看任务正在执行哪一步 | [实时详细日志](#live-log) | 在顶层蓝图开启「记录日志细节」，打开「任务日志」跟踪当前动作和分支 |
| 修改参数、跟踪连线 | [卡片与针脚](#pins) · [针脚类型图鉴](针脚类型说明.md#类型表怎么看) | 点值控件编辑，点已连线的针脚跳到另一端 |
| 看清大任务的结构 | [平移](#pan) · [缩放](#zoom) · [整图总览](#overview) | 用「适应整图」查看全局，再定位到要编辑的卡片 |
| 筛选「获取控件信息」的输出 | [多选下拉浮层](#multi-select) · [显示类型示例](针脚类型说明.md#显示类型示例) | 勾选立即生效，清空后恢复按展开状态显示 |
| 给「查找控件」添加筛选条件 | [条件列表](#node-filter) | 选择「组合条件」并完全展开卡片，点「附加条件」编辑 |
| 测试找图、修改脚本 | [图片识别预览](#image-preview) · [脚本编辑器](#script) | 预览中的临时调整不写回卡片，脚本编辑完成后点「保存」 |
| 自选动态颜色 | [选择颜色](#color-picker-preview) | 点「动态颜色」行的文字打开悬浮窗，右侧开关控制是否启用 |
| 绑定或模拟手柄 | [配置手柄](#gamepad) · [发送手柄输入](#gamepad-send) | 前者接收实体手柄事件，后者向任务的虚拟屏发送输入 |
| 查权限与设置项 | [权限自检](#permissions) · [兼容性报告](#diagnostics) · [设置分组](#settings-groups) · [横屏布局](#landscape) | 先查缺少的权限，再按分组定位开关 |
| 查看 OCR 或 YOLO 插件 | [工具页](#tools) · [插件列表](#plugins) · [空列表](#no-plugins) | 安装插件后点刷新，点插件行查看系统应用详情 |
| 配置虚拟屏、预览或操作画面 | [虚拟屏管理](#screen-manager) · [建屏参数](#profile) · [应用选择](#app-picker) · [实时预览](#preview) · [可操作悬浮窗](#window) | 预览只查看画面，控制前确认标题栏显示「可操作」 |
| 托管、召回或查看屏幕状态 | [回桌面托管](#home-takeover) · [智能接管](#takeover) · [屏幕状态](#display-state) | 按屏号核对当前窗口，释放前先确认托管应用已召回 |

**相关说明**　[卡片用途与连线](卡片使用说明.md) · [针脚类型与渲染图](针脚类型说明.md) · [虚拟屏使用说明](虚拟屏使用说明.md)

**开发与维护**　[截图约定](#conventions) · [视觉规范](#visual) · [弹窗](#dialogs) · [交互规则](#rules) · [截图维护](#maintenance) · [总更新日志](../更新日志.md)

<a name="conventions"></a>

## 1. 文档约定

<a name="annotation"></a>

### 1.1 截图标注

新增或改动界面组件时，必须同步更新本页说明与对应截图。具体步骤见[截图生成与维护流程](#maintenance)。

- 红框：标出组件边界或可点击区域；
- 数字圆圈：与图片下方图例一一对应；
- 箭头：只用于表达点击/跳转方向，不单独编号；
- 标注不得遮挡按钮文字、输入值或错误提示；
- 每组图例从 1 开始，按从上到下、从左到右的顺序编号。同一操作的连续截图可以沿用上一张图的编号顺序。

原始截图放在 `docs/ui/images/src/`，带标注的成品放在 `docs/ui/images/`，标注坐标登记在 `docs/ui/annotations.json`。不要手工编辑带框的成品图。

<a name="states"></a>

### 1.2 状态与主题

- 截图默认使用浅色主题、中文界面、1440×3200 真机分辨率；
- 涉及深色主题差异的组件，另存 `*-dark.png`；
- 涉及选中/禁用/错误态的，至少补一张对应状态图；
- 截图前清理通知栏敏感信息，任务名、包名等可使用示例数据。

[↑ 返回操作索引](#ui-index)

<a name="visual"></a>

## 2. 全局视觉规范

| 项       | 规范                                                                                |
| -------- | ----------------------------------------------------------------------------------- |
| 设计体系 | Material 3，主题色由 `theme_primary` / `theme_primary_container` 等主题属性提供 |
| 圆角     | 卡片大圆角；分组行按 `rowCorner` 区分首/中/末行                                   |
| 间距     | 页面内边距、行间距、控件间距使用 `?attr/defaultPadding` / `?attr/defaultOffset` |
| 触控尺寸 | 图标按钮不小于 `?attr/iconButtonSize`，整行可点击区域不小于 48dp                  |
| 字体     | 标题 BodyLarge/TitleLarge；说明 BodySmall；按钮 LabelLarge                           |
| 选中态   | 选择组用实心主题色；开关用 Material Switch；多选用勾选框                            |
| 危险操作 | 删除、释放全部虚拟屏等必须二次确认，确认按钮使用危险语义                            |
| 错误提示 | 输入类弹窗在字段下方就地显示，不关闭弹窗；禁止只弹 Toast 后关闭                     |

<a name="theme"></a>

### 2.1 Material 3 Expressive 主题层

[<img src="ui/images/theme-expressive-settings.png" alt="设置页的主题主卡、分组标题、列表行与开关" width="396">](ui/images/theme-expressive-settings.png)

图例：

1. 页头主卡：`colorPrimary` 实心 + `colorOnPrimary` 内容；纯黑模式为黑底白字，动态取色开启时随自选色变化；
2. 分组标题：`Theme.TouchTool.SectionHeader`，`TitleSmall.Emphasized` + `colorPrimary`；
3. 列表行使用 `listItemCardViewStyle` 和 `colorSurfaceContainerHighest` 底色，组外侧圆角 20dp、相邻行圆角 8dp；
4. 开关：Material Switch，选中态使用主题主色。
5. 重启无障碍：已授予「写入安全设置」时，点主卡右上角的圆形箭头可手动重启。收到系统连接回调后才提示成功，主卡同步显示实际启用状态。权限自检摘要中的无障碍一项随连接状态刷新。

主题与组件取值：

| 项         | 取值                                                                                                      |
| ---------- | --------------------------------------------------------------------------------------------------------- |
| 主题父类   | `Theme.Material3Expressive.DayNight.NoActionBar`                                                          |
| 表面层级   | 页面用 `colorSurface`，列表行和任务卡用 `colorSurfaceContainerHighest`，蓝图卡片以 `colorSurfaceContainerLow` 为底，动态配色时混入主色容器色。浮动控件用 `canvasControlContainer`（`colorSurfaceContainerHigh`） |
| 圆角       | 卡片 16dp；列表行按 `rowCorner` 拼首/中/末行；悬浮控件胶囊或 16dp                                          |
| 字阶       | 分组标题 `TitleSmall.Emphasized`；任务卡标题 `BodyMedium.Emphasized`；对话框标题 `TitleLarge.Emphasized`；按钮 `LabelLarge` |
| 图标按钮   | `Theme.TouchTool.IconButton*` 继承 `Widget.Material3Expressive.Button.IconButton*`，尺寸 `?attr/iconButtonSize`（36dp），内边距 `?attr/iconButtonPadding` |
| 动态取色   | Android 12+ 且用户开启时按自选色生成调色板；未开启或选纯黑时使用 `theme_*` 固定中性色板；夜间由 `values-night` 覆盖 |
| 独立窗口   | 新打开的悬浮窗、Toast、虚拟屏预览经 `ThemeUtil.wrap` 应用设置页的昼夜模式和动态取色 |
| 桌面小组件 | RemoteViews 保留系统 TextView，使用 `LabelLarge.Emphasized` 字阶和 `widget_task_*` 颜色资源                                            |

[<img src="ui/images/theme-expressive-task-code.png" alt="任务代码编辑器的顶栏、工具 Chip 与编辑区" width="720">](ui/images/theme-expressive-task-code.png)

1. 顶栏：关闭图标、`TitleLarge.Emphasized` 标题与 Expressive 填充按钮「保存」；
2. 工具 Chip：Material 1.14 的 Chip 没有 Expressive 变体，统一使用 `Theme.TouchTool.Chip.Tool`（`colorSurfaceContainerHigh` 底、`colorOutlineVariant` 描边、`LabelLarge` 文字）；
3. 任务代码和脚本编辑器共用 `Theme.TouchTool.EditorClose` 关闭按钮和 `TextAppearance.TouchTool.Code` 等宽正文。编辑区使用 `colorSurfaceContainerHigh` 底色和 16dp 圆角，长文本在框内滚动。

[<img src="ui/images/ui-actions-dark.png" alt="任务代码插入动作的图标" width="312">](ui/images/ui-actions-dark.png) [<img src="ui/images/ui-plugin-dark.png" alt="暗色主题的插件刷新按钮" width="310">](ui/images/ui-plugin-dark.png)

在任务代码里点「插入动作」，在 ① 搜索框输入名称、拼音或说明关键字，点 ② 结果行插入模板。列表可滚动，取消会保留原文。已安装插件页右上角可刷新列表。两个入口的图标和详细日志的动作标记随主题取色，应用自身的图标保留原色。

[<img src="ui/images/model-delete-confirm.png" alt="模型管理中等待第二次点击的删除按钮" width="370">](ui/images/model-delete-confirm.png)

在模型管理、动作选择器的任务和变量列表中，第一次点 ① 垃圾桶会显示警示色底和对比色图标。再次点击才进入删除流程，等待超时后按钮自动恢复。

[<img src="ui/images/theme-expressive-tool.png" alt="工具页的 Expressive 工具卡" width="396">](ui/images/theme-expressive-tool.png)

1. 工具卡：72dp 高、16dp 圆角、`colorSurfaceContainerHighest` 底，标题使用 `TitleSmall.Emphasized`；
2. 复制链接：36dp 透明图标按钮，与卡片点击区域分开。

### 普通、单选与多选弹窗

下面用动作、建屏参数和缓存分类演示三种列表行。示例在测试窗口中展示，实际入口的标题和按钮随操作而定。

[<img src="ui/images/choice-actions.png" alt="普通列表中的动作与取消按钮" width="340">](ui/images/choice-actions.png)
[<img src="ui/images/choice-cache.png" alt="多选弹窗中的已选分类及确认、取消操作" width="340">](ui/images/choice-cache.png)

- **普通列表**　点左图 ① 中的一项进入对应操作，点 ② 取消并关闭。
- **多选列表**　右图 ① 可连续勾选或取消多项。在清理缓存、编辑任务标签等操作中，点 ②「确定」才应用选择，点「取消」放弃本次修改。

[<img src="ui/images/choice-profile.png" alt="浅色模式的建屏参数单选行" width="280">](ui/images/choice-profile.png)
[<img src="ui/images/choice-profile-land.png" alt="深色横屏中的当前选项和可滚动列表" width="400">](ui/images/choice-profile-land.png)

**单选列表**　① 的圆点和底色表示当前值。点 ② 的其他选项切换，列表超出窗口高度时可上下滑动。普通、单选和多选的行高至少为 56dp。

任务列表和搜索结果中的描述、标签、时间，以及动作说明、日志时间、插件包名、模型说明和版本信息，统一使用主题的辅助文字颜色。标签、插件和应用日志的空状态文字也会随主题切换。

### 图标按钮和操作反馈

[<img src="ui/images/controls-tools-land.png" alt="深色横屏下的工具卡片和复制链接按钮" width="520">](ui/images/controls-tools-land.png)

点 ① 打开工具，点 ② 只复制该工具的链接。读屏时，链接按钮的说明包含工具名称。工具链接、标签重命名与删除、控件树的显隐和信息按钮均有至少 48dp × 48dp 的点击区域。蓝图卡片和针脚仍跟随画布缩放，可拖动的针脚长按整行排序。

[<img src="ui/images/controls-blueprint.png" alt="浅色蓝图里的卡片展开、锁定、复制与删除按钮" width="300">](ui/images/controls-blueprint.png)
[<img src="ui/images/controls-confirm-land.png" alt="深色蓝图里已进入确认状态的删除按钮和按下的方向盘" width="375">](ui/images/controls-confirm-land.png)

- 浅色图中，① 切换卡片展开状态，② 依次为锁定、复制和删除。展开和锁定按钮的无障碍说明随状态更新。
- 深色图中，① 的警示底色表示还需要再点一次才能删除。超时后恢复普通状态。更换蓝图选区，或列表行改为显示其他任务、变量、模型时，原来的确认也随之取消。
- 按住方向盘的 ② 上箭头可以看到按压反馈，拖出方向盘再松手会取消本次操作。使用读屏时，双击方向盘中心切换平移与跳转模式，在无障碍操作菜单中选择左、上、右、下方向。

### 动态筛选标签（Chip）

日志分类和云端模型服务商使用单选标签。切换日志分类会刷新列表，选择服务商会填入相应预设，保存后才写入配置。

[<img src="ui/images/choice-references.png" alt="导入预览里有同 ID 的任务和普通变量标签" width="300">](ui/images/choice-references.png)
[<img src="ui/images/choice-references-land.png" alt="深色横屏下的同 ID 引用提示和普通选中标签" width="400">](ui/images/choice-references-land.png)

导入预览中，勾号表示已选择该引用。① 使用警示色，表示本地已有相同 ID 的任务或变量，② 是普通选中状态。是否创建副本由「导入副本」开关决定。导出时，引用跟随所选任务，点标签无法单独去掉所需的依赖。

[↑ 返回操作索引](#ui-index)

<a name="tasks"></a>

## 3. 任务页

[<img src="ui/images/task-list.png" alt="任务页中仍在补齐详情的摘要卡片和已加载的任务卡片" width="720">](ui/images/task-list.png)

图例：

1. 任务搜索框：按标题或描述搜索，右侧三点为页面菜单；
2. 任务卡片：卡片主体可点击进入蓝图，右上角笔形按钮进入重命名；
3. 开关与日期：每个开始动作一个开关，关闭后该入口不触发；右下角显示任务创建日期。

要点：

- 卡片按“未分类/标签”分组，搜索期间隐藏分组标题；
- 从某个分组进入蓝图或切换到其它页面后，返回任务页仍停留在原分组；分组被删除时回退到第一个分组；
- 开关是独立点击区域，不能与整卡点击冲突；
- 打开任务页时，卡片按分组的最终顺序显示标题、描述和日期。摘要卡片出现后即可点进蓝图，也可长按选中；
- 卡片进入屏幕后，原位补齐触发器说明、开关及错误提示。详情就绪后可重命名或操作开关；
- 读取分组摘要时显示环形进度。该分组为空时显示图标、「该分类还没有任务」、说明与「导入任务」；搜索无结果时只保留搜索空态文案，不显示新建/导入提示；
- 新增任务按钮固定在右下角，使用实心主色（纯黑主题为黑底白字），避免与列表滚动冲突。

### 桌面快捷方式和 Tasker 插件选择任务

[<img src="ui/images/choice-shortcut.png" alt="创建桌面快捷方式时选择手动任务或取消" width="340">](ui/images/choice-shortcut.png)
[<img src="ui/images/tasker-selection.png" alt="Tasker 插件配置页的关闭按钮和手动任务列表" width="340">](ui/images/tasker-selection.png)

两个入口只列出有手动执行入口的任务。列表可以滚动，未命名的任务显示 ID，没有可选任务时显示提示。选择本身不会运行任务。

- **桌面快捷方式**　点左图 ① 的任务，向系统申请固定该任务的快捷方式。点 ② 取消。
- **Tasker 或 Locale**　配置「点击助手任务」时，点右图 ① 关闭或按系统返回键取消。点 ② 的任务，向调用方返回任务 ID 和标题。同名任务按选中的条目回传。

### 任务多选与批量操作

长按任务卡片，底部立即显示操作栏。点卡片可以逐个勾选或取消，按返回键退出多选。

[<img src="ui/images/task-selection.png" alt="勾选任务后底部显示全选、删除、导出、复制和标签" width="540">](ui/images/task-selection.png)

1. **勾选标记**显示在卡片右上角。同一任务在不同分组中的勾选状态同步。
2. **全选**会选中当前分组或搜索结果中的全部任务，包括还没滚动到的任务。跨分组已选的任务会保留。选中范围与当前页完全一致时，再点一次清空选择。
3. **复制**会收起操作栏，在后台逐个创建带「_复制」后缀的副本，完成后提示已复制数量和所选总数。

删除会先检查任务引用并等待确认。导出会准备关联任务和变量，标签面板会勾选所有所选任务的共同标签。准备时间较长时可点「取消」，当前选择会保留。

<a name="task-open-with"></a>

### 3.1 从其他应用打开或分享任务文件

同时安装多个版本时，看操作名称前的标识。「Debug」对应调试版，「正式版」对应默认发布包，「Rel」「X」等对应桌面应用名的后缀。尚未更新的版本可能仍只显示「导入任务」。

[<img src="ui/images/task-open-with.png" alt="系统打开方式中标出 Debug 版的导入任务和仅一次按钮" width="540">](ui/images/task-open-with.png)

1. 在「打开方式」里选「Debug · 导入任务」，把文件交给调试版。
2. 如果下次还要切换版本，点「仅一次」或「仅此一次」。

[<img src="ui/images/task-share.png" alt="系统分享菜单中调试版的导入与执行入口" width="540">](ui/images/task-share.png)

1. 从分享菜单导入任务文件，选「Debug · 导入任务」。
2. 要把分享内容交给已有任务处理，选「Debug · 执行或触发任务」。

[↑ 返回操作索引](#ui-index)

<a name="blueprint"></a>

## 4. 蓝图页

<a name="toolbar"></a>

### 4.1 顶栏

在首页时，应用会在后台准备空白画布、工具栏以及一张普通卡片和常用针脚的空布局。打开蓝图时才绑定当前任务，返回首页后再次打开会使用新的画布。屏幕配置变化或准备尚未完成时，页面可以直接创建布局。

| 屏幕宽度 | 第一行操作按钮 | 第二行 | 辅助工具入口 |
|---|---|---|---|
| ≥ 400dp | 7 个，宽 36dp | 无 | 顶栏 |
| 360–399dp | 7 个，宽 32dp | 无 | 顶栏 |
| 320–359dp | 搜索、运行、保存、更多 | 撤销、重做、辅助工具 | 第二行 |
| < 320dp | 搜索、运行、保存、更多 | 撤销、重做 | 更多菜单 |

[<img src="ui/images/blueprint-topbar.png" alt="蓝图顶栏" width="720">](ui/images/blueprint-topbar.png)

图例：

1. 返回 + 任务标题：标题宽度随顶栏按钮数量自适应，空间不足时省略；
2. 撤销 / 重做：纯图标按钮，无填充；无历史时降低透明度；
3. 从左到右依次为搜索、运行或停止、保存、辅助工具、更多。

**蓝图搜索**

[<img src="ui/images/blueprint-filters.png" alt="蓝图搜索框、匹配计数与四个筛选按钮" width="400">](ui/images/blueprint-filters.png)

在 ① 输入关键字，点两侧箭头定位上一张或下一张匹配卡片。第二行的 ② 可切换拼音和坐标匹配，③ 显示当前位置与总数，④ 可切换区分大小写和正则表达式。更改搜索内容或选项后，计数会收起，下一次定位时重新计算。

**底部工具栏**

[<img src="ui/images/blueprint-base-bar.png" alt="常用工具栏的编辑、添加和整理按钮" width="245">](ui/images/blueprint-base-bar.png)
[<img src="ui/images/blueprint-selection-bar.png" alt="选中卡片后的转换、锁定、复制和删除按钮" width="385">](ui/images/blueprint-selection-bar.png)

1. 未选中卡片时，点右侧的圆箭头可整理卡片。中间的加号使用实心主色背景。
2. 选中卡片后，点双向箭头可将所选卡片转为自定义任务。
3. 点复制图标可原地复制，长按复制可把所选卡片放进复制面板。

[<img src="ui/images/blueprint-counts-land.png" alt="深色主题下的复制和暂存组数量角标" width="300">](ui/images/blueprint-counts-land.png)

底栏的 ① 显示复制组数，② 显示当前任务的暂存组数。数量为零时隐藏角标，超过 99 时用「99+」表示。示例使用演示数量。

在「设置 → 偏好设置 → 动态颜色」选色后，顶栏、窄屏第二行、搜索栏和两种底部工具栏都跟随卡片配色。普通图标使用主色，开启搜索、辅助工具或锁定时，对应按钮显示实心主色底和反色图标。停止任务和确认删除使用警示色。

**运行与停止**

[<img src="ui/images/blueprint-stop.png" alt="蓝图顶栏的停止按钮" width="720">](ui/images/blueprint-stop.png)

1. 点击播放三角，从当前任务的第一张「手动执行」卡开始运行。任务运行时，同一位置显示图中的停止方块。点击方块会停止当前任务的所有运行实例，其他任务继续运行。

从悬浮窗或触发器启动任务时，蓝图也会显示停止方块。切换蓝图后，按钮跟随当前任务。最后一个运行实例结束后，按钮恢复为播放三角。

要点：

- 工具栏保留胶囊圆角和 2dp 阴影。默认黑白主题沿用中性底色，动态配色下优先使用卡片底色，主色与底色对比度低于 4.5∶1 时改用主题表面色。
- **跳回按钮**只在聚焦已连线针脚后临时出现，位于撤销左侧；使用实心主题色 + 文字「跳回」，不得再使用与撤销相同的箭头图标；
- 执行链自检只沿**执行针脚**做有向图 DFS：只有真正成环时才提示「检测到执行链成环，可能重复执行」，普通数据连线或存档顺序不会触发；
- 搜索打开时隐藏标题、跳回、撤销、重做和辅助工具，第二行也会收起。关闭搜索后按当前屏幕宽度恢复布局。
- 所有图标按钮的 contentDescription 必须与动作一致，供 TalkBack 使用。

#### 暂存组与复制组

[<img src="ui/images/blueprint-group-panel.png" alt="蓝图中暂存组的名称、删除和移至中心按钮" width="340">](ui/images/blueprint-group-panel.png)

点 ① 组名定位并高亮组内卡片，长按可改名。点 ② 删除暂存组，卡片和连线保留。点 ③ 将组内卡片移到当前视野中心。

复制组也可长按改名，每行提供独立的粘贴和删除按钮。两种列表最多显示四行，向上滑动查看更多。长组名在末尾省略，操作按钮始终可见。

<a name="pins"></a>

### 4.2 卡片与针脚

[<img src="ui/images/blueprint-card-colors.png" alt="粉色主题下蓝图卡片的底色、主色图标和不同类型的针脚" width="620">](ui/images/blueprint-card-colors.png)

1. 在「设置 → 偏好设置 → [动态颜色](#color-picker-preview)」开启开关并保存自选色。卡片底色和描边随主题变化，平移预览和整图总览也使用这套配色。
2. 标题、编辑、展开和复制按钮使用应用主色。锁定时按钮显示实心圆，删除按钮保留警示色。
3. 图片列表和布尔结果的针脚仍按数据类型着色，连线颜色跟随针脚。

[<img src="ui/images/blueprint-canvas-note.png" alt="延时卡片中的多行备注与时长编辑区" width="325">](ui/images/blueprint-canvas-note.png)

1. 点铅笔修改说明。① 会随备注换行增高，下一排的展开、锁定、复制和删除按钮随之下移。
2. 点 ② 的数值可直接输入。锁住范围时，改最小值会同步更新最大值。已连线的输入由上游提供数值。未连线的布尔开关可点按切换，滑出后松手或转为双指缩放不会切换。
3. 在大蓝图中，普通卡片与带列表、图片或动态参数的卡片可同时编辑。使用读屏时，按标题、说明编辑按钮、展开、锁定、复制、删除和可见针脚的顺序访问普通卡片。可在按钮上双击执行操作。

[<img src="ui/images/gesture-picker.png" alt="加卡窗口中的手势分组" width="540">](ui/images/gesture-picker.png)

1. 点蓝图底部的加号，在「预设」里选择「手势」。
2. 按录制路径滑动用[手势滑动](卡片使用说明.md#card-GESTURE)，按参数缩放或旋转用[双指手势](卡片使用说明.md#card-MULTI_TOUCH_GESTURE)。按坐标点击或长按，请切换到「点击」分组。

| 遇到的情况 | 先做什么 |
|---|---|
| 找不到某个参数 | 点眼睛切到全展开，再检查「方式」或「显示类型」。[卡片使用说明](卡片使用说明.md)列出了各参数的显示条件 |
| 点了标题却不能输入 | 点标题旁的输入框、选项或拾取按钮。已连线的输入由上游供值 |
| 连线拖不上 | 检查两端是否为不同卡片的输出和输入。列表还要核对元素类型，详见[连线与填值](针脚类型说明.md#连线与填值) |
| 连线太长找不到另一端 | 点已连线的针脚，查看对端后点顶栏「跳回」。大蓝图的普通卡片已显示时，还可以点卡片之间的连线定位到输入端 |

[<img src="ui/images/blueprint-range-lock.png" alt="放大蓝图中的范围锁按钮" width="720">](ui/images/blueprint-range-lock.png)

1. 最小值和最大值之间的锁按钮用于切换固定值与范围。锁定时白色锁图标居中显示在填充背景上，解锁后开锁图标保持在同一位置。

[<img src="ui/images/blueprint-position.png" alt="反转条件卡片的结果针脚和右下角坐标" width="540">](ui/images/blueprint-position.png)

1. 「结果」是输出针脚，从右侧圆点拖出连线。
2. 右下角单独一行显示卡片左上角的蓝图网格坐标，图中为 `-1234,5678`。数字较长时字号自动缩小。有底部执行针脚时，坐标显示在执行针脚上方。

[<img src="ui/images/blueprint-theme-dark.png" alt="应用强制深色时的蓝图卡片与连线" width="720">](ui/images/blueprint-theme-dark.png)

1. 深色卡片使用低层表面色，标题、针脚、值控件、坐标和普通图标读取同一个界面主题。
2. 执行端口和执行线使用表面前景色。已连线端口实心，未连线端口保留轮廓。

卡片结构：

- 标题栏：标题、眼睛（收起/半展开/全展开）、锁定、复制、删除、编辑；
- 针脚区：输入在左、输出在右，颜色区分数据类型；
- 执行端口：顶部/底部执行针脚，用于串接流程；
- 连线：从输出针脚拖到输入针脚，连线颜色跟随针脚类型。

交互：

- 点击针脚值控件进入编辑；
- **单击已连线针脚**可跳到对端，有多条分支时先选分支。双击断开连线。
- **长按已连线针脚并拖动**可挪线。拖动期间保留原来的针脚位置。松手时，已有卡片只接受可见且兼容的针脚。落在卡片空白处、方向不对的针脚或锁定卡片上，原线保持不变。
- 拖到画布空白处可选择新卡，选定后自动连接兼容针脚。取消选择会保留原线。
- 点击针脚标题不触发值编辑，只有值控件区域响应；
- 拖动卡片/针脚与点击的触摸阈值分开，避免误触。

[<img src="ui/images/pin-branches.png" alt="多条连线的分支列表及取消按钮" width="374">](ui/images/pin-branches.png)

在 ① 列表中按卡片名和针脚名选择跳转目标，长名称自动换行。点 ②「取消」停留在原处。跳转后可用顶栏的「跳回」返回，原有连线保留。

[<img src="ui/images/pin-steering.png" alt="浅色蓝图上的方向盘" width="225">](ui/images/pin-steering.png) [<img src="ui/images/pin-steering-dark.png" alt="深色横屏下的方向盘" width="225">](ui/images/pin-steering-dark.png)

启用 ① 方向盘后，点中心切换模式，再点箭头平移画布或跳到边界。平移模式下中心是空心圆，跳转模式下是实心圆和反色标记。

[<img src="ui/images/pin-collapsed-links.png" alt="收起的获取时间卡片保留两行已连接的输出" width="252">](ui/images/pin-collapsed-links.png)

1. 点眼睛收起「获取时间」，未连线的普通针脚隐藏。
2. 「时」和「时间戳」都有连线时各占一行，拖线时可以分别选中。

卡片状态色：

- 未选中时，卡面使用低层表面色，描边使用 `colorOutlineVariant`。动态配色下，卡面混入 25% 的 `colorPrimaryContainer`，描边混入 45% 的 `colorPrimary`。
- 选中时，描边使用主色。动态配色下，卡面在低层表面色上混入 60% 的 `colorSecondaryContainer`，固定配色直接使用 `colorSecondaryContainer`。
- 普通工具图标使用 `colorPrimary`，运行角标使用 `colorTertiary` 底和 `colorOnTertiary` 文字。
- 锁定：`colorPrimaryContainer` 实心圆 + `colorOnPrimaryContainer` 图标；
- 删除预备：`colorError` 实心圆 + `colorOnError` 图标；
- 卡片被选中时不把 `activated` 传给工具按钮，按钮填充只由各自的 `setChecked` 控制。

数据针脚与连线保持类型色相，亮度随昼夜切换。网格、平移预览和导出截图使用当前蓝图主题的表面色与前景色。

<a name="pan"></a>

### 4.3 大蓝图平移

[<img src="ui/images/blueprint-pan-preview.png" alt="真机上平移大蓝图时的卡片预览" width="720">](ui/images/blueprint-pan-preview.png)

单指在空白处快速滑动后松手，画布会沿原方向滑行并逐渐停下。再次按下可立即停住。慢拖微调、移动卡片、拖动连线或结束双指缩放时，画布不会惯性滑动。

1. 已加载的卡片随画布移动。停稳后优先补齐屏内卡片，再按距离预加载屏幕外的卡片。
2. 新进入画面的区域先显示卡片图标、标题、针脚和连线预览。点按预览可优先打开这张卡片。预览仅用于定位，完整卡片加载后即可编辑。

<a name="zoom"></a>

### 4.4 缩放与针脚编辑

[<img src="ui/images/blueprint-min-zoom.png" alt="20% 时同时显示时长、备注、执行连线和动态针脚" width="620">](ui/images/blueprint-min-zoom.png)

1. 缩放条最低为 20%。在这个倍率下，① 的延时卡仍显示时长和备注。点按数值会在原位置打开编辑控件。看不清时可用双指放大。折叠的针脚需要点眼睛展开。

[<img src="ui/images/blueprint-edit-zoom.png" alt="深色横屏下的延时卡和已展开的范围编辑器" width="620">](ui/images/blueprint-edit-zoom.png)

2. ② 的最小值和最大值可以分别填写。平移或缩放到其他区域时，新进入画面的复杂控件会分批出现。导出整图会包含已展开针脚的值控件。
3. 长按动态针脚整行拖动，相邻行会先让开，越过半行后交换位置。默认固定行不能跨越。成组的针脚会整行移动，添加一组或拖动一次都只需撤销一次。复制后一起粘贴的多张卡片也可整组撤销和重做。
4. 使用旧版绘制路径时，低于 35% 的卡片隐藏数值控件。放大到 35% 以上后恢复显示，已填的数值仍会保留。

<a name="overview"></a>

### 4.5 整图总览

[<img src="ui/images/blueprint-fit-menu.png" alt="蓝图菜单中的适应整图" width="396">](ui/images/blueprint-fit-menu.png)

1. 在「更多」菜单选择「适应整图」，将当前任务的所有卡片居中放进画布。

[<img src="ui/images/blueprint-overview.png" alt="真机显示 1,001 张卡片的整图总览" width="396">](ui/images/blueprint-overview.png)

2. 总览显示卡片标题、可见针脚、常见值和连线。拖动空白处平移，点卡片放大并定位到编辑视图。

[<img src="ui/images/small-blueprint-zoom.png" alt="小蓝图缩到 20% 以下仍显示真实卡片和连线" width="720">](ui/images/small-blueprint-zoom.png)

1. 小蓝图在 20% 以下继续显示原卡片和真实连线。双指缩放时画布跟随两指中点，抬起一指后可接着平移。

[↑ 返回操作索引](#ui-index)

<a name="multi-select"></a>

## 5. 单选与多选下拉浮层

[<img src="ui/images/ui-log-menu.png" alt="日志按任务切换" width="314">](ui/images/ui-log-menu.png) [<img src="ui/images/ui-node-menu.png" alt="条件类型的当前选项和滚动列表" width="305">](ui/images/ui-node-menu.png)

- 在任务日志悬浮窗点顶部任务名，菜单列出已启用的任务，底色标出当前项。点选后收起并切换日志。点菜单外或按返回键可放弃选择。
- 创建列表和字典、自定义针脚、变量类型、节点拾取、OCR 模型、找图模式和测试次数使用同样的圆角菜单。长列表可上下滑动。
- 节点条件、云端 LLM 的档案和模型在输入框下方展开选项。模型仍然支持输入自定义名称。

卡片上的单选和多选按钮使用主色。展开后，菜单使用主题表面色、圆角和细描边，选中项使用次要容器色。在「识别图片」卡片上，点「识别方式」可以选择一种方式，选「高级组合」后再点「模板比例」可勾选多个倍率。

[<img src="ui/images/pin-select.png" alt="识别方式单选菜单" width="215">](ui/images/pin-select.png) [<img src="ui/images/pin-select-dark.png" alt="深色横屏下可滚动的单选菜单" width="215">](ui/images/pin-select-dark.png)
[<img src="ui/images/pin-select-multiple.png" alt="模板比例多选菜单" width="287">](ui/images/pin-select-multiple.png)

1. 两张单选菜单用底色标出当前识别方式，横屏下可上下滚动。点其他选项后，菜单收起，按钮显示新值。
2. 在多选菜单顶部带放大镜的输入框内搜索。搜索只过滤列表，保留已勾选的倍率。
3. 勾选行与单选菜单使用相同的底色和文字颜色，左边显示勾号。再次点击可取消勾选。

在[获取控件信息](卡片使用说明.md#card-GET_NODE_INFO)上点「显示类型」，可按类型筛选输出针脚。[查看筛选后的整卡示例](针脚类型说明.md#显示类型示例)。

[<img src="ui/images/pin-multiselect.png" alt="显示类型多选菜单" width="287">](ui/images/pin-multiselect.png)

1. 点整行即可勾选。图中已选「文本」和「控件身份」，卡片会回显这两项，已连线的输出仍然可见。
2. 有选中项时，搜索框右侧出现「清空」。点它会取消全部勾选，包括被搜索条件隐藏的选项。只想清除关键词时，点输入框内的 ×。

「模板比例」和「显示类型」共用多选菜单。勾选和清空**立即生效**，点菜单外部关闭。菜单按最长选项调整宽度，通常为 200–224dp，窄屏会进一步缩小。每行至少 48dp，最多显示五行。横屏或分屏下按剩余高度缩短列表，更多选项可上下滚动。按标题、说明或值搜索时，菜单宽度保持不变，高度随结果数调整。

<a name="image-preview"></a>

### 5.1 图片识别方式与测试预览

[查看「识别图片」的针脚与示例](卡片使用说明.md#card-FIND_IMAGE)

[<img src="ui/images/vision-custom.png" alt="识别图片的高级组合" width="396">](ui/images/vision-custom.png)

1. 完全展开后点「识别方式」选择智能、标准、快速、多尺度、边缘、金字塔或高级组合。新卡默认智能识别的精度优先档，旧任务保留「旧版配置」。
2. 高级组合先选算法与搜索策略，再按需多选模板比例。选择金字塔时可设层数，选择降采样时可设加速倍率。切换方式会保留原值与连线，当前方式用不到的参数不参与识别。
3. 完全展开卡片可查看识别耗时、首个命中的模板比例和未命中原因。耗时不包含截图与等待时间。

[<img src="ui/images/vision-preview.png" alt="图片目标测试预览" width="396">](ui/images/vision-preview.png)

1. 从目标图片针脚打开「选择图片」，点右上角的双箭头进入「找图测试」。先选识别方式，再点「识别参数」或带铅笔的阈值按钮。预览使用本地值，不执行上游连线。
2. 实心按钮表示当前范围。点「框选区域」缩小搜索范围，切回「全屏」后仍可点「区域」复用上次选区。右侧两个图标可复制选区、粘贴区域针脚的值。
3. 左边是目标图片，右边的红框标出最佳命中，括号里是中心点的屏幕像素坐标。下方依次为相似度、识别耗时和模板比例。未命中时清空旧图并显示原因。
4. 「同帧测速」可比较引擎或连续运行。截图、模板、源图、搜索和复核均以毫秒显示，未执行的阶段显示 0。截图时间不含浮窗退场等候。
5. 「重新识别」只测试当前画面。「识别并点击」重新截图，命中后点击中心点，手势结束后恢复悬浮窗。底部从左到右为取消、保存图片、重新取图。换图后自动重测，保存图片不会把临时参数写回卡片。

[<img src="ui/images/vision-compare.png" alt="同帧引擎对照" width="340">](ui/images/vision-compare.png)

1. 对照保留当前方式、比例、阈值和区域，依次显示两种引擎的首个中心、分数和耗时。一致性核对全部返回项的数量、排序、坐标、分数、比例和失败原因。两边都选用快速方式时，结果相同也可能漏检。
2. 可选同一帧连续 10、100、1000 次。P50 和 P95 对应一半和 95% 的搜索完成时间。「差异」为与首次结果不同的轮次。每次都重新搜索，不计截图和缩略图，不代表实时帧率。点「停止测速」取消后续轮次。

[<img src="ui/images/vision-batch.png" alt="批量识别图片设置" width="420">](ui/images/vision-batch.png)

1. 将图片列表接入「目标列表」，设置相似度和结果选择。
2. 「目标下标」「区域列表」「相似度列表」按位置一一对应，目标下标从 0 起算。
3. 完全展开可设置识别偏好、引擎及自研算子线程限制。详见[批量识别图片](卡片使用说明.md#card-FIND_IMAGE_BATCH)。

[<img src="ui/images/vision-smart.png" alt="智能识别的两个偏好选项" width="340">](ui/images/vision-smart.png)

1. 选「智能识别」，打开「识别参数」，输入相似度阈值。
2. 默认「精度优先」在原图搜索。「均衡」通常先筛候选再复核，可能偏移或漏检。TouchVision 在原尺寸彩色无掩码的多目标查找中，阈值为 100 时按精度优先处理。以前保存的「速度优先」按精度优先处理。
3. 「应用并识别」只改变这次预览。要让任务使用同一档位，完全展开卡片并设置「识别偏好」。

[<img src="ui/images/vision-settings.png" alt="找图测试的高级组合参数" width="396">](ui/images/vision-settings.png)

1. 点相似度阈值输入框，输入 0–100 的整数，或点减号、加号按一个百分点微调。留空或超过 100 时，点「应用并识别」会显示错误并保留当前面板。「恢复卡片值」重新读取卡片本地参数，保留当前测试方式。
2. 「高级组合」可选彩色、灰度、边缘算法和原图、降采样、金字塔策略。降采样可选加速倍率，金字塔可选层数。边缘算法可调灵敏度与颜色复核，彩色或灰度降采样可选原图复核。
3. 模板比例可多选，再点一次取消。全部留空时，高级组合按原尺寸，多尺度识别按 0.8、1.0、1.2 倍搜索。
4. 点「应用并识别」使用这组参数重测，点「取消」保留上次应用的参数。切换方式时暂时隐藏的值会保留。智能识别可选偏好，标准识别只需设置阈值，快速、边缘、金字塔识别各自显示对应选项。

#### 区域拾取与微调

[<img src="ui/images/area-picker-zones.png" alt="区域拾取的操作按钮、位置和大小微调区" width="300">](ui/images/area-picker-zones.png)

1. 在屏幕上拖出选框。① 从左到右依次为取消、确认、清空选区或全选。已有选框时点最右侧按钮清空，再点一次选中全屏。
2. 在上半屏 ② 位置微调区拖动，缓慢移动整个选框。
3. 在下半屏 ③ 大小微调区拖动，微调选框右下角。确认后返回所选区域的屏幕坐标。

区域提示和工具按钮跟随主题。取色悬浮窗的色样仍显示实际采样值，找图预览的进度与操作按钮使用主题色。

<a name="color-picker-preview"></a>

### 5.2 选择颜色

在「设置 → 偏好设置」点「动态颜色」的文字区域。已启用动态颜色时，悬浮窗沿用当前配色和应用的深色模式设置。

[<img src="ui/images/color-picker-preview.png" alt="选择颜色悬浮窗中的 RGB 输入框、颜色值和操作按钮" width="252">](ui/images/color-picker-preview.png)

1. 分别输入红、绿、蓝三个分量，取值范围为 0 到 255。上方色块随输入变化。
2. 点对应行右侧的复制按钮，复制 RGB 数值或十六进制色值。图中的 `255,130,172` 对应 `#FF82AC`。
3. 底部从左到右依次为返回、保存和屏幕取色。点返回放弃本次编辑，点保存将所选颜色设为应用主色。

[↑ 返回操作索引](#ui-index)

<a name="dialogs"></a>

## 6. 弹窗

| 操作 | 何时写入 | 退出前要检查什么 |
|---|---|---|
| [数字输入](#number)或[自定义建屏](#profile) | 校验通过并确认后 | 有错误时查看对应输入框下方的提示 |
| [脚本编辑](#script) | 点「保存」后 | 试运行只显示结果，关闭前先保存要保留的内容 |
| [手柄配置](#gamepad) | 点「保存」后 | 指定手柄时检查设备绑定和按键，长按时核对阈值 |
| [多选浮层](#multi-select) | 每次勾选或清空时 | 点外部只关闭浮层，已选内容会保留 |
| [条件列表](#node-filter) | 点「确定」后 | 点「取消」放弃本次增删和修改 |

<a name="number"></a>

### 6.1 数字输入弹窗

[<img src="ui/images/dialog-number.png" alt="数字输入弹窗" width="720">](ui/images/dialog-number.png)

图例：

1. 标题：说明当前要修改的设置项；
2. 输入框：Material 描边输入框，数字键盘，显示范围提示；
3. 底部按钮：「取消 / 应用」，应用前做范围校验。

要点：

- 输入非法时在输入框下方就地显示错误，弹窗保持打开；
- 自动聚焦并全选当前值，方便直接覆盖；
- 输入法“完成”等同点「应用」；
- `hintRes=0` 时不得调用 `setHint(0)`，避免 `Resources$NotFoundException`。

<a name="profile"></a>

### 6.2 自定义建屏参数弹窗

[<img src="ui/images/dialog-profile.png" alt="自定义建屏参数" width="520">](ui/images/dialog-profile.png)

图例：

1. 标题；
2. 宽/高/DPI 三个字段，各自带范围提示；
3. 取消/应用。

要点：

- 三个字段分别校验，错误显示在对应字段下方；
- 范围：宽高 240–7680，DPI 72–640；
- 应用后立即刷新建屏参数摘要；取消不写入。

<a name="diagnostics"></a>

### 6.3 兼容性自检报告

[<img src="ui/images/dialog-selfcheck.png" alt="兼容性自检" width="280">](ui/images/dialog-selfcheck.png) [<img src="ui/images/dialog-selfcheck-touch.png" alt="虚拟屏滑动实测" width="280">](ui/images/dialog-selfcheck-touch.png)

图例：

1. 检测期间显示进度条。完成后顶部显示设备、Android 版本、检测时间和通过、提醒、失败、跳过四项统计。
2. 虚拟屏预设行显示建议的档位。当前档位与建议不同时，点击旁边的「应用」可切换到建议档位。
3. 每项结果用文字标签标明等级。「超级用户通道」和「虚拟屏能力」分别显示当前模式的连接情况与显示服务状态。结果按失败、提醒、跳过、通过排序，同一等级保留检测顺序。
4. 底部三个按钮固定在同一行。点「原文」查看 JSON，点「概览」返回中文报告。「复制 JSON」复制完整原文，「关闭」退出自检。
5. 向下查看「虚拟屏滑动实测」，确认测试窗口是否收到手势及使用的通道。若提示没有可读画面，查看各取帧通道的帧数和错误。若已收到画面但未识别到测试窗口，自检会跳过手势，不会向其他窗口发送滑动。

要点：

- 「按屏保活」显示独立显示组的保活任务状态，共用主屏显示组时跳过。「虚拟屏输入法」显示建屏时确认的策略。未取得结果时显示「跳过」。
- 「虚拟屏滑动实测」需要悬浮窗权限，会在自检新建的虚拟屏上接收一次滑动。使用备用通道成功时显示提醒，详情列出实际通道。复用已有虚拟屏时跳过实测，待相关任务结束并释放虚拟屏后可再测。
- 设置页和虚拟屏诊断页共用这个弹窗。检测期间可以关闭弹窗，完成后才可切换视图或复制。
- 刚切换 Shizuku 或 Root 时可以直接点自检。自检在后台等候超级用户和显示服务连接，最多 5 秒。关闭弹窗可取消等待，未启用超级用户时无需等待。
- 内容区域可滚动，标题与底部操作保持可见。切换视图不会重复检测，原文支持选中部分文字。
- 复制不会关闭报告。应用建议只修改虚拟屏预设，其他检查项仍显示本次检测的结果。

<a name="app-picker"></a>

### 6.4 应用选择（蓝图与虚拟屏）

[<img src="ui/images/window-app-picker.png" alt="窗口化应用选择" width="396">](ui/images/window-app-picker.png)

1. 搜索框支持应用名和包名。点清除按钮恢复网格，键盘上的搜索键可收起键盘。
2. 查看结果数量，切换「显示系统应用」。蓝图默认关闭，虚拟屏默认开启。切换系统应用及搜索不会清除已选项。
3. 长按应用卡片查看完整名称和包名。虚拟屏按应用名排序，过滤没有 Activity 的包，点选后立即返回。蓝图的单选、多选、指定活动、分享目标和快捷方式按当前针脚的要求显示。

[<img src="ui/images/ui-app-land.png" alt="横屏的应用网格、搜索框与系统应用开关" width="640">](ui/images/ui-app-land.png)

[<img src="ui/images/ui-app-info.png" alt="长按查看完整包名" width="360">](ui/images/ui-app-info.png)

长按后点「关闭」回到当前搜索结果，原选择保持不变。

**虚拟屏悬浮窗**

- 没有虚拟屏或只有一块待复用的屏时，选中应用后窗口申请控制权，成功后启动所选应用。
- 只有一块正在使用的屏时直接查看该屏。多块屏时先选屏，再打开只读镜像。标题里的「屏 #N」对应实际屏号。

#### 公式输入与常用函数

[<img src="ui/images/formula-functions.png" alt="公式输入框与包含函数名、说明和加号的常用函数行" width="340">](ui/images/formula-functions.png)

在 ① 输入框定位光标，点 ② 函数行插入函数名和括号。图中在 `2+` 后点了 `abs`，光标停在括号内，可以直接输入参数。函数说明只用来帮助选择。横屏下可用主窗口宽度展开输入面板，主窗口不可用时采用底部面板的默认宽度。

<a name="script"></a>

### 6.5 脚本编辑器

[查看「脚本」的针脚与示例](卡片使用说明.md#card-SCRIPT)

任务代码和脚本编辑器的关闭与保存操作都在顶栏。脚本试运行结果在独立面板内滚动。

[<img src="ui/images/dialog-script-edit.png" alt="脚本编辑器" width="320">](ui/images/dialog-script-edit.png)

[<img src="ui/images/dialog-script-edit-land.png" alt="深色横屏下脚本编辑器和试运行结果" width="600">](ui/images/dialog-script-edit-land.png)

图例：

1. 顶栏：「关闭 / 标题 / 保存」；保存把编辑框文本回写脚本针脚，关闭丢弃本次修改；
2. 等宽编辑区：Rhino JavaScript，支持多行、滚动与系统文本选择；
3. 操作行：「插入示例」把示例插到光标处；「试运行」执行当前文本（最多 5 秒，只读沙箱）；
4. 只读提示：试运行不能写变量、执行任务或发 POST；
5. 结果面板：返回值/错误、耗时与 `api.log` 日志；失败用错误色。

要点：

- 全屏 `AlertDialog`，`adjustResize` + 根布局高度跟随窗口可见区域，键盘弹出时编辑区自适应；
- 试运行在后台线程执行，结束回主线程刷新；关闭对话框会置取消标志，指令观察器在下一个阈值中止；
- 保存前不写针脚，取消不产生修改；保存后 `notifyValueUpdated` 刷新卡片；
- 卡内仍保留 10 行快速编辑，铅笔按钮只是本编辑器的入口；脚本针脚的标题、超时、返回值/错误输出不受影响。

<a name="gamepad"></a>

### 6.6 手柄配置弹窗

[查看「手柄输入」的针脚与示例](卡片使用说明.md#card-GAMEPAD_START)

[<img src="ui/images/dialog-gamepad.png" alt="手柄配置弹窗" width="317">](ui/images/dialog-gamepad.png)

图例：

1. 手柄范围：「任意手柄 / 指定手柄」分段按钮；指定手柄时下方显示当前绑定与「选择手柄」，没有手柄或上次绑定的手柄不在线时给出文字提示；
2. 按键摘要：当前按键的显示名、触发方式与手柄标签提示；
3. 按键列表：按面键、方向键、肩键与扳机、摇杆、系统键分组；行身份是稳定逻辑值（如 `BUTTON_SOUTH`），选中行用容器色与单选圆点，指定手柄不支持的键标「不在线」并禁用；
4. 录入与测试：「录入按键」进入捕获态（提示「请按下手柄按键」、可取消），「测试输入」只显示命中的手柄/按键/事件，不触发任务；
5. 触发方式与长按阈值：按下 / 松开 / 长按；选长按才显示阈值输入（100–5000ms，默认 500）。

要点：

- MaterialAlertDialog + XML + ViewBinding；竖屏 `layout/` 单列，横屏 `layout-land/` 双栏，滚动容器与控件 id 两套布局一致；
- 弹窗是独立 Window，用 `GamepadWindowCallback` 接管匹配的手柄按键与轴事件，关闭即释放；Activity 层保留同一入口，避免与无障碍服务重复处理同一次按键；
- 旋转时带着草稿重建弹窗（MainActivity 自己消费 `configChanges`），窗口按新方向重算宽高，不丢未保存的按键/触发方式/设备选择；
- 校验：未选按键、指定手柄但未绑定、阈值越界都在弹窗内就地提示，不写入卡片；
- 保存后才逐个针脚写回并各记一条 `PinValueCommand` 撤销命令；取消不产生修改；
- 颜色全部取 Material 语义角色（`colorSurface*`、`colorSecondaryContainer`、`colorError`、`colorOnSurfaceVariant`），浅色与深色下选中、错误、禁用态都有差异。

<a name="gamepad-send"></a>

### 6.7 发送手柄输入卡片

[查看「发送手柄输入」的针脚与示例](卡片使用说明.md#card-SEND_GAMEPAD_INPUT)

[<img src="ui/images/card-send-gamepad.png" alt="发送手柄输入卡片" width="396">](ui/images/card-send-gamepad.png)

- 入口：蓝图「系统」分组 →「发送手柄输入」，普通动作卡；用于把手柄输入送到任务当前的虚拟屏。
- 针脚：操作（点按/摇杆）、按键、X/Y（隐藏，摇杆用）、持续时间、通道（自动/虚拟手柄设备/事件注入）；输出成功、失败、失败原因，并提供独立的「失败」执行出口。
- 通道：默认注册可枚举的 UHID 虚拟手柄并按屏关联（Android 15+ 才有按屏关联）；缺少关联时按键可回退 `SOURCE_GAMEPAD` 事件注入，摇杆直接失败。任务回退主屏、虚拟屏失效或设备节点不可用时走失败出口。
- 与「手柄输入」卡联动：虚拟手柄设备名以 `TouchTool Virtual Pad` 开头，输入侧会排除它，发送输出不会回流触发手柄输入卡；事件卡新增隐藏的「按键代码」输出供日志/连线使用。
- 生命周期：同一虚拟屏复用一台虚拟手柄；任务停止、释放虚拟屏或关闭通道时释放按键并让摇杆回中。

[↑ 返回操作索引](#ui-index)

<a name="node-filter"></a>

### 6.8 条件列表

在[查找控件](卡片使用说明.md#card-FIND_NODE)中把「方式」设为「组合条件」，点眼睛按钮切到完全展开，再点「附加条件（类型=参数）」的编辑按钮。

[<img src="ui/images/dialog-node-filter.png" alt="查找控件的条件列表，示例同时要求控件可用、文本匹配确定" width="396">](ui/images/dialog-node-filter.png)

1. 点「添加条件」增加一行，默认类型为「文本」。
2. 点左侧下拉框选择条件类型。图中第一行选了「可用」，这类状态条件无需填写参数。
3. 在右侧填参数。文本、描述、ID 和类名支持正则表达式，区域按 `左,上,右,下` 填写。图中第二行用「确定」匹配控件文本。
4. 点垃圾桶删除对应行。删除全部行后点「确定」，针脚显示「无条件」，卡片仍检查固定条件。
5. 点「确定」保存，或点「取消」放弃本次编辑。已保存的各行和卡片上的固定条件必须同时满足。

[↑ 返回操作索引](#ui-index)

<a name="settings"></a>

## 7. 设置页

[<img src="ui/images/profile-chips.png" alt="设置页选择组" width="720">](ui/images/profile-chips.png)

图例：

1. 行说明：选择组展开时显示完整说明；
2. 未选中项：浅色底、深色字；
3. 选中项：主题色实心、对比色文字。

要点：

- 选择组使用等宽胶囊按钮；文字必须完整可读，不出现省略号；
- 超长选项自动缩小字号或改用短标签，详细含义放行说明；
- 选择组按钮不启用 `opticalCenterEnabled`（Material 1.14 在首次布局前会以 `Integer.MIN_VALUE` 为基准写内边距，文字被推到按钮外，背景与点击仍正常）；
- 折叠时行说明显示当前选中项文本，展开时显示完整说明；
- 开关类设置保持右侧对齐；数值类设置点击整行弹数字输入框；
- 设置页两套布局（竖屏/横屏）必须同步，增量行不能只加一套。

<a name="permissions"></a>

### 7.1 应用列表权限与必要权限自检

[<img src="ui/images/settings-app-list.png" alt="设置页应用列表权限" width="396">](ui/images/settings-app-list.png)

图例：

1. 左侧「权限自检」显示必要权限的授权进度或缺失数，点击可检查缺少的权限。
2. 右侧「兼容性自检」点击后生成兼容性概览。长按任一自检入口可查看原有说明。
3. 「通知来源」展开后可选择无障碍或通知服务。本图中选择了无障碍。
4. 「应用列表权限」显示当前状态，点击打开说明弹窗。

[<img src="ui/images/dialog-permissions.png" alt="必要权限自检的缺失项与授权入口" width="360">](ui/images/dialog-permissions.png)

权限齐全时会短暂提示已授予的项数。缺少权限时，① 显示检测总数和缺失数，② 仅列出缺失项，点整行进入相应授权流程。横屏或字体较大时可滚动查看。点 ③「关闭」可继续使用其他功能。

要点：

- 应用列表权限分两层：Android 11+ 的 `QUERY_ALL_PACKAGES` 是普通权限，安装时授予；MIUI/HyperOS、ColorOS/OriginOS 等国内 ROM 另加 `com.android.permission.GET_INSTALLED_APPS` 运行时权限，可在应用内申请；
- 行状态「已授予 / 未授予或受系统限制」；检测优先看厂商运行时权限是否授予，未定义时退回“声明 + 可见性启发式”，部分裁剪仍可能误报；
- 应用列表权限行不伪装成开关；厂商定义了运行时权限时，说明弹窗提供「立即授权」，否则只提供「去设置」；
- 授权/撤销后回到设置页会按厂商权限状态立即失效 30 秒自检缓存，行状态与自检结果同步刷新；
- 权限自检数量用 `%1$d` 动态显示（当前 5 项），新增必要权限项时无需再改文案；
- 竖屏/横屏两套 `view_setting.xml` 必须同时保留 `appListPermissionSetting`，漏一套会在旋转后空指针。

[<img src="ui/images/dialog-app-list.png" alt="应用列表权限说明" width="396">](ui/images/dialog-app-list.png)

图例：

1. 标题与用途说明；
2. 双层权限说明、系统路径与「始终允许」建议（含「仅在使用中允许」对后台任务的影响）；
3. 取消 / 去设置 / 立即授权（仅厂商定义运行时权限时出现）。

要点：

- 「立即授权」直接申请厂商 `GET_INSTALLED_APPS`；拒绝或不可用时退回厂商权限页/应用详情页；
- 「去设置」在 MIUI/HyperOS 优先打开 `APP_PERM_EDITOR`，其他 ROM 没有经过验证的厂商入口，退回应用详情页；
- 弹窗说明双层权限与系统路径，不授予不影响其余设置项。

<a name="settings-groups"></a>

### 7.2 分组与排列

「功能启用」主卡下面有六组普通设置。35 个设置项在收起时占 29 行，Android 12 以下隐藏精确定时，占 28 行。括号内是展开后可操作的子项。

| 顺序 | 分组 | 收起行数 | 设置项 |
| ---: | ---- | -----: | ------ |
| 0 | 功能启用 | 1（主卡） | 功能开关、授权与重启 |
| 1 | 权限设置 | 8 | 权限自检与兼容性自检并排、超级用户、通知来源（隐私通知）、应用列表权限、文件访问权限、精确定时、蓝牙监听、精确定位 |
| 2 | 应用设置 | 5 | 前台服务、忽略电量限制、启动与恢复（自动重启无障碍、开机自启）、自动备份、清理缓存 |
| 3 | 任务设置 | 8 | 手动执行、音量按键关闭任务、运行反馈（任务运行提示、手势轨迹、目标标记）、手势节奏、并行分支上限、任务日志（任务详细日志、任务日志重置）、虚拟屏、云端 LLM |
| 4 | 蓝图设置 | 3 | 卡片展开状态、卡片间距、小窗优化 |
| 5 | 偏好设置 | 3 | 深色模式、动态颜色、隐藏后台 |
| 6 | 系统辅助 | 2 | 显示点按操作反馈、指针位置 |

权限设置连续排列，相邻行间距为 4dp。自检双入口的上边缘和「精确定位」的下边缘使用大圆角。横屏两栏的标题都使用 `Theme.TouchTool.SectionHeader`。

「权限自检」的检测结果、「应用列表权限」的授权状态与「超级用户」「通知来源」收起时的当前选项都使用主题主色。兼容性自检、开关说明和展开后的选项说明使用次要文字色。

要点：

- 功能启用主卡固定在最上方，右侧角标按「写入安全设置」权限显示重启图标或 adb 图标；
- 版本号在「应用设置」标题右侧，点击查看应用内日志、长按查看线程运行态；
- 「通知来源」展开后，仅在 Android 15 及以上且已选择「通知服务」时显示「隐私通知」。未获得通知读取权限时跳到系统授权页，来源回到「无障碍」。
- 点击组合行标题展开或收起。多个组合可同时展开，旋转和主题重建保留展开状态。点击子项或拖动开关立即保存，其他开关状态不变。
- 「启动与恢复」「运行反馈」收起时显示已开启项或整体状态，展开时显示开启数量。「任务日志」始终分别显示详细记录和历史保留策略。
- 圆角由 `app:rowCorner` 标注：首行 `top`（顶部 20dp）、中间行 `middle`（8dp）、末行 `bottom`（底部 20dp）、单行 `single`（全部 20dp），实现在 `SettingRowCorner`；
- 「手动执行」「虚拟屏」「云端 LLM」三个入口在任务设置里，分别进入手动执行二级页、虚拟屏管理中心与云端 LLM 配置弹窗；
- `SettingGuardTest` 校验横竖屏的区块归属、组内顺序、组合层级、35 个设置项的完整性与收起时的 29 行布局。

[<img src="ui/images/settings-backup.png" alt="自动备份的独立按钮和周期选择组" width="396">](ui/images/settings-backup.png)

「自动备份」右侧的 ①「立即备份」单独执行一次备份。点击标题或箭头展开 ② 周期选择组，选中项表示当前备份周期。

首屏的「功能启用」主卡、权限设置和开关位置见[设置页标注图](#theme)。

[<img src="ui/images/settings-app-group.png" alt="设置页应用设置分组" width="396">](ui/images/settings-app-group.png)

图例：

1. 应用设置分组右侧显示当前版本号。
2. 「前台服务」在通知栏显示常驻通知。开启后，如果系统重建前台服务，应用会按「自动重启无障碍」开关检查连接。
3. 「启动与恢复」展开后显示已开启的选项数量。「开机自启」控制开机后的启动行为，手机系统里的后台自启动权限需单独设置。
4. 「自动重启无障碍」需要同时打开「功能启用」。请授予「写入安全设置」，并在限制后台启动的手机上允许本应用自启动。HyperOS 可到系统的「应用信息」页打开「自启动」。

**后台恢复**

- 收到断连通知后，应用先等 1.5 秒让系统自行恢复，仍未连接才尝试重绑。
- 进程还在运行时，每分钟检查一次连接。正常时只读内存，掉线时才尝试恢复。检查不会主动唤醒休眠中的手机，休眠期间错过的检查不会补跑。
- 进程被回收后，分钟检查随之停止。系统可通过已绑定的服务、已开启的前台服务或周期任务重新启动进程。系统任务按 15 分钟周期登记，可能因省电或后台限制而延后执行。后台恢复不会打开主界面。

**强行停止和手动关闭**

强停期间应用不会自行启动。若强停前服务已连接，重新打开主界面后应用会尝试恢复系统移除的服务。关闭「功能启用」或「自动重启无障碍」会取消后台检查。若在系统无障碍设置里主动停用了本服务，请手动开启，或使用[主卡右上角的重启按钮](#theme)。

[<img src="ui/images/settings-task-group.png" alt="设置页任务设置分组" width="396">](ui/images/settings-task-group.png)

图例：

1. 「运行反馈」的三种提示可自由组合。
2. 「任务日志」同时显示两种日志策略。
3. 「任务详细日志」关闭时，仍可独立设置「任务日志重置」。

[<img src="ui/images/settings-preference-group.png" alt="设置页蓝图设置、偏好设置与系统辅助" width="361">](ui/images/settings-preference-group.png)

图例：

1. 小窗优化：归入蓝图设置；
2. 隐藏后台：原属应用设置，迁入偏好设置；
3. 系统辅助：整组移到页面底部。

<a name="landscape"></a>

### 7.3 横屏双栏

[<img src="ui/images/settings-landscape.png" alt="横屏设置的左右两栏" width="720">](ui/images/settings-landscape.png)

图例：

1. 左栏：权限设置、应用设置、系统辅助；
2. 右栏：任务设置、蓝图设置、偏好设置。

要点：

- 横屏时功能启用主卡独占顶部整行，下面分左右两栏，两栏共用同一个 `NestedScrollView`，不做独立滚动；
- 两栏都按 `layout_weight="1"` 均分宽度，栏间距为 `?attr/defaultPadding`；
- 横屏下任务设置在首屏构建（与权限设置同屏），竖屏下它在页面中部、首帧画完再补，避免首帧在顶部插入内容把下方整块顶下去；
- 同一台设备旋转后分组归属与组内顺序与竖屏一致，`SettingGuardTest` 逐项校验。

[↑ 返回操作索引](#ui-index)

<a name="tools"></a>

## 8. 工具页与已安装插件

<a name="tool-entry"></a>

### 8.1 工具页入口

[<img src="ui/images/tools-installed-plugin.png" alt="工具页已安装插件和虚拟屏预览入口" width="720">](ui/images/tools-installed-plugin.png)

图例：

1. 「已安装插件」入口：工具页第 2 行左侧卡片，点击进入插件列表；右侧链接按钮复制 `tt://open_tool?installed_plugin`。
2. 「虚拟屏管理」在「任务日志」旁边，可进入[虚拟屏管理中心](#screen-manager)。
3. 「虚拟屏预览」保留快捷操作。只有一块虚拟屏时点一次查看，预览已收起时恢复窗口，窗口展开时再点一次关闭。多块屏时打开选屏列表。没有虚拟屏时提示「当前没有虚拟屏」。

要点：

- 「已安装插件」在「模型管理」之后、「应用信息」之前。
- 「虚拟屏预览」只允许在工具页点按，不提供外部启动链接。它只查看当前运行或保留的虚拟屏，不修改自动预览开关，不建屏、不续租。控制权变更或屏释放后预览自动关闭。

[<img src="ui/images/display-chooser.png" alt="按任务和屏号选择虚拟屏" width="396">](ui/images/display-chooser.png)

1. 各行按屏号排序，显示任务名、状态和分辨率。点击一行查看该屏。选屏期间如果任务已交接或屏幕已释放，请重新打开列表。
2. 已有实时预览时，点「关闭预览」可关窗，点击穿透时也可使用。点「取消」继续看原画面。其他任务启动时不会自动切走当前画面。

<a name="screen-manager"></a>

### 虚拟屏管理

[<img src="ui/images/screen-manager.png" alt="管理中心同时显示时钟与日历" width="318">](ui/images/screen-manager.png) [<img src="ui/images/screen-editor.png" alt="编辑名称、显示参数与启动策略" width="318">](ui/images/screen-editor.png)

1. 从「工具 → 虚拟屏管理」或「设置 → 任务设置 → 虚拟屏」进入。点连接状态区域选择全局默认屏幕，点齿轮查看特权通道、自动分配参数、智能接管、预览、保活和诊断。更多菜单可隐藏缩略图或临时屏、刷新状态和释放全部屏幕。
2. 点卡片进入详情，点卡片右上角菜单可重命名、复制、关闭或删除。屏幕关闭后配置仍在。删除前先解除任务和全局绑定。自动分配与托管产生的临时屏只提供状态和预览。
3. 点右下角「添加屏幕」。编辑页依次填写 ① 屏幕名称，选择 ② 建屏参数和方向，设置 ③ 自动启动、默认应用和生命周期。高级设置包含兼容模式与挂机保活。顶栏保存配置，滚到底部可保存并启动。复制配置会分配独立标识。更改已启动屏幕的分辨率、方向或兼容模式需重启生效。

[<img src="ui/images/screen-menu-dark.png" alt="管理页更多菜单" width="318">](ui/images/screen-menu-dark.png) [<img src="ui/images/screen-detail-menu.png" alt="已启动屏幕的详情菜单" width="318">](ui/images/screen-detail-menu.png)

- 管理页顶栏的「更多」按显示选项、诊断工具和释放操作分组。隐藏临时屏或缩略图只影响列表显示。释放全部虚拟屏需要确认。
- 屏幕卡片与详情页的「更多」只操作当前屏幕。顶部可编辑、重命名和复制，运行时增加重启和关闭，删除在末尾。

[<img src="ui/images/screen-editor-dark.png" alt="编辑屏幕的关闭与保存按钮" width="318">](ui/images/screen-editor-dark.png) [<img src="ui/images/screen-settings-dark.png" alt="全局设置的返回按钮和默认运行屏幕" width="318">](ui/images/screen-settings-dark.png)

编辑页点左上角关闭可放弃修改，点右上角保存配置。全局设置页点 ① 返回管理页，点 ② 修改默认运行屏幕。③「虚拟屏状态」是只读行，列出屏幕名称、编号、参数和运行状态。

[<img src="ui/images/screen-invalid-dark.png" alt="自定义建屏参数的范围校验" width="318">](ui/images/screen-invalid-dark.png)

自定义建屏参数或输入数值时，① 在对应字段下方显示错误。修改后可点 ②「应用」或按键盘完成键再次校验。键盘遮挡时可滚动查看其他字段，点「取消」保留原值。

[<img src="ui/images/screen-land.png" alt="横屏左选屏右看详情" width="690">](ui/images/screen-land.png)

宽屏下，① 在左侧选屏，② 在右侧查看画面和控制按钮，③ 用单选按钮组切换「应用 / 任务 / 配置」。点顶栏加号添加屏幕。预览区只读，点「手动操作」可在悬浮窗点击和滑动。任务与手动窗口不能同时控制同一屏幕。

[<img src="ui/images/screen-menu-land.png" alt="横屏卡片菜单向上展开" width="600">](ui/images/screen-menu-land.png)

横屏时点左侧卡片或右侧详情标题旁的「更多」操作单个屏幕。菜单下方空间不足时向上展开，可在菜单内滑动查看末项。

[<img src="ui/images/screen-app.png" alt="应用窗口列表" width="300">](ui/images/screen-app.png) [<img src="ui/images/screen-move.png" alt="选择应用移动目标" width="300">](ui/images/screen-move.png)

[<img src="ui/images/screen-app-menu.png" alt="应用行的移屏与应用信息菜单" width="318">](ui/images/screen-app-menu.png)

- 详情页的 ① 操作栏提供悬浮预览、手动操作和关闭屏幕。② 应用行显示前后台状态、包名和窗口编号。③ 可打开应用或移入窗口。
- 「打开应用」从安装列表中选择应用。「移入应用」按来源屏和窗口编号选择已有窗口。主屏卡片提供「移入应用」和「移出应用」。
- 点应用行可切到前台、移回主屏、移动到其他屏幕或查看应用信息。目标未启动时会先启动，目标已有应用时会提示切换前台。移回主屏可选立即打开或留在后台。
- 仅列出能够定位的当前用户独立窗口。跨屏时应用可能重新布局或重新加载。来源屏空闲后隐藏原应用缩略图。关闭时可选择先移回主屏，召回失败会保留屏幕。

[<img src="ui/images/screen-tasks.png" alt="关联或临时运行任务" width="300">](ui/images/screen-tasks.png) [<img src="ui/images/screen-run.png" alt="临时选屏与保存选项" width="300">](ui/images/screen-run.png)

- 屏幕详情点 ①「任务」，用 ②「关联任务」修改任务默认屏幕，也可以点 ③ 临时运行其他带手动执行入口的任务。控制者正在执行时，可先停止任务。
- 在任务列表长按单项，点底部「选屏」。① 选好屏幕后，② 可设置是否自动显示预览。点「运行」默认只用于本次，开启 ③「同时保存为任务默认屏幕」才会写回任务。
- 蓝图「更多 → 运行屏幕」可长期绑定目标。选择自动分配时可单独设置建屏参数与屏生命周期，切换到固定屏会保留这两项。指定屏不可用时停止本次执行。导入的任务缺少对应屏幕时，点提示中的任务重新选屏。

[<img src="ui/images/screen-config-dark.png" alt="虚拟屏配置详情和编辑入口" width="318">](ui/images/screen-config-dark.png)

切到 ①「配置」，② 分组显示建屏参数、关闭方式、自动启动和默认应用。屏幕运行时还显示实际参数与 flags。点 ③「编辑配置」打开表单。

<a name="plugins"></a>

### 8.2 已安装插件列表

[<img src="ui/images/tools-installed-plugin-list.png" alt="已安装插件列表" width="720">](ui/images/tools-installed-plugin-list.png)

图例：

1. 插件行：应用图标、显示名称、插件类型（OCR/YOLO）与包名，整行可点，点击打开该应用在系统设置里的详情页；
2. 刷新：重新枚举插件，不离开当前页。

要点：

- 数据来源：`PackageManager` 按 `top.bogey.ocr.OcrService` 与 `top.bogey.yolo` 两个 action 查询已安装服务；同一应用声明多个服务或同时支持两种协议时只保留一条，按应用名称排序；
- 类型标签按协议显示「OCR 插件」「YOLO 插件」或「OCR / YOLO 插件」；只有声明了对应 action 的应用才出现在列表里；
- 列表页右上角与空态都提供刷新；
- 点击行用 `ACTION_APPLICATION_DETAILS_SETTINGS` + `package:<包名>` 跳转，系统没有对应页面时提示「无法打开应用详情页」；
- 页面不申请额外权限，依赖清单已有的 `<queries>` 声明与「应用列表权限」。

<a name="no-plugins"></a>

### 8.3 无插件空态

[<img src="ui/images/tools-installed-plugin-empty.png" alt="已安装插件空态" width="396">](ui/images/tools-installed-plugin-empty.png)

图例：

1. 空态图标与文案：未查询到插件时显示，说明支持的 OCR / YOLO 插件协议；
2. 刷新按钮：重新查询。

要点：

- 只有查询结果为空才显示空态；有插件时只显示列表；
- 退出重进或点刷新都会重新查询，安装/卸载插件后无需重启应用。

[↑ 返回操作索引](#ui-index)

<a name="windows"></a>

## 9. 悬浮窗与虚拟屏镜像窗口

| 标题或状态 | 触摸画面时的行为 |
|---|---|
| 实时预览 | 拖动右下角手柄或双指捏合、张开，调整整个悬浮窗大小 |
| 点击穿透 | 触摸传给窗口下方的应用，标题栏不显示关闭按钮 |
| 仅预览 | 可以查看虚拟屏画面，无法向虚拟屏发送点击 |
| 可操作 | 可以在取景区点按或滑动，输入按画面比例映射到虚拟屏 |

首次配置和权限要求见[虚拟屏使用说明](虚拟屏使用说明.md)。只想让应用在返回桌面后继续运行，可直接查看[回桌面时托管应用](#home-takeover)。

### 手动执行悬浮窗

[<img src="ui/images/manual-hide-options.png" alt="隐藏悬浮窗的三个选项和关闭按钮" width="300">](ui/images/manual-hide-options.png)
[<img src="ui/images/manual-hide-options-land.png" alt="深色横屏下选择隐藏方式" width="300">](ui/images/manual-hide-options-land.png)

轻点手动执行悬浮窗顶部的箭头可收起面板。将「隐藏悬浮窗」设为「手动选择」后，长按箭头打开选项列表。点 ① 关闭列表，不执行隐藏。点 ② 中的「隐藏一次」「当前应用」或「隐藏三分钟」立即应用对应规则。窗口高度不足时可滚动选项。「隐藏三分钟」当前按 150 秒计时。

### 控件与手势拾取

[<img src="ui/images/node-controls.png" alt="控件拾取器的返回、确认、详情、方向和信息按钮" width="300">](ui/images/node-controls.png)
[<img src="ui/images/touch-corners-land.png" alt="贴边手势的四角锚点与返回、保存操作" width="300">](ui/images/touch-corners-land.png)

- **控件拾取**　① 可返回、确认或打开详情，② 用于切换节点和查看信息。信息列表每行右侧的复制按钮复制该行内容。
- **手势拾取**　点 ① 中的一个角设置定位锚点，圆心标记当前选择。靠近屏幕边缘时，标记框会调整到窗口内，轨迹坐标保持不变。点 ② 返回或保存。

<a name="live-log"></a>

### 实时详细日志

[<img src="ui/images/floating-log-search-land.png" alt="详细日志的搜索栏、翻页按钮、筛选组和缩放手柄" width="360">](ui/images/floating-log-search-land.png)

在 ① 输入关键字，用 ② 上下箭头逐条查找。③ 的四项筛选和蓝图搜索共用设置。拖动 ④ 调整大小，展开高度通常至少为 168dp，给日志正文留出空间。横屏打开或旋转后窗口高度不超过屏幕高度的 80%，点左上角按钮可收起或还原。

在「设置 → 任务设置 → 任务日志」开启「任务详细日志」，再到顶层任务的蓝图，点右上角「更多」开启「记录日志细节」。从下次运行起，点同一菜单里的「任务日志」就能跟踪执行进度。运行中打开也能看到当前步骤。

[<img src="ui/images/live-log.png" alt="两个并行分支正在执行延时动作" width="360">](ui/images/live-log.png)

1. 点顶部任务名可切换查看的任务。切换只影响当前窗口。
2. 动作开始时显示「执行中」，结束后同一行去掉标记，针脚值更新为执行结果。点右侧箭头可定位卡片并查看针脚值。
3. 循环、子任务、并行和异步分支按层级显示。点左侧箭头收起后，后续日志不会自动展开这一行。
4. 在底部搜索可查看匹配的动作。上翻或查看命中项时，新增记录不会把列表拉回底部。退出选中并滚回底部即可继续跟随。

「任务日志重置」只在根任务启动时清空历史。开启详细日志会增加执行开销，排查完可以关闭「记录日志细节」。

[↑ 返回操作索引](#ui-index)

<a name="preview"></a>

### 实时预览

[<img src="ui/images/preview-menu.png" alt="运行屏幕选择器里的预览开关" width="300">](ui/images/preview-menu.png) [<img src="ui/images/preview-menu-off.png" alt="总开关关闭时的菜单提示" width="300">](ui/images/preview-menu-off.png)

1. 在「虚拟屏管理 → 齿轮」打开「虚拟屏实时预览」总开关。顶层任务蓝图的「更多 → 运行屏幕 → 自动显示预览」默认开启，可按任务关闭并保存。子任务共用顶层任务的选择。菜单显示不全时可向上滑动。
2. 总开关关闭时，所有任务都不会自动弹出预览窗。菜单会提示总开关已关，仍可提前设置当前任务。两个开关都开启后，任务下次进入虚拟屏时自动显示画面。运行中也可点手动执行悬浮窗里的屏号查看画面。

[<img src="ui/images/task-preview.png" alt="实时预览" width="286">](ui/images/task-preview.png)

1. 标题栏显示「实时预览」和屏号。轻点标题栏或向内的箭头，直接收起为悬浮按钮。拖动标题栏移动窗口。
2. 预览区按虚拟屏实际宽高等比显示，转屏或调整分辨率后，窗口随画面改变尺寸。两侧和底部各留 2 dp 边框。首帧到达前显示等待状态。双指捏合或张开可缩放整个悬浮窗。
3. 点关闭按钮结束预览，按钮触控区为 48 × 48 dp。
4. 按住右下角的细弧线向外拖动放大窗口，向内拖动缩小。按下时弧线高亮，拖动热区为 32 × 32 dp。画面完整显示，虚拟屏分辨率和应用布局不变。

[<img src="ui/images/task-preview-passthrough.png" alt="点击穿透模式的标题栏" width="464">](ui/images/task-preview-passthrough.png)

5. 开启点击穿透时，标题栏高度为 42 dp，显示「点击穿透」和屏号。右下角手柄、收起和关闭按钮隐藏，触摸传给下方应用。点「工具 → 虚拟屏预览」可关窗。

[<img src="ui/images/preview-timeout.png" alt="虚拟屏预览未收到首帧时的诊断提示" width="242">](ui/images/preview-timeout.png)

6. 实时预览和可操作悬浮窗都会在原屏尝试恢复首帧。约 5 秒后仍未显示画面时，转圈会变成提示。「暂未收到画面」表示还没有可读帧，「收到画面但显示失败」表示预览窗还未成功显示收到的画面。保留窗口，到「虚拟屏设置 → 导出诊断日志」查看「当前取帧」。画面恢复后提示自动消失。

[<img src="ui/images/preview-button.png" alt="实时预览收起后的悬浮按钮" width="160">](ui/images/preview-button.png)

7. 收起后只显示眼睛图标按钮。拖动按钮移动位置，点一下恢复原屏和窗口大小。收起时暂停该窗口的预览绘制，任务继续运行。原屏释放后按钮随之消失。

<a name="window"></a>

### 可操作悬浮窗

[<img src="ui/images/windowed-app.png" alt="窗口化虚拟屏" width="295">](ui/images/windowed-app.png)

1. 独立标题栏显示应用名称、屏号与「可操作」状态。只读镜像显示「仅预览」。轻点标题栏或向内的箭头收起为悬浮按钮，虚拟屏分辨率保持不变。
2. 色调填充关闭按钮归还窗口租约。拖动标题栏可移动窗口。
3. 取景区保持虚拟屏比例。有控制权时可在画面内点按或滑动。
4. 拖动右下角的细弧线可连续调整整个窗口的大小。手柄上的拖动不会传给虚拟屏中的应用。

[<img src="ui/images/window-button.png" alt="可操作窗口收起后的悬浮按钮" width="160">](ui/images/window-button.png)

5. 可操作窗口收起后显示手指图标，镜像窗口显示眼睛图标。拖动按钮可移动位置，点一下恢复窗口。

两个窗口都使用项目的 Material 3 Expressive 主题。`ThemeUtil.wrap` 在悬浮窗 inflate 之前套用与 Activity 相同的主题覆盖和动态取色，避免页面是自选色、悬浮窗还停在固定黑/紫。手动释放时关闭悬浮窗，任务按销毁策略关闭屏幕后只读镜像随屏关闭。系统移除屏或通道断开时，可操作悬浮窗会尝试改绑。

<a name="home-takeover"></a>

### 回桌面时托管应用

[查看「回桌面时托管应用」的针脚与示例](卡片使用说明.md#card-HOME_TAKEOVER)

[<img src="ui/images/home-takeover-card.png" alt="回桌面托管与手动召回蓝图" width="396">](ui/images/home-takeover-card.png)

1. 在主屏运行的蓝图中添加「退出应用时执行」，选择抖音，开启触发器。
2. 在「应用」组添加「回桌面时托管应用」。连接两张卡的执行针脚，再把「触发界面」接到「应用或界面」。操作选「托管到虚拟屏」，等待默认 800 毫秒。直接返回桌面并保持片刻即可触发。
3. 点桌面原图标可在支持的系统上取回原任务。也可以另接「手动执行」，把同一张卡的操作设为「召回主屏」，指定抖音。示例中打开蓝图点 ▶ 即可召回。

[下载抖音示例任务](examples/douyin-home-card.tt) · [查看蓝图原图](examples/douyin-home-card.png)

[<img src="ui/images/managed-release.png" alt="释放前召回" width="720">](ui/images/managed-release.png)

1. 在「设置 → 任务设置 → 虚拟屏」点「释放所有虚拟屏」并确认，会先尝试召回蓝图托管的应用。无法确认召回时中止释放。其他虚拟屏上的应用会随屏关闭。

<a name="takeover"></a>

### 智能接管

[<img src="ui/images/smart-takeover.png" alt="智能接管设置" width="396">](ui/images/smart-takeover.png)

1. 「离开应用后自动移回虚拟屏」适用于切到其他应用或返回桌面。开启后可调整等待时间，默认 1 秒。等待期间切回原应用会取消本次移回。
2. 「目标应用进入小窗后自动移回」仅作用于当前任务的原窗口。开启后默认等待 2 秒，小窗边界变化会重新计时。两个开关默认关闭，各自保留 0～10 秒的设置。
3. 「主屏占用超时」从主屏占用开始计时，默认 10 分钟，设为 0 可取消超时限制。

[<img src="ui/images/takeover-badge.png" alt="手动执行悬浮窗的接管角标" width="630">](ui/images/takeover-badge.png)

1. 角标位于运行按钮上方，显示主屏使用、移回倒计时、正在移回、等待画面和恢复状态。点击倒计时会提前复查，窗口仍符合条件才移回。点击「继续」可跳过主屏占用等待。搬移和画面确认期间不可跳过。

移回失败或反复回到主屏时，点击「重试」重新核对目标窗口。已手动暂停的任务仍需手动继续。

<a name="display-state"></a>

### 虚拟屏状态

[<img src="ui/images/display-pool-status.png" alt="虚拟屏设置状态" width="720">](ui/images/display-pool-status.png)

1. 状态行只读，每块虚拟屏各占一行，列出屏号、实际分辨率、DPI 和控制状态，末尾显示系统屏数量。最多同时管理 3 块屏。顶层任务独立用屏，子任务和并行分支共用根任务的屏。

[↑ 返回操作索引](#ui-index)

<a name="rules"></a>

## 10. 交互规则清单

- **即时生效**：开关、选择组、多选浮层、搜索过滤；
- **确认生效**：数字/自定义参数弹窗、删除/释放确认、脚本编辑器的「保存」；
- **长按**已连线的针脚可拖动换线，长按可排序的动态针脚整行可拖动换位。固定针脚不能换位。
- **错误处理**：输入类就地报错并保留弹窗；脚本试运行错误显示在结果面板；系统能力不可用时说明原因并给出替代入口；
- **状态可见**：选中/勾选/禁用/运行中/失败原因必须有视觉差异，不能只靠日志；
- **无障碍**：图标按钮必须有 contentDescription；纯装饰图标 importantForAccessibility=no。

[↑ 返回操作索引](#ui-index)

<a name="maintenance"></a>

## 11. 截图生成与维护流程

<a name="files"></a>

### 11.1 目录与命名

```
docs/UI组件说明.md                 本文档
docs/ui/annotations.json           截图裁切与红框坐标
docs/ui/images/src/*.png           原始截图（不直接被文档引用）
docs/ui/images/*.png               带编号标注的成品
tools/docs/annotate_ui.py          标注生成脚本
```

命名使用小写短横线，按“页面-组件[-状态]”命名，例如 `blueprint-topbar.png`、`pin-multiselect.png`、`dialog-number-error.png`。

<a name="annotate"></a>

### 11.2 新增/修改一张截图

1. 真机截图：`adb -s <serial> exec-out screencap -p > capture.png`；
2. 把原图放入 `docs/ui/images/src/`，覆盖同名文件；
3. 在 `docs/ui/annotations.json` 增加/修改条目：
   - `source`：原始文件名；
   - `out`：成品文件名；
   - `crop`：`[x, y, width, height]`，只保留组件区域；
   - `boxes`：按 `n` 编号的 `x/y/w/h`；
4. 运行 `python tools/docs/annotate_ui.py` 重新生成成品；
5. 运行 `python tools/docs/annotate_ui.py --check` 检查源图/成品是否齐全；
6. 在本文对应章节更新图例编号与说明，确认图片路径可访问。

<a name="checklist"></a>

### 11.3 UI 改动检查清单

提交 UI 改动前逐项确认：

- [ ] 本文对应章节已更新（组件行为、状态、限制）；
- [ ] 截图已重拍或确认旧图仍准确；
- [ ] 图例编号与图内红框一致；
- [ ] 按钮文字完整、无截断，图标未被裁剪；
- [ ] 错误态/空态/禁用态至少覆盖一种；
- [ ] 深色主题或横屏布局有差异时补充说明；
- [ ] `python tools/docs/annotate_ui.py --check` 通过；
- [ ] 构建与单测通过，并真机验证交互。

<a name="review"></a>

### 11.4 审批与提交

- UI 相关 PR 必须包含文档/截图改动，或明确说明“为什么不需要改文档”；
- 提交信息使用 `feat(ui): ...` / `fix(ui): ...`，正文列出受影响的组件；
- 评审人重点检查：截图与代码是否一致、按钮是否完整、是否误用确认/即时生效规则。

[↑ 返回操作索引](#ui-index)

<a name="history"></a>

## 12. 变更记录

后续变更统一记录在[总更新日志](../更新日志.md)。

<details>
<summary>查看早期界面版本记录</summary>

| 日期       | 版本        | 变更                                                                                                                                                |
| ---------- | ----------- | --------------------------------------------------------------------------------------------------------------------------------------------------- |
| 2026-12-09 | 初版        | 建立任务页、蓝图顶栏、针脚多选、输入/报告弹窗、设置选择组、窗口化悬浮窗的说明与截图                                                                 |
| 2026-12-10 | 261210_0048 | 设置页新增「应用列表权限」行与说明弹窗；权限自检改为 5 项、数量动态；补设置页截图与图例                                                             |
| 2026-12-10 | 261210_0142 | 脚本卡新增全屏编辑器（等宽、示例、只读试运行、结果面板）与脚本针脚铅笔入口；补截图与图例                                                            |
| 2026-12-11 | 261211_0    | 悬浮窗改为镜像当前唯一虚拟屏（不再单独建屏），标题带 `屏 #displayId`、点按按比例反算注入；应用选择弹窗文案同步                                        |
| 2026-12-10 | 261210_2202 | 底部三个 Tab 页改为常驻（切页只做显示切换，不再重建视图），首次进入先出骨架再滑入；设置页「权限设置」「任务设置」两组改为首帧后补齐；视觉与截图不变 |
| 2026-12-11 | 261211_2103 | 工具页新增「已安装插件」入口与二级列表页：按 `top.bogey.ocr.OcrService` 枚举插件应用、点击跳系统应用详情、空态与刷新；补三张截图与图例 |
| 2026-12-11 | 261211_2133 | 「已安装插件」支持 YOLO 插件协议：按 `top.bogey.yolo` 补充枚举、列表显示 OCR/YOLO 类型标签并合并同包多协议；空态文案改为 OCR / YOLO，更新列表与空态截图 |
| 2026-12-14 | 261214_0103 | 新增「手柄输入」事件卡与「配置手柄」弹窗：设备范围、分组按键列表、录入/测试、触发方式与长按阈值；竖屏单列、横屏双栏并支持旋转保留草稿，补截图与图例 |
| 2026-12-14 | 261214_0208 | 新增「发送手柄输入」执行卡：操作/按键/摇杆/持续时间/通道、成功/失败/失败原因与失败出口；优先可枚举 UHID 虚拟手柄并按屏关联，事件注入作为兼容通道，补卡片渲染图 |
| 2026-12-12 | 261212_1802 | 应用列表权限支持国内 ROM 的 `GET_INSTALLED_APPS` 运行时申请：说明弹窗增加「立即授权」，权限自检项也走运行时申请；授权/撤销后自检缓存按厂商权限状态失效，更新弹窗截图与图例 |
| 2026-12-14 | 261214_0013 | 完成 Material 3 Expressive 剩余迁移：中性表面层级与昼夜色板、Expressive 图标按钮/按钮组/卡片、分组标题字阶、工具卡、任务空态与主色 FAB、蓝图卡片与浮起控件状态色、任务代码 Chip、悬浮窗统一动态取色与 RemoteViews 小组件配色；补三张主题截图 |
| 2026-12-14 | 261214_0334 | 设置页重排为六组（权限设置、应用设置、任务设置、蓝图设置、偏好设置、系统辅助），跨组迁移自动重启无障碍/开机自启/手动执行/小窗优化/隐藏后台；横屏双栏同步，权限设置改为首屏构建；补应用设置、任务设置、偏好与系统辅助、横屏四张截图与图例 |

</details>
