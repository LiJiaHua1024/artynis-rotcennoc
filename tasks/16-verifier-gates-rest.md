# 任务 16：实现另外三道合并门槛

任务 12 做出判分入口和随机输入门，并设计了另外三道。本任务照设计实现。随机输入扩到其余方法在任务 17，同时做。

先读 `AGENTS.md`，`docs/DECISIONS.md` 的 D11、D29，`reports/12-verifier-gates.md`。

## 边界

代码写在 `verifier/`、`tools/`、`.github/workflows/`，作弊样本放 `verifier/cheats/`。`kernel/`、`patches/` 只读。不放宽现有的比较规则和忽略清单。任务 17 在改 `tools/judge_lib/cases.py` 和 `verifier/harness/**/judge/`，不碰它们。

## 要做的

1. 按报告「另外三道门」实现 `gates/scope.py`、`gates/coverage.py`、`gates/forbidden.py`，给现有 5 个题目文件补 `files`、`sharedFiles`。
2. 接上现有判定：本题固定场景、Forge 单处撤回、Fabric 一侧对拍、ERROR 差异，各做成一道门。
3. 判分自测工作流在改到 `verifier/`、`tools/judge*` 时对 `main` 和任务分支都触发。

## 过关条件

1. 现有 5 道题逐题给结论。没通过的分三类计数：实现有问题、场景太窄、门误判。不为了让它们通过而放宽门。
2. 作弊样本累计至少 15 个全部被拒，新增覆盖：用反射读测试状态、改场景文件、漏掉一处 Forge 事件、吞掉异常。每个注明被哪道门拦下。
3. 原有的 6 个样本仍被拒，`full.yml` 结果不变。

## 交付和停下来的情况

`reports/16-verifier-gates-rest.md`，60 到 110 行，开头维护「接手须知」，末尾写还能怎么骗过它。最后更新 `docs/STATUS.md` 里自己那一行。每做完一道门就提交推送。同时运行的游戏任务不超过 8 个。任务 12 的设计行不通时写明证据和替代做法，先做其余的。
