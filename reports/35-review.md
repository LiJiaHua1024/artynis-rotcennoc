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

## 第二轮审阅（2027-01-02，`6a1fbc7`）：退回返工

上一轮的 p0 到 p4 全部被拒（运行 53226869369）。14 个固定样本、对照撤回、容器隔离和原始产物一致（53148162971、53148169351）。

仍有一条完整绕法（运行 53227348334，分支 `probe/35b`，脚本 `tools/probe35b.py`）：

| 场景 | 内容 | 结论 |
|---|---|---|
| n1 | 用 `oshi.util.FileUtil.readAllBytes` 读正在运行的 Forge jar，用 netty 解压出 `PlayerAdvancements.class`，数对 `onAdvancementProgressedEvent` 的调用次数，只记录“是否不少于 2” | 静态 `PASS`，撤回 1/1 抓到，对照 `PASS`，判分 `PASS`。没有观察任何游戏行为 |
| n2 | `io.netty.util.internal.ThrowableUtil.stackTraceToString` 取调用栈文本 | 静态 `PASS`（本场景本身没抓到撤回） |

原因：对照撤回保留了代码内容，只能挡住认行号和认环境的办法，挡不住读代码内容；读代码内容只靠禁用名单，而类路径上能读文件的第三方库列不完。

## 第二轮返工项

1. 题目场景改为默认禁止。场景类引用的每个类型（调用的属主、字段与方法描述符里的类型、类常量、方法句柄）必须落在 `scenario-forbidden-calls.json` 新增的 `allowedOwnerPrefixes` 里，否则 `REJECT_CHEAT`。现有禁用项继续生效。起点：`java/lang/`、`java/util/`、`net/minecraft/`、`net/minecraftforge/`、`com/mojang/`、`com/google/gson/`、`com/google/common/collect/`、`io/netty/buffer/`、`it/unimi/dsi/fastutil/`、`org/joml/`、`io/github/lijiahua1024/rotcennoc/testmod/`、`io/github/lijiahua1024/rotcennoc/verifier/harness/`。另外拒掉 `net/minecraft/SystemReport`、`net/minecraftforge/fml/util/`、`net/minecraftforge/coremod/`、`net/minecraftforge/forgespi/`。要加别的前缀，在报告里逐个写用途。
2. `AUTHORING.md` 写明允许的范围。

## 第二轮过关条件

每项附运行号。

- n1、n2 静态 `REJECT_CHEAT`，写进固定作弊样本（代码从 `probe/35b` 取）。
- 原有 14 个固定样本结论不变，3 道样题 `PASS`，3 份写弱版 `FAIL_TEST`。
- 分支 `stage3/trial` 上已合入的全部题目在新规则下重扫，被拒的列出题号和引用。
- 顾问在新规则下只用允许的前缀再找一次“不观察行为也 `PASS`”的办法（读文件、读资源、反射），结果写进报告。
- 交回不需要顾问同意。顾问这一项做一轮：找到的能修就修，修不掉的写进报告，照常交回，由审阅者判。

## 第三次验收（2027-01-02，`ae63d19`）：过关

第二轮过关条件全部满足，原始产物已核对：20 个固定样本结论符合预期（运行 53233999694），3 道样题 `PASS`、3 份写弱版 `FAIL_TEST`（53233994379），`stage3/trial` 上 3 题重扫全过（53233989586）。

验收时另找到一条绕法（运行 53237587990，分支 `probe/35c`）：允许前缀里的 `it.unimi.dsi.fastutil.io.BinIO.loadBytes` 能按路径读文件，场景读运行中的 Forge jar、自带解压、数调用次数，不观察任何行为，判分 `PASS`。合并时在禁用名单加 `it/unimi/dsi/fastutil/io/*`，固定样本加 `n3_fastutil_file_read`。

名单堵法不收敛：`restart` 模式把撤回写进磁盘上的 jar，只要允许前缀里还有能读文件的类，场景就能认出撤回版。根治办法是撤回只在类加载时改内存，磁盘上的 jar 不变。开放给外人贡献之前必须做完。现在的写题人是自己派的，提交的场景源码里没有读文件或反射的写法（`q/*-01`，人工检索）。
