# 任务 26 冻结前审查报告：出错处理（`errors`）

日期：2026-12-31
分支：`task/26-errors`

## 1. 结论与数字

- 审计范围：`kernel/` 全部 73 个主源码文件（162 处 `catch`、51 处反射调用、16 处类字节码流读取、5 处 `ThreadLocal` 作用域）。
- 确认并修复真实缺陷 6 组（E1–E6，覆盖 12 个内核类）：修复前在运行 `52782983387`（及 `Fast Check` `52782983324`）中 6 项 JUnit 复现测试 `t26_errors_e1_*`–`e6_*` 与 7 项客户端游戏内对拍探针全部在未修复代码上失败；独立修复提交 `13298b0` 与 `dd57a9d` 后，运行 `52874760275` 中 JUnit 55/55 通过、游戏内 7/7 异常传播与真 Forge 47.4.32 一致、无 FRAPI 退化回归双端通过、发布产物扫描 0 违规，`Fast Check` `52874760229` 全绿。
- 任务 07 条件 1–5 回归：条件 1–4 运行 `52875887417` 通过（C1/C2/C4 全过，C3 为 48/50，2 项属 D31 既有项）；条件 5 运行 `52877176107`（`max-parallel: 3`）通过，9 个模组组中 8/9 通过（非渲染组 6/6、服务端组 1/1、渲染组 1/2），与 `main` 基线 `52724836449` 逐组一致，新增失败 0。
- 未测项：Windows 有桌面环境的客户端异常弹窗交互没测（远程运行器为 Linux Xvfb + Mesa 软件渲染）。

## 2. 重跑命令

- 远程重跑本方向全套检查：`gh workflow run 26-errors.yml --ref task/26-errors -f mode=errors`
- 远程重跑任务 07 条件 1–4：`gh workflow run 07-mod-loading.yml --ref task/26-errors -f mode=c1-c4`
- 远程重跑任务 07 条件 5（并发上限 3）：`gh workflow run 26-errors.yml --ref task/26-errors -f mode=task07-c5`
- 本地或 CI 单跑 JUnit 与游戏内对拍：`./gradlew --no-daemon :kernel:test --rerun-tasks`；`xvfb-run -a uv run --project tools python tools/verify_task26_errors.py --include-nofrapi`

## 3. 缺陷清单与运行记录

| 编号 | 位置与缺陷 | 复现测试 | 失败运行号 | 修复提交 | 通过运行号 |
|---|---|---|---|---|---|
| E1 | `FrapiClientModelHelper`：`ensureInit` 吞 `Throwable` 并锁死 `initialized=true`；`refreshModelDataOnMainThread`、`getCachedModelData`、`getSingleForgeRenderLayerOrNull`、`getQuads5Or3` 吞异常返回空值或 `ModelData.EMPTY`，且 `catch` 内拼接参数 `toString()` 会触发二次 `NullPointerException` 遮蔽原异常 | `T26ErrorsKernelTest#t26_errors_e1_*`；游戏内 `e1_get_cached_model_data`、`e1_refresh_model_data`、`e1_single_render_layer` | `52782983387`、`52783588838` | `13298b0`、`dd57a9d` | `52874760275` |
| E2 | `FrapiEmitterImpl`：`emitBlockQuads` 与 `emitItemQuads` 捕获 `Throwable` 后调用 `emitFallbackVanillaQuads` 静默退回三参原版面片；吞掉物品渲染层 `getRenderTypes`、图像选项 `useShaderTransparency` 与四边形 `BakedQuad#hasAmbientOcclusion` 异常 | `T26ErrorsKernelTest#t26_errors_e2_*`；游戏内 `e2_emit_block_quads`、`e2_emit_item_render_types`、`e2_emit_item_passes`、`e2_emit_quad_ao` | `52782983387` | `13298b0`、`dd57a9d` | `52874760275` |
| E3 | `ForgeModelFrapiSynthesizer#readHeaderParents`（由 `ForgeModRemapper` 与 `ForgeApiRemapper` 调用）、`EventSubclassApplier#readSuperNameFromLoader`、`SafeClassWriter#readFromClassLoader`：捕获 `Throwable` 或 `IOException` 返回 `null`，把损坏 `.class` 或流读取失败误判为类不存在，跳过桥接或帧计算 | `T26ErrorsKernelTest#t26_errors_e3_*`（同步升级 `STAMP_VERSION` 至 `v14`、`MOD_REMAP_SCHEMA_VERSION` 至 `v10`） | `52782983387` | `13298b0` | `52874760275` |
| E4 | `ForgeModRemapper#remapJar` 捕获显式声明 Mixin 配置的 JSON 解析异常后继续写出有效 `.stamp` 缓存；`ArtynisForgeBootstrap#isCustomForgeRegistry` 吞 `Throwable` 返回假 `false` | `T26ErrorsKernelTest#t26_errors_e4_*` | `52782983387` | `13298b0` | `52874760275` |
| E5 | `CompatManager#instantiateAdapter`、`ArtynisPatchInstaller#registerExternalModMixins`、`ImmediateWindowHandler` 反射调用捕获 `Throwable` 未解包 `InvocationTargetException`，且把 `Error` 降级包装为 `RuntimeException` | `T26ErrorsKernelTest#t26_errors_e5_*` | `52782983387` | `13298b0` | `52874760275` |
| E6 | `PlayerCacheProvisioner#verifyManifest` 仅对顶层 `parseString` 做异常捕获，清单 JSON 字段类型损坏或缺失时抛出未捕获异常中断 `ensure()`，无法触发缓存重建 | `T26ErrorsKernelTest#t26_errors_e6_*` | `52782983387` | `13298b0` | `52874760275` |

## 4. 任务 07 条件 1–5 与 `main` 对比

| 检查项 | `main` 基线（`52724836449`） | `task/26-errors`（`52875887417`、`52877176107`） | 新增失败 |
|---|---|---|---|
| 条件 1、2、4（发现排序、双端加载对拍、依赖缺失错误报告） | 全部通过（3/3） | 全部通过（3/3） | 0 |
| 条件 3（50 个验证器场景与撤回对拍） | 通过（48/50，D31 既有项 2） | 通过（48/50，D31 既有项 2） | 0 |
| 条件 5（前 100 模组进世界 1200 刻，9 组） | 通过：8/9 通过（NR1–NR6、SRV、渲染组 R1 通过；渲染组 R2 属 D3 既有失败 1） | 通过：8/9 通过（NR1–NR6、SRV、渲染组 R1 通过；渲染组 R2 属 D3 既有失败 1） | 0 |

## 5. 已核查无问题的出错处理路径及验证手段

- `ArtynisAdaptRuntime#bindOperation` 与 `ArtynisReflectionBridge#forName`：核实动态代理均捕获 `InvocationTargetException` 并原样抛出 `getTargetException()`，反射查找未命中原样抛出 `ClassNotFoundException`；由 `T26ErrorsKernelTest#t26_errors_clean_adaptRuntimeAndReflectionBridgePropagateTargetExceptions` 在 `52874760275` 实跑验证。
- `ThreadLocal` 异常恢复（`ArtynisFrapiBridge` 的 `ITEM_BYPASS`、`ArtynisForgeBootstrap` 的 `CURRENT_LOOT_RESOURCE_MANAGER`、`ArtynisD32Bridge` 的 `FABRIC_DATA_SCOPE_DEPTH`）：均在 `try/finally` 中清理或恢复深度，异常逃逸后不污染后续调用；由 `T26ErrorsKernelTest#t26_errors_clean_threadLocalScopesRestoreCleanlyOnException` 注入抛异常回调实跑验证。
- `ArtynisMixinErrorHandler#installTransformerWrapper`、`CompatHooks#register` 与 `PlayerCacheProvisioner` 哈希校验：诊断代理在记录日志及尝试 D24 回退失败后原样重抛原始 `Throwable`（不改异常类型），`CompatHooks` 对空 ID/空实现立即抛异常，缓存清单在字节篡改时返回 `sha256 mismatch`；由 `T26ErrorsKernelTest#t26_errors_clean_mixinErrorHandlerAndCompatHooksPreserveFailures` 实跑验证。
- `ArtynisFrapiBridge` 无 `fabric-renderer-api-v1` 缺失容错：`ClassLoader.getResource` 纯资源探测不触发类链接错误，退化为原版模型路径；由 `ArtynisFrapiBridgeTest` 与 `52874760275` 中剥离渲染 API 的客户端/服务端进世界实跑（`nofrapi_regression.passed = true`）验证。
- `ArtynisPatchInstaller#install` 启动阶段致命错误锁存（`installFailure`）与 `ForgeModDiscoverer` 损坏模组归集：前置阶段抛错后锁存 `installFailure` 并在后续入口重抛，模组校验异常写入 `LoadingModList` 交由 FML 报错界面处理；由任务 07 条件 4（`52875887417`）与 `Fast Check`（`52874760229`）实跑验证。
- `ArtynisD32Bridge#listForgeNamespaceRoot` 目录遍历 `IOException` 记录 `LOGGER.error`：反编译比对真 Forge 47.4.32 `PathPackResources#listPath` 字节码，确认原版与真 Forge 在同一位置同样记录 `LOGGER.error("Failed to list path {}", path, e)` 后返回，行为一致，由任务 07 条件 3 与条件 5 资源加载实跑验证。
