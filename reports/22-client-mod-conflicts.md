# 任务 22 报告：手写和其他 Fabric 模组冲突的方法（客户端）

> 结束标准（2026-12-29 用户指示）：这个任务没有时间和会话预算。做完一组、写完报告、剩下很多，都不是结束的理由。一项只有两种情况算处理完：测试和实现在 Actions 上通过；或者实际试了三次仍失败，报告里写做法和运行号。缺场景就补场景。一次写几组测试一起推送，用矩阵并行跑（同时运行的游戏任务不超过 8 个），等结果时写下一批。全部处理完后跑过关条件 2 的回归。先把这段结束标准抄到报告开头，上下文被压缩后重读 AGENTS.md 和报告开头。

结论：范围 25 项全部处理完；第 4 节剩余 17 项（03、05、06、07、09、11、12、13、15、17、18、19、20、22、23、24、25）在 8 个矩阵组里全部通过。最终矩阵运行：g3–g8、g10 = `52554691696`（head `9fde8a6`），g9 = `52560582684`（head `3493927`，仅 c25 测试修正）；Fast Check `52554691753` 通过。每组真 Forge 基线通过、Forge 单处撤回全部按预期判错/不可观察、Fabric+Artynis 场景轨迹与真 Forge `CompareMain` 全 PASS、冲突模组注入与纯 Fabric 一致（0 回退，g9/g10 仅 supplementaries 的 1 条 R1/R2 适配）。条件 2 回归全部通过：`full.yml` `52561747431`、任务 07 c1-c4 `52565326095`、任务 07 c5 `52567639834`、任务 11 `52565340078`、任务 13 `52565368087`、任务 15 repros `52565384472`；与 main 比无新增失败（c5 当前 7/9 组双通过、2 个 render D3 忽略项，main 旧运行 `52281596882` 为 5 个新增失败）。

重跑：在 `task/22` 改 `tools/task22_trigger.json` 的 `mode=all, groups=[g3..g10]` 后推送，由 `.github/workflows/22-client-mod-conflicts.yml` 执行；本机命令 `xvfb-run -a uv run --project tools python tools/verify_task22_conflicts.py --mode all --group gN`。原始产物：`gh run download 52554691696 -n task22-all-gN`、`gh run download 52560582684 -n task22-all-g9`。回归用 `gh workflow run full.yml/07-mod-loading.yml/11-data-conflicts.yml/13-client-and-reach.yml/15-adapter-followup.yml --ref task/22`。

## 1. 最终数字（原始产物核对）

| 组 | 运行 | 场景（CompareMain） | 基线 | 撤回判错 | 冲突模组注入审计 | 回退/适配 |
|---|---|---|---|---|---|---:|
| g3（03/07/12） | `52554691696` | c01/c05/c02 PASS | 通过 | 16/16（CP08a/09a 不可观察） | betterf3 17、iceberg 23、owo-lib 83、debugify 79 | 0 / 0 |
| g4（24） | `52554691696` | c11 PASS | 通过 | 3/3 | modernfix 112、moreculling 28 | 0 / 0 |
| g5（25） | `52554691696` | c12 PASS | 通过 | 7/7 | geckolib 14、iris 289 | 0 / 0 |
| g6（06/09） | `52554691696` | c17/c18 PASS | 通过 | 6/6（CP80/81 不可观察） | balm 65、modmenu 3、fancymenu 250 | 0 / 0 |
| g7（11/13） | `52554691696` | c19/c20 PASS | 通过 | 5/5 | shulkerboxtooltip 10、malilib 19、jei 22、emi 30 | 0 / 0 |
| g8（05/18/19/23） | `52554691696` | c22/c21/c23 PASS | 通过 | 4/4 | modernfix 112、architectury-api 108、debugify 79 | 0 / 0 |
| g9（20/22） | `52560582684` | c24/c25 PASS | 通过 | 1/1 | supplementaries 115 | 0 / 1（R1） |
| g10（15/17） | `52554691696` | c26/c27 PASS | 通过 | 2/2（CP93-95/97-100 不可观察） | collective 108、supplementaries 115 | 0 / 1（R2） |

- 注入审计比较目标类上冲突模组的 `ObservedInjection`（mixin/handler/annotation/appliedTargetMethods）逐条相等；g9/g10 的 `supplementaries` 适配分别是 `LevelRendererMixin#supp$modifyLumiseneLight` 的 R1 和 `LocalPlayerMixin#suppl$preventQuiverSlow` 的 R2，无回退。
- 不可观察撤回条目已在 `verifier/client-mutations.json` 标 `expectedCatchable=false` 并写明原因（g3 的 2 条克隆/快速合成布尔字面量在目标分支外；g6 的离线更新/主菜单；g10 的确认屏与干燥陆地流体分支）。

## 2. 范围 25 项逐条状态

| # | 方法 | 处理 | 测试提交 | 实现提交 | 撤回判错 | 冲突模组注入 | 丢了什么 |
|---|---|---|---|---|---|---|---|
| 01 | `Window#<init>` | 既有手写（任务 14 `WindowMixin`） | 既有 | 既有 | 未新增 | 未测 | 无新增 |
| 02 | `ClientBrandRetriever#getClientModName` | 保持原版（D16 `BrandingPatch`） | — | 无 | 不适用 | 不适用 | 无 |
| 03 | `KeyboardHandler#m_90893_` | 手写 `KeyboardHandlerConflictMixin` | `171c723` | `8bfed84`+`f6351b8` | 5/5 | betterf3 0 回退/0 适配 | 未观察到 |
| 04 | `Minecraft#<init>` | 既有手写（D16 `MinecraftMixin`） | 既有 | 既有 | 未新增 | 未测 | 无新增 |
| 05 | `Minecraft#m_193585_` | 手写 `MinecraftUserApiConflictMixin` | `da6f0b6` | `49e1280` | 1/1 | modernfix 0/0 | 未观察到 |
| 06 | `Minecraft#m_91152_` | 手写 `MinecraftScreenConflictMixin` | `85810dd` | `49e1280` | 5/5 | balm 0/0 | 未观察到 |
| 07 | `GuiGraphics#m_280497_` | 手写 `GuiGraphicsConflictMixin` | `171c723` | `8bfed84`+`9fde8a6` | 7/7 | iceberg 0/0 | 未观察到 |
| 08 | `DebugScreenOverlay#m_94078_` | 手写 `DebugScreenOverlayConflictMixin` | `e944e37` | `6638e63` | 1/1 | modernfix 3=3 | 未观察到 |
| 09 | `TitleScreen#m_88315_` | 手写 `TitleScreenConflictMixin` | `85810dd`+`ec04f88` | `49e1280`+`391a8f1`+`6c892d8` | 1/1（2 不可观察） | modmenu/fancymenu 0/0 | 未观察到 |
| 10 | `KeyBindsScreen#m_268771_` | 手写 `KeyBindsScreenConflictMixin` | `e944e37` | `6638e63`+`6e4a512` | 1/1 | jei 5=5 | 未观察到 |
| 11 | `AbstractContainerScreen#m_280072_` | 手写 `AbstractContainerScreenTooltipConflictMixin` | `85810dd` | `49e1280`+`9fde8a6` | 1/1 | shulkerboxtooltip/malilib 0/0 | 未观察到 |
| 12 | `AbstractContainerScreen#m_6375_` | 手写 `AbstractContainerScreenMouseConflictMixin` | `171c723` | `8bfed84` | 4/4（2 不可观察） | owo-lib/debugify 0/0 | 未观察到 |
| 13 | `EffectRenderingInventoryScreen#m_280113_` | 手写 `EffectRenderingInventoryScreenConflictMixin` | `85810dd`+`ec04f88` | `49e1280`+`391a8f1` | 4/4 | jei/emi 0/0 | 未观察到 |
| 14 | `TooltipRenderUtil#m_280205_` | 保持原版（无新增 mixin） | `6ec874c` | 无 | 7/7 | architectury-api/iceberg 0/0 | 默认 6 参路径走原版同色竖线，截图一致 |
| 15 | `WorldOpenFlows#m_233145_` | 手写 `WorldOpenFlowsConflictMixin` | `4f8c026` | `49e1280` | 1/1（3 不可观察） | collective 0/0 | 未观察到 |
| 16 | `ClientPacketListener#m_205555_` | 手写 `ClientPacketListenerConflictMixin` | `e944e37` | `6638e63`+`6e4a512` | 1/1 | moonlight 3=3 | tag 为 null 时不调用 `onDataPacket`（默认实现无副作用） |
| 17 | `LocalPlayer#m_8107_` | 移出冲突名单（`active=false`，Forge 方法 replace） | `4f8c026` | `4f8c026` | 1/1（4 不可观察） | supplementaries R2 适配 1、0 回退 | 无新增丢失 |
| 18 | `EffectInstance#<init>` | 手写 `EffectInstanceConflictMixin` | `da6f0b6` | `49e1280`+`6613c65`+`4114dbb` | 1/1 | architectury-api 0/0 | 未观察到 |
| 19 | `EffectInstance#m_172566_` | 手写 `EffectInstanceConflictMixin` | `da6f0b6` | `49e1280`+`6613c65`+`4114dbb` | 1/1 | architectury-api 0/0 | 未观察到 |
| 20 | `LevelRenderer#m_109537_` | 移出冲突名单（`active=false`，Forge 方法 replace） | `da6f0b6` | `49e1280` | 1/1 | supplementaries R1 适配 1、0 回退 | 无新增丢失 |
| 21 | `ScreenEffectRenderer#m_110718_` | 手写 `ScreenEffectRendererMixin` | `6ec874c` | `ad15298` | 5/5 | puzzles-lib 3=3 | 未观察到 |
| 22 | `ShaderInstance$1#<init>` | 保持原版（保留冲突条目与 vanilla 构造器；移除未使用的 Forge `val$` 字段） | `a05813d`+`3493927` | `9fde8a6` | 无（c25 对拍 PASS） | 0/0（Fabric API 注入保持） | 无新增；Forge 仅多出未使用的捕获字段 |
| 23 | `FishingHookRenderer#m_7392_` | 手写 `FishingHookRendererConflictMixin` | `da6f0b6` | `49e1280` | 1/1 | debugify 0/0 | 未观察到 |
| 24 | `ItemRenderer#m_115143_` | 手写 `ItemRendererConflictMixin` | `171c723` | `8bfed84`+`9fde8a6` | 3/3 | modernfix/moreculling 0/0 | 未观察到 |
| 25 | `HumanoidArmorLayer#m_117118_` | 手写 `HumanoidArmorLayerConflictMixin` | `171c723` | `8bfed84`+`6eeb1fb` | 7/7 | geckolib/iris 0/0 | 未观察到 |

## 3. 关键实现与修正

- 03/07 的 Mixin 目标改成运行时中介名 + `remap=false`（`KeyboardHandler#method_1454` 静态 lambda 的处理器也改为 static；`GuiGraphics#method_51743`）；07 的 `tooltipStack` 读取对 null 返回 `ItemStack.EMPTY`。
- 09 去掉继承字段 `@Shadow width/height`，改用 `graphics.guiWidth()/guiHeight()`；更新指示器按参数类型扫描反射。
- 13 的 `renderEffects` 注入点使用显式局部槽位 `index=4/5/7`；11/19 的桥接修正 MethodHandle 精确签名（`ItemStack` 实参、`getOrCreate` 静态处理器）。
- 15 增加 `readAdditionalLevelSaveData`、`hasConfirmedExperimentalWarning` 与 Forge 确认屏分支；c26 通过改写 `level.dat` 的 fml `LoadingModList` 触发 `ModMismatchEvent`。
- 17/20 按任务 15 建议移出名单：`conflicts.json active=false` + `manifest.json action=replace`；g10/g9 允许并核对 supplementaries 的 R2/R1 适配，c27/c24 与真 Forge 对拍 PASS。
- 22 保持原版构造器与字段，删掉 manifest 中未使用的 Forge `val$s1/val$p_173341_` 字段；c25 证明捕获的 String/ResourceProvider 值与真 Forge 一致。
- 24 在引擎启用时短路原版 `render` 里 `getFoilBuffer*` 的前置取 buffer 调用，避免多注册默认 renderType，然后由 Forge 循环按 pass 取 buffer。
- 测试修正单独提交：`ec04f88` 修正 c20 离屏布局（之前绘制坐标落在 360×260 目标外导致截图全空）和 CP79 替换文本漏掉的 `);`；`3493927` 让 c25 按值匹配捕获字段，忽略 Fabric API mixin 注入的 `capturedImport` 唯一字段。

## 4. 失败与回退记录

- 首轮矩阵（`52549668817`）暴露：工具链 `TitleScreen` 编译/运行时错误、ShaderInstance$1 构造器字段不配对导致启动 NPE、tooltip MethodHandle 参数类型错误、ItemRenderer 前置 buffer 多注册、CP79 文本错误、c20 截图空图。上述均已修正，之后最终矩阵全部通过。
- 没有三次仍失败而保留的项。
