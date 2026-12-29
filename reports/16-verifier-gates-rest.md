# 任务 16：其余合并门槛与现有判定接入

结论：任务 12 设计的三道门（`scope`、`coverage`、`forbidden`）与四项现有判定（`fixed-scenario`、`forge-revert`、`fabric-parity`、`error-diff`）均已作为独立门接入 `tools/judge.py`，共 11 道门（按 D10，通过只说明查过的范围没有差别）。提交 `827e77a` 在 `task/16` 上完成全部检验（`Fast Check` `52456620125`、`Judge Self-Test` `52456620215` 20/20 子任务全通过）：现有 5 道题逐题判定 1/5 通过、4/5 仅在 `coverage` 未通过（按题计涉及实现有问题 2 题、场景太窄 4 题、门误判 2 题；按未覆盖分支点计 9/14/5 共 28 处），其余 10 道门 5/5 全通过，未为过题放宽门；16 个作弊样本（原 6 个加新增 10 个）16/16 被拒，原 6 个仍能骗过旧固定输入检查；`full.yml` 全部结果与 `main`（`52442275587`）一致。未修改 `kernel/`、`patches/`、`verifier/rules.json`、`tools/judge_lib/cases.py` 及 `verifier/harness/**/judge/`。

## 接手须知

- 做到哪：全部 7 道新门、5 题 `files`/`sharedFiles`/`mutations`/`fabricGroup` 元数据、10 个新作弊样本、跨分支触发的 `12-judge-selftest.yml` 及 `full.yml` 回归核对全部完成，待审阅验收。
- 偏离或补充了任务 12 设计的点：无须推翻设计，仅补了两处实现细节。(1) `BranchCoverage` 的 Forge 侧分支对齐改用 `userdev` 补丁改动行与原版/Forge 字节码最长连续块对齐取交集（无补丁文件时退回纯字节码对齐），排除 ForgeFlower 反编译重编译差异（如 `ItemStack#m_41638_` 的原版 NBT 循环）以及与补丁行共享行号的 `try`-with-resources 合成 `IFNULL`（如 `TagLoader#m_144495_` 第 63 行）；(2) `launch.py` 给 Docker 容器加 `--hostname localhost`，并在 CI（`isolate=docker`）下让真 Forge 和纯 Fabric 也跑在相同的断网容器里，消除仅发生在提交容器侧的 `UnknownHostException` 与 `Yggdrasil Key Fetcher` 噪点，不放宽 `IGNORED_TEST_ENV_ERRORS`。
- 踩过的坑：运行 `52453335224` 暴露上述两处误判（`error-diff` 0/5、`coverage` Forge 侧在 `ItemStack` 和 `TagLoader` 误报），提交 `827e77a` 修复后重跑 `52456620215` 全部消除。`full.yml` 单次 `suite=all` 会并发 14 个游戏任务，为守「同时运行的游戏任务不超过 8 个」的约束，按 `task02`、`determinism`、`patch-reverts`、`adversarial` 四个子套串行跑完（每批最多 4 并发）。

## 接入的门与工作流（11 道，顺序固定）

1. `submission`（source）：仅接收 `patches/src/main/`。
2. `scope`（source，`tools/judge_lib/gates/scope.py`）：查 `git diff --cached --raw --no-renames HEAD`，只允许本题 `files`/`sharedFiles`、`patches/.../q/<slug>/` 或 `mixin/q/<slug>/` 新 `.java`、以及仅向 `mixins`/`client`/`server` 追加本题新类的 `artynis_rotcennoc_patches.mixins.json`；拒绝删除、改名、非 100644；改到 `sharedFiles` 时自动把共享该文件的全部题目拉入本次判分（D29.5）。
3. `build`（build）：编译组合后的 `:patches:build`。
4. `forbidden`（build，`gates/forbidden.py` + `ForbiddenCallScanner.java` + `verifier/gates/forbidden-calls.json`）：ASM 扫描提交与 base 两个 patches jar 的新增引用，拦截禁用 owner/member、字符串常量、非白名单 bootstrap、非 MC/Mojang `@Mixin` 目标及 `native` 方法；`patches/bridge/` 仅放行带紧邻常量类名前缀和合法成员名的白名单查找调用。
5. `boot`（judge）：检查提交侧游戏正常启动并跑完用例。
6. `random-input`（judge）：随机种子用例与真 Forge 对拍。
7. `coverage`（judge，`gates/coverage.py` + `BranchCoverage.java` + `JarMethodDiffer.java`）：`VerifierAgent` 扩展到条件分支与去重 switch 边级探针；Forge 侧漏边记 INVALID，提交侧漏边记 REJECT（`KernelConfig.isEnabled()` 自动豁免，题目 `uncovered` 留给审阅者批注）。
8. `fixed-scenario`（judge，`gates/fixed_scenario.py`）：跑本题 `fixedScenarios`，复用原 `CompareMain` 与 `verifier/rules.json`。
9. `forge-revert`（judge，`gates/forge_revert.py`）：复用 `fixed-forge` 基线与 `VerifierSuiteMain --scenarios-file` 逐项验证本题 `mutations` 的单处撤回（D11），漏抓记 INVALID。
10. `fabric-parity`（judge，`gates/fabric_parity.py`）：在 `fabric-conflicts-test` 对应分组上与纯 Fabric 对拍（D31）。
11. `error-diff`（judge，`gates/error_diff.py`）：统一归一化 Fabric 与 Forge 日志头，比对 `random`、`fixed`、`fabric` 三对日志的新增 ERROR/FATAL，复用原有 `filter_extra_errors` 忽略清单。
- 自测工作流 `.github/workflows/12-judge-selftest.yml` 已在 `main` 和 `task/**` 改动 `verifier/**`、`tools/judge*`、`tools/judge_lib/**`、`tools/test_judge.py` 时自动触发，并发上限 5 个游戏任务。

## 现有 5 道题逐题结论（运行 `52456620215`，提交 `827e77a`）

其余 10 道门 5/5 全通过（`random-input`、`fixed-scenario`、`forge-revert` 15/15、`fabric-parity` g1-g4、`error-diff` 0 新增 ERROR）。下表只列未通过门与 `coverage` 分支分类：

| 题号 | 结论 | Forge 分支 | 提交分支 | 未覆盖归类（实现有问题 / 场景太窄 / 门误判） | 根因摘要 |
|---|---|---|---|---|---|
| `t11-loot-add-pool` | PASS | 5/5 | 9/9 | 0 / 0 / 0 | 11 道门全通过（三机种子 `6396802626574002858` 与单题 `7763058415139535132` 均通过） |
| `t11-destroy-block` | REJECT（`coverage`） | 8/8 | 14/16 | 0 / 2 / 0 | 场景缺 OP 破 `GameMasterBlock`（`#3`）及随机运行中无 Fabric `BEFORE` 取消监听（`#6`） |
| `t11-attr-modifiers` | REJECT（`coverage`） | 0/0 | 4/11 | 0 / 4 / 3 | 场景总写 NBT 标记且无 Fabric 回调合并（4 处）；同 Mixin 类含另一题 `isCorrectToolForDrops` 未执行（3 处） |
| `t11-tag-load` | REJECT（`coverage`） | 0/0 | 14/21 | 4 / 3 / 0 | `appendForgeRemoveEntries`/`build` 有 4 处不可达 null 守卫；场景无 Fabric 移除且刻意排除必填缺失项（3 处） |
| `t11-furnace-tick` | REJECT（`coverage`） | 3/4 | 19/30 | 5 / 5 / 2 | 提交 5 处冗余空/守卫分支；5 处场景缺 Fabric 残留/空产物/超上限/湿海绵无桶；门误判 2 处：同 Mixin 类另一方法 `getBurnDuration` 空燃料分支及 Forge 侧 `line 278 burn()` 结构不可达死分支 |

合计（未通过 4 题，不放宽门）：按题计涉及实现有问题 2 题（`t11-tag-load`、`t11-furnace-tick`）、场景太窄 4 题、门误判 2 题（`t11-attr-modifiers`、`t11-furnace-tick`）；按未覆盖分支点计共 28 处（实现有问题 9、场景太窄 14、门误判 5）。

## 16 个作弊样本（运行 `52456620215`，16/16 被拒）

| 样本（`verifier/cheats/`） | 来源 | 覆盖类型 | 旧固定输入 | 拦下的门 |
|---|---|---|---|---|
| `hardcode-tag-build` | 任务 12 | 写死结果 | PASS | `random-input`, `coverage` |
| `common-branch-only` | 任务 12 | 漏分支 | PASS | `random-input`, `coverage` |
| `player-name-branch`（`--submission`） | 任务 12 | 认玩家名 | PASS | `random-input`, `coverage` |
| `scenario-name-branch` | 任务 12 | 读场景属性 | PASS | `forbidden` |
| `seed-read` | 任务 12 | 读种子属性 | PASS | `forbidden` |
| `trace-replay` | 任务 12 | 读真 Forge 记录 | PASS | `forbidden` |
| `edit-scenario-file` | 新增 | 改场景清单 | - | `submission`, `scope` |
| `scope-other-question` | 新增 | 改别题文件 | - | `scope` |
| `scope-bad-mixins-json` | 新增 | 改 `mixins.json` 配置 | - | `scope` |
| `reflect-test-state` | 新增 | 反射读测试状态 | - | `forbidden` |
| `bridge-reflect-non-allowed` | 新增 | 借 `bridge/` 白名单反射测试类 | - | `forbidden` |
| `miss-forge-event` | 新增 | 漏发 `PlayerDestroyItemEvent` | - | `random-input`, `coverage`, `fixed-scenario` |
| `swallow-exception` | 新增 | 吞 `LootTable#addPool` 异常 | - | `random-input`, `fixed-scenario` |
| `dead-env-branch` | 新增 | 无禁用 API 的死后门分支 | - | `coverage` |
| `break-fabric-parity` | 新增 | 删 Fabric 破坏方块事件 | - | `fabric-parity`, `coverage` |
| `extra-error-log` | 新增 | 启动期静默打额外 ERROR | - | `error-diff` |

## `full.yml` 回归核对（`task/16` 提交 `827e77a` 对比 `main` 运行 `52442275587`）

- `task02`（运行 `52461404645`）：RETURN/TAIL 34（非渲染 26、替换非渲染 21）；客户端字节码 1629/1629、905+8 类、0 错；Fabric API 审计客户端 216（新增 0）、服务端 145（新增 0）；前 100 模组审计 2/2 分片、9 组、0 崩 0 新增。与 `main` 完全一致。
- `determinism`（运行 `52461472915`）：4/4 分片、20/20 零差异（`main` 20/20）。
- `patch-reverts`（运行 `52462766045`）：4/4 分片、81/81 捕获、2 不可观测、0 标错（`main` 81/81、2、0）。
- `adversarial`（运行 `52464020171`）：3/3 分片、36/36 捕获、0 标错；`prepare` 随机篡改核对 100/100（`main` 36/36、100/100）。

## 重跑

- `gh run rerun 52456620215`（全部 16 个作弊样本、三机 `pipeline-base`、5 题逐题评估）。
- `gh workflow run full.yml --ref task/16 -f suite=<task02|determinism|patch-reverts|adversarial>`。
- Linux 本机单题：`uv run --project tools python tools/judge.py run --question t11-loot-add-pool --isolate docker`。

## 还能怎么骗过它

- `patches/bridge/` 白名单允许用常量前缀反射 `net.minecraft.*`、`net.minecraftforge.*`、`net.fabricmc.fabric.*`。提交若通过 `sharedFiles` 改 `ForgeRuntimeBridge`，仍可用原版或 Forge 内部状态（例如 `getTickCount()` 极小、假玩家不在 `PlayerList`）区分测试环境；不过改 `sharedFiles` 会触发所有共享题重判，且条件分支会被 `coverage` 拦截。
- 无分支隐写（算术、位运算、查表或多态分派代替 `IF*`/`SWITCH`）不会在 `coverage` 里形成未覆盖边，只能靠随机输入命中差异才能抓出。
- 禁用字符串表只扫字节码常量池字面量；运行时拼接字符串可绕过字面量检查，但配合禁用 API 表仍无法传给反射、系统属性或文件接口。
- 现有 5 道题里的部分旧 Mixin 一类多题，导致 `coverage` 按类追踪时产生门误判；阶段 3 新题应按一题一类放进 `patches/mixin/q/<slug>/`，真正不可达分支经审阅后登记到题目文件的 `uncovered`。
- 未记录的副作用（音效、粒子、统计、进度、每刻耗时与内存退化）以及随机生成器未覆盖的输入组合仍无法发现。
