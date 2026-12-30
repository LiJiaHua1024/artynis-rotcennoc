# 任务 20 报告：剩余 8 个客户端渲染冲突方法与收尾

结论：任务书 8 个客户端渲染冲突方法全部手写完成，0 个放弃、D31 下未丢弃任何 Forge 行为。6 组冻结测试共 38 处 Forge 撤回（CP74–CP111）全部判错（38/38），13 处 Fabric 注入剥离全部失败（13/13）；最终实现验证 `52549755247`（提交 `4cd5049`）6/6 组 Forge 对拍与 Fabric 对拍均通过，0 额外错误。`patches/` 中 `*ConflictMixin.java` 的 `@Redirect` 已全部替换为 `@WrapOperation` 并加入静态拦截（`cb1bd88`，`Fast Check` `52549755394` 通过）。距离方法真实模组审计 `52512233542`（`7958707`）5/5 可测模组、59/59 处注入与纯 Fabric 完全一致。全套回归（`full.yml` 4 套分批、任务 07 条件 1–5 含 Top-100 C5、任务 09、10 `repros`、11、13）全部通过，与 `main` 对比 0 新增失败。

重跑：
- 客户端渲染 6 组：`xvfb-run -a uv run --project tools python tools/verify_task20_render.py --group <c20_use_item|c20_game_render|c20_shader|c20_level_render|c20_liquid|c20_rebuild> --phase <tests|impl>`
- 距离方法审计：`uv run --project tools python tools/run_task20_reach_audit.py --out .cache/analysis/task10/task20_reach_audit.json`
- 手写标记与禁止 `@Redirect`/`@Overwrite` 检查：`uv run --project tools python tools/verify_task13_handwritten.py`

## 1. 8 个客户端渲染方法逐项结果

注：任务书写作 `Minecraft#handleKeybinds`，实际在 `patches/conflicts.json` 和 `reports/13-client-and-reach.md` 第 2 节第 25 行的冲突条目为由其调用的 `Minecraft#m_91277_`（`startUseItem`）。所有方法均为先冻结测试再写实现；实现提交未改任何测试逻辑、验证器或期望值。

| # | 方法 | 场景 | 测试冻结提交 | 实现提交 | 撤回判错 | Fabric 剥离与对拍 |
|---|---|---|---|---|---|---|
| 1 | `Minecraft#m_91277_` (`startUseItem`) | `c17_start_use_item` | `c8292bb` / `5c99705` | `30b89da` / `c48c029` | 4/4 (CP74–77) | 1/1 失败，一致 |
| 2 | `GameRenderer#m_109093_` (`render`) | `c18_game_renderer_render` | `c8292bb` / `5c99705` | `30b89da` / `c48c029` | 3/3 (CP78–80) | 2/2 失败，一致 |
| 3 | `ShaderInstance#<init>(ResourceProvider,String,VertexFormat)` | `c19_shader_instance` | `c8292bb` / `5c99705` | `30b89da` / `c48c029` | 1/1 (CP81) | 1/1 失败，一致 |
| 4 | `ShaderInstance#m_173340_` (`getOrCreate`) | `c19_shader_instance` | `c8292bb` / `5c99705` | `30b89da` / `c48c029` | 1/1 (CP82) | 1/1 失败，一致 |
| 5 | `ShaderInstance$1#m_142138_` (`applyImport`) | `c19_shader_instance` | `c8292bb` / `5c99705` | `30b89da` / `c48c029` | 1/1 (CP83) | 1/1 失败，一致 |
| 6 | `LevelRenderer#m_109599_` (`renderLevel`) | `c20_level_render` | `6b55b81` / `af2446d` | `206afac` / `ab14233` | 21/21 (CP84–104) | 3/3 失败，一致 |
| 7 | `LiquidBlockRenderer#m_234369_` (`tesselate`) | `c21_liquid_renderer` | `6b55b81` / `e0fe939` | `206afac` / `ab14233` | 4/4 (CP105–108) | 2/2 失败，一致 |
| 8 | `ChunkRenderDispatcher$RenderChunk$RebuildTask#m_234467_` (`compile`) | `c22_rebuild_task` | `6b55b81` / `e0fe939` | `206afac` / `ab14233` | 3/3 (CP109–111) | 2/2 失败，一致 |

冻结测试原始产物：`52518077209` / `52518077236`（批次 1 三组）、`52528615042`（`c20_liquid`、`c20_rebuild`）、`52536578099`（`c20_level_render` 21/21）。最终 6 组全量实现对拍原始产物：`52549755247`（全部 `passed=true`、`forge_parity_ok=true`、`fabric_parity_ok=true`、`extra_err=0`）。

## 2. D31 兼顾方式与代码边界

- 8 个方法均同时保住 Fabric 与 Forge 行为，未舍弃任何 Forge 功能：
  - `Minecraft#m_91277_`：`@Inject`/`@WrapWithCondition` 接入 `onClickInput`、`shouldSwingHand` 和 `onEmptyClick`，保留原版 `useItemOn`/`interactAt` 锚点。
  - `GameRenderer#m_109093_`：`@ModifyConstant` 替换 `getGuiFarPlane`，`@WrapOperation` 包装 `Screen#renderWithTooltip` 转调 `ForgeHooksClient.drawScreen`，保留 Fabric `ScreenEvents` 锚点。
  - `ShaderInstance` 3 处：幂等命名空间改写，兼容 `FabricShaderProgram` 与相对路径 GLSL 导入，同时支持 Forge 带命名空间着色器与 `ForgeHooksClient.getShaderImportLocation`。
  - `LevelRenderer#m_109599_`：全量可叠加注入实现 `FOG_SKY`、`setBlurMipmap`/`restoreLastBlurMipmap`、分离相机玩家渲染、自定义轮廓、方块实体视锥剔除、`ModelData` 破坏贴图、`onDrawHighlight`（方块与实体）以及 5 处 `RenderLevelStageEvent`；`@WrapOperation` 包装 5 参 `ParticleEngine#render` 保留 Fabric 注入锚点并转为 Forge 6 参 `render(..., frustum)`。
  - `LiquidBlockRenderer#m_234369_`：先查询 `FluidRenderHandlerRegistry`，第三方 Fabric 自定义流体处理器优先（排除 Fabric API 默认水/熔岩包装，保持 24 位 RGB、alpha=1.0F）；其余流体走 Forge `getFluidSprites`、32 位 ARGB `getTintColor` 与 `shouldDisplayFluidOverlay`。
  - `RebuildTask#m_234467_`：对 `!((FabricBakedModel) model).isVanillaAdapter()` 走原版 `@WrapOperation` 链交由 Indigo 处理；原版与 Forge 模型执行 Forge `getModelData`、多层 `getRenderTypes` 与 9 参 `renderBatched`。
- 边界核对：`kernel/` 改动 0 文件；`ForgeRuntimeBridge` 改动 0 行，新增 6 个独立桥接类（`ClientUseItemBridge`、`ClientGameRenderBridge`、`ClientShaderBridge`、`ClientLevelRenderBridge`、`ClientLiquidRenderBridge`、`ClientChunkRebuildBridge`）与 7 个新 mixin（`MinecraftUseItemConflictMixin`、`GameRendererRenderConflictMixin`、`ShaderInstanceConflictMixin`、`ShaderImportConflictMixin`、`LevelRendererConflictMixin`、`LiquidBlockRendererConflictMixin`、`ChunkRebuildTaskConflictMixin` 及 `RenderChunkInvoker`）；`verifier/` 仅追加场景、着色器测试资源与 CP74–CP111 撤回条目；`patches/` 无第三方模组 ID 或类名。

## 3. 第 2 项（去 `@Redirect`）与第 3 项（距离方法审计）

- 去 `@Redirect`（`cb1bd88`）：替换 `AbstractFurnaceConflictMixin`、`BrewingStandConflictMixin`、`BucketItemConflictMixin` 中全部 `@Redirect` 为 `@WrapOperation`。`tools/verify_task13_handwritten.py` 新增永久校验，拒绝 `patches/.../*ConflictMixin.java` 出现 `@Redirect` 或 `@Overwrite`，`Fast Check` `52549755394` 通过（`patches/conflicts.json` 151 条中 41 条 `handwritten: true` 全部匹配）。
- 距离方法审计（`7958707`，运行 `52512233542`）：发现并修复 `Container#m_271806_`（3 参 `stillValidBlockEntity`）原为 `replace` 转发 4 参版导致 `BlockPos#getX` 锚点缺失的问题，将其加入 `patches/conflicts.json` 保留原版结构后，5/5 可测模组、59/59 处注入与纯 Fabric 完全一致，覆盖全部 7/7 距离方法，0 退回原版，0 加载错误：

| 模组 | 状态 | 距离方法注入一致数 | 说明 |
|---|---|---|---|
| `pehkui` | PASS | 17/17 | 覆盖全部 7 个距离方法 |
| `create-fabric` | PASS | 12/12 | 内嵌 `reach-entity-attributes`，7/7 方法 |
| `travelersbackpack` | PASS | 10/10 | 内嵌 `reach-entity-attributes`，7/7 方法 |
| `sophisticated-core-unofficial-fabric-port` | PASS | 10/10 | 内嵌 `reach-entity-attributes`，7/7 方法 |
| `platform` | PASS | 10/10 | 内嵌 `reach-entity-attributes`，7/7 方法 |
| `farmers-delight-refabricated` | EXCLUDED | 0 | 纯 Fabric 基线 `class_314` 变换失败 |
| `aether` | EXCLUDED | 0 | 纯 Fabric 基线 `class_314` 重入错误 |

## 4. 全套回归核对（与 `main` 对比，均下载原始产物）

所有回归在 `4cd5049` 上执行，并发游戏任务控制在 8 以内（`full.yml` 按 4 套子套件分批串行，完整覆盖 `suite=all`）。

| 检查 | `task/20` 运行 | `main` 基线 | 核对结果（原始产物） |
|---|---|---|---|
| `full.yml` (`task02`) | `52555922648` | `52506481041` | 1619/1619 替换字节码 0 错（较 `main` 1620 少 1 为 `Container#m_271806_`），Fabric API client=219/server=146 (new=0)，Top-100 审计 9 组 0 崩 0 新冲突 |
| `full.yml` (`determinism`) | `52555958400` | `52506481041` | 4/4 分片，20/20 zeroDiff，PASS |
| `full.yml` (`patch-reverts`) | `52557961376` | `52506481041` | 4/4 分片，89/89 判错，unobs=2，mislabeled=0，PASS |
| `full.yml` (`adversarial`) | `52560201777` | `52506481041` | 3/3 分片，36/36 判错，mislabeled=0；`prepare` 100/100 随机检查 PASS |
| 任务 07 条件 1–4 | `52551840395` | `52498427101` | C1/C2/C4 全过；C3 15/18 clean Forge（3 处已知 D31/活跃冲突），16/18 vs reverted，0 未解释 |
| 任务 07 条件 5 (Top-100) | `52551840395` | `52498412003` | 9 组跑 1200 刻：7/7 非渲染组通过、0 新增失败、0 未忽略额外 ERROR；R1/R2 仍为 D3 现状，与 `main` 一致 |
| 任务 09 `repros` | `52551852671` | `52506421773` | d27、d28、item4 (4a–4d 及撤回)、window (sodium/embeddium) 全过 |
| 任务 10 `repros` | `52553778552` | `52506421658` | R1–R6 6/6 适配执行、Fabric 一致、单规则撤回全过 |
| 任务 11 | `52553793765` | `52506421574` | D32 服务端/客户端/撤回全过；28 个冲突方法全过（验证去 `@Redirect` 无退步） |
| 任务 13 | `52554890095` | `52501279630` | rserver (8/8 撤回, 5/5 剥离)、rclient (5/5, 2/2)、cclient (12/12, 4/4) 及全部 impl 对拍通过 |

## 5. 工具环境对齐（实现提交后仅改 `tools/`）

- `eebefe9`：`tools/verify_task07_c1_c2_c4.py:write_client_options` 补齐 `mipmapLevels:0` 对齐 `ForgeClientRunner`；`tools/verify_task20_render.py` 按与 `client-baseline` 相同的 `main` 阶段序列运行，消除 tick 4 黎明星空二次 `FOG_SKY` 的启动时序差。
- `4cd5049`：`tools/verify_task20_render.py` 仅将选中场景的 `.jsonl` 传给 `CompareMain`，避免全序列多余 trace 被判 `INVALID`。上述两处未触碰任何测试代码、验证器或期望值。
