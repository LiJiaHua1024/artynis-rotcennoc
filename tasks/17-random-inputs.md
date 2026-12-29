# 任务 17：随机输入扩到任务 11 的其余方法

任务 11 手写了 28 个服务端冲突方法，任务 12 给其中 5 个做了随机输入。本任务给其余 23 个做，照现有 5 个的写法。

先读 `AGENTS.md`，`docs/DECISIONS.md` 的 D11、D29、D31，`reports/12-verifier-gates.md`，`reports/11-data-conflicts.md`。

## 边界

代码写在 `tools/judge_lib/cases.py`、`verifier/harness/**/judge/`、`verifier/questions/`、工作流。`kernel/`、`patches/`、`verifier/mutations.json` 只读。任务 16 在改 `tools/judge_lib/gates/` 和 `verifier/cheats/`，不碰它们。

## 要做的

每个方法一个生成器、一份记录代码、一个题目文件。题目文件带 `files`（实现本题的文件）和 `sharedFiles`（别的题也用到的文件），路径相对仓库根。生成器先排固定的分支情形，覆盖 Forge 在这个方法里的每个分支，再补随机用例。按 D31 保 Fabric 的两个方法，只比保住的行为，写明排除了什么。

## 过关条件

1. 现有实现换 10 个种子全部通过。没通过的写是实现有问题、门误判还是生成器问题。
2. 每道题撤掉本题实现（用 `--patch`），10 个种子全部拒绝。拒绝不了说明输入太窄，补生成器。做不到的逐个写原因。
3. `verifier/mutations.json` 里属于本题方法的每一处撤回（任务 11 写的，按 D31 丢弃的行为除外），单独在真 Forge 上撤掉后，随机输入必须判出差别，10 个种子全部如此。报告给出总处数、判出处数。
4. 原有 5 题结果不变，6 个作弊样本仍被拒。

## 交付

`reports/17-random-inputs.md`，50 到 100 行，23 个方法逐个一行：题号、通过数、撤实现是否被拒。开头维护「接手须知」。最后更新 `docs/STATUS.md` 里自己那一行。每做完几题就提交推送。同时运行的游戏任务不超过 8 个。
