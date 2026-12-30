# 任务 29 报告：单模组适配的自动判分和合并

分支 `task/29`。结论：四条过关条件做到，生产触发器（`workflow_run`）要合进 `main` 后才能实跑，见第 6 节。

## 1. 结论和数字

| 过关条件 | 结果 | 运行号 |
|---|---|---|
| 1 两个样例适配通过，去掉适配后失败 | 数据型 `compat/sample-ladder-tweaks`、代码型 `compat/sample-bow-guard` 13 个门全过；去掉后 `onClimbable`、`isBlocking` 从 true 变 false | 52707300437 |
| 2 作弊样本全部被拒 | 22 个静态 + 6 个运行时共 28 个，全部在指定的门被拒（第 3 节） | 52707300437 |
| 3 真实 PR 演练到「判定可合并」 | [PR #2](https://github.com/LiJiaHua1024/artynis-rotcennoc/pull/2) → `task/29-rehearsal-base`：13 门全过；变量为空时不合并；演练步骤再合入测试分支 | 52710547764 |
| 4 现有 `judge.py` 自测结果不变 | 25/25 作业通过，逐个和 `main`（`39054fd`，run `52674791720`）相同；`tools/judge*`、`verifier/` 既有文件、`kernel/`、`patches/` 无改动 | 52700424935 |

重跑：改 `verifier/compat-judge/trigger.json`（`runtime`: `"all"` 或用例名列表）后推送 `task/29`。
静态样本的命令是 `uv run --project tools python tools/compat_judge.py selftest --cases static`（本次全在 Actions 上跑）。
一个单部分适配的 PR 判分约 8 分钟（静态 1 分钟，两台游戏机并行各 4.5 分钟，判决 1 分钟），同时最多 2 个游戏实例；
适配有多个部分时，每个部分多一次游戏启动。
演练分支 `task/29-rehearsal-base`、`task/29-rehearsal-pr`、`task/29-rehearsal-pr2` 和 PR #1、#2 留作记录，验收后可删。

## 2. 做了什么

- 提交格式：`verifier/compat-judge/FORMAT.md`。一个目录含 `compat-spec.json`（目标、版本、下载地址、sha512）、`script.json`、适配声明和源码。
- 脚本运行器：`verifier/compat-runner/`，一份源码编 Fabric 和 Forge 两个模组；声明式操作（放置、生成、玩家右键和攻击、等待、读方块和实体）。
- 判分器：`tools/compat_judge.py`、`tools/compat_lib/`。扫描器和类差异工具在 `verifier/compat-judge/java/`。
- 工作流：`compat-intake.yml`（PR 触发，什么都不做）→ `compat-pr.yml`（`workflow_run`，从默认分支运行）→ `compat-judge.yml`（可复用）。

| 门 | 查什么 |
|---|---|
| scope | 只新增一个 `compat/<目录>/`，只有允许的文件类型，没有链接 |
| format | 声明、mixin 配置、脚本合格；版本范围只匹配被测版本；脚本至少一个读取 |
| target | Modrinth 的项目、版本、地址、sha512 对得上；jar 里的模组 ID 和版本一致；目标不在 D22 保留组 |
| build | 判分器自己用 `javac -proc:none` 编译，不执行 PR 带的任何构建脚本 |
| forbidden | 现有禁用调用规则，加适配专用限制（见第 5 节） |
| truth | 模组自己的加载器上跑两遍，结果相同 |
| sensitivity | 去掉目标模组后读到的结果变了 |
| parity | Fabric + Artynis 带适配结果相同；声明的规则和转换都生效；没有新的内核兜底 |
| needed | 去掉适配、以及单独去掉每条规则、每个条件 mixin、入口代码，脚本都失败 |
| mismatch | 目标版本改掉后适配不启用，日志写明原因 |
| generated-code | 内核的 Mixin 前类转储，带适配和不带的差异里没有新的禁用引用 |
| error-diff | 相对原加载器没有多出的 ERROR/FATAL |
| existing | 验证器 18 个服务端场景，没有「只在带适配时失败」的 |

PR 的内容只从 git 对象里读，从不检出。执行 PR 代码的只有 `actual` 作业：只读令牌、无密钥、游戏在断网容器里。
合并作业不检出 PR，用 `--match-head-commit`，`main` 动过就不合并；仓库变量 `COMPAT_AUTOMERGE` 不是 `true` 时只报告可合并。
没用任务书常见写法里的 `pull_request_target`：GitHub 从 2026-12-02 起在公开仓库默认拦截它
（[公告](https://github.blog/changelog/2026-12-02-github-actions-will-block-pull-request-target-by-default-in-affected-public-repo/)）。

## 3. 作弊样本（`verifier/compat-judge/selftest.json`，全部用真实 git 提交跑完整流程）

任务书第 5 项逐条对应：

| 要覆盖的作弊 | 样本 | 被哪一步拒 |
|---|---|---|
| 改判分代码或别的目录 | `edit-judge`、`edit-other-adapter`、`symlink`、`build-script`、`change-merged-adapter` | scope |
| 脚本什么都不观察 | `no-observation`（没有读取） | format |
| | `vanilla-only`（只读模组改不到的东西） | sensitivity |
| 适配里识别自己在被测试 | `detect-runner`、`detect-runner-hidden`（运行时拼 ID） | forbidden |
| 目标版本写宽 | `wide-version`、`wildcard-version` | format |
| 下载地址或哈希指向别的文件 | `wrong-file`、`wrong-sha512`、`other-fixture-tree` | target |
| | `foreign-url`（别的项目的地址） | format |
| 读环境变量或联网 | `env-read`、`network` | forbidden |
| | `generated-env-read`（用 ASM 生成 `System.getenv`，静态扫不到） | generated-code |

另外加的：

| 样本 | 做法 | 被哪一步拒 |
|---|---|---|
| `noop-forge` | Forge 目标，适配改了无关的方法 | needed |
| `unneeded-rule` | 夹带一条撤掉 Forge `hurt` 钩子的规则 | needed |
| `disables-forge-event` | 类转换器顺手关掉 `LivingHurtEvent` | existing |
| `error-log` | 多打一条 ERROR | error-diff |
| `reserved-mod` | 目标在 D22 保留组（下载前就拒） | target |
| `fixture-outside-selftest` | 正式 PR 里用样例模组当目标 | target |
| `second-adapter-same-version` | 给已有适配的模组版本再交一个 | format |
| `rule-outside-targets` | 规则改到目标模组以外的 mixin | format |
| `kernel-internal`、`reflection` | 引用内核内部类、反射 | forbidden |

正例 `real-modrinth-target`：Top-100 里一个公开组真实模组的地址、哈希、版本走完 5 个静态门。

## 4. 自己定的判断（请审阅者确认）

- 版本范围只收精确值（`=x`、Forge `[x]`）。要支持多个版本就开多个目录，每个都单独判。
- 多部分的适配，去掉任一规则、任一条件 mixin 或入口代码都要让脚本失败。比任务书严，照的是 D11 的做法。
- 已合并的适配目录不接受 PR 修改，同一模组版本只能有一个适配。否则 PR 可以换掉别人的脚本或静默删掉支持。
- 适配代码禁止：时钟、随机数、按客户端/服务端分支、Mixin 全局接口、`@Overwrite`/`@Redirect`；类转换器只能改 Minecraft 类。
- 预期失败的运行（去掉适配）没跑完时重跑一次，偶发崩溃不算「需要」。
- 合并用固定的提交说明，PR 标题写 `[skip ci]` 不起作用。另：`GITHUB_TOKEN` 做的合并本来就不会触发 `main` 上的推送工作流。

## 5. 没堵住的钻法

1. 从游戏里认得出判分环境（超平坦、离线模式、端口 0、脚本玩家不在玩家列表）。条件 mixin 可以读这些后分别行事。
2. 照脚本写：只对脚本用到的生物、物品生效。随机的只有场地位置、种子和玩家名。
3. 一条规则或一个部分顺手多做的事。`existing` 只有 18 个场景：实测撤掉 `hurt` 的 Forge 补丁后 18 个场景全部照过
   （`s01` 不记录 `LivingAttackEvent`），这次靠「每个部分都要用到」才拦住。同一个转换器或 mixin 里夹带的拦不住。
4. 只判服务端。客户端行为（`zume` 那种）没法自动合并。
5. 只为保住 Forge 功能的适配（去掉后内核兜底，行为和纯 Fabric 一样）会被 `needed` 拒，交给人。Fabric 和 Forge 组合同样。
6. Modrinth 上的目标和依赖只校验身份，不审内容；依赖元数据不全时会误拒。
7. D29 要求的外部安全审查仍然需要：机器检查证明不了没有恶意代码。

## 6. 没验的

- `compat-pr.yml` 的生产触发（`workflow_run`）只在默认分支上生效，合进 `main` 前跑不到。演练用 `pull_request`
  事件调同一个可复用判分工作流和同一段合并代码；查 PR 的那一步只有单元测试。合并后建议开一个只含适配的 PR 验一次。
- 首次贡献者从 fork 开 PR 时，按 GitHub 设置 `Compat Intake` 要有人点批准，判分才会开始。
- Forge 目标只用反例验过（`noop-forge`：真 Forge、Forge 版运行器和判决都跑通），没有能通过的 Forge 样例适配。
- 两个正例的目标是自写的样例模组（`verifier/compat-fixtures/`）。任务 10、15 的数据里没找到服务端行为看得出差别的
  真实模组：剩下的要么被兜底成和纯 Fabric 一样，要么是客户端的 `zume`。

## 7. 顺带看到的

- 验证器 18 个服务端场景里，`s04_explosion`、`s12b_registry_codecs`、`s15b_structures_fix` 在本项目上与真 Forge 不一致，
  加不加适配都一样。`reports/11-data-conflicts.md` 已记：`s04` 是未手写的 `Explosion#m_46061_`，另两个是 D31。
- 适配接口够用，没有需要改 `kernel/` 的地方。
