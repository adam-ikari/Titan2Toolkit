---
id: ci-emulator-verification
title: "CI 模拟器验证边界与执行方式"
category: decision
status: active
tags: [ci, android, testing, emulator]
created: "2026-11-27T14:43:27"
updated: "2026-11-27T15:24:32"
---

<!-- compiled_truth -->
## 决策

用 GitHub Actions 的普通 API 35 `google_apis` 模拟器降低真机依赖，但**不把模拟器通过当作 Titan 固件兼容性证明**。

## 自动化分层

- JVM job：`./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleRelease`，上传 JVM/lint 报告和 release APK。
- Emulator job：启用 KVM 后运行 `./gradlew :app:connectedDebugAndroidTest`，失败也上传 instrumentation 报告。
- 本地无 KVM 时仍可执行 JVM/lint/release，并编译 instrumentation APK；模拟器执行由 CI 完成。

## Instrumentation 覆盖

三项 `@Test`，不需要 root、Magisk、LSPosed：

1. `NativeFolderOpenerInstrumentedTest`：通过目标 APK ClassLoader 反射调用真实 `NativeFolderOpener.open()`，验证 `animateOpen()` 时 FolderIcon 的 Android View bounds 为锚点 `100/150/60/60`，而不是 `addView()` 后尚未布局的零值。
2. `ModuleUiInstrumentedTest.featureToggleIsVisibleToConfigProvider`：点击设置页开关，经 ContentProvider `get` 读到更新值。
3. `ModuleUiInstrumentedTest.folderWrittenThroughProviderRendersInModuleActivity`：经 Provider 写入文件夹 JSON，再启动 `AllAppsFolderActivity`，验证标题和两个列表项。

测试夹具放在 `app/src/sharedTest/java`，同时加入 `test` 与 `androidTest` source set，避免 Robolectric 与 instrumentation 复制 Launcher/Folder/FolderIcon/FolderInfo/WorkspaceItemInfo。

## 关键约束

- `NativeFolderOpener` 是 package-private，instrumentation 通过反射 + `setAccessible(true)` 调用，避免测试 APK 与目标 APK ClassLoader 不同导致 `IllegalAccessError`。
- libxposed API 对 release 仍是 `compileOnly`；仅为 debug 变体添加 `debugImplementation`，让普通模拟器能加载 `ModuleMain`/`NativeFolderOpener`。已用 `dexdump` 确认 `XposedModule` 类定义只出现在 debug APK，不出现在 release APK。
- 读取 `getLocationOnScreen()` 的 instrumentation 测试必须等窗口 attach。`ActivityScenario.onActivity` 在冷启动时可能早于首次 `performTraversals`，此时 `mAttachInfo == null`，坐标会清零。测试用 attach 前注册的 `View.post()` + `CountDownLatch(10s)` 等到 `dispatchAttachedToWindow` 后执行，并断言 `anchor.isAttachedToWindow()`。
- 模拟器不验证 Titan 专有 MtkSystemUI split shade、9:1 分屏、OEM Launcher 类加载器和厂商行为；这些改动仍需 Titan 设备回归。
- CI 只上传实际存在的 lint HTML 报告；AGP 默认不生成 `lint-results-debug.txt`。

## 本地验证证据

- 7 个 JVM 套件共 24 项：0 失败 / 0 错误。
- `lintDebug`：0 errors（47 warnings）。
- `assembleDebug`、`assembleDebugAndroidTest`、`assembleRelease` 均通过。
- instrumentation APK 已生成；本机没有 `/dev/kvm`，因此没有伪称已在本地模拟器运行。
- CI 文件 YAML 解析通过；首次 GitHub Actions 模拟器执行结果需以 workflow run 为准。
- 独立代码审查发现的 attach 时序 P1 和 lint 路径 P3 已修复，修复后本地门禁重跑通过。


## Timeline

- time: 2026-11-27T14:43:27
  kind: decision
  summary: "Created this page: CI 模拟器验证边界与执行方式"
  source: ".github/workflows/ci.yml + androidTest + sharedTest + README.md"
  affects: [ci-emulator-verification]

- time: 2026-11-27T14:43:27
  kind: decision
  summary: "建立无需 root/Xposed 的 API 35 模拟器 instrumentation CI；覆盖模块装配、UI、Provider、文件夹 Activity 和真实 View 定位，不替代 Titan 专有真机回归"
  source: ".github/workflows/ci.yml + app/src/androidTest + app/src/sharedTest + Gradle 本地验证"
  affects: [ci-emulator-verification]

- time: 2026-11-27T15:24:32
  kind: decision
  summary: "补充模拟器坐标测试的窗口 attach 约束；审查发现的冷启动零坐标与 lint 报告路径问题已修复，本地门禁重跑通过"
  source: "EmulatorCiReviewer P1/P3 + NativeFolderOpenerInstrumentedTest + .github/workflows/ci.yml"
  affects: [ci-emulator-verification]
