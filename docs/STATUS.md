# 当前状态

更新：2026-12-29

- 阶段 0 试路：过关
- 阶段 1 微内核：进行中。30 个下载量最高的真实 Forge 模组里 29 个能启动并进入世界（功能没测）
- 阶段 2 验证器：服务端、快速模式、客户端通过
- 最近一次审阅：`reports/13-19-review.md`。任务 13（部分）、15–19 已合并
- 执行者：按任务分派，见 D14
- 仓库：https://github.com/LiJiaHua1024/artynis-rotcennoc ，公开

## 现在做

| 任务 | 分支 | 文件夹 | 状态 |
|---|---|---|---|
| `tasks/20-client-render-conflicts.md`（剩下的 8 个客户端渲染方法） | `task/20` | `E:\artynis-20` | 未开始 |
| `tasks/21-gates-for-all-questions.md`（门槛套到 28 题上结论正确） | `task/21` | `E:\artynis-21` | 未开始 |
| `tasks/22-client-mod-conflicts.md`（其他模组冲突，客户端） | `task/22` | `E:\artynis-22` | 已完成：范围 25 项全部通过（g3–g8/g10 运行 `52554691696`，g9 运行 `52560582684`）；条件 2 回归 full/07/11/13/15 通过，见 `reports/22-client-mod-conflicts.md` |
| `tasks/23-common-mod-conflicts.md`（其他模组冲突，服务端和通用） | `task/23` | `E:\artynis-23` | 未开始 |
| `tasks/24-render-kernel.md`（渲染 B1、B3，Windows 验证） | `task/24` | `E:\artynis-24` | 已完成，待审阅（`reports/24-render-kernel.md`，run `52548569851`） |

都可以同时做。20、21、24 给强的模型（渲染难、门和内核机器查不全）；22、23 有真 Forge 对照，可给便宜模型，同一处三次不过就升级。用户说「验收 N」时验收任务 N。

## 之后

1. 按 D23 做微内核冻结前审查
2. 阶段 3 拆题

## 已知的坑

- 合并门槛还不能用于自动合并：套到现有 28 题上会拒绝正确实现（任务 21）
- 装 Sodium 或 Embeddium 仍然启动不了（下一处在材质加载，任务 24 起），Forge 版 Embeddium 和 Oculus 装不了
- 考试半 25 条没解决的注入里 8 条丢功能，其中 `zume` 的 5 条要靠 `compat/` 适配
- 玩家电脑上生成 Forge 类只在 Linux 验过
- 一台 `ubuntu-latest` 只开 1 个游戏实例最快
- 任务 08 工作流重跑失败任务时，下游可能下载到第一次的旧产物，要开新运行
