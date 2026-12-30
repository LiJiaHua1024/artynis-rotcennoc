# 任务 24 报告：渲染内核两项（B1、B3）、Windows 缓存与物品渲染返工

## 1. 结论、核对数字与重跑入口

最终代码提交 `8183b16`（已合入 `origin/main` `39054fd`）。返工与原过关条件 1–3 全部通过，全部数字来自下载核对的原始产物：

1. **返工（物品渲染与 `c11_item_renderer` 对拍）**：通过。
   - **实验核对审阅者判断（修前 run `52686117027`，提交 `f752bc9`）**：真 Forge 47.4.32 渲染 `ConcretePanelBakedModel` 物品返回 `["solid|minecraft:textures/atlas/blocks.png", "translucent|minecraft:textures/atlas/blocks.png"]`（`vertex_count=8`，`getRenderTypes` 被 `ItemRenderer#m_115143_` 调 2 次，`fabulous=true`）。修前在默认 FRAPI 与外部渲染器下均变为 `["entity_cutout|...", "entity_translucent_cull|..."]`。**半证实半修正**：前半证实——合成的 `isVanillaAdapter()==false` 使 Indigo/外部渲染器的 `ItemRenderer` mixin 在 `BakedModel.isCustomRenderer()` 处提前拦截并 `cancel`，绕过了 `ItemRendererConflictMixin`；后半由调用栈修正——`getRenderTypes(ItemStack, boolean)` **仍被调了 2 次**，调用方是 `FrapiEmitterImpl#emitItemQuads`（且传入错误的 `fabulous=false`），失真原因在于 FRAPI 物品路径只能映射到 5 值 `BlendMode`，而 Indigo/外部渲染器 `ItemRenderContext#getVertexConsumer` 硬编码仅返回 `entity_cutout` 与 `entity_translucent_cull`。
   - **修后对拍（提交 `8183b16`）**：`22-client-mod-conflicts.yml` `g4`（run `52691284992`）通过，`c11_item_renderer` `PASS`，撤回捕获 `3/3`，`fabric_mod_audit.ok=true`（`modernfix` 112 注入、`moreculling` 28 注入均 0 退回 0 崩）。`20-client-render-conflicts.yml` `c20_rebuild`（run `52691279679`）通过，`c22_rebuild_task` `forge_parity_ok=true`、`fabric_parity_ok=true`（`indigo_emit_hits=1`，`fabric_extra_errors=[]`）。
2. **过关条件 1（B1、B3 复现、物品层对照、撤回与无 FRAPI 启动）**：通过（初始修前 `52525672614`；返工修前 `52686117027`；最终 `52691240866`）。
   - **B1**：修前 `r3_adapted_handlers=0`、`0/6` 并抛 NPE；修后 `r3_adapted_handlers=2`、`6/6` 且每实例仅 1 次，撤回退回 `0/6` 复现 NPE。外部渲染模组世界加载（`AANobbMI` + `Orvt0mRa`）：修前 `exit=255` NPE；修后 `exit=0` 跑满 60 服务端 / 71 客户端刻（`baked_quad_npe=false`）；撤回再次 `exit=255`。
   - **B3**：默认 FRAPI（`72,456 ms`）与外部渲染器（`73,597 ms`）下均 `is_vanilla_adapter=false`、3 个具体方法全 `true`、`tesselated_vertices=8`、`initial_block_quad_count=2`、`saw_cutout_ao_on_427=true`、`saw_translucent_ao_off_428=true`、`item_pass_tints=[101, 202]`、后台工作线程无锁读到 `777`、`shadow_hook_ok=true`、`layer_override_hook_ok=true`；新增物品渲染层对照在两种渲染器下均 `item_layers_match_forge=true`（`solid`/`translucent`、`vertex_count=8`、`fabulous=true`、调用方 `ClientModConflictBridge#bakedModelRenderTypes`、`is_vanilla_adapter_outside_render=false`）。3 项撤回全捕获（重映射合成、桥接入口、物品绕过撤回后退回 `entity_cutout`/`entity_translucent_cull`）。剥离 `fabric-renderer-api-v1` 与 `fabric-renderer-indigo` 后，服务端（`29,591 ms`）与客户端（`71,104 ms`）均 `exit=0` 进世界，`no_linkage_error=true`、`bridge_reports_frapi_available=false`。
3. **过关条件 2（Windows runner 首次生成、逐类对照与容错）**：通过（最终 run `52691290035`）。`windows-latest` 上 `:kernel:test` 通过；服务端首次生成 `33,999 ms`（186 文件 `283,430,461` B）并跑满 40 刻（总 `58,842 ms`）。Windows vs Linux 玩家缓存逐类对照：**166 个受管 jar（整文件 166/166 一致，80,832 类）+ 9 个重映射 jar（1,423 类）+ 4 个数据文件 = 82,255 类 0 差异**。7 项容错 7/7 通过（二次启动 `319 ms`）。无头 Windows 客户端首次生成 `32,507 ms`，停在 `LWJGL` 窗口创建 600 s 超时；有桌面 Windows 客户端进世界本任务「没测」。
4. **过关条件 3（全量回归与边界）**：通过。`verifier/` 零改动；`kernel/`、`patches/` 无任何第三方模组名；发布物扫描 `kernel` jar（202 项）、`patches` jar（100 项）0 禁止项。`full.yml`、任务 07 条件 1–5、任务 09、10 `repros`、15、18、19 与 `main` 比均无新增失败（峰值同时运行游戏任务 `<= 8`）。
5. **重跑入口**：
   - `gh workflow run 22-client-mod-conflicts.yml --ref task/24 -f mode=all -f group=g4`
   - `gh workflow run 20-client-render-conflicts.yml --ref task/24 -f mode=render-impl -f groups=c20_rebuild`
   - `gh workflow run 24-render-kernel.yml --ref task/24 -f mode=all`（单项 `prefix-repro|repros|windows`）；本地单跑脚本见 `tools/verify_task24_repros.py` 与 `tools/verify_task24_windows_parity.py`

## 2. 返工改动与 `patches/` 单独提交说明

原计划不改 `patches/`，返工中确认以下两处必须改动 `patches/` 才能同时保住 Forge 物品/区块渲染语义与 FRAPI 桥接，均按要求单独提交：

1. **提交 `cea4357`（`ItemRendererConflictMixin` 物品绕过作用域 + `ClientChunkRebuildBridge` 无 FRAPI 隔离）**：
   - **为何必须改 `patches/`**：同一 Forge `BakedModel`（如自定义模型或 `BakedModelWrapper`）同时用于方块渲染（外部渲染管线下必须 `isVanillaAdapter()==false` 走 `emitBlockQuads`）与物品渲染（`ItemRenderer#render` 未被外部渲染管线替换，须保留 Forge `getRenderPasses`/`getRenderTypes` 精确 `RenderType` 缓冲，不能经 FRAPI `BlendMode` 有损压缩）。因 `ItemRenderer#render` 已是 `patches/` 手写冲突 mixin，仅在 `kernel/` 内无法可靠分辨外部调用方是否处于 `ItemRenderer#render`。做法是在 `kernel/`（提交 `ddcb64a`）新增线程局部零分配作用域 `beginItemRenderVanillaBypass(model)` / `endItemRenderVanillaBypass(model)`，在 `ItemRendererConflictMixin` 中于 `PoseStack.translate`（`AFTER`，优先级无关，早于 Indigo/外部渲染器在 `isCustomRenderer` 处的注入）进入、于 `isCustomRenderer`（`AFTER`）退出；仅对 B3 桥接的 Forge 模型在此次检查内临时返回 `isVanillaAdapter()==true`，对原生 Fabric `FabricBakedModel` 立即复原状态不干扰其分发，也不影响块渲染与直接调用 `emitItemQuads`。
   - **无 FRAPI 崩溃修复**：审阅记录（`reports/20-24-review.md`）指出 `main` 对 `ClientChunkRebuildBridge` 的无 FRAPI 判断尚未实测；run `52686117027` 实测 `nofrapi_client` 在类验证阶段仍抛 `NoClassDefFoundError: FabricBakedModel`。将 `FabricBakedModel` 强转隔离至惰性嵌套类 `FrapiModelCheck` 后，run `52691240866` 无 FRAPI 客户端通过。
2. **提交 `8183b16`（`ClientChunkRebuildBridge#isFabricCustomModel` 排除 B3 桥接模型）**：
   - **为何必须改 `patches/`**：主动核查 `20-client-render-conflicts.yml` `c20_rebuild`（run `52689092011`）发现 `c22_rebuild_task` 失败（`renderTypeCalls` 长度由 13 降至 7）：在 Indigo 下 `ClientChunkRebuildBridge.isFabricCustomModel(model)` 仅判断 `!model.isVanillaAdapter()`，将 B3 桥接的 Forge 模型误判为原生 Fabric 自定义模型并改道 Indigo。在 `kernel/`（提交 `0f91e64`）暴露 `ArtynisFrapiBridge.isBridgedModel(model)` 并在 `isFabricCustomModel` 中追加 `!ArtynisFrapiBridge.isBridgedModel(model)` 后，`c22_rebuild_task` 恢复与真 Forge 一致（run `52691279679`），原生 Fabric 自定义模型仍走 Indigo，外部渲染管线仍走 `ArtynisFrapiBridge.emitBlockQuads`。

## 3. B1 改挂、Windows 文件锁与 B3 模型桥接接口说明

- **B1（`Rule3DelegateAndOverload` + `MixinAutoAdapter`）**：识别 Forge 将原版主构造器改为无字段写入的薄委托壳（最多 3 跳无分支 `this(...)` 链）且 `@Inject(RETURN/TAIL)` 会被新重载绕过的情况，经 R3A 改挂到目标重载并为捕获参数的 handler 生成转发桥。`PlayerCacheProvisioner#deleteWithRetry` 对 Windows NTFS `FileSystemException` 做最多 8 次退避重试。
- **公开入口 `io.github.lijiahua1024.rotcennoc.kernel.bridge.ArtynisFrapiBridge`**（签名仅用 `Object`/`ClassLoader`/`boolean`/`Supplier<?>`，无客户端类或 FRAPI 描述符，专用服务端与无 FRAPI 环境安全加载）：
  - `isFrapiAvailable()` / `isFrapiAvailable(ClassLoader, boolean)`：非专用服务端且同时可见 `RenderContext` 与 `BakedModel` 时为真。
  - `isBridgeActive(Object model)` / `isVanillaAdapter(Object model)` / `isBridgedModel(Object model)`：桥接激活时 `isBridgedModel` 为真、`isVanillaAdapter` 默认为假（在当前线程匹配 `beginItemRenderVanillaBypass` 作用域内临时为真）；无 FRAPI 时 `isVanillaAdapter` 恒真。
  - `beginItemRenderVanillaBypass(Object model)` / `endItemRenderVanillaBypass(Object model)`：线程局部可重入作用域，供 `ItemRendererConflictMixin` 包裹 `isCustomRenderer()` 检查，仅对桥接 Forge 模型生效；非桥接或原生 Fabric 自定义模型在 `begin` 内即刻复原状态。
  - `emitBlockQuads(...)` / `emitItemQuads(...)`：执行 Forge `ModelData`、方块层覆盖钩子、`getRenderTypes`、`useAmbientOcclusion(state, rt)`、5 参 `getQuads`、单面 AO/shade 材质映射及多 pass 物品发射。
  - `refreshModelDataOnMainThread(Object clientLevel)` / `getCachedModelData([clientLevel,] pos)`：主线程帧首刷新脏区块 `ModelData` 并标脏渲染区块，工作线程无锁读取 `modelDataCache`。
  - `getSingleForgeRenderLayerOrNull(Object blockState)`：仅当 `ItemBlockRenderTypes.getRenderLayers(state)` 恰好为单层时返回该 `RenderType`，否则返回 `null`。
- **渲染钩子 `ArtynisRenderHooks`（基于 D30 `CompatHooks`）**：`HOOK_IS_SHADOW_PASS = "artynis:render/is_shadow_pass"`（`BooleanSupplier`，供 B7 抑制阴影通道重复事件）与 `HOOK_BLOCK_LAYER_OVERRIDE = "artynis:render/block_layer_override"`（`Function<Object, Object>`，供 `emitBlockQuads` 应用光影层覆盖）。
- **重映射具体方法合成 `ForgeModelFrapiSynthesizer`（`REMAPPING_PIPELINE_VERSION = 3`）**：FRAPI 可用时，对 `BakedModel` 继承链上覆写了 6 个 `IForgeBakedModel` 扩展方法之一或继承 `BakedModelWrapper` 的类合成 `public isVanillaAdapter`/`emitBlockQuads`/`emitItemQuads`（类方法优先于外部渲染器在接口上注入的 `default` 方法）；无 FRAPI 时不合成。

```java
// 1) patches/ ItemRendererConflictMixin & ClientChunkRebuildBridge（本任务返工接入）
ArtynisFrapiBridge.beginItemRenderVanillaBypass(model); // PoseStack.translate AFTER
// ... BakedModel.isCustomRenderer (Indigo/外部渲染器在此判断 isVanillaAdapter) ...
ArtynisFrapiBridge.endItemRenderVanillaBypass(model);   // BakedModel.isCustomRenderer AFTER
boolean fabricCustom = FRAPI_PRESENT && model != null && FrapiModelCheck.isCustom(model) && !ArtynisFrapiBridge.isBridgedModel(model);
// 2) patches/ B5 & B7 / compat/ B9 接入点
ArtynisFrapiBridge.refreshModelDataOnMainThread(clientLevel);
RenderType single = (RenderType) ArtynisFrapiBridge.getSingleForgeRenderLayerOrNull(state);
if (!ArtynisRenderHooks.isShadowPass()) { /* 派发 Forge RenderLevelStageEvent */ }
ctx.registerHook(ArtynisRenderHooks.HOOK_IS_SHADOW_PASS, BooleanSupplier.class, ExternalShaderApi::isShadowPass);
ctx.registerHook(ArtynisRenderHooks.HOOK_BLOCK_LAYER_OVERRIDE, Function.class, state -> resolveOverrideLayer(state));
```

## 4. Windows runner（`windows-latest`）结果（最终 run `52691290035`）

| 检查项 | Linux 服务端基准 | Windows 服务端 | Windows 客户端探测 | 结果 |
|---|---|---|---|---|
| 首次生成 / 清单规模 | `54,878 ms` / 186 文件 (`283,430,461` B) | `33,999 ms` / 186 文件 (`283,430,461` B) | `32,507 ms` / 186 文件 | 通过 |
| Forge installer（client / server） | `32,432` / `18,126 ms` (`0/0`) | `16,408` / `15,416 ms` (`0/0`) | `16,774` / `13,627 ms` (`0/0`) | 通过 |
| 进世界 / 阻塞点 | `exit=0`，40 刻（总 `85,275 ms`） | `exit=0`，40 刻（总 `58,842 ms`） | 无头 `LWJGL` 窗口创建 600 s 超时（有桌面进世界没测） | 符合预期 |
| Windows vs Linux 逐类对照 | `linux-class-hashes.json` | 166 受管 jar（整文件 166/166，80,832 类）+ 9 重映射 jar（1,423 类，仅 ZIP 时间戳不同）+ 4 数据文件 = **82,255 类 0 差异** | — | 0 差异 |
| 7 项容错（`win-resilience.json`） | 任务 19 已验 | 二次启动 `319 ms` 零重生成；截断/篡改/重映射截断、`taskkill /F /T` 中断、断网 4 文件 URL 全过 | — | 7/7 通过 |

## 5. 最终验证与回归对照总表（代码提交 `8183b16`）

| 工作流 / 检查项 | `main` 基线 run | `task/24` run | 原始产物核对数字 | 结论 |
|---|---|---|---|---|
| `Fast Check` | — | `52691240906` | `:kernel:test`（含 B1/B3/绕过单测）、`:verifier:test`、字节码与 FAPI 审计全过 | 通过 |
| 任务 22 `g4`（`c11_item_renderer`） | `52660626954` | `52691284992` | `c11_item_renderer` `PASS`；撤回 `3/3`；`modernfix` 112 / `moreculling` 28 均 `ok=true` | 通过 |
| 任务 20 `c20_rebuild`（`c22_rebuild_task`） | `52660632887` | `52691279679` | 修前 `52689092011` 13->7 失败；修后 Forge/Fabric 双 `ok=true`，`indigo_emit_hits=1`，多出错误 0 | 通过 |
| 任务 24 `repros`（含物品层对照） | — | `52691240866` | 修前 `52686117027` 证实原因；修后 B1/B3/物品层/3 撤回/无 FRAPI 双端/发布扫描（0 禁止项）全过 | 通过 |
| 任务 24 `windows` | — | `52691290035` | Windows 首次生成、82,255 类 0 差异、7/7 容错通过（无头客户端阻塞于 LWJGL） | 通过 |
| `full.yml` `task02` / `determinism` | `52661276853` | `52693014335` / `52695065351` | 字节码 1621/1621、904+8 类 0 错；FAPI 227/146 新 0；Top-100 9 组 0 崩新 0；确定性 20/20 零差异 | 无新增失败 |
| `full.yml` `patch-reverts` / `adversarial` | `52661276853` | `52695727754` / `52697017836` | 补丁撤回 4/4 分片 `caught=89/89, unobs=2, mislabeled=0`；对抗改坏 3/3 分片 `caught=36/36, mislabeled=0` | 无新增失败 |
| 任务 07 条件 1–4 / 条件 5（Top-100） | `52660620972` / `52660615565` | `52694288968` | C1/C2/C4 全过；C3 15/18（3 已知 D31/冲突，0 未解释）；C5 **8/9**（`R1_sodium_stack` 14 模组 1200 刻 0 新错，非渲染 0 新错） | 无新增失败 |
| 任务 09 / 任务 10 `repros` | `52501264627` / `52498465609` | `52692993269` / `52692998129` | `task09_repros.json` `passed=true`；`task10_repros.json` R1–R6 + 撤回 + 兜底 `passed=true` | 无新增失败 |
| 任务 15 / 任务 18 `repros` | `52498516235` / `52498547737` | `52693002924` / `52693661777` | `task15_item0/2.json` `passed=true`；`task18_repros.json` 适配/错版本/内核缺口与撤回 `passed=true` | 无新增失败 |
| 任务 19 `all`（Linux 回归） | `52501271946` | `52696356313` | 双端首次生成进世界、166 jar / 80,832 类 0 差异、7/7 容错、发布扫描与既有检查全过 | 无新增失败 |
