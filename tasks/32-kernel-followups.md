# 任务 32：修验收 25–31 时查出的内核缺陷

25–31 合并后开始。可以和任务 33 同时做。

先读 `AGENTS.md`、`reports/25-31-review.md`、`reports/25-freeze-sabotage.md` 第 1 节。

## 要做的

每一项都已经有能复现的检查。

1. `T25-BUG-1`：同一个 SRG 方法名（`m_*_`）在协变或泛型子类里对应不同的 Intermediary 名，按字符串反射时只取到第一个类的名字。共 188 个 ID、1,377 条类方法行，修法要覆盖全部。
2. `T25-BUG-2`：`SrgToIntermediaryMapper#interToMoj` 没有去掉 `$artynisForge`。
   前两项的复现测试是 `T25KernelBugReproTest`。修好后去掉它的环境变量开关，同时去掉 `tools/verify_task25_exhaustive.py` 的 `--allow-known-t25-bugs` 和 `25-freeze-sabotage.yml` 里对应的步骤。
3. Fabric 模组的 `@Accessor` 或 `@Invoker` 生成的方法和 Forge 新增方法同名同签名时，覆盖了 Forge 的实现。已知实例：Architectury 的 `LiquidBlockAccessor#getFluid` 盖掉 `LiquidBlock#getFluid`，装了 Architectury 时，用供应器构造的液体方块在启动时空指针。复现：`07-mod-loading.yml -f mode=c5` 的 NR3 组。
   规则：这种情况保留 Forge 的实现。另写脚本列出下载量前 100 的模组里所有和 Forge 新增成员重名的 mixin 成员，逐条说明处理结果；返回值可能和 Fabric 模组预期不同的单独列出，交审阅者。通用规则里不写模组名。
4. 任务 26 的 `INIT-1` 修复让 `forge` 容器收不到 `DataPackRegistryEvent.NewRegistry` 和 `RegisterEvent`，真 Forge 会发。要照常发出，且不重复注册。复现：`tools/verify_forge_parity.py --side both`，即 `25-freeze-sabotage.yml -f mode=exhaustive` 的注册表作业，现在服务端只记到 14 个事件，真 Forge 是 89 个。`Task26InitTimingTest` 和 `26-init-review.yml` 要继续通过。
5. 名字转换结果变了就升 `ForgeModRemapper.MOD_REMAP_SCHEMA_VERSION`，否则玩家电脑上的旧缓存继续生效。

## 边界

分支 `task/32`。可写 `kernel/`、`tools/verify_task25_*.py`、新增的清点脚本、`25-freeze-sabotage.yml` 和自己的工作流。`patches/`、`verifier/`、`testmods/`、`tools/verify_forge_parity.py` 和它的 Java 探针只读。

## 过关条件

1. 复现测试 2/2 通过；查全失败项为 0 且不带豁免参数。
2. 任务 07 条件 1–5 全部通过，NR3 组进世界（`R2_embeddium` 是已知项）。
3. 注册表对拍双端 `passed=True`。
4. `25-freeze-sabotage.yml -f mode=all` 和 `26-init-review.yml -f mode=repros` 通过。

## 交付

`reports/32-kernel-followups.md`，30 到 70 行：每项改了什么、失败运行号、通过运行号。
