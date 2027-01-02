# 任务 38：查写题报出的疑似内核缺陷

写题第 2 到 12 批（任务 36）有 8 道题判成 `SUSPECTED_KERNEL_BUG`：真 Forge 两次一致、每处撤回都抓到、分支走全，只有本项目和真 Forge 的记录不一样。本任务查清每道的原因，是内核或补丁的缺陷就修。

先读 `AGENTS.md`（用远程模式那条），`docs/DECISIONS.md` 的 D8、D23 补充（缺陷分级和归哪里修）、D31，`verifier/AUTHORING.md`。

## 题目

场景在各自的写题分支上，差异和日志在对应运行的产物 `task36-judge` 的 `summary.md`。

| 题 | 类 | 分支 | 运行 | 差异 |
|---|---|---|---|---|
| Q1106 | `Ingredient` | `origin/q/3-02` | 53244611106 | Forge 的严格 NBT 原料 `fromNetwork` 在本项目抛 `IllegalArgumentException` |
| Q1006 | `ResultSlot` | `origin/q/3-08` | 53263028518 | `onTake` 没走到 Forge 的 `getCraftingRemainingItem`，合成玩家也没设上 |
| Q1009 | `ArmorItem` | `origin/q/4-07` | 53266922405 | 击退抗性修饰器加了两次（0.5，Forge 是 0.25） |
| Q0535 | `ReloadableServerResources` | `origin/q/4-08` | 53265743848 | `loadResources` 在本项目空指针 |
| Q0461 | `GameTestRegistry` | `origin/q/4-07` | 53266922405 | `turnMethodIntoTestFunction` 没用注解里的模板名 |
| Q0462 | `GameTestRegistry` | `origin/q/4-09` | 53266928135 | `turnMethodIntoConsumer` 调私有构造器报 `IllegalAccessException` |
| Q0684 | `Entity` | `origin/q/4-03` | 53263849027 | `setPosRaw` 之后本项目多加载了十几个区块 |
| Q0698 | `Entity` | `origin/q/1-07` | 53263296526 | `move` 对 level 多调用一次（26 对 25） |

同批别的题也报了 `SUSPECTED_KERNEL_BUG`，原因是判分器把 Q0535 的崩溃日志算给了整批，或者是中间名没换成 Mojang 名，归任务 37，这里不查。

## 要做的

每道题按顺序回答，答案和证据写进报告：

1. 差异来自哪里：内核或补丁；Fabric API 或 Fabric Loader 在同一方法上的改动（名单外的冲突）；环境差别（例如两边出生点区块数量不同）；场景本身不稳定。用启动游戏的结果说明，光读代码得出的结论标成“未验证”。
2. 按 D23 补充的问题定级，P0、P1 贴出做了同样事情的已发布模组证据。Q0461、Q0462 的 `GameTestRegistry` 只在开发环境的游戏测试里用，先说清玩家会不会走到。
3. 内核或补丁的缺陷就修。名单外冲突按 D8 和 D31 处理：能在 `patches/` 用可叠加的注入两边都保住就做；做不到写出选项，交审阅者。环境差别和场景问题写清原因，不改代码。

## 边界

分支 `task/38`，从 `origin/main` 开。可写 `kernel/`、`patches/`、`testmods/`、自己的工作流。可以把这 8 道题的两个文件从写题分支原样拷进 `task/38` 用来判分，不许改它们，也不许改 `verifier/`。某道题你认为场景错了，报告里写证据，由审阅者定。

## 过关条件

每项附运行号。

1. 8 道题各有结论和证据。修了的题用 `36-question-trial.yml` 判成 `PASS`。
2. 动了 `kernel/` 或 `patches/`：任务 07 条件 5（`07-mod-loading.yml -f mode=c5`）和 `main` 比没有新增失败；`full.yml`、`12-judge-selftest.yml` 通过；8 道题所在的 7 个写题分支上原来 `PASS` 的题，在你的改动上仍然 `PASS`。
3. 修复要改冻结的接口时先停下，写出选项交审阅者。

某道题试三次仍查不清或修不好，照实写做法和运行号，接着做下一道。8 道都处理完才算结束。

## 交付

`reports/38-suspected-kernel-bugs.md`，开头一节“接手须知”，然后每题一节：原因、级别、改了什么、运行号。更新 `docs/STATUS.md` 自己那一行。
