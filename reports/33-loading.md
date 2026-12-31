# 任务 33 冻结前审查第二轮：类加载顺序（loading）

## 结论与数字

审查 `kernel/` 类加载顺序路径，共确认并修复 **6 个真实缺陷**（`T33-LOADING-1` 至 `T33-LOADING-6`），动态核验通过 **6 条无缺陷路径**。全部复现测试与运行期探针已永久保留在 `T33LoadingFreezeReviewTest`（9/9 通过）与 `tools/verify_t33_loading_runtime.py`（4/4 `KnotServer` 探针通过），`KernelLoadingOrderTest` 9/9 通过，最新内核修复提交 `f95c7a3` 上门禁工作流通过（运行 `52929083163`，`Fast Check` `52929083103`）。任务书列明归属任务 32 的 3 类已知缺陷未重复申报；`kernel/` 主代码不含任何第三方模组 ID、类名或路径判断。

基于下载的原始产物对比 `task/33-loading`（`f95c7a3`）与 `main`（`75541b0`）的任务 07 条件 1–5：**新增失败 0 项**，工作流同时运行的游戏任务上限为 3（`c5-top100` `max-parallel: 3`，不超过 4 个）。Windows 有桌面客户端进世界在远程模式下没测。

- 条件 1–4（分支运行 `52929607350` vs `main` 运行 `52912892330`）：C1 `3/3` 通过（服务端冷启动、热缓存命中、客户端），C2 双端 `2/2` 通过，C3 真 Forge `48/50`（仅 D31 优先 Fabric 的 `s12b_registry_codecs`、`s15b_structures_fix` 差异，`unexplained_scenarios: []`），C4 破坏性探针 `5/5` 全拦截，两边结果完全一致。
- 条件 5 下载量前 100 模组进世界（分支运行 `52931085937` vs `main` 运行 `52916589801`）：9 组中 **7 组 `BOTH_PASSED`**（`NR1`、`NR2`、`NR4`、`NR5`、`NR6`、`R1_sodium_stack`、`SRV_server_mixins`），仅 `NR3`（任务 32 已知 `LiquidBlock.getFluid() is null`）与 `R2_embeddium`（已知 D3 `ModelQuadFacing.ordinal()`）维持既有失败；非渲染未忽略额外错误唯一数 `3/3`（与 `main` 的 `3/3` 完全一致），新增失败 `0`。

## 重跑命令

- 单元测试与 4 个 `KnotServer` 类加载顺序探针：`gh workflow run 33-loading.yml --ref task/33-loading -f mode=loading-checks`（等价执行 `./gradlew --no-daemon :kernel:test --tests "*T33Loading*" --tests "*KernelLoadingOrder*"` 与 `uv run --project tools python tools/verify_t33_loading_runtime.py`）。
- 任务 07 条件 1–4 对拍：`gh workflow run 33-loading.yml --ref task/33-loading -f mode=task07-c1-c4`（加 `-f target_ref=75541b0` 重跑 `main` 基线）。
- 任务 07 条件 5 前 100 模组对拍：`gh workflow run 33-loading.yml --ref task/33-loading -f mode=task07-c5`（加 `-f target_ref=75541b0` 重跑 `main` 基线）。

## 确认并修复的缺陷

| 编号 | 位置 | 缺陷与类加载顺序根因 | 复现测试 / 探针 | 失败运行号 | 修复提交 | 通过运行号 |
|---|---|---|---|---|---|---|
| `T33-LOADING-1` | `ArtynisBootstrapLanguageAdapter`、`ArtynisMixinErrorHandler`、`MixinAutoAdapter` | `FabricLoaderImpl.setupMods()` 按模组 ID 字典序注册 `preLaunch`，ID 排在 `artynis_rotcennoc` 前的 Fabric 模组先跑 `onPreLaunch()` 触发类加载或动态注册 Mixin，晚于它的 Forge/compat Mixin 报 `MixinTargetAlreadyLoadedException`，且 `isInternalOrForgeConfig` 漏判 `artynis-compat:*` | `test_t33_loading_d1_preLaunchEntrypointFrontingAndCompatConfigGuard`、`t33_loading_runtime_d1_prelaunch_order` | `52910963491` | `e9a823d` | `52912126081`、`52929083163` |
| `T33-LOADING-2` | `VanillaFallbackManager`、`ArtynisPatchInstaller` | 运行期退回原版字节码时 `evictClassInfo` 只驱逐单个目标类，已缓存子类仍持有失效 `ClassInfo.superClass` 与旧局部变量表，且丢失已准备的 `ClassInfo.mixins` 并在 `flags=0` 时未回填 `patchedClassesByDot` | `test_t33_loading_d2_reactiveFallbackEvictsSubclassHierarchyAndPreservesPreparedMixins` | `52910963491` | `e9a823d` | `52912126081`、`52929083163` |
| `T33-LOADING-3` | `ForgeModDiscoverer`、`ForgeModRemapper`、`ArtynisPatchInstaller` | `LIBRARY`/`GAMELIBRARY`/`LANGPROVIDER` 预语言阶段排序未考虑跨类调用先后，且早于候选 `MOD` jar 继承树与 AT 预扫描执行重映射，导致跨 jar 继承的 SRG 调用（如 `m_20145_`）漏映射且步骤 7 未就地升级 URL | `test_t33_loading_d3_preLanguageReferenceOrderPlacesCalleeBeforeCaller`、`t33_loading_runtime_d3_prelang_hierarchy_and_at` | `52910963491` | `e9a823d` | `52912126081`、`52929083163` |
| `T33-LOADING-4` | `ArtynisPatchInstaller` | `prependD28MergedJarToClassLoader` 新建 `DynamicURLClassLoader` 替换 `KnotClassLoader.urlLoader`，断开 `knotCl.getParent() == urlLoader` 引用并漏掉 `KnotCompatibilityClassLoader`，致父加载器看不到 D28 合并类与后续 Forge jar | `test_t33_loading_d4_prependD28MergedJarSyncsKnotParentAndSupportsCompatClassLoader`、`t33_loading_runtime_d4_d28_forge_mod_classpath` | `52910963491` | `e9a823d` | `52912126081`、`52929083163` |
| `T33-LOADING-5` | `SafeClassWriter`、`ForgeModRemapper`、`ForgeApiRemapper` | `SafeClassWriter.Meta` 未记录接口表，栈帧合并遇到接口即退化为 `java/lang/Object`，在禁止提前类加载的重映射阶段算错公共父接口 | `test_t33_loading_d5_safeClassWriterResolvesInterfaceHierarchyWithoutClassLoading` | `52910963491` | `e9a823d` | `52912126081`、`52929083163` |
| `T33-LOADING-6` | `BridgeEmitter`、`Rule1/3/4/6`、`MixinAutoAdapter` | `T33-LOADING-1` 接通 `PreLaunch` 动态 Mixin 晚适配后暴露三处加载前适配缺陷：桥接降级改名未同步改写同 Mixin 类内调用与 `InvokeDynamic Handle` 致 `NoSuchMethodError`；`Rule3` 对已有兄弟注入覆盖的薄委托重载重复改挂；`@Group` 兄弟分支已匹配真 Forge 目标时仍改挂 0 匹配回退分支致超配额报错 | `test_t33_loading_d6_bridgeDemotionPreservesIntraMixinCallsAndSkipsCoveredOverload` | `52923353383`、`52928191193` | `4ce5400`、`f95c7a3` | `52923938730`、`52929083163` |

### 修复要点

- `T33-LOADING-1`：在 `entrypointStorage` 注入 `FrontingPreLaunchEntryMap`/`FrontingPreLaunchList` 锁定 `ArtynisPreLaunch` 排第一；对动态追加的未访问配置在目标类加载前做 `SEEN_LATE_UNVISITED_CONFIGS` 去重晚适配，并识别 `artynis-compat:*`。
- `T33-LOADING-2`：新增 `evictStaleClassInfoHierarchy` 沿子类闭包级联驱逐旧 `ClassInfo` 与 `Locals` 缓存，重建时保留已登记 `MixinInfo` 并回填 `patchedClassesByDot`。
- `T33-LOADING-3`：预语言 jar 排序补充无环被调方优先拓扑序；步骤 3 预扫描候选 `MOD` jar 类层次与 AT 输出至 `remapped/prelang/`，步骤 7 全量重映射后就地替换 URL。
- `T33-LOADING-4`：改为在原底层 `URLClassLoader`（兼容 `KnotClassLoader` 与 `KnotCompatibilityClassLoader`）上用 `Unsafe` 就地替换 `ucp`，保持 `getParent()` 同步。
- `T33-LOADING-5`：在 `Meta` 中完整收集接口数组，用纯字节码 BFS `isAssignableFrom` 解析接口继承树。
- `T33-LOADING-6`：桥接方法降级时同步重写类内 `MethodInsnNode` 与 `InvokeDynamic` 引导句柄；跳过已被同 Mixin 兄弟注入器覆盖的委托重载；在 `MixinAutoAdapter.isSatisfiedBySiblingGroupMember` 中检查同 `@Group` 兄弟成员是否已在全部 Forge 目标类上匹配，已满足则跳过回退分支改挂。

## 查过确认无问题的路径与动态核验手段

1. `FrontingMixinConfigSet` 锁定 `artynis_rotcennoc.mixins.json` 位于配置集首位：在 `test_t33_loading_clean1_bootstrapFrontsArtynisMixinConfigSetAcrossLateAdditions` 与 `KernelLoadingOrderTest` 中模拟晚注册配置追加并断言迭代首项恒定。
2. `GameTransformer.patchedClasses` 在 Mixin 准备目标类前落盘：`t33_loading_runtime_clean_premixin_jij_and_event` 启动真实 `KnotServer`，在运行期验证 `ItemStack` 已实现 `IForgeItemStack` 且无提前加载异常。
3. `ArtynisCollisionDispatch.registerForgeCodeSource` 登记新 Forge 代码源后刷新调用方身份缓存：`test_t33_loading_clean2_collisionDispatchInvalidatesFabricCallerCacheOnRegisterForgeCodeSource` 用独立 `ClassLoader` 与 `ProtectionDomain` 先触发缓存再登记代码源，断言 `CALLER_IS_FABRIC_CACHE` 与栈帧缓存同步失效。
4. 多版本 JAR（`META-INF/versions/<N>`）选版与 `GAMELIBRARY`/JiJ 父类优先排序：`test_t33_loading_clean3_multiReleaseAndGameLibraryParentFirstSort`、`KernelLoadingOrderTest`（`L3/L5/L7/L8`）及 `t33_loading_runtime_clean_premixin_jij_and_event` 实测跨 jar 父类先于子类完成重映射与加载。
5. 跨 jar `EventSubclassApplier` 栈帧重算不触发事件类提前 `<clinit>`：`t33_loading_runtime_clean_premixin_jij_and_event` 实测 `no_premature_event_clinit=true` 且跨 jar 事件监听正常触发。
6. `LanguageLoadingProvider` 在工作线程 TCCL 不匹配时的类加载器隔离：`KernelLoadingOrderTest#testLoadingOrderVerifiedCleanLanguageLoadingProviderIgnoresMismatchedWorkerTccl` 在异构 TCCL 线程中动态加载语言提供者通过。
