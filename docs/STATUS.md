# 当前状态

更新：2026-12-27

- 阶段 0 试路：过关
- 阶段 1 微内核：第 1 段（补丁引擎）通过，第 2 段（任务 05）已完成待审阅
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

- 任务 05：6/6 过关条件全部通过，报告已写入 `reports/05-forge-bootstrap.md`，待审阅者验收后合并 `task/05` 至 `main`。代替 9 个 FML/EventBus 类（0 改 `forge-universal`、未改 Fabric Loader），手写 8 处启动/进世界必需 Mixin；单命令 `uv run --project tools python tools/verify_task05.py --top100-parallel 2` 在 Actions run `52041157093`（1,085.0s）通过条件 1–5（双端全类比对 0 意外差异、跨类引用 0 未归类、双端 1,200 刻+重启 0 额外 ERROR 且重启 0 额外 WARN、生命周期与全注册表 0 差异、Fabric API+Top 100 审计 0 崩溃 0 新增非渲染失败）。
- 任务 06：未开始

## 等待决定

- 审阅者验收任务 05（`task/05` 分支及 `reports/05-forge-bootstrap.md`）

## 已知的坑

- 验证器是 Forge 模组，内核能加载 Forge 模组之后才能检查我们这边
- 一台 `ubuntu-latest` 只开 1 个游戏实例最快
- `full.yml` 可以对任务分支手动触发：`gh workflow run full.yml --ref task/05 -f suite=task02`
