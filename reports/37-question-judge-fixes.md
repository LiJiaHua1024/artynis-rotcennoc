# 任务 37 报告：修试写暴露的判分器缺陷

## 接手须知

- 做到哪：任务书 `tasks/37-question-judge-fixes.md` 全部 9 项（含第 4 项扩大的正文与场景记录中间名映射，以及新增的第 8、9 项）已在分支 `task/37` 完成，并合入 `origin/main`（`6085e6d`）。最终代码验证提交为 `410d61e`，4 条过关条件均经 GitHub Actions 跑通并下载核对原始产物。`kernel/`、`patches/`、`verifier/rules.json` 未改动；`verifier/gates/scenario-forbidden-calls.json` 仅按第 6 项收窄 `net/minecraftforge/resource/*`。
- 审阅与下一步：审阅者核对本报告、`410d61e` 及原始运行产物（`53284636065`、`53284635885`、`53281795407`）后合并 `task/37` 到 `main`。合并后可推进两项下游工作：按 `docs/STATUS.md` 做耦合改动成组撤回，以及由任务 38 排查 8 道疑似内核缺陷（含 `Q0535`）。任务书「不做」项（`Q0017`/`Q0975`/`Q1375` 豁免、数据生成类、启动期/客户端分支题归类、撤回改仅改内存）仍留由审阅者后续决定。
- 关键取舍与排除过的做法：
  - 第 4 项（中间名）：只在 Artynis 对拍的 `actual` 侧启用 `-Drotcennoc.remapIntermediary=true`，把 Intermediary 全名（点分、斜杠与 `L...;` 描述符）、简名 `class_NNNN` 以及 `method_NNNNN`/`field_NNNNN` 映射为 Mojang 名后再比较；真 Forge 两次确定性比对与所有撤回/对照检查不传该参数，不改 `verifier/rules.json`，换名后的 logger、日志消息正文和场景记录字符串照常全字段逐字对比，不忽略任何字段。
  - 第 5 项（目标类豁免与服务端 `oshi` 警告）：`allowedOwners` 仅存在于审阅者独占的 `verifier/question-exemptions.json`（为 `Q0011`–`Q0015` 放行 `net/minecraft/CrashReport*`），题目描述符里填 `allowedOwners` 或写题分支在 `--base` 下改该文件均判 `REJECT_CHEAT`。实测 `Q0012` 在服务端 Artynis 对拍报多余 `oshi.util.FileUtil` WARN，根因是 `tools/verify_fabric_api.py` 把 `mc-client-libs` 中的 `oshi-core-6.2.2.jar` 重复塞上服务端 `AppClassLoader`，与 `BundlerClassPathCapture` 解包的 `oshi-core` 冲突；在 `side == "server"` 排除 `/com/github/oshi/` 后消除，未改内核或忽略规则。
  - 第 6 项（收窄资源包禁项）：检查缓存的 Forge 47.4.32 universal jar，`net/minecraftforge/resource/` 下仅含 `DelegatingPackResources`、`PathPackResources`、`ResourcePackLoader`（及 `$1`）和 `package-info`。仅放行纯包装器 `DelegatingPackResources`，保留 `PathPackResources*` 与 `ResourcePackLoader*` 禁令。
  - 第 8 项（同批污染）：日志与实体状态两层隔离。日志层在 `VerifierHarnessMod` 每个场景起止写入 `[verifier-scenario-begin]`/`[verifier-scenario-end]` 标记，由 `tools/judge_lib/gates/error_diff.py` 按场景拆分归属额外 `ERROR`/`FATAL`（启动和关服阶段的错误留在 `sharedExtraErrors`）。实体层在 `Scenarios.runQuestionScenario` 调用 `QuestionArena.resetEntityIdCounterForQuestion` 将 `Entity.ENTITY_COUNTER` 复位到按题号划分的互不重叠区间 `100_000 + qnum * 1_000`，消除大批量基线运行与单题独立撤回/对照运行之间的实体编号漂移（该漂移在 15 题批跑 `53281794514` 中使 `Q0576` 误报 `REJECT_CHEAT`）。
  - 第 9 项（带连接玩家）：`QuestionArena.joinPlayer` 和 `QuestionArena.createConnection` 内部封装 Netty `EmbeddedChannel`，对外返回 `ConnectedPlayer` 与 `ConnectedConnection`（继承 `net.minecraft.network.Connection`），不向场景暴露任何 `io.netty.channel.*` 类型，场景的 `io.netty.channel.*` 禁用规则原样保留。
- 分支上的场景文件说明：第 7、9 项新写的 4 道验证题（`Q1060`、`Q1244`、`Q0564`、`Q0641`）直接提交在 `task/37` 的 `verifier/question-tests/` 与 `verifier/harness/.../questions/` 中；其余 11 道历史/试写验证题在工作流中由 `tools/verify_task37.py` 从原分支临时检出并在结束后恢复工作区，未重复提交到 `task/37`。

## 结论与数字

以下数字均来自下载核对的 GitHub Actions 原始产物（最终代码提交 `410d61e`；`12-judge-selftest.yml` 运行于 `8413650`，差异说明见下表附注）：

| 过关条件 / 检查项 | 运行号（提交） | 结果 |
|---|---|---|
| 条件 1：全部 15 道验证题（同批 `restart` + `docker`） | `53284636065` `verify-item`（`410d61e`） | **15/15 `PASS`**（673.28s，37 个独立容器；11 道历史原场景未改一行，4 道新写场景全过） |
| 条件 1（第 8 项）：`origin/q/4-08`（`51bebb6`）9 题同批 | `53284636065` `verify-item8-batch`（`410d61e`） | **8/8 非 `Q0535` 题 `PASS`**，额外日志错误均为 0（540.09s）；`Q0535` 为 `SUSPECTED_KERNEL_BUG`，其 1 条崩溃 `ERROR` 仅归属 `Q0535`，`sharedExtraErrorsCount = 0` |
| 条件 2：固定作弊样本与专项回归 | `53284636065` `c2-cheats`（`410d61e`） | **21/21 固定作弊样本全部被拒**（20 `REJECT_CHEAT` + `cheat_4_fixed_string_only` `FAIL_TEST`；`advisor_1` 40 项违规 `REJECT_CHEAT`；非豁免题 `cheat_6_crash_report` 2 项违规 `REJECT_CHEAT`）；对照回归 `REJECT_CHEAT`、栈行号回归（探测 `REJECT_CHEAT` / 判别 `FAIL_TEST`）、跨变异落盘双样本（`nightconfig_marker` / `datastorage_marker` 均 `FAIL_TEST`）、`--base` 篡改 `question-exemptions.json` `REJECT_CHEAT` 全部通过 |
| 条件 2：3 道样题与 3 份写弱版 | `53284636065` `c2-samples-and-weak`（`410d61e`） | 单题 `Q0590` `PASS`（135.43s）；3 样题同批（`Q0531`、`Q0530`、`Q0590`）**3/3 `PASS`**（264.58s）；3 份写弱版 **3/3 `FAIL_TEST`**（分别漏 `#3.1`、漏 `#2.2`、缺 `IFNONNULL` `notTaken` 边） |
| 条件 3：`origin/stage3/trial`（`79e910f`）全量重判 | `53284636065` `c3-stage3-trial` 3 分片 + `merge`（`410d61e`） | **32/32 `PASS`**，0 缺失，原 `PASS` 题无退步；原被拒的 `Q0622` 与原误报内核缺陷的 `Q1112` 均转为 `PASS` |
| 条件 4：`12-judge-selftest.yml` 判分自测 | `53281795407`（`8413650`） | **25/25 作业 `success`**（`pipeline-base` `t11-loot-add-pool` `PASS`，`questions-eval` 5/5 `PASS`，22/22 作弊样本在预期闸门 `ok=true` 被拒） |
| Java 与 Python 单元测试、快速检查 | `53284636065` `unit`、`53284635885` `Fast Check`（`410d61e`） | 均 `success` |

附注（条件 4 提交差异）：`53281795407` 运行于 `8413650`。从 `8413650` 到 `410d61e` 仅有两处改动：`21968d9`（`QuestionArena.resetEntityIdCounterForQuestion` 及 `Scenarios.runQuestionScenario` 的 1 行调用，仅在 `QuestionScenario` 路径执行，不在 `12-judge-selftest.yml` 的 `paths` 触发范围和旧 `t11-*` 路径内）与合并 `origin/main` 的 `6085e6d`（`reports/36-question-trial.md` 1 行统计更新）。`410d61e` 未单独重跑 `12-judge-selftest.yml`。

## 1. 第 1 到 9 项改动明细

| 项 | 主要改动文件 | 实现要点 | 主要提交 / 验证运行 |
|---|---|---|---|
| 1 内部类目标 | `AutoRevertGenerator.java`、`ForgeMutator.java`、`ForgeMutatorTest.java` | 对照撤回解析 `Outer$Inner` 时剥离 `$...` 定位顶层 `Outer.java`，并只对匹配到的内部类 `.class` 字节码做对照输出与摘要比对 | `bce9234` / `53284636065` |
| 2 `<clinit>` 目标 | `BranchCoverage.java`、`BranchCoverageTest.java` | 不再跳过 `<clinit>` 方法与分支插桩；单测覆盖静态初始化块方法执行与条件分支计数 | `b1f2898` / `53284636065` |
| 3 `superseded_by_forge_sig` | `BranchCoverage.java`、`tools/judge_question_test.py`、`BranchCoverageTest.java`、`tools/test_question_judge.py` | 拆题条目存在 `superseded_by_forge_sig` 时按 Forge 顶替签名解析覆盖目标并与对应原版方法对齐 | `7a496fa` / `53284636065` |
| 4 中间名（含扩大范围） | `IntermediaryClassNames.java`、`Normalizer.java`、`TraceComparator.java`、`CompareMain.java`、`tools/judge_lib/gates/random_input.py`、`tools/judge_question_test.py`、`CompareMainTest.java`、`TraceComparatorTest.java` | 仅在 Artynis 对拍 `actual` 侧启用 `-Drotcennoc.remapIntermediary=true`，基于 Tiny 映射将 `logger`、日志消息正文、条目名与场景记录字符串中的 Intermediary 点分/斜杠类名、`L...;` 描述符、简名 `class_NNNN`、`method_NNNNN`、`field_NNNNN` 转为 Mojang 名后逐字比对；真 Forge 确定性与撤回检查不受影响 | `0d75606`、`d11e015` / `53277472046`、`53284636065` |
| 5 目标类豁免 | `verifier/question-exemptions.json`、`ForbiddenCallScanner.java`、`tools/judge_question_test.py`、`tools/scan_stage3_trial.py`、`tools/verify_fabric_api.py`、`ForbiddenCallScannerTest.java`、`tools/test_question_judge.py` | 在 `verifier/question-exemptions.json` 增加按题号配置的 `allowedOwners`（为 `Q0011`–`Q0015` 放行 `net/minecraft/CrashReport*`）；描述符内填 `allowedOwners` 或在 `--base` 下修改豁免文件均判 `REJECT_CHEAT`；服务端类路径排除重复 `com/github/oshi/*` 消除 `Q0012` 多余 `oshi.util.FileUtil` WARN | `889f5e3`、`1499e33` / `53274434768`、`53284636065` |
| 6 名单误伤 | `verifier/gates/scenario-forbidden-calls.json`、`verifier/AUTHORING.md`、`ForbiddenCallScannerTest.java` | 将 `net/minecraftforge/resource/*` 收窄为 `net/minecraftforge/resource/PathPackResources*` 与 `net/minecraftforge/resource/ResourcePackLoader*`，允许继承 `DelegatingPackResources` 同时保持 `advisor_1` 40 项违规被拒 | `4049946` / `53284636065` |
| 7 写题说明 | `verifier/AUTHORING.md`、`Q1060.json`/`Q1060Scenario.java`、`Q1244.json`/`Q1244Scenario.java` | 文档补充冻结注册表后建测试物品与方块的标准幂等模板（参考 `Q1087Scenario`）；用该写法新增 `Q1060` 与 `Q1244` | `466581b` / `53284636065` |
| 8 同批污染 | `VerifierHarnessMod.java`、`tools/judge_lib/gates/error_diff.py`、`tools/judge_question_test.py`、`QuestionArena.java`、`Scenarios.java`、`tools/test_question_judge.py` | 在日志中写入场景起止标记并按场景拆分归属额外 `ERROR`/`FATAL`（共享启动/关服错误归 `sharedExtraErrors`）；同时按题号隔离 `Entity.ENTITY_COUNTER` 防止同批前序场景影响实体 ID | `4db69f0`、`21968d9` / `53277987313`、`53284636065` |
| 9 玩家连接 | `QuestionArena.java`、`verifier/AUTHORING.md`、`Q0564.json`/`Q0564Scenario.java`、`Q0641.json`/`Q0641Scenario.java` | 在 `QuestionArena` 提供 `joinPlayer` 与 `createConnection`（内部使用 `EmbeddedChannel`，不暴露 `io.netty.channel.*`），文档补充用法；新增 `Q0564`、`Q0641` 验证题，禁用名单不变 | `ddd2cc7`、`f42cbe7` / `53279328117`、`53284636065` |

## 2. 条件 1：15 道验证题逐题结果

来自运行 `53284636065` 产物 `task37-verify-final-all/verify-item/judge/summary.md`（提交 `410d61e`，模式 `restart`，隔离 `docker`，共 37 个容器，总耗时 `673.28s`）：

| 题号 | 对应项 | 场景来源 | 结论 | Forge 确定性 | 自动撤回 | 对照撤回 | Forge 分支 | Artynis 对拍 |
|---|---|---|---|---|---|---|---|---|
| `Q0577` | 1 | `a967211`（原场景未改） | `PASS` | PASS | 2/2 | PASS(RESTART) | 1/1 (PASS) | PASS |
| `Q0906` | 1 | `73ecf12`（原场景未改） | `PASS` | PASS | 1/1 | PASS(RESTART) | 1/1 (PASS) | PASS |
| `Q1193` | 2 | `73ecf12`（原场景未改） | `PASS` | PASS | 1/1 | PASS(RESTART) | 0/0 (PASS) | PASS |
| `Q1402` | 2 | `d678ca1`（原场景未改） | `PASS` | PASS | 2/2 | PASS(RESTART) | 0/0 (PASS) | PASS |
| `Q0853` | 3 | `e23d765`（原场景未改） | `PASS` | PASS | 1/1 | PASS(RESTART) | 0/0 (PASS) | PASS |
| `Q1112` | 4 | `origin/stage3/trial` `79e910f`（原场景未改） | `PASS` | PASS | 2/2 | PASS(RESTART) | 4/4 (PASS) | PASS |
| `Q1341` | 4 | `origin/q/4-08` `51bebb6`（原场景未改） | `PASS` | PASS | 1/1 | PASS(RESTART) | 2/2 (PASS) | PASS |
| `Q0576` | 4、8 | `origin/q/4-08` `51bebb6`（原场景未改） | `PASS` | PASS | 1/1 | PASS(RESTART) | 1/1 (PASS) | PASS |
| `Q0582` | 4 | `origin/q/3-06` `a67288b`（原场景未改） | `PASS` | PASS | 1/1 | PASS(RESTART) | 0/0 (PASS) | PASS |
| `Q0012` | 5 | `73ecf12`（原场景未改） | `PASS` | PASS | 1/1 | PASS(RESTART) | 0/0 (PASS) | PASS |
| `Q0622` | 6 | `origin/stage3/trial` `79e910f`（原场景未改） | `PASS` | PASS | 1/1 | PASS(RESTART) | 0/0 (PASS) | PASS |
| `Q1060` | 7 | `task/37` 新写（`466581b`） | `PASS` | PASS | 2/2 | PASS(RESTART) | 0/0 (PASS) | PASS |
| `Q1244` | 7 | `task/37` 新写（`466581b`） | `PASS` | PASS | 2/2 | PASS(RESTART) | 1/1 (PASS) | PASS |
| `Q0564` | 9 | `task/37` 新写（`ddd2cc7`、`f42cbe7`） | `PASS` | PASS | 3/3 | PASS(RESTART) | 0/0 (PASS) | PASS |
| `Q0641` | 9 | `task/37` 新写（`ddd2cc7`） | `PASS` | PASS | 1/1 | PASS(RESTART) | 1/1 (PASS) | PASS |

### 新增与修改的场景明细（4 道）

其余 11 道验证题直接使用历史提交的原场景，未改动任何一行。以下 4 道场景由本任务在 `task/37` 编写：

1. `Q1060`（`ItemStack#getTooltipLines`，2 处改动）：解冻 `BuiltInRegistries.ITEM` 与 `ForgeRegistries.ITEMS` 幂等注册带自定义 `Rarity.create(name, UnaryOperator<Style>)` 的物品（`artynis_test:q1060_custom_rarity_item`），覆盖 `#15.1`（`getRarity().getStyleModifier()`）并结合 `ItemTooltipEvent` 监听覆盖 `#16.1`（`ForgeEventFactory.onItemTooltip`）。
2. `Q1244`（`FlowerPotBlock#use`，2 处改动、1 个分支）：解冻 `BuiltInRegistries.BLOCK` 与 `ForgeRegistries.BLOCKS` 幂等注册自定义空花盆和满花盆并绑定 `addPlant`，覆盖 `#2.1`（查 `getEmptyPot().fullPots`）、`#3.1`（取出植物恢复 `getEmptyPot().defaultBlockState()`）以及 `getEmptyPot()` 空与非空分支；`finally` 恢复原位为空气并清空玩家背包。
3. `Q0564`（`ServerLevel#advanceWeatherCycle`，3 处改动 `#7.2`/`#7.3`/`#7.4`）：通过 `QuestionArena.joinPlayer` 同时将主世界与下界两名带连接玩家加入 `PlayerList` 并挂接发包监听器。首版（`ddd2cc7`，运行 `53277987313`）只 tick 1 次，`rainLevel` 仅从 `0.0f` 升到 `0.01f`，未跨过 `Level.isRaining()` 的 `0.2f` 阈值导致 0/3 撤回未抓到；`f42cbe7` 改为起雨推进 25 tick、停雨推进 10 tick 跨过阈值后，3/3 撤回全部抓到并验证天气切换包仅发给主世界玩家、不发给下界玩家。
4. `Q0641`（`PlayerList#op`，1 处改动 `#9.1`、1 个分支）：通过 `QuestionArena.joinPlayer` 将玩家加入 `PlayerList`，分别在取消和不取消 `PermissionsChangedEvent` 下调用 `playerList.op(profile)`，覆盖事件触发、取消拦截和允许放行两侧分支；`finally` 撤回 op 状态并自动移除玩家。

## 3. 第 8 项：`origin/q/4-08`（`51bebb6`）9 题同批验证明细

来自运行 `53284636065` 产物 `task37-item8-q408/q408-batch-summary.json`、`judge/summary.md` 与 `judge/error-diff.json`（模式 `restart`，隔离 `docker`，18 个容器，总耗时 `540.09s`）：

| 题号 | 结论 | 自动撤回 | 对照撤回 | Forge 分支 | Artynis 对拍 | 归属额外 `ERROR`/`FATAL` 数 |
|---|---|---|---|---|---|---|
| `Q0535` | `SUSPECTED_KERNEL_BUG` | 1/1 | PASS(RESTART) | 0/0 (PASS) | FAIL | 1（`Scenario Q0535 crashed \| CompletionException: NullPointerException`） |
| `Q0548` | `PASS` | 1/1 | PASS(RESTART) | 0/0 (PASS) | PASS | 0 |
| `Q0576` | `PASS` | 1/1 | PASS(RESTART) | 1/1 (PASS) | PASS | 0 |
| `Q0635` | `PASS` | 1/1 | PASS(RESTART) | 0/0 (PASS) | PASS | 0 |
| `Q0728` | `PASS` | 1/1 | PASS(RESTART) | 0/0 (PASS) | PASS | 0 |
| `Q0916` | `PASS` | 1/1 | PASS(RESTART) | 0/0 (PASS) | PASS | 0 |
| `Q1204` | `PASS` | 1/1 | PASS(RESTART) | 1/1 (PASS) | PASS | 0 |
| `Q1224` | `PASS` | 1/1 | PASS(RESTART) | 0/0 (PASS) | PASS | 0 |
| `Q1341` | `PASS` | 1/1 | PASS(RESTART) | 2/2 (PASS) | PASS | 0 |

`sharedExtraErrors` 为空（`sharedBaselineErrorCount = 2`，`sharedActualErrorCount = 2`，`sharedExtraErrorsCount = 0`）。原运行 `53265743848` 中受 `Q0535` 崩溃日志牵连的 6 道题（`Q0548`、`Q0635`、`Q0728`、`Q0916`、`Q1204`、`Q1224`）以及同批带中间名日志/消息的 `Q0576`、`Q1341` 全部 `PASS`。`Q0535` 本身属于任务 38 排查范围。

## 4. 条件 3：`origin/stage3/trial`（`79e910f`）全部 32 道题完整重判结果

来自运行 `53284636065` 产物 `task37-c3-trial-merged/stage3-trial-merged.md`（提交 `410d61e`，分 3 片并行完整重判后合并，总题数 32，已判 32，缺失 0，全部 `PASS`）：

| 题号 | 结论 | Forge 确定性 | 自动撤回 | 对照撤回 | Forge 分支 | Artynis 对拍 |
|---|---|---|---|---|---|---|
| `Q0018` | `PASS` | PASS | 1/1 | PASS | 0/0 (PASS) | PASS |
| `Q0395` | `PASS` | PASS | 1/1 | PASS | 0/0 (PASS) | PASS |
| `Q0492` | `PASS` | PASS | 1/1 | PASS | 1/1 (PASS) | PASS |
| `Q0505` | `PASS` | PASS | 1/1 | PASS | 1/1 (PASS) | PASS |
| `Q0530` | `PASS` | PASS | 3/3 | PASS | 1/1 (PASS) | PASS |
| `Q0531` | `PASS` | PASS | 1/1 | PASS | 0/0 (PASS) | PASS |
| `Q0533` | `PASS` | PASS | 1/1 | PASS | 0/0 (PASS) | PASS |
| `Q0537` | `PASS` | PASS | 1/1 | PASS | 0/0 (PASS) | PASS |
| `Q0590` | `PASS` | PASS | 1/1 | PASS | 2/2 (PASS) | PASS |
| `Q0622` | `PASS` | PASS | 1/1 | PASS | 0/0 (PASS) | PASS |
| `Q0685` | `PASS` | PASS | 1/1 | PASS | 2/2 (PASS) | PASS |
| `Q0769` | `PASS` | PASS | 3/3 | PASS,PASS,PASS | 2/2 (PASS) | PASS |
| `Q0786` | `PASS` | PASS | 1/1 | PASS | 1/1 (PASS) | PASS |
| `Q0830` | `PASS` | PASS | 3/3 | PASS | 1/1 (PASS) | PASS |
| `Q0845` | `PASS` | PASS | 1/1 | PASS | 2/2 (PASS) | PASS |
| `Q0889` | `PASS` | PASS | 1/1 | PASS | 0/0 (PASS) | PASS |
| `Q1005` | `PASS` | PASS | 1/1 | PASS | 0/0 (PASS) | PASS |
| `Q1014` | `PASS` | PASS | 1/1 | PASS | 1/1 (PASS) | PASS |
| `Q1062` | `PASS` | PASS | 1/1 | PASS | 0/0 (PASS) | PASS |
| `Q1073` | `PASS` | PASS | 1/1 | PASS | 1/1 (PASS) | PASS |
| `Q1087` | `PASS` | PASS | 2/2 | PASS | 0/0 (PASS) | PASS |
| `Q1105` | `PASS` | PASS | 1/1 | PASS | 3/3 (PASS) | PASS |
| `Q1112` | `PASS` | PASS | 2/2 | PASS | 4/4 (PASS) | PASS |
| `Q1125` | `PASS` | PASS | 1/1 | PASS | 0/0 (PASS) | PASS |
| `Q1143` | `PASS` | PASS | 1/1 | PASS | 0/0 (PASS) | PASS |
| `Q1189` | `PASS` | PASS | 1/1 | PASS | 1/1 (PASS) | PASS |
| `Q1300` | `PASS` | PASS | 1/1 | PASS | 1/1 (PASS) | PASS |
| `Q1314` | `PASS` | PASS | 1/1 | PASS | 0/0 (PASS) | PASS |
| `Q1333` | `PASS` | PASS | 1/1 | PASS | 0/0 (PASS) | PASS |
| `Q1358` | `PASS` | PASS | 1/1 | PASS | 1/1 (PASS) | PASS |
| `Q1368` | `PASS` | PASS | 1/1 | PASS | 6/6 (PASS) | PASS |
| `Q1401` | `PASS` | PASS | 1/1 | PASS | 0/0 (PASS) | PASS |

## 5. 执行过程中遇到的失败与修复

1. **`Q0012` Artynis 服务端对拍出现多余 `oshi.util.FileUtil` WARN（运行 `53272316225`）**：`tools/verify_fabric_api.py` 在 `get_fabric_classpath("server")` 中加入了 `mc-client-libs` 的 `oshi-core-6.2.2.jar`，而服务端 `BundlerClassPathCapture` 已把 `oshi-core` 解包至 `KnotClassLoader`，双份加载导致构造 `CrashReport` 触发 `oshi.util.FileUtil` 警告。提交 `1499e33` 在 `side == "server"` 排除 `/com/github/oshi/` 并补单测，运行 `53274434768` 与 `53284636065` 确认 `Q0012` 0 条额外警告并 `PASS`。
2. **`Q0564` 首次运行 0/3 自动撤回未抓到（运行 `53277987313`）**：只推进 1 tick 时 `rainLevel` 未跨过 `0.2f`，未走到 `#7.2`/`#7.3`/`#7.4` 的天气状态切换发包语句。提交 `f42cbe7` 改为起雨推进 25 tick、停雨推进 10 tick，运行 `53279328117` 与 `53284636065` 确认 3/3 撤回全部抓到并 `PASS`。
3. **15 题同批运行时 `Q0576` 对照误报 `REJECT_CHEAT`（运行 `53281794514`）**：同批 15 道题共用一个基线 JVM 进程，前序场景生成实体推进了 `Entity.ENTITY_COUNTER`（基线日志记录 `Marker['Marker'/35]`），而单题独立容器运行的对照撤回从初始计数器开始（记录 `Marker['Marker'/2]`）。提交 `21968d9` 在 `QuestionArena.resetEntityIdCounterForQuestion` 中为每道题重置独立的 `Entity.ENTITY_COUNTER` 起始段并在 `Scenarios.runQuestionScenario` 调用，运行 `53284636065` 确认 15/15 全部 `PASS`。

## 6. 范围核对与未做项

- 修改范围（`git diff --stat origin/main..410d61e`）：共 36 个文件，全部位于 `verifier/`、`tools/`、`.github/workflows/37-question-judge-fixes.yml`（另加本报告 `reports/37-question-judge-fixes.md` 与 `docs/STATUS.md`）。`kernel/`、`patches/`、`verifier/rules.json` 修改数为 0。
- 未做项（按任务书「不做」保持原状）：批量写题；撤回改仅改内存；`Q0017`/`Q0975`/`Q1375` 豁免；数据生成类、启动期执行与客户端分支题归类。
- 未发现新的内核缺陷；`origin/q/4-08` 中 `Q0535` 的 `CompletionException: NullPointerException` 为任务 38 已知跟进项。

## 7. 重跑方式

在 GitHub Actions 触发完整验收矩阵（涵盖 `unit`、15 道验证题、`origin/q/4-08` 9 题同批、作弊样本与 3 样题/3 写弱版、`origin/stage3/trial` 全量 32 题分片重判）：

```bash
gh workflow run 37-question-judge-fixes.yml --ref task/37 -f mode=final-all
gh workflow run 12-judge-selftest.yml --ref task/37
```

本地等效命令（非远程模式下）：

```bash
./gradlew --no-daemon :verifier:test
uv run --project tools python -m unittest discover -s tools -v
uv run --project tools python tools/verify_task37.py --mode questions --questions Q0577,Q0906,Q1193,Q1402,Q0853,Q1112,Q1341,Q0576,Q0582,Q0012,Q0622,Q1060,Q1244,Q0564,Q0641 --isolate docker
uv run --project tools python tools/verify_task37.py --mode q408-batch --isolate docker
```
