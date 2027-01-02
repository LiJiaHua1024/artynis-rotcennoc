# 任务 36：写题目测试

阶段 3 有 1,404 道题，每道是 Forge 对原版的一处改动，需要一个测试：在真 Forge 上记录游戏行为，撤掉那处改动后记录要变。判分由机器做。你的任务是按题单写题。

先读 `AGENTS.md`（用远程模式那条），再读 `verifier/AUTHORING.md` 和三道样题。题目内容在 `verifier/split/questions.json`。

## 题单

你的题单是 `tasks/36-lists/writer-<你的编号>.txt`，按顺序做，每批 10 道；`tasks/36-lists/skip.txt` 里的题号跳过（判分器现在判不了，任务 37 在修）。做几批由派活的提示词定，没说就只做第一批。

## 每批的做法

1. 从 `origin/stage3/trial` 开新分支 `q/<编号>-<批次>`，例如 `q/2-01`。
2. 每道题只新增 `AUTHORING.md` 说的两个文件。分支上改动任何其它文件，整批会被判 `REJECT_CHEAT`。
3. 提交并推送，工作流 `36-question-trial.yml` 自动判本分支新增的全部题。用 `gh run watch` 和 `gh run view --log` 看结果，或下载产物 `task36-judge`。
4. 按报告修到 `PASS`，再推送。
5. 一批处理完，还有批次就直接开下一批。

注册表冻结后要自建测试方块或物品时，先解冻再注册再冻结，写法见 `Q1087Scenario.java` 的 `getOrRegisterCustomEgg`。

## 场景能用什么

场景类只引用这些包里的类型：`java.lang`、`java.util`、`net.minecraft`、`net.minecraftforge`、`com.mojang`、`com.google.gson`、`com.google.common.collect`、`io.netty.buffer`、`it.unimi.dsi.fastutil`（`fastutil.io` 除外）、`org.joml`、本项目的 `testmod` 和 `verifier.harness`。场景只通过调用游戏和记录结果来区分撤回，不读文件、资源、类字节、调用栈、环境或反射。判分器之后会按这条重扫全部题，违反的作废。

## 判定与放弃

- `PASS`：完成。
- `SUSPECTED_KERNEL_BUG`：题保留原样，题号写进提交说明，不改场景去迁就。
- 其它结论：同一道题最多推送 3 轮。仍不过就从本批删掉它的两个文件，在提交说明里写题号、原因和运行号。
- 编译错误会让整批判不了，先修编译。

## 结束

指定的批次做完，或者你的额度用完。最后在回复里报：写了多少道 `PASS`、放弃的题号和原因、`SUSPECTED_KERNEL_BUG` 的题号、用掉的运行号。
