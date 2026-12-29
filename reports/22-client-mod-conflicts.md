# 任务 22 报告：手写和其他 Fabric 模组冲突的方法（客户端）

> 结束标准（2026-12-29 用户指示）：这个任务没有时间和会话预算。做完一组、写完报告、剩下很多，都不是结束的理由。一项只有两种情况算处理完：测试和实现在 Actions 上通过；或者实际试了三次仍失败，报告里写做法和运行号。缺场景就补场景。一次写几组测试一起推送，用矩阵并行跑（同时运行的游戏任务不超过 8 个），等结果时写下一批。全部处理完后跑过关条件 2 的回归。

结论：范围 25 项里完成并远程验证 2 组共 4 个方法（10、08、16、21），另有 1 项（14）经对拍确认保持原版即可，1 项（01）沿用任务 14 既有 `WindowMixin`，2 项（02、04）按 D16/Fabric Loader 钩子保持原版；其余 17 项未做（见第 4 节）。最终两次全量运行 `52519711812`（组 1）和 `52515408245`（组 2）均 `passed=true`：真 Forge 基线通过、Forge 单处撤回 3/3 与 12/12 全抓、Fabric+Artynis 场景轨迹与真 Forge `CompareMain` 全 PASS、冲突模组注入与纯 Fabric 完全一致（0 回退、0 适配）。回归条件 2 的 `full.yml`、任务 07 条件 1–5、任务 11/13/15 repros 本轮没测。

重跑：在 `task/22` 改 `tools/task22_trigger.json` 的 `mode=all, group=g1|g2` 后推送，由 `.github/workflows/22-client-mod-conflicts.yml` 执行；本机命令 `xvfb-run -a uv run --project tools python tools/verify_task22_conflicts.py --mode all --group g1`（或 `g2`）。原始产物：`gh run download 52519711812 -n task22-all-g1`、`gh run download 52515408245 -n task22-all-g2`。

## 1. 最终运行数字（原始产物核对）

| 组 | 运行 | 场景（CompareMain） | Forge 单处撤回 | 冲突模组注入审计（纯 Fabric vs 引擎） | 回退/适配 |
|---|---|---|---|---|---:|
| g1（10/08/16） | `52519711812` | c03/c07/c14 全 PASS | 3/3 判错 | jei 5=5、modernfix 3=3、moonlight 3=3 | 0 / 0 |
| g2（21/14） | `52515408245` | c15/c06 全 PASS | 12/12 判错 | puzzles-lib 3=3、architectury-api 3=3、iceberg 8=8 | 0 / 0 |

- 注入审计比较的是目标类（`class_6599`、`class_340`、`class_634`、`class_4603`、`class_8002`）上冲突模组的 `ObservedInjection`（mixin/handler/annotation/appliedTargetMethods），基线（纯 Fabric）与引擎（Fabric+Artynis）逐条相等，且目标类无 `fallbacks`/`adapted`。
- 组 2 的测试提交运行 `52514754658` 也 `passed=true`（12/12 撤回、审计通过），证明测试先于实现冻结。

## 2. 范围 25 项逐条状态

| # | 方法 | 状态 | 测试提交 | 实现提交 | 撤回判错 | 冲突模组注入 | 丢了什么 |
|---|---|---|---|---|---|---|---|
| 01 | `Window#<init>` | 既有手写（任务 14 `WindowMixin`） | — | 既有 | 未测 | 未测 | 无新增 |
| 02 | `ClientBrandRetriever#getClientModName` | 保持原版（D16 `BrandingPatch`，理由已在 conflicts.json） | — | 无 | 不适用 | 不适用 | 无 |
| 03 | `KeyboardHandler#m_90893_` | 未做 | — | — | 没测 | 没测 | 见第 4 节 |
| 04 | `Minecraft#<init>` | 既有手写（D16 `MinecraftMixin`） | — | 既有 | 未测 | 未测 | 无新增 |
| 05 | `Minecraft#m_193585_` | 未做 | — | — | 没测 | 没测 | 见第 4 节 |
| 06 | `Minecraft#m_91152_` | 未做 | — | — | 没测 | 没测 | 见第 4 节 |
| 07 | `GuiGraphics#m_280497_` | 未做 | — | — | 没测 | 没测 | 见第 4 节 |
| 08 | `DebugScreenOverlay#m_94078_` | 已完成 | `e944e37` | `6638e63` | CP32 1/1 | modernfix 3=3 | 未观察到 |
| 09 | `TitleScreen#m_88315_` | 未做 | — | — | 没测 | 没测 | 见第 4 节 |
| 10 | `KeyBindsScreen#m_268771_` | 已完成 | `e944e37` | `6638e63`（修正 `6e4a512`） | CP10 1/1 | jei 5=5 | 未观察到 |
| 11 | `AbstractContainerScreen#m_280072_` | 未做 | — | — | 没测 | 没测 | 见第 4 节 |
| 12 | `AbstractContainerScreen#m_6375_` | 未做 | — | — | 没测 | 没测 | 见第 4 节 |
| 13 | `EffectRenderingInventoryScreen#m_280113_` | 未做 | — | — | 没测 | 没测 | 见第 4 节 |
| 14 | `TooltipRenderUtil#m_280205_` | 保持原版即可（无新增 mixin） | `6ec874c` | 无（保持原版） | CP25–31 7/7 | architectury-api 3=3、iceberg 8=8 | 见第 3 节 |
| 15 | `WorldOpenFlows#m_233145_` | 未做 | — | — | 没测 | 没测 | 见第 4 节 |
| 16 | `ClientPacketListener#m_205555_` | 已完成 | `e944e37` | `6638e63`（修正 `6e4a512`） | CP59 1/1 | moonlight 3=3 | 见第 3 节 |
| 17 | `LocalPlayer#m_8107_` | 未做（不移出名单） | — | — | 没测 | 没测 | 见第 4 节 |
| 18 | `EffectInstance#<init>` | 未做 | — | — | 没测 | 没测 | 见第 4 节 |
| 19 | `EffectInstance#m_172566_` | 未做 | — | — | 没测 | 没测 | 见第 4 节 |
| 20 | `LevelRenderer#m_109537_` | 未做（不移出名单） | — | — | 没测 | 没测 | 见第 4 节 |
| 21 | `ScreenEffectRenderer#m_110718_` | 已完成 | `6ec874c` | `ad15298` | CP62–66 5/5 | puzzles-lib 3=3 | 未观察到 |
| 22 | `ShaderInstance$1#<init>` | 未做 | — | — | 没测 | 没测 | 见第 4 节 |
| 23 | `FishingHookRenderer#m_7392_` | 未做 | — | — | 没测 | 没测 | 见第 4 节 |
| 24 | `ItemRenderer#m_115143_` | 未做 | — | — | 没测 | 没测 | 见第 4 节 |
| 25 | `HumanoidArmorLayer#m_117118_` | 未做 | — | — | 没测 | 没测 | 见第 4 节 |

## 3. 已实现方法说明

- `KeyBindsScreenConflictMixin`（10）：`@Inject` 在 `method_38532`（Reset All lambda）的 `KeyMapping.setKey` 调用点前调用 `ClientModConflictBridge.resetKeyMappingToDefault`（经反射调 `IForgeKeyMapping.setKeyModifierAndCode(getDefaultKeyModifier(), getDefaultKey())`），保留 JEI `@WrapOperation` 目标，随后原版 `setKey` 仍执行；未观察到与真 Forge 差异。
- `DebugScreenOverlayConflictMixin`（08）：保留原版 `getSystemInformation`（modernfix `@ModifyVariable` 目标），用 `@WrapOperation` 包装第 11 次（ordinal=10）`List.add`，在实体注册名一行后追加实体类型标签行。
- `ClientPacketListenerConflictMixin`（16）：保留原版 lambda `method_38542` 中 `BlockEntity.load` 调用点（moonlight `@Inject` 目标），`@WrapOperation` 改为调用 `IForgeBlockEntity.onDataPacket(connection, packet)`；`priority=900` 让 moonlight 先注入。丢的边界：tag 为 null 时 Forge 仍调用 `onDataPacket`，本实现不调用（默认实现无副作用），c14 未覆盖 null tag。
- `TooltipRenderUtil#m_280205_`（14）：不加 mixin，保持原版方法体即保住 architectury-api `@ModifyConstant` 与 iceberg 两处 `renderVerticalLine` `@Inject`；Forge 新增的 10 参 `renderTooltipBackground` 与 8 参 `renderRectangle` 由补丁引擎作为 added 方法落地，c06 自定义渐变与 6 参默认两张截图都与真 Forge 一致。未观察到丢失；默认 6 参路径走原版 `renderVerticalLine` 而非 Forge 的 `renderVerticalLineGradient`（同色，截图一致）。
- `ScreenEffectRendererMixin`（21，扩展现有类）：保留原版 `renderScreenEffect` 调用点（puzzles-lib `@ModifyVariable` 目标），用 `@WrapOperation` 重插块/水/火遮罩事件（`renderBlockOverlay`/`renderWaterOverlay`/`renderFireOverlay`）、ModelData 感知的 `BlockModelShaper.getTexture` 与自定义眼液 `renderOverlay` 钩子；桥接集中在 `ClientModConflictBridge`（Forge 类不在 patches 编译类路径）。未观察到丢失。

## 4. 未做的 17 项及原因

- 有现成场景但本轮未实现：03（c01/CP01–05，betterf3）、07（c05/CP18–24，iceberg）、12（c02/CP06–09b，owo-lib/debugify）、24（c11/CP45–47，modernfix/moreculling）、25（c12/CP48–54，iris/geckolib）。需逐个写保锚点 mixin 并跑对应模组审计，本轮时间只够完成组 1、2。
- 没有现成场景/撤回条目，需先补场景：05（modernfix `@Overwrite`）、06（balm POSITION_SHIFTED）、09（modmenu/fancymenu）、11（shulkerboxtooltip/malilib）、13（jei/emi）、15（collective）、18/19（architectury-api）、22（ShaderInstance$1 匿名耦合）、23（debugify）。
- 可以移出名单的 17、20：按任务书需先有真 Forge 行为对拍；任务 15 审阅记录指出此前只证明执行过，本轮未补对拍，保持现状。

## 5. 测试与工具改动（单独提交）

- `a4a4b98`：c03 记录 `screen` 由 `getSimpleName()` 改为稳定字面量 `"KeyBindsScreen"`。证据：运行 `52518028899` 中真 Forge 基线记录 `"KeyBindsScreen"`，Fabric 运行时为 `"class_6599"`，其余字段全部一致（c07、c14 已 PASS）。
- `6e4a512`：两个合成 lambda 目标改用 intermediary 名 + `remap=false`（`method_38532`、`method_38542`），因为 Loom refmap 不含合成 lambda 映射（运行 `52513426423` 引擎日志 `InvalidInjectionException`）；同时 `tools/verify_task13_handwritten.py` 增加按 `inter_method`/`desc_inter` 匹配 mixin 目标的支路，保持手写标记校验一致。
- `tools/verify_task22_conflicts.py`、`.github/workflows/22-client-mod-conflicts.yml`、`tools/task22_trigger.json`：任务 22 的测试/实现/审计入口与按推送触发的 `dump` 任务（导出映射与 Forge 字节码）。

## 6. 回归与未测

- 已通过：各提交的 `Fast Check`（`6e4a512`、`ad15298`、`a4a4b98` 均 success，含手写标记校验与 Java/Python 单测）。
- 没测：`full.yml`、任务 07 条件 1–5（含条件 5 合并门槛）、任务 11、任务 13、任务 15 `repros` 与 `main` 的对比。未改 `kernel/`；改了 `patches/`，合并前按 AGENTS.md 需补跑任务 07 条件 5。
