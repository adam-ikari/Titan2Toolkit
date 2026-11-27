---
id: split-nine-to-one
title: "分屏 9:1 档位：编译期关掉后靠注入 SnapTarget 恢复"
category: decision
status: active
tags: [systemui, xposed, split, firmware]
created: "2026-11-23T08:45:06"
updated: "2026-11-27T13:08:17"
---

<!-- compiled_truth -->
## 结论

Titan 2 国际版固件（TEE 2026042212，Android 16）原生不支持 9:1 / 90:10 分屏。模块在 SystemUI 进程 hook 三处：`DividerSnapAlgorithm` 构造注入两个 9:1 snap 档位、`SplitLayout.updateBounds` 补回固件裁剪的 offscreen bounds 修正、`StageCoordinator.updateSurfaceBounds` 反射复刻 OffscreenTouchZone 实现点小窗展开。开关 `ninety_ten_split` 默认 false。**只支持左右分屏；上下/左右方向切换已删除。**

## 真机验证（2026-11-25，TTANCN2100002663）

- 拖分隔条到 9:1：`offscreen bounds applied at 9:1 position 1282`，应用未被挤压。
- 点 10% 小窗：`offscreen tap zone installed at snap 3` → `AOSP fling to other side: pos=1282` → 展开为 90:10；交替点击可在 10:90 / 90:10 间切换。大窗内点击正常；小窗里应用不响应点击、只触发展开（AOSP 原版行为，用户确认保持）。
- 无 `FATAL EXCEPTION`。

## 三个真机坑（推翻此前推断）

1. **hook 安装时机与 classloader**：`onPackageReady` 传入的 cl 找不到 `DividerSnapAlgorithm / StageCoordinator / DividerView`（类在 `MtkSystemUI.apk` 的 `classes2.dex`）。改为在 `onPackageLoaded` 安装，`resolveSystemUiClassLoader` 挑能加载这些类的 `PathClassLoader[MtkSystemUI.apk]`。
2. **getRemotePreferences 是空表**：框架 configs 表不含模块私有 `features.xml`，构造时读取必然 false。改在 `updateBounds` 回调用 `RemoteConfig.ninetyTenSplit(SystemUIHooks.context())` 走 provider 读开关并惰性注入（`lazy injected 9:1 snap targets`）。
3. **线程**：AOSP 的 split shell 和触摸层 View 都属于 `wmshell.main`；创建、点击 fling、release 全部留在 `updateSurfaceBounds` 回调所在线程。早期版本在 main 建层、跨线程 post/release，导致 `CalledFromWrongThreadException` 和"展开后再点又折叠"。现在没有任何跨线程 post。

## 固件证据

- 9:1 档位由 `enableFlexibleTwoAppSplit` flag 控制，固件编译期为 false，`areOffscreenRatiosSupported()` 被 R8 删除。
- `updateBounds` 的 offscreen 修正被裁成空 `getClass()` 残留；AOSP 对**所有**位置连续修正，`playSwapAnimation` 反序传 Rect 且 `setEffectBounds=false`（hook 跳过）。
- `mFirstSplitTarget`/`mLastSplitTarget`/`mMiddleTarget` 是 final，且固件里只在 `snap()` free-snap 分支被读；9:1 位置不命中该分支，因此不反射写 final 字段，fling 目标按 `snapPosition` 从 `mTargets` 取。

## 实现要点（当前代码）

- `OffscreenTapHooks`：每个 `SplitLayout` 一个 `ZoneState`（单张 `IdentityHashMap`），无 debounce、无 looper 查找；档位变化才换层，拖动/fling 期间只撤旧层不建新层；触摸层整窗吞事件。
- `DividerTapHooks`：点击/长按分隔条白线弹菜单，只有一项「对调应用」。菜单不能用 PopupMenu（锚在 WWM 表面主屏不可见），改为用 SystemUI 应用上下文往屏幕 WindowManager 加一个居中 LinearLayout，点外部收起。
- `SplitLayoutAosp`：只保留 `flingDividerToOtherSide`；`toggleDirection`/`refreshDividerOrientation` 及方向相关反射已删除。
- 23 个单元测试绿，debug/release 构建通过。

## 未验证

- 双屏/多显示隔离；swap 动画期间的视觉表现；菜单浮层在真机上的可见性（待最新 APK 验证）。


## Timeline

- time: 2026-11-23T08:45:06
  kind: decision
  summary: "Created this page: 分屏 9:1 档位：编译期关掉后靠注入 SnapTarget 恢复"
  source: "TEE 2026042212 固件 dexdump/aapt + AOSP 16 源码对照"
  affects: [split-nine-to-one]

- time: 2026-11-23T08:46:15
  kind: decision
  summary: "确认固件裁剪 + 确定反射注入方案"
  source: "MtkSystemUI.apk dexdump + AOSP android16-release 源码"
  affects: [split-nine-to-one]

- time: 2026-11-23T12:53:07
  kind: evidence
  summary: "真机验证通过：日志确认 hook 安装与两次 injected 9:1 snap targets；修复了 SystemUI 两个 hook 相互阻断的控制流 bug"
  source: "远程 MCP 连接 Titan 2 (TTANCN2100002663) logcat"
  affects: [split-nine-to-one]

- time: 2026-11-23T16:12:02
  kind: decision
  summary: Rewrote compiled_truth to the new best understanding
  source: brain update-truth
  affects: [split-nine-to-one]

- time: 2026-11-23T16:12:17
  kind: evidence
  summary: "定位应用挤压根因=固件裁剪updateBounds的offscreen修正；补回applyOffscreenBounds并修context陷阱（SystemUI进程用SystemServer.context查provider被拒导致开关读false）。真机三hook安装成功+两次注入+无SecurityException；tap-to-expand仍缺"
  source: "AOSP android16-release SplitLayout.java + MtkSystemUI dexdump + Titan 2 logcat"
  affects: [split-nine-to-one]

- time: 2026-11-23T17:59:04
  kind: decision
  summary: Rewrote compiled_truth to the new best understanding
  source: brain update-truth
  affects: [split-nine-to-one]

- time: 2026-11-23T17:59:04
  kind: decision
  summary: "实现 tap-to-expand：反射复刻 OffscreenTouchZone，hook StageCoordinator.updateSurfaceBounds，点击小窗 fling 到对侧；APK 构建测试通过，真机验证因设备离线受阻"
  source: "AOSP android16-release OffscreenTouchZone/SplitLayout + 固件 dexdump"
  affects: [split-nine-to-one]

- time: 2026-11-23T19:30:45
  kind: decision
  summary: "回归修复：tap-to-expand 版拖不到9:1 的根因=updateSurfaceBounds 每帧同步 touch zone，拖动刚接近9:1 就立即创建层级MAX_VALUE的透明触摸层盖住小窗并拦截正在进行的拖动。改为 debounce 600ms：拖动期间不断重置计时，只有停在9:1档位后才创建。另新增单击分隔条切换左右/上下+对换应用：固件原生双击链路(onDoubleTap→switchSplitPosition)完整，补单击用延迟350ms规避双击冲突(双击时跳过单击避免切两次)。APK md5 cbf358d7。"
  source: "代码分析：固件 onTouch/onDoubleTap 反编译 + AOSP StageCoordinator"
  affects: [split-nine-to-one]

- time: 2026-11-23T20:31:37
  kind: decision
  summary: "按用户要求裁剪AOSP源码用于分屏机制：新增SplitLayoutAosp.java逐行照搬AOSP rotateTo（横竖切换）与flingDividerToOtherSide（tap展开），反射操作固件保留的字段(mRotation/mRootBounds/mTempRect/mIsLeftRightSplit/mFirstSplitTarget等)。固件裁剪现状：rotateTo/populateTouchZones/setDividerInteractive/getFirstSplitTarget/EMPHASIZED被裁；switchSplitPosition/playSwapAnimation/snapToTarget/onLayoutSizeChanged保留。isLeftRightSplit只剩2参版且OEM加了persist.sys.agui_gms_board_info属性，故在SplitLayoutAosp内联3参逻辑(landscape^(allow&&large))。OffscreenTapHooks点击动作改为调AOSP fling算法。长按分隔线500ms弹PopupMenu(切换方向/对调)：对调用固件switchSplitPosition，方向用rotateTo+onLayoutSizeChanged重算。移除旧单击切换。APK md5 69ba0767。"
  source: "AOSP android16-release SplitLayout.java/OffscreenTouchZone.java/StageCoordinator.java + 固件c2.dump反编译"
  affects: [split-nine-to-one]

- time: 2026-11-23T20:50:34
  kind: evidence
  summary: "代码评审发现并修复3个缺陷：(1) flingDividerToOtherSide缺AOSP防重入检查mDividerFlingAnimator，连点会启动多个fling；且用位置中点判断档位不精确，改用calculateCurrentSnapPosition()+SNAP常量。(2) PopupMenu在SystemUI非Material主题context会抛requires Theme.Material，用ContextThemeWrapper(Theme_Material_Dialog_Alert)包裹。(3) verify isLeftRightSplit内联逻辑isLandscape^(allow&&large)与固件2参字节码逐条一致。编译通过APK md5 87c3be03。已知限制：rotateTo后未调updateConfiguration(会early return因config未变)，mSplitWindowManager分隔条方向可能不同步，需真机验证。"
  source: "代码评审 + 固件字节码对照 + AOSP源码"
  affects: [split-nine-to-one]

- time: 2026-11-23T21:01:10
  kind: reversal
  summary: "推翻上一轮rotateTo方案：第一性原理发现rotateTo(toRotation)的语义是屏幕物理旋转，它交换mRootBounds宽高是因为屏幕真的从1080x2400变成2400x1080。但我们的场景屏幕没转，照搬会向布局撒谎——窗口摆到不存在的尺寸、snap档位全错。根因：照搬了AOSP代码却没照搬它的前提。修正：toggleDirection只翻转mIsLeftRightSplit这一个boolean，绝不改mRootBounds（客观事实），然后updateLayouts()用真实bounds+新方向重建mSplitState和DividerSnapAlgorithm，initDividerPosition保持分隔条比例。删除了rotateTo和内联isLeftRightSplit。APK md5 af0cd5d2。教训：照搬AOSP方法前必须验证其调用前提是否成立。"
  source: "第一性原理分析：AOSP onDisplayChange调用上下文 + updateLayouts源码 + 固件未旋转屏幕的事实"
  affects: [split-nine-to-one]

- time: 2026-11-24T07:39:06
  kind: decision
  summary: "新增MiniModeHooks替代原厂mini模式（三指下滑触发）：反编译agui-services.jar的MiniModeController.toggleMiniMode确认原厂本质=mWm.setForcedDisplaySize(0,mini_w,mini_h)+改density，全局调整。新增hook system_server的toggleMiniMode，不调chain.proceed阻止全局缩放，改为AOSP单应用窗口机制：IActivityTaskManager.getTasks(1)拿前台task token→WCT.setWindowingMode(FREEFORM)+setBounds(3:4)→WindowOrganizer.applyTransaction。3:4=宽高比，以屏高1440算宽1080居中(left180)。persist.sys.agui_mini_mode作toggle标志。已验证TaskInfo.token类型=WindowContainerToken与WCT签名匹配。APK md5 待确认。"
  source: "agui-services.jar反编译 + framework.jar签名验证"
  affects: [split-nine-to-one]

- time: 2026-11-24T11:45:56
  kind: decision
  summary: "根因修复(90:10拉不到)：DividerSnapAlgorithm 构造发生在 SystemUI Application 就绪之前，inject() hook 回调里用 SystemUIHooks.context()→ActivityThread.currentApplication() 此时返回 null，RemoteConfig.ninetyTenSplit(null) 返回默认 false，导致 9:1 snap target 从不注入——hook 装了但功能永不生效。之前多次\"验证通过\"只看到 hook 安装日志，没确认注入实际发生。修复：RemoteConfig 新增 ninetyTenSplitFromPrefs(SharedPreferences)，SplitRatioHooks 与 OffscreenTapHooks 的 hook 回调改用 module.getRemotePreferences(FeatureFlags.PREFS) 直读模块 prefs，无 context/时机依赖。删除过时测试 OffscreenTapHooksTest(测的 targetFieldForSnap 早已被 SplitLayoutAosp 取代)。编译+单测通过，APK md5 13c5308c。真机验证受阻：reboot 后设备 root(su)丢失、Vector 框架日志目录不可访问，无法确认 getRemotePreferences 在该框架返回正确 prefs，也无法抓注入日志；需在 root 恢复的设备上验证三指下拉/拖分隔条能否到 9:1。"
  source: "smali 静态分析 + 单次构造时机推断"
  affects: [split-nine-to-one]

- time: 2026-11-24T16:40:53
  kind: reversal
  summary: "推翻上一轮getRemotePreferences修复：三方代码评审确认该API读的是Vector框架configs表，不是app私有features.xml。MainActivity写app私有prefs，ConfigProvider读app私有prefs(所以provider可读true)，但module.getRemotePreferences(\"features\")读框架configs表为空→getBoolean返回默认false→注入永远跳过。这解释了provider显示开关true但9:1不生效。根因2：Class.forName(ALGORITHM,false,cl)真机抛异常(属性探针停在install-called未到ctors)，设备APK确含该类，最可能是onPackageReady传入的cl非加载wm_shell的loader(自定义AppComponentFactory)或类其实属system_server进程。根因3：onPackageReady时机在Application之前，warmUp(context())的context为null被丢弃且无重试。其他高危：mFirstSplitTarget等是final字段反射写入ART不保证生效；toggleDirection漏更新divider方向衍生状态；双屏静态状态串扰；600ms debounce无真正drag-state判定；updateBounds在swap场景Rect反序且equality gate导致跳变。"
  source: "三方只读代码评审 + 真机SystemProperty探针 + libxposed API契约"
  affects: [split-nine-to-one]

- time: 2026-11-24T16:57:50
  kind: decision
  summary: "修复上一轮评审的5处高危缺陷：不写final缓存字段、bounds连续修正并跳过swap、tap状态按layout隔离+isMoving判定、方向切换补衍生状态"
  source: "AOSP16源码(SplitLayout/DividerSnapAlgorithm/DividerView/SplitWindowManager) + 固件DividerSnapAlgorithm.smali + 本地单测23项/assembleRelease"
  affects: [split-nine-to-one]

- time: 2026-11-24T16:57:56
  kind: evidence
  summary: "修复上一轮评审的5处高危缺陷：(1)删掉对final缓存字段mFirstSplitTarget/mLastSplitTarget/mMiddleTarget的反射写入，fling目标改按snapPosition从mTargets取；(2)offscreen bounds改连续修正并跳过swap动画setEffectBounds=false的反序Rect调用；(3)OffscreenTapHooks状态改按SplitLayout实例IdentityHashMap隔离，换9:1侧重建zone；(4)debounce外加DividerView.isMoving()+mDividerFlingAnimator拖动判定；(5)toggleDirection补updateInvisibleRect()+DividerView.setup()。依据AOSP16源码+固件smali；23单测绿、assembleRelease通过；真机仍未验证。"
  source: "AOSP16 SplitLayout/DividerSnapAlgorithm/DividerView/SplitWindowManager源码 + /tmp/DividerSnapAlgorithm.smali + ./gradlew test + assembleRelease"
  affects: [split-nine-to-one]

- time: 2026-11-24T23:45:57
  kind: reversal
  summary: "推翻上一轮'context/时机导致注入跳过'的推断：真机 logcat 显示 onPackageReady 传入的 classloader 里 ClassNotFoundException(com.android.wm.shell.common.split.DividerSnapAlgorithm / splitscreen.StageCoordinator / common.split.DividerView)，类其实在 MtkSystemUI.apk 的 classes2.dex。修复：SystemUI hook 安装改到 onPackageLoaded(PackageLoadedParam)，并挑一个真的能 Class.forName 到 DividerSnapAlgorithm 的 classloader（resolveSystemUiClassLoader 依次试 default/app context/模块自身）。装新APK后重启SystemUI，logcat 确认5处hook全部安装：resolved PathClassLoader[MtkSystemUI.apk]、hooked SplitShadeStateControllerImpl/DividerSnapAlgorithm/SplitLayout.updateBounds/updateSurfaceBounds/DividerView。尚未验证注入实际发生与交互表现，因为设备锁屏且 autotouch 停在黑屏，需要用户手动进分屏。"
  source: "真机 adb logcat (TTANCN2100002663) + libxposed api 101.0.1 XposedModuleInterface + ModuleMain.java 修改"
  affects: [split-nine-to-one]

- time: 2026-11-25T01:14:20
  kind: decision
  summary: "真机验证通过：onPackageLoaded+provider惰性注入成功，9:1可拖到、点小窗展开、无崩溃；记录wmshell线程与getRemotePreferences空表两个坑"
  source: "Titan2 TTANCN2100002663 logcat + adb 交互 + AOSP16 OffscreenTouchZone.java + 本地单测"
  affects: [split-nine-to-one]

- time: 2026-11-25T01:14:55
  kind: evidence
  summary: "真机验证闭环：新APK fa48dacc 装到 TTANCN2100002663，logcat 确认 lazy injected 9:1 snap targets、offscreen bounds applied at 9:1 position 1282、offscreen tap zone installed at snap 3、AOSP fling to other side pos=1282/132 交替切换，无 FATAL EXCEPTION；大窗点击正常，小窗点击只展开（AOSP原版行为，用户确认保持）。修复了点击导致SystemUI崩溃的CalledFromWrongThreadException：fling回投到updateSurfaceBounds所在的wmshell.main线程。"
  source: "Titan2 真机 logcat + adb input + screencap"
  affects: [split-nine-to-one]

- time: 2026-11-25T08:06:35
  kind: note
  summary: "代码评审（静态，真机未验证）：(1) 长按分隔条崩溃根因与之前fling同类——DividerView属wmshell.main，但DividerTapHooks计时器与PopupMenu跑在main；改为从anchor.getHandler()/当前线程Looper取shell线程Handler，菜单动作随之在shell线程执行，理论上同时修复分隔线不跟随（onLayoutSizeChanged不再跨线程）。(2) RemoteConfig.ninetyTenSplitFromPrefs在空prefs上把sNinetyTenSplit写成false，会覆盖provider读到的true并在2s TTL内持续；改为prefs不含该key时直接返回缓存值。(3) 待清理：OffscreenTapHooks的Rect/MotionEvent未用import与600ms过时注释；snap常量3/4在三处重复；sCoordinatorByLayout/sShellLooperByLayout未随layout销毁清理；DividerTapHooks状态仍为全局非按layout隔离。编译与23单测通过，a2mcp隧道SSL EOF导致本轮无法部署真机。"
  source: "静态代码评审 + ./gradlew test assembleRelease + AOSP16源码"
  affects: [split-nine-to-one]

- time: 2026-11-25T12:47:04
  kind: decision
  summary: "按用户决定删除上下/左右分屏方向切换，只保留左右分屏+9:1+对调应用；同步修正compiled_truth里过时的线程/debounce描述"
  source: "当前源码 + 2026-11-25 真机日志"
  affects: [split-nine-to-one]

- time: 2026-11-25T12:47:55
  kind: decision
  summary: "按用户决定删除上下/左右分屏方向切换功能：DividerTapHooks菜单只留「对调应用」；删除SplitLayoutAosp.toggleDirection/refreshDividerOrientation/isLeftRight及方向相关反射；菜单改用SystemUI应用上下文WindowManager浮层（PopupMenu锚在WWM表面主屏不可见）。只保留左右分屏+9:1+对调。APK 4afd5f8f。"
  source: "用户指示 + 当前源码 + AOSP16 WWM分析"
  affects: [split-nine-to-one]

- time: 2026-11-27T13:08:17
  kind: decision
  summary: "用户问3:4是否动态计算：是。splitPositions()从DividerSnapAlgorithm实例读mDisplayWidth/mDisplayHeight/divider/insets，按MAIN_ASPECT_WH=0.75×垂直轴尺寸算主窗跨度，再受小窗≥8%、主窗≥可用一半约束；1440×1440得1080/330，非硬编码像素。"
  source: "SplitRatioHooks.java 源码"
  affects: [split-nine-to-one]
