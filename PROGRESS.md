# 任务进展

## 2026-12-10：遗物三选一可选星级优先级

- 目标：仅遗物三选一按 `2★ > 3★ > 1★` 前置排序；同星继续官方规则，商店与官方规则引擎不变。
- 只读结论：三选一入口为 `MazeLoop.handleRelicChoice -> RelicPick.pickCard -> sortChoices`；商店为 `ShopPlan.sortShopBucket -> RelicPick.sortSameStar`，两者分别构造 `RelicPick`。
- 实施：新增 `RelicStarRank`；`RelicPick.sortChoices` 增加可选前置星级；仅 `MazeLoop` 的三选一实例启用；特殊/未知遗物继续垫底。
- 测试：新增 `RelicChoiceStarRankTest`，覆盖星级映射、严格优先级、同星官方序、默认行为、跨星覆盖、特殊遗物与商店隔离。
- 验证：相关 37 个测试通过；独立复核在临时副本运行完整单元测试，177 tests / 0 failures / 2 个既有 skipped，`:app:assembleDebug` 通过；lint 与 HEAD 基线一致，未新增问题。
- 当前状态：独立复核 PASS，待最终 diff 检查和提交。
