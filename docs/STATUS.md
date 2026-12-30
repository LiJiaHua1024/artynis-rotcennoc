# 当前状态

更新：2026-12-31

- 阶段 0 试路：过关
- 阶段 1 微内核：进行中，`task/26-loading` 类加载顺序三轮审查完成（8 项缺陷 L1–L8 修复、第 3 轮零新缺陷收敛，任务 07 条件 1–5 回归新增失败 0），待审阅
- 阶段 2 验证器：服务端、快速模式、客户端通过
- 最近一次审阅：`reports/23-29-review.md`。任务 23、24、27、28、29 通过并合入 `main`
- 执行者：按任务分派，见 D14
- 仓库：https://github.com/LiJiaHua1024/artynis-rotcennoc ，公开

## 现在做

| 任务 | 分支 | 状态 |
|---|---|---|
| `tasks/25-freeze-sabotage.md`（冻结审查：查全和弄坏） | `task/25` | 可开，给强模型 |
| `tasks/26-freeze-review.md`（冻结审查：`loading` 类加载顺序） | `task/26-loading` | 已完成，待审阅：`reports/26-loading.md`（L1–L5 未修 `52802689113` -> 修复 `b6a54ed`/`a4976d1` 通过 `52805723757`；L6–L8 未修 `52821650936` -> 修复 `23838cd` 通过 `52823560768`；任务 07 回归 `52826459066` 新增失败 0） |
| `tasks/30-compat-judge-hardening.md`（适配判分收紧） | `task/30` | 可开，给最强模型。打开自动合并前必须做完 |
| `tasks/31-revert-completeness.md`（撤回清单按拆题清单核对） | `task/31` | 可开，给中上模型 |

## 之后

1. 审阅 `task/26-loading` 及其他冻结审查方向报告
2. 完成任务 25、30、31 后冻结微内核接口
3. 阶段 3 按拆题清单写题目测试

## 已知的坑

- `COMPAT_AUTOMERGE` 在任务 30 堵上前不开；撤回清单待任务 31 核对
- 内核渲染桥吞异常归任务 26 `errors` 方向
- Forge 版 Embeddium 和 Oculus 装不了；`zume` 的 5 条注入需靠 `compat/` 适配
- 一台 `ubuntu-latest` 只开 1 个游戏实例最快；同时运行的游戏任务不超过 4 个
