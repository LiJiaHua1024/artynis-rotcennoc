# 任务 33 第二轮冻结前审查报告：初始化时机（`init`）

## 结论与数字

- 审查范围：`kernel/` 全部启动与生命周期路径（含第一轮任务 26 合入的修复代码），排除任务 32 已知的 3 项缺陷。
- 发现并修复确认缺陷 **4 个**（`INIT-R2-1` 至 `INIT-R2-4`）：修复前复现提交 `fa05e65` 在 Actions 运行 `52914717602`（含服务端与 Xvfb 客户端端到端）及 `52914717750`（Fast Check）上 4 项全部失败；内核修复提交 `f275e2f`、`b6624d4`、`78520ec` 后，复现运行 `52926390686`（JUnit `104/104` 通过，端到端 `all_passed=true`）与 Fast Check `52926390746` 全部通过。测试永久保留，修复提交未改动任何测试或验证脚本。
- 任务 07 回归核对（基于 `78520ec` 下载原始产物对比 `main` 基线运行 `52891108068`）：条件 1–4 运行 `52926482552` 全部通过（C1 冷热缓存与客户端通过、C2 双端一致、C3 `48/50` 且 `0` 未解释差异、C4 `5/5`）；条件 5（前 100 模组进世界 1200 tick，并发上限 `3 <= 4`）运行 `52926487119` 共 `7/9` 组 `BOTH_PASSED`，仅有的 2 组失败（`NR3` 额外错误 3 条、`R2_embeddium` 额外错误 4 类 7 条）与 `main` 基线逐组逐条一致，**新增失败 0 组、新增未忽略错误 0 条**。
- 另核查无缺陷初始化路径 **5 条**（`C1`–`C5`），均通过字节码核验与 JUnit 或双端实际启动探针验证；Windows 有桌面客户端进世界没测（远程 Linux Xvfb 已测）。

## 重跑方法

- 缺陷复现与无缺陷路径检查（Actions）：`gh workflow run 33-init-review.yml --ref task/33-init -f mode=repros`
- 任务 07 条件 1–4 / 条件 5（Actions）：`gh workflow run 33-init-review.yml --ref task/33-init -f mode=task07-c1-c4`；`gh workflow run 33-init-review.yml --ref task/33-init -f mode=task07-c5`
- 单项命令：`./gradlew :kernel:test --tests "*Task33InitTimingTest*"`；`uv run --project tools python tools/verify_task33_init.py`

## 确认缺陷清单

| 编号 | 位置 | 失败运行号（`fa05e65`） | 修复提交 | 通过运行号（`78520ec`） |
|---|---|---|---|---|
| `INIT-R2-1` | `ArtynisPatchInstaller`、`ArtynisMixinErrorHandler`、`MixinAutoAdapter`、`BridgeEmitter`、`Rule3DelegateAndOverload` | `52914717602` | `f275e2f`、`b6624d4`、`78520ec` | `52926390686`、`52926487119` |
| `INIT-R2-2` | `CompatManager` | `52914717602`、`52914717750` | `f275e2f` | `52926390686`、`52926390746` |
| `INIT-R2-3` | `ArtynisFmlBootstrap` | `52914717602`、`52914717750` | `f275e2f` | `52926390686`、`52926390746` |
| `INIT-R2-4` | `CompatRuleEngine`、`ArtynisCompatRetargeted`、`MixinAutoAdapter` | `52914717602`、`52914717750` | `f275e2f` | `52926390686`、`52926390746` |

1. **`INIT-R2-1`（晚于 `ArtynisPreLaunch` 注册或 `IMixinConfigPlugin.getMixins()` 动态注入的 Mixin 配置漏过自动适配，及 `artynis-compat:*` 过滤与重入安全）**：原代码仅在 `ArtynisPreLaunch.onPreLaunch()` 调一次 `adaptLateFabricMixins()`，导致排序在其后的 `PreLaunchEntrypoint` 注册的配置直接落入被动回退并撤掉 Forge 补丁（`52914717602` 中 `PumpkinBlock#use` 回退原版，丢失 `ToolActions.SHEARS_CARVE`），且 `isInternalOrForgeConfig` 未排除 `artynis-compat:*`。`f275e2f` 在 Mixin `select` 前置入口挂入增量适配并排除 `compat` 配置；随后条件 5 的 `NR6` 组首次适配晚注册配置时暴露两处连锁缺陷：`52916701119` 中插件选类触发类加载重入 `MixinProcessor.selectConfigs()` 抛 `ConcurrentModificationException`（`b6624d4` 补齐 `MixinProcessor.lock` 重入锁与 `couldTransformClass`/`generateClass` 入口覆盖），`52922508132` 中 `BridgeEmitter.demoteOriginalToUniqueHelper` 改名重载处理器后未同步改写同 Mixin 类内调用指令且 `Rule3` 对已有委托重载的 `require=0` 注入重复改挂抛 `NoSuchMethodError`（`78520ec` 同步改写类内 `MethodInsnNode`/`InvokeDynamicInsnNode` 引用并跳过重复委托改挂）。
2. **`INIT-R2-2`（`CompatManager` 未拦截 `CompatAdapter.register(ctx)` 结束至阶段 3 完成之间的越界注册）**：第一轮 `INIT-5` 仅检查阶段 3 末尾置位的 `postForgeRemapCompleted`，而 `extraKeepVanillas` 在阶段 1a 末尾已一次性排空，阶段 1b–3 期间延迟调用 `keepMethodVanilla`/`keepFieldVanilla` 会被静默丢弃、调用 `registerClassTransformer` 会中途篡改 `registeredTransformers`。`f275e2f` 改为严格限定 `inAdapterRegister && !postForgeRemapCompleted`，并对变换器列表快照遍历；复现测试为 `Task33InitTimingTest#t33InitDefect2CompatPostRegisterPhaseBoundaryEnforced`。
3. **`INIT-R2-3`（Fabric `ModInitializer` / `ClientModInitializer` 阶段 `ModList.get()` 为 `null`）**：`ArtynisFmlBootstrap.finalizeWithModFiles` 在 `onLoad` 阶段只发布了 `LoadingModList`，未初始化 `ModList`，直到全部 Fabric 入口跑完后的 `ModLoader.gatherAndInitializeMods()` 才赋值，导致 Fabric 模组初始化期触发 `CraftingHelper.getCondition`（`ModLoadedCondition`）或 `ForgeVersion.getStatus()` 直接抛 `NullPointerException`。`f275e2f` 在 `finalizeWithModFiles` 中用轻量占位容器预置 `ModList.of(...)`，并在 Forge 构造阶段由真实 `FMLModContainer` 完整接管；经 JUnit 与双端 `tools/verify_task33_init.py` 验证。
4. **`INIT-R2-4`（后续 `MixinAutoAdapter` 增量扫描覆盖已提交的 D30 `retarget_injection` 规则）**：`CompatRuleEngine` 在步骤 5.6 写回靶向 Forge 字节码的注入注解后未留字节码标记，后续 `PreLaunch` 增量适配扫描按原版字节码重新计算 `RETURN` 序号并篡改（`ordinal 0 -> 1`）。`f275e2f` 新增类文件不可见标记注解 `@ArtynisCompatRetargeted` 并在 `MixinAutoAdapter` 中跳过已标记方法；复现测试为 `Task33InitTimingTest#t33InitDefect4LateAutoAdaptPreservesCommittedCompatRetarget`。

## 任务 07 条件 1–5 原始产物核对

- **条件 1–4（运行 `52926482552`，对比 `main` `52891108068`）**：C1 未改 jar 测试模组服务端冷启动、热缓存命中、客户端均通过；C2 真 Forge 与本层服务端、客户端输出相等；C3 对净 Forge `48/50`（`s12b_registry_codecs`、`s15b_structures_fix` 属 D31 已知项）、对撤回 Forge `48/50`（生效冲突方法被撤回 `0`）；C4 错误对拍 `5/5` 通过。与 `main` 完全一致。
- **条件 5（运行 `52926487119`，对比 `main` `52891108068`）**：`NR1`、`NR2`、`NR4`、`NR5`、`NR6`、`R1_sodium_stack`、`SRV_server_mixins` 共 `7/9` 组均为 `BOTH_PASSED` 且未忽略额外错误均为 `0`（其中 `NR6` 客户端进世界跑满 `1209` tick）；失败组仅 `NR3`（`Block.getFluid()` 空指针，属任务 32 已知项，额外错误 `3` 条）与 `R2_embeddium`（D3 渲染项 `ModelQuadFacing` 空指针，额外错误 `4` 类 `7` 条），与 `main` 完全一致，新增失败 `0`。

## 已核查无缺陷路径与验证手段

- **`C1` `ArtynisBootstrapLanguageAdapter` 队列置顶**：`FrontingMixinConfigSet` 在任意 `Mixins.addConfiguration` 顺序下始终将 `artynis_rotcennoc.mixins.json` 保持在首位；JUnit `t33InitCleanC1BootstrapLanguageAdapterFrontsConfigQueue`（运行 `52926390686`）实测混排注册与遍历顺序通过。
- **`C2` TOML 加载前提前读取 `ForgeConfigSpec`**：反编译核验 `ForgeConfigSpec$ConfigValue.get()` 在 `FMLEnvironment.production == true` 且 `spec.isLoaded() == false` 时安全回退 `defaultSupplier.get()`；双端 `ModInitializer` 实测提前读取 `ForgeConfig.SERVER` 8 个配置项均返回默认值无异常（运行 `52926390686`）。
- **`C3` 原版快照锁定与活跃注册表解锁时序**：双端 `ModInitializer` 反射核验 `RegistryManager.VANILLA` 的 `ForgeRegistry#isLocked()` 为 `true`，同时 `BuiltInRegistries` 的 `NamespacedWrapper.locked` 为 `false`，Fabric 注册物品在 Forge `FMLCommonSetupEvent` 中可由 `ForgeRegistries.ITEMS` 查到（运行 `52926390686`）。
- **`C4` 客户端 `BuiltInRegistries.freeze()` 延迟至 Forge 模组加载完成之后**：Xvfb `KnotClient` 端到端启动核验 `Minecraft.<init>` 期间推迟冻结、`ClientModLoader.completeModLoading()` 完成后执行冻结且保留 Forge 按键绑定（运行 `52926390686`）。
- **`C5` `FMLLoader` 两阶段 SRG 映射表激活与 `LazyOnDemandScanFuture` 按需同步扫描**：核验 coremod 阶段保持空表防双重映射、`PatchEngine` 后激活供 `ObfuscationReflectionHelper` 使用，以及 `ModFile.getScanResult()` 同步触发保底；`Task26InitTimingTest` `4/4` 在运行 `52926390686` 中全部通过。
