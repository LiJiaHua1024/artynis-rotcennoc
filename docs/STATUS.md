# 当前状态

更新：2026-12-30

- 阶段 0 试路：过关
- 阶段 1 微内核：进行中。30 个下载量最高的真实 Forge 模组里 29 个能启动并进入世界（功能没测）
- 阶段 2 验证器：服务端、快速模式、客户端通过
- 最近一次审阅：`reports/20-24-review.md`。任务 20、21、22 通过并合入 `main`，24 退回返工
- 执行者：按任务分派，见 D14
- 仓库：https://github.com/LiJiaHua1024/artynis-rotcennoc ，公开

## 现在做

| 任务 | 分支 | 状态 |
|---|---|---|
| `tasks/23-common-mod-conflicts.md`（其他模组冲突，服务端和通用） | `task/23` | 已完成，测试/实现与回归通过，待验收（`reports/23-common-mod-conflicts.md`） |
| `tasks/24-render-kernel.md` 末节（返工：物品渲染） | `task/24` | 可开，给强模型 |
| `tasks/27-reachable-branches.md`（门槛剩下的 10 条分支） | `task/27` | 已完成：10 条全部跑到（10 种子 PASS，运行 `52690228462`），22/22 作弊被拒，见 `reports/27-reachable-branches.md` |
| `tasks/28-question-split.md`（拆题脚本和清单） | `task/28` | 可开，给中上模型 |
| `tasks/29-compat-judge.md`（单模组适配的判分和自动合并） | `task/29` | 做完，待验收：`reports/29-compat-judge.md`。自动合并默认关（`COMPAT_AUTOMERGE`） |
| `tasks/25-freeze-sabotage.md`（冻结审查：查全和弄坏） | `task/25` | 等 24 合并，给强模型 |
| `tasks/26-freeze-review.md`（冻结审查：6 个方向） | `task/26-*` | 等 24 合并，给强模型 |

用户说「验收 N」时验收任务 N。

## 之后

1. 冻结审查有确认的问题就再审一轮，直到一轮没有新问题（D23）
2. 冻结内核，阶段 3 按 28 的清单写题目测试

## 已知的坑

- 合并门槛还不能用于自动合并：10 条分支没跑到（任务 27）；`compat/` 的判分和 PR 自动合并还没做（任务 29）
- 装 Sodium 或 Embeddium 仍然启动不了（任务 24 合并前）；Forge 版 Embeddium 和 Oculus 装不了
- 考试半 25 条没解决的注入里 8 条丢功能，其中 `zume` 的 5 条要靠 `compat/` 适配
- 玩家电脑上生成 Forge 类在 `main` 上只验过 Linux
- 一台 `ubuntu-latest` 只开 1 个游戏实例最快
- 任务 08 工作流重跑失败任务时，下游可能下载到第一次的旧产物，要开新运行
