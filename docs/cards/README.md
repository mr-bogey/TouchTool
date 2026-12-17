# 卡片渲染图

这些 PNG 是各动作卡片在真机上的实际渲染结果，供 [卡片使用说明](../卡片使用说明.md) 与文档站 [卡片说明](../docs/cards/index.html) 引用。文件名 = `ActionType` 名（如 `MANUAL_START.png`），一张卡片一张图；统一按 **2 倍密度**（`densityDpi=320`）离屏直渲、不做缩放，出图宽度随卡片内容（实测约 264–1032 px），文档站按 `max-width:480px` 显示（即 2x 图）。

另有**选项状态图**，命名 `<ActionType>_<序号>.png`（如 `FIND_NODE_1.png`），展示同一张卡在不同「方式」下的针脚显隐：序号 1–5 依次对应 文本 / ID / 正则路径 / 类名 / 描述（身份是默认状态，直接用 `TYPE.png`，不另出图）。它们与默认图同一条渲染路径（2 倍密度直渲），只在渲染前把「方式」针脚切到对应下标，只在卡片说明的「各方式的状态截图」里引用。

## 重新生成

渲染器是 **debug 专用**（`app/src/debug`，不进 release 包）：它把 `ActionMap` 里的全部动作卡片离屏渲染成 PNG（`TYPE.png`），并为「查找控件」「控件是否存在」各渲染 5 张「方式」状态图（`TYPE_1..5.png`，2 倍密度出图），存到应用外部目录 `cards/`。

1. 连接真机并安装 debug 包：

   ```
   gradlew.bat :app:assembleDebug
   adb install -r app/build/outputs/apk/debug/app-debug.apk
   ```

2. 打开渲染页（渲染完会写出 `_DONE.txt`，显示成功/失败数量；debug 包还有 `CardGalleryActivity` 可视化画廊入口）：

   ```
   adb shell am start-foreground-service -n top.bogey.touch_tool.debug/top.bogey.touch_tool.debug.CardRenderService
   ```

3. 等 `_DONE.txt` 出现后拉回图片：

   ```
   adb shell cat /sdcard/Android/data/top.bogey.touch_tool.debug/files/cards/_DONE.txt
   adb pull /sdcard/Android/data/top.bogey.touch_tool.debug/files/cards/ docs/cards/
   ```

   已有同名的默认状态图会跳过，方式状态图每次覆盖重画；失败项会写进 `_DONE.txt`，可单独重跑补齐。渲染在前台服务里用应用主题上下文离屏完成（不依赖 MainActivity），针脚颜色按 `PinInfo` 定义色描边；所有图统一按 2 倍密度直渲、不做缩放。

## 已知边界

- 卡片按「未连线、默认值、按全局卡片展开状态」渲染，图中不体现用户自己填的针脚值。
- 动态针脚卡片（四个方位的 RecyclerView）在小屏上可能只显示部分针脚。
- 渲染器使用离屏测量，个别卡片（依赖窗口布局的）与画布上的观感可能有细微差别。
- 下拉选项类针脚（`NotLinkAblePin`）槽位在实机就是灰色空心圆，图中同样如此。
