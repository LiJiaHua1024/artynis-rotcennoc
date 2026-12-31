# 任务 33：内核冻结前审查第二轮（`errors` 出错处理）

## 结论与数字

在 `task/33-errors` 分支审查 `kernel/src/main/java` 全部 73 个类（含第一轮修复代码），确认并修复 **6 项**内核出错处理缺陷：

- 缺陷复现与修复验证：未改 `kernel/src/main/` 的复现提交 `3cd78c6` 上，`T33ErrorsKernelTest` 9 项测试中 6 项缺陷复现全部失败、3 项无问题路径检查通过（`33-errors.yml` run `52907077681`，`fast.yml` run `52907077719`）。不改测试代码提交修复 `31223e9`、`3294f29` 后，内核单测 109 项中 107 项通过、2 项任务 32 既有 `@Disabled` 跳过，7 项真 Forge 对拍游戏内异常探针与无 FRAPI 回归全部通过，发布包禁入扫描 `forbidden_count=0`（`33-errors.yml` run `52908359065`，`fast.yml` run `52908359063`）。
- 任务 07 条件 1–5 回归（修复提交 `3294f29` 对比 `main` 基线 `aa15430` run `52891108068`）：条件 1、2、4 全部通过（run `52909466192`）；条件 3 干净真 Forge `48/50`、撤回对比 `48/50`（仅 2 项 D31 既有项 `s12b_registry_codecs`、`s15b_structures_fix`，`unexplained_scenarios=[]`，50 个场景结论逐项与 `main` 一致）；条件 5（run `52909471132`，`max-parallel: 2`）9 组中 7 组 `BOTH_PASSED`，2 组既有失败与 `main` 完全一致（`NR3` 为任务 32 已知 `class_2404.getFluid() is null`，`R2_embeddium` 为 D3 已知 `ModelQuadFacing.ordinal() facing is null`），非渲染未忽略额外错误唯一数 `3`（`main` 为 `3`），**新增失败 0**。
- 没测：Windows 有桌面环境的客户端进世界没测。

重跑命令：

- 缺陷与无问题路径验证：`gh workflow run 33-errors.yml --ref task/33-errors -f mode=errors`
- 任务 07 条件 1–4：`gh workflow run 33-errors.yml --ref task/33-errors -f mode=task07-c1-c4`
- 任务 07 条件 5：`gh workflow run 33-errors.yml --ref task/33-errors -f mode=task07-c5`

## 确认缺陷清单

| 编号 | 位置与根因 | 复现测试（`T33ErrorsKernelTest`） | 失败运行号 | 修复提交 | 通过运行号 |
|---|---|---|---|---|---|
| D1 | `ArtynisMixinErrorHandler`：`classifyFailure` 遇到含 `->@Inject::handler` 前缀的 Sponge Mixin 报错时提前返回伪提示 `Inject#handler` 并把 `CONFLICT_METHOD` 误判为 `OTHER`、污染 `targetClass="Inject"` 导致单方法回退升级为整类回退；`installTransformerWrapper` 跳过 `Proxy` 包装、回退重置 `ClassNode` 仅复制 7/24 个字段残留半成品注解与嵌套类状态，且回退重试成功后仍保留虚假 `MIXIN_FAILURE` 记录 | `t33_errors_d1_mixinErrorHandlerMultiTokenReactiveResetAndSuppression` | `52907077681` / `52907077719` | `31223e9` | `52908359065` / `52908359063` |
| D2 | `FrapiClientModelHelper.getSingleForgeRenderLayerOrNull`：第一轮把可选句柄 `mItemBlockRenderTypesGetLayers` 允许置 `null`，但调用处仍对 `mItemBlockRenderTypesGetLayers == null` 抛 `IllegalStateException` 而非按注释返回 `null` | `t33_errors_d2_frapiSingleRenderLayerReturnsNullWhenOptionalHandleAbsent` | `52907077681` / `52907077719` | `31223e9` | `52908359065` / `52908359063` |
| D3 | `ForgeModDiscoverer`：`inspectJar`、`buildNonModEntry`、`tryCreateModFile`（`ZipSecureJar.from` 在 `try` 外）及 `extractAndSelectJarInJar`/`readJarJarEntries` 未隔离损坏 zip 或缺 `path`/非法 JSON 的 JarJar 元数据，直接在 Mixin 前崩溃而非记入 `brokenFiles`（`fml.modloading.brokenfile`） | `t33_errors_d3_forgeModDiscovererIsolatesCorruptJarsAndMalformedJarJarMetadata` | `52907077681` / `52907077719` | `31223e9`、`3294f29` | `52908359065` / `52908359063` |
| D4 | `CompatDescriptor` / `CompatRuleEngine` / `CompatManager`：`CompatDescriptor.parse` 未校验 `annotation`/`convert_to`、`At.Shift`、`Constant.Condition` 合法枚举，把坏包拖到 `commitStashedRetargets` 阶段连带中断兄弟适配包；`materializeIsolatedCompatMixinJar` 对损坏 JSON 仅打 `DEBUG` 写入坏字节，遇缺失配置返回 `null` 静默丢弃重名适配包的 Mixin | `t33_errors_d4_compatDescriptorValidatesInjectorEnumsAndIsolatesCollidingMixins` | `52907077681` / `52907077719` | `31223e9` | `52908359065` / `52908359063` |
| D5 | `ArtynisPatchInstaller.registerExternalModMixins`：声明的 `MixinConnector` 类未实现 `IMixinConnector` 时无 `else` 分支，静默忽略而非抛 `IllegalArgumentException` 暴露配置错误 | `t33_errors_d5_externalMixinConnectorRejectsNonConnectorClass` | `52907077681` / `52907077719` | `31223e9` | `52908359065` / `52908359063` |
| D6 | `ForgeCoreModRunner.transformSrgClass`：对比真 Forge `coremods-5.2.4` `CoreModBaseTransformer#transform` 字节码，缺少 `catch (Exception)` 隔离与 `CoreModTracker.clear()`，单个 coremod 脚本抛异常会中止后续 coremod 和整个类加载，且丢弃了脚本返回的替换 `ClassNode`/`MethodNode`/`FieldNode` | `t33_errors_d6_forgeCoreModRunnerIsolatesTransformerExceptionsAndAppliesReturnedNodes` | `52907077681` / `52907077719` | `31223e9` | `52908359065` / `52908359063` |

## 任务 07 条件 1–5 原始产物核对

| 条件 | `main`（run `52891108068`） | `task/33-errors`（`3294f29`） | 新增失败 |
|---|---|---|---|
| 条件 1、2、4 | `passed=true`（3 项全过） | `passed=true`（run `52909466192`，服务端冷/热缓存与客户端对拍全过） | 0 |
| 条件 3 | 干净真 Forge `48/50`，撤回对比 `48/50`，未解释 `0` | 干净真 Forge `48/50`，撤回对比 `48/50`，未解释 `0`（run `52909466192`，50 场景逐项一致） | 0 |
| 条件 5 | `7/9` `BOTH_PASSED`，既有失败 `NR3`、`R2_embeddium`，未忽略额外错误唯一数 `3` | `7/9` `BOTH_PASSED`，既有失败 `NR3`、`R2_embeddium`，未忽略额外错误唯一数 `3`（run `52909471132`） | 0 |

## 已审查无问题的出错处理路径与验证手段

- `ModStateManager` 与 `FMLModContainer.onEventFailed`：反编译真 Forge 47.4.32 `fmlcore` / `javafmllanguage` 字节码核对，生命周期异常由 `EventBus` 回调记录 `ERROR` 而不中断无异常容器，与真 Forge 一致。
- `ArtynisD32Bridge`：反编译原版 `PathPackResources.listPath` 字节码核对 `listForgeNamespaceRoot` 的 `IOException` 日志处理一致；嵌套 `enterFabricDataScope`/`exitFabricDataScope` 异常恢复由 `t33_errors_clean_jarVersionLookupAndD32ScopeRecoverWithoutLeakingState` 实测通过。
- `JarVersionLookupHandler`：缺失 `Package` 时回退 `Optional.empty()` 不崩溃，由上述 `t33_errors_clean_*` 单测实测通过。
- `CacheStamp.matches` 与 `ZipSecureJar.from`：缓存指纹缺失/篡改拒绝与损坏 jar 抛出 `RuntimeException`，由 `t33_errors_clean_cacheStampAndZipSecureJarRejectTamperingAndMissingEntries` 实测通过。
- `ArtynisLootBridge` 与 `AccessTransformerApplier`：缺失目标方法时快速抛 `IllegalStateException` 且不锁死坏句柄，AT 未命中成员安全跳过其余生效，由 `t33_errors_clean_lootBridgeAndAccessTransformerExposeOrIsolateCleanly` 实测通过。
- `ArtynisAdaptRuntime.bindOperation`、`ArtynisReflectionBridge.forName`、`ArtynisFrapiBridge`（`ITEM_BYPASS` `ThreadLocal` 清理与反射异常解包）、`ArtynisForgeBootstrap.runWithLootResourceManager`（`ThreadLocal` 清理）、`PlayerCacheProvisioner.verifyManifest`、`CompatHooks.register`、`ForgeModRemapper.remapJar`：由 `T26ErrorsKernelTest`（9/9 通过）及游戏内 `verify_task26_errors.py --include-nofrapi`（7 项异常类与消息和真 Forge 逐项一致、无 FRAPI 客户端/服务端进世界通过，run `52908359065`）实测通过。
