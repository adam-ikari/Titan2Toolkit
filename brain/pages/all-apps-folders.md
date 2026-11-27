---
id: all-apps-folders
title: "应用抽屉(All Apps)内支持创建文件夹"
category: decision
status: active
tags: [launcher3, allapps, folder, xposed]
created: "2026-11-25T20:22:04"
updated: "2026-11-27T14:43:27"
---

<!-- compiled_truth -->
## 结论

需求是**应用抽屉（All Apps）里支持创建文件夹**，不是桌面放 `@drawer` 文件夹打开抽屉。旧的 `DrawerFolderHooks` 整套实现已删除并归档。

用户确认的最终交互（2026-11-26 定）：
- 创建/加入：在抽屉里**长按应用**弹模块自己的菜单，选「新建文件夹（含此应用）」或「加入 <已有文件夹>」。
- 排序：文件夹固定在抽屉顶部；**进文件夹的应用从抽屉主列表移除**，不留重复图标。
- 展开：和桌面文件夹一样用 Launcher 原生 `Folder` 就地展开。
- 桌面建快捷方式行为保持原样，不拦截。

## 实现要点

- 数据：`all_apps_folders` JSON 存模块私有 prefs，经 `ConfigProvider.put_all_apps_folders` 由抽屉进程写入；`RemoteConfig.allAppsFolders()` 读，写后 `updateAllAppsFolders()` 同步 2 秒缓存。不碰 Launcher 数据库（原生展开用的临时 FolderInfo 条目 id=-1，不会改到真实 DB 行）。
- 显示：`AllAppsFolderHooks` hook `AlphabeticalAppsList.updateAdapterItems()`，清掉旧注入条目 + 文件夹内应用的条目，再把文件夹作为复用 VIEW_TYPE_ICON 的 `AdapterItem` 插到 `mAdapterItems` 顶部。
- 假 `AppInfo` 的 component 必须是真实包名 `io.github.adam_ikari.titan2toolkit`，否则报「未安装该应用」。
- 图标：`BitmapInfo.bitmap` 内部位图字段叫 `icon`；AOSP 原生风格用主题 attr `folderBackgroundColor` 圆角底板 + 最多 4 个应用预览（硬件位图先 `.copy(ARGB_8888, false)`）。
- 菜单：hook `ItemLongClickListener.onAllAppsItemLongClick(View)`，返回 true 吃掉原生长按，用 `PopupWindow` 显示模块菜单。
- 原生展开：`NativeFolderOpener` hook `ItemClickHandler.onClick(View)`，用 AOSP 的 `FolderIcon.inflateFolderAndIcon(...)` + `Folder.animateOpen()`；`AppInfo` 先转成 `WorkspaceItemInfo` 副本，否则 `PreviewItemManager.setDrawable` 空指针。失败时回退到模块 Activity。
- 展开定位：`addView()` 不会同步执行 `BaseDragLayer.onLayout()`，而 `Folder.centerAboutIcon()` 会同步通过 `getDescendantRectRelativeToSelf()` 读取 FolderIcon 当前 bounds。因此在 `animateOpen()` 前，按锚点计算 `customPosition` 后立即对临时 FolderIcon 做 EXACTLY measure + `layout()`；不能只写 `LayoutParams.x/y`。
- `AllAppsFolderActivity` 已去掉系统标题栏（它会盖住列表前两项），改为自绘表头 + 底部关闭按钮；从文件夹里点应用可正常拉起（真机点“时钟”打开了 DeskClock）。

## 为什么不用拖放（已作废）

真机探针：从抽屉长按拖动，`onDriverDragEnd` 坐标正确（1060,935），但 `dropTarget` 是 `Workspace`，落点命中的是桌面 `FolderIcon`，视图树里**没有抽屉视图**。这台固件从抽屉拖动会立刻收起抽屉，原厂 drop 必然落到桌面建快捷方式/加桌面文件夹。拖放无法指向另一个抽屉图标。

## 验证状态（2026-11-27）

- 已真机验证：长按菜单写入配置并刷新；文件夹内应用从主列表消失，无重复图标；点文件夹内应用可拉起目标应用（DeskClock）；原生 Folder 能打开并显示 AOSP 面板。
- 偏左上根因已离线确认：`NativeFolderOpenerTest` 先复现 `animateOpen()` 时 FolderIcon `left=0`（期望 100），修复后同步布局得到 `left/top/width/height=100/150/60/60`。AOSP16 源码与固件 `launcher.apk` 的 `Folder.centerAboutIcon` / `BaseDragLayer.onLayout` 字节码一致。
- 本地验证：7 个测试套件共 24 项，0 失败 / 0 错误；`./gradlew :app:testDebugUnitTest :app:assembleRelease --offline` 通过。release APK SHA-256 `b9cb3b35c7f93956661e3aaa4abf100e9440bb5e37768fb1bbe9cd7c03644e9a`。
- **真机待验证**：最新修复版尚未部署。旧 a2mcp 隧道 SSL EOF；配置中的新隧道返回 Cloudflare 530 Origin DNS error；本地 ADB 设备为 unauthorized。部署恢复后需确认 Folder 面板跟随被点图标居中，而非偏左上。

## 待做

- 部署最新版，确认原生 Folder 展开位置跟随抽屉图标。
- 单应用文件夹展开（`shouldAnimateOpen` 对 items<=1 直接返回）。
- 应用更新导致包名变化时的清理策略（目前按包名匹配）。


## Timeline

- time: 2026-11-25T20:22:04
  kind: decision
  summary: "Created this page: 应用抽屉(All Apps)内支持创建文件夹"
  source: "用户纠正需求 + AOSP16 Launcher3 AlphabeticalAppsList/BaseAllAppsAdapter 源码"
  affects: [all-apps-folders]

- time: 2026-11-25T20:22:04
  kind: decision
  summary: "需求从桌面@drawer改为All Apps内建文件夹；里程碑1(数据持久化+顶部条目+点击展开)已本地实现，真机验证因隧道中断待做"
  source: "用户选择 + 本地源码 + ./gradlew test/assembleRelease"
  affects: [all-apps-folders]

- time: 2026-11-25T21:35:31
  kind: decision
  summary: "里程碑2已本地实现：ConfigProvider新增put_all_apps_folders写入方法；DragController.drop hook根据落点找All Apps目标应用/文件夹条目，拖应用到应用上建新文件夹、拖到文件夹条目上加入；写配置后反射调用updateAdapterItems刷新。本地编译与单测通过。真机验证仍阻塞：两条a2mcp隧道均不可达。"
  source: "AOSP16 Launcher3 DragController/DropTarget源码 + 本地源码"
  affects: [all-apps-folders]

- time: 2026-11-26T15:19:09
  kind: decision
  summary: Rewrote compiled_truth to the new best understanding
  source: brain update-truth
  affects: [all-apps-folders]

- time: 2026-11-26T15:19:09
  kind: reversal
  summary: "拖放建文件夹方案作废：真机探针证明从抽屉长按拖动会立即收起抽屉，dropTarget=Workspace、落点是桌面文件夹，无法指向另一个抽屉图标。改为hook onAllAppsItemLongClick弹PopupWindow菜单；AOSP原生文件夹图标用folderBackgroundColor圆角底板+应用预览；假AppInfo包名修正为io.github.adam_ikari.titan2toolkit；文件夹内应用从主列表移除。"
  source: "真机adb logcat探针 + uiautomator dump + AOSP16 Launcher3源码"
  affects: [all-apps-folders]

- time: 2026-11-26T16:50:57
  kind: decision
  summary: "验证点文件夹内应用时发现uiautomator能列出条目但截图看不到：系统标题栏覆盖列表前两行[0,219]，点击落点在标题栏上。本地已改为FEATURE_NO_TITLE+自绘表头+底部关闭按钮，./gradlew test assembleRelease通过；部署被隧道530/SSL EOF阻塞，真机未验证。"
  source: "真机uiautomator bounds + screencap + 本地编译"
  affects: [all-apps-folders]

- time: 2026-11-27T13:08:17
  kind: decision
  summary: Rewrote compiled_truth to the new best understanding
  source: brain update-truth
  affects: [all-apps-folders]

- time: 2026-11-27T13:08:17
  kind: decision
  summary: "进度记录：抽屉文件夹改为长按菜单建/加文件夹、AOSP原生图标、文件夹内应用从主列表移除；点应用拉起真机验证通过（DeskClock）。新增NativeFolderOpener复用FolderIcon.inflateFolderAndIcon+Folder.animateOpen实现与桌面一致的就地展开，已打出opened native folder日志，但面板位置在左上角未解决；最新AOSP复用版仅本地编译通过，隧道530未部署。"
  source: "真机adb/uiautomator日志 + 本地源码 + ./gradlew test assembleRelease"
  affects: [all-apps-folders]

- time: 2026-11-27T14:09:11
  kind: decision
  summary: "定位并修复原生 Folder 展开位置偏左上：addView 后同步测量/布局 FolderIcon；新增 RED-GREEN 回归测试，24 项单测与 release 构建通过，真机部署仍被隧道/ADB 授权阻塞"
  source: "NativeFolderOpenerTest RED-GREEN + AOSP16 Folder/BaseDragLayer 源码 + 固件 launcher.apk classes4.dex 字节码 + ./gradlew :app:testDebugUnitTest :app:assembleRelease"
  affects: [all-apps-folders]

- time: 2026-11-27T14:43:27
  kind: decision
  summary: "新增 API 35 模拟器 instrumentation CI，覆盖真实 Android View 下的 NativeFolderOpener 定位、Provider 和文件夹 Activity；Titan 专有行为仍需真机"
  source: ".github/workflows/ci.yml + androidTest + sharedTest"
  affects: [ci-emulator-verification]
