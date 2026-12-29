# 任务 12：判分入口和随机输入门

## 接手须知

- 状态：刚开工，还没有代码。
- 方案：判分入口 `tools/judge.py`（门放在 `tools/judge_lib/gates/`，新增一个文件就是新增一道门）；题目登记 `verifier/questions/*.json`；随机场景在 `verifier/harness/.../harness/judge/`；作弊样本 `verifier/cheats/`；工作流 `.github/workflows/judge.yml`、`12-judge-selftest.yml`。
- 选定的 5 个方法：`ServerPlayerGameMode#destroyBlock`、`AbstractFurnaceBlockEntity#serverTick`、`TagLoader#load`、`ItemStack#getAttributeModifiers`、`LootTable#addPool`。
- 防作弊要点：种子只在判分进程里，游戏进程只拿到具体输入；先跑提交一侧、后跑真 Forge，CI 里分两台机器，提交运行时答案还不存在。
- 下一步：写 `tools/judge.py` 和用例生成器。
