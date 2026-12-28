# 任务 11 报告：D32 数据与资源按源读取，首批 28 个服务端冲突方法

结论：4 条过关条件均已在分支 `task/11` 代码提交 `e259628` 上验证（按 D10，对拍只说明在测范围内未发现差异）。D32 复现修前失败（`f07fe97`，`52224616295`）、修后双端与纯 Fabric 一致且 0 新增 ERROR、单点撤回失败（`52265430694`）；收紧后的条件 5（`52265432769`）中 `NR1` 新增错误由 279 降至 **0**，其余 5 个非渲染组为 **0**，仅 `NR6` 剩 1 类共 9 条上游 Forge `PathPackResources` 空路径错误（原因见第 1 节）。28 个服务端 `fabric-api` 冲突方法全部按「先冻结测试、后写实现」完成，Forge 单处撤回 **47/47** 全抓（其中 3 个纯字段牵连方法无独立行为改动），Fabric 侧去注入 **25/25** 全抓且运行结果 **28/28** 与纯 Fabric 一致；26 个方法双端全保，2 个按 D31 保 Fabric 并列出丢弃的 Forge 行为。`s02_destroy_block`（59 条记录）对干净真 Forge 通过（`52267943123`）。`full.yml`、任务 07 条件 1 到 4、任务 09 复现结果不变。静态审计 `kernel/src/main` 与 `patches/src/main`：第三方模组特判 0 处、`required: false` 0 处、空 catch 0 处；`CompareMain` 与 `verifier/rules.json` 未改动；`kernel/` 仅因第 1 项（D32）改动。

重跑命令与对应 GitHub Actions 运行（分支 `task/11`，代码基线 `e259628`）：

```bash
gh workflow run 11-data-conflicts.yml --ref task/11 -f d32=true -f conflicts_group=all -f conflicts_phase=impl  # 52265430694
gh workflow run fast.yml --ref task/11                              # 52265430785
gh workflow run 07-mod-loading.yml --ref task/11 -f mode=c1-c4      # 52267943123
gh workflow run 07-mod-loading.yml --ref task/11 -f mode=c5         # 52265432769
gh workflow run 09-loading-fixes.yml --ref task/11 -f mode=repros   # 52267951744
gh workflow run full.yml --ref task/11 -f suite=task02              # 52272726675
gh workflow run full.yml --ref task/11 -f suite=determinism         # 52267933584
gh workflow run full.yml --ref task/11 -f suite=patch-reverts       # 52269722577
gh workflow run full.yml --ref task/11 -f suite=adversarial         # 52262618930 (verifier/ 自 5c169c3 未变)
```

## 1. D32 按包来源读取与条件 5 ERROR 对比

- 复现与修复：`testmods/fabric-d32-repro` 包含带缺失 Forge 条件类型的配方和进度、带 `fabric:type` 原料的配方、带 `fabric:load_conditions` 的战利品表以及带未知 `"loader"` 的方块模型；对照组同时放 Forge 模组和原版数据包/资源包里的同类 Forge 字段。
  - 修前（`f07fe97`，`52224616295`）：按预期失败，Fabric 侧带 Forge 条件的配方和进度被条件解析报错丢弃，带 `"loader"` 的方块模型退回 `missingno`。
  - 修复（`539eec0`、`a7d282e`、`e259628`）：`ArtynisD32Bridge` 按 `PackResources` 实际归属（对 Fabric `GroupResourcePack` 按最终命中的子包解包）打标，配合 `D32*Mixin` 让 Fabric 模组资源跳过 Forge 的 `conditions`/`loader`/`CraftingHelper.getIngredient` 与 `shouldRegisterEntry`。
  - 修后与撤回（`52265430694`）：服务端与客户端均与纯 Fabric 完全一致、新增 ERROR 为 0、Forge 模组与原版数据包/资源包对照组照常生效；单点撤回 `ArtynisD32Bridge.isFabricModPack`（恒返回 `false`）后，服务端配方/进度与客户端方块模型均重新失败。
- 收紧条件 5：`tools/verify_task07_c5_top100_worldrun.py` 改为对每组双边日志按条统计 ERROR 差集并写入结果 JSON，任何未忽略新增 ERROR 判组失败与合并失败。仅允许按原文精确匹配 3 条测试环境离线错误（`Failed to verify username!`、`Couldn't connect to auth servers`、`Couldn't connect to realms`），均因无头 CI 离线运行无 Mojang 会话所致。
- 条件 5 全量结果（`52265432769`，1,200 刻，5/5 分片合并）：

| 分组 | 状态 | 未忽略新增 ERROR | 原因说明 |
|---|---|---|---|
| `NR1`（客户端） | `BOTH_PASSED` | 0（原 279） | 配方、进度、方块模型及 `adorn` 战利品表新增错误全部归零 |
| `NR2`、`NR3`、`NR4`、`NR5`、`SRV_server_mixins` | 全部 `BOTH_PASSED` | 0 | 无新增 ERROR |
| `NR6`（客户端） | `NEW_ERROR_DIFF` | 1 类 / 9 条 | `[Worker-Main-N/ERROR]: Invalid path : Invalid path ''`。Fabric 模组直接遍历 `ResourceManager#listPacks()` 对各包调用 `listResources(CLIENT_RESOURCES, ns, "", out)`（绕过 `FallbackResourceManager`），命中上游 Forge `net.minecraftforge.resource.PathPackResources#listResources` 调用 `FileUtil.decomposePath("")` 报错；收紧后的脚本按要求判失败 |
| `R1_sodium_stack`、`R2_embeddium`（渲染组） | `NEW_FAILURE` | 7 / 3 | `RENDER_MOD_D3`（`MixinParticleEngine`、`MixinDrawContext`、`SpriteContentsMixin`），与任务 09 一致 |

## 2. 28 个服务端 `fabric-api` 冲突方法

按任务书要求分 4 组执行（每组先提交冻结测试并通过 Forge D11 撤回和 Fabric 去注入验证，再提交实现）：

| 分组 | 方法数 | 测试运行（撤回 / 去注入） | 实现运行 | 备注 |
|---|---|---|---|---|
| 第 1 组 `LootTable` | 8 | `52231322428`（9/9，2/2） | `52232706397` | 3 个纯字段牵连方法无独立行为 hunk，由 `s11_loot_table` 覆盖 |
| 第 2 组 `Tag*`/`RegistryCodecs` | 3 | `52236788734`（3/3，3/3） | `52239298489` | `20a0965` 触发 `TagLoader` 校验错误，`89932bf` 用 `@Slice` 修复 |
| 第 3 组 熔炉/酿造台/漏斗 | 5 | `52244647640`（8/8，4/4） | `52247965650` | 实现 `978b92d` 一次通过；`74d6aea` 仅补 `s13` 区块预热 |
| 第 4 组 其余 12 方法 | 12 | `52253635134`（27/27，16/16） | `52259628884` / `52265430694` | 共推 3 次：`d39ca97` 编译错、`81fe611` 漏 `stopSleeping`、`b2f1220` 全过 |

| # | 类与方法（SRG） | 测试提交 | 实现提交 | 撤回判错 | Fabric 一侧 | 实现次数 | 开工后改测试 |
|---|---|---|---|---|---|---|---|
| 1 | `LootTable#<init>` | `76cd138` | `5bf2b42` | 1/1 (`P44`) | 一致 | 1 | 否 |
| 2 | `LootTable#addPool` | `76cd138` | `5bf2b42` | 3/3 (`P45a-c`) | 一致 | 1 | 否 |
| 3 | `LootTable#freeze` | `76cd138` | `5bf2b42` | 2/2 (`P46a-b`) | 一致 | 1 | 否 |
| 4 | `LootTable#getPool` | `76cd138` | `5bf2b42` | 1/1 (`P47`) | 一致 | 1 | 否 |
| 5 | `LootTable#m_79131_` | `76cd138` | `5bf2b42` | 0/0（纯字段牵连） | 一致 | 1 | 否 |
| 6 | `LootTable#m_79136_` | `76cd138` | `5bf2b42` | 0/0（纯字段牵连） | 一致 | 1 | 否 |
| 7 | `LootTable#removePool` | `76cd138` | `5bf2b42` | 2/2 (`P48a-b`) | 一致 | 1 | 否 |
| 8 | `LootTable$Serializer#serialize` | `76cd138` | `5bf2b42` | 0/0（纯字段牵连） | 一致 | 1 | 否 |
| 9 | `RegistryCodecs#m_246213_` | `c56b6aa` | `89932bf` | 1/1 (`P49`) | 一致（D31 保） | 1 | 否 |
| 10 | `TagFile#remove` | `c56b6aa` | `89932bf` | 1/1 (`P50b`) | 一致 | 1 | 否 |
| 11 | `TagLoader#m_144495_` | `c56b6aa` | `89932bf` | 1/1 (`P51`) | 一致 | 2 | 否 |
| 12 | `AbstractFurnaceBlockEntity#m_155013_` | `e41c2b1` | `978b92d` | 1/1 (`P54`) | 一致 | 1 | 否 |
| 13 | `AbstractFurnaceBlockEntity#m_58399_` | `e41c2b1` | `978b92d` | 1/1 (`P53`) | 一致 | 1 | 否 |
| 14 | `AbstractFurnaceBlockEntity#m_7743_` | `e41c2b1` | `978b92d` | 1/1 (`P52`) | 一致 | 1 | 否 |
| 15 | `BrewingStandBlockEntity#m_155290_` | `e41c2b1` | `978b92d` | 4/4 (`P55a-d`) | 一致 | 1 | 是（`74d6aea`） |
| 16 | `HopperBlockEntity#m_155552_` | `e41c2b1` | `978b92d` | 1/1 (`P56`) | 一致 | 1 | 否 |
| 17 | `ServerPlayer#m_7720_` | `5c169c3` | `b2f1220` | 2/2 (`P57a-b`) | 一致 | 1 | 否 |
| 18 | `ServerPlayerGameMode#m_9280_` | `5c169c3` | `b2f1220` | 8/8 (`P03-P10`) | 一致 | 2 | 否 |
| 19 | `StructuresBecomeConfiguredFix#m_207723_` | `5c169c3` | `b2f1220` | 3/3 (`P67a-c`) | 一致（D31 保） | 1 | 否 |
| 20 | `Entity#m_5489_` | `5c169c3` | `b2f1220` | 1/1 (`P61`) | 一致 | 1 | 否 |
| 21 | `LivingEntity#m_21259_` | `5c169c3` | `b2f1220` | 2/2 (`P59a-b`) | 一致 | 1 | 否 |
| 22 | `LivingEntity#m_5802_` | `5c169c3` | `b2f1220` | 2/2 (`P60a-b`) | 一致 | 2 | 否 |
| 23 | `Player#m_8119_` | `5c169c3` | `b2f1220` | 3/3 (`P58a-c`) | 一致 | 1 | 否 |
| 24 | `BucketItem#m_7718_` | `5c169c3` | `b2f1220` | 1/1 (`P62`) | 一致 | 1 | 否 |
| 25 | `ItemStack#m_41638_` | `5c169c3` | `b2f1220` | 2/2 (`P63a-b`) | 一致 | 1 | 否 |
| 26 | `ItemStack#m_41735_` | `5c169c3` | `b2f1220` | 1/1 (`P64`) | 一致 | 1 | 否 |
| 27 | `Recipe#m_7457_` | `5c169c3` | `b2f1220` | 1/1 (`P65`) | 一致 | 1 | 否 |
| 28 | `LevelChunk#m_5685_` | `5c169c3` | `b2f1220` | 1/1 (`P66`) | 一致 | 1 | 否 |

- 第 3 组开工后改动说明：`74d6aea` 仅在 `Scenarios.java` 给 `s13_furnace_brewing_hopper` 补了区块 `ENTITY_TICKING` 预热（`warmArenaEntityTicking`），原因是原测试未预热就读地面掉落物导致 Fabric 侧实体实体化晚于 tick 5；未改动任何断言与期望值，实现 `978b92d` 本身一次通过。
- 按 D31 无法双端兼顾、决定保 Fabric 的 2 处及丢弃的 Forge 行为：
  1. `RegistryCodecs#m_246213_`（`s12b_registry_codecs`）：丢弃 Forge `LenientUnboundedMapCodec`（遇坏条目返回带部分 map 的 `DataResult.error`）；保留 Fabric `fabric-dimensions-v1` `FailSoftMapCodec`（记 ERROR 日志并返回 `DataResult.success(partialMap)`）。两者对同一坏输入的返回状态互斥。
  2. `StructuresBecomeConfiguredFix#m_207723_`（`s15b_structures_fix`）：保留 Forge `P67a`（`getStructureConversion`）与 `P67b`（`checkStructureNamespace`），仅丢弃 `P67c`（给无命名空间未知结构 ID 加 `"unknown."` 前缀）；保留 Fabric `fabric-registry-sync-v0` 原样透传该 ID 的行为。两者对同一未知 ID 的输出字符串互斥。

## 3. `s02_destroy_block` 与回归验证

- 过关条件 3：`tools/verify_task07_c3_scenarios.py` 已将 `s02_destroy_block` 移出冲突豁免并设为必须对干净真 Forge 通过。运行 `52267943123` 与 `52265430694` 中 `s02_destroy_block`（59 条记录）对干净真 Forge 通过；干净真 Forge 总通过 **14/17**（其余 3 项为未在本批的 `s04_explosion` 及上述 2 个 D31 保 Fabric 子场景），对比换回 `Explosion#m_46061_` 的真 Forge 通过 15/17（除 2 个 D31 子场景外全过）。
- 过关条件 4：`full.yml` 全套通过——`task02`（`52272726675`：替换方法 1629/1629、0 错误，Fabric API 216/145 新增 0，Top-100 审计 9 组 0 崩溃）、`determinism`（`52267933584`：随机抽查 100/100，确定性 20/20 零差异）、`patch-reverts`（`52269722577`：重启模式 **81/81** 全抓，不可观测 2，误标 0）、`adversarial`（`52262618930`：36/36，误标 0）。任务 07 条件 1 到 4（`52267943123`）与任务 09 复现（`52267951744`：D27、D28、4a–4d、Sodium/Embeddium 建窗）结果不变。

## 按这次的经验，阶段 3 出题要改什么

1. **按 `invokedynamic` 目标解析合成 lambda，不按方法名匹配。** `LivingEntity#stopSleeping`（`m_5796_`）里 Forge 只改了 lambda 体，编译后编号变成 `lambda$stopSleeping$11` 与原版 `method_18404` 对不上，导致 `manifest.json` 漏掉 `m_5796_`、把 lambda 挂成死代码，静默丢失 `setBedOccupied(..., false)`（同时 Fabric 也注入 `method_18404`）。阶段 3 拆题脚本必须沿 `invokedynamic` 句柄把合成 lambda 归并到调用方方法或标为受影响方法。
2. **D31 不可兼顾 hunk 拆独立子场景。** 把互斥分支单独抽成子场景（如 `s12b_registry_codecs`、`s15b_structures_fix`），既保证真 Forge 侧 D11 撤回全覆盖，又不让同一方法里可兼顾的改动（如 `P67a`、`P67b`）失去干净真 Forge 自动判分。
3. **世界实体与掉落物场景统一区块预热。** 像 `s13` 这种依赖实体刻与地面物品生成的场景，应在 `Scenarios.java` 公共前置里把目标区块强制推进到 `ENTITY_TICKING`，避免测试冻结后因两端区块状态时序差被迫补测。
4. **Fabric 侧测试强制做机器化去注入检查。** 用 ASM 剥离目标 Fabric Mixin（同时去掉 jar 签名并识别 datapack 启动中止）自动确认「去掉该注入测试必败」，否则容易写出只在原版路径下就通过的空壳测试。
5. **题面提前标注三类静态陷阱。** 清单里应直接标出：（a）纯字段类型牵连、无独立行为 hunk 的方法（免于硬造无意义 D11 撤回）；（b）受 Forge AT 放宽的包私有类与受保护原版方法（手写 Mixin 需 `@Invoker` 或反射，不能直接编译引用）；（c）Fabric 使用 `@Redirect` 或 `CAPTURE_FAILHARD` 的注入点（需要按优先级拆 Mixin，避免高优先级找不到已被重定向的目标或破坏局部变量表）。
