# 任务 26 冻结前审查报告：`interplay`（模组之间的影响）

## 1. 结论与数字

- 分支：`task/26-interplay`（基线 `main` 提交 `7ea71ff4d9cc9272e088b4e24f80b1f0323e4116`，未改内核的复现测试提交 `34a7c344082cce050f1849a3338586de81a2467a`，单一内核修复提交 `0c04942ef53375856707e2eb0afbfd0773e7c916`）。
- 确认并修复 `kernel/` 多模组交互缺陷 **4 处**（`D1`–`D4`）：
  - 未改 `kernel/src/main/` 时，运行 `52797901380`（及 `Fast Check` 运行 `52797901357`）上 `InterplayFreezeReviewTest` 5 项通过 1 项、失败 4 项；真 Forge 47.4.32 与 KnotServer 实机对拍 3 组通过 1 组、失败 2 组。
  - 修复提交 `0c04942`（未改测试、`patches/` 与 `verifier/`）在运行 `52798821097` 上 JUnit 5/5 通过、实机对拍 3/3 通过；`Fast Check` 运行 `52798821048` 全套 51/51 单元测试与单次 Forge 自比对全部通过。
- 动态验证确认无缺陷的多模组交互路径 **5 条**（`C1`–`C5`）。
- 任务 07 条件 1–5 原始产物核对对比 `main`（运行 `52724836449`）：**新增失败 0 项**。条件 1–4 运行 `52799674156` 全部通过；条件 5 运行 `52800822167` 共 8/9 组通过（`NR1`–`NR6`、`SRV_server_mixins`、`R1` 均 `BOTH_PASSED`，非渲染新增失败 0、未忽略额外错误 0；仅 1 个 D3 渲染组 `R2` 失败，与 `main` 一致）。全程单次同时运行的游戏任务不超过 **4 个**（对拍 1 个，条件 1–4 为 2 个，条件 5 `max-parallel: 4`）。
- 没测：Windows 图形桌面实机下多模组混合进世界没测；D22 保留组模组按规定没测。

## 2. 重跑命令

- JUnit 复现与干净路径套件：`./gradlew --no-daemon :kernel:test --tests "*Interplay*" --rerun-tasks`
- 真 Forge 47.4.32 与 KnotServer 实机对拍：`uv run --project tools python tools/verify_task26_interplay.py`
- 远程复现工作流：`gh workflow run 26-interplay.yml --ref task/26-interplay -f mode=repros`
- 任务 07 条件 1–4（并发 2）：`gh workflow run 07-mod-loading.yml --ref task/26-interplay -f mode=c1-c4`
- 任务 07 条件 5（并发上限 4）：`gh workflow run 26-interplay.yml --ref task/26-interplay -f mode=c5-capped`

## 3. 确认并修复的内核缺陷（D1–D4）

| 编号 | 内核位置 | 复现测试 / 实机场景 | 失败运行号 | 修复提交 | 通过运行号 | 根因与修复 |
|---|---|---|---|---|---|---|
| D1 | `ForgeModRemapper`、`ArtynisPatchInstaller`（`:359`、`:480`）、`CompatManager`（`:388`） | `t26InterplayDefect1SharedMixinConfigAndRefmapIsolationOnFlatClasspath`；`d1_shared_mixin_and_connector` | `52797901380` | `0c04942` | `52798821097` | 扁平 `KnotClassLoader` 下多模组同名 Mixin 配置或 `refmap.json` 互相遮蔽或被跳过，且无配置但含 `IMixinConnector` 的 `GAMELIBRARY` jar 被漏加；按 jar 摘要生成隔离配置/refmap 别名，为冲突 compat 配置物化隔离 jar，并保留含 `IMixinConnector` 的库 jar。 |
| D2 | `ForgePackageCollisionMerger`、`ArtynisCollisionDispatch`、`ArtynisPatchInstaller` | `t26InterplayDefect2VanillaAndMixinMergedCallerOriginDispatch`；`d2_multi_fabric_d28_merge` | `52797901380` | `0c04942` | `52798821097` | D28 仅读取首个自带 `net.minecraftforge.*` 的 Fabric 模组字节码导致后续 Fabric 模组扩展成员丢失，且 `isFabricCaller` 把未登记的 `minecraft` 与内部 `patches` 误判为第三方 Fabric 调用方；改为遍历全部 Fabric 模组根路径逐一合并，并登记原版与内部容器代码源，仅在 `@MixinMerged` 来自第三方 Fabric 模组时判为 `true`。 |
| D3 | `MixinAutoAdapter#onExternalMethodsReverted`、`reloadMixinInSponge` | `t26InterplayDefect3ReactiveFallbackPreservesSurvivingMixinAdaptations` | `52797901380` | `0c04942` | `52798821097` | 模组 B 触发某目标方法的 Layer B 反应式退回原版时，将模组 A 同类上的已适配 Mixin 整类回滚为原始字节码，抹掉未退回方法上的有效适配；改为失效对应 `forgeNodes` 后按方法重算并保留未退回方法的适配字节码。 |
| D4 | `CompatRuleEngine`、`MixinAutoAdapter`、`SafeClassWriter` | `t26InterplayDefect4CompatRetargetResolvesColocatedAndDeferredForgeRefmaps` | `52797901380` | `0c04942` | `52798821097` | `indexRegisteredRefmaps` 通过全局 `getResourceAsStream` 读取同名 refmap 导致跨模组串读，且 Phase 3 外部 Forge 模组 jar 晚于 Phase 1 入类路径导致 `retarget_injection` 漏解析 refmap；改为基于配置 URL 同源定位 refmap，并在 Phase 3 按 Mixin 所属容器按需补扫。 |

## 4. 查过且无问题的路径与动态验证手段（C1–C5）

1. **C1 跨模组 Access Transformer 放宽**：模组 B 的 `accesstransformer.cfg` 放宽模组 A jar 内 `private final` 字段与方法，经 JUnit（`t26InterplayCleanPathCrossModAtAndMultiJarEventHierarchy`）及真 Forge 47.4.32 与 KnotServer 实机对拍验证（`at=at_widened_ok`）。
2. **C2 跨 jar 自定义 `Event` 继承链与事件总线投递**：子模组 jar 内事件继承父模组 jar 抽象事件，经 `sharedSuperMap` 字节码改造、合成 `ListenerList` 并在实机 `ServerStartingEvent` 中经 `MinecraftForge.EVENT_BUS` 投递对拍验证（`event=1`）。
3. **C3 多模组 Jar-in-Jar 版本区间求交选择**：两模组分别内嵌同一库 `1.1.0`（`[1.0.0,2.0.0)`）与 `1.4.0`（`[1.2.0,2.0.0)`），实机对拍确认两边均选出满足交集的最高版本 `1.4.0`（`jij=1.4.0`）。
4. **C4 模组间依赖拓扑排序（`ModSorter`）**：`mods.toml` 声明 `ordering="AFTER"`，实机对拍确认两边构造顺序均为 `["base_init", "addon_init"]`。
5. **C5 D32 混合数据包资源上下文隔离**：核查 `ArtynisD32Bridge` 的 `ThreadLocal` 作用域栈退出恢复，并由任务 07 条件 5 混合模组进世界 1200 tick 运行（`52800822167`）动态覆盖。

## 5. 任务 07 条件 1–5 原始产物回归对比

| 条件 | `main` 基线（`52724836449`） | `task/26-interplay` 实测 | 新增失败 |
|---|---|---|---|
| 条件 1（单模组加载与内容生效） | 通过 | 运行 `52799674156`：冷/热服务端 40 tick 与客户端进世界 49 tick 均通过（`exit=0`） | 0 |
| 条件 2（自包含 Forge 模组双端核对） | 通过 | 运行 `52799674156`：客户端与服务端全部探针字段与真 Forge 47.4.32 一致 | 0 |
| 条件 3（50 场景对拍与撤回检查） | 洁净 48/50，撤回 48/50（2 项 D31） | 运行 `52799674156`：洁净 48/50，撤回 48/50（仅 2 项 D31，`unexplained=[]`） | 0 |
| 条件 4（失败暴露与非零退出码） | 通过 | 运行 `52799674156`：`passed=true` | 0 |
| 条件 5（前 100 模组 9 组进世界 1200 tick） | 8/9 通过（仅 1 个 D3 渲染组失败） | 运行 `52800822167`：8/9 通过（非渲染新增失败 0、未忽略额外错误 0，仅 `R2` 按 D3 失败） | 0 |
