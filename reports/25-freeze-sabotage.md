# 任务 25 报告：微内核冻结前查全清单与故意弄坏检查

## 结论与数字
- 过关条件 1（查全，run `52795102109`）：4 类清单共 `1,232,266` 项（类 `14,602`、名字转换 `148,923`、跨类引用 `1,068,438`、注册表 `303` 张 / `26,343` 条表项核对），已机器检查 `1,232,264` 项，逐条说明豁免 `2` 项，未说明未检查 `0` 项；非预期失败 `0` 项，检出只读 `kernel/src/main/` 真 bug `2` 处（涉及名字转换 `1,379` 项，复现测试 `2/2` 稳定触发）。
- 过关条件 2（弄坏内核，run `52879750597`）：对微内核 8 个子系统在编译产物 JAR 上临时施加 `38` 处独立单点字节码改动（加载 6、名字转换 6、AT 4、mixin 适配 6、退回原版 4、适配接口 4、玩家缓存 4、FRAPI 桥接 4），检出 `38/38`（漏检 `0`），跑完后校验 JAR SHA-256 还原一致。`kernel/src/main/` 零修改。
- 过关条件 3（补检查与单命令重跑）：针对现有测试未覆盖的 8 处单点失效（含首轮全量跑 run `52876277723` 抓出 `36/38`、暴露 `SrgToIntermediaryMapper#createRemapper` 类字节码方法/字段重映射无单测的 `t25_s08`/`t25_s09` 缺口），新增 `T25KernelFreezeCoverageTest`（7 个 `@Test`），并补齐 `verify_cross_refs.py` 对 MixinExtras `@Share` 生成类与原版类 Fabric API 注入接口的字节码核实（`tools/test_t25_cross_refs.py`，Fast Check run `52879750545`）。

## 重跑命令
- 单命令重跑全部 38 处弄坏检查：`uv run --project tools python tools/verify_task25_sabotage.py`（Linux 无桌面加 `xvfb-run -a`）
- 重跑查全清单与汇总：`xvfb-run -a uv run --project tools python tools/verify_task25_exhaustive.py run --allow-known-t25-bugs`
- 重跑只读内核真 bug 复现（预期 2 项失败）：`ARTYNIS_T25_REPRO_BUGS=1 ./gradlew :kernel:test --tests "*T25KernelBugReproTest*"`
- 远程 Actions 重跑：`gh workflow run 25-freeze-sabotage.yml --ref task/25 -f mode=all`（同时运行游戏实例峰值 `<= 3`）

## 1. 查全清单、豁免原因与只读内核真 bug

| 类别与子清单 | 清单数 | 检查数 | 豁免 | 失败数 | 检查脚本 / 说明 |
|---|---:|---:|---:|---:|---|
| 1. 类汇总（6 个子清单） | 14,602 | 14,600 | 2 | 0 | `verify_manifest.py` + `verify_bytecode.py` + `verify_forge_class_diff.py` + `Task25ExhaustiveForgeAndMappingVerifier` |
| 1a/1b/1c 原版类（补丁清单 `786` + 客户端 `7,131` + 服务端 `5,251`） | 13,168 | 13,166 | 2 | 0 | 替换方法 `1,623/1,623` 逐指令一致；双端运行期 Mixin 前与真 Forge 类逐项比对 |
| 1d/1e/1f 重映射与运行期 JAR（`universal` `1,169` + 新增 MC `9` + `eventbus`/FML `256`） | 1,434 | 1,434 | 0 | 0 | 独立基准映射逐类比对头/字段/方法指令与 D17/B3 合成，剥离 `13` 个替代类已核实 |
| 2. 名字转换汇总（正向类 `7,432`、反向类 `7,432`、带主类字段 `32,923`、无主类字段 `31,003`、带签名方法 `35,743`、无主类反射方法 `34,390`） | 148,923 | 148,923 | 0 | 1,379 | 独立解析 Mojang ProGuard + `joined.tsrg` + `intermediary.jar` 逐条核对；`1,379` 项均属下述 2 个只读内核 bug |
| 3. 跨类引用汇总（客户端 `604,706` + 服务端 `463,732`） | 1,068,438 | 1,068,438 | 0 | 0 | `verify_cross_refs.py`：双端未分类悬空引用 `0`（已分类条件引用客户端 `225`、服务端 `2,346`） |
| 4. 注册表汇总（服务端内置 `69`/动态 `91`/Forge ACTIVE `37` + 客户端内置 `69`/Forge ACTIVE `37`） | 303 | 303 | 0 | 0 | `verify_forge_parity.py --side both`：双端内置各 `5,083` 项、服务端动态 `6,011` 项与真 Forge 完全一致 |

没测范围：客户端动态数据包 `RegistryAccess`（需进世界实例化，主菜单未测；服务端进世界已核对 `91` 张 / `6,011` 项）。
逐条豁免原因（共 `2` 项，均在客户端 `verify_forge_class_diff.py`）：
- `com/mojang/realmsclient/gui/screens/RealmsNotificationsScreen$1`：原版 `javac` 与 Forge FernFlower 重编译对两个不同父类的匿名内部类分配了互换序号（`$1` 与 `$3` 对调），外围类 `RealmsNotificationsScreen` 全部方法已核对通过。
- `com/mojang/realmsclient/gui/screens/RealmsNotificationsScreen$3`：同上，与 `$1` 成对互换匿名内部类编号。

发现的只读 `kernel/src/main/` 真 bug（未改内核源码，复现测试见 `kernel/src/test/java/io/github/lijiahua1024/rotcennoc/kernel/remap/T25KernelBugReproTest.java`）：
- `T25-BUG-1`（无主类 SRG 方法反射重映射碰撞，`188` 个 `m_*_` ID 影响 `1,377/34,390` 条类方法行）：协变/泛型特化子类覆写同一 SRG 方法（如 `Recipe#m_5874_`、`EntityRenderer#m_5478_`）时在 Intermediary 下拥有不同 `method_*` 名，而 `SrgToIntermediaryMapper#uniqueSrgMethodToInter`、`ArtynisReflectionBridge#remapMethodName(String)`、`ObfuscationReflectionHelper.findMethod` 改写路径及 `INameMappingService` 仅按 `putIfAbsent` 保留首个目标类名字，导致子类或接口反射查找 `NoSuchMethodException`。复现：`T25KernelBugReproTest#t25ReproBug1CovariantSrgMethodReflectionCollision`。
- `T25-BUG-2`（`$artynisForge$` 内部类反向映射残留前缀，影响 `2/7,432` 条反向类映射）：`SrgToIntermediaryMapper` 为防同名冲突把 Forge 新增匿名类映为 `net/minecraft/class_156$artynisForge$3` 和 `$4`，但 `interToMoj` 未剥离 `$artynisForge`，返回 `net/minecraft/Util$artynisForge$3` 和 `$4` 而非真实 Mojang 名 `net/minecraft/Util$3` 和 `$4`。复现：`T25KernelBugReproTest#t25ReproBug2ArtynisForgeInnerClassInterToMojRoundTrip`。

## 2. 故意弄坏微内核清单（38 处，一处一行）

| 编号 | 子系统 | 改了什么 | 抓到的检查 | 运行号 |
|---|---|---|---|---|
| `t25_s01` | 加载 | ForgeModDiscoverer$JarInspect#isForgeCandidate 恒返回 false（跳过全部 Forge 模组发现） | `tools/verify_task07_c1_c2_c4.py --criteria 1` | `52879750597` |
| `t25_s02` | 加载 | ForgeModDiscoverer#isClientSideOnly 恒返回 false（专用服务端误加载 clientSideOnly 模组） | `tools/verify_task07_c1_c2_c4.py --criteria 1` | `52879750597` |
| `t25_s03` | 加载 | ForgeModDiscoverer#extractAndSelectJarInJar 删去候选版本降序排序（Jar-in-Jar 误选低版本） | `T25KernelFreezeCoverageTest#t25JarInJarVersionRangeSelectsHighestCompatibleAndRejectsDisjoint` | `52879750597` |
| `t25_s04` | 加载 | ArtynisForgeBootstrap#preRegisterForgeBuiltInRegistries 置空（D27 Forge 内置属性未提前登记） | `tools/verify_task09_repros.py --items d27` | `52879750597` |
| `t25_s05` | 加载 | ForgePackageCollisionMerger#merge 恒返回空表（D28 同名 Forge 包类合并失效） | `ForgePackageCollisionMergerTest` | `52879750597` |
| `t25_s06` | 加载 | FmlBytecodeTransforms#applyRuntimeDistCleaner 恒返回 false（服务端未剥离 @OnlyIn(CLIENT)） | `KernelModLoadingUnitTests#testRuntimeDistCleanerStripsClientOnlyMethodsOnDedicatedServer` | `52879750597` |
| `t25_s07` | 名字转换 | SrgToIntermediaryMapper#mapClass 原样返回输入类名（Mojang->Intermediary 类名转换失效） | `tools/verify_bytecode.py` | `52879750597` |
| `t25_s08` | 名字转换 | SrgToIntermediaryMapper#mapMethodName 原样返回 SRG 方法名（m_*_ 方法映射失效） | `T25KernelFreezeCoverageTest#t25BytecodeClassRemapperRemapsOwnerQualifiedMethods` | `52879750597` |
| `t25_s09` | 名字转换 | SrgToIntermediaryMapper#mapFieldName 原样返回 SRG 字段名（f_*_ 字段映射失效） | `T25KernelFreezeCoverageTest#t25BytecodeClassRemapperRemapsOwnerQualifiedFields` | `52879750597` |
| `t25_s10` | 名字转换 | ArtynisReflectionBridge#remapClassName 原样返回类名（反射 Class.forName 重映射失效） | `KernelModLoadingUnitTests#testStringAndReflectionRewriting` | `52879750597` |
| `t25_s11` | 名字转换 | ArtynisReflectionBridge#normalizeClassLoaderResourcePath 不剥离前导斜杠（ClassLoader 资源查找失效） | `KernelModLoadingUnitTests#testClassLoaderLeadingSlashResourceNormalizationAndRewriting` | `52879750597` |
| `t25_s12` | 名字转换 | SyntheticLambdaResolver#resolve 原样返回 SRG 合成 lambda 名（Forge lambda 序号对齐失效） | `KernelModLoadingUnitTests#testForgeSyntheticLambdaTargetResolution` | `52879750597` |
| `t25_s13` | AT | AccessTransformerParser#parse 恒返回空列表（模组 META-INF/accesstransformer.cfg 解析失效） | `KernelModLoadingUnitTests#testAccessTransformerParserAndWildcards` | `52879750597` |
| `t25_s14` | AT | AccessTransformerApplier#apply 恒返回 false（运行期类/字段/方法访问权限放宽整体失效） | `tools/verify_cross_refs.py` | `52879750597` |
| `t25_s15` | AT | AccessTransformerApplier#transformAccess 把 ~ACC_FINAL(-17) 改为 -1（-f 去 final 失效） | `T25KernelFreezeCoverageTest#t25AccessTransformerStripsFinalAndUpgradesInvokeSpecial` | `52879750597` |
| `t25_s16` | AT | AccessTransformerApplier#apply 删去 setOpcode（私有实例方法放宽后未将 INVOKESPECIAL 升为 INVOKEVIRTUAL） | `T25KernelFreezeCoverageTest#t25AccessTransformerStripsFinalAndUpgradesInvokeSpecial` | `52879750597` |
| `t25_s17` | mixin 适配 | Rule1InvokeSameSiteRetarget#apply 恒返回 null（Rule 1 同点调用迁移适配失效） | `MixinAutoAdapterTest#rule1RetargetsModifyExpressionValueToForgeExtensionCall` | `52879750597` |
| `t25_s18` | mixin 适配 | Rule2OrdinalAndCountAlign#apply 恒返回 null（Rule 2 RETURN/ordinal 计数对齐失效） | `MixinAutoAdapterTest#rule2ExpandsReturnInjectionExcludingForgeEarlyCancelReturn` | `52879750597` |
| `t25_s19` | mixin 适配 | Rule3DelegateAndOverload#isBypassedThinConstructorInject 恒返回 false（B1 薄委托构造器改挂失效） | `MixinAutoAdapterTest#rule3RetargetsThinDelegatingConstructorReturnAndTailInjects` | `52879750597` |
| `t25_s20` | mixin 适配 | Rule4LocalCaptureAndLvt#apply 恒返回 null（Rule 4 LOCAL_CAPTURE 转 @Local 桥接失效） | `MixinAutoAdapterTest#rule4ConvertsBrokenLocalCaptureToMixinExtrasLocalBridge` | `52879750597` |
| `t25_s21` | mixin 适配 | Rule5SliceBoundaryRetarget#apply 恒返回 null（Rule 5 @Slice 边界重定位失效） | `MixinAutoAdapterTest#rule5RetargetsBrokenSliceBoundary` | `52879750597` |
| `t25_s22` | mixin 适配 | Rule6ConstantToExpr#apply 恒返回 null（Rule 6 @ModifyConstant 转表达式注入失效） | `MixinAutoAdapterTest#rule6ConvertsModifyConstantToModifyExpressionValueOnForgeField` | `52879750597` |
| `t25_s23` | 退回原版 | VanillaFallbackManager#revertMethodToVanilla 恒返回 null（D24 单方法退回原版失效） | `MixinAutoAdapterTest#fallbackRevertsOnlyConflictingMethodAndExtractsMissingForgeFeatures` | `52879750597` |
| `t25_s24` | 退回原版 | MixinAutoAdapter#isBrokenTargetSiteCountChange 恒返回 false（@Redirect 目标数变化未触发退回原版） | `MixinAutoAdapterTest#item2UnadaptableRedirectSiteCountDropRevertsMethodToVanilla` | `52879750597` |
| `t25_s25` | 退回原版 | MixinAutoAdapter#isModifyVarStoreOverwrittenInForge 恒返回 false（死写覆盖未触发退回原版） | `MixinAutoAdapterTest#item2ModifyVariableDeadStoreOverwriteRevertsMethodToVanilla` | `52879750597` |
| `t25_s26` | 退回原版 | VanillaFallbackManager#isForgeMixinFailure 恒返回 false（误对 Forge 模组自身 Mixin 触发原版回退） | `MixinAutoAdapterTest#reactiveFallbackSkipsForgeModMixinFailuresAndPreservesForgeAddedMethods` | `52879750597` |
| `t25_s27` | 适配接口 | CompatVersionMatcher#matches 无条件返回匹配成功（D30 适配版本范围门控失效） | `CompatFrameworkTest#versionMatcherSupportsSemverAndMavenRanges` | `52879750597` |
| `t25_s28` | 适配接口 | CompatRuleEngine#applyKeepVanilla 恒返回 false（D30 keep_vanilla 数据规则失效） | `CompatFrameworkTest#allFourDataRulesWorkEndToEndOnSyntheticClasses` | `52879750597` |
| `t25_s29` | 适配接口 | CompatRuleEngine#stashRetargetInjection 恒返回 false（D30 retarget_injection 数据规则失效） | `CompatFrameworkTest#allFourDataRulesWorkEndToEndOnSyntheticClasses` | `52879750597` |
| `t25_s30` | 适配接口 | CompatRuleEngine#applyRename 恒返回空列表（D30 rename 数据规则失效） | `CompatFrameworkTest#allFourDataRulesWorkEndToEndOnSyntheticClasses` | `52879750597` |
| `t25_s31` | 玩家缓存 | CacheStamp#matches 恒返回 true（玩家缓存输出文件篡改或截断不触发重生成） | `T25KernelFreezeCoverageTest#t25CacheStampDetectsSameSizeBitFlipAndTruncation` | `52879750597` |
| `t25_s32` | 玩家缓存 | PlayerCacheProvisioner#verifyManifest 跳过 sha256File 结果比对（同尺寸字节损坏放行） | `T25KernelFreezeCoverageTest#t25PlayerCacheVerifyManifestDetectsBitFlipAndDotDotSegments` | `52879750597` |
| `t25_s33` | 玩家缓存 | PlayerCacheProvisioner#verifyManifest 禁用 '..' 路径片段拦截（未归一化相对路径放行） | `T25KernelFreezeCoverageTest#t25PlayerCacheVerifyManifestDetectsBitFlipAndDotDotSegments` | `52879750597` |
| `t25_s34` | 玩家缓存 | ForgeModRemapper#kernelFingerprint 恒返回固定版本串（内核 JAR 变更不刷新模组重映射缓存） | `T25KernelFreezeCoverageTest#t25KernelFingerprintIncludesArtifactDigestAndChangesWithJarContent` | `52879750597` |
| `t25_s35` | FRAPI 桥接 | ForgeModelFrapiSynthesizer#injectIfForgeBakedModel 恒返回 false（B3 BakedModel FRAPI 方法合成失效） | `ArtynisFrapiBridgeTest#concreteSynthesizedMethodsOnAbstractParentOverrideShadowingInterfaceDefaults` | `52879750597` |
| `t25_s36` | FRAPI 桥接 | ArtynisFrapiBridge#isBridgeActive 恒返回 false（B3 已合成 Forge 模型桥接激活判定失效） | `ArtynisFrapiBridgeTest#itemRenderVanillaBypassAppliesOnlyToBridgedModelsWithoutLeakingOnNativeFabricModels` | `52879750597` |
| `t25_s37` | FRAPI 桥接 | ArtynisFrapiBridge#beginItemRenderVanillaBypass 置空（B3 物品渲染回退递归重入保护失效） | `ArtynisFrapiBridgeTest#itemRenderVanillaBypassAppliesOnlyToBridgedModelsWithoutLeakingOnNativeFabricModels` | `52879750597` |
| `t25_s38` | FRAPI 桥接 | ArtynisFrapiBridge#isFrapiAvailable 恒返回 true（无 FRAPI / 专用服务端环境误启用渲染桥） | `ArtynisFrapiBridgeTest#isolatedNoFrapiAndNoClientClassLoaderLoadsAndReflectsBridgeCleanly` | `52879750597` |
