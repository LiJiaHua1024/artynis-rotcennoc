# 任务 33 冻结前第二轮审查报告：多线程（threading）

## 结论与数字

- 分支：`task/33-threading`（起点 `75541b09`，对比 `main` 代码基线 `aa154301`）。
- 审查范围：`kernel/src/main/java` 全部 73 个源文件（含第一轮审查合入的修复代码），并反汇编核对 `asm-9.10.1`、`sponge-mixin-0.17.5+mixin.0.8.7`、`fmlloader/fmlcore-47.4.32` 字节码。
- 发现并修复 5 个真实多线程缺陷（`D1`–`D5`），新增 9 个多线程测试（`T33ThreadingFreezeReviewTest`：5 个缺陷复现 + 4 组已核查路径并发压测）：
  - 失败复现（未改 `kernel/src/main`）：提交 `6fac7776108ba2e8ecb186e8144fa88dd45b530c`，Actions 运行 `52905188219` 中 `D1`–`D5` 共 5 项失败、`C1`–`C4` 共 4 项通过。
  - 修复验证（未删改测试）：提交 `434a540cb43662df2c586ba1e00dde3c30fb3b36`，Actions 运行 `52905917913` 全部 14 个内核测试套件 `109/109` 通过（`T33ThreadingFreezeReviewTest` `9/9`、`KernelThreadingReviewTest` `12/12`），`Fast Check` 运行 `52905917919` 通过。
- 任务 07 条件 1–5 回归对比（对比 `main` 基线运行 `52891108068`，同时运行游戏任务数不超过 4）：0 新增失败。
  - 条件 1、2、4（运行 `52906099348`）：C1 冷启动/热缓存服务端与客户端进世界通过，C2 双端注册表一致通过，C4 Mixin 诊断分类通过（与 `main` 一致）。
  - 条件 3（运行 `52906099348`）：对拍场景 `48/50` 通过，仅 2 个 D31 Fabric 优先场景（`s12b_registry_codecs`、`s15b_structures_fix`）差异，`unexplained_scenarios` 为 0（与 `main` `48/50` 一致）。
  - 条件 5（运行 `52907659888`，前 100 模组 5 分片 1200 刻）：`7/9` 组 `BOTH_PASSED`（`NR1`、`NR2`、`NR4`、`NR5`、`NR6`、`R1_sodium_stack`、`SRV_server_mixins`）；失败项仅 `main` 既有的 `NR3`（任务 32 液体方块 NPE）与 `R2_embeddium`（D3 渲染模组），新增失败 0。
- 未测项：Windows 有桌面环境客户端实机画面渲染没测。

## 重跑命令

```bash
gh workflow run 33-threading.yml --ref task/33-threading -f mode=unit
gh workflow run 33-threading.yml --ref task/33-threading -f mode=task07-c1-c4
gh workflow run 33-threading.yml --ref task/33-threading -f mode=task07-c5
./gradlew --no-daemon :kernel:test --tests "*T33ThreadingFreezeReviewTest*" --tests "*KernelThreadingReviewTest*"
```

## 确认的缺陷与证据链

| 编号 | 位置 | 并发缺陷根因与修复摘要 | 复现测试 | 失败运行号 | 修复提交 | 通过运行号 |
|---|---|---|---|---|---|---|
| D1 | `SyntheticLambdaResolver` L54-55, L347-402 | `forgeCache`/`targetCache` 跨线程共享 `ClassNode`；`collectRemappedMemberRefs` 对共享 `MethodNode` 调 `ClassRemapper` `accept`，并发写非 `volatile` `LabelNode.value` 与 `Label.info` 导致目标 `InsnList` 串接截断并误配合成方法。改为发布前预热 `instructions.toArray()` 并只读遍历映射指令引用。 | `t33_threading_d1_syntheticLambdaResolverConcurrentAcceptCorruptsSharedLabels` | `52905188219` | `434a540c` | `52905917913` |
| D2 | `ArtynisFmlBootstrap` L230-301 | `LazyOnDemandScanFuture` 未重写 `join()`/`getNow()` 导致调用方永久挂起或漏扫；`ModFile.setScanResult` 先置空 `futureScanResult` 再写扫描结果存在并发读空窗口；`startBackgroundScan()` 对已按需扫描的 `ModFile` 重复异步执行 `compileContent()`。补齐重写、增加 `releaseFence` 安全发布并按三态移交避免重扫。 | `t33_threading_d2_lazyOnDemandScanFutureJoinAndBackgroundRescanRace` | `52905188219` | `434a540c` | `52905917913` |
| D3 | `MixinAutoAdapter` L44, L56, L88-107, L285-442, L1571-1580 | `inBatchPass` 无锁提前丢弃并发到达的 `REACTIVE` 退回通知且固定 4 轮上限截断级联对账，导致已退回原版方法上残留指向已消失 Forge 调用点的适配字节码；`vanillaNodes` 未预热 `InsnList.cache`。改为在 `stateLock` 下维护 `activeBatchDepth`/`pendingExternalReconcile` 循环排空对账并预热指令缓存。 | `t33_threading_d3_mixinAutoAdapterConcurrentBatchPassDropsReactiveFallbackReconcile` | `52905188219` | `434a540c` | `52905917913` |
| D4 | `ArtynisMixinErrorHandler` L153-243；`ArtynisPatchInstaller` L558-582, L1044；`MixinAutoAdapter` L117, L192-270；`VanillaFallbackManager` L113, L187, L375, L761 | 第一轮代理仅在 `transformClass*` 锁 `original`，`reload`/`audit`/`computeFramesForClass` 及内核多处反射清理非同步 `ClassInfo.cache` 与 `Locals.calculatedLocalVariables` `HashMap` 未持同一把锁。公开 `resolveMixinMonitor()` 解包底层转换器锁，按 `ArtynisPatchInstaller.class -> MixinMonitor -> VanillaFallbackManager -> MixinAutoAdapter.stateLock` 无环锁序统一互斥。 | `t33_threading_d4_mixinTransformerWrapperAndCacheEvictionLackUnifiedMonitor` | `52905188219` | `434a540c` | `52905917913` |
| D5 | `CompatManager` L708-724；`ArtynisPatchInstaller` L1231-1243；`PlayerCacheProvisioner` L368-410；`ArtynisForgeBootstrap` L619 | 隔离兼容 Mixin jar、D28 合并 jar 与缓存下载并发共用固定 `.tmp`/`.part` 临时文件名，争用时触发 `NoSuchFileException` 或文件覆盖；数据包注册表同步缺少方法级互斥。统一改用 `CacheStamp.createTempSibling` + `moveAtomically` + `finally` 清理，并为 `syncDataPackRegistriesWithFabric` 加 `synchronized`。 | `t33_threading_d5_fixedTempSiblingCollisionsInCompatD28AndCacheDownload` | `52905188219` | `434a540c` | `52905917913` |

## 查过无问题的路径与核查手段

1. **`ArtynisCollisionDispatch` 动态注册与 `@MixinMerged` 栈回溯（`t33_threading_clean_c1`）**：核对 OpenJDK 17 `ConcurrentHashMap` 桶锁与 `ReservationNode` 顺序，确认 `computeIfAbsent` 与 `register*` 后的 `clear()` 不产生脏缓存驻留；用 8 线程×150 轮并发穿插 `registerForgeCodeSource` 与 Forge/Fabric `@MixinMerged` 调用分类压测通过。
2. **`ArtynisReflectionBridge` 与 `ArtynisD32Bridge` 线程局部作用域（`t33_threading_clean_c2`）**：核查 `volatile` 映射引用发布与 `ThreadLocal<int[]>` 深度计数及归零 `remove()`；用 10 线程×250 轮并发反射/MethodHandle 映射及嵌套 `enter/exitFabricDataScope` 压测，0 跨线程污染。
3. **`CacheStamp` 与字节码转换器无共享状态核查（`t33_threading_clean_c3`）**：8 线程×30 轮并发执行指纹缓存、原子写校验、`FmlBytecodeTransforms`、`EventSubclassApplier` 与 `SafeClassWriter` 帧计算压测通过。
4. **第一轮已修并发路径复核（`t33_threading_clean_c4` + `KernelThreadingReviewTest`）**：对 `SrgToIntermediaryMapper`、`JarVersionLookupHandler`、`CompatHooks`、`ArtynisAdaptRuntime`、`ModStateManager`、`LanguageLoadingProvider` 及 `GameTransformer` `ConcurrentHashMap` 做 10 线程×120 轮联合争用压测，全部通过。
5. **引导期单线程封闭类核查**：字节码与调用链核实 `PatchEngine`、`ForgeCoreModRunner`、`ForgeModRemapper`、`ForgePackageCollisionMerger` 仅在 `ArtynisPatchInstaller.installOnce` 类锁保护的单次初始化窗口内使用局部集合，不暴露给并发类加载线程。
