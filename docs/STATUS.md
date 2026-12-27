# 当前状态

更新：2026-12-27

- 阶段 0 试路：过关
- 阶段 1 微内核：第 1、2 段通过。Forge 能在 Fabric 上启动并进入世界，还不能加载外部 Forge 模组
- 阶段 2 验证器：服务端和快速模式通过，客户端部分未做
- 最近一次审阅：`reports/05-06-review.md`
- 执行者：Gemini 4 Neon
- 仓库：https://github.com/LiJiaHua1024/artynis-rotcennoc ，公开

## 现在做，两个会话同时进行

| 任务 | 分支 | 文件夹 | 可以写的目录 |
|---|---|---|---|
| `tasks/07-mod-loading.md` | `task/07` | `E:\artynis-07` | `kernel/`、`patches/`、`tools/`、`testmods/` |
| `tasks/08-client-verifier.md` | `task/08` | `E:\artynis-08` | `verifier/` |

- 两边都可以在 `.github/workflows/` 新增自己的文件，文件名以任务编号开头，不改已有的工作流
- 每个任务同时运行的 Actions 作业不超过 9 个
- 需要查 Forge 或 Minecraft 的类时，读 `E:\artynis-rotcennoc\.cache` 里已下载的文件，只读不写

## 进度

- 任务 07：已完成，待审阅（`reports/07-mod-loading.md`，`c7-onecmd` run `52058733320`、`c6` run `52058279338`）
- 任务 08：未开始

## 等待决定

无

## 已知的坑

- 冲突方法的数量以 `patches/conflicts.json` 为准，现在生效的是 127 个
- 一台 `ubuntu-latest` 只开 1 个游戏实例最快
- `full.yml` 可以对任务分支手动触发：`gh workflow run full.yml --ref task/07 -f suite=task02`
