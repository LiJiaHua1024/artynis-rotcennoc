# 任务 23：手写和其他 Fabric 模组冲突的方法（服务端和通用）

先读 `AGENTS.md`，`docs/DECISIONS.md` 的 D8、D11、D16、D31，`reports/15-adapter-followup.md`，`reports/11-data-conflicts.md` 末尾五条经验，`tasks/13-client-and-reach.md` 的「做法」。

## 范围

`reports/15-adapter-followup.md` 第 4 节编号 26–77 里标「需要手写」和「还看不出来」的项，加上建议移出名单的 17、20、67、75。因 D16 或 Fabric Loader 钩子本来就该保持原版的，写明理由即可。要移出冲突名单的方法，先有真 Forge 对拍证明自动适配后行为一致。

## 要做的

每组分两次提交：先交测试（真 Forge 通过、Forge 每处改动撤掉后失败；装上对应冲突模组一侧和纯 Fabric 一致），再交实现，这次不改测试和期望值。认为测试错了，单独提交并写证据。手写补丁不用 `@Redirect`、`@Overwrite`。

## 边界

代码写在 `patches/`、`testmods/`、`tools/`。`kernel/` 只读，`verifier/` 只加场景和撤回条目。桥接代码放新类。任务 22 在改另一批方法，`patches/conflicts.json` 只改自己的条目。`tools/verify_task13_handwritten.py` 把靠新增方法实现的条目标成 false（`reports/13-19-review.md` 末段），本任务顺手修。

## 过关条件

1. 范围内逐个列：测试提交、实现提交、撤回几处判错几处、冲突模组注入是否还生效、丢了什么。没做成的写原因。
2. `full.yml`、任务 07 条件 1–5、任务 11、13、15 `repros` 和 `main` 比没有新增失败。

## 交付

`reports/23-common-mod-conflicts.md`，50 到 120 行。更新 `docs/STATUS.md` 自己那一行。每组提交后推送。同时运行的游戏任务不超过 8 个。
