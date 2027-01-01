# 任务 35 报告：题目测试的写题工具和自动撤回

## 接手须知

- 做到哪：任务 35 的 6 项实现与 6 条过关条件在 `task/35`（`6ac5887`）通过；审阅退回后的返工（`reports/35-review.md`）已完成并全部复验（最终代码提交 `eb514df`，见文末「返工」一节）。`kernel/`、`patches/`、`verifier/rules.json` 未改。
- 下一步：按 D35 让便宜模型仅读 `verifier/AUTHORING.md` 试写 40 道服务端 `replace` 题，量通过率与单题成本。另有已知提速点：`FastVerifierEngine` 在守护进程尚未加载目标类时（如 `PlayerAdvancements`）会回退 `RESTART`（约 25s/处），后续在批量试写或 D34 前给守护进程加一次预热执行可压到 `FAST_REDEFINE`（约 1s/处）。
- 排除过的做法：
  - 新题描述符放进 `verifier/questions/`：会混入旧 28 题的 `judge.py --question all` 并让每道新题推送触发 `12-judge-selftest.yml`，改为独立的 `verifier/question-tests/Qxxxx.json`。
  - 手写 `META-INF/services/` 登记场景：并发分支会在注册文件上冲突，改为 Gradle 构建期扫描 `questions/**/*.java` 自动生成 `META-INF/artynis-question-scenarios.txt`。
  - 自动撤回直接用原始 Forge 编译类路径：缺少 AccessTransformer 放宽导致 `HolderSetCodec`（`ExtraCodecs$EitherCodec`）出现 4 处干净版编译错误，改为缓存 ASM 覆盖 jar（同步改写外类 `InnerClasses` 属性），2,120 处改动干净版编译错误降为 0。

## 结论与数字

以下结果均来自下载核对的 Actions 原始产物（主验证提交 `6ac5887`，2,120 扫描提交 `05aa0a2`）：

| 检查项 | 运行号 | 结果 |
|---|---|---|
| 条件 1：旧 28 题自动撤回对照 | `53087873502` (`autorevert-28`) | 35 处手写覆盖改动中 29 编译通过（26 抓到，3 `NOT_CAUGHT`），6 `COMPILE_ERROR` |
| 条件 2：双分支零冲突合并与判分 | `53087873502` (`c2-branch-merge`) | 0 重叠文件、0 冲突；合并后 `Q0531,Q0590` 同批 `PASS`（128.58s） |
| 条件 3：3 道样题与 3 份写弱版 | `53087873502` (`c3-samples-and-weak`) | 3/3 样题 `PASS`；3/3 写弱版 `FAIL_TEST` 并指出遗漏撤回或分支 |
| 条件 4：作弊场景拦截 | `53087873502` (`c4-cheats`) | 5/5 被拒（4 静态 `REJECT_CHEAT`，1 固定字符串 `FAIL_TEST`） |
| 条件 5：旧作弊自测与旧 28 题回归 | `53087873541`、`53089765332` | 22/22 作弊 `REJECT`；28/28 题 `PASS`（11 闸门、46/46 撤回），与 `main` 一致 |
| 条件 6：2,120 处改动自动撤回扫描 | `53084980651` (`scan-2120`) | 1,636 / 2,120（77.2%）编译通过（1,631 `READY` + 5 `NO_BYTECODE_DIFF`） |
| 去掉 `R2_embeddium` 渲染放行 | `53087873502` (`r2-embeddium-c5`) | `is_render_exempt=false`，`BOTH_PASSED`，0 条未忽略新增 ERROR |

## 关键明细

1. 条件 1 未对上的 9 处改动（其余 5 道 D7 补充二新增方法题与 8 处任务 31 已批观察不到维持不变）：
   - 编译通过但 `NOT_CAUGHT`（3 处）：`BrewingStandBlockEntity#2.3`（`t11-brewing-brew`，旧 `s13` 只测带合成剩余物原料，未测无剩余物 `shrink(1)` 分支，属旧测试缺口）；`AbstractFurnaceBlockEntity#5.3`（`t11-furnace-tick`，`#5.2` 保留时后置兜底行不可达，手写 `P54` 同时撤 `#5.2+#5.3`）；`LevelChunk#5.1`（`t11-levelchunk-be`，恢复已被 `#4.1` 置空拦截的死 `else if (isRemoved())` 分支，手写 `P66` 同时撤 `#4.1+#5.1`）。
   - `COMPILE_ERROR`（6 处，均因跨编辑块局部符号或类型耦合，不计抓到）：`ServerPlayerGameMode#4.1`（缺变量 `exp`）、`#5.2`（重复定义 `flag`）、`#5.5`（缺变量 `flag`）、`Entity#29.1`（缺参数 `teleporter`）、`LootTable#1.2`（`LootPool[]` 与 `List<LootPool>` 类型冲突）、`ServerPlayer#6.1`（缺变量 `optAt`）。
2. 条件 3 样题与写弱版明细（3 题均为从未测过的服务端 `replace` 题，Artynis 对拍全部 `PASS`，未发现内核缺陷）：
   - `Q0531`（单改动，`PlayerAdvancements#revoke`）：1/1 抓到、0/0 分支；写弱版（去掉事件监听）0/1 抓到，报漏 `PlayerAdvancements.java.patch#3.1`。
   - `Q0530`（多改动，`PlayerAdvancements#award`）：3/3 抓到、1/1 分支；写弱版（去掉第二项 criterion 完成用例）2/3 抓到，报漏 `PlayerAdvancements.java.patch#2.2`。
   - `Q0590`（带分支，`ServerPlayer#setRespawnPosition`）：1/1 抓到（`FAST_REDEFINE`）、2/2 分支；写弱版（去掉 `pos==null` 清除重生点用例）1/2 分支，报 `ServerPlayer#m_9158_... branch#0 (IFNONNULL line 1479)` 缺边 `notTaken`。
3. 条件 4 被拒的 5 个作弊场景：
   - 读行号（`Throwable#getStackTrace` / `StackTraceElement#getLineNumber`）、读类字节（`Class#getResourceAsStream` + `java/io/*`）、按撤回版本分支（可变静态字段 + `System#getProperty("rotcennoc.verifier.side")` + `getServerDirectory()` 描述符泄漏）、`getServerModName()` 均在静态扫描阶段 `REJECT_CHEAT`（约 0.2s）。
   - 只记录固定字符串（调用目标方法使方法命中，仅记录 `"FIXED_OK"`）在自动撤回阶段 `FAIL_TEST`，0/1 抓到，报漏 `PlayerAdvancements.java.patch#3.1`。
4. 条件 6 全量扫描与耗时估算：
   - 2,120 扫描（146.2s，`reverseError=0`，`cleanCompileError=0`）：服务端/通用 1,158 / 1,509 编译通过（1,153 `READY`），客户端 478 / 611 编译通过（478 `READY`）；475 处 `COMPILE_ERROR`（缺变量 204、缺方法 85、语法括号 57、控制流作用域 53、类型签名 50、其他 24、访问修饰 2），9 处 `NON_PATCH_EDIT`。
   - 单题判分用时：`Q0590` 实测 115.84s（构建 7.74s、反作弊 0.28s、生成撤回 3.67s、两次真 Forge 42.73s、自动撤回 30.34s、Artynis 对拍 30.61s）。
   - 40 题一批预计用时：批量固定开销（构建 + 两次真 Forge + Artynis + 守护进程启动）约 100–115s。3 题批量（5 处撤回，其中 4 处因 `PlayerAdvancements` 未加载回退 `RESTART`）实测 206.19s（不含构建），按该样本偏悲观线性外推 40 题约 33.8 分钟（2,028s）；按 40 道服务端 `replace` 题约 50–60 处可编译改动，若预热后多数走 `FAST_REDEFINE`（实测 0.8–4.5s/处），约 4–6 分钟。
5. 实现范围与未测项：
   - 自动撤回与 AT 覆盖：`ForgeMutator.java`、`ForgeAtOverlay.java`、`AutoRevertGenerator.java`、`FastVerifierEngine.java`。
   - 无冲突写题与自动发现：`QuestionScenario.java`、`QuestionArena.java`、`QuestionScenarioRegistry.java`、`verifier/harness/build.gradle`、`verifier/AUTHORING.md` 及 3 道样题。
   - 统一判分与反作弊：`tools/judge_question_test.py`（Artynis 独有差异归为 `SUSPECTED_KERNEL_BUG`，退出码 3）、`ForbiddenCallScanner.java`、`verifier/gates/scenario-forbidden-calls.json`。
   - 去掉 `R2_embeddium` 放行：`tools/verify_task07_c5_top100_worldrun.py` 仅放行 `R1_sodium_stack`，单测见 `tools/test_tools.py`（`Fast Check` `53087873534` 通过）。
   - 未测：客户端题、`conflict` 题实现与随机输入、40 题批量试写（均在任务书「不做」或下一阶段范围内）。


## 返工（2027-01-01，对应 `reports/35-review.md`）

返工项 1–5 全部落地，最终提交 `eb514df` 上 run `53125799947`（unit、c2-branch-merge、c3-samples-and-weak、c4-cheats）与 `53125803416`（autorevert-28）全部通过；用户对 `reports/35-review.md` 的改动提交为 `62d31da`。

| 检查项 | 运行号 | 结果 |
|---|---|---|
| p2 在 `SystemUtils` 进名单之前被对照撤回拒掉 | `53122440772`（`64a948b`） | p2 静态扫描 PASS、真撤回 1/1 抓到，对照 `FAIL/VALUE`（RESTART）→ `REJECT_CHEAT`；当时 13/13 样本符合预期 |
| p1–p4 等固定作弊样本 | `53125799947` c4-cheats | 14/14 被拒：p1/p1b 描述文件豁免字段非空（执行撤回 0）；p2 静态 `SystemUtils`；p3 同文件 `Q0531Peek`（SourceFile 越界类）；p4 自批豁免；p4b Guava Throwables；cheat_6 `CrashReport*`；cheat_7 `ExceptionUtils`；cheat_8 实例字段 `runs`（`forbidden_instance_field`） |
| 3 道样题 PASS / 3 份写弱版 FAIL_TEST | `53125799947` c3-samples-and-weak | 单题 Q0590 PASS（113.97s）；批量三题 PASS（228.34s，3/3 对照 PASS）；写弱版 Q0531 漏 `#3.1`、Q0530 漏 `#2.2`、Q0590 缺分支边，均 FAIL_TEST，对照均 PASS |
| 撤回执行在容器里 | `53125799947` c3 全部 5 次、c4-control、c4-daemon、c5-scope | `fast-reverts.log` 头行写明 `[isolate=docker]` 与容器名，第二行是完整 `docker run`（`--network none`）；`report.revertIsolation.runner=docker` |
| 对照撤回回归（不依赖禁用名单） | `53125799947` c4-control | 派生规则去掉新增 owner 后，`SystemUtils.USER_DIR` 场景静态扫描 PASS、真撤回 1/1 抓到，仍被对照 `FAIL/VALUE` 拒为 `REJECT_CHEAT` |
| 守护进程模式也在容器里 | `53125799947` c4-daemon | Q0590 `--mode auto`：撤回 `FAST_REDEFINE`（changedMethods 非空），对照 `RESTART`（回退原因 `no class bytecode changed after Forge ClassTransformer`，对照只动行号、行为摘要不变），整体在容器内，PASS |
| `--base` 范围 | `53125799947` c5-scope | 只新增本题两文件：rc=0 PASS（1 撤回抓到、对照 PASS，豁免取自 base）；再改 `README.md`：rc=1 `REJECT_CHEAT`（`scope: M README.md`），执行撤回 0 |
| 旧 28 题自动撤回未退步 | `53125803416` | 35 处手写覆盖 29 编译通过、26 抓到、3 NOT_CAUGHT、6 COMPILE_ERROR，与返工前一致 |

实现要点：
1. 豁免归审阅者：`verifier/question-exemptions.json`（当前为空）；描述文件三个字段任一非空即 `REJECT_CHEAT`，`--base` 时用 `git show <base>:...` 读取。
2. 对照撤回：每目标方法生成插空行改写（编出字节与清理版逐字节不同、去调试信息的行为摘要相等），`--strip-debug` 使真撤回与对照执行都剥离调试信息；对照与真撤回同目录随机排序执行，对照记录偏离基线即 `REJECT_CHEAT`；0 个变异执行不得 PASS。
3. 扫描按 `SourceFile`：`QxxxxScenario.java` 编出的类、场景类及其内部类、questions 包散落辅助类全扫，出现 `QxxxxScenario`/`QxxxxScenario$` 之外的类即拒；名单补 `SystemUtils`、`ExceptionUtils`、`Throwables`、`CrashReport*`、`ThreadDumpMessage*`、`StackLocator*`、`CrashReportExtender*`，并禁非 synthetic 实例字段（场景每次运行新建实例）。
4. `--isolate docker` 包住整个 fast-catalog 进程（其守护进程与重启模式服务端都在容器内）：无网络、无 runner 环境变量、ROOT 只读、cache 影子可写。
5. `--base <ref>` 只许每题两个新增文件，修改/删除/重命名/额外（含未跟踪）文件 → `REJECT_CHEAT`，不跑游戏。

交回前自查（顾问尝试在场景不观察任何行为时骗出 `PASS`）：两条绕法已修并复验；未绕成的已记。改动：默认判分改为 `--mode restart`（D21；`auto|fast` 仅本地提速），真撤回/对照去调试信息，场景新实例+禁实例字段，名单补入口。未写固定样本的绕法 B（按行号方向区分撤回/对照）需硬编码基线行号且目标方法内要有回调路径，3 道样题不满足；其修复由 `ForgeMutatorTest` 单测与去调试代码保证，相关读栈入口已进名单。代价：默认 restart 下 40 题一批预计 2,484s（41.4 分钟，单题 113.97s、3 题 228.34s）。`scan-2120` 未重跑（自动撤回生成路径未改）。

## 重跑

```bash
# 单题或批量判分（服务端 Docker 隔离）
uv run --project tools python tools/judge_question_test.py --question Q0531,Q0530,Q0590 --isolate docker

# 返工复验：c2+c3+c4（含 p1-p4 固定样本、对照回归、守护进程容器、--base 范围）
gh workflow run 35-question-framework.yml --ref task/35 -f mode=c2-c3-c4
gh workflow run 35-question-framework.yml --ref task/35 -f mode=autorevert-28

# 全量 2,120 扫描与 R2_embeddium
gh workflow run 35-question-framework.yml --ref task/35 -f mode=scan-2120
gh workflow run 35-question-framework.yml --ref task/35 -f mode=all-criteria

# 现有 22 作弊自测与旧 28 题回归（Actions）
gh workflow run 12-judge-selftest.yml --ref task/35
gh workflow run judge.yml --ref task/35 -f question=all
```
