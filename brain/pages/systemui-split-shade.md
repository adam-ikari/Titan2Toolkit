---
id: systemui-split-shade
title: "通知与控制面板左右分栏：复用 OEM split shade"
category: decision
status: active
tags: [systemui, xposed, split-shade]
created: "2026-11-20T16:08:51"
updated: "2026-11-20T16:08:51"
---

<!-- compiled_truth -->
## 结论

Titan 2 国际版固件（TEE 2026042212，Android 16）的 SystemUI 已内置 split shade（左右分栏）布局。模块不改 View 树，只在 SystemUI 进程 hook 一个判定方法，把原厂的大屏分栏能力应用到方屏；开关默认关闭，关闭时透传原方法返回值，完全退回原厂串行下拉。

## 固件确认的锚点

- APK：`/system_ext/priv-app/MtkSystemUI/MtkSystemUI.apk`，包名 `com.android.systemui`，versionName 16。
- 判定入口：`com.android.systemui.statusbar.policy.SplitShadeStateControllerImpl.shouldUseSplitNotificationShade(Resources)Z`。它读取 `config_use_split_notification_shade`（`0x7f050054`），方屏默认 false 时返回 false。
- 同一判定被三处调用：`NotificationPanelViewController.<init>` / `updateResources`、`QuickSettingsControllerImpl.<init>`、`NotificationsQSContainerController.updateResources`。
- 容器：`NotificationsQuickSettingsContainer`（id `notification_container_parent` `0x7f0a05d6`）继承 `ConstraintLayout`；50% 竖向导引线 `0x7f0a069d`。
- QS：`qs_frame` `0x7f0a06a0`，内部 `qs_panel` / `quick_settings_container` `0x7f0a06ab`。
- 通知：`notification_stack_scroll_layout` `0x7f0a05e2`，在 `status_bar_expanded.xml` 与 `notification_stack_scroll_layout.xml` 中确认。
- 实际分栏：`NotificationsQSContainerController.updateConstraints$1()` 用 `ConstraintSet.connect(qs_frame, ..., guideline, ...)` + `setMargin(panelMarginHorizontal)` 把 QS 约束到左半边；通知列表由同一套 split shade 约束落到另一半。

## 实现决定

- 新增独立开关 `qs_notification_split`，默认 false，走 `FeatureFlags` / `ConfigProvider` / `RemoteConfig` 既有链路。
- `SystemUIHooks` 只 hook `shouldUseSplitNotificationShade(Resources)`：开启时返回 true，否则返回原值；不直接改 LayoutParams、不 reparent View、不改资源。
- `scope.list` / `Targets.ALL` 新增 `com.android.systemui`；App 文案与 README 同步说明需重启 SystemUI 才生效。
- 锚点缺失时只记日志跳过，保持原厂行为；不在其它固件上猜测替代类。


## Timeline

- time: 2026-11-20T16:08:51
  kind: decision
  summary: "Created this page: 通知与控制面板左右分栏：复用 OEM split shade"
  source: TEE 2026042212 firmware MtkSystemUI.apk dexdump/aapt
  affects: [systemui-split-shade]

- time: 2026-11-20T16:08:51
  kind: decision
  summary: "确认 OEM split shade 锚点并选单方法 hook"
  source: MtkSystemUI.apk dexdump/aapt
  affects: [systemui-split-shade]
