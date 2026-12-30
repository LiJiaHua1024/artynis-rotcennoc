# 任务 24：渲染要动内核的两项，和 Windows 验证

微内核冻结前，渲染只剩内核里的 B1、B3。另外任务 19 只在 Linux 上验过，玩家多数在 Windows。

先读 `AGENTS.md`，`docs/DECISIONS.md` 的 D3、D15、D30，`reports/14-render-probe.md`（第 5、6 节），`reports/18-adapter-interface.md`，`reports/19-player-side-classes.md`。

## 要做的

1. B1：薄委托构造器上的 `@Inject(RETURN/TAIL)` 改挂，装 Sodium 进世界不再 `BakedQuad` 空指针。
2. B3：模型桥接接口 `ArtynisFrapiBridge`，做法和检查见任务 14 工作清单。
3. 在 GitHub 的 Windows runner 上跑任务 19 的首次生成、哈希对照和容错用例。客户端进世界跑不了就写明。

## 边界

代码写在 `kernel/`、`testmods/`、`tools/`、工作流。`patches/`、`verifier/` 只读。不出现第三方模组名。

## 过关条件

1. B1、B3 各有自写复现：修前失败、修后通过、撤掉又失败。无 FRAPI 时启动不崩。
2. Windows 上生成结果和 Linux 逐类一致，不一致的列出原因并修。
3. `full.yml`、任务 07 条件 1–5、任务 09、10 `repros`、15、18、19 和 `main` 比没有新增失败。

## 交付

`reports/24-render-kernel.md`，60 到 110 行，含 B3 接口说明。更新 `docs/STATUS.md` 自己那一行。同时运行的游戏任务不超过 8 个。

## 返工（2026-12-30）

B3 和任务 22 合起来后，场景 `c11_item_renderer` 和真 Forge 不一致：Forge 模型的物品渲染层应为 `solid`、`translucent`，实际是 `entity_cutout`、`entity_translucent_cull`（run `52656591884`）。判断是合成的 `isVanillaAdapter` 让 Indigo 接管了物品渲染，模型的 `getRenderTypes(ItemStack, boolean)` 不再被调用；这一判断要先用实验核对。

过关条件：先把 `main` 合进 `task/24`；`22-client-mod-conflicts.yml -f mode=all -f group=g4` 通过；B1、B3 复现和无 FRAPI 检查仍通过；原过关条件 3 重跑。B3 复现里补一项物品渲染层和真 Forge 对照。`patches/` 需要改才能解决时写明原因，单独提交。
