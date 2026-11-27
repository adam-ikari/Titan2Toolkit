---
id: layout-guard-widgets
title: "LayoutGuard 对 widget 的保护边界"
category: decision
status: active
tags: [launcher, layout, guard, widget]
created: "2026-11-13T17:17:02"
updated: "2026-11-20T16:41:51"
---

<!-- compiled_truth -->
## 结论

**“LayoutGuard 只备份/补回图标行”不成立。** 快照与补回都作用于整个 `favorites` 表，没有按 `itemType` 过滤；widget 行（`itemType=4` APPWIDGET、`5` CUSTOM_APPWIDGET）与图标走同一路径。

证据：
- `LayoutGuard.java`：快照复制整个 `favorites` 表。
- 补回只按 `outsideNativeGrid(...)` 过滤（纯几何条件），不看 `itemType`。
- `readRow` 拷贝游标的**所有列**，含 `appWidgetId`/`appWidgetProvider`/`spanX`/`spanY`/`options`/`restored`。

## 真正的 widget 风险（不是“没进备份”）

1. **补回沿用旧 `appWidgetId`，不校验、不重绑。** 若该 id 已失效，普通 widget 会显示 “Problem loading widget”。AOSP `ModelWriter.deleteItemsFromDatabase` 会调用 `holder.deleteAppWidgetId(info.appWidgetId)`，DB 级补回无法恢复绑定。
2. **模块未激活期间。** stock 5 列加载时 `LoaderCursor.checkItemPlacement` 判越界 → `markDeleted("Item position overlap", RestoreError.OVERLAPPING_ITEM)`；`commitDeleted()` 直接删 DB 行。
3. **行还在但被改小/移位。** stock 的 grid 迁移会改 `spanX/spanY/cellX/cellY`；补回时 `liveIds.contains(id)` 直接跳过，不会用备份里的原尺寸/位置覆盖。
4. `markDeleted` hook 只拦 `errorType == "overlapping_item"`；其他删除原因不拦。

## 已实施的修复

`restoreMissingRows` 在插入前对 `itemType=4` 与 `5` 都调用 `repairRestoredWidget`，两类 widget 共用两项校验：

- `appWidgetProvider` 必须可解析：空或非法直接跳过。AOSP `WorkspaceItemProcessor.processItem()` 对 4/5 都分发到 `processWidget()`，后者对 provider 做 `ComponentName.unflattenFromString(...)!!`；空 provider 抛异常并被 `catch(Exception)` 跳过该 widget。
- `spanX/spanY <= 0` 夹到 1：`processWidget` 对 4/5 都执行同一尺寸校验，非正尺寸会 `markDeleted`。

改写语义仍按类型区分：

- `itemType=4`：丢弃快照里的 `appWidgetId`（写 `-1`），`restored` 写 `FLAG_ID_NOT_VALID|FLAG_PROVIDER_NOT_READY|FLAG_UI_NOT_READY`（1|2|4=7），让 `WidgetInflater` 重新 allocate+bind。
- `itemType=5`（custom widget）：保留 `CUSTOM_WIDGET_ID`（-100）与 `restored` 原值，不写 -1/7；`CustomWidgetManager` 按该 id/provider 重建。

AOSP 依据（`/tmp/l3`，Android main）：`WidgetInflater.inflateAppWidget` 在带 `FLAG_ID_NOT_VALID` 且未 `FLAG_ID_ALLOCATED` 时 allocate + bind；custom widget 走 `getLauncherAppWidgetInfo(id)` 分支，改写 id 会破坏语义。

测试：`LayoutGuardTest`（Robolectric + 真实 SQLite，`@Config(sdk=35)`）5 项通过，覆盖普通 widget 重绑标记、空 provider 跳过、custom widget 空 provider 跳过、custom widget id/restored/provider/尺寸不变、custom widget 非正 span 夹到 1。

## 次级缺口已修复（2026-11-20）

原先只对 `itemType=4` 夹取 `spanX/spanY <= 0`，custom widget 的非正尺寸会被 loader 删除；现已把夹取前置到 custom widget 提前返回之前，对所有 widget 行生效。provider 校验与尺寸夹取对所有 widget 行生效，`appWidgetId/restored` 改写仍只限 type=4。

## 早期方案（未采用，历史证据）

曾讨论通过 `AppWidgetManager` + `AppWidgetHost` 在补回时重新绑定 id；实际采用 DB-only 的“标记待重绑”方案，避免 Launcher3 未初始化时持有 host。

## 验证与待办

- 已做：`./gradlew :app:testDebugUnitTest --offline`、`./gradlew :app:assembleDebug --offline` 均通过；测试 XML 共 12 项，0 失败 / 0 错误（含其他 worker 的测试）。
- 未做：真机 DB/日志对比；设备离线，未验证 widget 重绑动画、custom widget 实际加载与“Problem loading widget”是否消失。

## 相关

- [[launcher-grid-hook]]
- [[cross-process-feature-switches]]


## Timeline

- time: 2026-11-13T17:17:02
  kind: decision
  summary: "Created this page: LayoutGuard 对 widget 的保护边界"
  source: "code + AOSP 2026-11-13"
  affects: [layout-guard-widgets]

- time: 2026-11-13T17:17:02
  kind: decision
  summary: "快照/补回其实包含 widget（无 itemType 过滤）；真正风险是 appWidgetId 失效未重绑，会显示 Problem loading widget"
  source: "LayoutGuard.java + AOSP Launcher3 2026-11-13"
  affects: [layout-guard-widgets]

- time: 2026-11-13T17:17:27
  kind: evidence
  summary: "用户反馈 widget 未被保护；代码核查显示 widget 已进快照/补回，风险在 appWidgetId 未重绑"
  source: "user + code 2026-11-13"
  affects: [layout-guard-widgets]

- time: 2026-11-13T17:47:41
  kind: decision
  summary: "widget 恢复改为标记待重绑（appWidgetId=-1 + restored=7），新增 DB-only Robolectric 测试"
  source: "LayoutGuard.java + AOSP Launcher3 WidgetInflater 2026-11-13"
  affects: [layout-guard-widgets]

- time: 2026-11-13T17:47:41
  kind: decision
  summary: "恢复 widget 行时丢弃旧 appWidgetId，写 restored=FLAG_ID_NOT_VALID|PROVIDER_NOT_READY|UI_NOT_READY，让 Launcher3 WidgetInflater 重新 allocate+bind；provider 不可解析则跳过"
  source: "AOSP WidgetInflater.kt + WorkspaceItemProcessor.kt 2026-11-13"
  affects: [layout-guard-widgets]

- time: 2026-11-13T17:47:41
  kind: evidence
  summary: "Robolectric DB-only 测试通过：快照→删行→补回后 appWidgetId=-1、restored=7、provider/尺寸保留；provider 空被拒绝补回"
  source: LayoutGuardTest 2026-11-13
  affects: [layout-guard-widgets]

- time: 2026-11-20T16:29:38
  kind: evidence
  summary: "核实 itemType=5 与 4 同样走 WorkspaceItemProcessor.processWidget；provider 空会在 unflattenFromString(...)!! 处抛异常并被 processItem 捕获、该 widget 行被跳过；LayoutGuard.repairRestoredWidget 旧代码对 type=5 直接返回 true，补回空 provider 行是真实缺口"
  source: "/tmp/l3 WorkspaceItemProcessor.kt:94-114,438-439 + LayoutGuard.java"
  affects: [layout-guard-widgets]

- time: 2026-11-20T16:29:38
  kind: decision
  summary: "provider 校验覆盖 itemType=4/5；custom widget 保留 appWidgetId=-100 与 restored 原值（不写 -1/7）；空/非法 provider 行跳过；新增 2 个 Robolectric DB 测试"
  source: "本次修复 LayoutGuard.java / LayoutGuardTest.java"
  affects: [layout-guard-widgets]

- time: 2026-11-20T16:30:18
  kind: decision
  summary: "更新到当前实现：4/5 都校验 provider，custom widget 保留 id/restored；记录未修复的 span 缺口"
  source: "LayoutGuard.java + LayoutGuardTest.java + AOSP WorkspaceItemProcessor.kt 2026-11-20"
  affects: [layout-guard-widgets]

- time: 2026-11-20T16:41:50
  kind: evidence
  summary: "RED 测试确认 custom widget spanX=spanY=0 补回后仍为 0；WorkspaceItemProcessor.processWidget 对 type=4/5 同样执行 span<=0 删除校验，属于同一根因"
  source: "LayoutGuardTest.reducedCustomWidgetClampsNonPositiveSpans + /tmp/l3 WorkspaceItemProcessor.kt:447-455"
  affects: [layout-guard-widgets]

- time: 2026-11-20T16:41:51
  kind: decision
  summary: "spanX/spanY<=0 夹到 1 前置到 custom widget 提前返回之前，对所有 widget 行生效；appWidgetId/restored 改写仍只限 type=4"
  source: "本次修复 LayoutGuard.java / LayoutGuardTest.java 2026-11-20"
  affects: [layout-guard-widgets]

- time: 2026-11-20T16:41:51
  kind: decision
  summary: "次级缺口已修复：span 夹取对所有 widget 行生效；更新测试计数"
  source: LayoutGuard.java / LayoutGuardTest.java 2026-11-20
  affects: [layout-guard-widgets]
