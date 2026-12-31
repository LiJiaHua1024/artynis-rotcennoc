# 任务 33 冻结前审查第二轮报告：模组之间的影响（`interplay`）

## 结论与重跑

本轮对 `kernel/` 的模组间影响路径（含第一轮审查合入的新代码）做独立审查，确认并修复 **5 个**真实内核缺陷（`t33_interplay_d1`–`d5`），动态核验 **5 条**无缺陷路径。

- 复现与修复：未改内核的复现提交 `3eb55ae` 在运行 `52912440190`（`33-interplay.yml`）与 `52912440147`（`Fast Check`）上 5 个缺陷全部按预期失败；仅改 `kernel/src/main` 的修复提交 `ec342f2`（未改动测试、构建器或工作流）在运行 `52915121272` 与 `52915121255` 上全部通过（JUnit `T33InterplayFreezeReviewTest` `7/7`、`InterplayFreezeReviewTest` `5/5`，实机对拍 `task33_interplay.json` `5/5`）。
- 任务 07 条件 1–5 回归（同时间运行的游戏作业峰值 3 个，`<= 4`）：下载原始 JSON 产物与 `main` 基线运行 `52891108068`（代码与 `75541b0` 一致的 `aa15430`）逐项核对，**新增失败 0 个**：
  - 条件 1、2、4（运行 `52917013690`）：`criterion_1=true`、`criterion_2=true`、`criterion_4=true`，与 `main` 一致。
  - 条件 3（运行 `52917013690`）：`clean_forge` `48/50`、`actual_vs_reverted_forge` `48/50`、`unexplained_scenarios=0`，50 个场景逐项结论与 `main` 完全一致（2 项 `s12b_registry_codecs`、`s15b_structures_fix` 同属 `d31_fabric_priority_scenarios`）。
  - 条件 5（运行 `52918138082`，前 100 模组 9 组 1200 刻）：`BOTH_PASSED` `7/9`（`NR1`、`NR2`、`NR4`、`NR5`、`NR6`、`R1_sodium_stack`、`SRV_server_mixins` 均 `0/0` 未忽略错误）；失败仍为 `main` 既有的 `NR3`（Architectury 液体方块供应器，`3/3`，归任务 32）与 `R2_embeddium`（Forge 版 Embeddium/Oculus，`4/7`，归 D3），非渲染组新增错误组 `0`。
- 未测项：Windows 有桌面客户端进世界没测（与 `docs/STATUS.md` 一致）；任务书指明归任务 32 的 3 类已知问题未重复计入。

重跑命令（分支 `task/33-interplay`）：

- 缺陷复现、实机对拍与动态无缺陷检查：`gh workflow run 33-interplay.yml --ref task/33-interplay -f mode=repros`（或 `./gradlew :kernel:test --tests "*T33Interplay*" --tests "*Interplay*"` 后执行 `uv run --project tools python tools/verify_task33_interplay.py`）
- 任务 07 条件 1–4：`gh workflow run 33-interplay.yml --ref task/33-interplay -f mode=c1-c4`
- 任务 07 条件 5（限并发 `max-parallel: 3`）：`gh workflow run 33-interplay.yml --ref task/33-interplay -f mode=c5-capped`

## 1. 确认并修复的内核缺陷（5 项）

| 编号 | 位置 | 根因与模组间影响 | 失败运行 | 修复提交 | 通过运行 |
|---|---|---|---|---|---|
| `t33_interplay_d1` | `ForgeModRemapper#rewriteMixinConnectorConfigCalls`、`ArtynisReflectionBridge#resolveForgeMixinConfig(s)` | 外部 Forge 模组经 `IMixinConnector` 在运行时调用 `Mixins.addConfiguration(s)` 注册通用配置名（如 `shared.mixins.json`）时绕过重映射隔离名，扁平类路径下与已登记的同名 Fabric/Forge 配置碰撞并被 Sponge 去重吞掉 | `52912440190`、`52912440147` | `ec342f2` | `52915121272`、`52915121255` |
| `t33_interplay_d2` | `ForgePackageCollisionMerger#combineFabricVariants`、`mergeAdditive` | D28 合并多 Fabric 模组自带的 `net.minecraftforge.*` 类时丢弃 `private` 字段、泛型合成 `ACC_BRIDGE` 桥接方法与 `<clinit>` 静态初始化链，导致后装模组或多态调用抛 `NoSuchFieldError`/`AbstractMethodError`/`NullPointerException` | `52912440190`、`52912440147` | `ec342f2` | `52915121272`、`52915121255` |
| `t33_interplay_d3` | `VanillaFallbackManager`、`CompatRuleEngine#replayCommittedRetargets`、`CompatManager`、`MixinAutoAdapter` | 同一 Fabric Mixin 类同时含 D30 `compat/` 已改写处理器与另一模组触发原版回退的目标方法时，`reconcileAdaptedWithFallbacks` 从适配前快照恢复字节码，抹掉已提交的 `retarget_injection` 与 `CompatClassTransformer` 改动 | `52912440190`、`52912440147` | `ec342f2` | `52915121272`、`52915121255` |
| `t33_interplay_d4` | `CompatModView`、`CompatManager#lookupModVersion`、`buildRuntimeModView` | 同模组 ID 同时存在 Forge 与 Fabric 双端信息时 `getModVersion` 固定优先返回 Fabric 版本，令 `targetLoader="forge"` 的版本区间误判跳过；且未索引 `fabric.mod.json` 的 `provides` 别名，针对别名的适配包无法激活 | `52912440190`、`52912440147` | `ec342f2` | `52915121272`、`52915121255` |
| `t33_interplay_d5` | `PatchEngine#transform`、`applyCoreModMethodTransforms`、`captureCoreModClassAdditions` | `PatchEngine` 将 Forge 自带 88 个 D17 `coremod` 方法列入 `vWork` 的 `skipExtMethodSigs`，静默跳过外部 Forge 模组对同一原版方法的 `METHOD` coremod 叠加；同时忽略外部 `CLASS` coremod 新增接口与类访问拓宽 | `52912440190` | `ec342f2` | `52915121272` |

## 2. 修复要点

1. **`t33_interplay_d1`**：在 `ForgeModRemapper` 重映射期将 1/2 参 `Mixins.addConfiguration` 与 `addConfigurations` 改写至 `ArtynisReflectionBridge.resolveForgeMixinConfig(s)`；仅当 Sponge 已登记同名配置或类路径存在多份同名资源时重定向至 `artynis_forge_<sha12>_<cfg>`，单模组无冲突时保留原名。
2. **`t33_interplay_d2`**：在 D28 合并器中保留非 Forge 私有字段（多变体同名私有字段按 `artynis$fabv<idx>$` / `artynis$fab$` 隔离命名，并移除由合成静态初始化助手赋值的静态字段 `ACC_FINAL` 以通过 Java 17 `V17` `PUTSTATIC` 校验）、保留非私有 `ACC_BRIDGE` 桥接方法、闭包复制被引用的私有/合成辅助方法并串联 `<clinit>`（跳过对 Forge 原有静态字段的重复写）。
3. **`t33_interplay_d3`**：在 `CompatRuleEngine` 克隆暂存注解并记录已提交改挂规格，通过 `VanillaFallbackManager.registerPostAutoAdaptMixinReplayer` 在回退重放原字节码后幂等重放 D30 规则与字节码转换器。
4. **`t33_interplay_d4`**：在 `CompatModView` 增加按加载器查询版本接口供 `CompatManager.lookupModVersion` 按 `targetLoader` 精确匹配，并在 `buildRuntimeModView` 第二遍用 `putIfAbsent` 登记 Fabric `provides` 别名。
5. **`t33_interplay_d5`**：在 `PatchEngine` 构建 `vWork` 时排除 Forge 自带 `"coremod"` 条目对 `skipExtMethodSigs` 的屏蔽，使外部 `METHOD` coremod 叠加在 D17 结果之上；同时捕获并应用外部 `CLASS` coremod 新增的接口与类访问标志。

## 3. 已核验无缺陷的模组间影响路径及动态验证手段

| 审查路径 | 涉及内核模块 | 动态验证手段（运行 `52915121272`） |
|---|---|---|
| 同批次两 Fabric 模组先后适配与 Layer A 主动回退重调 | `MixinAutoAdapter`、`VanillaFallbackManager` | JUnit `t33InterplayCleanIntraBatchLayerAFallbackReconcilesEarlierMixin`：双配置实跑 `adaptRegisteredConfigs`，验证后一模组触发回退时前一模组已改写 `@At` 精确退回原版且其余存活处理器保持适配 |
| D31 外部 Forge 模组 Mixin 失败不误触原版回退 | `VanillaFallbackManager#tryReactiveFallback` | JUnit `t33InterplayCleanForgeMixinFailureNeverTriggersVanillaFallback`：注入隔离名 Forge Mixin 异常栈，断言返回 `null` 且 `isMethodReverted == false`，不剥夺其他模组的 Forge 钩子 |
| D28 双源类实例字段隔离与调用方来源静态分派 | `ForgePackageCollisionMerger` | JUnit `t33InterplayCleanD28DualFacetInstanceIsolation` 与 `InterplayFreezeReviewTest`：内存 `ClassLoader` 加载合并字节码，同进程分别经 Forge/Fabric 构造器实例化并跨调用栈实测虚方法与静态分派 |
| D32 数据包来源配方 `conditions` 隔离 | `ArtynisD32Bridge`、`PatchEngine` | `verify_task33_interplay.py` 场景 `t33_interplay_clean_d32_pack_origin_recipe_conditions`：真 Forge 47.4.32 与 KnotServer 实机启动对拍，验证 Fabric 模组含 `forge:false` 的配方保留、Forge 模组同名条件配方按真 Forge 跳过 |
| 外部 Forge AT 作用于类路径预装共享库与跨模组事件继承链 | `ArtynisPatchInstaller`、`ForgeEventBusBridge` | `verify_task33_interplay.py` 场景 `d5`（`PreLibVault` 预装库 `private static final` 字段反射读写对拍一致）及 JUnit `t26InterplayCleanPathCrossModAtAndMultiJarEventHierarchy` |
