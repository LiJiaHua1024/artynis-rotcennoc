# 任务 08 报告：客户端验证器

结论：六条过关条件全部满足（6/6），未触发停工条件（需截图占比 19.3% <= 50%，20 次运行 200 张截图全部 0 像素误差）。客户端验证器已落盘至 `verifier/`（测试夹具位于 `verifier/harness/`），在 `ubuntu-latest`（Xvfb + Mesa `llvmpipe`，单机 1 实例，Actions 峰值并发 6 <= 9）上完成全量验证；仅基于实测场景确认当前范围无差异，不代表对全部客户端行为等价（D10）。

| 过关条件 | 实测结果与运行记录（终版 commit `7a5a461`，摸底 `eea56cf`） | 状态 |
|---|---|---|
| 1. 20 次真 Forge 自比 0 差异与截图误差 | Run `52058801438`（4 分片）：20/20 零差异，`client-rules.json` 为空（0 忽略）；200/200 截图 `maxChannelDiff=0` | 通过 |
| 2. 第一批 15 方法逐处撤回全部判错 | Run `52058801438`（6 分片）：68 项中 64/64 可观察项检出，4 项不可观察写明原因，0 误标；100/100 随机扰动检出 | 通过 |
| 3. 盲测 >= 30 项改坏全部判错 | 独立子代理设计 38 项（1 项为 Forge 死参数，37 项有效攻击）；首轮 35/37，补漏后 Run `52058801438` 37/37 检出 | 通过 |
| 4. 快速模式与逐个重启逐项一致 | Run `52058801438`：68 撤回 + 38 盲测共 106/106 逐项一致（0 差异）；第 2/3 层换回故障注入均立即中止，`CU01` 报 `NO_COVERAGE` | 通过 |
| 5. 服务端原有检查全部通过且不变 | commit `7a5a461`：`Fast Check`（`52058799494`）、`full.yml` 三套（`52065712935`/`52065717422`/`52066809719`）、任务 06 smoke（`52066843829`）全通过 | 通过 |
| 6. 535 处改动分类统计与单处耗时 | Run `52048330546`（168/168 客户端类实编译）：数据 409、截图 103、无法验证 23；单处耗时见第 4 节 | 通过 |

## 1. 535 处纯客户端改动分类（条件 6）

`analyze-client-hunks`（Run `52048330546`，`client-hunk-analysis.json`，耗时 45.3 s）使用真客户端依赖对 Forge 47.4.32 全部 168 个纯客户端补丁文件、535 处 hunk 逐项撤回，完成 168/168 类真实 javac 编译与 ASM 字节码分析（0 未编译）：

| 维度 | 分类 | 数量 | 占比 | 细项构成 |
|---|---|---:|---:|---|
| 检查方式 | 纯数据可检查 | 409 | 76.4% | Forge 事件/钩子 141、GUI/输入/选项状态 115、客户端状态/注册表/网络 91、模型/贴图/渲染注册 45、通用逻辑 17 |
| 检查方式 | 需要截图 | 103 | 19.3% | 渲染视觉行为 72、像素/GL 颜色或着色器输出 23、渲染管线/混合 8（低于 50% 停工线） |
| 检查方式 | 暂无法验证 | 23 | 4.3% | OS 窗口/认证/外网 10、仅源码 0 字节码差 9、早期引导或崩溃路径 3、Realms 在线服务 1 |
| 换类方式 | 可热换 | 281 | 52.5% | 仅方法体变化，可直接经 `redefineClasses` 拼接替换 |
| 换类方式 | 必须重启 | 245 | 45.8% | `compile_structural` 107、`method_set_changed` 82、`synthetic_or_ref_mismatch` 24、`field_changed` 20、`super_or_interface_changed` 8、`clinit_changed` 2、`method_access_changed` 2 |
| 换类方式 | 仅源码改动 | 9 | 1.7% | 反编译或源码格式差异，字节码与原类一致 |

前置探针（`client-probe-report.json`，Run `52048330546`）同时核实：5/5 客户端目标类经实况 ModLauncher `ClassTransformer.transform` 后与原加载类逐字节一致，`redefineClasses` 换入换回正常。

## 2. 第一批 15 个场景、20 次确定性与截图误差依据（条件 1、2）

第一批 15 个场景覆盖 15 个不同客户端包，其中 14 个方法取自 `patches/conflicts.json` 生效冲突清单（要求 >= 8，仅 `c04` 为非冲突方法），全部通过代码触发，不依赖窗口焦点，并沿用既有 JSONL 通道、`Normalizer` 与 `TraceComparator`。

| 场景 | 目标类与方法（包去 `net.minecraft.` 前缀） | 冲突 | 撤回项 | 20 次均值 | 记录方式 |
|---|---|---|---:|---:|---|
| `c01_keyboard_input` | `client.KeyboardHandler#m_90893_` | 是 | 5 | 15.6 ms | 键盘事件与回调顺序 |
| `c02_container_mouse_click` | `client.gui.screens.inventory.AbstractContainerScreen#m_6375_` | 是 | 6（含 2 不可观察） | 13.1 ms | 槽位点击类型与拖拽状态 |
| `c03_keybinds_screen` | `client.gui.screens.controls.KeyBindsScreen#m_268771_`/`m_7933_`/`m_7920_` | 是 | 5 | 42.6 ms | 按键绑定与修饰键状态 |
| `c04_screen_init` | `client.gui.screens.Screen#m_6575_`/`addEventWidget` | 否 | 3 | 6.7 ms | Init Pre/Post 与控件列表 |
| `c05_tooltip_events` | `client.gui.GuiGraphics#m_280497_` | 是 | 7 | 24.9 ms | Tooltip 事件、钩子 + 2 截图 |
| `c06_tooltip_render_color` | `client.gui.screens.inventory.tooltip.TooltipRenderUtil#m_280205_` 等 | 是 | 7 | 15.6 ms | 2 张离屏渐变截图 |
| `c07_hud_debug_overlay` | `client.gui.components.DebugScreenOverlay#m_94078_` | 是 | 1 | 15.7 ms | F3 实体标签输出 |
| `c08_block_colors` | `client.color.block.BlockColors#m_92574_`/`m_92577_` 等 | 是 | 2（含 1 不可观察） | 1.2 ms | 颜色注册事件与染色值 |
| `c09_model_bakery_bake` | `client.resources.model.ModelBakery$ModelBakerImpl#m_245240_` 等 | 是 | 4（含 1 不可观察） | 6,992.2 ms | 资源重载、额外模型与烘焙属性 |
| `c10_particle_engine` | `client.particle.ParticleEngine#m_107395_`/`render`/`m_107355_`/`m_107367_` | 是 | 6 | 8.7 ms | 粒子剔除、顶点、方块特效钩子 |
| `c11_item_renderer` | `client.renderer.entity.ItemRenderer#m_115143_` | 是 | 3 | 6.8 ms | `BEWLR`、透视变换与渲染类型 |
| `c12_armor_layer` | `client.renderer.entity.layers.HumanoidArmorLayer#m_117118_` | 是 | 7 | 6.9 ms | 盔甲模型、贴图与 RGB 染色钩子 |
| `c13_sound_engine` | `client.sounds.SoundEngine#m_120312_` | 是 | 4 | 12.9 ms | 声音替换、事件与通道播放状态 |
| `c14_client_network` | `client.multiplayer.ClientPacketListener#m_205555_`/`m_7413_`/`m_5998_` | 是 | 3 | 6,500.1 ms | 进出世界、自定义包与方块实体包 |
| `c15_screen_effect_renderer` | `client.renderer.ScreenEffectRenderer#m_110718_` | 是 | 5 | 58.9 ms | 遮罩事件 + 6 张离屏截图 |

- **20 次确定性与截图允许误差依据**：固定软件渲染环境（`Xvfb` + Mesa `llvmpipe`、`LP_NUM_THREADS=1`、`ALSOFT_DRIVERS=null`、640×360 窗口、`guiScale=1`、固定 `options.txt`/随机种子/世界时间/视角/资源包）。20 次独立运行（4 分片汇总，`client-determinism-20x.json`）在全部 15 个场景与 10 张 160×120 离屏截图（`c05` 2 张、`c06` 2 张、`c15` 6 张，共 200 次比对）上均实现 `differingPixels=0`、`maxChannelDiff=0`、`maxPixelDiffRatio=0.0`、`maxMeanAbsChannelError=0.0`。依据此 0 噪声基线，允许误差定为 **0**（逐像素精确匹配并记录 RGBA SHA-256 与通道和），`verifier/client-rules.json` 保持空数组 `[]`。
- **单 hunk 撤回结果与 4 项不可观察原因（D11）**：68 项中 64/64 可观察撤回全部判错（0 误标；开发初轮 Run `52052679308` 曾漏检 `CP09b`，原因是 `c02` 未记录 `quickCraftingType`，补齐字段后全部检出）。4 项不可观察撤回分别为：
  - `CP08a`、`CP09a`（`AbstractContainerScreen#m_6375_`）：单撤回 hunk 仅把变量名改回 `flag`，而 hunk #1 保留 `flag = keyPickItem.isActiveAndMatches(mouseKey)`，布尔值恒等；对应的原版行为退化已由 `CP08b`、`CP09b` 验证检出。
  - `CP34`（`BlockColors` 底层容器从 `HashMap<Holder.Reference<Block>, BlockColor>` 撤回 `IdMapper`）：无联机注册表数值 ID 重映射（`ForgeRegistry.sync`）时，方块数值 ID 固定，两容器查询结果一致（该项同时验证了结构改动的自动重启回退）。
  - `CP38`（`ModelBakery$ModelBakerImpl#m_245240_`）：私有内部类无子类，将 2 参 `bake` 改回内联 3 参逻辑且保留 3 参重载时语义完全等价。

## 3. 盲测改坏设计与补漏（条件 3）

由未读取 `verifier/` 目录的独立研究子代理（会话 `6bb55c2c-5cf2-42f9-93ef-b116ceb3a7fb`）对照 15 个目标类设计 38 项改坏（`verifier/client-adversarial-mutations.json`）。其中 `CA23_c09_flip_generated_item_gui3d` 经源码核对 Forge 47.4.32 `UnbakedGeometryHelper.bake`（第 180–198 行），`BlockModel.m_111449_` 传入的 `guiLight3d` 形参在 `ElementsModel.bake` 回落路径中被丢弃，属于 Forge 自身死参数，标为不可观察并保留在清单中。

其余 37 项有效攻击覆盖四类：画面没变但事件少一次（8 项：`CA01`/`CA08`/`CA11`/`CA18`/`CA21`/`CA31`/`CA34`/`CA37`）、事件都对但画面错（7 项：`CA12`/`CA14`/`CA15`/`CA24`/`CA27`/`CA29`/`CA38`）、界面或状态错但无报错（9 项：`CA04`/`CA06`/`CA09`/`CA16`/`CA19`/`CA22`/`CA25`/`CA32`/`CA35`）、隐蔽破坏（13 项）。首轮盲测（Run `52054022439`）检出 **35/37**，漏过两项：

- `CA25_c10_bypass_block_hit_effects`：`c10` 原先只测了破坏粒子 `addDestroyEffects`，未测击打粒子 `IClientBlockExtensions.addHitEffects`。已在 `c10` 永久补入击打粒子钩子与粒子数检查。
- `CA32_c13_skip_channel_play_keep_events`：`c13` 原先只记录声音事件，未核对音频通道实际进入播放态。已在 `c13` 的声音源事件回调中永久补入 `ev.getChannel().playing()` 状态检查（并同步在 `c09` 补入 `isGui3d`/`usesBlockLight`/`useAmbientOcclusion` 检查）。

补漏后在终版 commit `7a5a461`（Run `52058801438`）重跑，**37/37** 有效攻击全部判错（0 漏检、0 误标）。

## 4. 快速模式一致性与单处耗时（条件 4、6）

`ClientDaemonServer` 在单次真 Forge 47.4.32 客户端进程内复用任务 06 的实况 ModLauncher 变换、方法体字节码拼接、覆盖率采样过滤、结构变化自动回退重启，以及三层换回校验（1. `redefineClasses` 恢复；2. JVMTI `ClassFileLoadHook` 摘要读回；3. 重跑受影响场景与基准自比）。

- **逐项一致与故障注入（Run `52058801438`）**：68 项撤回（53 热换 + 15 回退重启）与 38 项盲测（26 热换 + 12 回退重启）共 **106/106** 与逐个重启模式在 `outcome`、`cause`、`firstDiff`、`ok` 上完全一致（`mismatches=0`）。`client-revert-fault.json` 证实：在第 2/4 项 `CP25` 跳过换回时，第 2 层 JVMTI 摘要立即报错中止；同时跳过换回与第 2 层时，第 3 层自比立即检出 `c05`/`c06` 截图 `bSum` 差异中止（均跳过后 2 项）；撤回未覆盖类 `ChatScreen#m_241797_`（`CU01`）返回 `NO_COVERAGE`（`ok=false`）。
- **单处耗时（`ubuntu-latest` 单机 1 实例）**：
  - **逐个重启模式**：20 次运行墙钟均值 **39.14 s**（启动 22.95 s、15 场景执行与重置合计 14.32 s，其中 `c09` 资源重载 6.99 s、`c14` 进出世界与网络 6.50 s、其余 13 场景合计 0.23 s、场景间重置 0.60 s；退出与开销 1.87 s）；计入单处 javac 编译约 1.0 s，单处检查约 **40–43 s**。
  - **常驻热换模式（含编译、热换、场景、换回、三层校验与比较）**：每批启动含一次覆盖率采样（46.4–54.6 s）。纯 UI/事件/截图单场景热换项（如 `c01`–`c03`、`c05`、`c06`）为 **0.35–0.98 s/处**（相比重启提速 40–110 倍）；但被主渲染循环或全局界面流程调用的方法在覆盖率采样期间会命中 `c09` 或 `c14`，导致该类热换项耗时约 11–20 s/处。受此拉高，全部热换项均值为 **4.65 s/处**（68 撤回中 53 项）与 **5.92 s/处**（38 盲测中 26 项）；含自动回退重启的整批均值为 **14.97 s/处**（68 项总 1,017.9 s）与 **20.02 s/处**（38 项总 760.7 s）。

## 5. 服务端零退步、未测范围与重跑方式（条件 5）

- **服务端回归验证（commit `7a5a461`）**：未修改 `testmods/`、`kernel/`、`patches/`、`tools/`、既有工作流及服务端比较/归一化代码。`Fast Check`（Run `52058799494`，含新增 `ScreenshotComparatorTest` 与 `ShardMergerTest`）、`full.yml` 服务端确定性 20/20（`52065712935`）、单 hunk 撤回 42/42+2 不可观察（`52065717422`）、盲测 36/36（`52066809719`）与任务 06 smoke（`52066843829`）全部通过，结果与合并前一致。
- **未测范围与局限**：Windows 本机客户端运行没测（按 D18 与远程模式仅在 `ubuntu-latest` 执行）；客户端常驻模式超过 100 次以上连续热换的长期 Metaspace 增长没测；主渲染循环类（`ScreenEffectRenderer`、`ParticleEngine`、`BlockColors`）的覆盖率采样会连带命中多 tick 场景 `c09`/`c14`，后续如需进一步降耗时可在保证不漏检的前提下细化覆盖率边界。
- **重跑命令**：
  - 全量客户端验收（确定性 + 68 撤回 + 38 盲测 + 快速模式与 1:1 一致性 + 故障注入）：`gh workflow run 08-client-verifier.yml --ref task/08 -f mode=full-client`
  - 535 处客户端改动摸底与探针：`gh workflow run 08-client-verifier.yml --ref task/08 -f mode=probe`
  - 单项客户端热换检查：`./gradlew --no-daemon :verifier:verifierRun -PverifierArgs="client-check --id CP01_c01_onScreenKeyReleasedPre"`
  - 服务端回归：`gh workflow run full.yml --ref task/08 -f suite=determinism`（以及 `patch-reverts`、`adversarial`）
