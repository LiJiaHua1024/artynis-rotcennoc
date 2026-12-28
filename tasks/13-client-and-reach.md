# 任务 13：手写客户端的 23 个和距离判定的 7 个冲突方法

客户端的 23 个方法和 Fabric API 冲突，每个玩家都会碰到。距离判定的 7 个方法被 Pehkui、reach-entity-attributes 和 Create 反复撞到：任务 10 考试半的 110 条名单外冲突里占 47 条（`reports/10-11-review.md`）。

先读 `AGENTS.md`，`docs/DECISIONS.md` 的 D8（含 2026-12-28 补充）、D11、D31，`reports/11-data-conflicts.md` 末尾五条经验。

## 边界

代码写在 `patches/`、`testmods/`、`tools/`。`kernel/` 只读。`verifier/` 只加场景和撤回条目。

## 两批方法

- `patches/conflicts.json` 里生效、涉及 `fabric-api`、位于 `client/` 或 `com/mojang/blaze3d/` 下的 23 个。
- `GameRenderer#pick`、`ServerGamePacketListenerImpl#handleUseItemOn`、`ServerGamePacketListenerImpl#handleInteract`、`ServerPlayerGameMode#handleBlockBreakAction`、`MultiPlayerGameMode#getPickRange`、`Container#stillValidBlockEntity`、`Item#getPlayerPOVHitResult`。加进冲突名单并写依据。保留原版结构插入 Forge 改动：第三方模组瞄准原版常量和调用的注入要照常生效。

## 做法

和任务 11 一样，每组分两次提交：先提交测试（真 Forge 通过、Forge 每处改动撤掉后失败；Fabric 一侧用测试模组，纯 Fabric 是答案，去掉注入后失败），再提交实现，这次不改测试和期望值。认为测试错了，单独提交并写证据。只能从画面看出的改动，写明用截图还是做不到。

手写补丁不用 `@Redirect` 和 `@Overwrite`。现有 `*ConflictMixin.java` 里的 `@Redirect` 一并换掉。

`patches/conflicts.json` 每一项加一个是否已手写的字段，用脚本和 `patches/` 里的实际 mixin 核对，对不上就让检查失败。

## 过关条件

1. 30 个方法逐个列出：测试提交号、实现提交号、撤回几处判错几处、Fabric 一侧是否一致、开工后测试改没改。没做成的写原因。
2. 用任务 10 的审计工具跑 `pehkui` 和内嵌 reach-entity-attributes 的模组，这 7 个方法上的注入和纯 Fabric 一致。
3. 两边无法同时保住的按 D31 保 Fabric，逐个列出丢了什么。
4. `full.yml`、任务 07 条件 1 到 4、任务 09、任务 10 `repros`、任务 11 的检查结果不变。

## 交付和停下来的情况

`reports/13-client-and-reach.md`，70 到 130 行。最后更新 `docs/STATUS.md` 里自己那一行。同时运行的游戏任务不超过 8 个。

需要改 D8、D11，或某个方法只能靠认出模组名才能两边兼顾时，写出选项和推荐，先做其余的。
