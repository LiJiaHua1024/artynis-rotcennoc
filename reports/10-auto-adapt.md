# 任务 10 报告：名单外 Fabric 模组冲突测量与通用自动适配

## 1. 结论与核心指标

规则与代码冻结提交：`50e34fa6bbd3ff9a044b1625376b18969310fcbb`（`kernel/` 规则自 `96c824c` 冻结，开启考试半后未修改规则、样本、口径或剔除标准）。样本清单为 `tools/task10_mods_lock.json`（Modrinth Fabric 1.20.1 下载量第 101–400 名，去除 Top-100 与重复项后锁定 300 个模组及 76 个依赖，按 `sha256(project_id)[0]` 分为开发半 `0..7` 143 个、考试半 `8..f` 157 个）。

| 指标（非渲染样本） | 开发半关适配 | 开发半开适配 | 考试半关适配 | 考试半开适配（判定口径） | D24 判定线 |
|---|---:|---:|---:|---:|---|
| 样本总数 / 剔除 / 被测 | 134 / 3 / 131 | 134 / 3 / 131 | 145 / 4 / 141 | 145 / 4 / 141 | 全覆盖 |
| 通过 / 失败模组数 | 102 / 29 | 121 / 10 | 109 / 32 | 128 / 13 | — |
| 因注入冲突新增崩溃（率） | 16/131 (12.21%) | 0/131 (0.00%) | 18/141 (12.77%) | **0/141 (0.00%)** | `<= 1%`（通过） |
| 名单外冲突注入总数（去重） | 214 (163) | 21 (17) | 110 (90) | 25 (23) | — |
| 规则直接解决数（不含回退） | 0 | 138/214 (64.49%) | 0 | **33/110 (30.00%)** | `>= 60%` 过，`< 40%` 重议 D8（**触发重议 D8**） |
| 退回原版兜底解决数 | 0 | 55/214 (25.70%) | 0 | 52/110 (47.27%) | 不计入规则解决率 |
| 残余未解决数 | 214 | 21/214 (9.81%) | 110 | 25/110 (22.73%) | — |
| 名单内冲突注入数 | 0 | 0 | 2 | 2 | — |

- **考试半运行时执行统计**（run `52261580170`，`exam-runtime-exec`，Xvfb+Mesa 200 tick 世界运行，覆盖含规则解决项的 17 个非渲染模组；其中 16 个成功进世界跑满 200 tick，`sophisticated-core-unofficial-fabric-port` 以退出码 255 未进世界）：规则直接解决的 33 条注入中，**运行时执行到 11 条（33.33%），未执行到 22 条**（按 `(mixin, handler, target)` 去重为 31 条中执行到 11 条、未执行到 20 条）。
  - **已执行 11 条**：R2 7 条（`vanillabackport` 194 次、`first-person-model` 101 次、`lmd` 6 次、`crash-assistant` / `sound` / `supermartijn642s-core-lib` / `tcdcommons` 各 1 次），R1 2 条（`friends-and-foes` `LivingEntityMixin` 9,806 次、`smarter-farmers-farmers-replant` `MobMixin` 800 次），R3 2 条（`resource-pack-overrides` `OptionsFabricMixin#load$1`/`load$2` 各 2 次）。
  - **未执行 22 条**：10 条属于未进世界的 `sophisticated-core-unofficial-fabric-port`（R1 8、R2 1、R6 1）；另 12 条位于已进世界的模组（R1 5、R2 3、R4 2、R6 2），对应滚轮、药水 HUD、攻击、末影珍珠、专用服入口等 200 tick 静止进世界未触发的分支。
- **渲染模组单列（D3，不计入判定线）**：
  - 开发半（9 被测，0 剔除）：关适配 5 通过 / 4 失败 / 1 崩溃（11.11%）、4 条名单外冲突；开适配 8 通过 / 1 失败 / **0 崩溃（0.00%）**，1 条规则适配（R2）、2 个回退方法、1 条残余（`cit-resewn` `RETURN` 数 2->1）。
  - 考试半（12 被测，0 剔除）：关适配 7 通过 / 5 失败 / 4 崩溃（33.33%）、5 条名单外冲突（1 条名单内）；开适配 **12/12 通过 / 0 崩溃（0.00%）**，3 条规则适配（R3 2、R1 1）、3 个回退方法、0 条残余。
- **纯 Fabric 基线剔除名单（不计入分母）**：
  - 开发半 3 个（详见 `reports/10-dev-baseline.md`）：`create-steam-n-rails`（基线 `RollerBlockEntity$RollingMode` Mixin 异常）、`ends-delight` 与 `oceans-delight`（基线 `class_314` Mixin 异常）。
  - 考试半 4 个：`controlify`（基线 `class_492` Mixin 异常）、`farmers-delight-refabricated` 与 `chefs-delight`（基线 `class_314` Mixin 异常）、`aether`（基线 `class_314` `ReEntrantTransformerError`）。
- **条件 5 回归与常规检查**：`Fast Check`（run `52260439302`）、任务 10 `repros`（run `52260439361`）、任务 09 `repros`（run `52261668730`）、任务 07 条件 1–4（run `52262907932`）全部通过。

## 2. 通用适配规则与两层兜底实现

所有规则位于 `kernel/src/main/java/io/github/lijiahua1024/rotcennoc/kernel/adapt/`，不含任何第三方模组 ID、类名或路径判断。`MixinAutoAdapter` 统一收集 `MixinProcessor.pendingConfigs`、`MixinProcessor.configs` 与 `Mixins.getConfigs()` 后于 Mixin 准备阶段前运行；同时 `PatchEngine` 在替换无 LVT 的原版方法时剥离 Forge 的 `javac -g` `LocalVariableTable`，避免暴露已死亡的词法变量并污染 Sponge Mixin 本地变量分析。

| 规则编号 | 处理结构与核心能力 | 开发半适配数（非渲染） | 考试半适配数（非渲染） | 考试半规则解决（执行 / 未执行） |
|---|---|---:|---:|---:|
| `R1_INVOKE_SAME_SITE_RETARGET` | 同 diff hunk 内 `INVOKE`/`FIELD` 改挂；签名桥接、`Operation` 绑定、返回收窄、向下转型、`@Local` 补参 | 74（另组合 12） | 16 | 15（2 / 13） |
| `R2_ORDINAL_AND_COUNT_ALIGN` | LCS 锚点对齐重算 `ordinal`（按单槽口径过滤 `@ModifyVariable` `LOAD`/`STORE`）；`RETURN` 展开 | 33（另组合 7） | 13 | 11（7 / 4） |
| `R3_DELEGATE_AND_OVERLOAD` | Forge 薄委托改向实际重载体并生成参数转发桥；消解无描述符选择器因新增重载导致的歧义 | 6（另组合 4） | 2 | 2（2 / 0） |
| `R4_LOCAL_CAPTURE_AND_LVT` | 受损 `LocalCapture` 转 `@Local(index=...)` 桥（丢弃未读消失变量）；重映射槽位并固定 `INVOKE_ASSIGN` 槽 | 7（另组合 3） | 2 | 2（0 / 2） |
| `R5_SLICE_BOUNDARY_RETARGET` | 改挂或对齐受损的 `@Slice` `from`/`to` 边界（本批样本未单独立项，由条件 2 复现覆盖） | 0 | 0 | 0（0 / 0） |
| `R6_CONSTANT_TO_FIELD_OR_CALL` | 消失的 `@ModifyConstant` 转 `@ModifyExpressionValue`（含浮点转换与去重）或字符串参数 `@ModifyArg` | 12 | 6 | 3（0 / 3） |
| 合计（含组合规则） | 6 条通用规则 + 两层原版兜底（开发半回退 46 方法，考试半回退 29 方法） | 145 | 39 | 33（11 / 22） |

说明：考试半非渲染样本 `adapted_injections_count = 39`，与规则解决数 33 的差额包含 3 条 `R6` 适配 `MultiPlayerGameMode#getPickRange`（单点 `getBlockReach()` 运行时实际执行 305/307 次，但因站点计数由 2 变为 1 按冻结口径计入残余未解决）以及其余已适配但未在关适配基线计入名单外冲突的条目。

**两层原版兜底（`VanillaFallbackManager`）**：A 层（`PRE_MIXIN`）在无规则可适配或 `@Shadow`/`@Accessor` 撞上 `changed_field` 时仅回退冲突方法（或字段耦合方法组）；B 层（`REACTIVE`）在 `IMixinTransformer` 代理捕获未预料 Mixin 异常时逐级回退（单方法 -> 类内替换方法 -> 整类原版），同步清理 `Locals.calculatedLocalVariables` 并在逐出缓存后立即通过 `ClassInfo.forName` 重建压缩帧缓存。每次回退均记录 Mojang/SRG 与 Intermediary 方法名、模组 ID、Mixin 类、原因、回退方法列表及缺失 Forge 功能。

## 3. 条件 2 与条件 3 自写测试模组及撤回核验

常规 CI（`.github/workflows/10-auto-adapt.yml`，`push`/`pull_request` 自动运行）通过 `tools/verify_task10_repros.py --verify-reverts` 验证 `testmods/fabric-adapt-rules`、`testmods/fabric-adapt-fallback` 与纯 Forge 探针 `forge-adapt-probe`。run `52260439361` 全部通过（0 回退，6/6 运行时追踪命中）：

| 检查项 | 目标方法（非冲突替换方法） | 同方法 Forge 事件（次数） | 与纯 Fabric 一致 | 单规则撤回失败核验 |
|---|---|---|---:|---|
| R1 | `BoneMealItem#useOn` (`class_1752#method_7884`) | `BonemealEvent` (1) | 是 | 撤回触发回退且规则未命中（通过） |
| R2 | `LivingEntity#heal` (`class_1309#method_6025`) | `LivingHealEvent` (1) | 是 | 撤回后 `hits=0` 行为偏离（通过） |
| R3 | `BucketItem#emptyContents` (`class_1755#method_7731`) | `PlayLevelSoundEvent.AtPosition` (1) | 是 | 撤回触发回退；关兜底以 `InjectionError` 崩溃（通过） |
| R4 | `LivingEntity#knockback` (`class_1309#method_6005`) | `LivingKnockBackEvent` (1) | 是 | 撤回触发回退且事件归零（通过） |
| R5 | `AxeItem#useOn` (`class_1743#method_7884`) | `BlockToolModificationEvent` (1) | 是 | 撤回触发回退且事件归零（通过） |
| R6 | `ItemEntity#tick` (`class_1542#method_5773`) | `ItemExpireEvent` (1) | 是 | 撤回触发回退且事件归零（通过） |
| 条件 3 兜底 | `FarmBlock#fallOn` (`class_2344#method_9554`) | `FarmlandTrampleEvent` (0) | 是 | `PRE_MIXIN` 7 项日志齐全，含 `ForgeHooks#onFarmlandTrample` |

## 4. 考试半失败分布与对 D8 的实证结论

| 失败类型（考试半非渲染名单外冲突） | 关适配条数（占比） | 开适配残余条数 | 主要未由规则解决的原因 |
|---|---:|---:|---|
| `TARGET_DISAPPEARED_OR_MOVED` | 63 (57.27%) | 3 | 多数由规则（R1/R3/R6）或回退消化；残余 3 条为 `MultiPlayerGameMode#getPickRange` 站点 2->1 |
| `MATCH_OR_RETURN_COUNT_CHANGED` | 32 (29.09%) | 16 | Forge 合并返回点（4->2、3->1、2->1）或改变 `STORE`/`LOAD` 次数，规则无法补回已消失站点 |
| `LOCAL_VAR_OR_CAPTURE_CHANGED` | 9 (8.18%) | 1 | `pehkui` 5 条与 `servercore` 1 条回退；`friends-and-foes` `PatrolSpawner` 1 条无对应局部变量 |
| `OTHER_MIXIN_ERROR` | 5 (4.55%) | 5 | `zume` 在 `MouseHandler#onScroll`（4）与 `Camera#setup`（1）上的 `require = 0` 静默失配 |
| `OVERWRITE_OR_METHOD_COLLISION` | 1 (0.91%) | 0 | 退回原版兜底消化 |
| 合计 | 110 (100.00%) | 25 | 规则解决 33（30.00%）+ 退回原版 52（47.27%）+ 残余 25（22.73%） |

开发半规则解决率 64.49%（138/214）与考试半 30.00%（33/110）相差 34.49 个百分点，根源在于样本结构差异：开发半冲突集中在 `create`/`porting_lib` 的同位钩子替换，而考试半有 **42.7%（47/110）的名单外冲突集中在 7 个 Forge Reach 距离重写方法**上：

- `GameRenderer#pick`（14）、`ServerGamePacketListenerImpl#handleUseItemOn`（12）、`ServerPlayerGameMode#handleBlockBreakAction`（5）、`MultiPlayerGameMode#getPickRange`（4）、`Container#stillValidBlockEntity`（4）、`Item#getPlayerPOVHitResult`（4）、`ServerGamePacketListenerImpl#handleInteract`（4），来源主要为 `pehkui`（25 条）及内嵌 `reach-entity-attributes` 的 3 个模组。Forge 将原版常量与距离判断整段重写为 `canReach`/`BLOCK_REACH` 属性查询，通用字节码规则无法无损改挂。

**交审阅者的 D8 实证结论**：在 272 个被测非渲染模组（开发半 131 + 考试半 141）及 21 个渲染模组上，自动适配加两层兜底均将注入冲突崩溃压到 **0.00%**，满足 `<= 1%` 门槛；但考试半纯规则解决率为 **30.00%（33/110）**，低于 D24 的 40% 线，应按 D24 重议 D8。建议保留「绝大多数方法默认替换 + 自动适配与两层兜底」的基线，同时按 D8 逐方法选择机制，将上述 7 个高冲突 Reach 方法及少量高频重构方法改为「保留原版、插入 Forge 改动」，以在不放弃替换效率的前提下消除高频回退导致的 Forge Reach 能力缺失。

## 5. 重跑方式与记录编号

- **条件 2 与条件 3（常规检查，run `52260439361`）**：`uv run --project tools python tools/verify_task10_repros.py --verify-reverts --out .cache/analysis/task10/task10_repros.json`
- **考试半全套（run `52261580170`）**：`gh workflow run 10-auto-adapt.yml --ref task/10 -f mode=exam -f frozen_commit=50e34fa6bbd3ff9a044b1625376b18969310fcbb`
- **开发半基线（run `52229043243`）与冻结规则复跑（run `52259003133`）**：`gh workflow run 10-auto-adapt.yml --ref task/10 -f mode=dev-off` / `mode=dev-on`
- **条件 5 回归**：`gh workflow run 09-loading-fixes.yml --ref task/10 -f mode=repros`（run `52261668730`）；`gh workflow run 07-mod-loading.yml --ref task/10 -f mode=c1-c4`（run `52262907932`）；`Fast Check`（run `52260439302`）。
