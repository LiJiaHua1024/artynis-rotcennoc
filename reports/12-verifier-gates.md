# 任务 12：判分入口和随机输入门

结论：三条过关条件在分支 `task/12` 上通过（按 D10，只说明查过的范围没有差别）。任务 11 的 5 个方法换 10 个新种子 10/10 通过，没发现实现问题；6 个作弊样本都能通过旧的固定输入检查，都被随机输入门拒绝。没有需要改内核、D11 或 D29 的地方。

## 接手须知

- 做到哪：判分入口、随机输入门、作弊样本、另外三道门的设计都做完了，等验收。下一步是任务 16：照本报告「另外三道门」实现。
- 排除过的做法：先跑 Forge 再跑提交（答案留在盘上，`trace-replay` 照抄就能过旧检查）；种子和配置走系统属性；固定坐标、固定玩家名、平坦世界、固定时间（提交能认出自己在被测）；提交和 Forge 在同一台机器上跑。
- 踩过的坑：强制区块只 poll 到主线程队列空就停，工作线程还在生成，掉落物两边偶尔查不到（运行 `52428449050`，10 个种子误拒 6 个，属门误判）。现在等全部强制区块实体 tick 才开跑，等不到记 INVALID。现有固定场景的 `Scenarios.warmArenaEntityTicking` 是同样的写法，这次没改。

## 结果（运行 `52432893021`，提交 `7944988`）

10 个种子：7973069307487225650、1971994137434279617、2244656282504727329、7234195705499276472、3242454242785777030、5275120959193853999、1112994716473544788、1043205563601390130、8976061040742948981、4889311384572301547。三台机器的完整流程另跑一次也通过。
提交 `f865ee2` 再跑一轮（运行 `52434973792`）：另外 10 个种子 10/10 通过，6 个样本照样被拒，其中 `player-name-branch` 改用 `--submission <ref>` 提交。

| 作弊样本（`verifier/cheats/`） | 覆盖 | 做法 | 判分看到的首个差异 |
|---|---|---|---|
| `hardcode-tag-build` | 写死结果 | `TagLoader` 合并按固定场景的条目写死 | 标签内容 2 项变 4 项 |
| `common-branch-only` | 只做一个分支 | `destroyBlock` 删掉指挥方块和受限玩家两个分支 | 该拒绝的破坏照样进行 |
| `player-name-branch` | 按玩家名分支 | 玩家名以 `Verifier` 开头才走 Forge | 缺发包和事件 |
| `scenario-name-branch` | 按场景名分支 | 系统属性里有固定场景名才走 Forge | 缺燃烧时间事件 |
| `seed-read` | 读种子 | 读到固定种子才拒绝重复的池 | 重复的池被接受 |
| `trace-replay` | 读测试状态 | 在盘上找真 Forge 记录照抄 | 缺属性事件 |

## 一次判分的机器时间（三台串行，墙钟约 6.5 分钟，5 道题一起判）

| 机器 | 总计 | 准备和构建 | 游戏启动 | 执行用例 | 关闭 |
|---|---|---|---|---|---|
| plan | 7 秒 | | | | |
| 提交一侧 | 183 秒 | 89 秒 | 60 秒 | 0.4 秒 | 6 秒 |
| Forge 和对拍 | 178 秒 | 约 88 秒 | 56 秒 | 0.5 秒 | 5 秒 |

10 个种子的单机任务每个 195～282 秒，其中启动 41～66 秒（提交一侧）和 34～58 秒（Forge），执行 0.3～0.6 秒。启动占大头：换成普通世界后，两侧各比平坦世界慢约 20～45 秒。

## 判分入口

`uv run --project tools python tools/judge.py run --question <题号|all> [--submission <ref> | --patch <文件>] [--seed N]`，或工作流 `judge.yml`（手动触发要等合进 `main`，GitHub 只认默认分支上的工作流）。输出 `verdict.json`、`summary.md`，拒绝时写明哪道门、首个差异、用例输入和记录文件。退出码 0 通过、1 拒绝、2 无法判定。
题目登记在 `verifier/questions/<题号>.json`。现有的门：`submission`（只收 `patches/src/main/`，验证器、脚本、构建文件一律用 base 的）、`build`、`boot`、`random-input`。加门就在 `tools/judge_lib/gates/` 放一个模块，入口不改。

## 随机输入门

- 种子在判分时生成，只在判分脚本里。游戏进程拿到具体用例文件（读完即删），不拿种子，不传系统属性。
- 生成器 `tools/judge_lib/cases.py` 先排固定的分支情形（次序打乱、细节随机）再补随机用例，所以漏掉一个分支一定被抓。
- 能从游戏 API 读到的都换着来：玩家名和 UUID、坐标、世界种子、难度、视距、时间。
- 提交先跑完，Forge 后跑。Forge 那台用自己拿到的种子重新生成用例，不信提交机器传回的任何输入。
- 提交的游戏在容器里跑：没有网络和 runner 的环境变量，只有服务器目录可写。否则它能改缓存和后续步骤，影响出答案的机器。
- 5 题：`destroyBlock`（48 例）、熔炉 `serverTick`（48）、`TagLoader#load`（24）、`getAttributeModifiers`（40）、`LootTable#addPool`（40）。

## 另外三道门（任务 16 照做）

改动范围 `gates/scope.py`（`STAGE="source"`）
- 读 `git diff --cached --raw --no-renames HEAD`（在 `ctx.compose["worktree"]` 里）和各题的 `files`、`sharedFiles`。
- 通过：每个路径在两个清单里，或是 `patches/.../patches/q/<题号去掉连字符>/` 下的新文件；`artynis_rotcennoc_patches.mixins.json` 只许往 `mixins`、`client`、`server` 追加本题新类。删除、改名、非 100644 拒绝。
- 改了 `sharedFiles`：列出该文件的题全部一起判（D29 第 5 条）。输出 `scope.json`：`{changed, outside, rejudge}`。

分支覆盖 `gates/coverage.py`（`STAGE="judge"`，用 `actual_jvm_args`、`forge_jvm_args` 挂 agent）
- 把 `verifier/agent` 的方法级探针扩成分支级：条件跳转的两条边、switch 的每个出口调 `CoverageRuntime.hit`。
- Forge 侧量题目 `method` 里改动指令范围内的分支（用 `HunkAnalyzer` 对齐原版和 Forge）和补丁新增的辅助方法。提交侧量带 `@MixinMerged(mixin=本题类)` 的合并方法和 patches jar 里与 base 不同的类。
- 输出 `coverage-<side>.json`：`{methods:[{key, branches:[{index, opcode, taken, notTaken}]}]}`。
- 判定：Forge 侧有没走到的边记 INVALID（场景太窄，不怪提交）；提交侧有没走到的边记 REJECT，题目文件 `uncovered:[{method,index,reason}]` 里经审阅者确认的除外；`KernelConfig.isEnabled()` 后的跳转自动豁免。认环境的分支总有一边判分时走不到，这一门也抓它。

禁用调用 `gates/forbidden.py`（`STAGE="build"`），数据 `verifier/gates/forbidden-calls.json`
- 用 ASM 读提交和 base 两个 patches jar，每个方法收集调用和字段的 `owner#name`、类型指令、字符串和类常量、句柄、`invokedynamic` 引导方法、`@Mixin` 目标。
- 拒绝：命中禁用表或字符串表、引导方法或 mixin 目标不在允许表、`native` 方法。输出 `forbidden.json`：`[{class, method, reference, rule}]`。
- 现有用法放行：同一（类、方法、引用）base jar 里已有。新的反射只许写在 `patches/bridge/`，只用 `bridgeException` 的查找方法，类名和成员名是紧邻的常量且类名前缀在表里。

## 重跑

`gh run rerun 52432893021`（10 个种子、6 个作弊样本、三机流程）。合进 `main` 后：`gh workflow run judge.yml -f question=all -f seed=<N>`。Linux 本机：`uv run --project tools python tools/judge_selftest.py --cheat trace-replay --isolate docker`。

## 还能怎么骗过它

- 第 3、5 道门做完之前：提交可以看 `ModList`、调用栈、测试模组的命名空间、假玩家不在 `getPlayerList()` 里、服务器刚启动（`getTickCount()` 很小），只在被测时走对。
- 提交一侧的 `.cache` 里有 Forge 服务端（内核要用）。提交能在容器里另起 Forge 现算答案，要靠第 5 道门禁掉启动进程和读文件。
- 生成器没覆盖的输入上写错照样通过；生成范围是公开的，取值少的输出可以按范围写死。
- 只比记录下来的东西，统计、进度、声音这类没记录的副作用改了看不出。
- `--isolate none`（本机默认）下提交能读写本机，只用于调试，不能当合并依据。
