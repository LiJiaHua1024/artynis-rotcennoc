# 当前状态

更新：2026-12-27

- 阶段 0 试路：过关
- 阶段 1 微内核：Forge 能在 Fabric 上启动，能加载未修改的 Forge 模组。30 个下载量最高的真实模组里 24 个能启动并进入世界
- 阶段 2 验证器：服务端、快速模式、客户端通过
- 最近一次审阅：`reports/07-08-review.md`
- 执行者：Gemini 4 Neon
- 仓库：https://github.com/LiJiaHua1024/artynis-rotcennoc ，公开

## 现在做

| 任务 | 分支 | 文件夹 |
|---|---|---|
| `tasks/09-loading-fixes.md` | `task/09` | `E:\artynis-09` |

## 之后

1. 任务 09 合并后，做 D24 的实验：下载量第 101 到 400 的 Fabric 模组，测冲突率和自动适配
2. 按 D23 做微内核冻结前审查
3. 阶段 3 拆题

## 进度

- 任务 09：未开始

## 等待决定

无

## 已知的坑

- 装了添加生物的 Fabric 模组（实测 Cobblemon）、Sodium 或 Embeddium 时，现在启动会崩，任务 09 修
- 冲突方法的数量以 `patches/conflicts.json` 为准，现在生效的是 127 个
- 一台 `ubuntu-latest` 只开 1 个游戏实例最快
