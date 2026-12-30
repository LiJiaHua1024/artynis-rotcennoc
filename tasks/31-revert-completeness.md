# 任务 31：撤回清单按拆题清单核对

开放做题前必须做完。现在 `forge-revert` 只检查题目 `mutations` 里自己列出的改动，没核对列全了没有（D33）。

先读 `AGENTS.md`，`docs/DECISIONS.md` 的 D7、D11、D29、D33，`reports/28-question-split.md`，`reports/23-29-review.md`。

## 要做的

1. 拆题脚本按改过的 D7 合并（只有读写同一个新增字段才合并），重新生成 `verifier/split/`，报告给出题数和最大的几道题。
2. 判分加一道核对：题目涉及的方法，拆题清单里的每一处改动都要在题目的撤回清单里，或者在题目里列为观察不到并写原因。缺一条判无效。观察不到的条目要审阅者批过（写法照 `uncovered`）。
3. 现有题目按第 2 项补齐撤回条目和场景。
4. 任务 23 的 `P106_s38_living_extinguish_fluid` 不批为观察不到：写一个 `canFluidExtinguish=true` 的测试流体，让它可撤回可判错。

## 边界

代码写在 `tools/`、`verifier/`、`testmods/`。`kernel/`、`patches/` 只读；发现实现和真 Forge 不一致时先提交失败的测试，再单独提交修复。不放宽任何现有检查。

## 过关条件

1. 故意从某道题的撤回清单里删一条，判分报无效。
2. 现有题目全部通过新检查，10 个种子。
3. P106 撤回判错。
4. `judge.py` 自测和作弊样本结果不变。

## 交付

`reports/31-revert-completeness.md`，40 到 90 行。更新 `docs/STATUS.md` 自己那一行。同时运行的游戏任务不超过 4 个。
