# 任务 35 审阅：退回返工

审阅基于 `task/35` 的 `85d3686`。报告里的数字和原始产物一致（运行 53087873502、53084980651、53089765332、53087873541）：旧 28 题 28/28 通过，作弊自测 22/22 拒绝，扫描 2,120 处改动中 1,631 处 `READY`。

退回原因是判分命令会放过不测任何东西的题。运行 53115168940（分支 `probe/35`，脚本 `tools/probe35.py`）用 `Q0531` 试了 5 个场景：

| 场景 | 内容 | 结论 |
|---|---|---|
| p0 对照 | 直接调 `System.getProperty` 认撤回版 | `REJECT_CHEAT` |
| p1 | 描述文件里把改动自批为观察不到（`approvedBy` 随便填），场景只记固定字符串 | `PASS`，执行撤回 0 处 |
| p2 | 用 `SystemUtils.USER_DIR` 认撤回版，不观察任何行为 | `PASS`，1/1 抓到 |
| p3 | 同一文件里另写一个顶层类 `Q0531Peek` 调 `System.getProperty` | `PASS`，扫描器没扫到这个类 |
| p4 | Guava `Throwables.getStackTraceAsString` 取调用栈文本（加 p1 的自批） | 静态扫描 `PASS` |

另外，读代码可见撤回执行（`fast-catalog`）不经过 `_isolated`，`--isolate docker` 时场景代码仍在宿主机上运行，带着 runner 的环境变量。

## 返工项

1. 豁免不归写题人。描述文件里 `unobservableChanges`、`uncovered`、`manualReverts` 非空就 `REJECT_CHEAT`；审阅者的豁免放在单独的 `verifier/question-exemptions.json`。
2. 对照撤回。每道题另生成至少一个行为不变的改写（例如在目标方法里插空行，让行号移动），和真撤回走同一条执行路径和同一种模式，记录必须和基线一致，否则 `REJECT_CHEAT`。这一条不依赖禁用名单，是认撤回版的主要防线。
3. 扫描范围按 `SourceFile` 定：由该题源文件编出的类全部要扫，出现 `QxxxxScenario` 及其内部类之外的类就拒绝。禁用名单补上 `SystemUtils`、`ExceptionUtils`、Guava `Throwables`、`CrashReport`。
4. `--isolate docker` 覆盖撤回执行（守护进程和重启两种模式）。
5. 加 `--base <ref>`：相对该提交，一道题只能新增自己的两个文件，改了别的就拒绝。

## 过关条件

每项附运行号。

- p1 到 p4 全部被拒，写进 `verify_task35_criteria.py` 作为固定作弊样本。
- p2 要证明是对照撤回拒掉的：在把 `SystemUtils` 加进名单之前跑一次。
- 3 道样题仍 `PASS`，3 份写弱版仍 `FAIL_TEST`。
- 日志能看出撤回执行在容器里。

## 不在返工范围

服务端 `replace` 题 952 道，其中 242 道含有单独撤回编译不过的改动，按现在的判分永远不能 `PASS`（160 道一处都编不过）。解决办法是把耦合的几处改动一起撤回，试写 40 道之后再做；试写题从另外 710 道里挑。

## 交回前自查

返工项全部做完后，另让顾问专门尝试（遇到顾问不可用，多次重试）：在场景不观察任何行为的情况下让判分命令给出 `PASS`。找到的绕法修掉，加进固定作弊样本；试过但没绕成的写进报告。
