# Titan2 Toolkit

适用于 **Unihertz Titan 2 国际版** 的 Xposed 模块，兼容 **Vector**（LSPosed 2.0）与 LSPosed 模块管理器。

当前功能：

| 功能 | 状态 |
| --- | --- |
| 桌面 6 列布局（工作区 / Dock / 应用抽屉） | 已实现，可在模块界面开关 |
| 字母键全局快捷启动（输入法弹出时除外） | 已实现，可在模块界面开关 |
| 桌面布局保护（模块失效不丢第 6 列图标） | 已实现，随桌面 6 列开关自动生效 |
| 通知与控制面板左右分栏（QS 左 / 通知右） | 已实现，可在模块界面开关，默认关闭 |
| 分屏 3:4 主窗（全景虚拟屏） | 已实现，可在模块界面开关，默认关闭 |
| 应用抽屉内建文件夹 | 已实现（配置驱动）：抽屉内长按应用弹菜单新建/加入文件夹，文件夹固定在抽屉顶部 |
| 实验性：更多应用可克隆 | 已实现，可在模块界面开关，默认关闭 |

## 环境要求

- Unihertz Titan 2 国际版（TEE / EEA 固件），Android 15 或 Android 16
- 已解锁 Bootloader 并 root（Magisk / KernelSU + Zygisk）
- 已安装 [Vector](https://github.com/JingMatrix/Vector) 或 LSPosed

模块使用现代 libxposed API（`minApiVersion=101`、`targetApiVersion=101`），Vector 与较新的 LSPosed 均可加载。

## 构建

```bash
./gradlew :app:assembleDebug
# 产物：app/build/outputs/apk/debug/app-debug.apk
```

Release 构建默认使用 debug 签名，方便直接安装测试：

```bash
./gradlew :app:assembleRelease
```

## 验证

无需 root 或 Xposed 的本地门禁：

```bash
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleRelease
./gradlew :app:assembleDebugAndroidTest
```

连接 Android 模拟器或普通测试设备后，运行 instrumentation：

```bash
./gradlew :app:connectedDebugAndroidTest
```

GitHub Actions 的 `.github/workflows/ci.yml` 会在 API 35 模拟器上自动执行这些测试。模拟器覆盖模块 APK 装配、设置界面、ContentProvider 配置读写、文件夹 Activity，以及真实 Android View 下的原生 Folder 定位回归；它**不验证** Titan 固件专有的 MtkSystemUI 分栏、9:1 分屏、类加载器差异和 OEM 桌面行为，这些仍需要 Titan 设备回归。debug APK 会额外打包 libxposed API 供 instrumentation 加载 `NativeFolderOpener`，release APK 不包含该类定义。

## 功能开关

模块界面为每个功能提供独立开关，配置保存在模块应用内，被 hook 的进程通过只读 ContentProvider 读取：

- **桌面 6 列布局**：默认开启；工作区、Dock（Hotseat）和应用抽屉一起变为 6 列，关闭后恢复系统默认，需要重启桌面生效。桌面布局保护跟着这个开关走，没有单独开关。
- **字母键快捷启动全局生效**：默认开启；关闭后恢复系统默认行为（只在桌面或按住 Magic Key 时触发）。切换后系统框架最多几秒内生效，无需重启。
- **通知与控制面板左右分栏**：默认关闭；开启后下拉时 Quick Settings 在左、通知列表在右并排显示，关闭后恢复原厂串行展开。开关状态由 SystemUI 在布局判定时实时读取，改完开关无需重启（面板下次重新布局即生效）。
- **分屏 3:4 主窗（全景虚拟屏）**：默认关闭；开启后分屏拖拽新增一个档位——主应用保持 3:4 宽高比：左右分屏时主窗宽 = 屏幕高 × 0.75，侧边留小窗，点小窗可推出为主窗。在 1:1 屏（1440×1440）上主窗 1080×1440、小窗约 330px，约 7.5:2.5。Titan 2 固件把 flexible split 档位编译期关掉，本开关把 snap 档位注入回 SystemUI 的分屏算法；关闭后恢复原厂分屏比例。开关状态在每次布局回调中实时读取，切换无需重启 SystemUI。
- **实验性：支持更多应用克隆**：默认关闭；开启后在“设置 → 应用 → 克隆应用”里放开原厂白名单，任何已安装的第三方应用都能创建克隆。克隆动作本身不校验白名单，模块只放宽列表。实验性功能，个别应用克隆后可能运行异常；关闭后恢复原厂列表。

布局保护只在 6 列开关开启时工作：自动备份桌面布局数据库，模块停用期间被原厂 5 列加载删掉的图标会在重新激活并恢复 6 列时补回；开关关闭时完全退回原厂行为，既不备份也不拦截删除。

## 安装与启用

1. 安装 APK。
2. 在 Vector / LSPosed 管理器中启用 **Titan2 Toolkit**。
3. 作用域勾选 **系统框架**（`android`）、**桌面**（`com.android.launcher3`）、**系统界面**（`com.android.systemui`）和 **设置**（`com.android.settings`），四者已写入 `scope.list`。
4. 重启手机，让 system_server、桌面、SystemUI 和设置进程重新加载模块。

## 实现方式

### 桌面 6 列

桌面的列数由 Launcher3 的 `InvariantDeviceProfile` 决定。模块在桌面进程里拦截网格初始化流程，把工作区、Dock 和应用抽屉的列数一起改为 6：

- 工作区 `numColumns`；
- Dock 的 `numShownHotseatIcons`、`numDatabaseHotseatIcons`；
- 应用抽屉的 `numAllAppsColumns`、`numDatabaseAllAppsColumns`。

`DeviceProfile` 在构造时从 `InvariantDeviceProfile` 拷贝这些值，所以 hook 时机按版本区分：

- Android 14/15：`applyPartnerDeviceProfileOverrides(Context, DisplayMetrics)` 返回后修改字段；
- Android 16：在 `newDPBuilder(...)` 调用前修改字段，确保随后构建的 `DeviceProfile` 使用新列数。

改的是内存中的实例字段，不改 APK，不改系统分区；卸载模块或关闭作用域后恢复原状。布局保护在恢复图标时会写入桌面自己的数据库。

### 桌面布局保护

原厂桌面只有 4×4、5×4、4×3 三种网格，没有 6 列配置。模块不在时，桌面按 5×4 加载，`LoaderCursor.checkItemPlacement` 会把落在第 6 列（或 Dock 第 6 格）的条目判定为越界，`markDeleted` 随后把它们从 `launcher_5_by_4.db` 里永久删除。模块重新激活时，数据库里已经没有这些行，6 列布局也就补不回来。

保护没有单独开关，只随桌面 6 列开关启用；开关关闭时完全退回原厂行为。分两层：

- **不删**：hook `LoaderCursor.markDeleted(String, String)`。当 6 列开关开启、删除原因是布局校验失败、且当前行的位置超出当前网格时，跳过原方法，行留在数据库里。它不会被加载到 5 列桌面上，但 6 列恢复后会正常出现。
- **备份与补回**：模块激活期间，监听 `ModelDbController` 的插入 / 更新 / 删除，空闲约 1.5 秒后把 `favorites` 表完整复制到桌面私有目录下的 `titan2_layout_backup.db`。模块停用期间不会写这个文件。重新激活时，在 `InvariantDeviceProfile` 初始化、桌面加载数据之前，对比备份与当前数据库：只补回“当前库里缺失、且按原厂网格属于越界”的行。原位置空闲就放回原位，被占用就放到新一页的空位；Dock 满格时同样落到新一页。文件夹父条目按原 `_id` 恢复，文件夹里的子项随之重新归组。

6 列开关开启但网格 hook 没有生效、桌面仍以原厂 5 列运行时，快照会把备份中仍缺失的越界行合并保留，避免一次快照把等待恢复的图标永久抹掉。所有数据库操作失败只记录日志，不影响桌面正常加载。

### 应用抽屉内建文件夹

在 All Apps（应用抽屉）里长按一个应用，菜单里选「新建文件夹（含此应用）」或「加入 <已有文件夹>」。文件夹固定显示在所有应用之前，进入文件夹的应用从抽屉主列表移除，不留重复图标；点击条目由 Launcher 启动模块内的文件夹视图。图标用 Launcher 主题的 `folderBackgroundColor` 圆角底板加应用预览，保持 AOSP 原生文件夹样式。不用拖放：这套固件从抽屉长按拖动会立即收起抽屉，落点只剩桌面，原厂会把应用加进桌面文件夹，和抽屉文件夹冲突；长按菜单绕开了这个冲突，桌面建快捷方式的行为保持不变。

文件夹数据存在模块私有 prefs 的 `all_apps_folders`（JSON），抽屉进程通过 `ConfigProvider` 的 `put_all_apps_folders` 方法写入，不修改 Launcher 数据库。抽屉列表重建时（`AlphabeticalAppsList.updateAdapterItems()`）把文件夹作为复用图标条目插到顶部。

### 通知与控制面板左右分栏

TEE 2026042212 的 SystemUI（`MtkSystemUI.apk`，包名 `com.android.systemui`，Android 16）已经内置 split shade（大屏分栏）布局：

- `NotificationsQuickSettingsContainer`（`notification_container_parent`，`0x7f0a05d6`）是 `ConstraintLayout`，里面有 50% 竖向导引线（`0x7f0a069d`）。
- `qs_frame`（`0x7f0a06a0`）承载 `qs_panel` / `quick_settings_container`；`notification_stack_scroll_layout`（`0x7f0a05e2`）是通知列表。
- 三个控制器 — `NotificationPanelViewController`、`QuickSettingsControllerImpl`、`NotificationsQSContainerController` — 都向同一个方法询问是否分栏：`SplitShadeStateControllerImpl.shouldUseSplitNotificationShade(Resources)`。该方法在默认资源值（`config_use_split_notification_shade`，`0x7f050054`）为 false 时返回 false；本机方屏不走大屏分支，所以原厂串行展开。

模块只 hook 这一个方法：开关开启时返回 `true`，让原厂自己的 `ConstraintSet` 把 QS 约束到左半边、通知列表到右半边；开关关闭时透传原方法结果，布局和行为完全退回原厂。不改 APK、布局 XML、资源 ID 或 View 树，也不直接改 `LayoutParams`。开关经 `FeatureFlags` / `ConfigProvider` / `RemoteConfig` 链路读取，默认关闭。

### 分屏 3:4 主窗（全景虚拟屏）

AOSP 16 的 `com.android.wm.shell.common.split.DividerSnapAlgorithm` 在 flexible split 模式下会生成两个 9:1 snap 档位：`SNAP_TO_2_10_90`（小窗在起始侧）与 `SNAP_TO_2_90_10`（小窗在结束侧），小窗按屏幕跨度的 10% 计算。它们由 aconfig flag `enableFlexibleTwoAppSplit` 控制。Titan 2 固件把这个 flag 编译期为 false，相关的 offscreen ratio 字段和方法（`mAllowOffscreenRatios`、`areOffscreenRatiosSupported()`）被 R8 完全裁剪，运行时无法通过改开关或资源打开。

模块在 SystemUI 进程 hook `DividerSnapAlgorithm` 的 8 参数构造函数：构造完成后，用 AOSP 相同的公式自行算出两个 9:1 像素位置，构造 `SnapTarget` 按序插入 `mTargets`，并重算 `mFirstSplitTarget` / `mLastSplitTarget` / `mMiddleTarget` 缓存。开关关闭时完全透传原厂行为；锚点缺失或反射失败只记日志。不改 APK、资源或系统分区。纯 JVM 测试覆盖像素位置计算和有序插入逻辑。

### 字母键全局快捷启动

OEM 的快捷键逻辑位于 system_server 的 `com.agui.server.functional.AguiKeyboardShortcut`，由 `PhoneWindowManager.interceptKeyTq` 对每个按键调用。原厂逻辑里，字母键只有两种情况下才算快捷方式候选：

- 当前焦点窗口属于桌面，或按住 Magic Key（`isHomePackage` 返回 true）；
- 输入法未弹出、未锁屏、`debug.sf.agui_input_status == 0`。

模块 hook `isHomePackage(KeyEvent)`：开关开启、屏幕点亮、输入法不可见时，对 A–Z（keycode 29–54）返回 true。之后的判断仍由 OEM 代码完成：

- 该字母在系统快捷键设置里**没有配置**：`ShortcutInterceptKey` 返回 0，按键照常传给前台应用；
- 已配置：按键被消费，由 OEM 按原有的短按 / 长按语义调度到 `com.agui.keyboard` 的 `ExecuteShortcutFunc`。

输入法判断是双重的：OEM 自己的 `debug.sf.agui_input_status` 与 `mDismissImeOnBackKeyPressed`，加上模块通过 `WindowManagerInternal.getInputMethodWindowVisibleHeight()` 的独立检查。检查失败时按“输入法可见”处理，宁可退回原厂行为也不抢输入。

带 Ctrl / Alt / Meta 的字母组合不会被当快捷方式（例如 Ctrl+C、Ctrl+V 仍交给前台应用）；普通字母、Shift+字母和 Sym+字母都按普通字母处理。原厂逻辑本来就不检查修饰键，Sym+字母在这块键盘上仍然产生字母，输入法弹出时的双重检查会阻止它误触发。

快捷键的字母与动作仍在系统自带的快捷键设置（`com.agui.shortcutsettings`）中配置，模块不提供自己的配置界面。

### 实验性：更多应用克隆

原厂“设置 → 应用 → 克隆应用”只列出白名单里的应用。该页在 `com.android.settings` 的 `ManageCloneFragment`：`onCreate()` 读取 `Resources.getStringArray(0x107001b)`（框架 `com.android.internal.R.array.cloneable_apps`）作为允许列表；真正执行克隆的 `CloneBackend.installCloneApp` 本身**不校验**白名单。本固件（TEE 2026042212）里该数组默认空，由 product 的 framework-res RRO 覆盖为 11 个常见社交应用。

模块在设置进程（`com.android.settings`）里 hook `Resources.getStringArray(int)`：开关开启且请求的正是该数组时，先取原厂（含 RRO）数组，再并入所有已安装的第三方应用（无 `FLAG_SYSTEM`、有 `FLAG_INSTALLED`），去重后返回。这样列表页会显示全部第三方应用，选择后仍走原厂的 clone profile 安装流程。开关关闭时完全透传，不改动任何资源。

## 已知限制

- 不触发 Launcher3 的网格迁移（grid migration）。工作区原有图标保留在原来的单元格，新增的第 5、6 列留空，由用户自行摆放；Dock 与应用抽屉由 Launcher 自动重排。
- 布局备份保存在桌面的 no-backup 私有目录；清除桌面数据、卸载桌面更新或换用户后备份不存在。首次开启保护后需要先正常使用一次（发生一次桌面数据库写入）才会生成快照。
- 最后一次桌面改动到快照写入之间有约 1.5 秒窗口；在这段时间内模块失效，极少数改动可能来不及备份。
- 补回时如果原位置被占用，图标会被移到新的一页；控件（widget）按原尺寸尽量恢复，超出网格的尺寸会被收缩。
- 工作区、Dock 和应用抽屉的图标会随列数增加而变小。
- 文件夹内部布局、最近任务等其它网格不受影响。
- 如果 Dock 图标间距低于系统下限，`DeviceProfile` 可能自行减少显示的 Dock 图标数。
- 字母键功能只对已配置的 A–Z 生效；锁屏时不会触发（保留原厂的安全限制）。
- 依赖 OEM 的 AGUI 类。第三方 ROM 或没有 `com.agui.keyboard` 的固件上 hook 会被跳过，不影响系统。
- 开关由 system_server 通过模块应用的 ContentProvider 读取；模块应用被强行停止或卸载时读不到值，功能会退回原厂行为。
- 克隆白名单只对第三方应用放开；系统应用、overlay 仍按原厂。克隆体由系统 clone profile（独立用户）承载，数据与主应用隔离。
- 克隆 hook 只装在 `com.android.settings`。若某版固件把克隆页放在其它设置应用，hook 会被跳过，列表保持原厂。
- 分栏依赖固件自带的 split shade 实现；锚点缺失时只记日志并跳过，下拉面板保持原厂。开关状态实时读取，无需重启；面板下次重新布局时生效。方屏宽度有限，左右各半后 QS 磁贴与通知卡片会比大屏 split shade 更窄。
- 9:1 分屏只注入 SystemUI 的 snap 档位；固件里与 offscreen ratio 配套的窗口管理侧逻辑（小窗越界布局、点击小窗推出）是否完整保留尚未在真机验证，个别表现可能与 AOSP 原生的全景虚拟屏有差异。锚点缺失或反射失败时只记日志并跳过，分屏比例保持原厂。切换开关需重启 SystemUI 或手机。
