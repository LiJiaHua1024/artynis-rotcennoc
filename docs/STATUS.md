# 当前状态

更新：2026-12-28

- 阶段 0 试路：过关
- 阶段 1 微内核：30 个下载量最高的真实 Forge 模组里 29 个能启动并进入世界（功能没测）
- 阶段 2 验证器：服务端、快速模式、客户端通过
- 最近一次审阅：`reports/10-11-review.md`。任务 10、11 已合并，合并后的完整检查结果见该文件末尾
- 执行者：按任务分派，见 D14（Gemini 4 Neon 额度已用完）
- 仓库：https://github.com/LiJiaHua1024/artynis-rotcennoc ，公开

## 现在做

| 任务 | 分支 | 文件夹 | 状态 |
|---|---|---|---|
| `tasks/12-verifier-gates.md`（判分入口、随机输入） | `task/12` | `E:\artynis-12` | 未开始 |
| `tasks/16-verifier-gates-rest.md`（其余合并门槛） | 未建 | 未建 | 等任务 12 合并 |
| `tasks/13-client-and-reach.md`（客户端 23 个和距离判定 7 个方法） | `task/13` | `E:\artynis-13` | 进行中：任务 13 工作流 `52487873462` 通过（rserver 8/8、rclient 5/5 可判、cclient 12/12 可判撤回；剥离与对拍全过；颜色 7、粒子 5、声音 1、SheetedDecal、ModelBakery、距离 7 已实现）；8 个客户端渲染方法未做；报告 `reports/13-client-and-reach.md`；条件 4 完整回归未跑 |
| `tasks/14-render-probe.md`（Sodium、Iris 摸底） | `task/14` | `E:\artynis-14` | 未开始 |
| `tasks/15-adapter-followup.md`（没解决的注入、其余 77 个方法） | `task/15` | `E:\artynis-15` | 待验收（`reports/15-adapter-followup.md`） |

12 到 15 可以同时做。分派建议（用户定）：12 给 Sonnet 5.6（额度少，约 12-30 过期），14、15 给 Gemini 4 Carbon，13 给 SWE-2.1 Max，16 等 12 合并后任意。用户说「验收 N」时验收任务 N。

## 之后

1. 按任务 14、15 的结果定渲染和其余冲突方法怎么做
2. 在用户电脑上生成 Forge 改好的类，发布物不含 Minecraft 代码
3. 定单个模组的适配接口（D30），再按 D23 做微内核冻结前审查
4. 阶段 3 拆题

## 已知的坑

- **`main` 上装 Puzzles Lib 或 Debugify 启动崩溃**（通用适配引起，任务 15 第 0 项修）。其他任务改到 `kernel/adapt/` 前先等这个修复
- 装 Sodium 或 Embeddium 仍然启动不了（下一处在材质加载），Forge 版 Embeddium 和 Oculus 装不了
- 考试半 141 个 Fabric 模组里 17 个受影响：9 个让某处 Forge 行为缺失，13 个有自己的注入悄悄失效
- 128 个冲突方法里手写了三十多个，`patches/conflicts.json` 还没有逐项标记
- 条件 5 的 `NR6` 组剩 9 条空路径 ERROR，整项显示失败（任务 15 修）
- 任务 10 的考试半已经看过，再测通用适配要换新样本
- 一台 `ubuntu-latest` 只开 1 个游戏实例最快
- 任务 08 工作流重跑失败任务时，下游可能下载到第一次的旧产物，要开新运行
