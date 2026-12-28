# 当前状态

更新：2026-12-28

- 阶段 0 试路：过关
- 阶段 1 微内核：30 个下载量最高的真实 Forge 模组里 29 个能启动并进入世界（功能没测）
- 阶段 2 验证器：服务端、快速模式、客户端通过
- 最近一次审阅：`reports/09-review.md`。任务 09 已合并（`c4e1608`），合并后的完整检查通过；任务 08 那一套在页面上显示失败，原因见审阅记录
- 执行者：Gemini 4 Neon
- 仓库：https://github.com/LiJiaHua1024/artynis-rotcennoc ，公开

## 现在做

| 任务 | 分支 | 文件夹 | 状态 |
|---|---|---|---|
| `tasks/10-auto-adapt.md`（D24） | `task/10` | `E:\artynis-10` | 待审阅（报告见 `reports/10-auto-adapt.md`，考试半崩溃 0/141，规则解决 33/110=30.0% 触发重议 D8） |
| `tasks/11-data-conflicts.md`（D32、28 个冲突方法） | `task/11` | `E:\artynis-11` | 未开始 |

两个可以同时做。

## 之后

1. 手写客户端的 23 个 Fabric API 冲突方法
2. 在用户电脑上生成 Forge 改好的类，发布物不含 Minecraft 代码
3. 定单个模组的适配接口（D30），再按 D23 做微内核冻结前审查
4. 阶段 3 拆题

## 已知的坑

- 装 Sodium 或 Embeddium 仍然启动不了（下一处在材质加载），渲染排在后面
- Forge 版 Embeddium（以及依赖它的 Oculus）装不了
- 多加载器的 Fabric 模组会丢配方和方块模型（实测 Supplementaries），任务 11 修
- 冲突方法大部分还没手写，这些地方保持原版（实测：挖方块、爆炸两个场景和真 Forge 不一致）
- 冲突方法的数量以 `patches/conflicts.json` 为准，现在生效的是 128 个
- 一台 `ubuntu-latest` 只开 1 个游戏实例最快
- 任务 08 工作流重跑失败任务时，下游可能下载到第一次的旧产物，要开新运行
