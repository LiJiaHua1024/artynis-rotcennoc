# 任务 14 报告：Sodium、Indium、Iris 渲染摸底与微内核边界结论

## 结论与重跑入口

1. **微内核冻结结论**：按现有模块边界，补入 4 项纯通用、不含任何第三方模组名的 `kernel/` 改动（B1–B4）并定好 D30 接口后，微内核即可冻结；后续全部渲染支持落在 `patches/` 和 `compat/`。
2. **Fabric Sodium + Indium + Iris 实测结论**：`Sodium 0.5.13 + Indium 1.0.36 + Iris 1.7.6` 搭配纯 Forge 模组 `artynis_render_probe` 时，现有自动适配加兜底能过启动但进世界即在 `BakedQuad#<init>` 崩溃（run `52426993872`）；扩展 R3 支持薄委托 `<init>` 后可进世界（run `52428403179`），经纯 FRAPI 桥接（零 Sodium/Indium 类引用）与 2 处钩子，7 类展示项渲染与真 Forge 47.4.32 一致（`meanRGB=(68.2,78.5,95.7)`，run `52428403179`）。
3. **开光影包结论**：3 个光影包全部加载进世界且 7 类 Forge 要素与阴影/水面渲染正确（run `52429189245`），但实测发现阴影通道重入 `LevelRenderer#renderChunkLayer` 导致 4 个地形 `RenderLevelStageEvent` 每帧触发 2 次（`76:38`、`46:23`）。
4. **Forge Embeddium / Oculus 结论**：`Window.<init>` 存在两全桥接并已实测通过（run `52429189245`）；但 `Embeddium 0.3.31` 单装下游卡在 `ClassLoader.getResourceAsStream("/...")` 前导斜杠（run `52430679300`），`Oculus 1.8.0` 仍与 3 处为保 Fabric API 留原版的冲突方法互斥，不建议列为支持目标。按 D10，对拍仅说明在测范围内未发现差异。

| 运行编号 | 提交 | 触发配置（`tools/task14_trigger.json`） | 核心产出与日志 |
|---|---|---|---|
| `52425300893` | `d28cf43` | `run_static_probe=true` | 静态扫描（394 注入）、4 路 Mixin 审计、Sodium/Indium/Iris/Forge 字节码、Embeddium+Oculus 审计 |
| `52426993872` | `f9b9b33` | `run_world_probe=true`（基线 3 组） | `real_forge`、`fabric_nosodium`、`fabric_sodium_raw`（`crash-2026-12-29_01.45.04-client.txt`） |
| `52428403179` | `f89496b` | `run_world_probe=true`（桥接 3 组） | `fabric_sodium_ctor_only`、`fabric_sodium_frapi_bridge`、`fabric_nosodium_frapi_bridge` |
| `52429189245` | `7b5248f` | `run_world_probe=true`（光影+Forge 5 组） | 3 个光影包截图与遥测；`fabric_forge_embeddium` 与 `fabric_forge_embeddium_oculus` 崩溃日志 |
| `52430679300` | `591307b` | `static_args="--quick-extras"` | `ShaderLoader`、`KnotClassLoader`、Forge `ElytraLayer`/`EntityRenderer` 补丁、Iris/Oculus Mixin 字节码 |

重跑：在分支 `task/14` 修改 `tools/task14_trigger.json`（设 `run_static_probe` 或 `run_world_probe` 与 `world_scenarios`）并推送，由 `.github/workflows/14-render-probe.yml` 执行。本分支实验代码不合并。

## 1. Fabric Sodium + Indium + Iris 启动到进世界的全部冲突

run `52425300893` 扫描 257 个 Mixin 类 / 394 条注入（122 处与 Forge 改动重叠）；4 路审计结果：`engine_off` 3 处致命 `InjectionError`，`engine_adapt_only` 1 处（`ParticleEngine#render`），`engine_full` 0 崩溃（适配 4 条含 2 条 FAPI，兜底 6 条）。叠加运行时实测共 17 处冲突或变更点：

| 归类 | 目标方法 | 涉及模组与 Mixin | 现象与解决方式 |
|---|---|---|---|
| `conflicts.json` 生效（5） | `Window#<init>` | Sodium / Iris | **已手写** `WindowMixin` 保留 `GLFW.glfwCreateWindow` |
| `conflicts.json` 生效 | `LevelRenderer#renderLevel`、`ShaderInstance#<init>`、`RebuildTask#compile` | Iris / Fabric API | **手写**（任务 13；装 Sodium 后 `RebuildTask#compile` 被绕过） |
| `conflicts.json` 生效 | `HumanoidArmorLayer#renderArmorPiece` | Iris / Geckolib | **手写**（任务 15，与下方 `renderTrim` 联动） |
| 现有通用适配通过（2） | `ChunkRenderDispatcher#<init>`（5->6 参） | Sodium `ChunkBuilderMixin#modifyThreadPoolSize` | **现有 R3 通用适配** 自动改挂重载（run `52425300893`） |
| 现有通用适配通过 | `SpriteContents#<init>`（4->5 参） | Sodium `SpriteContentsMixin#sodium$beforeGenerateMipLevels` | **现有 R3 通用适配** 自动改挂重载（run `52425300893`） |
| 静默失效致崩（1） | `BakedQuad#<init>`（5->6 参薄委托） | Sodium `BakedQuadMixin#init`（`@Inject(RETURN)`） | 审计 0 报错但从不执行，进世界首块即 NPE（run `52426993872`）；**扩展 R3** 改挂 6 参构造器后通过（run `52428403179`） |
| 部分适配后兜底（1） | `ParticleEngine#render` | Iris `MixinParticleEngine` | `iris$changeParticleShader` 走 R3，但 `iris$selectParticlesToRender` 重定向被 Forge 删掉的 `RENDER_ORDER`，触发 `PRE_MIXIN` 兜底，丢自定义 `IParticleRenderType` 与视锥剔除；需**手写**进 `conflicts.json` |
| `@Overwrite` 兜底（5） | `LevelRenderer#renderChunkLayer` | Sodium `WorldRendererMixin` | 触发 `PRE_MIXIN` 兜底，丢 5 个地形 `RenderLevelStageEvent`；**手写** `priority=1500` `@Inject(TAIL)` 可叠加恢复（run `52428403179`） |
| `@Overwrite` 兜底 | `LevelRenderer#renderClouds` | Sodium `WorldRendererMixin` | 触发 `PRE_MIXIN` 兜底，丢 `DimensionSpecialEffects.renderClouds`；**手写** `priority=1500` `@Inject(HEAD, cancellable=true)` 恢复 |
| `@Overwrite` 兜底 | `SpriteContents$InterpolationData#uploadInterpolatedFrame` | Sodium `SpriteContentsInterpolationMixin` | 触发 `PRE_MIXIN` 兜底，丢非 2 次幂 mip 越界保护 `l < 1 \|\| i1 < 1`；进 `compat/sodium` |
| `@Overwrite` 兜底 | `Biome#getGrassColor`、`Biome#getFoliageColor` | Sodium `BiomeMixin` | 触发 `PRE_MIXIN` 兜底；`@Overwrite` 晚于 D17 `field_to_method` coremod，直读原字段绕过 `getModifiedSpecialEffects()`；进 `compat/sodium` |
| 隐性失效陷阱（1） | `HumanoidArmorLayer#renderTrim` | Iris `MixinHumanoidArmorLayer#changeTrimTemp` | 挂在旧 7 参签名上；任务 15 恢复 Forge `renderArmorPiece` 调新重载后将静默失效，需在 `patches/` 联动**手写** |
| 无害站点变化（2） | `ElytraLayer#render`、`EntityRenderer#renderNameTag` | Iris `changeId2`、`resetId`（`RETURN` 2->1） | run `52430679300` 核对 Forge 补丁仅把提前 return 折叠到末尾单一 return，语义等价，无需改动 |

## 2. 进世界渲染对比、Sodium 绕过接口与 Indium 桥接边界

自写纯 Forge 模组 `artynis_render_probe` 在 960x540 棋盘格场景布置 7 项：1. `IGeometryLoader` 阶梯棱柱；2. `ModelDataBlockEntity` 方块（收到 `ModelData` 显绿勾，否则红叉）；3. JSON `"render_type": "cutout"` 绿框；4. `ItemBlockRenderTypes.setRenderLayer` 半透明蓝块；5. `ChunkRenderTypeSet` 多层方块（品红实心核 + 黄半透明壳）；6. 展示框物品 + `IClientItemExtensions` BEWLR 方块；7. 自定义实体。

| 场景（运行编号） | 视觉通过 | `meanRGB` | `ModelData` 命中/丢失 | 多层 `solid`/`trans`/`null` | BEWLR / 实体调用 | 地形 5 阶段 / 总阶段数 | 截图 |
|---|---:|---|---:|---|---:|---|---|
| 真 Forge 47.4.32（`52426993872`） | 7/7 | `(68.2,78.5,95.7)` | `3 / 0` | `3 / 3 / 0` | `78 / 78` | `86 / 11` | [01-real-forge.png](14-render-probe/01-real-forge.png) |
| Fabric 无 Sodium 基线（`52426993872`） | 3/7 | `(68.2,78.4,95.7)` | `0 / 3` | `0 / 0 / 3` | `0 / 74` | `83 / 6` | [02-fabric-nosodium-baseline.png](14-render-probe/02-fabric-nosodium-baseline.png) |
| Sodium 仅修 `BakedQuad`（`52428403179`） | 3/7 | `(68.2,78.4,95.7)` | `0 / 1` | `0 / 0 / 2` | `0 / 85` | `0 / 1` | [03-sodium-ctor-only.png](14-render-probe/03-sodium-ctor-only.png) |
| Sodium+Indium+FRAPI 桥（`52428403179`） | 7/7 | `(68.2,78.5,95.7)` | `1 / 0` | `2 / 2 / 0` | `74 / 74` | `84 / 6` | [04-sodium-frapi-bridge.png](14-render-probe/04-sodium-frapi-bridge.png) |
| 无 Sodium+Indigo+同套桥（`52428403179`） | 7/7 | `(68.2,78.5,95.7)` | `3 / 0` | `3 / 3 / 0` | `86 / 86` | `94 / 6` | 与 `04` 一致（见 run `52428403179`） |

说明：基线（`02`）与仅修构造器（`03`）均只通过棱柱、普通物品、实体 3 项，且 cutout 洞在 `03` 呈实心绿底（Sodium `SpriteContentsMixin` 填充了透明像素 RGB 且 solid 层忽略 alpha）。启用 FRAPI 桥与试验钩子后（`04`），7 项全部恢复，与真 Forge（`01`）一致。

- **Sodium 绕过的 Forge 接口**：`IForgeBakedModel#getRenderTypes`（JSON `"render_type"`、`BLOCK_RENDER_TYPES`、`ChunkRenderTypeSet` 多层）、`ModelDataManager` 与 `getModelData`、5 参 `getQuads(..., ModelData, RenderType)`、`useAmbientOcclusion(state, rt)`、`BakedQuad#hasAmbientOcclusion()`、`BlockState.getLightEmission(level, pos)`、`ForgeFaceData` 顶点光照/着色、`LiquidBlockRenderer`、`BlockEntity.getRenderBoundingBox()`，以及第 1 节 5 处 `@Overwrite`。
- **Indium（FRAPI）可零模组依赖桥接的接口**：单/多层 `getRenderTypes`（`BlendMode.fromRenderLayer`）、`ModelDataManager` 快照（主线程 flush + `ConcurrentHashMap` 无锁读）与 `getModelData`、5 参 `getQuads`、`useAmbientOcclusion(state, rt)` 与单面 `hasAmbientOcclusion`（`MaterialFinder`）、JSON `"render_type"`、`ForgeFaceData` 顶点色/光。同套代码同时覆盖 Indium 与 Indigo。实现关键：Indium 在 `BakedModel` 接口写了 `default emitBlockQuads` 会遮蔽 `FabricBakedModel` 默认方法，需在具体类层覆盖（`SimpleBakedModel` Mixin + `ForgeModRemapper` 对 Forge 动态模型类合成具体方法）；单层 `setRenderLayer` 同步桥到 `ItemBlockRenderTypes.getChunkRenderType` 可走 Sodium 快路径。
- **Indium 补不了的缺口与补处**：
  1. `BakedQuad#<init>` 漏执行 -> `kernel/adapt/` 扩展 R3（已验证）。
  2. 自定义流体贴图/着色（`IClientFluidTypeExtensions`） -> `sodium_bytecode.txt`（run `52425300893`）证实 Sodium `FluidRenderer` 原生调用 Fabric `FluidRenderHandlerRegistry`，只需在 `patches/` 注册 `FluidRenderHandler` 桥接（仅每像素流体 alpha 与 `shouldDisplayFluidOverlay` 需 `compat/sodium`；真实自定义流体「没测」）。
  3. `ItemRenderer#render`（BEWLR/多 pass）与 `LevelRenderer#renderLevel`（非地形 5 阶段） -> 任务 13 `patches/`。
  4. `renderChunkLayer` 与 `renderClouds` -> `patches/` 高优先级 Mixin（`renderChunkLayer` 已验证，`renderClouds` 「没测」）。
  5. 动态 `getLightEmission(level, pos)`、`Biome` 双色、`SpriteContents$InterpolationData`、`BlockEntity.getRenderBoundingBox` -> `compat/sodium`（均「没测」）。

## 3. 开光影包后的结果与新问题

run `52429189245`（Mesa 26.2 llvmpipe，OpenGL 4.6）在开启 FRAPI 桥与 `renderChunkLayer` 钩子下测试 3 个光影包，均正常进入世界并完整渲染 7 类 Forge 要素与水面/阴影，无 Artynis 新增 GL 或着色器编译错误（Complementary 4 条 `BIOME_PALE_GARDEN` 等为 1.21+ 可选 uniform 警告）：

| 光影包（run `52429189245`） | 结果与 `meanRGB` | `ModelData` 命中/丢失 | `after_solid` / `after_level` | 截图 |
|---|---|---:|---:|---|
| `Complementary Reimagined r5.10.1` | 7/7，`(139.9,138.8,127.0)` | `1 / 0` | `46 / 23`（2:1） | [05-iris-complementary.png](14-render-probe/05-iris-complementary.png) |
| `MakeUp - Ultra Fast 9.6c` | 7/7，`(78.8,88.6,94.9)` | `1 / 0` | `76 / 38`（2:1） | [06-iris-makeup.png](14-render-probe/06-iris-makeup.png) |
| `artynis_probe_shader`（内置无阴影地形） | 7/7，`(75.3,83.0,97.8)` | `1 / 0` | `94 / 94`（1:1） | 见 run `52429189245` 产物 |

- **实测新问题（阴影通道双倍触发 `RenderLevelStageEvent`）**：run `52430679300` 与 `iris_bytecode.txt` 证实 Iris `ShadowRenderer.renderShadows` 在 `ShadowRenderer.ACTIVE=true` 期间重入调用 4 次 `LevelRenderer#renderChunkLayer`（`solid`/`cutout_mipped`/`cutout`/`translucent`，不含 `tripwire`），使高优先级 `@Inject(TAIL)` 每帧触发 2 次（第一次处于阴影相机与阴影 FBO 状态）。解法：`kernel/` 暴露阴影通道谓词注册口，由 `compat/iris` 注册 `IrisApi::isRenderingShadowPass` 跳过。
- **静态发现（`block.properties` 改层优先级）**：Iris `MixinItemBlockRenderTypes` 在 `getChunkRenderType` 头部注入光影包自定义层（run `52430679300`）；FRAPI 桥若直接走 Forge `getRenderTypes` 会覆盖该改层，需由 `compat/iris` 提供覆写查询（本轮「没测」）。
- **未测项**：粒子与自定义 `IParticleRenderType`（**没测**）、盔甲纹饰 `renderTrim`（**没测**）、Forge 自定义 `ShaderInstance` 与 Iris 交互（等任务 13，**没测**）、PBR 法线/高光贴图与复杂动态实体批量渲染（**没测**）。

## 4. Forge 版 Embeddium 与 Oculus 的两全评估

- **`Window.<init>` 有两全方案（已验证）**：保留 D8 原版 `GLFW.glfwCreateWindow`（不破坏 Fabric Sodium/Iris），在 `ForgeModRemapper` 重映射 Forge Mixin 时，将 `@Redirect` `ImmediateWindowHandler.setupMinecraftWindow(...)` 改写为指向 `GLFW.glfwCreateWindow(...)` 并经 `ArtynisWindowBridge` 包装 4 个 `Supplier`。run `52429189245` 证实 Forge `Embeddium 0.3.31` 单装及 `Embeddium + Oculus 1.8.0` 均顺利通过 `Window.<init>`。
- **Forge `Embeddium 0.3.31` 单装下游**：原审计 270/271 通过（run `52425300893`）；过 `Window.<init>` 后跑通全部 FML 生命周期（`DONE`）、进标题、建展示台并进世界，首帧崩溃于 `ShaderLoader.getShaderSource` 抛出 `Shader not found: /assets/sodium/shaders/blocks/block_layer_opaque.vsh`（run `52429189245` `crash-2026-12-29_02.01.09-client.txt`）。run `52430679300` 证实文件在 jar 内，根因是 `ShaderLoader` 调 `ClassLoader.getResourceAsStream("/assets/...")` 带前导 `/`，Forge `ModuleClassLoader` 容忍而 Fabric `KnotClassLoader`/`URLClassLoader` 拒绝前导 `/`。此项为通用 `kernel/` 缺口，修后 Embeddium 单装进帧渲染结果「没测」。
- **Forge `Oculus 1.8.0` 下游（无法与 Fabric API 两全）**：过 `Window.<init>` 后仍撞上 3 处为保 Fabric API 保留原版的 D8 生效冲突方法：`LevelRenderer#renderLevel`（重定向 6 参 `ParticleEngine.render`）、`RebuildTask#compile`（`LocalCapture` 依赖 Forge `ModelData`/`RenderType` 局部变量）、`HumanoidArmorLayer#renderArmorPiece`（`LocalCapture` 期望 `[ItemStack, Item, ArmorItem]`）（run `52425300893`、`52429189245`）。同时暴露内核 bug：`VanillaFallbackManager` 的 `REACTIVE` 兜底会对 Forge 模组触发，遇到 `oculus` 失败时将整类 `LevelRenderer` 退回原版，反把 `LevelRenderer.getFrustum()` 剥掉引发 Embeddium 级联崩溃。
- **建议**：按 D31 正式支持 Fabric Sodium + Indium + Iris，不把 Forge Oculus 列为支持目标；但把 `ClassLoader.getResource*` 前导 `/` 规范化与禁止 `REACTIVE` 回退 Forge 模组作为通用内核修复保留，两全 `Window.<init>` 桥可选保留。

## 5. 模块归属、微内核冻结与 D15/D8 改动选项

微内核在补齐 B1–B4（均不含任何模组名）后即可冻结，B5–B11 全部落在 `patches/` 与 `compat/`。

- **D15 模块边界**：
  - **选项 A（推荐）**：修订 D15，允许 `patches/` 依赖 D2 已钉死的 Fabric API 客户端公开接口（`fabric-renderer-api-v1`、`fabric-rendering-fluids-v1`），`kernel/` 仅暴露无模组名的桥接 SPI 或 `compileOnly` 可选接口（无 FRAPI 时降级跳过）。代价：依赖面仅增加 Fabric 必装底座的公开 API，一套桥同时服务 Indium（Sodium）与 Indigo（无 Sodium）。
  - **选项 B**：不改 D15，把全部模型桥移入 `compat/sodium` 直接调 Sodium 私有 API，并在 `patches/` 另写 Indigo 桥。代价：维护双套实现且强绑定 Sodium 内部类版本。
- **D8 补丁落地策略**：
  - **选项 A（推荐）**：维持默认替换主线，在 D8 补充两条细则：(1) 对常用渲染 `@Overwrite`（`renderChunkLayer`、`renderClouds`）在 `patches/` 允许用高优先级（`priority=1500`）可叠加 `@Inject` 恢复 Forge 钩子；(2) 将 `ParticleEngine#render` 移入 `conflicts.json` 手写，`HumanoidArmorLayer#renderTrim` 与 `renderArmorPiece` 合并同题。代价：冲突名单仅增 1 项。
  - **选项 B**：不增补，改由 `compat/` 接管上述钩子。代价：通用 Forge 事件与渲染钩子分散进模组适配层。

## 6. 可单独验收的工作清单

| 块 | 模块 | 修改类与方法 | 验收方式 | 依赖 | 冻结测试后可交便宜模型 |
|---|---|---|---|---|---|
| B1 | `kernel/` | `Rule3DelegateAndOverload`、`MixinAutoAdapter`（薄委托 `<init>` `@Inject(RETURN/TAIL)` 改挂） | 装 Sodium 进世界无 `BakedQuad` NPE + 撤回规则必崩单测 | 无 | 否（内核规则） |
| B2 | `kernel/` | `VanillaFallbackManager`（禁止 `REACTIVE` 对 Forge 模组回退）、`ForgeModRemapper`（`ClassLoader.getResource*` 前导 `/` 规范化，可选 `ArtynisWindowBridge`） | 单测：Forge Mixin 异常不剥 Forge 方法；带 `/` 资源流可读 | 无 | 否（内核边界） |
| B3 | `kernel/` | `ArtynisFrapiBridge`（公开 SPI）、`ForgeModRemapper`（Forge 动态 `BakedModel` 合成具体 FRAPI 方法）、`ArtynisRenderHooks`（阴影通道谓词口） | 单测：具体方法优先于接口默认方法；无 FRAPI 启动不崩 | B1、D15 修订 | 否（内核接口） |
| B4 | `kernel/` | D30 `compat/` 加载器（按模组 ID+版本范围启用数据规则、条件 Mixin 与 `ArtynisRenderHooks` 回调） | 假模组 ID 或错版本不生效并记日志，匹配版本生效 | 无 | 否（内核接口） |
| B5 | `patches/` | `SimpleBakedModelMixin`、`ItemBlockRenderTypesMixin`、`ClientLevelMixin`（`ModelDataManager` 快照） | `artynis_render_probe` 7 项场景在 Sodium+Indium 与 Indigo 下对拍真 Forge 截图全过 | B3、任务 13 | 是（场景已冻结） |
| B6 | `patches/` | 流体桥接注册 `FluidRenderHandlerRegistry`（转发 `IClientFluidTypeExtensions` 贴图/着色） | 自写 Forge 自定义流体测试模组在 Sodium 与真 Forge 截图对拍 | D15 修订 | 是 |
| B7 | `patches/` | `LevelRenderer` 高优先级 Mixin（`renderChunkLayer` 5 阶段查 `isShadowPass`；`renderClouds` 调 `DimensionSpecialEffects.renderClouds`） | Sodium 下 5 阶段全触发、自定义云回调触发，撤回必失败 | B3、D8 修订 | 是 |
| B8 | `patches/` | `ParticleEngine#render`（进 `conflicts.json`）；`HumanoidArmorLayer#renderArmorPiece` + `renderTrim` | 装 Iris 触发自定义 `IParticleRenderType`、视锥剔除与盔甲纹饰 ID 测试 | 任务 15、D8 修订 | 是 |
| B9 | `compat/iris/` | 注册 `IrisApi::isRenderingShadowPass` 谓词；同步 `WorldRenderingSettings.getBlockTypeIds()` | 开 `Complementary` 后 4 地形阶段与 `after_level` 计数 1:1；`block.properties` 改层生效 | B4、B5、B7 | 是 |
| B10 | `compat/sodium/` | `BiomeMixin` 改读 `getModifiedSpecialEffects()`/`ClimateSettings`、`SpriteContentsInterpolationMixin` mip 越界保护 | BiomeModifier 改草/叶色与非 2 次幂动画贴图在 Sodium 下与真 Forge 一致 | B4 | 是 |
| B11 | `compat/sodium/` | Sodium `BlockRenderer`/`LightDataAccess` 动态 `getLightEmission(level,pos)`、`BlockEntity.getRenderBoundingBox`、流体 alpha/`shouldDisplayFluidOverlay` | 3 项最小 Forge 测试方块/流体在 Sodium 与真 Forge 截图对拍一致 | B4、B6 | 是 |
