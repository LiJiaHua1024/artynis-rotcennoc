# 当前状态

更新：2026-12-30

- 阶段 0 试路：过关
- 阶段 1 微内核：进行中，只差冻结前审查（任务 25、26）。30 个下载量最高的真实 Forge 模组里 29 个能启动并进入世界（功能没测）
- 阶段 2 验证器：服务端、快速模式、客户端通过
- 最近一次审阅：`reports/23-29-review.md`。任务 23、24、27、28、29 通过并合入 `main`
- 执行者：按任务分派，见 D14
- 仓库：https://github.com/LiJiaHua1024/artynis-rotcennoc ，公开

## 现在做

| 任务 | 分支 | 状态 |
|---|---|---|
| `tasks/25-freeze-sabotage.md`（冻结审查：查全和弄坏） | `task/25` | 已完成，待验收（`reports/25-freeze-sabotage.md`，查全 run 52795102109，弄坏 38/38 run 52879750597） |
| `tasks/26-freeze-review.md`（冻结审查：6 个方向） | `task/26-*` | 可开，每个方向一个会话，给强模型 |
| `tasks/30-compat-judge-hardening.md`（适配判分收紧） | `task/30` | 已完成，待验收（`reports/30-compat-judge-hardening.md`） |
| `tasks/31-revert-completeness.md`（撤回清单按拆题清单核对） | `task/31` | 可开，给中上模型 |

用户说「验收 N」时验收任务 N。

## 之后

1. 冻结审查有确认的问题就再审一轮，直到一轮没有新问题（D23）
2. 冻结内核，阶段 3 按拆题清单写题目测试
3. 开放贡献前：判分提速（D34）、挑错和 `join.txt`（D33）

## 已知的坑

- 适配自动合并的开关 `COMPAT_AUTOMERGE` 没打开；代码适配能藏只在客户端执行的代码，任务 30 堵上前不开
- 题目的撤回清单还没按拆题清单核对（任务 31）
- 内核渲染桥有几处吞异常后返回默认值，归任务 26 的 `errors` 方向
- Forge 版 Embeddium 和 Oculus 装不了；Sodium 和 Embeddium 的画面显示没有完整验过
- 考试半 25 条没解决的注入里 8 条丢功能，其中 `zume` 的 5 条要靠 `compat/` 适配
- Windows 有桌面的客户端进世界没测
- 一台 `ubuntu-latest` 只开 1 个游戏实例最快
- 任务 08 工作流重跑失败任务时，下游可能下载到第一次的旧产物，要开新运行
