---
id: desktop-drawer-folder
title: "桌面抽屉文件夹：重命名文件夹为 @drawer 打开应用抽屉"
category: decision
status: archived
tags: [launcher3, xposed, drawer]
created: "2026-11-20T15:20:13"
updated: "2026-11-25T18:08:57"
---

<!-- compiled_truth -->
## 结论

“桌面抽屉文件夹”按最小可行解释实现为：用户在桌面创建普通 Launcher3 文件夹并改名为 `@drawer`（忽略大小写与首尾空格），点击该文件夹时不再展开文件夹内容，而是打开应用抽屉（All Apps）。不自动创建图标、不改数据库结构、不改 APK。

## 为什么选这个解释

- 候选「All Apps 内分组文件夹」需要持久化的分组映射并改动 AllApps 数据/排序，侵入大且没有可靠配置入口。
- 候选「文件夹内部多列」只改文件夹弹窗网格，和“抽屉”关系弱，且不能提供打开应用抽屉的入口。
- 现有 Launcher3 已支持创建/重命名文件夹；hook 点击后的展开入口即可复用这套机制，风险最低。

## 实现要点

- 独立开关 `drawer_folder`，默认关闭；关闭时完全透传原厂点击行为。
- 在桌面进程 hook `Folder.animateOpen()`：当开关开启且 `Folder.mInfo.title` 为标记时跳过原方法，优先反射调用 `Launcher.showAllAppsFromIntent(true)`（回退 `toggleAllAppsSearch()`）打开 All Apps。
- 开关经 FeatureFlags / ConfigProvider / RemoteConfig / MainActivity 全链路接入。

## 边界

- 需要用户手动创建文件夹并改名；模块不写桌面数据库。
- 标记文件夹原有子项仍保存在库中，但无法通过点击展开，需改回普通名称后才能打开。
- 目标方法随固件可能变化；找不到锚点时只记日志，UI 与桌面保持原厂行为。

## 相关

- [[launcher-grid-hook]]
- [[cross-process-feature-switches]]


## Timeline

- time: 2026-11-20T15:20:13
  kind: decision
  summary: "Created this page: 桌面抽屉文件夹：重命名文件夹为 @drawer 打开应用抽屉"
  source: "用户待办 + AOSP Launcher3 源码 /tmp/l3"
  affects: [desktop-drawer-folder]

- time: 2026-11-20T15:20:13
  kind: decision
  summary: "选定最小可行解释与 hook 方案"
  source: "用户待办 + /tmp/l3 源码分析"
  affects: [desktop-drawer-folder]

- time: 2026-11-20T15:33:46
  kind: decision
  summary: "修正开关键名与 All Apps 入口优先级"
  source: "实现代码 DrawerFolderHooks.java"
  affects: [desktop-drawer-folder]

- time: 2026-11-25T18:08:57
  kind: reversal
  summary: "需求理解错误：用户要的是应用抽屉(All Apps)内支持创建文件夹，不是桌面重命名@drawer文件夹打开抽屉。旧实现全部删除（开关/代码/测试/文档）"
  source: brain archive-page
  affects: [desktop-drawer-folder]
