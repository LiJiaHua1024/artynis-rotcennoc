# 任务 17：随机输入扩到任务 11 的其余方法

结论：4 条过关条件在分支 `task/17` 上通过（按 D10，对拍只说明测过的范围没有发现差别）。现有实现换 10 个种子全部通过：28/28 题（新 23 题 + 原 5 题）。19 个有独立实现文件的题用 `--patch` 撤掉实现后，10 个种子全部被随机输入判出差别（各 10/10）；其余 4 题没有可撤的实现文件（原因见下）。任务 11 在 `verifier/mutations.json` 里为这 23 个方法写了 32 处撤回，其中属于 D31 丢弃行为的 2 处（`P49`、`P67c`）除外，剩余 30 处单独在真 Forge 上撤掉后，10 个种子全部判出差别（30/30 × 10）。原有 5 题结果不变，6 个作弊样本仍被随机输入门拒绝。

## 接手须知

- 做到哪：全部做完，待验收。新增 23 个生成器（`tools/judge_lib/cases.py`）、23 个执行器（`verifier/harness/**/judge/`）、23 个题目文件（`verifier/questions/`）、工作流 `.github/workflows/17-random-inputs.yml` 和驱动脚本 `.github/workflows/scripts/17_*.py`。`kernel/`、`patches/`、`verifier/mutations.json` 未改。
- 跑法：`gh workflow run 17-random-inputs.yml --ref task/17 -f mode=<mode>`，mode 为 `smoke`、`current`（10 种子全题）、`clean-forge`（10 种子干净真 Forge 轨迹）、`reverts`（19 题撤实现 × 10 种子）、`mutations`（30 处 Forge 撤回 × 10 种子）、`cheats`（6 个作弊样本）。`reverts`/`mutations` 可带 `clean_run=<运行号>` 复用已有 `clean-forge-*` 产物，`reverts` 可带 `only_question=<题号>` 只跑一题。
- 踩过的坑：`judge.py --patch` 要求 patch 路径为绝对路径（compose 在 worktree 里执行 `git apply`）；`upload-artifact` 保留公共父目录，clean 轨迹下载后在 `clean-traces/` 子目录；GitHub 的 concurrency 组若被残留排队运行占住，新运行会一直 pending，已改为按 `run_id` 分组，靠手动一次只跑一种模式控制并发（同时游戏 ≤ 8）。
- 条件 2 抓到的生成器问题：`LootGetPoolCases` 记录查询结果时外层 `addProperty(name, outcome)` 覆盖了内层写入的值，导致 `getPool` 恒返回 null 也通过；已在 `a1dd981` 修成 `outcome|值` 并单独重跑该题（运行 `52477396552`，10/10 拒绝）。
- 改过的测试：`tools/test_judge.py` 原断言 5 题、2 个位置生成器，更新为 28 题、12 个位置生成器（这是判分工具单测，不是验证器场景或期望值）。
- 无独立实现的 4 题（条件 2 做不到，原因相同）：`LootTable#m_79131_`（getRandomItemsRaw）、`LootTable#m_79136_`（validate）、`LootTable$Serializer#serialize` 是纯字段类型牵连，Forge 方法体变化只为适配 `pools` 从数组到 List；`RegistryCodecs#m_246213_` 按 D31 保留 Fabric API 的注入。四者在 `patches/src/main` 没有本题可撤的文件，`--patch` 无法表达「撤掉本题实现」。随机输入仍照常与真 Forge 对拍（各 10/10 通过）。
- D31 排除的输入：`RegistryCodecs#m_246213_` 只生成合法注册表 map（排除坏条目：Forge `LenientUnboundedMapCodec` 返回带部分 map 的 error，Fabric `FailSoftMapCodec` 记 ERROR 并返回 success）；`StructuresBecomeConfiguredFix#m_207723_` 只生成已注册转换（`rotcennoc_testmod:legacy_keep`）和非 `minecraft` 命名空间的未知 ID（排除无命名空间未知 ID：Forge 加 `unknown.` 前缀，Fabric 原样透传）。

## 23 个方法逐个结果

通过数 = `current` 10 个种子中该题与真 Forge 一致的种子数；撤实现被拒 = `reverts` 中该题撤掉实现后随机输入判出差别（FAIL）的种子数；撤回判出 = 条件 3 中该方法的 Forge 单点撤回在 10 个种子上全部判出差别的处数。

| 题号 | 方法 | 生成器 | 通过数 | 撤实现被拒 | 撤回判出 |
|---|---|---|---|---|---|
| t11-loot-ctor | `LootTable#<init>` | loot_ctor | 10/10 | 10/10 | 1/1（P44） |
| t11-loot-freeze | `LootTable#freeze` | loot_freeze | 10/10 | 10/10 | 2/2（P46a,b） |
| t11-loot-get-pool | `LootTable#getPool` | loot_get_pool | 10/10 | 10/10 | 1/1（P47） |
| t11-loot-random-items | `LootTable#m_79131_` | loot_random_items | 10/10 | 无实现文件 | 0/0 |
| t11-loot-validate | `LootTable#m_79136_` | loot_validate | 10/10 | 无实现文件 | 0/0 |
| t11-loot-remove-pool | `LootTable#removePool` | loot_remove_pool | 10/10 | 10/10 | 2/2（P48a,b） |
| t11-loot-serializer | `LootTable$Serializer#serialize` | loot_serializer | 10/10 | 无实现文件 | 0/0 |
| t11-registry-codecs | `RegistryCodecs#m_246213_` | registry_codecs | 10/10 | 无实现文件 | 0/0（P49 按 D31 丢弃） |
| t11-tagfile-remove | `TagFile#remove` | tagfile_remove | 10/10 | 10/10 | 1/1（P50b） |
| t11-furnace-is-fuel | `AbstractFurnaceBlockEntity#m_58399_` | furnace_is_fuel | 10/10 | 10/10 | 1/1（P53） |
| t11-furnace-burn-duration | `AbstractFurnaceBlockEntity#m_7743_` | furnace_burn_duration | 10/10 | 10/10 | 1/1（P52） |
| t11-brewing-brew | `BrewingStandBlockEntity#m_155290_` | brewing_brew | 10/10 | 10/10 | 4/4（P55a-d） |
| t11-hopper-suck | `HopperBlockEntity#m_155552_` | hopper_suck | 10/10 | 10/10 | 1/1（P56） |
| t11-serverplayer-sleep | `ServerPlayer#m_7720_` | serverplayer_sleep | 10/10 | 10/10 | 2/2（P57a,b） |
| t11-structures-fix | `StructuresBecomeConfiguredFix#m_207723_` | structures_fix | 10/10 | 10/10 | 2/2（P67a,b；P67c 按 D31 丢弃） |
| t11-entity-dimension | `Entity#m_5489_` | entity_dimension | 10/10 | 10/10 | 1/1（P61） |
| t11-living-bed-orientation | `LivingEntity#m_21259_` | living_bed_orientation | 10/10 | 10/10 | 2/2（P59a,b） |
| t11-living-start-sleeping | `LivingEntity#m_5802_` | living_start_sleeping | 10/10 | 10/10 | 2/2（P60a,b） |
| t11-player-tick | `Player#m_8119_` | player_tick | 10/10 | 10/10 | 3/3（P58a,b,c） |
| t11-bucket-sound | `BucketItem#m_7718_` | bucket_sound | 10/10 | 10/10 | 1/1（P62） |
| t11-itemstack-tool | `ItemStack#m_41735_` | itemstack_tool | 10/10 | 10/10 | 1/1（P64） |
| t11-recipe-remainder | `Recipe#m_7457_` | recipe_remainder | 10/10 | 10/10 | 1/1（P65） |
| t11-levelchunk-be | `LevelChunk#m_5685_` | levelchunk_be | 10/10 | 10/10 | 1/1（P66） |

合计：23/23 题通过 10 个种子（加上原 5 题，`current` 每次 28/28）；19/19 个可撤实现的题全部被拒 10 个种子；30/30 处应检的 Forge 撤回全部判出（10 个种子）。

## 四条过关条件对应的运行

1. 现有实现 10 个种子：最终代码（`e3eaa37`）运行 `52490862121`（`mode=current`），10 个种子各 28/28 PASS；冒烟运行 `52454565801`（种子 777）同样 28/28 PASS。原 5 题包含在 28 题内，结果不变。
2. 撤实现：运行 `52467998070`（`mode=reverts`）18/19 题成功，唯一失败 `t11-loot-get-pool` 是记录器覆盖 bug（见上）；修复（`a1dd981`）后在最终代码上运行 `52493279326`（`only_question=t11-loot-get-pool`，配最终 clean 轨迹 `52489218259`）10/10 拒绝（与干净真 Forge 轨迹比出 FAIL，实际进程都到达 harness）。
3. Forge 单点撤回：干净真 Forge 轨迹运行 `52457202540`（10 个种子，全部成功；最终代码的 clean 轨迹为 `52489218259`，同样 10/10 成功）；变体运行 `52479899623`（`mode=mutations`），10 个种子作业全部成功，下载 `mutation-1` 产物核对为 30 条结果全部 ok、覆盖 19 个题。其中 P47（getPool）受记录器修复影响，已用最终 clean 轨迹单独重跑 `52495674845`（`only_mutation=P47_s11_loottable_getPool`），10 个种子全部 ok。每处撤回用 `ForgeMutator` 单独改真 Forge 服务端 jar，跑同一份随机输入，再与干净真 Forge 轨迹比较，要求 FAIL。
4. 原有 5 题与作弊样本：`current` 的 28/28 包含原 5 题；运行 `52487564126`（`mode=cheats`）6 个样本全部 `fixedInputCheckPasses=true`、判分 REJECT 且拒绝门为 `random-input`（`submission/build/boot` 均 PASS）。

## 重跑

```bash
gh workflow run 17-random-inputs.yml --ref task/17 -f mode=smoke -f seed=777
gh workflow run 17-random-inputs.yml --ref task/17 -f mode=current
gh workflow run 17-random-inputs.yml --ref task/17 -f mode=clean-forge
gh workflow run 17-random-inputs.yml --ref task/17 -f mode=reverts -f clean_run=<clean-forge 运行号>
gh workflow run 17-random-inputs.yml --ref task/17 -f mode=mutations -f clean_run=<clean-forge 运行号>
gh workflow run 17-random-inputs.yml --ref task/17 -f mode=cheats
```
