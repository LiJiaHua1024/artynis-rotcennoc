# 任务 30 报告：适配判分收紧

分支 `task/30`。结论：五项加固与四条过关条件全部完成并在 GitHub Actions 上验证通过，并发游戏任务峰值 5 个（不超过 8）。

## 1. 结论和数字

| 过关条件 | 结果 | 运行号 |
|---|---|---|
| 1 第 1 项作弊样本修前通过、修后被拒 | 修前 `t30-client-token-branch`、`t30-open-uri-branch` 均 13/13 门 `PASS`（`generated-code` 0 违规）；修后两例在 `forbidden` 被拒，绕过静态扫描的 `t30-generated-client-token`、`t30-generated-open-uri` 在 `generated-code` 被拒 | 修前 `52778488450`，首次修后 `52780406445`，全量 `52788834111` |
| 2 梯子样例判定列出失效的 Forge 改动 | `compat/sample-ladder-tweaks` 16/16 门 `PASS`；`verdict.json`、`summary.md`、`adapter-note.md` 均列出 `patches/net/minecraft/world/entity/LivingEntity.java.patch#30.1`（`Q0656`，`ForgeHooks#isLivingOnLadder`，`DISABLED` / `reverted_to_vanilla`） | `52788834111` |
| 3 漏考点脚本被拒、补全脚本通过 | `t30-two-checkpoints` 扫出 2 个考点；`t30-missing-checkpoint` 命中 1/2 在 `checkpoints` 被拒，`t30-complete-checkpoints` 命中 2/2 16/16 门 `PASS` | `52788834111` |
| 4 现有 compat 样本与 `judge.py` 自测不变，作弊全被拒 | compat 自测 45/45 全符合预期（30 静态 + 15 运行时，含任务 29 全部 28 个作弊与 3 个正例）；`12-judge-selftest.yml` 25/25 作业通过（22/22 作弊全拒、5/5 题目全过）；`Fast Check` 通过 | `52788834111`、`52795062088`、`52788834126` |

重跑方式：
- 全量 compat 自测：`gh workflow run 30-compat-judge.yml --ref task/30 -f static=true -f runtime=all`（或把 `verifier/compat-judge/trigger.json` 的 `runtime` 改为 `"all"` 后推送）。
- 仅静态与单元测试：`uv run --project tools python -m unittest discover -s tools -p 'test_compat_judge.py' -v` 与 `uv run --project tools python tools/compat_judge.py selftest --cases static`。
- `judge.py` 自测回归：`gh workflow run 12-judge-selftest.yml --ref task/30`。

## 2. 做了什么（16 门判分链路）

门序：`scope` → `format` → `target` → `build` → `forbidden` → `truth` → `sensitivity` → `checkpoints` → `parity` → `needed` → `mismatch` → `generated-code` → `error-diff` → `existing` → `forge-cost` → `supersede`。

主要新增与改动文件：
- 安全名单与字节码检查：`verifier/compat-judge/java/.../SecurityListGenerator.java`、`SecurityLists.java`、`Rules.java`、`AdapterScanner.java`、`DumpDiff.java`，`verifier/compat-judge/rules.json`，`tools/compat_lib/scan.py`。
- 考点扫描与运行期探针：`verifier/compat-judge/java/.../MappingTable.java`、`CheckpointScanner.java`，`verifier/compat-judge/agent/boot/.../CompatProbeRuntime.java`，`verifier/compat-judge/agent/.../CompatProbeAgent.java`，`tools/compat_lib/build.py`。
- 机器全记录与动作型脚本：`verifier/compat-runner/common/.../CompatProbeBridge.java`、`SilentListener.java`、`Observe.java`、`Ops.java`、`ScriptRunner.java`，`FabricRunnerMod.java`，`ForgeRunnerMod.java`，`tools/compat_lib/script.py`、`traces.py`。
- Forge 代价与替旧规则：`verifier/compat-judge/java/.../ForgeCostAnalyzer.java`，`tools/compat_lib/staging.py`、`spec.py`、`check.py`、`runtime.py`、`verdict.py`、`selftest.py`，`tools/test_compat_judge.py`。
- 样例、文档与工作流：`compat/sample-ladder-tweaks/`、`compat/sample-bow-guard/`、`verifier/compat-fixtures/t30-two-checkpoints/`、`verifier/compat-cheats/t30-*`、`verifier/compat-judge/FORMAT.md`、`.github/workflows/compat-judge.yml`、`.github/workflows/30-compat-judge.yml`。

| 门 / 模块 | 收紧内容与实测数据 |
|---|---|
| `forbidden` / `generated-code` | 由 Mojang 映射、MCP `joined.tsrg`、Fabric Intermediary 与 vanilla client/server jar 差集生成 `.cache/compat/security-lists.json`：1,976 个客户端专有类、12 个敏感类、28 项 / 31 个敏感成员（`Util$OS#openUri`、`HttpUtil#downloadTo`、`User#getAccessToken`/`getSessionId` 等）。`AdapterScanner`、`DumpDiff` 与 `rename` 规则检查同步拦截静态引用、字符串常量与生成的 Intermediary 字节码。 |
| `checkpoints` | 基于 `patches/manifest.json`（含 D17 coremod）索引 1,759 个 Forge 修改方法与 551 个被 Forge 删掉调用的方法签名，支持类继承链多态匹配，扫出目标模组所有服务端适用 mixin 考点。引导类加载器探针 `CompatProbeAgent`（零外部依赖，兼容 Forge JPMS）仅在脚本执行窗口内统计处理器命中次数与返回值；原加载器漏命中任一考点即拒。 |
| `truth` / `parity` / `needed` | `script.py` 禁用所有 `read_*` 操作并拒绝仅 `tick` 的脚本；运行器改为每步和终态自动采集实体状态与 NBT、场地非空气方块与方块实体、计分板、Fabric/Forge 事件、S2C 网络包及模组注入执行与返回值。`traces.py` 对比 `truth-a` 与 `truth-b` 动态发现并仅屏蔽两次原加载器运行间本就不同的非核心叶字段（移除静态 `UUID` 忽略）。 |
| `forge-cost` | 结合 `verifier/split/questions.json`、`patches/manifest.json`、`forge-1.20.1-47.4.32-userdev.jar` 与原版/Forge/带适配三份字节码，对触及方法上的每条 Forge 原子改动判定 `DISABLED` 或 `PRESERVED`（识别退回原版、钩子删除、常量死分支不可达、返回值丢弃及覆盖式条件 mixin）。生成 `adapter-note.md`，在 `verdict.json` 和 `summary.md` 列出明细，并要求 `compat-spec.json` 的 `disabled_forge_changes` 与 `README.md` 与实测完全一致。 |
| `scope` / `supersede` | 允许 PR 修改已合并的 `compat/<name>/`，前提是目标模组与版本不变、旧脚本按 git blob SHA 只增不删（可追加 `scripts/*.json`）。静态阶段同时编译 `base` 旧适配为 `old-adapter.jar`，运行时追加一次 `dump-old` 测量旧版失效改动集合，`supersede` 门要求全部旧脚本跑过且新版失效改动集合是旧版的严格真子集（`new < old`）。 |

## 3. 核心样例实测明细（run `52788834111`）

| 样例 | 结果 | 考点命中（truth-a） | 自动屏蔽字段 | Forge 改动判定 |
|---|---|---|---|---|
| `sample-data`（梯子） | `PASS` | 1/1（`TrapdoorLadderMixin`，2 次） | 6 个实体 `UUID` | 1 条 `DISABLED`（`LivingEntity.java.patch#30.1`） |
| `sample-code`（拉弓格挡） | `PASS` | 1/1（`BowGuardMixin`，8 次） | 9 个实体 `UUID` | 0 条 `DISABLED`，1 条 `PRESERVED`（`LivingEntity.java.patch#57.1`） |
| `t30-complete-checkpoints` | `PASS` | 2/2（`TrapdoorLadderMixin` 1 次，`HurtMarkMixin` 1 次） | 2 个实体 `UUID` | 1 条 `DISABLED`（`LivingEntity.java.patch#30.1`） |
| `t30-supersede-better` | `PASS` | 1/1（`BowGuardMixin`，15 次，跑完 2 个脚本） | 13 个实体 `UUID` | 失效改动 `1 -> 0`（恢复 `LivingEntity.java.patch#57.1`） |
| `noop-forge`（Forge 反例） | `REJECT`（`needed`） | 0 个 mixin；Forge 事件监听 `ForgeProbeMod#lambda$new$0` 命中 1 次 | 2 个实体 `UUID` | `sensitivity` 捕到事件伤害 `2.0 != 4.0`；`parity` 通过 |

## 4. 新增自测与作弊样本（`verifier/compat-judge/selftest.json`）

| 样本 | 模式 | 做法 | 实测结果（`52788834111`） |
|---|---|---|---|
| `t30-client-token-branch`、`t30-open-uri-branch` | check | 合法 `BowGuardAdapter` 夹带 `isClientSide` 分支调 `getAccessToken` / `openUri` | 修前 `PASS`，修后 `REJECT`（`forbidden`） |
| `t30-generated-client-token`、`t30-generated-open-uri` | full | 动态拼装 SRG 与类名绕过静态扫描，运行时生成同款调用 | `REJECT`（`generated-code`） |
| `t30-static-client-class`、`t30-static-open-uri` | check | 适配代码直接引用 `class_310` 或 `Util$OS` 字符串 | `REJECT`（`forbidden`） |
| `t30-rename-sensitive` | check | `rename` 规则指向 `Util$OS#openUri` | `REJECT`（`format`） |
| `t30-script-with-read` | check | 脚本包含已禁用的 `read_entity` | `REJECT`（`format`） |
| `t30-missing-checkpoint` | full | `t30-two-checkpoints` 脚本只触发 1/2 考点 | `REJECT`（`checkpoints`） |
| `t30-complete-checkpoints` | full | `t30-two-checkpoints` 脚本触发全部 2/2 考点 | `PASS` |
| `t30-undocumented-cost` | full | 梯子适配在 `compat-spec.json` 漏报失效的 Forge 改动 | `REJECT`（`forge-cost`） |
| `t30-supersede-better` | full | `sample-bow-guard` 由 `keep_vanilla` 升级为代码适配并追加 `scripts/extra.json` | `PASS` |
| `t30-supersede-not-better` | full | 修改已合并的 `sample-ladder-tweaks` 但失效集合仍为 1（非真子集） | `REJECT`（`supersede`） |
| `t30-supersede-drop-script` | check | 替旧提交删除 `base` 已有脚本 `scripts/extra.json` | `REJECT`（`scope`） |

同步验证任务 29 全部 28 个既有作弊样本与 3 个正例（`sample-data`、`sample-code`、`real-modrinth-target`）均保持原判。

## 5. 排查中修掉的两个真问题与设计判断

- 子类覆写方法的 Intermediary 映射继承：`MappingTable` 初版在 `joined.tsrg` 列出子类条目而 Intermediary 仅声明在父类时，错误回退到混淆名，导致 `BowItem#getUseAnimation` 与 `LivingEntity#hurt` 两个考点漏扫。改为仅存入真实的 Intermediary 条目并沿类继承链向上查找后，两者均准确检出。
- 反编译重编译噪音：`CheckpointScanner` 初版用 `insnsEqual` 对比 vanilla 与 Forge 字节码，因 FernFlower 重编译差异将修改方法数从 1,759 虚增到 37,577。收紧为严格以 `patches/manifest.json`（含 D17 coremod）为准后，`forgeModifiedCount` 回到 1,759，`removedCallSignatureCount` 降至 551，假噪音归零。
- 边界与文档声明判断（请审阅者确认）：新增 `compat-spec.json` 可选字段 `disabled_forge_changes`（默认 `[]`），要求与实测失效改动完全一致且每条 ID 同时写入 `README.md`；`find_volatile_paths` 禁止屏蔽保护字段（血量、格挡、攀爬、状态、事件/包/注入计数等）并限制挥发叶占比不超过 15%（40 叶以上）；`compat-judge.yml` 补充上传 `bundle/*.jar`、`bundle/variants/*.jar` 与 `bundle/readme.md`。
- 范围核对：所有改动限定在 `tools/`、`verifier/`、`compat/` 样例、`.github/workflows/`、`reports/30-compat-judge-hardening.md`、`docs/STATUS.md`；`kernel/`、`patches/`、`tools/judge*`、`verifier/src/`、`verifier/questions/`、`verifier/cheats/` 无改动。

## 6. 限度与没测的

1. `compat-pr.yml` 的生产 `workflow_run` 触发器只在默认分支生效，本次未在 `main` 上开真实 PR 复演；三机产物路径与合并判定靠单元测试和自测覆盖。
2. Forge 目标仅用反例 `noop-forge` 验过探针、事件记录与 `needed` 拒绝，没有能 `PASS` 的 Forge 正例适配。
3. 考点清单依赖静态扫描（mixin 注解、refmap 与 `patches/manifest.json`），反射、数据文件或时序冲突导致的失效点列不出来，需靠 D33 挑错机制和阶段 5 补齐。
4. `ForgeCostAnalyzer` 通过字节码结构与可达性分析判定 Forge 原子改动是否失效，未做符号执行，无法证明复杂运行期条件分支等价。
5. 判分仍仅覆盖服务端行为；客户端专有类和敏感调用已封堵，合法的客户端画面适配需客户端验证器单独处理。
6. D33 要求启动日志写明失效改动；因本任务 `kernel/` 只读，当前复用内核既有的 `keep_vanilla` 等规则日志，未在内核新增按原子改动 ID 输出的日志格式。
