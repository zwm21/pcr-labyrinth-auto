# 任务进展

## 2026-12-10：遗物三选一可选星级优先级

- 目标：仅遗物三选一按 `2★ > 3★ > 1★` 前置排序；同星继续官方规则，商店与官方规则引擎不变。
- 只读结论：三选一入口为 `MazeLoop.handleRelicChoice -> RelicPick.pickCard -> sortChoices`；商店为 `ShopPlan.sortShopBucket -> RelicPick.sortSameStar`，两者分别构造 `RelicPick`。
- 实施：新增 `RelicStarRank`；`RelicPick.sortChoices` 增加可选前置星级；仅 `MazeLoop` 的三选一实例启用；特殊/未知遗物继续垫底。
- 测试：新增 `RelicChoiceStarRankTest`，覆盖星级映射、严格优先级、同星官方序、默认行为、跨星覆盖、特殊遗物与商店隔离。
- 验证：相关 37 个测试通过；独立复核在临时副本运行完整单元测试，177 tests / 0 failures / 2 个既有 skipped，`:app:assembleDebug` 通过；lint 与 HEAD 基线一致，未新增问题。
- 当前状态：独立复核 PASS，待最终 diff 检查和提交。

## 2026-12-11：商店可选策略（预留 + 终局穷举 + 第四区会话）

- 目标：将旧 `ShopPolicyNew` 商店决策规则以 Kotlin 按源码架构重写为可选策略（默认仍保持 `ShopPlan + ShopDp`），复用 `MazeLoop` 购买执行、确认链、金币/货架对账、从后往前买与刷新执行。
- 实施：
  - 新增 `ShopPolicyV2`（预留 + 终局穷举 + 第四区 12000/13000 余额配额与 `lastSoldChars` 同店会话；全局禁买定向印记；非第四区仅买遗物与随机印记；同星遗物接入 `RelicPick.sortSameStar` / `RelicRules`，具名角色接入 `CharaPick`；所有可信度检查先于会话修改）。
  - 扩展 `CharaPick`（`useModel` 参数、`resolveShopUnitId`、`shopCharScore`）；`RerollSettings` 与 `HomeScreen` 新增 `ShopStrategy`（默认 `EXACT_DP`，可选 `RESERVE_EXHAUSTIVE`，下局生效）。
  - `MazeLoop` 接入每局独立的 `ShopPolicyV2` 实例，处理清单指纹与 `(rewardId, price)` 多重集扣减、第四区单件后 `REPLAN`、`charaCtx` 构建以及 `HALT`（方案 A：节流日志、不买不刷不关店，不置 `stopRequested`）。
- 测试与对拍：
  - 新增 `ShopPolicyV2Test`（迁移 52 个场景、精确 7212 项断言，全部基于源码原生表与槽位级已售标记）。
  - 新增归一化对拍基准 `tests/fixtures/shop_policy_v2_differential.json` 与 `ShopPolicyV2DifferentialTest`（6 项测试，覆盖 7 组多步对拍序列与源码原生规则/会话边界）。
- 验证：`:app:testDebugUnitTest :app:assembleDebug` 通过（总计 235 tests：233 passed / 0 failed / 2 pre-existing skipped，`TeamPortProbeTest` 2 项既有跳过；`ShopPolicyV2Test` 52/52、`ShopPolicyV2DifferentialTest` 6/6、`ShopDpTest` 2/2、`RelicShopPortTest` 1/1、`RelicChoiceStarRankTest` 8/8、`RelicOrderDefaultTest` 28/28 均通过）。未改动 `ShopPlan.kt`、`ShopDp.kt`、`RelicPick.kt`、`RelicTables.kt`、`RelicRules.kt`、`agent_base.js`。
- 当前状态：完成代码、对拍测试、完整单测与 debug 构建，准备提交本地 commit。

## 2026-12-11：诊断 GitHub Action 48709487076 失败

- 证据：运行 `c0c0fe2` 的第 2 次尝试仍在 `Set up Android SDK` 失败；日志显示预装 `sdkmanager` 为 `20.0`，`android-actions/setup-android@v3` 因版本不匹配下载 `16.0` 后执行 `sdkmanager tools`，最终报 `Warning: Failed to find package 'tools'` 并以退出码 1 结束。
- 根因：上游 Google 已停止提供旧 `tools` 包；`setup-android` 上游 issue #537 / PR #538 确认同一问题，并已在 v4 将默认安装包改为 `platform-tools`。
- 修复：将 `.github/workflows/build-release.yml:37` 的 `android-actions/setup-android@v3` 升级为 `@v4`，避免安装已停止提供的 `tools` 包。按用户要求未运行本地构建；待提交并推送。
