"""Task 25 Criteria 2 & 3 one-command kernel sabotage verification suite.

Temporarily applies 38 independent single-site bytecode sabotages across all 8 required
microkernel subsystems onto built kernel JARs (never modifying kernel/src/main/ sources),
runs the corresponding unit or production Fabric integration check for each sabotage,
restores the clean kernel JARs after every case, and asserts 100% detection.

One-command rerun:
  uv run --project tools python tools/verify_task25_sabotage.py
"""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import shutil
import subprocess
import sys
import time
from dataclasses import dataclass
from pathlib import Path

from env_utils import (
    default_low_priority,
    default_max_threads,
    gradlew_cmd,
    java17_exe,
    jdk17_env,
    run_subprocess,
)

ROOT = Path(__file__).resolve().parent.parent
CACHE = ROOT / ".cache"
TASK25_DIR = CACHE / "analysis" / "task25"
SABOTAGE_WORK = TASK25_DIR / "sabotage-work"
TOOL_CLASSES = TASK25_DIR / "sabotage-tool-classes"

KERNEL_DEV_JAR = ROOT / "kernel" / "build" / "devlibs" / "artynis-rotcennoc-kernel-0.1.0-dev.jar"
KERNEL_REMAP_JAR = ROOT / "kernel" / "build" / "libs" / "artynis-rotcennoc-kernel-0.1.0.jar"
PATCHES_JAR = ROOT / "patches" / "build" / "libs" / "artynis-rotcennoc-patches-0.1.0.jar"

REQUIRED_SUBSYSTEMS = (
    "mod_loading",
    "name_remapping",
    "access_transformer",
    "mixin_auto_adapt",
    "vanilla_fallback",
    "compat_interface",
    "player_cache",
    "frapi_bridge",
)


@dataclass(frozen=True)
class SabotageCase:
    case_id: str
    subsystem: str
    subsystem_zh: str
    target_class: str
    target_method: str
    target_desc: str
    op: str
    what_changed: str
    kind: str  # "junit" or "game"
    check_label: str
    check_target: str  # JUnit selector or Python script command


SABOTAGE_CASES: tuple[SabotageCase, ...] = (
    # 1. Mod Loading (加载, 6)
    SabotageCase(
        "t25_s01", "mod_loading", "加载",
        "io/github/lijiahua1024/rotcennoc/kernel/mod/ForgeModDiscoverer$JarInspect",
        "isForgeCandidate", "(Z)Z", "STUB_DEFAULT",
        "ForgeModDiscoverer$JarInspect#isForgeCandidate 恒返回 false（跳过全部 Forge 模组发现）",
        "game", "tools/verify_task07_c1_c2_c4.py --criteria 1",
        "tools/verify_task07_c1_c2_c4.py --criteria 1 --skip-build",
    ),
    SabotageCase(
        "t25_s02", "mod_loading", "加载",
        "io/github/lijiahua1024/rotcennoc/kernel/mod/ForgeModDiscoverer",
        "isClientSideOnly", "(Lnet/minecraftforge/fml/loading/moddiscovery/ModFile;)Z", "STUB_DEFAULT",
        "ForgeModDiscoverer#isClientSideOnly 恒返回 false（专用服务端误加载 clientSideOnly 模组）",
        "game", "tools/verify_task07_c1_c2_c4.py --criteria 1",
        "tools/verify_task07_c1_c2_c4.py --criteria 1 --skip-build",
    ),
    SabotageCase(
        "t25_s03", "mod_loading", "加载",
        "io/github/lijiahua1024/rotcennoc/kernel/mod/ForgeModDiscoverer",
        "extractAndSelectJarInJar", "*", "NOP_CALL:java/util/List#sort",
        "ForgeModDiscoverer#extractAndSelectJarInJar 删去候选版本降序排序（Jar-in-Jar 误选低版本）",
        "junit", "T25KernelFreezeCoverageTest#t25JarInJarVersionRangeSelectsHighestCompatibleAndRejectsDisjoint",
        "io.github.lijiahua1024.rotcennoc.kernel.T25KernelFreezeCoverageTest#t25JarInJarVersionRangeSelectsHighestCompatibleAndRejectsDisjoint",
    ),
    SabotageCase(
        "t25_s04", "mod_loading", "加载",
        "io/github/lijiahua1024/rotcennoc/kernel/bridge/ArtynisForgeBootstrap",
        "preRegisterForgeBuiltInRegistries", "()V", "STUB_DEFAULT",
        "ArtynisForgeBootstrap#preRegisterForgeBuiltInRegistries 置空（D27 Forge 内置属性未提前登记）",
        "game", "tools/verify_task09_repros.py --items d27",
        "tools/verify_task09_repros.py --items d27",
    ),
    SabotageCase(
        "t25_s05", "mod_loading", "加载",
        "io/github/lijiahua1024/rotcennoc/kernel/patch/ForgePackageCollisionMerger",
        "merge", "*", "STUB_EMPTY_MAP",
        "ForgePackageCollisionMerger#merge 恒返回空表（D28 同名 Forge 包类合并失效）",
        "junit", "ForgePackageCollisionMergerTest",
        "io.github.lijiahua1024.rotcennoc.kernel.patch.ForgePackageCollisionMergerTest",
    ),
    SabotageCase(
        "t25_s06", "mod_loading", "加载",
        "io/github/lijiahua1024/rotcennoc/kernel/patch/FmlBytecodeTransforms",
        "applyRuntimeDistCleaner", "*", "STUB_DEFAULT",
        "FmlBytecodeTransforms#applyRuntimeDistCleaner 恒返回 false（服务端未剥离 @OnlyIn(CLIENT)）",
        "junit", "KernelModLoadingUnitTests#testRuntimeDistCleanerStripsClientOnlyMethodsOnDedicatedServer",
        "io.github.lijiahua1024.rotcennoc.kernel.remap.KernelModLoadingUnitTests#testRuntimeDistCleanerStripsClientOnlyMethodsOnDedicatedServer",
    ),

    # 2. Name Remapping (名字转换, 6)
    SabotageCase(
        "t25_s07", "name_remapping", "名字转换",
        "io/github/lijiahua1024/rotcennoc/kernel/remap/SrgToIntermediaryMapper",
        "mapClass", "(Ljava/lang/String;)Ljava/lang/String;", "RETURN_ARG0",
        "SrgToIntermediaryMapper#mapClass 原样返回输入类名（Mojang->Intermediary 类名转换失效）",
        "game", "tools/verify_bytecode.py",
        "tools/verify_bytecode.py",
    ),
    SabotageCase(
        "t25_s08", "name_remapping", "名字转换",
        "io/github/lijiahua1024/rotcennoc/kernel/remap/SrgToIntermediaryMapper",
        "mapMethodName", "(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;", "RETURN_ARG1",
        "SrgToIntermediaryMapper#mapMethodName 原样返回 SRG 方法名（m_*_ 方法映射失效）",
        "junit", "T25KernelFreezeCoverageTest#t25BytecodeClassRemapperRemapsOwnerQualifiedMethods",
        "io.github.lijiahua1024.rotcennoc.kernel.T25KernelFreezeCoverageTest#t25BytecodeClassRemapperRemapsOwnerQualifiedMethods",
    ),
    SabotageCase(
        "t25_s09", "name_remapping", "名字转换",
        "io/github/lijiahua1024/rotcennoc/kernel/remap/SrgToIntermediaryMapper",
        "mapFieldName", "(Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;", "RETURN_ARG1",
        "SrgToIntermediaryMapper#mapFieldName 原样返回 SRG 字段名（f_*_ 字段映射失效）",
        "junit", "T25KernelFreezeCoverageTest#t25BytecodeClassRemapperRemapsOwnerQualifiedFields",
        "io.github.lijiahua1024.rotcennoc.kernel.T25KernelFreezeCoverageTest#t25BytecodeClassRemapperRemapsOwnerQualifiedFields",
    ),
    SabotageCase(
        "t25_s10", "name_remapping", "名字转换",
        "io/github/lijiahua1024/rotcennoc/kernel/remap/ArtynisReflectionBridge",
        "remapClassName", "(Ljava/lang/String;)Ljava/lang/String;", "RETURN_ARG0",
        "ArtynisReflectionBridge#remapClassName 原样返回类名（反射 Class.forName 重映射失效）",
        "junit", "KernelModLoadingUnitTests#testStringAndReflectionRewriting",
        "io.github.lijiahua1024.rotcennoc.kernel.remap.KernelModLoadingUnitTests#testStringAndReflectionRewriting",
    ),
    SabotageCase(
        "t25_s11", "name_remapping", "名字转换",
        "io/github/lijiahua1024/rotcennoc/kernel/remap/ArtynisReflectionBridge",
        "normalizeClassLoaderResourcePath", "(Ljava/lang/String;)Ljava/lang/String;", "RETURN_ARG0",
        "ArtynisReflectionBridge#normalizeClassLoaderResourcePath 不剥离前导斜杠（ClassLoader 资源查找失效）",
        "junit", "KernelModLoadingUnitTests#testClassLoaderLeadingSlashResourceNormalizationAndRewriting",
        "io.github.lijiahua1024.rotcennoc.kernel.remap.KernelModLoadingUnitTests#testClassLoaderLeadingSlashResourceNormalizationAndRewriting",
    ),
    SabotageCase(
        "t25_s12", "name_remapping", "名字转换",
        "io/github/lijiahua1024/rotcennoc/kernel/remap/SyntheticLambdaResolver",
        "resolve", "*", "RETURN_ARG1",
        "SyntheticLambdaResolver#resolve 原样返回 SRG 合成 lambda 名（Forge lambda 序号对齐失效）",
        "junit", "KernelModLoadingUnitTests#testForgeSyntheticLambdaTargetResolution",
        "io.github.lijiahua1024.rotcennoc.kernel.remap.KernelModLoadingUnitTests#testForgeSyntheticLambdaTargetResolution",
    ),

    # 3. Access Transformers (AT, 4)
    SabotageCase(
        "t25_s13", "access_transformer", "AT",
        "io/github/lijiahua1024/rotcennoc/kernel/patch/AccessTransformerParser",
        "parse", "*", "STUB_EMPTY_LIST",
        "AccessTransformerParser#parse 恒返回空列表（模组 META-INF/accesstransformer.cfg 解析失效）",
        "junit", "KernelModLoadingUnitTests#testAccessTransformerParserAndWildcards",
        "io.github.lijiahua1024.rotcennoc.kernel.remap.KernelModLoadingUnitTests#testAccessTransformerParserAndWildcards",
    ),
    SabotageCase(
        "t25_s14", "access_transformer", "AT",
        "io/github/lijiahua1024/rotcennoc/kernel/patch/AccessTransformerApplier",
        "apply", "*", "STUB_DEFAULT",
        "AccessTransformerApplier#apply 恒返回 false（运行期类/字段/方法访问权限放宽整体失效）",
        "game", "tools/verify_cross_refs.py",
        "tools/verify_cross_refs.py",
    ),
    SabotageCase(
        "t25_s15", "access_transformer", "AT",
        "io/github/lijiahua1024/rotcennoc/kernel/patch/AccessTransformerApplier",
        "transformAccess", "(ILjava/lang/String;)I", "REPLACE_INT_OPERAND:-17:-1",
        "AccessTransformerApplier#transformAccess 把 ~ACC_FINAL(-17) 改为 -1（-f 去 final 失效）",
        "junit", "T25KernelFreezeCoverageTest#t25AccessTransformerStripsFinalAndUpgradesInvokeSpecial",
        "io.github.lijiahua1024.rotcennoc.kernel.T25KernelFreezeCoverageTest#t25AccessTransformerStripsFinalAndUpgradesInvokeSpecial",
    ),
    SabotageCase(
        "t25_s16", "access_transformer", "AT",
        "io/github/lijiahua1024/rotcennoc/kernel/patch/AccessTransformerApplier",
        "apply", "*", "NOP_CALL:org/objectweb/asm/tree/MethodInsnNode#setOpcode",
        "AccessTransformerApplier#apply 删去 setOpcode（私有实例方法放宽后未将 INVOKESPECIAL 升为 INVOKEVIRTUAL）",
        "junit", "T25KernelFreezeCoverageTest#t25AccessTransformerStripsFinalAndUpgradesInvokeSpecial",
        "io.github.lijiahua1024.rotcennoc.kernel.T25KernelFreezeCoverageTest#t25AccessTransformerStripsFinalAndUpgradesInvokeSpecial",
    ),

    # 4. Mixin Auto-Adaptation (mixin 适配, 6)
    SabotageCase(
        "t25_s17", "mixin_auto_adapt", "mixin 适配",
        "io/github/lijiahua1024/rotcennoc/kernel/adapt/Rule1InvokeSameSiteRetarget",
        "apply", "*", "STUB_DEFAULT",
        "Rule1InvokeSameSiteRetarget#apply 恒返回 null（Rule 1 同点调用迁移适配失效）",
        "junit", "MixinAutoAdapterTest#rule1RetargetsModifyExpressionValueToForgeExtensionCall",
        "io.github.lijiahua1024.rotcennoc.kernel.adapt.MixinAutoAdapterTest#rule1RetargetsModifyExpressionValueToForgeExtensionCall",
    ),
    SabotageCase(
        "t25_s18", "mixin_auto_adapt", "mixin 适配",
        "io/github/lijiahua1024/rotcennoc/kernel/adapt/Rule2OrdinalAndCountAlign",
        "apply", "*", "STUB_DEFAULT",
        "Rule2OrdinalAndCountAlign#apply 恒返回 null（Rule 2 RETURN/ordinal 计数对齐失效）",
        "junit", "MixinAutoAdapterTest#rule2ExpandsReturnInjectionExcludingForgeEarlyCancelReturn",
        "io.github.lijiahua1024.rotcennoc.kernel.adapt.MixinAutoAdapterTest#rule2ExpandsReturnInjectionExcludingForgeEarlyCancelReturn",
    ),
    SabotageCase(
        "t25_s19", "mixin_auto_adapt", "mixin 适配",
        "io/github/lijiahua1024/rotcennoc/kernel/adapt/Rule3DelegateAndOverload",
        "isBypassedThinConstructorInject", "*", "STUB_DEFAULT",
        "Rule3DelegateAndOverload#isBypassedThinConstructorInject 恒返回 false（B1 薄委托构造器改挂失效）",
        "junit", "MixinAutoAdapterTest#rule3RetargetsThinDelegatingConstructorReturnAndTailInjects",
        "io.github.lijiahua1024.rotcennoc.kernel.adapt.MixinAutoAdapterTest#rule3RetargetsThinDelegatingConstructorReturnAndTailInjects",
    ),
    SabotageCase(
        "t25_s20", "mixin_auto_adapt", "mixin 适配",
        "io/github/lijiahua1024/rotcennoc/kernel/adapt/Rule4LocalCaptureAndLvt",
        "apply", "*", "STUB_DEFAULT",
        "Rule4LocalCaptureAndLvt#apply 恒返回 null（Rule 4 LOCAL_CAPTURE 转 @Local 桥接失效）",
        "junit", "MixinAutoAdapterTest#rule4ConvertsBrokenLocalCaptureToMixinExtrasLocalBridge",
        "io.github.lijiahua1024.rotcennoc.kernel.adapt.MixinAutoAdapterTest#rule4ConvertsBrokenLocalCaptureToMixinExtrasLocalBridge",
    ),
    SabotageCase(
        "t25_s21", "mixin_auto_adapt", "mixin 适配",
        "io/github/lijiahua1024/rotcennoc/kernel/adapt/Rule5SliceBoundaryRetarget",
        "apply", "*", "STUB_DEFAULT",
        "Rule5SliceBoundaryRetarget#apply 恒返回 null（Rule 5 @Slice 边界重定位失效）",
        "junit", "MixinAutoAdapterTest#rule5RetargetsBrokenSliceBoundary",
        "io.github.lijiahua1024.rotcennoc.kernel.adapt.MixinAutoAdapterTest#rule5RetargetsBrokenSliceBoundary",
    ),
    SabotageCase(
        "t25_s22", "mixin_auto_adapt", "mixin 适配",
        "io/github/lijiahua1024/rotcennoc/kernel/adapt/Rule6ConstantToExpr",
        "apply", "*", "STUB_DEFAULT",
        "Rule6ConstantToExpr#apply 恒返回 null（Rule 6 @ModifyConstant 转表达式注入失效）",
        "junit", "MixinAutoAdapterTest#rule6ConvertsModifyConstantToModifyExpressionValueOnForgeField",
        "io.github.lijiahua1024.rotcennoc.kernel.adapt.MixinAutoAdapterTest#rule6ConvertsModifyConstantToModifyExpressionValueOnForgeField",
    ),

    # 5. Vanilla Fallback (退回原版, 4)
    SabotageCase(
        "t25_s23", "vanilla_fallback", "退回原版",
        "io/github/lijiahua1024/rotcennoc/kernel/adapt/VanillaFallbackManager",
        "revertMethodToVanilla", "*", "STUB_DEFAULT",
        "VanillaFallbackManager#revertMethodToVanilla 恒返回 null（D24 单方法退回原版失效）",
        "junit", "MixinAutoAdapterTest#fallbackRevertsOnlyConflictingMethodAndExtractsMissingForgeFeatures",
        "io.github.lijiahua1024.rotcennoc.kernel.adapt.MixinAutoAdapterTest#fallbackRevertsOnlyConflictingMethodAndExtractsMissingForgeFeatures",
    ),
    SabotageCase(
        "t25_s24", "vanilla_fallback", "退回原版",
        "io/github/lijiahua1024/rotcennoc/kernel/adapt/MixinAutoAdapter",
        "isBrokenTargetSiteCountChange", "*", "STUB_DEFAULT",
        "MixinAutoAdapter#isBrokenTargetSiteCountChange 恒返回 false（@Redirect 目标数变化未触发退回原版）",
        "junit", "MixinAutoAdapterTest#item2UnadaptableRedirectSiteCountDropRevertsMethodToVanilla",
        "io.github.lijiahua1024.rotcennoc.kernel.adapt.MixinAutoAdapterTest#item2UnadaptableRedirectSiteCountDropRevertsMethodToVanilla",
    ),
    SabotageCase(
        "t25_s25", "vanilla_fallback", "退回原版",
        "io/github/lijiahua1024/rotcennoc/kernel/adapt/MixinAutoAdapter",
        "isModifyVarStoreOverwrittenInForge", "*", "STUB_DEFAULT",
        "MixinAutoAdapter#isModifyVarStoreOverwrittenInForge 恒返回 false（死写覆盖未触发退回原版）",
        "junit", "MixinAutoAdapterTest#item2ModifyVariableDeadStoreOverwriteRevertsMethodToVanilla",
        "io.github.lijiahua1024.rotcennoc.kernel.adapt.MixinAutoAdapterTest#item2ModifyVariableDeadStoreOverwriteRevertsMethodToVanilla",
    ),
    SabotageCase(
        "t25_s26", "vanilla_fallback", "退回原版",
        "io/github/lijiahua1024/rotcennoc/kernel/adapt/VanillaFallbackManager",
        "isForgeMixinFailure", "*", "STUB_DEFAULT",
        "VanillaFallbackManager#isForgeMixinFailure 恒返回 false（误对 Forge 模组自身 Mixin 触发原版回退）",
        "junit", "MixinAutoAdapterTest#reactiveFallbackSkipsForgeModMixinFailuresAndPreservesForgeAddedMethods",
        "io.github.lijiahua1024.rotcennoc.kernel.adapt.MixinAutoAdapterTest#reactiveFallbackSkipsForgeModMixinFailuresAndPreservesForgeAddedMethods",
    ),

    # 6. Compatibility Adapter Interface (适配接口, 4)
    SabotageCase(
        "t25_s27", "compat_interface", "适配接口",
        "io/github/lijiahua1024/rotcennoc/kernel/compat/CompatVersionMatcher",
        "matches", "*", "STUB_COMPAT_MATCH_TRUE",
        "CompatVersionMatcher#matches 无条件返回匹配成功（D30 适配版本范围门控失效）",
        "junit", "CompatFrameworkTest#versionMatcherSupportsSemverAndMavenRanges",
        "io.github.lijiahua1024.rotcennoc.kernel.compat.CompatFrameworkTest#versionMatcherSupportsSemverAndMavenRanges",
    ),
    SabotageCase(
        "t25_s28", "compat_interface", "适配接口",
        "io/github/lijiahua1024/rotcennoc/kernel/compat/CompatRuleEngine",
        "applyKeepVanilla", "*", "STUB_DEFAULT",
        "CompatRuleEngine#applyKeepVanilla 恒返回 false（D30 keep_vanilla 数据规则失效）",
        "junit", "CompatFrameworkTest#allFourDataRulesWorkEndToEndOnSyntheticClasses",
        "io.github.lijiahua1024.rotcennoc.kernel.compat.CompatFrameworkTest#allFourDataRulesWorkEndToEndOnSyntheticClasses",
    ),
    SabotageCase(
        "t25_s29", "compat_interface", "适配接口",
        "io/github/lijiahua1024/rotcennoc/kernel/compat/CompatRuleEngine",
        "stashRetargetInjection", "*", "STUB_DEFAULT",
        "CompatRuleEngine#stashRetargetInjection 恒返回 false（D30 retarget_injection 数据规则失效）",
        "junit", "CompatFrameworkTest#allFourDataRulesWorkEndToEndOnSyntheticClasses",
        "io.github.lijiahua1024.rotcennoc.kernel.compat.CompatFrameworkTest#allFourDataRulesWorkEndToEndOnSyntheticClasses",
    ),
    SabotageCase(
        "t25_s30", "compat_interface", "适配接口",
        "io/github/lijiahua1024/rotcennoc/kernel/compat/CompatRuleEngine",
        "applyRename", "*", "STUB_EMPTY_LIST",
        "CompatRuleEngine#applyRename 恒返回空列表（D30 rename 数据规则失效）",
        "junit", "CompatFrameworkTest#allFourDataRulesWorkEndToEndOnSyntheticClasses",
        "io.github.lijiahua1024.rotcennoc.kernel.compat.CompatFrameworkTest#allFourDataRulesWorkEndToEndOnSyntheticClasses",
    ),

    # 7. Player Cache (玩家缓存, 4)
    SabotageCase(
        "t25_s31", "player_cache", "玩家缓存",
        "io/github/lijiahua1024/rotcennoc/kernel/cache/CacheStamp",
        "matches", "*", "STUB_TRUE",
        "CacheStamp#matches 恒返回 true（玩家缓存输出文件篡改或截断不触发重生成）",
        "junit", "T25KernelFreezeCoverageTest#t25CacheStampDetectsSameSizeBitFlipAndTruncation",
        "io.github.lijiahua1024.rotcennoc.kernel.T25KernelFreezeCoverageTest#t25CacheStampDetectsSameSizeBitFlipAndTruncation",
    ),
    SabotageCase(
        "t25_s32", "player_cache", "玩家缓存",
        "io/github/lijiahua1024/rotcennoc/kernel/cache/PlayerCacheProvisioner",
        "verifyManifest", "*", "BYPASS_SHA256_EQUALS",
        "PlayerCacheProvisioner#verifyManifest 跳过 sha256File 结果比对（同尺寸字节损坏放行）",
        "junit", "T25KernelFreezeCoverageTest#t25PlayerCacheVerifyManifestDetectsBitFlipAndDotDotSegments",
        "io.github.lijiahua1024.rotcennoc.kernel.T25KernelFreezeCoverageTest#t25PlayerCacheVerifyManifestDetectsBitFlipAndDotDotSegments",
    ),
    SabotageCase(
        "t25_s33", "player_cache", "玩家缓存",
        "io/github/lijiahua1024/rotcennoc/kernel/cache/PlayerCacheProvisioner",
        "verifyManifest", "*", "REPLACE_LDC:..:__t25_disabled__",
        "PlayerCacheProvisioner#verifyManifest 禁用 '..' 路径片段拦截（未归一化相对路径放行）",
        "junit", "T25KernelFreezeCoverageTest#t25PlayerCacheVerifyManifestDetectsBitFlipAndDotDotSegments",
        "io.github.lijiahua1024.rotcennoc.kernel.T25KernelFreezeCoverageTest#t25PlayerCacheVerifyManifestDetectsBitFlipAndDotDotSegments",
    ),
    SabotageCase(
        "t25_s34", "player_cache", "玩家缓存",
        "io/github/lijiahua1024/rotcennoc/kernel/remap/ForgeModRemapper",
        "kernelFingerprint", "()Ljava/lang/String;", "STUB_CONSTANT_STR:modremap-v9-47.4.32",
        "ForgeModRemapper#kernelFingerprint 恒返回固定版本串（内核 JAR 变更不刷新模组重映射缓存）",
        "junit", "T25KernelFreezeCoverageTest#t25KernelFingerprintIncludesArtifactDigestAndChangesWithJarContent",
        "io.github.lijiahua1024.rotcennoc.kernel.T25KernelFreezeCoverageTest#t25KernelFingerprintIncludesArtifactDigestAndChangesWithJarContent",
    ),

    # 8. FRAPI Rendering Bridge (FRAPI 桥接, 4)
    SabotageCase(
        "t25_s35", "frapi_bridge", "FRAPI 桥接",
        "io/github/lijiahua1024/rotcennoc/kernel/remap/ForgeModelFrapiSynthesizer",
        "injectIfForgeBakedModel",
        "(Lorg/objectweb/asm/tree/ClassNode;Ljava/util/Map;Ljava/util/Map;Ljava/lang/ClassLoader;Ljava/lang/String;Ljava/lang/String;)Z",
        "STUB_DEFAULT",
        "ForgeModelFrapiSynthesizer#injectIfForgeBakedModel 恒返回 false（B3 BakedModel FRAPI 方法合成失效）",
        "junit", "ArtynisFrapiBridgeTest#concreteSynthesizedMethodsOnAbstractParentOverrideShadowingInterfaceDefaults",
        "io.github.lijiahua1024.rotcennoc.kernel.remap.ArtynisFrapiBridgeTest#concreteSynthesizedMethodsOnAbstractParentOverrideShadowingInterfaceDefaults",
    ),
    SabotageCase(
        "t25_s36", "frapi_bridge", "FRAPI 桥接",
        "io/github/lijiahua1024/rotcennoc/kernel/bridge/ArtynisFrapiBridge",
        "isBridgeActive", "(Ljava/lang/Object;)Z", "STUB_DEFAULT",
        "ArtynisFrapiBridge#isBridgeActive 恒返回 false（B3 已合成 Forge 模型桥接激活判定失效）",
        "junit", "ArtynisFrapiBridgeTest#itemRenderVanillaBypassAppliesOnlyToBridgedModelsWithoutLeakingOnNativeFabricModels",
        "io.github.lijiahua1024.rotcennoc.kernel.remap.ArtynisFrapiBridgeTest#itemRenderVanillaBypassAppliesOnlyToBridgedModelsWithoutLeakingOnNativeFabricModels",
    ),
    SabotageCase(
        "t25_s37", "frapi_bridge", "FRAPI 桥接",
        "io/github/lijiahua1024/rotcennoc/kernel/bridge/ArtynisFrapiBridge",
        "beginItemRenderVanillaBypass", "(Ljava/lang/Object;)V", "STUB_DEFAULT",
        "ArtynisFrapiBridge#beginItemRenderVanillaBypass 置空（B3 物品渲染回退递归重入保护失效）",
        "junit", "ArtynisFrapiBridgeTest#itemRenderVanillaBypassAppliesOnlyToBridgedModelsWithoutLeakingOnNativeFabricModels",
        "io.github.lijiahua1024.rotcennoc.kernel.remap.ArtynisFrapiBridgeTest#itemRenderVanillaBypassAppliesOnlyToBridgedModelsWithoutLeakingOnNativeFabricModels",
    ),
    SabotageCase(
        "t25_s38", "frapi_bridge", "FRAPI 桥接",
        "io/github/lijiahua1024/rotcennoc/kernel/bridge/ArtynisFrapiBridge",
        "isFrapiAvailable", "(Ljava/lang/ClassLoader;Z)Z", "STUB_TRUE",
        "ArtynisFrapiBridge#isFrapiAvailable 恒返回 true（无 FRAPI / 专用服务端环境误启用渲染桥）",
        "junit", "ArtynisFrapiBridgeTest#isolatedNoFrapiAndNoClientClassLoaderLoadsAndReflectsBridgeCleanly",
        "io.github.lijiahua1024.rotcennoc.kernel.remap.ArtynisFrapiBridgeTest#isolatedNoFrapiAndNoClientClassLoaderLoadsAndReflectsBridgeCleanly",
    ),
)


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        while chunk := f.read(1 << 16):
            h.update(chunk)
    return h.hexdigest()


def javac17_exe() -> str:
    j_exe = Path(java17_exe())
    cand = j_exe.with_name("javac.exe" if os.name == "nt" else "javac")
    if cand.exists():
        return str(cand)
    return "javac"


def assert_kernel_main_untouched() -> None:
    proc = subprocess.run(
        ["git", "diff", "--name-only", "HEAD", "--", "kernel/src/main"],
        cwd=ROOT,
        text=True,
        capture_output=True,
        check=True,
    )
    dirty = [ln.strip() for ln in proc.stdout.splitlines() if ln.strip()]
    if dirty:
        raise RuntimeError(f"kernel/src/main/ must remain read-only, found modified files: {dirty}")


def ensure_cache_and_builds(need_game: bool, skip_setup_cache: bool, low_priority: bool) -> None:
    env = jdk17_env()
    rw = gradlew_cmd(ROOT)

    if need_game and not skip_setup_cache:
        marker = CACHE / "downloads" / "intermediary-1.20.1-v2.jar"
        forge_cli = CACHE / "forge-client"
        if not marker.is_file() or not forge_cli.is_dir():
            for attempt in range(1, 4):
                rc = run_subprocess(
                    [sys.executable, str(ROOT / "tools" / "setup_cache.py"), "--skip-mods"],
                    cwd=ROOT,
                    env=env,
                    low_priority=low_priority,
                ).returncode
                if rc == 0:
                    break
                if attempt == 3:
                    raise RuntimeError("setup_cache.py --skip-mods failed after 3 attempts")
                time.sleep(5)

    gradle_tasks = [":kernel:jar", ":kernel:remapJar", ":kernel:testClasses"]
    if need_game:
        gradle_tasks.extend([":patches:build", ":verifier:jar"])
    print(f"[t25-sabotage] Building clean artifacts: {' '.join(gradle_tasks)}", flush=True)
    run_subprocess(
        [*rw, "--no-daemon", *gradle_tasks],
        cwd=ROOT,
        env=env,
        check=True,
        low_priority=low_priority,
    )

    if not KERNEL_DEV_JAR.is_file() or not KERNEL_REMAP_JAR.is_file():
        raise FileNotFoundError(f"Expected built kernel jars missing: {KERNEL_DEV_JAR}, {KERNEL_REMAP_JAR}")

    if need_game:
        tw = gradlew_cmd(ROOT / "testmods")
        testmod_jar = ROOT / "testmods" / "build" / "libs" / "rotcennoc-testmod-0.1.0.jar"
        harness_jar = ROOT / "verifier" / "harness" / "build" / "libs" / "rotcennoc-verifier-harness-0.1.0.jar"
        client_only_jar = ROOT / "testmods" / "modloading-test" / "build" / "libs" / "test-client-only-0.1.0.jar"
        if not testmod_jar.is_file():
            run_subprocess([*tw, "--no-daemon", "build"], cwd=ROOT / "testmods", env=env, check=True, low_priority=low_priority)
        if not harness_jar.is_file():
            run_subprocess(
                [*tw, "-p", str(ROOT / "verifier" / "harness"), "--no-daemon", "build"],
                cwd=ROOT / "verifier" / "harness",
                env=env,
                check=True,
                low_priority=low_priority,
            )
        if not client_only_jar.is_file():
            run_subprocess(
                [*tw, "-p", str(ROOT / "testmods" / "modloading-test"), "--no-daemon", "assemble"],
                cwd=ROOT / "testmods" / "modloading-test",
                env=env,
                check=True,
                low_priority=low_priority,
            )


def resolve_jar_backed_test_classpath(low_priority: bool) -> list[str]:
    TASK25_DIR.mkdir(parents=True, exist_ok=True)
    init_gradle = TASK25_DIR / "print_test_cp.init.gradle"
    cp_out = TASK25_DIR / "kernel_test_cp.txt"
    if cp_out.exists():
        cp_out.unlink()

    cp_out_groovy = str(cp_out.resolve()).replace("\\", "/")
    init_gradle.write_text(
        "\n".join([
            "gradle.projectsEvaluated {",
            "    rootProject.project(':kernel') {",
            "        tasks.register('t25PrintTestClasspath') {",
            "            doLast {",
            f"                def out = new File('{cp_out_groovy}')",
            "                out.parentFile.mkdirs()",
            "                out.setText(sourceSets.test.runtimeClasspath.files.collect { it.absolutePath }.join('\\n'), 'UTF-8')",
            "            }",
            "        }",
            "    }",
            "}",
        ]) + "\n",
        encoding="utf-8",
    )

    env = jdk17_env()
    rw = gradlew_cmd(ROOT)
    run_subprocess(
        [*rw, "--no-daemon", "--init-script", str(init_gradle), ":kernel:t25PrintTestClasspath", "-q"],
        cwd=ROOT,
        env=env,
        check=True,
        low_priority=low_priority,
    )

    raw_entries = [ln.strip() for ln in cp_out.read_text(encoding="utf-8").splitlines() if ln.strip()]
    excluded_dirs = {
        (ROOT / "kernel" / "build" / "classes" / "java" / "main").resolve(),
        (ROOT / "kernel" / "build" / "resources" / "main").resolve(),
    }

    filtered: list[str] = [str(KERNEL_DEV_JAR.resolve())]
    for entry in raw_entries:
        p = Path(entry).resolve()
        if p in excluded_dirs:
            continue
        if p.name.startswith("artynis-rotcennoc-kernel-") and p.suffix == ".jar":
            continue
        if p.exists():
            filtered.append(str(p))
    return filtered


def compile_sabotage_java_tools(base_cp: list[str], low_priority: bool) -> list[str]:
    if TOOL_CLASSES.exists():
        shutil.rmtree(TOOL_CLASSES)
    TOOL_CLASSES.mkdir(parents=True, exist_ok=True)

    sources = [
        str(ROOT / "tools" / "java" / "Task25KernelSaboteur.java"),
        str(ROOT / "tools" / "java" / "Task25JUnitSabotageRunner.java"),
    ]
    run_subprocess(
        [
            javac17_exe(),
            "--release", "17",
            "-encoding", "UTF-8",
            "-cp", os.pathsep.join(base_cp),
            "-d", str(TOOL_CLASSES),
            *sources,
        ],
        cwd=ROOT,
        env=jdk17_env(),
        check=True,
        low_priority=low_priority,
    )
    return [str(TOOL_CLASSES.resolve()), *base_cp]


def run_junit_selector(
    full_cp: list[str],
    out_json: Path,
    selectors: list[str],
    low_priority: bool,
) -> tuple[int, dict | None, str]:
    if out_json.exists():
        out_json.unlink()
    proc = subprocess.run(
        [
            java17_exe(),
            "-Xmx1G",
            f"-Dartynis.root={ROOT}",
            "-cp", os.pathsep.join(full_cp),
            "Task25JUnitSabotageRunner",
            str(out_json),
            *selectors,
        ],
        cwd=ROOT,
        env=jdk17_env(),
        text=True,
        capture_output=True,
        timeout=180,
    )
    rec = json.loads(out_json.read_text(encoding="utf-8")) if out_json.is_file() else None
    combined = (proc.stdout or "") + ("\n" + proc.stderr if proc.stderr else "")
    return proc.returncode, rec, combined.strip()


def apply_bytecode_sabotage(
    full_cp: list[str],
    clean_src_jar: Path,
    dst_jar: Path,
    case: SabotageCase,
    meta_json: Path,
) -> dict:
    if meta_json.exists():
        meta_json.unlink()
    proc = subprocess.run(
        [
            java17_exe(),
            "-cp", os.pathsep.join(full_cp),
            "Task25KernelSaboteur",
            str(clean_src_jar),
            str(dst_jar),
            case.target_class,
            case.target_method,
            case.target_desc,
            case.op,
            str(meta_json),
        ],
        cwd=ROOT,
        env=jdk17_env(),
        text=True,
        capture_output=True,
        timeout=60,
    )
    if proc.returncode != 0 or not meta_json.is_file():
        raise RuntimeError(
            f"Task25KernelSaboteur failed for {case.case_id} (rc={proc.returncode}):\n"
            f"{proc.stdout}\n{proc.stderr}"
        )
    return json.loads(meta_json.read_text(encoding="utf-8"))


def clear_remapped_caches() -> None:
    for rel in ("remapped", "task07-c1-remapped"):
        p = CACHE / rel
        if p.exists():
            shutil.rmtree(p)


def run_game_check(case: SabotageCase, max_threads: int, low_priority: bool) -> tuple[int, str]:
    tokens = case.check_target.split()
    script_rel = tokens[0]
    extra_args = tokens[1:]
    cmd = [
        sys.executable,
        str(ROOT / script_rel),
        *extra_args,
        "--max-threads", str(max_threads),
        "--low-priority" if low_priority else "--no-low-priority",
    ]
    log_path = SABOTAGE_WORK / f"{case.case_id}_game.log"
    with log_path.open("w", encoding="utf-8", errors="replace") as lf:
        proc = run_subprocess(
            cmd,
            cwd=ROOT,
            env=jdk17_env(),
            stdout=lf,
            stderr=subprocess.STDOUT,
            timeout=600,
            low_priority=low_priority,
        )
    tail_lines = log_path.read_text(encoding="utf-8", errors="replace").splitlines()[-25:]
    return proc.returncode, "\n".join(tail_lines)


def main() -> None:
    parser = argparse.ArgumentParser(description="Task 25 Criteria 2 & 3 one-command kernel sabotage runner")
    parser.add_argument("--ids", default="", help="Optional comma-separated subset of t25_sXX IDs")
    parser.add_argument("--skip-setup-cache", action="store_true")
    parser.add_argument("--actions-run-id", default=os.environ.get("GITHUB_RUN_ID", "local"))
    parser.add_argument("--out", default=str(TASK25_DIR / "sabotage_summary.json"))
    parser.add_argument("--max-threads", type=int, default=default_max_threads())
    parser.add_argument("--low-priority", action=argparse.BooleanOptionalAction, default=default_low_priority())
    args = parser.parse_args()

    wanted_ids = {x.strip() for x in args.ids.split(",") if x.strip()}
    selected_cases = [c for c in SABOTAGE_CASES if not wanted_ids or c.case_id in wanted_ids]
    if not selected_cases:
        raise SystemExit(f"No matching sabotage cases for --ids={args.ids!r}")

    assert_kernel_main_untouched()
    need_game = any(c.kind == "game" for c in selected_cases)
    ensure_cache_and_builds(need_game=need_game, skip_setup_cache=args.skip_setup_cache, low_priority=args.low_priority)

    SABOTAGE_WORK.mkdir(parents=True, exist_ok=True)
    clean_dev_backup = SABOTAGE_WORK / "clean-kernel-dev.jar"
    clean_remap_backup = SABOTAGE_WORK / "clean-kernel-remap.jar"
    shutil.copy2(KERNEL_DEV_JAR, clean_dev_backup)
    shutil.copy2(KERNEL_REMAP_JAR, clean_remap_backup)
    clean_dev_sha = sha256_file(clean_dev_backup)
    clean_remap_sha = sha256_file(clean_remap_backup)

    base_cp = resolve_jar_backed_test_classpath(low_priority=args.low_priority)
    full_cp = compile_sabotage_java_tools(base_cp, low_priority=args.low_priority)

    # Pre-flight dry-run: verify all selected bytecode sabotages apply & pass BasicVerifier up front
    print(f"[t25-sabotage] Pre-flight validating {len(selected_cases)} bytecode mutations...", flush=True)
    dry_jar = SABOTAGE_WORK / "preflight-dryrun.jar"
    for case in selected_cases:
        src_jar = clean_dev_backup if case.kind == "junit" else clean_remap_backup
        apply_bytecode_sabotage(full_cp, src_jar, dry_jar, case, SABOTAGE_WORK / f"{case.case_id}_preflight.json")
    if dry_jar.exists():
        dry_jar.unlink()

    # Clean baseline check across all unique JUnit selectors
    unique_junit_selectors = sorted({c.check_target for c in selected_cases if c.kind == "junit"})
    if unique_junit_selectors:
        print(f"[t25-sabotage] Verifying {len(unique_junit_selectors)} unique JUnit checks pass on clean kernel JAR...", flush=True)
        rc_clean, rec_clean, out_clean = run_junit_selector(
            full_cp,
            SABOTAGE_WORK / "baseline_clean_junit.json",
            unique_junit_selectors,
            low_priority=args.low_priority,
        )
        if rc_clean != 0:
            print(out_clean, flush=True)
            raise RuntimeError(f"Clean kernel failed baseline JUnit checks before sabotage (rc={rc_clean}): {rec_clean}")

    results: list[dict] = []
    t_suite0 = time.monotonic()

    for idx, case in enumerate(selected_cases, 1):
        t0 = time.monotonic()
        meta_json = SABOTAGE_WORK / f"{case.case_id}_mutation.json"
        caught = False
        rc = 0
        failure_summary = ""
        mutation_meta: dict = {}

        try:
            shutil.copy2(clean_dev_backup, KERNEL_DEV_JAR)
            shutil.copy2(clean_remap_backup, KERNEL_REMAP_JAR)

            if case.kind == "junit":
                mutation_meta = apply_bytecode_sabotage(
                    full_cp, clean_dev_backup, KERNEL_DEV_JAR, case, meta_json
                )
                junit_out = SABOTAGE_WORK / f"{case.case_id}_junit.json"
                rc, rec, raw_out = run_junit_selector(
                    full_cp, junit_out, [case.check_target], low_priority=args.low_priority
                )
                caught = (rc != 0)
                if rec and rec.get("failures"):
                    first = rec["failures"][0]
                    failure_summary = f"{first.get('test')}: {first.get('exception')}"
                else:
                    failure_summary = raw_out.splitlines()[-1] if raw_out else f"exit={rc}"
            elif case.kind == "game":
                clear_remapped_caches()
                mutation_meta = apply_bytecode_sabotage(
                    full_cp, clean_remap_backup, KERNEL_REMAP_JAR, case, meta_json
                )
                rc, tail_out = run_game_check(case, max_threads=args.max_threads, low_priority=args.low_priority)
                caught = (rc != 0)
                non_empty = [ln.strip() for ln in tail_out.splitlines() if ln.strip()]
                failure_summary = non_empty[-1] if non_empty else f"exit={rc}"
            else:
                raise ValueError(f"Unknown case kind: {case.kind}")
        finally:
            shutil.copy2(clean_dev_backup, KERNEL_DEV_JAR)
            shutil.copy2(clean_remap_backup, KERNEL_REMAP_JAR)
            if case.kind == "game":
                clear_remapped_caches()

        elapsed_ms = int((time.monotonic() - t0) * 1000)
        status_str = "CAUGHT" if caught else "MISSED"
        print(
            f"[t25-sabotage] ({idx:02d}/{len(selected_cases):02d}) {case.case_id} [{case.subsystem}] "
            f"{status_str} (exit={rc}, {elapsed_ms}ms) via {case.check_label}",
            flush=True,
        )
        results.append({
            "id": case.case_id,
            "subsystem": case.subsystem,
            "subsystem_zh": case.subsystem_zh,
            "kind": case.kind,
            "target_class": case.target_class,
            "target_method": case.target_method,
            "target_desc": mutation_meta.get("target_desc", case.target_desc),
            "op": case.op,
            "mutation_detail": mutation_meta.get("detail", ""),
            "what_changed": case.what_changed,
            "caught_by": case.check_label,
            "actions_run_id": str(args.actions_run_id),
            "caught": caught,
            "check_exit_code": rc,
            "elapsed_ms": elapsed_ms,
            "failure_summary": failure_summary[:400],
        })

    # Verify clean jars and kernel/src/main/ are untouched after the entire suite
    if sha256_file(KERNEL_DEV_JAR) != clean_dev_sha or sha256_file(KERNEL_REMAP_JAR) != clean_remap_sha:
        raise RuntimeError("Clean kernel JAR SHA-256 mismatch after restoring from sabotage backup")
    assert_kernel_main_untouched()

    caught_count = sum(1 for r in results if r["caught"])
    missed_ids = [r["id"] for r in results if not r["caught"]]
    subsystem_counts: dict[str, dict[str, int]] = {}
    for sub in REQUIRED_SUBSYSTEMS:
        sub_rows = [r for r in results if r["subsystem"] == sub]
        subsystem_counts[sub] = {
            "total": len(sub_rows),
            "caught": sum(1 for r in sub_rows if r["caught"]),
        }

    full_suite_mode = not wanted_ids
    all_subsystems_covered = all(subsystem_counts[s]["total"] > 0 for s in REQUIRED_SUBSYSTEMS)
    passed = (
        caught_count == len(results)
        and (not full_suite_mode or (len(results) >= 30 and all_subsystems_covered))
    )

    summary = {
        "passed": passed,
        "actions_run_id": str(args.actions_run_id),
        "rerun_command": "uv run --project tools python tools/verify_task25_sabotage.py",
        "total_sabotages": len(results),
        "caught_sabotages": caught_count,
        "missed_sabotages": len(results) - caught_count,
        "missed_ids": missed_ids,
        "kernel_main_untouched": True,
        "clean_dev_jar_sha256": clean_dev_sha,
        "clean_remap_jar_sha256": clean_remap_sha,
        "elapsed_ms": int((time.monotonic() - t_suite0) * 1000),
        "subsystems": subsystem_counts,
        "cases": results,
    }

    out_path = Path(args.out)
    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_text(json.dumps(summary, indent=2, ensure_ascii=False), encoding="utf-8")

    txt_lines = [
        f"Task 25 Sabotage Summary: passed={passed} caught={caught_count}/{len(results)} run_id={args.actions_run_id}",
        f"Rerun: {summary['rerun_command']}",
        "",
    ]
    for r in results:
        mark = "CAUGHT" if r["caught"] else "MISSED"
        txt_lines.append(
            f"{r['id']} | {r['subsystem_zh']} | {r['what_changed']} | {r['caught_by']} | {r['actions_run_id']} | {mark}"
        )
    txt_path = out_path.with_suffix(".txt")
    txt_path.write_text("\n".join(txt_lines) + "\n", encoding="utf-8")

    print(
        f"\n[t25-sabotage] SUMMARY: passed={passed} caught={caught_count}/{len(results)} "
        f"missed={missed_ids} -> {out_path}",
        flush=True,
    )
    if not passed:
        sys.exit(1)


if __name__ == "__main__":
    main()
