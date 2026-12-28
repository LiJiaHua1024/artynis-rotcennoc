# 任务 09 报告：加载阶段问题修复

结论：5 条过关条件均已验证通过（按 D10，对拍仅说明在测范围内未发现差异）。代码提交 `9359443`（分支 `task/09`）上：第 1、2、4 项最小复现修前失败、修后通过、单点撤回全部失败并进入常规检查（`52106749359`、`52106749376`）；条件 5 的 7 个非渲染组（`NR1`–`NR6`、`SRV_server_mixins`）全部 `BOTH_PASSED`（`52106763137`，5 组新增错误为 0，`NR1` 279 条、`NR6` 9 条非致命错误见第 5 节）；条件 6 的 30 个 D22 公开组真实 Forge 模组通过 **29/30**（较任务 07 的 24/30 多通过 5 个，唯一失败 `oculus` 见第 4 节，`52106750640`）；Sodium 与 Embeddium 均通过 `Window.<init>` 建窗（`52106749359`）；任务 07 条件 1–4 通过，条件 3 在不做类名改写下对换回 2 冲突方法的真 Forge 通过 **10/10**（`52106756015`）；`full.yml` 确定性/撤回/改坏（`52102925770`）与任务 08 客户端改坏（`52102929969`）结果不变（`verifier/` 自 `4a986fc` 未再改动）。静态审计 `kernel/src/main` 与 `patches/src/main`：第三方模组特判 0 处、`required: false` 0 处、空 catch 0 处。

重跑命令与对应 GitHub Actions 运行：

```bash
gh workflow run 09-loading-fixes.yml --ref task/09 -f mode=verify   # 52106749359 (9359443)
gh workflow run fast.yml --ref task/09                              # 52106749376 (9359443)
gh workflow run 05-forge-bootstrap.yml --ref task/09 -f criteria=4  # 52106769399 (9359443)
gh workflow run 07-mod-loading.yml --ref task/09 -f mode=c1-c4      # 52106756015 (9359443)
gh workflow run 07-mod-loading.yml --ref task/09 -f mode=c5         # 52106763137 (9359443)
gh workflow run 07-mod-loading.yml --ref task/09 -f mode=c6         # 52106750640 (9359443)
gh workflow run full.yml --ref task/09 -f suite=verifier            # 52102925770 (1efcd94)
gh workflow run 08-client-verifier.yml --ref task/09 -f mode=adversarial # 52102929969 (1efcd94)
```

## 1. Forge 自带注册项提前（D27）与删除 `FluidMixin`

- 复现与修前失败：`testmods/fabric-d27-repro`（`FabricD27ReproMod`）在 `onInitialize` 中调用 `Mob.createMobAttributes()` 注册自定义生物并查流体路径类型，进世界生成实体并观察 5 刻。修前运行 `52092999497`（`edd3378`）在基线通过、引擎侧按预期崩溃于 `NullPointerException: Registry Object not present: forge:swim_speed`。
- 修复：`BootstrapMixin` 在 `FireBlock.bootStrap()` 之前调用 `ArtynisForgeBootstrap.preRegisterForgeFluidTypes()`（防止 `Blocks.<clinit>` 期间 Lithium 等调用 `Fluid.getAdjacentBlockPathType()` 触发空 `FluidType`，`BuiltInRegistriesMixin` 保留幂等兜底），在 `GameData.vanillaSnapshot()` 之后且早于 Fabric `onInitialize()` 调用 `ArtynisForgeBootstrap.preRegisterForgeBuiltInRegistries()` 预注册 Forge 自带注册项。删除临时补丁 `patches/.../mixin/FluidMixin.java`。
- 验证：运行 `52106749359` 中 `d27` 基线与引擎双通过（初始化阶段 6 项 Forge 属性已就绪、`WATER`/`LAVA` 路径类型正常、实体存活 5 刻且属性引用身份不变），单点撤回预注册后引擎按预期重现 `Registry Object not present` 崩溃。任务 05 条件 4 注册表比对（`52106769399`）结果不变。

## 2. `net.minecraftforge.*` 类撞车（D28）

先盘点前 100 Fabric 模组（含 JiJ）与 1,745 个 Forge 原件类的重名与差异，核心样本 `forge-config-api-port` 8.0.3 共 21 个重名类（0 个 Fabric 独有类；`coroutil` 内嵌同 21 类，`creativecore` 有 3 重名 + 2 Fabric 独有 + 41 结构一致 EventBus 类）：

| 类别 | 类清单（21 个） | 相对 Forge 原件的差异 |
|---|---|---|
| 双来源实体（1） | `ModConfig` | 原件有 `ModContainer` 字段与 2 构造器、`fireEvent`；Fabric 侧有 `String modId` 字段与 2 构造器 |
| 双视图伴生（3） | `ConfigTracker`、`ConfigFileTypeHandler`、`ConfigFileTypeHandler$ConfigWatcher` | `ConfigTracker.configsByMod` 值类型不同（`ModConfig` 对 `Collection<ModConfig>`），Fabric 侧多出 `getConfigFileNames`、`loadTrackedConfig` 等 9 个方法 |
| 增量接口（1） | `ModConfig$Type` | Fabric 侧多实现 `StringRepresentable`（`class_3542`）及 `method_15434()` |
| 原件基线（16） | `ForgeConfigSpec` 及 13 个内部类、`IConfigSpec`、`ConfigFileTypeHandler$ConfigLoadingException` | 公共契约一致，Forge 原件多 3 个 `defineListAllowEmpty` 重载 |

- 修复：新增结构化字节码合并器 `ForgePackageCollisionMerger` 与调用方派发辅助 `ArtynisCollisionDispatch`（按成员与构造器结构合并，不出现模组名或固定类特判），在 `ArtynisPatchInstaller` 步骤 2.5 对所有重名 `net.minecraftforge.*` 类以原件为底补齐 Fabric 侧多出的接口、字段、构造器与伴生分派；附单元测试 `ForgePackageCollisionMergerTest`。
- 验证：`testmods/fabric-d28-repro`（`FabricD28ReproMod`）与 `forge-config-api-port`、两个 Forge 测试模组同装。运行 `52106749359` 中基线与引擎双通过（Fabric 侧 `COMMON`/`SERVER` 配置读取 `77`/`19` 及 `StringRepresentable` 均正常，Forge 侧 `configMultiplier=42` 与配置事件均正常）；修前等价态与单点撤回（清空 `ForgePackageCollisionMerger#merge`）在同次运行按预期在 `ModConfig.<init>` 抛 `NoSuchMethodError`（与任务 07 未合并前 `NR1`/`NR4` 崩溃一致）。

## 3. `Window.<init>`（D8）与建窗后渲染冲突

- 修复：按 D8 将 `Window#<init>`（`net/minecraft/class_1041#<init>`）从 `render_only_conflicts` 升格为生效冲突（`patches/conflicts.json` 生效冲突 127 -> 128，仅渲染冲突 14 -> 13；`patches/manifest.json` 替换方法 1,630 -> 1,629），保持原版 `GLFW.glfwCreateWindow` 调用，新增 `patches/.../mixin/WindowMixin.java` 在写 `Window.window` 字段后补回 `ImmediateWindowHandler.positionWindow(...)`。
- 验证：运行 `52106749359`（`window` 项）中，独立装 Fabric Sodium 与独立装 Fabric Embeddium 均成功创建 OpenGL 3.3 Mesa 窗口并完成 `ClientModLoader.begin()`，`window_mixin_failed=false`。
- 建窗后暴露的 D3 渲染冲突（按任务书仅记录，不在本任务修）：
  - Sodium 与 Embeddium 独立测试（及条件 5 `R2_embeddium`）均推进至 `SpriteContentsMixin`（`net/minecraft/class_7764#<init>`），因 Forge 为 `SpriteContents` 构造器增加 `ForgeTextureMetadata` 参数而注入失败。
  - 条件 5 `R1_sodium_stack`（14 渲染模组）在 `Hooks.startClient`（早于 `Window.<init>`）先暴露 `iris:MixinParticleEngine`（`class_702#method_3049`）与 `immediatelyfast:MixinDrawContext`（`class_332#method_51430`）。

## 4. 任务 07 的 4 类缺口、补修缺口与 30 个真实 Forge 模组重跑

- 4 类缺口最小复现修前在 `52098067027`（`2fa04dc`，`Fast Check` 单元测试）失败 4/12。修复后 4 类及单点撤回全部通过（`52106749376`、`52106749359`），工作流 `.github/workflows/09-loading-fixes.yml` 已接入 `push` 与 `pull_request` 常规检查：
  - 4a Multi-Release JAR：`ForgeModRemapper` 保留 `META-INF/versions/<N>/` 条目路径前缀，消除重复条目 `ZipException`；撤回后重现 `duplicate entry`。
  - 4b 无 refmap 父接口 SRG 方法：`SrgToIntermediaryMapper` 增加 SRG 索引及未混淆官方名回退（如 `m_6299_ -> getBuffer`、`m_6411_ -> accept`）；撤回后解析失败。
  - 4c Mixin 目标描述符空格：`MixinRemapper` 规范化成员描述符空白并处理带空格目标；撤回后 ASM `Type.getType` 崩溃。
  - 4d Forge 合成 lambda 编号：`SyntheticLambdaResolver` 匹配 `artynis$forge$` 前缀及原版 `InvokeDynamic` 句柄（实测 `MinecraftServer#lambda$reloadResources$25 -> method_29437`）；撤回后匹配失败。
- 重跑 30 模组过程中由 `moonlight` 暴露并按要求补修 2 类通用加载缺口：
  1. `MixinRemapper` refmap 键空白规范化（`d450525`）：Mixin 注解引用含多余空格而 refmap 键无空格时，将注解引用改写为规范键并在重映射 refmap 输出别名，解决 `sponge-mixin 0.17.5` 精确键查找失败（`FireBlockMixin`）。
  2. D17 `RuntimeDistCleaner`（`9359443`）：在 `FmlBytecodeTransforms` 按当前 `Dist` 调用 Forge 原件 `RuntimeDistCleaner` 剥离对端 `@OnlyIn` 成员并按 `Dist` 隔离模组重映射缓存，解决专服校验公共发包类触发对端客户端类 `NoClassDefFoundError`（`ModMessages`）；附单元测试。
- 30 个真实 Forge 模组重跑（`52106750640`）：真 Forge **30/30**，Fabric + Artynis **29/30**（较任务 07 新增通过 5 个：`immediatelyfast`、`jei`、`entitytexturefeatures`、`chat-heads`、`moonlight`）。
- 唯一仍失败（1/30）：`oculus`（第 29 位，客户端），已通过 4c 空格目标，失败于其 Forge 依赖 `embeddium` 的 `embeddium.mixins.json:WindowMixin`（`CONFLICT_METHOD`，在 `Window.<init>` 重定向 `ImmediateWindowHandler.setupMinecraftWindow`）。根因与第 3 项为 Fabric Sodium/Embeddium 保留原版 `glfwCreateWindow` 的 D8 冲突互斥，属 D3 渲染模组范围。

## 5. 真实化检查与条件 5 非渲染组结果

- 检查修正：`tools/verify_task07_c5_top100_worldrun.py` 删除 `known_structural_classes` 白名单；从清单移除基线自身即崩的 `optigui`（`NR1`，原版 Fabric 上 Kotlin 反射崩溃）与 `veinminer`（`NR2`，classfile 65 / Java 21 无法在 JDK 17 运行），使 `NR1`、`NR2` 真正进入对拍。`ArtynisPatchInstaller` 记录 `installFailure` 避免失败重试时把自身 jar 误报成 `FORGE_API_SHADOWED`；`kernel/src/main/java` 中 18 处空 catch 全部补写 `LOGGER.debug`。
- 移除 `veinminer` 后 `NR2` 暴露 `IForgeBlockState.getAppearance` 与 `FabricBlockState.getAppearance` 默认方法冲突（`IncompatibleClassChangeError`）。全量扫描 80 个 Forge 接口化原版类与 21 个 Fabric API 接口化原版类，确认精确同描述符默认方法冲突仅 `Block#getAppearance`（`class_2248`）与 `BlockState#getAppearance`（`class_2680`）两处；新增 `BlockAppearanceMixin` 与 `BlockStateAppearanceMixin` 消解并在 `FabricD27ReproMod` 中验证。
- 条件 5 重跑结果（`52106763137`，1,200 刻，`baseline_already_failed=0`，`new_failures_non_render=0`）：

| 分组 | 结果 | 新增错误数 | 原因说明 |
|---|---|---|---|
| `NR2`、`NR3`、`NR4`、`NR5`、`SRV_server_mixins`（5 组） | 全部 `BOTH_PASSED` | 0 | 无新增错误 |
| `NR1`（客户端） | `BOTH_PASSED` | 279（非致命） | 242 条双端模组 `supplementaries` 数据包（7 进度 + 235 配方）含 Forge 条件 `supplementaries:flag` 被 Forge `CraftingHelper` 严格解析；3 条 `sign_post` 配方触发数组原料校验；22 条 `supplementaries` 方块模型含未注册的 Forge `"loader"`；12 条 `adorn:blocks/cobblemon/*` 战利品表受未手写的 Fabric `resource-conditions` 冲突影响 |
| `NR6`（客户端） | `BOTH_PASSED` | 9（非致命） | Fabric 模组以空路径 `""` 调用 `listResources`，上游 Forge `PathPackResources#listResources` 调用 `FileUtil.decomposePath("")` 记 `Invalid path ''` |
| `R1_sodium_stack`、`R2_embeddium`（渲染组） | `NEW_FAILURE` | 7 / 3 | `RENDER_MOD_D3`，具体冲突见第 3 节 |

## 6. `RecordingPacketListener` 与回归验证

- `verifier/harness/.../RecordingPacketListener.java` 改用双端一致的协议编号 `<PROTOCOL>:S2C:<id>`（包束记 `PLAY:S2C:BUNDLE`，未注册包记 `CUSTOM:<类简单名>`），不依赖运行时混淆类名且区分包种类。
- 任务 07 条件 1–4（`52106756015`）：条件 1、2、4 全部通过；条件 3 对比干净真 Forge 通过 8/10（仅 `s02`、`s04` 对应 `conflicts.json` 未手写冲突方法），对比换回该 2 方法的真 Forge 原始结果直接通过 **10/10**（`verifier_namespace_bug_scenarios=[]`，改写 0 次）。
- 回归基线不变：`full.yml`（`52102925770`）随机抽查 100/100、确定性 20/20、补丁撤回 42/42（2 不可观测、0 误标）、改坏 36/36（0 误标）；任务 08 客户端改坏（`52102929969`）可抓 37/37（共 38 项，1 不可观测、0 误标）。
