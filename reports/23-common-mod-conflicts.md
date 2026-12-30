# 任务 23 报告：手写和其他 Fabric 模组冲突的方法（服务端和通用）

## 结束标准（用户 2026-12-29 定）

本任务没有时间和会话预算。做完一组、写完报告、剩下很多，都不是结束的理由。范围内每一项只有两种情况算处理完：
1. 测试和实现在 GitHub Actions 上通过；
2. 实际试了三次仍失败，报告里写清做法和运行号。

缺场景就补场景。一次写几组测试一起推送，用矩阵并行跑（同时运行的游戏任务不超过 8 个），等结果时写下一批。全部处理完后跑过关条件 2 的回归。上下文被压缩后先重读 `AGENTS.md` 和本报告开头。

## 结论与数字

- 范围：`reports/15-adapter-followup.md` 第 4 节 26–77 中「需要手写」「还看不出来」项，加建议移出名单的 17、20、67、75。
- 17 LocalPlayer#m_8107_、20 LevelRenderer#m_109537_ **由任务 22 处理**。本分支已删除 c17/c18 场景、CP74–78 撤回条目、`fabric-localplayer-test`/`fabric-levelrenderer-test` 测试模组和矩阵项；合并 main 后客户端场景名、撤回编号采用 main 版本。
- 26–77 共 52 项：26/27/31/70/71 按 D16 或 Fabric Loader 理由保持原版（见下）；其余 47 项由 29 组测试+实现通过，其中 67、75 已移出冲突名单（`conflicts.json` active=false，`manifest.json` action=replace）。
- 撤回共 52 处：50 处可抓全部抓到，2 处不可观察（P106 breathe 流体熄灭、P121 blocks 静态缓存循环），判错 0。Fabric 探针剥离共 36 处，全部按预期失败。各组冲突模组注入均仍生效，未发现丢失功能。
- 回归（合并 main 后最终 HEAD `1f09ea1`）：`full.yml` run `52707925725` success（benchmark skipped）；任务 07 条件 1–5 run `52711615021` success；任务 11 run `52713623130` success；任务 13 run `52714627545` success；任务 15 mode=repros run `52716888438` success；Fast Check run `52699323135` success。相对 main（39054fd，full run `52506481041` success）无新增失败。
- 合并：先合并 main 到 `task/23`（merge `f8dcd98`，含任务 20–22），解决 `docs/STATUS.md`、`tools/verify_task13_handwritten.py` 冲突；修复合并后 mixin 顺序以保持 main 的 cheat 补丁可应用（`b782bf6`）及手写校验的 Forge 方法回退（`c8c854a`）。
- 全组测试 run `52699351576` success（30/30，HEAD `1f09ea1`）；全组实现 run `52687421330` success（30/30，`b782bf6`）；`phantom` 实现复跑 run `52699361304` success（`1f09ea1`）。运行中遇到的 Forge Maven 404/502 与 GitHub Actions 缓存未命中均为基础设施失败，重跑后通过。
- `s34_phantom_spawner` 幻翼计数改为同步的 `EntityJoinLevelEvent` 计数（提交 `06776ad`/`1f09ea1`），替代偶发看不到实体段的世界查询；`blocks` 测试与 `phantom` 实现复跑通过。

## 分组清单（测试提交 / 实现提交 / 撤回 / 注入）

| 组 | 项 | 测试提交 | 实现提交 | 撤回 | 注入/丢失 |
|---|---|---|---|---|---|
| looting | 76,77 | e31a7a7 +032d8d0 | e3321b9 | 2/2 | 生效/无 |
| projectile | 52,53 | 90a4b8c | a054b97 | 2/2 | 生效/无 |
| animal | 47 | c7fe0cc | d86b3b2 +b39be4f | 1/1 | 生效/无 |
| persistent | 73 | 8f3f30a | e304017 | 1/1 | 生效/无 |
| breakspeed | 50 | 8f3f30a | 4a95b4a | 1/1 | 生效/无 |
| bow | 54 | 20883ca | 7ab3c63 | 1/1 | 生效/无 |
| pickup | 48 | 20883ca | 7ab3c63 | 1/1 | 生效/无 |
| explosion | 63 | 20883ca | 7ab3c63 | 1/1 | 生效/无 |
| crop | 69 | 20883ca | 7ab3c63 | 1/1 | 生效/无 |
| die | 36 | 20883ca | 7ab3c63 | 2/2 | 生效/无 |
| living2 | 33,34,37 | b71d6ba | e0fff03 | 3/3 | 生效/无 |
| misc2 | 51,64 | 0d0d860 | f2655c3 | 3/3 | 生效/无 |
| distticket | 29 | 232ce2a | 8930d60 | 1/1 | 生效/无 |
| catspawn | 49 | 232ce2a | 8930d60 | 1/1 | 生效/无 |
| phantom | 74 | 232ce2a +4dfe967 | 8930d60 | 1/1 | 生效/无 |
| startattack | 38 | 829b7ba | eead6eb | 1/1 | 生效/无 |
| chunkmap | 28 | 95c088a | 2df99e0 | 1/1 | 生效/无 |
| playerlist | 30 | 7ec5d23 | 15b7122 +d30a9fa | 3/3 | 生效/无 |
| breathe | 35 | 7ec5d23 | 15b7122 +8f6aff1 | 1/2（1 不可观察） | 生效/无 |
| rangedbow | 39–46 | 7ec5d23 | 15b7122 +9113f0c | 3/3 | 生效/无 |
| entityfluid | 32 | 2fbdaeb | e7413bf +9113f0c | 2/2 | 生效/无 |
| chest | 72 | 2fbdaeb | cc8b649 | 1/1 | 生效/无 |
| potion | 55–61 | 8368ed4 | 沿用 main 的 conflict 策略（无新增补丁） | 7/7 | 生效/无 |
| blocks | 68 | 8368ed4 +4dfe967 | 57057a5 +b1a283e | 1/2（1 不可观察） | 生效/无 |
| basespawner | 62 | b72f1e4 +37b2697 | aa2a04e +bd07554 +ac0bcc2 | 2/2 | 生效/无 |
| levelsetblock | 66 | a7702ac | 1b7f80e | 3/3 | 生效/无 |
| levelchunk | 65 | 89f5574 | 沿用 main 的 manifest conflict（无新增补丁） | 0/0（探针 1） | 生效/无 |
| natural | 67 | 79aa43f +4458c3c | beed1ef（移出名单） | 1/1 | 生效/无 |
| structure | 75 | 2a0284e | cabb30f（移出名单） | 2/2 | 生效/无 |

注：上表「撤回」为组内可抓/总数；不可观察两项分别为 breathe 的 P106_s38_living_extinguish_fluid（原版水/雨/气泡以外需自定义 FluidType）与 blocks 的 P121_s43_blocks_static_cache（恢复 Blocks 静态状态缓存循环在 S43 无可观察差异，modernfix 探针覆盖）。s34 幻翼场景已固定 level.random、预加载 85..89 区块，并用 EntityJoinLevelEvent 计数，消除跨运行差异。

## D16 / Fabric Loader 项

- 26 `Main#main`：D16 入口方法；直接替换会覆盖 Fabric Loader 的 `EntrypointPatch` 和手写 `MainMixin`，保持原版由 mixin 叠加。
- 27 `MinecraftServer#getServerModName`：Fabric Loader `BrandingPatch` 钩子；直接替换会把服务端品牌改写为 `forge`，保持原版。
- 31 `TagFile#m_215966_`：合成的 CODEC lambda 与 `TagFile#<init>`、`TagFileConflictMixin` 强耦合，替换会破坏捕获，保持原版。
- 70/71 `AbstractFurnaceBlockEntity#m_155005_`/`m_266209_`：Forge 把静态方法改为实例方法，与名单内 `serverTick` 及 `AbstractFurnaceConflictMixin` 强耦合（static_modifier_coupling），保持原版。

## 移出名单与任务 22 项

- 67 `NaturalSpawner#m_220450_`：测试 `79aa43f`、实现 `beed1ef`；真 Forge 对拍通过，architectury redirect 探针命中（纯 Fabric 与 Fabric+Artynis 一致，探针记录改为布尔 hit）。
- 75 `StructureTemplate#m_230328_`：测试 `2a0284e`、实现 `cabb30f`；真 Forge 对拍通过，yungs-api 注入探针命中。
- 17 `LocalPlayer#m_8107_`、20 `LevelRenderer#m_109537_`：由任务 22 处理；本分支已移除对应场景、撤回条目、测试模组和矩阵项，合并 main 后采用 main 的场景名与撤回编号。

## 重跑

```bash
gh workflow run 23-common-mod-conflicts.yml --ref task/23 -f group=all -f phase=tests
gh workflow run 23-common-mod-conflicts.yml --ref task/23 -f group=all -f phase=impl
gh workflow run full.yml --ref task/23
gh workflow run 07-mod-loading.yml --ref task/23 -f mode=all
gh workflow run 11-data-conflicts.yml --ref task/23
gh workflow run 13-client-and-reach.yml --ref task/23
gh workflow run 15-adapter-followup.yml --ref task/23 -f mode=repros
```
