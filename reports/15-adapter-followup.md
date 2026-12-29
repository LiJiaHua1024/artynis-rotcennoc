# 任务 15 报告：考试半 25 条未解决注入与其余 77 个冲突方法

## 1. 结论、核心指标与重跑方式

分支 `task/15`（代码提交 `c709030`）五项过关条件全部满足，`verifier/`、`patches/conflicts.json`、`patches/manifest.json` 与任务 13 的 7 个距离判定方法均未改动：
- **条件 0（第 0 项 R2 适配启动崩溃）**：`testmods/fabric-item0-repro` 复现修前 `IllegalClassLoadError` 崩溃（run `52437761898`，`51cfbc4`）、修后通过且撤回修复又崩溃（run `52438543762`，`dc9ba4d`；最新复核 run `52476677607`）。条件 5 全量 1,200 刻（run `52465232621`）全部非渲染组（客户端 `NR1..NR6` 与服务端 `SRV_server_mixins`）0 启动失败，均进入世界跑满 1,200–1,211 刻。
- **条件 1（第 1、2 项 25 条未解决注入）**：25 条逐条定性为 **17 条行为与纯 Fabric 一致**、**8 条丢功能**。8 条丢功能中 **3 条启动时可由通用字节码规则检出**，新增 `BROKEN:TARGET_SITE_COUNT_CHANGED` 与 `BROKEN:MODIFY_VAR_STORE_OVERWRITTEN` 自动走 `VanillaFallbackManager` `PRE_MIXIN` 回退并输出 `[ArtynisAdapt] FALLBACK` 日志，配自写测试模组 `fabric-item2-sitecount-repro` 与 `fabric-item2-deadstore-repro`，撤回任一检测后检查失败（run `52453278377`、`52476677607`）；**5 条为 `zume` 的 `IMixinConfigPlugin` 自停用**，方法级回退无法在启动期判断，单列于第 3 节并给出 D30 方案建议。
- **条件 2（第 3 项 `NR6` 空路径 ERROR）**：条件 5 全量（run `52465232621`，`6eef620`）中 `NR6` 新增未忽略 ERROR 由 9 降为 **0**（全组 `extra_error_total = 0`，条件 5 整项 `passed = true`；两个渲染组 `R1_sodium_stack`、`R2_embeddium` 维持 D3 现状）。
- **条件 3（第 4 项 77 个冲突方法实验）**：临时移出 77 个非 Fabric API 冲突方法并安装全部 26 个冲突 Top-100 Fabric 模组执行对称审计与 200 刻世界运行追踪（run `52476680739`）：**可以移出名单 4 个**（均有目标方法与注入处理器运行时执行 `> 0` 证据）、**需要手写 60 个**、**还看不出来 13 个**。
- **条件 4（回归检查）**：任务 09 `repros`（run `52470155697`）、任务 07 条件 1–4（run `52470537216`，真 Forge `14/17`、撤回对照 `15/17`）、任务 10 `repros`（run `52470167445`）、任务 11 全套（run `52470543932`）及 `Fast Check`（run `52476677563`）结果均不变。
- **重跑命令**：
  - 第 0、2 项复现与撤回核验：`gh workflow run 15-adapter-followup.yml --ref task/15 -f mode=repros`（本地 `verify_task15_item0.py --verify-reverts`、`verify_task15_item2.py --verify-reverts`）
  - 第 4 项 77 方法 4 分片实验：`gh workflow run 15-adapter-followup.yml --ref task/15 -f mode=conflicts77`
  - 条件 5 全量与回归：`gh workflow run 07-mod-loading.yml --ref task/15 -f mode=c5`（及 `mode=c1-c4`）、`09-loading-fixes.yml -f mode=repros`、`10-auto-adapt.yml -f mode=repros`、`11-data-conflicts.yml`。

## 2. 第 0 项与第 3 项根因及修复

- **第 0 项（R2 适配后 `IllegalClassLoadError`）**：`MixinAutoAdapter` 通过 `IClassBytecodeProvider#getClassNode` 读取并改写第三方 Mixin 字节码时，间接触发 `ClassInfo.forName` 在 `MixinInfo.<init>` 之前缓存了 Mixin 类的 `ClassInfo`；随后 `ArtynisPatchInstaller` 清理缓存及 `MixinProcessor#applyMixins` 再次调用 `adaptPendingConfigs` 重复扫描已建好 `MixinInfo` 的配置时，Sponge Mixin 判定该 Mixin 类已被提前加载而抛出 `IllegalClassLoadError`。修复：`ArtynisPatchInstaller#shouldPreserveMixinClassInfo` 仅驱逐目标类缓存而保留 Mixin 类缓存，`MixinAutoAdapter#isMixinAlreadyPrepared` 跳过已完成准备阶段的配置。
- **第 3 项（`NR6` 9 条 `Invalid path ''` ERROR）**：`NR6` 模组调用 `ResourceManager#listResources("", ...)` 等空路径根目录扫描时，`FallbackResourceManager` 将 `""` 传给 Forge 的 `DelegatingPackResources`/`PathPackResources#listResources`，触发 `FileUtil.decomposePath("")` 失败并打 9 条 ERROR 日志。修复：`D32FallbackResourceManagerMixin` 用 `@WrapOperation`（不用 `@Redirect`/`@Overwrite`）拦截 `listResources`/`listPackResources`/`listResourceStacks` 中的空路径调用，由 `ArtynisD32Bridge` 递归解包 `GroupResourcePack`/`DelegatingPackResources`/`PathPackResources` 枚举命名空间根目录（空路径根扫描遇到 `assets/forge/lang/README.txt` 等非 `ResourceLocation` 说明文件记 `DEBUG`，非空子路径仍记 `ERROR`），并在 `ForgeApiRemapper#applyForgePathPackEmptyPathGuard` 兜底直接调用。

## 3. 第 1、2 项：考试半 25 条未解决注入逐条定性与启动期处理

依据 `task10_exam_on.json`（run `52281610660`）对全部 25 条名单外残余注入逐条核对字节码、控制流与运行日志：

| 编号 | 模组与 `Mixin#handler` | 目标方法（Intermediary） | 定性 | 字节码与运行期证据 / 处理方式 |
|---|---|---|---|---|
| `01` | `friends-and-foes` `PatrolSpawnerMixin#friendsandfoes$modifyPatrolEntity` | `class_3769#method_16575` | 与纯 Fabric 一致 | 静态分类器未识别隐式单槽匹配；实际 `1->1` 命中同一 `PatrolSpawner` 局部变量 |
| `04` | `better-combat` `PlayerEntityMixin#disableSweeping` | `class_1657#method_7324` | 与纯 Fabric 一致 | 分类器统计全部 `STORE`（35->40），但 `boolean ordinal=3` 仍精确命中 `ISTORE 11`（`flag3`），站点 `1->1` |
| `10` | `pehkui` `ItemFrameEntityRendererMixin#pehkui$render` | `class_915#method_3994` | 与纯 Fabric 一致 | 方法内仅有唯一 `Vec3` 局部变量，`@ModifyVariable(STORE)` 站点 `1->1` 精确命中 |
| `08` | `friends-and-foes` `EntityRenderDispatcherMixin#friendsandfoes$reload` | `class_898#method_14491` | 与纯 Fabric 一致 | Forge 新增 `AddLayers` 事件多读一次 `Context`（`LOAD` `2->3`），处理器幂等返回同一包装 `Context` |
| `02,03,06,07` | `artifacts` `PowderSnowBlockMixin#canEntityWalkOnPowderSnow`；`axiom` `MixinGameRenderer#pickReturn`；`bobby` `ClientChunkManagerMixin#bobbySubstituteFakeChunksForUnloadedRealOnes`；`fabric-seasons` `JsonUnbakedModelMixin#collectSeasonalModels` | `class_5635#method_32355`；`class_757#method_3190`；`class_631#method_2859`；`class_793#method_3446` | 与纯 Fabric 一致 | 无 `ordinal` 的 `@At("RETURN")`/`@ModifyReturnValue` 因 Forge 合并返回出口使站点数变为 `3->2`、`3->1`、`2->1`、`2->1`，仍覆盖每条返回路径 |
| `09,13,14,16` | `immersive-aircraft` `ProjectileUtilMixin#ia$getEntityHitResult`；`pehkui` `compat116plus.LivingEntityMixin#pehkui$isClimbing`；`pehkui` `ClientPlayerInteractionManagerMixin#pehkui$getReachDistance`；`vanillabackport` `EntityMixin#vb$cleanup` | `class_1675#method_18075`；`class_1309#method_6101`；`class_636#method_2904`；`class_1297#method_5784` | 与纯 Fabric 一致 | 同属无 `ordinal` 返回点合并（`2->1`、`4->2`、`2->1`、`4->2`），所有正常返回出口均执行到该处理器 |
| `11,12` | `pehkui` `compat115minus.LivingEntityMixin#pehkui$isClimbing`；`compat116minus.EntityCalculateDimensionsMixin#pehkui$calculateDimensions$vector` | `class_1309#method_6101`；`class_1297#method_18382` | 与纯 Fabric 一致 | `PehkuiMixinConfigPlugin` 按 MC 版本在 1.20.1 原本即跳过（纯 Fabric 与兼容层均为 `0->0`） |
| `23,24,25` | `platform`、`sophisticated-core-unofficial-fabric-port`、`travelersbackpack` 内嵌 `reach-entity-attributes` `ClientPlayerInteractionManagerMixin#getActualReachDistance` | `class_636#method_2904` | 与纯 Fabric 一致 | Forge 将生存/创造两处常量合并为单次 `getBlockReach()` 调用（`2->1`），R6 已改挂并在运行时执行 305/307 次（另属任务 13 方法） |
| `05` | `better-combat` `ServerPlayNetworkHandlerMixin#getStackInHand` | `class_3244#method_12066` | **丢功能（可检出）** | `@Redirect` `getItemInHand` 站点 `2->1`，副手交换漏拦截。由新增 `BROKEN:TARGET_SITE_COUNT_CHANGED` 检出并回退原版（`fabric-item2-sitecount-repro`） |
| `17` | `vanillabackport` `ThrownEnderpearlMixin#vb$redirectTeleportTo` | `class_1684#method_7488` | **丢功能（可检出）** | `@WrapOperation` `teleportTo` 站点 `2->3`，多包一层事件后传送调用。由 `BROKEN:TARGET_SITE_COUNT_CHANGED` 检出并回退原版 |
| `15` | `sophisticated-core-unofficial-fabric-port` `porting_lib...LivingEntityMixin#port_lib$modifyGravity` | `class_1309#method_6091` | **丢功能（可检出）** | `@ModifyVariable(STORE, ordinal=0)` 写入 `DSTORE 2` 后在被读取前即被 Forge `getAttributeValue(ENTITY_GRAVITY)` 无条件覆盖。由新增 CFG 定点分析 `BROKEN:MODIFY_VAR_STORE_OVERWRITTEN` 检出并回退原版（`fabric-item2-deadstore-repro`） |
| `18..22` | `zume` `CameraMixin#a(D)D`（1 条）与 `MouseHandlerMixin` 的 `a(Z)Z`、`a(Object)Object`、`b(Z)Z`、`a(Inventory,D)Z`（4 条） | `class_4184#method_19321`；`class_312#method_1598` | **丢功能（启动回退不可检出）** | `zume.c.<clinit>`（`IMixinConfigPlugin`）先反射 `ForgeVersion.getVersion()` 得到 `"47.4.32"`，自判加载器为 `"lexforge"` 并在 `shouldApplyMixin` 返回 `false` 主动停用 `modern` Mixin，目标方法回退原版也无法恢复 |

**`zume` 这类 `IMixinConfigPlugin` 反射探测 `ForgeVersion` 的结构选项与推荐（不改 D8/D24）**：
- **选项 A（推荐）**：归入 D30 `compat/` 单模组适配层（待 D30 接口定型后，在 `compat/zume/` 绑定模组 ID 与版本范围覆写其加载器探测或补挂配置），`kernel/` 保持 `ForgeVersion` 真实可见。代价：`compat/` 落地前 `zume` 缩放失效；优点：不破坏真 Forge 模组与多加载器库对 `ForgeVersion` 的正常读取。
- **选项 B**：在类加载器按调用栈对 Fabric 模组隐藏 `ForgeVersion`。代价：会误伤依赖反射探测 Forge 环境做兼容桥接的正常多加载器 Fabric 模组，违反透明类可见性。

## 4. 第 4 项：其余 77 个冲突方法实验结果与修改建议

实验（`tools/verify_task15_conflicts77.py`，run `52476680739`）在不改动仓库 `patches/conflicts.json` 的前提下生成临时清单：12 个启动入口/强耦合或单独探测确认崩溃的方法在 Phase A 逐簇实测，其余 65 个方法在 Phase B 同时移出名单，对全部 26 个冲突 Top-100 Fabric 模组执行对称 Mixin 审计及 Xvfb+Mesa 客户端/专用服务端 200 刻世界运行（23/26 模组进世界；`sodium`、`iris` 受 D3 限制，`emi` 因 `[55..61]` `PotionBrewing$Mix` 字段回退与 4 参构造器耦合在 `Bootstrap` 抛 `NoSuchMethodError`）。对 `patches/conflicts.json` 的修改建议：**将 `[17]`、`[20]`、`[67]`、`[75]` 共 4 个方法移出冲突名单**；60 个「需要手写」保留在名单内按 D8 补充改为可叠加注入；13 个「还看不出来」在补齐交互/夜晚/繁殖等专门触发脚本前暂留名单内。

| 编号与方法（`Class#SRG`） | 冲突模组 | 全部适配 / 运行时执行（方法, 处理器） / 行为验证 | 归类 | 实测依据 |
|---|---|---|---|---|
| `[01]` `Window#<init>` | `sodium`, `iris` | 否 / 否（0, 0） / 没测 | 需要手写 | D8 `WindowMixin` 与 Sodium/Iris 依赖原版 `glfwCreateWindow` 注入点 |
| `[02]` `ClientBrandRetriever#getClientModName` | — | 否 / 否（0, 0） / 没测 | 需要手写 | Fabric Loader `BrandingPatch` 钩子，直接替换会把客户端品牌改写为 `forge` |
| `[03]` `KeyboardHandler#m_90893_` | `betterf3` | 否 / 否（0, 0） / 没测 | 需要手写 | 静态冲突未消解（`betterf3` 目标字段 `GameOptions.debugEnabled:Z` 未匹配） |
| `[04]` `Minecraft#<init>` | `owo-lib` | 否 / 否（0, 0） / 没测 | 需要手写 | D16 入口方法，替换会覆盖 Fabric Loader `EntrypointPatch` 与手写 `MinecraftMixin` |
| `[05]` `Minecraft#m_193585_` | `modernfix` | 否 / 否（7, 0） / 没测 | 需要手写 | `modernfix` 使用 `@Overwrite` 独占重写目标方法，触发 `PRE_MIXIN` 回退 |
| `[06]` `Minecraft#m_91152_` | `balm` | 否 / 否（71, 0） / 没测 | 需要手写 | 静态冲突未消解（`balm` `POSITION_SHIFTED`：`Minecraft.screen` 字段访问次数 `4->3`） |
| `[07]` `GuiGraphics#m_280497_` | `iceberg` | 否 / 否（0, 0） / 没测 | 需要手写 | 触发 `PRE_MIXIN` 回退（`iceberg` `@Inject` `BROKEN:LOCAL_CAPTURE_CHANGED`） |
| `[08]` `DebugScreenOverlay#m_94078_` | `modernfix` | 否 / 否（0, 0） / 没测 | 需要手写 | 静态冲突未消解（`modernfix` `@ModifyVariable` `ordinal=0` 越界） |
| `[09]` `TitleScreen#m_88315_` | `modmenu`, `fancymenu` | 否 / 否（353, 0） / 没测 | 需要手写 | 触发 `PRE_MIXIN` 回退（`fancymenu` `@WrapWithCondition` `BROKEN:TARGET_DISAPPEARED`） |
| `[10]` `KeyBindsScreen#m_268771_` | `jei` | 是 / 否（0, 0） / 没测 | 还看不出来 | 启动期适配/挂载 0 回退，200 刻静止世界内目标方法 0 次执行 |
| `[11]` `AbstractContainerScreen#m_280072_` | `shulkerboxtooltip`, `malilib` | 是 / 否（0, 0） / 没测 | 还看不出来 | 启动期适配/挂载 0 回退，200 刻静止世界内目标方法 0 次执行 |
| `[12]` `AbstractContainerScreen#m_6375_` | `owo-lib`, `debugify` | 是 / 否（0, 0） / 没测 | 还看不出来 | 启动期适配/挂载 0 回退，200 刻静止世界内目标方法 0 次执行 |
| `[13]` `EffectRenderingInventoryScreen#m_280113_` | `jei`, `emi` | 否 / 否（0, 0） / 没测 | 需要手写 | 静态冲突未消解（`jei` `POSITION_SHIFTED`：`STORE` 匹配次数 `14->17`） |
| `[14]` `TooltipRenderUtil#m_280205_` | `architectury-api`, `iceberg` | 否 / 否（0, 0） / 没测 | 需要手写 | 注入静默丢失（`iceberg` `TooltipRenderUtilMixin#icebergRenderTooltipBackgroundOne` `1->0`） |
| `[15]` `WorldOpenFlows#m_233145_` | `collective` | 否 / 否（0, 0） / 没测 | 需要手写 | 注入静默丢失（`collective` `WorldOpenFlowsMixin#loadLevel_bl2` `1->0`） |
| `[16]` `ClientPacketListener#m_205555_` | `moonlight` | 是 / 否（0, 0） / 没测 | 还看不出来 | 启动期适配/挂载 0 回退，200 刻静止世界内目标方法 0 次执行 |
| `[17]` `LocalPlayer#m_8107_` | `supplementaries` | 是 / 是（1450, 1235） / 世界内运行无异常（未做专门行为对拍） | 可以移出名单 | R2 适配，0 回退；目标方法执行 1,450 次，模组注入处理器/追踪命中 1,235 次 |
| `[18]` `EffectInstance#<init>` | `architectury-api` | 否 / 否（28, 0） / 没测 | 需要手写 | 触发 `PRE_MIXIN` 回退（`architectury-api` `@Redirect` `BROKEN:TARGET_DISAPPEARED`） |
| `[19]` `EffectInstance#m_172566_` | `architectury-api` | 否 / 否（56, 0） / 没测 | 需要手写 | 触发 `PRE_MIXIN` 回退（`architectury-api` `@Redirect` `BROKEN:TARGET_DISAPPEARED`） |
| `[20]` `LevelRenderer#m_109537_` | `supplementaries` | 是 / 是（44001, 7150） / 世界内运行无异常（未做专门行为对拍） | 可以移出名单 | R1 适配，0 回退；目标方法执行 44,001 次，模组注入处理器/追踪命中 7,150 次 |
| `[21]` `ScreenEffectRenderer#m_110718_` | `puzzles-lib` | 否 / 否（684, 0） / 没测 | 需要手写 | 触发 `PRE_MIXIN` 回退（`puzzles-lib` `@ModifyVariable` `BROKEN:TARGET_DISAPPEARED`） |
| `[22]` `ShaderInstance$1#<init>` | — | 否 / 否（0, 0） / 没测 | 需要手写 | 匿名内部类构造器与冲突名单内 `ShaderInstance#<init>` 的合成捕获签名强耦合 |
| `[23]` `FishingHookRenderer#m_7392_` | `debugify` | 否 / 否（0, 0） / 没测 | 需要手写 | 静态冲突未消解（`debugify` `@ModifyVariable` `ordinal=2` 越界） |
| `[24]` `ItemRenderer#m_115143_` | `modernfix`, `moreculling` | 否 / 否（110, 0） / 没测 | 需要手写 | 触发 `PRE_MIXIN` 回退（`moreculling` `@Inject` `BROKEN:TARGET_DISAPPEARED`） |
| `[25]` `HumanoidArmorLayer#m_117118_` | `iris`, `geckolib` | 否 / 否（0, 0） / 没测 | 需要手写 | 注入静默丢失（`geckolib` `MixinHumanoidArmorLayer#geckolib$renderArmorModel` `3->0`） |
| `[26]` `Main#main` | `owo-lib` | 否 / 否（0, 0） / 没测 | 需要手写 | D16 入口方法，替换会覆盖 Fabric Loader `EntrypointPatch` 与手写 `MainMixin` |
| `[27]` `MinecraftServer#getServerModName` | — | 否 / 否（0, 0） / 没测 | 需要手写 | Fabric Loader `BrandingPatch` 钩子，直接替换会把服务端品牌改写为 `forge` |
| `[28]` `ChunkMap#m_140258_` | `c2me-fabric` | 否 / 否（22610, 0） / 没测 | 需要手写 | `c2me-fabric` 使用 `@Overwrite` 独占重写目标方法，触发 `PRE_MIXIN` 回退 |
| `[29]` `DistanceManager#m_140784_` | `lithium` | 是 / 否（1109081, 0） / 没测 | 还看不出来 | 目标方法执行 1,109,081 次，R2 适配的 `updateSetMinExpiryTime` 条件分支 0 次触发 |
| `[30]` `PlayerList#m_11261_` | `fzzy-config` | 否 / 否（7, 0） / 没测 | 需要手写 | 静态冲突未消解（`fzzy-config` 目标调用 `ServerPlayNetworkHandler.sendPacket` 未匹配） |
| `[31]` `TagFile#m_215966_` | — | 否 / 否（0, 0） / 没测 | 需要手写 | 合成 CODEC lambda 与冲突名单内 `TagFile#<init>` 及 `TagFileConflictMixin` 强耦合 |
| `[32]` `Entity#m_204031_` | `lithium` | 否 / 否（0, 0） / 没测 | 需要手写 | 直接替换在世界刻访问私有 `Entity$FluidCalcs.<init>` 抛 `IllegalAccessError`，且触发 `lithium` 回退 |
| `[33]` `LivingEntity#m_142535_` | `balm` | 否 / 否（111, 0） / 没测 | 需要手写 | 静态冲突未消解（`balm` `POSITION_SHIFTED`：`STORE` 匹配次数 `2->5`） |
| `[34]` `LivingEntity#m_147207_` | `puzzles-lib` | 是 / 否（0, 0） / 没测 | 还看不出来 | 启动期适配/挂载 0 回退，200 刻静止世界内目标方法 0 次执行 |
| `[35]` `LivingEntity#m_6075_` | `debugify` | 否 / 否（139830, 0） / 没测 | 需要手写 | 触发 `PRE_MIXIN` 回退（`debugify` `@ModifyArg` `BROKEN:TARGET_DISAPPEARED`） |
| `[36]` `LivingEntity#m_6668_` | `puzzles-lib` | 否 / 否（0, 0） / 没测 | 需要手写 | 第 2 项新增检测命中 `BROKEN:MODIFY_VAR_STORE_OVERWRITTEN`，触发 `PRE_MIXIN` 回退 |
| `[37]` `LivingEntity#m_8095_` | `collective`, `puzzles-lib` | 否 / 否（0, 0） / 没测 | 需要手写 | 触发 `PRE_MIXIN` 回退（`collective` `@ModifyVariable` `BROKEN:MODIFY_VAR_COUNT_CHANGED`） |
| `[38]` `StartAttacking#m_257271_` | `puzzles-lib` | 否 / 否（0, 0） / 没测 | 需要手写 | 静态冲突未消解（`puzzles-lib` `@ModifyVariable` `ordinal=0` 越界） |
| `[39..46]` `RangedBowAttackGoal#<init>`×2, `m_25803_`, `m_8036_`, `m_8037_`, `m_8041_`, `m_8045_`, `m_8056_` | `debugify` | 否 / 否（0, 0） / 没测 | 需要手写 | `debugify` `@Shadow field_6576` 描述符与 Forge `changed_field` 冲突，整组触发 `PRE_MIXIN` 回退 |
| `[47]` `Animal#m_27563_` | `collective`, `puzzles-lib` | 是 / 否（0, 0） / 没测 | 还看不出来 | 启动期适配/挂载 0 回退，200 刻静止世界内目标方法 0 次执行 |
| `[48]` `ItemEntity#m_6123_` | `architectury-api` | 是 / 否（0, 0） / 没测 | 还看不出来 | 启动期适配/挂载 0 回退，200 刻静止世界内目标方法 0 次执行 |
| `[49]` `CatSpawner#m_35333_` | `architectury-api` | 是 / 否（0, 0） / 没测 | 还看不出来 | 启动期适配/挂载 0 回退，200 刻静止世界内目标方法 0 次执行 |
| `[50]` `Player#m_36281_` | `collective`, `puzzles-lib` | 否 / 否（0, 0） / 没测 | 需要手写 | 触发 `PRE_MIXIN` 回退（`collective` `@Inject` `BROKEN:LOCAL_CAPTURE_CHANGED`）且 `puzzles-lib` 注入丢失 |
| `[51]` `Player#m_6298_` | `supplementaries` | 否 / 否（0, 0） / 没测 | 需要手写 | 触发 `REACTIVE` 回退（`supplementaries` Mixin 织入期异常） |
| `[52]` `AbstractHurtingProjectile#m_8119_` | `puzzles-lib` | 是 / 否（0, 0） / 没测 | 还看不出来 | 启动期适配/挂载 0 回退，200 刻静止世界内目标方法 0 次执行 |
| `[53]` `ThrowableProjectile#m_8119_` | `cobblemon` | 否 / 否（0, 0） / 没测 | 需要手写 | 静态冲突未消解（`cobblemon` `@ModifyVariable` `ordinal=0` 越界） |
| `[54]` `BowItem#m_5551_` | `puzzles-lib` | 是 / 否（0, 0） / 没测 | 还看不出来 | 启动期适配/挂载 0 回退，200 刻静止世界内目标方法 0 次执行 |
| `[55..61]` `PotionBrewing#m_43502_`, `m_43511_`, `m_43513_`, `m_43519_`, `m_43524_`, `m_43529_`, `PotionBrewing$Mix#<init>` | `emi` | 否 / 否（0..4386, 0） / 没测 | 需要手写 | `emi` `@Accessor field_8961/8962` 触发 `PotionBrewing$Mix` 回退，致 4 参 `<init>` 抛 `NoSuchMethodError` |
| `[62]` `BaseSpawner#m_151311_` | `architectury-api`, `collective` | 否 / 否（0, 0） / 没测 | 需要手写 | `architectury-api` `@Redirect` `0/1` 触发 `REACTIVE` 回退，与 `collective` 同装抛 `InjectionError` |
| `[63]` `Explosion#m_46061_` | `puzzles-lib` | 否 / 否（0, 0） / 没测 | 需要手写 | 静态冲突未消解（`puzzles-lib` `@ModifyVariable` `ordinal=0` 越界） |
| `[64]` `Level#m_255278_` | `architectury-api`, `puzzles-lib` | 否 / 否（0, 0） / 没测 | 需要手写 | 静态冲突未消解（`puzzles-lib` `POSITION_SHIFTED`：`STORE` 匹配次数 `2->6`） |
| `[65]` `Level#m_6325_` | `lithium` | 否 / 否（30, 0） / 没测 | 需要手写 | `lithium` 使用 `@Overwrite` 独占重写目标方法，无法与 Forge 替换并存 |
| `[66]` `Level#m_6933_` | `lithium`, `c2me-fabric` | 否 / 否（1782057, 0） / 没测 | 需要手写 | 注入静默丢失（`c2me-fabric` `MixinWorld#modifyLeastStatus` `1->0`） |
| `[67]` `NaturalSpawner#m_220450_` | `architectury-api` | 是 / 是（4544, 106） / 世界内运行无异常（未做专门行为对拍） | 可以移出名单 | R1 适配，0 回退；目标方法执行 4,544 次，模组注入处理器/追踪命中 106 次 |
| `[68]` `Blocks#<clinit>` | `modernfix` | 否 / 否（0, 0） / 没测 | 需要手写 | 直接替换致 `Bootstrap` 期 `Block{minecraft:air}` 缺 `pickles` 属性崩溃，且触发 `modernfix` 回退 |
| `[69]` `CropBlock#m_52272_` | `balm` | 是 / 否（0, 0） / 没测 | 还看不出来 | 启动期适配/挂载 0 回退，200 刻静止世界内目标方法 0 次执行 |
| `[70]` `AbstractFurnaceBlockEntity#m_155005_` | — | 否 / 否（0, 0） / 没测 | 需要手写 | Forge 由静态改为实例方法，与名单内 `serverTick` 及 `AbstractFurnaceConflictMixin` 强耦合 |
| `[71]` `AbstractFurnaceBlockEntity#m_266209_` | — | 否 / 否（0, 0） / 没测 | 需要手写 | Forge 由静态改为实例方法，与名单内 `serverTick` 及 `AbstractFurnaceConflictMixin` 强耦合 |
| `[72]` `ChestBlockEntity#m_155250_` | `lithium` | 否 / 否（0, 0） / 没测 | 需要手写 | 触发 `REACTIVE` 整类回退（`lithium` `ChestBlockEntityMixin` `@Intrinsic` 接口重命名冲突） |
| `[73]` `PersistentEntitySectionManager#m_157538_` | `lithium`, `architectury-api` | 否 / 否（2733, 0） / 没测 | 需要手写 | 触发 `PRE_MIXIN` 回退（`architectury-api` `@Inject` `BROKEN:TARGET_DISAPPEARED`） |
| `[74]` `PhantomSpawner#m_7995_` | `architectury-api` | 是 / 否（1657, 0） / 没测 | 还看不出来 | 目标方法执行 1,657 次，R1+R4 适配的 `checkPhantomSpawn` 幻翼生成分支 0 次触发 |
| `[75]` `StructureTemplate#m_230328_` | `yungs-api` | 是 / 是（272, 132） / 世界内运行无异常（未做专门行为对拍） | 可以移出名单 | R1 适配，0 回退；目标方法执行 272 次，模组注入处理器/追踪命中 132 次 |
| `[76]` `LootingEnchantFunction#m_7372_` | `puzzles-lib` | 否 / 否（0, 0） / 没测 | 需要手写 | 静态冲突未消解（`puzzles-lib` `@ModifyVariable` `ordinal=0` 越界） |
| `[77]` `LootItemRandomChanceWithLootingCondition#test` | `puzzles-lib` | 否 / 否（0, 0） / 没测 | 需要手写 | 第 2 项新增检测命中 `BROKEN:MODIFY_VAR_STORE_OVERWRITTEN`，触发 `PRE_MIXIN` 回退 |
