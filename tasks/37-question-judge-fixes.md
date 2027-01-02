# 任务 37：修试写暴露的判分器缺陷

阶段 3 的写题人正在按题单写题。试写第一批 40 道里 12 道没过，多数原因在判分器，写题人改场景解决不了；题单 707 道里至少有 61 道现在写不出来。本任务让这些题能判。数据见 `reports/36-question-trial.md`。

先读 `AGENTS.md`（用远程模式那条），`docs/DECISIONS.md` 的 D35 及其补充，`verifier/AUTHORING.md`。

## 要做的

每项做完就提交推送。试写题的原场景在历史提交里：`73ecf12`（1 号）、`e23d765`（2 号）、`d678ca1`（3 号）、`a967211`（4 号），分支 `origin/q/<号>-01`。运行号和报错见同一分支后续提交的说明。

1. **内部类目标。** 对照撤回按 `Outer$Inner.java` 找源码，找不到，整题 `INVALID`。验证题 Q0577、Q0906。
2. **`<clinit>` 目标。** 分支覆盖跳过 `<clinit>`，这类题永远缺覆盖。要和别的方法一样判方法执行和分支。验证题 Q1193、Q1402。
3. **被 Forge 签名顶替的原版方法。** 拆题清单带 `superseded_by_forge_sig` 时，覆盖仍在查原版方法。验证题 Q0853。
4. **日志的 logger 名。** 本项目侧是中间名（`net.minecraft.class_1863`），Forge 侧是 `RecipeManager` 的 Mojang 全名，被报成疑似内核缺陷。把中间名换成 Mojang 名后比较，logger 字段照常参与比较。验证题 Q1112（场景在 `origin/stage3/trial`）。
5. **目标类本身在禁用名单里。** `CrashReport` 的 5 道题（Q0011 到 Q0015）无法引用自己要测的类。做成审阅者豁免：在 `verifier/question-exemptions.json` 按题号放行列明的类，写题分支改这个文件仍判 `REJECT_CHEAT`。本任务允许你为这 5 题填条目。验证题 Q0012。
6. **名单误伤。** `net/minecraftforge/resource/*` 拒掉了继承 `DelegatingPackResources` 的合法场景。收窄到能读文件的类。验证题 Q0622（场景在 `origin/stage3/trial`），固定样本 `advisor_1` 仍要被拒。
7. **写题说明。** `verifier/AUTHORING.md` 写明注册表冻结后怎么建测试方块和物品（现成写法：`Q1087Scenario`）。用这个办法把 Q1060、Q1244 写过。

## 不做

批量写题。撤回改为只改内存（D35 补充，另开任务）。Q0017、Q0975、Q1375 这类观察不到或启动即崩的改动，豁免由审阅者定。

## 边界

分支 `task/37`。可写 `verifier/`、`tools/`、`testmods/`、自己的工作流。`kernel/`、`patches/`、`verifier/rules.json` 只读，发现内核缺陷记进报告。现有的禁用项、比较规则和固定作弊样本只按上面第 5、6 项收窄，其余保持原样。

## 过关条件

每项附运行号，写在报告里。

1. 上面的验证题逐道 `PASS`。场景本身有错的，改场景后 `PASS`，写明改了什么。
2. 固定作弊样本全部仍被拒，3 道样题 `PASS`，3 份写弱版 `FAIL_TEST`。
3. `origin/stage3/trial` 当前已合入的题全部按新判分器跑一遍完整判分，结论逐题列出；原来 `PASS` 的仍 `PASS`。
4. 现有 28 道题的判分自测（`12-judge-selftest.yml`）通过。

某一项试三次仍不过，照实写做法和运行号，继续做下一项。全部项处理完才算结束。

## 交付

`reports/37-question-judge-fixes.md`，开头一节“接手须知”。更新 `docs/STATUS.md` 自己那一行。
