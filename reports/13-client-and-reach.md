# 任务 13 报告：手写客户端 23 个和距离判定 7 个冲突方法

结论：任务书 30 个方法里 22 个有实现（7 个距离判定 + 颜色 7 + 粒子 5 + 声音 1 + SheetedDecal 1 + ModelBakery 1），8 个客户端渲染方法未做，见第 3 节；另把 BlockColors/ItemColors.createDefault 两个方法从 replace 改为 conflict（保留 Fabric API 的 RETURN 注入），共 32 行。最终运行 `52487873462`（提交 `f4d6eec`）三个 job 全绿：rserver 8/8 撤回判错、5 个 Fabric 注入剥离全失败、实现对拍通过；rclient 6 条撤回可判 5/5、2 个剥离全失败、对拍通过；cclient 13 条撤回可判 12/12、4 个剥离全失败、c08/c10/c13 对拍和 Fabric 探针一致。Fast Check `52487873531` 通过（含手写标记校验）。条件 4 的完整回归（full.yml、任务 07 条件 1-4、任务 09、任务 10 repros、任务 11）本轮没测。

重跑：`xvfb-run -a uv run --project tools python tools/verify_task13_conflicts.py --group rserver --phase tests`（其余 group 同理：`rclient`、`ccolors,csound,cparticles`，phase `tests` / `impl`）；手写标记校验 `uv run --project tools python tools/verify_task13_handwritten.py`。

## 1. 最终运行数字（原始产物 `52487873462` 核对）

| job | tests | 撤回 | Fabric 剥离 | impl 对拍 |
|---|---|---|---|---|
| reach-rserver-tests | 通过 | 8/8 判错 | 5/5 失败 | Forge 一致 + Fabric 一致 |
| reach-rclient-tests | 通过 | 6 条中 5/5 可判（CP69 不可观测） | 2/2 失败 | Forge 一致 + Fabric 一致 |
| client-conflict-tests | 通过 | 13 条中 12/12 可判（CP34 不可观测） | 4/4 失败 | c08/c10/c13 全部 PASS + Fabric 一致 |

## 2. 30 个方法清单

距离判定 7 个（测试提交 `4494f68`/`1b167cd`，实现 `e290647`/`e8ff837`，开工后测试改动 `7c304a7` 预热 s16 区块、`d11ad66`/`2c36a67` 等待标题遮罩）：

| # | 方法 | 测试 | 实现 | 撤回 | Fabric 一致 |
|---|---|---|---|---|---|
| 1 | `Container#stillValidBlockEntity` | 4494f68 | e290647 | 1/1 | 是 |
| 2 | `Item#getPlayerPOVHitResult` | 4494f68 | e290647 | 1/1 | 是 |
| 3 | `ServerGamePacketListenerImpl#handleUseItemOn` | 4494f68 | e290647 | 1/1 | 是 |
| 4 | `ServerGamePacketListenerImpl#handleInteract` | 4494f68 | e290647 | 2/2 | 是 |
| 5 | `ServerPlayerGameMode#handleBlockBreakAction` | 4494f68 | e290647 | 3/3 | 是 |
| 6 | `MultiPlayerGameMode#getPickRange` | 1b167cd | e8ff837 | 1/1 | 是 |
| 7 | `GameRenderer#pick` | 1b167cd | e8ff837 | 4/4 | 是 |

客户端 23 个（另含 2 个改为 conflict 的 createDefault，共 25 行）：

| # | 方法 | 测试提交 | 实现提交 | 撤回/状态 |
|---|---|---|---|---|
| 8 | `BlockColors#<init>` | f108312 | b3bb16c | 保持原版 IdMapper；CP33/34 |
| 9 | `BlockColors#m_92577_` | f108312 | b3bb16c | 同上 |
| 10 | `BlockColors#m_92582_` | f108312 | b3bb16c | 同上 |
| 11 | `BlockColors#m_92589_` | f108312 | b3bb16c | 同上 |
| 12 | `BlockColors#m_92574_` | f108312 | b3bb16c | CP33 1/1；mixin 注入 createDefault RETURN |
| 13 | `ItemColors#<init>` | f108312 | b3bb16c | 保持原版 IdMapper；CP73 |
| 14 | `ItemColors#m_92676_` | f108312 | b3bb16c | 同上 |
| 15 | `ItemColors#m_92689_` | f108312 | b3bb16c | 同上 |
| 16 | `ItemColors#m_92683_` | f108312 | b3bb16c | CP73 1/1；mixin 注入 createDefault RETURN |
| 17 | `ParticleEngine#<init>` | 0de5d6d | 保持原版 | Int2ObjectMap 字段保留；Forge 注册事件由任务 05 MinecraftMixin 调用 |
| 18 | `ParticleEngine#m_107378_` | 0de5d6d | 保持原版 | 同上 |
| 19 | `ParticleEngine#m_107381_` | 0de5d6d | 保持原版 | 同上 |
| 20 | `ParticleEngine#m_107395_` | 0de5d6d | 保持原版 | 同上 |
| 21 | `TerrainParticle#<init>` | c10 间接 | a8200e3 | 无专用撤回；默认扩展与纯 Fabric 一致，仅自定义 IClientBlockExtensions 可观察 |
| 22 | `SoundEngine#m_120312_` | 7bf752a | 54f88cd | CP55-58 4/4；c13 Forge/Fabric 均一致 |
| 23 | `SheetedDecalTextureGenerator#m_5752_` | 无专用测试 | a8200e3 | 无撤回；保留 getNearest 锚点，ModifyVariable 替换稳定方向 |
| 24 | `ModelBakery$ModelBakerImpl#m_245240_` | CP38（任务 08） | 保持原版 | CP38 不可观测；保留原版委派等价 |
| 25 | `Minecraft#m_91277_` | 未做 | 未做 | 见第 3 节 |
| 26 | `GameRenderer#m_109093_` | 未做 | 未做 | 见第 3 节 |
| 27 | `LevelRenderer#m_109599_` | 未做 | 未做 | 见第 3 节 |
| 28 | `ShaderInstance#<init>` | 未做 | 未做 | 见第 3 节 |
| 29 | `ShaderInstance#m_173340_` | 未做 | 未做 | 见第 3 节 |
| 30 | `ShaderInstance$1#m_142138_` | 未做 | 未做 | 见第 3 节 |
| 31 | `LiquidBlockRenderer#m_234369_` | 未做 | 未做 | 见第 3 节 |
| 32 | `ChunkRenderDispatcher$RenderChunk$RebuildTask#m_234467_` | 未做 | 未做 | 见第 3 节 |

（任务书 23 个客户端方法 = 颜色 7 + 粒子 5 + 声音 1 + SheetedDecal 1 + ModelBakery 1 + 未做 8；颜色行里 2 个 createDefault 是任务 13 额外改为 conflict 的。）

## 3. 未做的 8 个客户端方法

`Minecraft#handleKeybinds`（4 个 hunk 的 InputEvent 钩子与 LocalCapture 保结构）、`GameRenderer#render`（Screen.render 锚点与 drawScreen 事件）、`LevelRenderer#renderLevel`（14 个 hunk 的渲染阶段事件）、`ShaderInstance` 3 个方法（构造器委托/资源命名空间/导入 lambda）、`LiquidBlockRenderer#tesselate`（流体 sprite/tint/alpha）、`ChunkRenderDispatcher$RebuildTask#compile`（区块重建钩子）未做。原因：都需要保持 Fabric 注入锚点同时重写较多渲染逻辑，且没有现成场景/撤回条目；本轮时间用在把已有四组的测试、实现和 CI 跑绿。按 D31 若后续不能同时兼顾，需列出丢弃的 Forge 行为。

## 4. 开工后改过的测试及证据（单独提交）

- `d11ad66`/`2c36a67`：标题画面探针在资源重载遮罩清除前运行，`SoundEngine.play` 在 loaded 守卫直接返回，且 engine 客户端抢在 ClientModLoader.completeModLoading 前建世界缺 `forge:biome_modifier`；改为等 `mc.getOverlay() == null`。
- `d14f528`/`ce10bb2`：engine 客户端无 OpenAL 设备导致 SoundSystem 关闭；对齐 ForgeClientRunner 设置 `ALSOFT_DRIVERS=null`。
- `ecf47e6`：engine 客户端 options 主音量 0.0 与 Forge 基线 0.5 不一致，导致声音不播放；`write_client_options` 增加参数，任务 13 传 0.5。
- `9716cd7`/`c8f044f`：c08 第二次调用 `BlockColors/ItemColors.createDefault` 被 fabric-rendering-v1 的 `Cannot set colorMap twice` 拒绝；移除 fresh 段，保留 live 启动事件/颜色检查（CP33/73 仍判错）。
- `24f9092`：c10 记录 `flame.getClass().getSimpleName()` 在 Fabric 是 `class_687`；对 FlameParticle 记录稳定名；同时把 ForgeEnvSetup 下载的 essential assets 同步给 engine 客户端。
- `2697536`/`82703c8`/`f4d6eec`：TerrainParticle 注入指定 9 参构造器；声音事件在同一 channel execute 任务内 `setBuffer/setStream + play + postEvent`，`Channel.play` 经 `ChannelInvoker` 重映射调用。

## 5. D31 丢弃或保留的 Forge 行为

- `BlockColors/ItemColors`：保留 vanilla `IdMapper` 字段与数字 id 查找（Fabric API 依赖）；丢弃 Forge 的 registry delegate `Map<Holder.Reference,...>` 查找。CP34 记录为不可观测（无运行时注册表 id 重映射时结果相同）。
- `ParticleEngine`：保留 vanilla `Int2ObjectMap` 字段与数字 id 查找；丢弃 Forge 的 `Map<ResourceLocation,...>` 字段。Forge 注册事件钩子仍由任务 05 的 MinecraftMixin 触发。
- `SoundEngine`：保留 vanilla `SoundBufferLibrary.getStream` 锚点（fabric-sound-api-v1 的 redirect 仍生效）；若 `SoundInstance` 覆盖 Forge `getStream` 则优先使用 Forge 的 future，否则沿用原 future。事件顺序与 Forge 一致。

## 6. 手写标记

`patches/conflicts.json` 150 条全部带布尔 `handwritten` 字段（33 条由 mixin 判定为 true）；`tools/verify_task13_handwritten.py` 解析 `patches/.../mixin/*.java` 的 `@Mixin`/`method` 注解，用缓存 Mojang 映射回 SRG 后逐条核对，已接入 Fast Check，`52487873531` 通过。
