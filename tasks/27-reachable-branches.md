# 任务 27：让门槛剩下的 10 条分支跑到

任务 21 把 14 条分支报为走不到，审阅者只批了 4 条。下面 10 条能走到，只是当时的任务不许改 `testmods/`。

先读 `AGENTS.md`，`docs/DECISIONS.md` 的 D11、D29、D31，`reports/21-gates.md` 第 2、3 节。

| 题 | 分支 | 怎么走到 |
|---|---|---|
| `t11-attr-modifiers` | `artynis$applyForgeAttributeModifiers` #5、#6、#7 | 同一个物品同时被 Forge 和 Fabric 改属性 |
| `t11-bucket-sound` | `BucketItem#m_7718_` #1 | 倒出声音为空、又属于熔岩标签的自定义流体 |
| `t11-entity-dimension` | `lambda$changeDimension$16` #1 | 场景里用自定义 `ITeleporter` 传送 |
| `t11-entity-dimension` | `artynis$changeDimension` #2 | Fabric 传送接口触发、Forge 事件取消 |
| `t11-furnace-tick` | `artynis$forgeCanBurn` #3 | 结果为空的熔炼配方 |
| `t11-furnace-tick` | `artynis$forgeCanBurn` #7、#8 | 结果最大堆叠小于 64 的熔炼配方 |
| `t11-tag-load` | `artynis$buildWithForgeAndFabricRemovals` #7 | 同一标签同时有 `remove` 和 `fabric:remove` |

## 边界

代码写在 `testmods/`、`verifier/harness/`、题目文件的场景和生成器、工作流。`tools/judge*` 只读，不写 `uncovered`。新增场景和撤回条目的名字带 `t27`。跑到之后发现实现和预期不一致的，先提交失败的测试，再单独提交 `patches/` 的修复。

## 过关条件

1. `--question all` 换 10 个种子全部通过。
2. 10 条逐条列：哪个场景走到、运行号。确实走不到的给出试过的办法和运行号。
3. 作弊样本仍全部被拒。

## 交付

`reports/27-reachable-branches.md`，30 到 70 行。更新 `docs/STATUS.md` 自己那一行。同时运行的游戏任务不超过 4 个。
