# 任务 26：冻结前审查之二，分方向找内核的 bug

D23 里列不全的部分。任务 24 合并后才开始。一个会话只审一个方向，互相不看结论。没有参与写过内核的会话才能接。

| 代号 | 方向 |
|---|---|
| `loading` | 类加载顺序 |
| `init` | 初始化时机 |
| `threading` | 多线程 |
| `cache` | 缓存（含玩家电脑上生成的缓存） |
| `errors` | 出错处理 |
| `interplay` | 模组之间的影响 |

先读 `AGENTS.md`，`docs/DECISIONS.md` 的 D15、D23、D30，`kernel/`。不读其他方向的分支和报告。

## 要做的

在自己的方向里找 `kernel/` 的真实缺陷。一个缺陷要有能复现的测试才算数：当前代码上失败。修复另起一个提交，修后测试通过，测试保留。查过而没有问题的地方也列出来，说明怎么查的。

`errors` 方向还要处理任务 24 留下的吞异常（`AGENTS.md` 要求失败要暴露）：`kernel/bridge/FrapiEmitterImpl.java` 和 `FrapiClientModelHelper.java` 里捕获 `Throwable` 后返回默认值或退回原版面片的地方（`getCachedModelData`、`getSingleForgeRenderLayerOrNull`、物品渲染层、四边形环境光遮蔽、`emitBlockQuads` 和 `emitItemQuads` 的兜底），以及 `ForgeModRemapper#readHeaderParents`。

## 边界

分支 `task/26-<代号>`，从 `main` 建。可写 `kernel/`、`testmods/`、`tools/`、本方向自己的工作流。不改 `patches/`、`verifier/`。不出现第三方模组名。新增测试的名字带方向代号。

## 过关条件

1. 每个缺陷：失败运行号、修复提交、通过运行号。
2. 修过内核的，任务 07 条件 1–5 和 `main` 比没有新增失败。
3. 没找到缺陷也算完成，但要列出查过的路径和用的手段，不能只读代码。

## 交付

`reports/26-<代号>.md`，30 到 80 行。同时运行的游戏任务不超过 4 个。
