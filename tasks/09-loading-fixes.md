# 任务 09：修掉加载阶段查出的问题

任务 07 合并时带着几个缺陷，其中两个让常见的 Fabric 模组启动就崩。修完之后才能测量名单外模组的冲突率（D24）和做冻结前审查（D23）。

先读 `AGENTS.md`、`reports/07-08-review.md`、`reports/07-mod-loading.md`，以及 `docs/DECISIONS.md` 的 D8、D11、D15、D27、D28。

## 边界

代码写在 `kernel/`、`patches/`、`tools/`、`testmods/`。`verifier/` 只改第 6 项涉及的记录方式。任务 07 的 `tools/verify_task07*.py` 只改第 5 项写明的地方。

## 要修的问题，按这个顺序

1. **Forge 自带注册项太晚（D27）。** 先写一个 Fabric 测试模组：在 `onInitialize` 里用 `Mob.createMobAttributes()` 注册一种生物，进世界后生成一只。它现在应当崩溃。修好后，原有的注册表比对结果不变。`FluidMixin` 是同一问题的临时补丁，不再需要就删掉。
2. **`net.minecraftforge.*` 类撞车（D28）。** 实例是 Forge Config API Port。先列出它和原件重名的类、差在哪里，再实现 D28。用一个自写的 Fabric 测试模组通过这个库注册并读取配置，同时 Forge 测试模组的配置照常工作。
3. **`Window.<init>`。** 按 D8 手写这一个冲突方法，让带 Sodium 或 Embeddium 的游戏过得了建窗口这一步。之后暴露的渲染冲突记进报告，不在本任务修。
4. **07 的 4 类缺口。** Multi-Release JAR 重复条目；没有 refmap 的 mixin 沿父接口找不到 SRG 方法；目标描述符里的空格；Forge 合成 lambda 的编号。每类先在 `testmods/` 或单元测试里做出最小复现。修完露出的下一个错误如果是通用缺口，接着修。
5. **让检查说实话。**
   - 去掉条件 5 脚本里的 `known_structural_classes` 白名单。
   - `NR1`、`NR2` 里基线自己就崩的模组从清单中去掉，重跑，使这两组能测到东西。
   - 失败后重试时，不再把我们自己的 jar 报成 `FORGE_API_SHADOWED`。
   - 内核里新增的空 catch 至少记一条 debug 日志。
6. **验证器记录数据包类名。** `RecordingPacketListener` 改成记录两边一致的标识，仍要能区分数据包种类。

## 过关条件

1. 第 1、2、4 项的复现修之前失败，修之后通过，并进入常规检查。撤掉任一修复，对应检查失败。
2. `NR1` 到 `NR6` 和服务端组两边通过，新增错误为 0。做不到的逐组写原因。
3. 任务 07 第 6 条的 30 个模组重跑一次。列出仍失败的和根因，不要求通过率。
4. 带 Sodium、带 Embeddium 的两组过了建窗口这一步。
5. 任务 07 的条件 1 到 4 通过；条件 3 在不做类名改写的情况下 10/10。`full.yml` 的确定性、撤回、改坏三套和任务 08 的改坏套件结果不变。

## 交付

`reports/09-loading-fixes.md`，60–120 行。最后更新 `docs/STATUS.md` 里自己那一行。

只能靠判断某个模组的名字或类名才能继续时，停下来写报告。某一项需要改变 D8、D15、D27 或 D28 时，写出选项和推荐，先做其余项。
