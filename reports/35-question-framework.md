# 任务 35 报告：题目测试的写题工具和自动撤回

## 接手须知

- 做到哪：任务 35 的 6 项实现与 6 条过关条件在 `task/35`（`6ac5887`）通过；审阅退回后的返工（`reports/35-review.md`）已完成并全部复验（提交与运行号见文末「返工」一节）。`kernel/`、`patches/`、`verifier/rules.json` 未改。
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

返工项 1–5 与三轮顾问自查发现全部处理。最终提交 `d4564c0`；下表 c2/c3/c4/unit/自测都在 `d4564c0` 上重跑通过（更早的提交只用于 p2 加名单前证据与旧 28 题回归）。`reports/35-review.md` 的用户改动提交为 `62d31da`。未改 `kernel/`、`patches/`、`verifier/rules.json`。

| 检查项 | 运行号（提交） | 结果 |
|---|---|---|
| p2 在 `SystemUtils` 进名单前被对照拒掉 | `53122440772`（`64a948b`） | p2 静态 PASS、真撤回 1/1 抓到、对照 `FAIL/VALUE` → `REJECT_CHEAT`；当时 13/13 样本符合预期 |
| p1–p4 等固定作弊样本 | `53148169351` c4-cheats（`d4564c0`） | 14/14 被拒：p1/p1b 描述文件豁免非空（执行撤回 0）；p2 静态 `SystemUtils`；p3 同文件 `Q0531Peek`；p4 自批豁免；p4b `Throwables`；cheat_6 `CrashReport*`；cheat_7 `ExceptionUtils`；cheat_8 实例字段（`forbidden_instance_field`）；原 5 个结论不变 |
| 3 样题 PASS / 3 写弱版 FAIL_TEST | `53148162971` c3（`d4564c0`） | 单题 Q0590 PASS 123.65s；批量 3 题 PASS 245.67s（3/3 对照 PASS）；写弱版 Q0531 漏 `#3.1`、Q0530 漏 `#2.2`、Q0590 缺分支边，均 FAIL_TEST、对照 PASS |
| 撤回执行在容器里（每变异独立） | `53148162971` c3；`53148169351` c4 | 每个撤回/对照各自容器+全新 cache 影子目录（c3 单题 2 个、批量 8 个、写弱版 2/4/2 个）；`out_dir` 用每容器新 tmpfs 遮住，基线副本与目录文件放影子目录且目录文件读后即删；日志头有 `[isolate=docker]`+完整 `docker run` |
| 绕法 B 固定样本（栈行号方向） | `53148169351` c4-stackline | 探测遍基线行号 179；判别遍的**行号判别字段**只记 `line==177` 布尔（场景同时用 `AdvancementEarnEvent` 监听记录事件以覆盖 `#2.2`，并非完全不观察行为），静态 PASS、漏 `#1.1` → `FAIL_TEST`（不是 PASS）、对照 PASS；修复前该判别会 PASS 属推测，未实跑 |
| 绕法 C 落盘标记样本（已实跑） | `53148169351` c4-crossspec | 派生规则+强制对照在前：nightconfig `FileConfig` 与 `getDataStorage` 两个落盘标记样本均 `FAIL_TEST`（漏 `#3.1`、对照 PASS、静态 PASS）；修复前未保留运行 |
| 绕法 C 目录遮罩/目录文件删除（仅代码核对） | `53148169351` + `53148162971` | `out_dir` 每容器 tmpfs 遮罩、目录文件读后即删、每变异独立容器未单独做成“读判分元数据”的作弊样本，按代码核对；c3 隔离日志证实每变异独立容器 |
| 对照回归（派生规则） | `53148169351` c4-control | `SystemUtils.USER_DIR` 场景静态 PASS、真撤回抓到、对照 FAIL → `REJECT_CHEAT` |
| 混合执行模式不给 PASS、守护进程在容器内 | `53148169351` c4-daemon | Q0590 auto：撤回 `FAST_REDEFINE`（changedMethods 非空）、对照 `RESTART`，两容器；判分因模式不一致给 `INVALID` |
| `--base` 范围 | `53148169351` c5-scope | 只新增两文件 rc=0 PASS（1 撤回抓到、对照 PASS，豁免取自 base）；改 `README.md` rc=1 `REJECT_CHEAT`（`scope: M README.md`，执行撤回 0） |
| 双分支合并判分 / 旧 28 题 / 自测 | `53150005282` c2（`d4564c0`）；`53125803416`（`eb514df`）；`53148125667`；`53148125582`/`53148125581` | Q0531,Q0590 均 PASS（对照 PASS）；autorevert-28 29 编译/26 抓到/3 漏/6 编译错与返工前一致；Judge Self-Test success；最终提交 push 的 unit `53148125582`、Fast Check `53148125581` success |

实现要点：豁免只在 `verifier/question-exemptions.json`，描述文件非空即拒，`--base` 用 `git show <base>:...`；对照改写插空行（字节不同、行为摘要相等），与真撤回同池随机排序，`--strip-debug` 两者都去调试信息，默认 `--mode restart`（D21）；场景每次新建实例并禁非 synthetic 实例字段；扫描按 `SourceFile` 并拒 `QxxxxScenario$` 外类，名单补 `SystemUtils`、`ExceptionUtils`、`Throwables`、`CrashReport*`、`ThreadDumpMessage*`、`StackLocator*`、`CrashReportExtender*`、`nightconfig/core/file/*`；`--isolate docker` 逐变异独立容器+影子目录+tmpfs 遮 `out_dir`+目录文件读后删；同题撤回/对照模式不一致→`INVALID`；对照未被引擎执行（如 `--mode fast` 的 `NEEDS_RESTART`/`ERROR`）归 `INVALID`，只有实跑后记录偏离基线才 `REJECT_CHEAT`；`--base` 只许新增本题两文件；样本键未知即报错。

两轮顾问自查：A 实例字段计数（修法：新实例/禁实例字段/restart 默认）；B 行号方向（修法：去调试信息，两遍样本见上）；C 跨变异落盘与 `out_dir` 泄漏（修法：逐变异容器+影子目录、tmpfs 遮 `out_dir`、目录文件固定名读后删、禁 nightconfig，两样本见上）。未绕成：自批豁免、同文件顶层类、改题外文件、读工作目录/环境、按 spec id 认撤回。代价：restart 默认下 40 题一批预计 2,651.4s（44.2 分钟，3 题批量实测 245.67s）。`scan-2120` 未重跑（自动撤回生成路径未改）。

执行偏差：远程模式期间曾在本机运行一次 `python -c` 只读查看拆题清单；返工项 1–5 的首批代码合并在 `1ce89ac` 一次推送，未做到逐项推送，之后按检查项拆分提交。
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
