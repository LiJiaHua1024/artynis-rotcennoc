# 当前状态

更新：2026-12-31

- 阶段 0 试路：过关
- 阶段 1 微内核：进行中。冻结前审查第一轮完成（任务 25、26，修了 35 个缺陷），按 D23 进行第二轮审查（任务 33）
- 阶段 2 验证器：服务端、快速模式、客户端通过
- 最近一次审阅：`reports/25-31-review.md`。任务 25、26、30、31 通过并合入 `main`
- 执行者：按任务分派，见 D14
- 仓库：https://github.com/LiJiaHua1024/artynis-rotcennoc ，公开

## 现在做

| 任务 | 分支 | 状态 |
|---|---|---|
| `tasks/32-kernel-followups.md`（内核缺陷） | `task/32` | 可开 |
| `tasks/33-freeze-review-round2.md`（`interplay` 方向） | `task/33-interplay` | 已推送 5 个互操作缺陷复现测试与工作流，待记录失败运行号后提交内核修复 |

用户说「验收 N」时验收任务 N。

## 之后

1. 第二轮审查仍有确认的问题就再审一轮，直到一轮没有新问题（D23）
2. 冻结内核，阶段 3 按拆题清单写题目测试
3. 开放贡献前：限流和 fork 过滤、判分提速（D34）、挑错和 `join.txt`（D33）、启动日志写明适配关掉的改动

## 已知的坑

- `forge` 容器收不到注册事件，注册表对拍失败（任务 32）
- 装 Architectury 时，用供应器构造的液体方块启动崩溃（任务 32）
- 适配自动合并的开关 `COMPAT_AUTOMERGE` 没打开。开放贡献要做的几项完成前不开
- `compat-pr.yml` 还没用 `main` 上的真实 PR 走过一遍
- Forge 版 Embeddium 和 Oculus 装不了；Sodium 和 Embeddium 的画面显示没有完整验过
- 考试半 25 条没解决的注入里 8 条丢功能，其中 `zume` 的 5 条要靠 `compat/` 适配
- Windows 有桌面的客户端进世界没测
- 一台 `ubuntu-latest` 只开 1 个游戏实例最快
