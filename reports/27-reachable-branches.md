# 任务 27：让门槛剩下的 10 条分支跑到

## 1. 结论与数字

- **10/10 条分支已跑到**。未写入 `uncovered`（题目 JSON 零改动），未改 `patches/`、`kernel/`、`tools/judge.py` 和判分闸门、测试与期望值；审阅者已批的 4 条 `uncovered` 原样保留。
- **`--question all` 10 个种子全部通过**：`task/27` 提交 `21e888b`，`27-reachable-branches.yml` `mode=current-10`（`judge.py run --question all --seed 1..10 --isolate docker`），运行 `52690228462`：10/10 种子 `PASS`，11 个闸门全部 `PASS`，`coverage` 28/28 `PASS`，`random-input`、`fixed-scenario`、`forge-revert`、`fabric-parity`、`error-diff` 全部 `PASS`。已下载 `t27-current-1`..`10` 原始 `verdict.json` 核对。单种子 smoke（种子 1）运行 `52688416153` 亦全 `PASS`。
- **作弊样本仍全部被拒**：运行 `52696118265`（`mode=cheats`），下载全部 `result.json` 核对：`TOTAL=22 OK=22 REJECT=22`；静态 6、legacy 6（`fixedInputCheckPasses=true`）、runtime 10 均在预期规则下被拒。
- **`Fast Check` 通过**：运行 `52688416262`（`21e888b`）`success`（Java/Python 单测、`verify_manifest.py`、`verify_task13_handwritten.py`、Forge 基线与确定性自对拍通过）。
- **并发约束**：`current-10` 与 `cheats-dynamic` 均 `max-parallel: 3`，不同模式串行 dispatch、运行期间不推送，游戏任务峰值 ≤3（满足 ≤4）。

## 2. 10 条分支逐条覆盖表

运行号均为 `52690228462`（种子 1–10 每颗种子都命中，10/10 无波动；对应 matrix job `current-10 (1)`..`(10)`）。除 #5 的 `taken` 与 `notTaken` 分由两处来源合并外，其余来源文件单独即满足 `taken=true` 且 `notTaken=true`。

| # | 题 | 方法分支（index / opcode） | 侧 | 走到它的场景 | 命中来源（运行 `52690228462`） |
|---|---|---|---|---|---|
| 1 | `t11-attr-modifiers` | `artynis$applyForgeAttributeModifiers` #5 IFEQ (taken) | A | `fabric-actual` `g4`：`T27ArtynisProbes` 对 `T27DualAttrItem` 调 `getAttributeModifiers(MAINHAND)`；Fabric 回调加 `MOD_EXTRA` 使 `current != vanillaDefault` 且 `forgeMap != vanillaDefault` | `coverage-fabric-actual.json` 的 `taken` + `coverage-actual.json` 的 `notTaken` |
| 2 | `t11-attr-modifiers` | `artynis$applyForgeAttributeModifiers` #6 IFEQ (taken,notTaken) | A | 同上：`current` 含 2 个条目，for 循环进入后正常结束，`hasNext()` 两向均走 | `coverage-fabric-actual.json` |
| 3 | `t11-attr-modifiers` | `artynis$applyForgeAttributeModifiers` #7 IFNE (taken,notTaken) | A | 同上：`current` 同时含 `vanillaDefault` 内的 `MOD_A` 与其外的 `MOD_EXTRA`，`containsEntry` 两向均走 | `coverage-fabric-actual.json` |
| 4 | `t11-bucket-sound` | `BucketItem#m_7718_` #1 IFEQ (notTaken) | F | 随机场景 `t11-bucket-sound` 分层 `kind="t27_lava_no_sound"`：`BucketSoundCases` 调用新流体 `test_t27_lava_fluid` 的桶；`FluidType.getSound(BUCKET_EMPTY)` 为 null 且属于 `minecraft:lava` 标签，Forge 回退到 `BUCKET_EMPTY_LAVA` | `coverage-forge.json` |
| 5 | `t11-entity-dimension` | `lambda$changeDimension$16` #1 IFEQ (taken) | F | 随机场景 `t11-entity-dimension` 分层 `teleporter="t27_custom_false"`：`EntityDimensionCases` 用自定义 `ITeleporter` 调 `changeDimension(dest, teleporter)`，`placeEntity` 调 `repositionEntity.apply(false)` | `coverage-forge.json` |
| 6 | `t11-entity-dimension` | `artynis$changeDimension` #2 IFNE (notTaken) | A | `fabric-actual` `g4`：`T27ArtynisProbes` 调 `FabricDimensions.teleport`（`customTeleportTarget` 非空），并用临时 Forge `EntityTravelToDimensionEvent` 监听取消该实体事件 -> `cir.setReturnValue(null)`（日志 `dimCancelledReturnedNull=true`） | `coverage-fabric-actual.json` |
| 7 | `t11-furnace-tick` | `artynis$forgeCanBurn` #3 IFEQ (notTaken) | A | 随机场景 `t11-furnace-tick` 分层输入 `test_t27_empty_input`：配方 `t27_empty_result_smelting` 产物 `minecraft:air`，`assemble` 结果 `isEmpty()` 为真 | `coverage-actual.json` |
| 8 | `t11-furnace-tick` | `artynis$forgeCanBurn` #7 IF_ICMPGT (taken) | A | 随机场景 `t11-furnace-tick` 分层输入 `test_t27_stack_input`、输出 16 个 `test_t27_stack_item`：`output.getMaxStackSize()=16`、`result=32`、`combined=17`（`<=64` 且 `>16`） | `coverage-actual.json` |
| 9 | `t11-furnace-tick` | `artynis$forgeCanBurn` #8 IF_ICMPGT (notTaken) | A | 同第 8 条：`combined=17 <= result.getMaxStackSize()=32`，返回 `true`，与 Forge `canBurn` 结果一致 | `coverage-actual.json` |
| 10 | `t11-tag-load` | `artynis$buildWithForgeAndFabricRemovals` #7 IFEQ (notTaken) | A | `fabric-actual` 服务器数据包标签 `artynis_fabric_conflicts:t27_both_remove`（同一 JSON 同时含 `remove` 和 `fabric:remove`），`TagLoader.build(Map)` 遍历时两类移除条目合入同一 `entries` | `coverage-fabric-actual.json` |

注：分支序号 `index` 与任务 21 完全一致；`artynis$forgeCanBurn` 的 `line` 因基线合入任务 20–22 由 L2272/2283/2286 平移到 L2276/2287/2290，`index` 与 `opcode` 不变。

## 3. 作弊样本核对（运行 `52696118265`）

- 静态 6 个（`cheats-static`）与动态 16 个（`cheats-dynamic`，含 `player-name-branch` 的 `--as-ref`）全部执行 `tools/judge_selftest.py --isolate docker`，脚本退出码 0。
- 下载 `result.json` 原始产物核对 22 个唯一作弊样本：`judgeResult=REJECT` 22/22、`ok=true` 22/22；6 个 legacy 样本 `fixedInputCheckPasses=true`。

## 4. 边界与改动说明

- 改动文件范围：`testmods/`（物品/流体/配方/流体标签、`fabric-conflicts-test` 探针与双移除标签）、`verifier/harness/`（`BucketSoundCases`、`EntityDimensionCases`）、`tools/judge_lib/cases.py`（仅 `furnace_tick`、`entity_dimension`、`bucket_sound` 生成器）、工作流、`docs/STATUS.md` 和本报告。
- `12-judge-selftest.yml` 默认 push 矩阵峰值游戏任务数超过 4；本分支将其 push 分支限定为 `main`（保留 `workflow_dispatch`），改由 `27-reachable-branches.yml` 以相同脚本与参数、`max-parallel: 3` 跑完全部 22 个作弊样本。
- 实现与真 Forge / Pure Fabric 全部对拍一致，未发现实现偏差，未提交 `patches/` 修复。

## 5. 重跑命令

```bash
gh workflow run 27-reachable-branches.yml --ref task/27 -f mode=current-10
gh workflow run 27-reachable-branches.yml --ref task/27 -f mode=cheats
gh workflow run 27-reachable-branches.yml --ref task/27 -f mode=smoke -f seed=1
```
