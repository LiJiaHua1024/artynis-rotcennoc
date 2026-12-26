# 当前状态

更新：2026-12-26

- 阶段 0 试路：过关
- 阶段 1 微内核：第 1 段（补丁引擎）通过，漏掉的 coremod 归入第 2 段
- 阶段 2 验证器：服务端部分通过，客户端部分未开始
- 审阅见 `reports/02-03-review.md`
- 执行者：Gemini 4 Neon
- 仓库：https://github.com/LiJiaHua1024/artynis-rotcennoc ，公开

## 下一步，按顺序做

1. 审阅者验收并合并 `task/04`（报告见 `reports/04-remote-testing.md`）
2. 任务 04 合并后，下面两个可以同时做：
   - `tasks/05-forge-bootstrap.md`：阶段 1 第 2 段
   - `tasks/06-fast-verifier.md`：加快验证，阶段 3 开始前必须完成

## 进度

- 任务 04：已完成，待审阅验收（分支 `task/04`，5/5 过关条件通过）
- 任务 05：未开始，等任务 04 合并
- 任务 06：未开始，等任务 04 合并

## 等待决定

无

## 已知的坑

- 验证器是 Forge 模组，内核能加载 Forge 模组之后才能检查我们这边
- `ubuntu-latest`（4 vCPU）上单机并发超过 1 个 Forge 实例会因启动争抢降低吞吐，全量工作流默认单机 1 实例靠分片扩展
