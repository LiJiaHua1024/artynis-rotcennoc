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
