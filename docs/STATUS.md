# 当前状态

更新：2026-12-30

- 阶段 0 试路：过关
- 阶段 1 微内核：进行中，冻结前审查（任务 25、26）。`task/26-interplay` 失败基线 run `52792560280` 已确认，已推送 4 项内核修复待远程验收
- 阶段 2 验证器：服务端、快速模式、客户端通过
- 最近一次审阅：`reports/23-29-review.md`。任务 23、24、27、28、29 通过并合入 `main`
- 仓库：https://github.com/LiJiaHua1024/artynis-rotcennoc ，公开

## 现在做

| 任务 | 分支 | 状态 |
|---|---|---|
| `tasks/25-freeze-sabotage.md`（查全和弄坏） | `task/25` | 可开 |
| `tasks/26-freeze-review.md`（`interplay`：模组之间的影响） | `task/26-interplay` | 进行中：失败基线 `52792560280` 已确认，步骤 2 内核修复已推送，待验证通过号与任务 07 条件 1–5 |
| `tasks/30-compat-judge-hardening.md`（适配判分收紧） | `task/30` | 可开 |
| `tasks/31-revert-completeness.md`（撤回清单核对） | `task/31` | 可开 |

## 之后

1. 收集 `task/26-interplay` 修复后通过运行号，按并发 `<= 4` 跑完任务 07 条件 1–5 并写入 `reports/26-interplay.md`
2. 冻结审查一轮无新问题后冻结内核（D23），进入阶段 3 写题目测试
3. 开放贡献前完成判分提速（D34）、挑错和 `join.txt`（D33）

## 已知的坑

- `COMPAT_AUTOMERGE` 开关在任务 30 完成前保持关闭
- 内核渲染桥吞异常归任务 26 `errors` 方向处理
- Forge 版 Embeddium 和 Oculus 装不了；Sodium 画面显示待完整验证
- 一台 `ubuntu-latest` 只开 1 个游戏实例最快；同时运行的游戏任务不超过 4 个
