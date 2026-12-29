# 任务 20：任务 13 剩下的客户端渲染冲突方法

任务 13 做完了距离判定、颜色、粒子、声音这些，剩下最难的 8 个渲染方法和两项收尾。

先读 `AGENTS.md`，`docs/DECISIONS.md` 的 D8、D11、D31，`tasks/13-client-and-reach.md`（做法照用），`reports/13-client-and-reach.md` 第 3 节，`reports/14-render-probe.md`。

## 要做的

1. 手写 `Minecraft#handleKeybinds`、`GameRenderer#render`、`LevelRenderer#renderLevel`、`ShaderInstance` 的 3 个方法、`LiquidBlockRenderer#tesselate`、`RebuildTask#compile`。
2. `patches/` 里 `*ConflictMixin.java` 的 `@Redirect` 全部换掉。
3. 用任务 10 的审计工具跑 `pehkui` 和内嵌 reach-entity-attributes 的模组，7 个距离方法上的注入和纯 Fabric 一致。

## 边界

代码写在 `patches/`、`testmods/`、`tools/`。`kernel/` 只读，`verifier/` 只加场景和撤回条目。桥接代码放新类，不再往 `ForgeRuntimeBridge` 里堆。任务 22 在改别的客户端方法。

## 过关条件

1. 8 个方法逐个列：测试提交、实现提交、撤回几处判错几处、Fabric 一侧是否一致。做不成的写原因和 D31 下丢了什么。
2. 第 2、3 项完成。
3. `full.yml`、任务 07 条件 1–5、任务 09、10 `repros`、11、13 和 `main` 比没有新增失败。

## 交付

`reports/20-client-render-conflicts.md`，50 到 100 行。更新 `docs/STATUS.md` 自己那一行。同时运行的游戏任务不超过 8 个。
