# 任务 21：让合并门槛在 28 道题上给出正确结论

现有 28 道题的实现都和真 Forge、纯 Fabric 对拍一致，但 `judge.py run --question all` 判 REJECT（`reports/13-19-review.md` 末节）。门误拒正确实现，就不能用来自动合并。

先读 `AGENTS.md`，`docs/DECISIONS.md` 的 D11、D29、D31，`reports/16-verifier-gates-rest.md`，`reports/17-random-inputs.md`。

## 要做的

1. coverage 没过的题逐分支归类：场景窄（补场景或生成器）、实现里的多余分支（删）、门误判（修门）。真走不到的分支列出来和理由，审阅者批进 `uncovered`。
2. `t11-registry-codecs` 的固定场景和 ERROR 对比按题目文件声明的 D31 范围处理。
3. 3 道没有实现文件的 loot 题只做回归对拍，不接受提交。

## 边界

代码写在 `verifier/`、`tools/`、工作流，删多余分支可以改 `patches/`。不放宽比较规则和忽略清单，不自己批 `uncovered`。

## 过关条件

1. `--question all` 换 10 个种子，除等待审阅者批准的分支外全部通过。
2. 现有 16 个作弊样本仍全部被拒。你改过的每一处门，再加一个能钻旧漏洞或新放宽处的作弊样本并被拒。
3. 归类表：每题每类几个分支。

## 交付

`reports/21-gates.md`，60 到 110 行。更新 `docs/STATUS.md` 自己那一行。同时运行的游戏任务不超过 8 个。
