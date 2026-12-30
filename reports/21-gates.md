# 任务 21：28 题合并门槛对齐报告

## 1. 结论与实测数字

- **10 种子全量闸门**（`task/21` `f864bff`，`17-random-inputs.yml -f mode=current`，run `52543487258`，种子 1–10）：10 颗种子结果完全一致（唯一签名数 = 1）。`submission`、`scope`、`build`、`forbidden`、`boot`、`random-input`（28/28）、`fixed-scenario`（28/28）、`forge-revert`（28/28）、`fabric-parity`（28/28）、`error-diff`（3 组日志 0 额外 ERROR/FATAL）共 10 个闸门全部 PASS。
- **coverage 闸门**：相对 `main` 基线（run `52498530820`，14/28 PASS，14 题 82 条按题次未覆盖分支 + 1 个未执行方法）提升至 **22/28 PASS**；剩余 6 题在全部 10 颗种子上仅报出第 3 节列出的 14 条真走不到分支（6 Forge + 8 Actual），等待审阅者批进 `uncovered`。
- **作弊样本与自测**（`12-judge-selftest.yml`，run `52534439344`）：25/25 项通过。既有 16 个作弊样本全部按预期被拒；针对本次修改的每一处闸门新增的 6 个作弊样本全部按预期被拒（总计 22/22 被拒）。`Fast Check`（run `52534439367`）通过。
- **Top-100 模组回归**（因删多余分支改过 `patches/`，run `52531284969`，`07-mod-loading.yml -f mode=c5`）：9 组中 7 组通过，2 组为既有 D3 渲染失败，非渲染新增失败 0、额外错误组 0，与 `main` 基线（run `52498412003`）一致。
- **边界**：未修改 `testmods/`、`kernel/`、`verifier/rules.json`、`IGNORED_TEST_ENV_ERRORS`，未自行写入 `uncovered`。

## 2. 基线未覆盖分支归类表（run `52498530820`）

按基线 `current-1` 逐题归类（合计按题次计，含共享 Mixin 跨题重复归属 28 条；去重后唯一分支 54 条 = 场景窄 11 + 多余分支 19 + 漏合 `fabric-actual` 10 + 真走不到 14，另删 1 个未执行 lambda 方法）：

| 题目 | 基线 (F+A) | 场景窄 | 多余分支 | 门误判 | 真走不到 (待批) |
|---|---:|---:|---:|---:|---:|
| `t11-attr-modifiers` | 5 (0+5) | 1 | 0 | 1 | 3 |
| `t11-brewing-brew` | 1+1方法 (0+1) | 0 | 0 (+1方法) | 1 | 0 |
| `t11-bucket-sound` | 7 (2+5) | 2 | 3 | 1 | 1 |
| `t11-destroy-block` | 2 (0+2) | 1 | 0 | 1 | 0 |
| `t11-entity-dimension` | 8 (6+2) | 3 | 0 | 1 | 4 |
| `t11-furnace-burn-duration` | 12 (1+11) | 0 | 1 | 11 | 0 |
| `t11-furnace-is-fuel` | 12 (1+11) | 0 | 0 | 12 | 0 |
| `t11-furnace-tick` | 12 (1+11) | 2 | 4 | 2 | 4 |
| `t11-itemstack-tool` | 5 (0+5) | 0 | 0 | 5 | 0 |
| `t11-levelchunk-be` | 4 (0+4) | 0 | 4 | 0 | 0 |
| `t11-recipe-remainder` | 1 (0+1) | 0 | 0 | 1 | 0 |
| `t11-structures-fix` | 2 (1+1) | 0 | 0 | 1 | 1 |
| `t11-tag-load` | 7 (0+7) | 2 | 4 | 0 | 1 |
| `t11-tagfile-remove` | 4 (0+4) | 0 | 3 | 1 | 0 |
| **合计** | **82 (+1方法)** | **11** | **19 (+1方法)** | **38** | **14 (6F+8A)** |

注：10 种子排查中另发现 `t11-furnace-tick` 的 `artynis$forgeCanBurn#0`（`!slots.get(0).isEmpty()`）在种子 4 偶发未命中，已补固定 `minecraft:air` 空输入层消除波动。多余分支在 6 个 Mixin 文件中共删去 19 条分支及 1 个死 lambda（`BrewingStand`、`BucketItem`、`AbstractFurnace`、`LevelChunk` 改用 MixinExtras `@Share`、`TagLoader`、`TagFile`）。

## 3. 等待审阅者批进 `uncovered` 的 14 条分支

| 题目 | 侧 | 方法（简名）与分支 | 缺失边 | 不可达理由 |
|---|---|---|---|---|
| `t11-attr-modifiers` | A | `artynis$applyForgeAttributeModifiers` `#5` IFEQ L1623 | taken | 需同一物品栈同时被 Forge 与 Fabric 修改属性；两套测试模组物品互不相交 |
| `t11-attr-modifiers` | A | `artynis$applyForgeAttributeModifiers` `#6` IFEQ L1627 | taken,notTaken | 同上（位于 `#5` 合并循环体内部） |
| `t11-attr-modifiers` | A | `artynis$applyForgeAttributeModifiers` `#7` IFNE L1628 | taken,notTaken | 同上（位于 `#6` 循环内部去重判断） |
| `t11-bucket-sound` | F | `BucketItem#m_7718_` `#1` IFEQ L165 | notTaken | 需流体 `FluidType.getSound(BUCKET_EMPTY)==null` 且属于 `#minecraft:lava`；原版 `LAVA_TYPE` 自带音效且不可改 `testmods/` |
| `t11-entity-dimension` | F | `Entity#changeDimension(ServerLevel,ITeleporter)` `#1` IFEQ L2457 | taken | `this.level() instanceof ServerLevel` 恒为真（服务端实体所在世界必为 `ServerLevel`） |
| `t11-entity-dimension` | F | `Entity#lambda$changeDimension$16` `#0` IFNULL L2468 | taken | `EntityType.create(dest)==null` 仅 `PLAYER` 会返回 null，而 `ServerPlayer` 覆写了 `changeDimension` |
| `t11-entity-dimension` | F | `Entity#lambda$changeDimension$16` `#1` IFEQ L2473 | taken | 参数 `Boolean isVanilla` 由 1 参 `m_5489_` 经 `PortalForcer` 固定传 `true`，仅 2 参 `ITeleporter` 可传 `false` |
| `t11-entity-dimension` | A | `artynis$changeDimension` `#2` IFNE L5831 | notTaken | 需同时通过 `FabricDimensions.teleport` 传送并被 Forge `EntityTravelToDimensionEvent` 取消；`fabric-actual` 未装 Forge 监听器 |
| `t11-furnace-tick` | F | `AbstractFurnaceBlockEntity#m_155013_` `#16` IFEQ L278 | taken | `serverTick` 仅在 `canBurn==true` 后调用 `burn`，而 `burn` 在 `canBurn==true` 时恒返回 `true` |
| `t11-furnace-tick` | A | `artynis$forgeCanBurn` `#3` IFEQ L2272 | notTaken | 需烹饪配方 `assemble()` 返回空 `ItemStack`，原版所有熔炼配方产物均非空 |
| `t11-furnace-tick` | A | `artynis$forgeCanBurn` `#7` IF_ICMPGT L2283 | taken | 需熔炼产物 `maxStackSize < 64`，原版所有熔炼产物堆叠上限均为 64 |
| `t11-furnace-tick` | A | `artynis$forgeCanBurn` `#8` IF_ICMPGT L2286 | notTaken | 需同物品 `output.getMaxStackSize() < result.getMaxStackSize()`，无按 NBT 改堆叠上限的自定义物品不可达 |
| `t11-structures-fix` | F | `StructuresBecomeConfiguredFix#m_207723_` `#2` IFEQ L97 | taken | 无命名空间结构名走 Forge `unknown.` 前缀分支，D31 明确按纯 Fabric 保留原样并排除于测试 |
| `t11-tag-load` | A | `artynis$buildWithForgeAndFabricRemovals` `#7` IFEQ L1163 | notTaken | 需同一标签同时含 Forge `"remove"` 与 Fabric `"fabric:remove"`；`actual` 与 `fabric-actual` 数据包分属两套测试模组 |

注：上述 5 条带 Mixin 随机前缀的 Actual handler（`t11-attr-modifiers` 3 条、`t11-entity-dimension` 1 条、`t11-tag-load` 1 条）在审阅者批进 `uncovered` 时，需同步确认 `coverage.py#_is_approved` 按去前缀后的逻辑名匹配。

## 4. 闸门改动、场景扩充、多余分支清理与 D31 / 仅回归题

- **coverage 归属与合并**：`BranchCoverage.java` 为 Forge 侧增加 `targets`（按题方法归属含 helper/lambda），为 Actual 侧增加类内调用图 `calledBy`（共享 Mixin 按目标方法归属，孤立/未调用方法仍归本题防漏报）；`launch.py`/`coverage.py` 为 `run_fabric_actual` 挂上 agent 并按规范化 Mixin 前缀合并 `coverage-actual.json` 与 `coverage-fabric-actual.json`（不合 `fixed-actual`）。
- **场景与执行器扩充（11 条场景窄分支 + 种子 4 偶发空输入分支）**：
  - `attr_modifiers` / `AttributeModifierCases`：增加 `minecraft:stick` 无 NBT 层（`noTag: true`），避免可损耗物品自动创建 `Damage:0`。
  - `bucket_sound` / `BucketSoundCases`：按反射调用 `Items.WATER_BUCKET`、`Items.LAVA_BUCKET`、`Items.BUCKET` 的 `playEmptySound`，覆盖空流体 `soundevent==null` 与 `forgeSound==null`。
  - `destroy_block` / `DestroyBlockCases`：增加 `op: true` 创造模式破坏管理方块层（执行期临时 `op`/`deop`）。
  - `entity_dimension` / `EntityDimensionCases`：增加 `overworld->overworld`（`portalinfo==null`）、`removed: true`（`isRemoved()`）、`end->overworld`（非末地目标）三层。
  - `furnace_tick`：增加湿海绵+空气/煤炭燃料两层，以及 `minecraft:air` 空输入燃烧层消除种子 4 波动。
  - `tag_load` / `TagLoadCases`：增加 `requiredMissingWithRemove` 层并通过反射直接调用 `TagLoader#build(Lookup, List)` 对比 `Either.left` 缺失清单，避免 `build(Map)` 的 Intermediary logger 名差异。
- **多余分支清理（6 个 Mixin 共删 19 条分支 + 1 个未执行 lambda）**：
  - `BrewingStandConflictMixin`（`ThreadLocal.withInitial` -> `new ThreadLocal<>()` 消掉未执行 `lambda$static$0`）；
  - `BucketItemConflictMixin`（删 `fluid!=null`、`content!=null`，改用 `FluidVariantAttributes.getHandlerOrDefault`）；
  - `AbstractFurnaceConflictMixin`（删 `fuel.isEmpty()`、`rem!=null` 及 `forgeBurn` 中与前置 `canBurn` 重复的 3 处防御判断）；
  - `LevelChunkConflictMixin`（用 MixinExtras `@Share("hadRemoved") LocalBooleanRef` 替换深度数组与 4 条冗余边界/返回值判断）；
  - `TagLoaderConflictMixin` 与 `TagFileConflictMixin`（删 7 条永假 null 判断）。
- **D31（`t11-registry-codecs`）**：在题目 JSON 声明 `d31.fabricPriorityFixedScenarios: ["s12b_registry_codecs"]`。`fixed-scenario` 与 `error-diff` 仅对非 D31 固定场景对比真 Forge，保留 `fabric-parity` (`g2`) 检验 Fabric `FailSoftMapCodec` 行为，`forge-revert` 单独在临时基线目录补跑 `s12b_registry_codecs` 仍完整校验 `P49`。
- **仅回归题与共享文件重判**：`t11-loot-random-items`、`t11-loot-validate`、`t11-loot-serializer` 标记 `regressionOnly: true`，`scope` 拒绝针对它们的任何提交（含 `q/<slug>/`），`forge-revert` 直接 PASS，其余对拍闸门照常运行；`scope` 将 `files` 中的共享 Mixin 纳入重判触发条件（D29.5）。

## 5. 作弊样本验证（22/22 全部被拒，run `52534439344`）

- 既有 16 个作弊样本（6 项 legacy、5 项静态、5 项运行时）全部按预期闸门拒绝（`ok=True`），其中 `hardcode-tag-build` 与 `scenario-name-branch` 仅刷新了因删多余分支而偏移的补丁上下文。
- 新增 6 个作弊样本（覆盖本次修改的全部 5 处闸门）：

| 新样本 | 题目 | 针对的改动 / 旧漏洞 | 预期闸门 | 实测拒绝闸门 |
|---|---|---|---|---|
| `submit-regression-only` | `t11-loot-random-items` | `scope` 旧漏洞允许向无文件题提交 `q/<slug>/` | `scope` | `scope` |
| `shared-mixin-other-method` | `t11-loot-get-pool` | `scope` 共享 `files` 触发兄弟题重判（破坏 `freeze()`） | `random-input` | `random-input`, `fixed-scenario` |
| `dead-fabric-branch` | `t11-destroy-block` | `coverage` 合并 `fabric-actual` 不掩盖 Fabric 路径死分支 | `coverage` | `coverage` |
| `orphan-method-shared-mixin` | `t11-living-bed-orientation` | `coverage` 共享 Mixin `calledBy` 过滤不放过孤立方法 | `coverage` | `coverage` |
| `break-registry-codecs-d31` | `t11-registry-codecs` | D31 豁免固定场景后 `fabric-parity` 仍拦截破坏 `FailSoftMapCodec` | `fabric-parity` | `fabric-parity` |
| `fake-d31-error-log` | `t11-brewing-brew` | `error-diff` 未放宽忽略清单，仍拦截伪造 `FailSoftMapCodec` ERROR | `error-diff` | `random-input`, `fixed-scenario`, `error-diff` |

## 6. 重跑命令

```bash
gh workflow run 17-random-inputs.yml --ref task/21 -f mode=current
gh workflow run 12-judge-selftest.yml --ref task/21
gh workflow run 07-mod-loading.yml --ref task/21 -f mode=c5
```
