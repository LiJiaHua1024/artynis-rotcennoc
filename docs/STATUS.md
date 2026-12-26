# 当前状态

更新：2026-12-26

- 阶段 0 试路：过关。审阅见 `reports/01-pilot-review.md`
- 下一步，可以同时做，各用一个会话：
  - `tasks/02-patch-engine.md`（阶段 1 第一段）
  - `tasks/03-verifier.md`（阶段 2）
- 执行者：Gemini 4 Neon
- Gradle 骨架已搭好。`verifier/` 有比较程序的核心，`kernel/`、`patches/` 还没有代码
- Git 已初始化，分支 `main`，没有远程仓库

## 两个会话同时进行时

- 02 只写 `kernel/`、`patches/`、`tools/`；03 只写 `verifier/`、`testmods/`
- 各自只更新下面自己那一行
- 两边都要启动游戏，同时运行的实例合计不超过 6 个

## 进度

- 任务 02：已完成，6 条过关条件全部通过（静态漏判 11 项 <= 20，D8 成立），报告见 `reports/02-patch-engine.md`，待审阅者验收
- 任务 03：已完成，6 条过关条件全部通过（20/20 零差异、42/42 可观测撤回与 36/36 盲测对抗全检出、25 单元 + 100 随机全过），报告见 `reports/03-verifier.md`，待审阅者验收

## 等待决定

无

## 给云端执行者

Gemini Work 看不到本机 E 盘，云端能否启动 Minecraft 也没测过。用它之前，仓库要先推到 GitHub，这一步需要用户授权。
