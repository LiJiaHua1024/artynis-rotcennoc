# 当前状态

更新：2026-12-26

- 阶段 0 试路：过关
- 阶段 1 微内核：第 1 段（补丁引擎）通过，第 2 段进行中
- 阶段 2 验证器：服务端部分通过，客户端部分未开始
- 远程测试：通过，审阅见 `reports/04-review.md`
- 执行者：Gemini 4 Neon
- 仓库：https://github.com/LiJiaHua1024/artynis-rotcennoc ，公开

## 现在做，两个会话同时进行

| 任务 | 分支 | 文件夹 | 可以写的目录 |
|---|---|---|---|
| `tasks/05-forge-bootstrap.md` | `task/05` | `E:\artynis-05` | `kernel/`、`patches/`、`tools/` |
| `tasks/06-fast-verifier.md` | `task/06` | `E:\artynis-06` | `verifier/`、`testmods/` |

- 两边都可以在 `.github/workflows/` 新增自己的文件，文件名以任务编号开头，不改已有的工作流
- 每个任务同时运行的 Actions 作业不超过 9 个
- 需要查 Forge 或 Minecraft 的类时，读 `E:\artynis-rotcennoc\.cache` 里已下载的文件，只读不写

## 进度

- 任务 05：未开始
- 任务 06：完成，待审阅（报告见 `reports/06-fast-verifier.md`，`06-fast-verifier.yml` full06 Run `51953978699` 11/11 通过）

## 等待决定

无

## 已知的坑

- 验证器是 Forge 模组，内核能加载 Forge 模组之后才能检查我们这边
- 一台 `ubuntu-latest` 只开 1 个游戏实例最快
- `full.yml` 可以对任务分支手动触发：`gh workflow run full.yml --ref task/05 -f suite=task02`
