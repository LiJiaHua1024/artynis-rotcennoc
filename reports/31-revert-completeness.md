# 任务 31 报告：撤回清单按拆题清单核对

## 结论与数字

- 拆题按修订后的 D7 重生成：**1,404 道题**（1,278 replace / 126 conflict），1,505 个被改原版外层方法，2,120 条题目原子改动；方法数分布 1:1351、2:27、3:18、4:2、5:2、6:2、7:1、9:1，超过 8 个方法的题只有 **1 道**（Q0130，9 个方法）。难度 易 786 / 中 486 / 难 132。独立核对脚本 0 错（662 补丁文件、1,938 hunk、2,737 编辑块、1,404 题、0 依赖环、134/134 生效冲突覆盖）。
- 判分闸门 forge-revert 新增 D33 撤回清单完整性检查：题目方法在拆题清单里的每处改动必须被题目 mutations 里某条撤回条目的 `splitChanges` 覆盖，或在题目的 `unobservableChanges` 里写明理由；缺一条、引用不属于本题方法的改动、缺理由或同一改动既撤回又标观察不到都判 INVALID。现有 28 道题全部通过；36 条撤回条目补了 `splitChanges`；5 道纯新增方法题（loot add-pool/freeze/get-pool/remove-pool、tagfile-remove）在拆题清单里是 D7 补充二的新增符号、没有方法改动，按 ADDED_METHOD 通过。
- 现有题目补齐后，判分对 28 题 **46/46** 条可撤回条目全部抓到（10 个种子均同）。共 8 处改动列为观察不到（6 道题），理由与证据见第 3 节，请审阅者批。
- P106_s38_living_extinguish_fluid 不再列为观察不到：新增测试流体 `rotcennoc_testmod:test_extinguish_fluid`（`canExtinguish(true)`），s38 新增第 7 例（猪乘船置于该流体并点燃，绕过 Entity 的通用自定义流体熄灭块，只走 LivingEntity baseTick 的 hunk 7）。breathe 组 tests 阶段通过：**2/2 caught，0 unobs**，P106 RESTART FAIL [VALUE] ok=true。
- 过关条件全部通过：
  1. 删条目判无效：run `52779086376`（删掉 t11-destroy-block 的 P03），判分 exit 2、Verdict INVALID、forge-revert INVALID、cause `MISSING_REVERT_ENTRY`，detail 指出缺少 `ServerPlayerGameMode.java.patch#4.1`。
  2. 现有题目 10 种子：run `52789362503`（commit `651ea16`，`judge.py run --question all --seed 1..10`），10/10 PASS，11 个闸门全 PASS，每颗种子 forge-revert 均 46/46 caught。
  3. P106：run `52782160994`（commit `71d7535`），breathe 组 `phase=tests` passed=True；P105 FAST_REDEFINE FAIL ok=true，P106 RESTART FAIL [VALUE] ok=true；Fabric 去注入探针通过。
  4. 自测与作弊样本不变：run `52797000921`，22/22 作弊样本 `ok=true`、`judgeResult=REJECT`（6 个 legacy 的 fixedInputCheckPasses=true）；run `52789220764` 单元测试 54/54 OK（含新增 5 条完整性检查测试）。

## 1. 拆题与 D7 修改

- `tools/java/QuestionSplitter.java`：合并从「共用新增字段/方法/父类」改为只按「写入并读取同一个 Forge 新增字段」的并查集；`merge_symbols` 只列题目内跨至少两个方法且同时有写方和读方的字段；summary 增加 `merge_rule: field_rw_only`。1-hop 字段诊断（1,274）保留在 summary 里但不再参与合并。
- `tools/verify_question_split.py`：独立核对改为验证修订后的 D7 分区（每道题恰为字段读写关系的一个连通分量，没有跨题分量），并核对每题 `merge_symbols` 与独立字节码扫描一致；仍只用标准库、不引用拆题脚本。
- 重新生成 `verifier/split/questions.json`（两次生成逐字节一致）。题数从 1,211 变为 1,404；最大几道：Q0130 9 方法（CreativeModeInventoryScreen）、Q0112 7（AdvancementTab/AdvancementsScreen）、Q0850 6（ItemEntity）、Q1151 6（Level）、Q0084 5（GuiGraphics）、Q0677 5（Entity）；超过 8 个方法的只有 Q0130，连接符号为 `CreativeModeInventoryScreen.currentPage` 与 `pages`。

## 2. 判分核对与现有题目补齐

- 新检查写在 `tools/judge_lib/gates/forge_revert.py` 的 `check_completeness`，不新增闸门名，判分自测/作弊样本的闸门列表不变。它按 `verifier/split/questions.json` 找题目方法的全部 changes；`verifier/mutations.json` 的撤回条目用 `splitChanges` 声明覆盖哪些 change；题目 JSON 用 `unobservableChanges: [{"change": ..., "reason": ...}]` 声明观察不到的改动（写法照 `uncovered`）。
- 36 条撤回条目补了 `splitChanges`；5 道新增方法题没有拆题清单方法改动。新增测试：删一条撤回条目 → INVALID/MISSING_REVERT_ENTRY；观察不到缺理由或与撤回重复 → INVALID；引用未知 change → INVALID；28 题全部覆盖 → PASS。
- 现有题目 10 种子每颗都通过全部 11 个闸门，fixed/random/coverage/fabric-parity/error-diff 结果不变。

## 3. 列为观察不到的 8 处改动（请审阅者确认）

1. `t11-furnace-tick` 的 `#5.1/#5.4/#5.5`（3 条）：调用点随 Forge 把 `m_155005_`/`m_266209_` 改为实例方法而改写，单独撤回成静态调用无法编译。
2. `t11-bucket-sound` 的 `#7.2`：D7 补充二新增符号块（initCapabilities/fluidSupplier/getFluid/canBlockContainFluid）；整块删除时 `fluidSupplier` 被构造器引用、`canBlockContainFluid` 被本类其他方法引用，编译失败；getFluid 已在 s15 被观察。
3. `t11-loot-ctor` 的 `#6.1`：D7 补充二新增符号块（freeze/isFrozen/checkFrozen/lootTableId/getPool/removePool/addPool 等）；整块撤回后 LootTable 第 118 行调用 `getLootTableId()` 编译失败；这些方法的行为由 t11-loot-add-pool/freeze/get-pool/remove-pool 分别覆盖。
4. `t11-loot-random-items` 的 `structural:changed_field:...LootTable.f_79109_`：字段类型 LootPool[] → List<LootPool> 的字节码描述符牵连，无独立方法体改动。
5. `t11-loot-serializer` 的 `#7.1`：字段类型改变后的纯类型牵连（length → isEmpty），单独撤回无法编译。
6. `t11-loot-validate` 的 `#5.1`：同上（.length/[i] → .size()/get(i)），单独撤回无法编译。

P121_s43_blocks_static_cache 维持任务 23 已批的观察不到，未改。P106 已移出观察不到并改为可判错（见下节）。

## 4. 边界与工作流

- 改动范围：`tools/`、`verifier/`、`testmods/`、`.github/workflows/31-revert-completeness.yml`、`reports/`、`docs/STATUS.md`；`kernel/`、`patches/` 未动，因此未跑任务 07 条件 5。
- `12-judge-selftest.yml` 的 push 分支在 `task/31` 限定为 `main`，避免它在本任务推送时自动排入超过 4 个游戏作业；同等检查由 `31-revert-completeness.yml` 的 `cheats`（legacy/runtime 各 max-parallel 2，合计 ≤4）与 `question-10`（max-parallel 3）执行，主分支上的手动/推送触发保持不变。
- 未测：无（本任务四项过关条件均已在 Actions 上通过）。

## 5. 重跑

```bash
gh workflow run 31-revert-completeness.yml --ref task/31 -f mode=split
gh workflow run 31-revert-completeness.yml --ref task/31 -f mode=unit
gh workflow run 31-revert-completeness.yml --ref task/31 -f mode=missing-mutation
gh workflow run 31-revert-completeness.yml --ref task/31 -f mode=breathe
gh workflow run 31-revert-completeness.yml --ref task/31 -f mode=question-10
gh workflow run 31-revert-completeness.yml --ref task/31 -f mode=cheats
```
