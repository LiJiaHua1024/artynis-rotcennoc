# 当前状态

更新：2026-12-29

- 阶段 0 试路：过关
- 阶段 1 微内核：30 个下载量最高的真实 Forge 模组里 29 个能启动并进入世界（功能没测）
- 阶段 2 验证器：服务端、快速模式、客户端通过
- 最近一次审阅：`reports/12-14-review.md`。任务 12（判分入口、随机输入）、14（渲染摸底）已合并，合并后的完整检查通过
- 执行者：按任务分派，见 D14
- 仓库：https://github.com/LiJiaHua1024/artynis-rotcennoc ，公开

## 现在做

| 任务 | 分支 | 文件夹 | 状态 |
|---|---|---|---|
| `tasks/13-client-and-reach.md`（客户端 23 个和距离判定 7 个方法） | `task/13` | `E:\artynis-13` | 进行中 |
| `tasks/15-adapter-followup.md`（没解决的注入、其余 77 个方法） | `task/15` | `E:\artynis-15` | 进行中 |
| `tasks/16-verifier-gates-rest.md`（另外三道合并门槛） | `task/16` | `E:\artynis-16` | 待验收（见 `reports/16-verifier-gates-rest.md`） |
| `tasks/17-random-inputs.md`（随机输入扩到 28 个方法） | `task/17` | `E:\artynis-17` | 未开始 |
| `tasks/18-adapter-interface.md`（适配接口、两个内核缺口） | `task/18` | `E:\artynis-18` | 未开始 |
| `tasks/19-player-side-classes.md`（玩家电脑上生成 Forge 类） | `task/19` | `E:\artynis-19` | 未开始 |

都可以同时做。分派按 D14：16、18 的结果机器查不全，给最强的模型；17、19 有做题人改不了的对照，可给便宜模型。用户说「验收 N」时验收任务 N。

## 之后

1. 渲染：任务 15 合并后做 B1（薄委托构造器），再做 B3（模型桥接接口）
2. 其余冲突方法按任务 15 的结果分派
3. 按 D23 做微内核冻结前审查
4. 阶段 3 拆题

## 已知的坑

- **`main` 上装 Puzzles Lib 或 Debugify 启动崩溃**（通用适配引起，任务 15 第 0 项修）。其他任务改到 `kernel/adapt/` 前先等这个修复
- 装 Sodium 或 Embeddium 仍然启动不了（下一处在材质加载），Forge 版 Embeddium 和 Oculus 装不了
- 考试半 141 个 Fabric 模组里 17 个受影响：9 个让某处 Forge 行为缺失，13 个有自己的注入悄悄失效
- 128 个冲突方法里手写了三十多个，`patches/conflicts.json` 还没有逐项标记
- 条件 5 的 `NR6` 组剩 9 条空路径 ERROR，整项显示失败（任务 15 修）
- 一台 `ubuntu-latest` 只开 1 个游戏实例最快
- 任务 08 工作流重跑失败任务时，下游可能下载到第一次的旧产物，要开新运行
