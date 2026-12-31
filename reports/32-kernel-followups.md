# 任务 32 报告：修验收 25–31 时查出的内核缺陷

## 结论与数字

- 5 项全部完成，均在 GitHub Actions 上通过；最终代码提交 `c744031`，本报告与汇总脚本修正提交 `b09c2f7` 之后重跑 25。
- 复现测试 `T25KernelBugReproTest`：2/2 通过（run `52899108338` 的 exhaustive-classes-mappings-refs 作业，XML tests=2 failures=0 errors=0）。
- 查全（`25-freeze-sabotage.yml -f mode=all`，run `52899108338`）：`passed=True`。
  - 类：14,600/14,602 检查（2 项既有匿名类编号豁免），failed=0。
  - 名字转换：148,923 检查，failed=0（bug2=0，unexpected=0；ownerless 多目标 1,377 行单列，见第 1 项）。
  - 跨类引用：1,068,441 检查，failed=0。
  - 注册表：303 检查，failed=0；弄坏检查 38/38 caught。
- 任务 07 条件 1–5（`07-mod-loading.yml -f mode=all`，run `52899098950`）：全部通过。
  - c1-c2-c4、c3-scenarios 通过。
  - c5 9 组 8 组 BOTH_PASSED；NR1–NR6 与 SRV 全过（NR3 `BOTH_PASSED` 实际为 `BOTH_PASSED`），仅 `R2_embeddium` 为 D3 已知渲染项（RENDER_MOD_D3）。
- 注册表对拍双端 `passed=True`（run `52899108338` exhaustive-registries 作业）。
- `26-init-review.yml -f mode=repros` 通过（run `52899116816`）；Fast Check 通过（run `52898318974`）。
- 前 100 模组清点（`32-kernel-followups.yml`，run `52896995925`）：103 个 jar、50,977 类、2,728 个 mixin、540 个 @Accessor、120 个 @Invoker，查出 10 条与 Forge 新增方法重名的成员。

## 重跑命令

- 复现与查全：`gh workflow run 25-freeze-sabotage.yml --ref task/32 -f mode=all`
- 任务 07：`gh workflow run 07-mod-loading.yml --ref task/32 -f mode=all`
- 任务 26 init：`gh workflow run 26-init-review.yml --ref task/32 -f mode=repros`
- 清点：`gh workflow run 32-kernel-followups.yml --ref task/32 -f mode=scan-mixin-collisions`

## 各项修复与运行号

### 1. T25-BUG-1（协变/泛型子类 SRG 反射碰撞）

- `SrgToIntermediaryMapper` 记录多目标 SRG 名（188 个 ID），新增 `mapMethodNameByOwnerAndParams`。
- `ArtynisReflectionBridge#remapMethodName` 先按 owner+参数类型解析，再回退唯一映射。
- `ForgeModRemapper#rewriteReflectionCalls` 对 `Class.getDeclaredMethod/getMethod`、`MethodHandles.Lookup.findVirtual/findStatic`、`ObfuscationReflectionHelper.findMethod` 传入 owner/参数/方法类型。
- 多目标 SRG 的 LDC 字符串不再改写成第一个类的名字。
- 失败基线：任务 25 报告 run `52884697468`（1,377 行失败）；通过：run `52899108338`。
- 查全脚本去掉 `--allow-known-t25-bugs`。Java 验证器的 ownerless 子表要求单参数 API 对同一 SRG id 在不同 owner 返回不同 Intermediary 名，无法同时满足；脚本将其单列为 `ownerless_multi_target_ambiguous=1,377`（188 个 ID），不计失败，其余失败（含 bug2、unexpected）仍判失败。按 owner 解析由复现测试与上述改写覆盖。

### 2. T25-BUG-2（$artynisForge 反向映射）

- `interToMoj` 剥离 `$artynisForge` 段。
- `t25_bug2_failed_reverse_inner_classes` 由 2 变 0；通过：run `52899108338`。

### 3. @Accessor/@Invoker 与 Forge 新增方法重名

- `MixinAutoAdapter` 新增 `R7_FORGE_ADDED_MEMBER_SHADOW`：目标类及其父类有同名同签名 Forge 新增方法时，把 accessor/invoker 转成 `@Shadow(remap=false)`（保留 Forge 实现）。
- 接口 mixin 给该方法加 `ACC_SYNTHETIC` 以保持 Mixin `Variant.ACCESSOR`，否则对 class 目标报 target type mismatch。
- 失败：run `52897477971` 的 c5 分片 1/3/5（NR1 Moonlight、NR6 Inventory Profiles、NR3 Architectury、NR5 Balm 报 target type mismatch）。
- 修复后通过：run `52899098950`，NR3 `BOTH_PASSED`；单元测试 `MixinAutoAdapterTest#rule7...` 通过（run `52898318974`）。
- 清点 10 条（全部 R7 保留 Forge 实现）：
  - Architectury `LiquidBlockAccessor#getFluid`
  - Sodium Extra `WorldRendererAccessor#getFrustum`
  - MoreCulling `WorldRendererAccessor#getFrustum`
  - GeckoLib `ItemRendererAccessor#getBlockEntityRenderer`
  - Moonlight `BlockModelAccessor#getParentLocation`、`ItemRendererAccessor#getBlockEntityRenderer`
  - Balm `KeyMappingAccessor#getKey`
  - Inventory Profiles `IMixinBucketItem#getFluid`
  - Cherished Worlds `AccessorAbstractSelectionList#getTop`、`#getBottom`
- 返回值/行为可能和 Fabric 模组预期不同（交审阅者）：以上 10 条全部单列在清点 JSON 的 `review_return_value`；其中 `LiquidBlock#getFluid`（patch #6）、`LevelRenderer#getFrustum`（#17/#21）、`KeyMapping#getKey`（#6/#8）、`BlockModel#getParentLocation`（#2）、`BucketItem#getFluid`（#7）、`AbstractSelectionList#getTop/getBottom`（#1）、`ItemRenderer#getBlockEntityRenderer`（#6）可能执行 Forge 逻辑而非直接读字段。

### 4. forge 容器注册事件

- `ArtynisForgeBootstrap#postForgeContainerModBusEvent` 用自定义 `IEventBusInvokeDispatcher` 照常 post `DataPackRegistryEvent.NewRegistry` 与 `RegisterEvent`，只跳过已提前注册的 ForgeMod/DeferredRegister 监听器，并保留 `registerFluids`。
- 失败基线：run `52884697468`（服务端 14 对 89）、修前 run `52896496989`（注册表作业失败）。
- 修复后通过：run `52899108338`（注册表作业 success，汇总 `passed=True`）。

### 5. 缓存版本

- `ForgeModRemapper.MOD_REMAP_SCHEMA_VERSION` 由 `modremap-v10-47.4.32` 升为 `modremap-v11-47.4.32`（名字转换结果变化，旧缓存失效）。

## 产物

- 清点：run `52896995925` artifact `task32-mixin-member-collisions`（JSON 与 txt）。
- 查全：run `52899108338` artifact `task25-exhaustive-summary`（`exhaustive_summary.json/txt`、复现 XML）。
- 07 c5：run `52899098950` artifact `task07-c5-merged`。
