# 任务 24 报告：渲染内核两项（B1、B3）与 Windows 玩家缓存验证

## 1. 结论、核对数字与重跑入口

1. **过关条件 1（B1、B3 复现、撤回与无 FRAPI 启动）**：通过（修前复现 run `52525672614`，提交 `a42175c`；修后与撤回 run `52548569851`，提交 `a972878`）。
   - **B1（薄委托构造器 `@Inject(RETURN/TAIL)` 改挂）**：自写复现修前 `r3_adapted_handlers=0`、`baked_quads_initialized=0/6` 并抛 `NullPointerException`；修后 `r3_adapted_handlers=2`（无参 `RETURN` 直改目标、带 5 参 `TAIL` 生成 6->5 参数转发桥）、`baked_quads_initialized=6/6` 且每实例仅触发 1 次；用 `KernelMethodReverter` 撤回 `Rule3DelegateAndOverload#isBypassedThinConstructorInject` 后退回 `0/6` 并复现 NPE。外部渲染模组世界加载（Modrinth `AANobbMI` + `Orvt0mRa`）：修前 `exit=255`、`world_entered=false`、`baked_quad_npe=true`；修后 `exit=0` 进世界跑满 60 服务端刻 / 71 客户端刻，`baked_quad_npe=false`；撤回后再次 `exit=255` 崩溃。
   - **B3（`ArtynisFrapiBridge` 与具体 FRAPI 方法合成）**：修前 `is_vanilla_adapter=true`、3 个具体方法全 `false`、`tesselated_vertices=0`；修后在默认 FRAPI 与外部渲染器下均为 `is_vanilla_adapter=false`、3 个具体方法全 `true`、`tesselated_vertices=8`、`initial_block_quad_count=2`、`saw_cutout_ao_on_427=true`、`saw_translucent_ao_off_428=true`、`item_pass_tints=[101, 202]`、后台工作线程无锁读到主线程刷新的 `777`、`shadow_hook_ok=true`、`layer_override_hook_ok=true`；分别撤回重映射合成或桥接入口后均退回 `is_vanilla_adapter=true`、`tesselated_vertices=0`。剥离 `fabric-renderer-api-v1` 与 `fabric-renderer-indigo` 后，服务端（`22,354 ms`）与客户端（`49,803 ms`）均 `exit=0` 进世界，`no_linkage_error=true`、`bridge_reports_frapi_available=false`。
2. **过关条件 2（Windows runner 首次生成、逐类哈希对照与容错）**：通过（run `52548569851`）。`windows-latest` 上 `:kernel:test` 原生单测通过；首次服务端启动生成 186 个清单文件（`283,430,461` 字节，生成耗时 `31,350 ms`）并进世界跑满 40 刻。Windows 与开发缓存、Windows 与 Linux（`ubuntu-latest`）玩家缓存逐类 SHA-256 对照：**166 个受管 jar（整文件 166/166 一致，80,832/80,832 类一致）+ 9 个重映射 jar（1,423/1,423 类一致）+ 4 个数据文件一致，合计 82,255 个类 0 不一致、0 缺失、0 多出**。7 项容错恢复 7/7 通过。无头 Windows 客户端完成首次生成（`30,717 ms`）、904 类预补丁与 Indigo 注册，停在 `LWJGL 3.3.1 SNAPSHOT` 原生窗口创建直至 600 s 超时；Windows 有显卡/桌面环境客户端进世界本任务「没测」。
3. **过关条件 3（全量回归与边界）**：通过。`patches/`、`verifier/` 零改动；`kernel/`、`testmods/`、`tools/` 与工作流不含任何第三方模组名；发布物扫描 `kernel` jar（201 项）、`patches` jar（67 项）禁止项均为 0。`full.yml` 全套、任务 07 条件 1–5、任务 09、10 `repros`、15、18、19 与 `main`（`accept/13-19`）比无新增失败（峰值同时运行游戏任务 `<= 8`）。
4. **重跑入口**：
   - B1/B3 与无 FRAPI 检查：`gh workflow run 24-render-kernel.yml --ref task/24 -f mode=all`（单项 `-f mode=prefix-repro|repros|windows`）；脚本 `xvfb-run -a uv run --project tools python tools/verify_task24_repros.py --items b1,render_mod,b3,nofrapi --verify-reverts --out .cache/analysis/task24/task24_repros.json`。
   - Windows 与 Linux 逐类对照：`uv run --project tools python tools/verify_task24_windows_parity.py compare --linux-snapshot task24-win-out/linux-class-hashes.json --windows-cache <winGameDir>/.artynis-cache --out task24-win-out/win-vs-linux-parity.json`。

## 2. B1 薄委托构造器改挂与 Windows 文件锁处理

- **根因与判定（`Rule3DelegateAndOverload` + `MixinAutoAdapter`）**：Forge 将部分原版主构造器（如 5 参 `BakedQuad#<init>`）改为零字段写入的 `this(..., true)` 薄委托壳，实际的字段初始化迁入新增重载。原 `MixinAutoAdapter` 因薄壳上 `@Inject(RETURN/TAIL)` 仍可静态命中 `RETURN` 指令而提前放行，导致从 Forge 侧直接调用新重载创建的实例跳过 Fabric 注入。新增 `isBypassedThinConstructorInject`：当 `@Inject(RETURN/TAIL)` 指向 `<init>`，Forge 版 `<init>` 自身无 `PUTFIELD`/`PUTSTATIC`（且排除原版原本就是无写字段自委托的构造器），并经 `findThinDelegate`（支持最多 3 跳无分支 `this(...)` 委托链与参数下标复合映射）指向含字段写入或指令数 `>= fReal + 2` 的同类重载 `<init>` 时，强制交由 R3A 改挂到目标 `<init>`，对捕获原构造器参数的 handler 自动生成参数转发桥方法。
- **Windows 文件释放重试（`PlayerCacheProvisioner#deleteWithRetry`）**：针对 Windows NTFS 短暂文件句柄占用，在清理残余缓存时对 `FileSystemException` 做最多 8 次（`150 ms * attempt`）退避重试，不吞最终异常。

## 3. B3 模型桥接接口说明（供 `patches/` B5/B7 与 `compat/` B9 使用）

- **公开入口 `io.github.lijiahua1024.rotcennoc.kernel.bridge.ArtynisFrapiBridge`**：所有公开方法签名仅使用 `Object`、`ClassLoader`、`boolean`、`Supplier<?>`，不含任何客户端 Minecraft 类或 FRAPI 类型描述符；专用服务端或无 FRAPI 客户端加载/反射该类均不会触发 `NoClassDefFoundError`。当 `isFrapiAvailable()` 为真时才惰性触发包内 `FrapiEmitterImpl` 与 `FrapiClientModelHelper`。
  - `boolean isFrapiAvailable()` / `boolean isFrapiAvailable(ClassLoader cl, boolean isDedicatedServer)`：非专用服务端且类加载器同时可见 `RenderContext.class` 与客户端 `BakedModel`（`class_1087` 或 Mojang 名）时返回 `true`。
  - `boolean isBridgeActive(Object model)` / `boolean isVanillaAdapter(Object model)`：桥接激活时 `isVanillaAdapter` 返回 `false`（走 FRAPI 发射路径），无 FRAPI 时返回 `true`。
  - `void emitBlockQuads(Object model, Object blockView, Object state, Object pos, Supplier<?> randomSupplier, Object renderContext)`：读取缓存 `ModelData` -> 调 4 参 `getModelData` -> 优先查 `ArtynisRenderHooks.queryBlockLayerOverride(state)`，否则调 3 参 `getRenderTypes(state, rand, data)` -> 逐层调 2 参 `useAmbientOcclusion(state, rt)` 与 `BlendMode.fromRenderLayer(rt)` -> 逐朝向（跳过 `context.isFaceCulled(dir)`）加 `null` 朝向调 5 参 `getQuads(state, side, rand, data, rt)`，结合单面 `BakedQuad#hasAmbientOcclusion()` 与 `isShade()` 构造 `RenderMaterial` 并通过 `QuadEmitter#fromVanilla` 发射。
  - `void emitItemQuads(Object model, Object stack, Supplier<?> randomSupplier, Object renderContext)`：调 `getRenderPasses(stack, fabulous)`；子 pass 若为非原版 `FabricBakedModel`（且 `pass != model`）则递归委托 `emitItemQuads`，否则按 `getRenderTypes(stack, fabulous)` 逐层调 5 参 `getQuads` 发射多通道/多着色层四边形。
  - `void refreshModelDataOnMainThread(Object clientLevel)`：供 `patches/`（B5 `ClientLevelMixin`）在客户端主线程每帧渲染前调用；快照并刷新 `ModelDataManager.needModelDataRefresh` 中所有脏区块，并对脏方块坐标调用 `LevelRenderer#setBlocksDirty`，使后台网格构建工作线程无需加锁即可读到最新数据。
  - `Object getCachedModelData(Object clientLevel, Object pos)`（及单参 `getCachedModelData(Object pos)`）：工作线程直接无锁读取 `ModelDataManager.modelDataCache`（缺失回退 `ModelData.EMPTY`），仅在主线程未命中时回退 `getAt(BlockPos)`。
  - `Object getSingleForgeRenderLayerOrNull(Object blockState)`：供 `patches/`（B5 `ItemBlockRenderTypesMixin`）查询 `ItemBlockRenderTypes.getRenderLayers(state)`；仅当恰好登记 1 个 `RenderType` 时返回该层，多层时返回 `null`。
- **渲染状态钩子 `io.github.lijiahua1024.rotcennoc.kernel.bridge.ArtynisRenderHooks`（基于 D30 `CompatHooks`）**：
  - `HOOK_IS_SHADOW_PASS = "artynis:render/is_shadow_pass"`：`compat/`（B9）通过 `ctx.registerHook(HOOK_IS_SHADOW_PASS, BooleanSupplier.class, ...)` 注册阴影通道谓词；`patches/`（B7 `LevelRenderer` 阶段事件）调 `ArtynisRenderHooks.isShadowPass()` 为真时抑制重复地形阶段事件。
  - `HOOK_BLOCK_LAYER_OVERRIDE = "artynis:render/block_layer_override"`：`compat/`（B9）注册 `Function<Object, Object>`（输入 `BlockState`，返回覆盖 `RenderType`、`Iterable<RenderType>` 或 `null`）；`ArtynisFrapiBridge.emitBlockQuads` 自动调 `queryBlockLayerOverride(state)` 应用光影包层覆盖。
- **重映射期具体方法合成 `ForgeModelFrapiSynthesizer`（集成于 `ForgeModRemapper`，`REMAPPING_PIPELINE_VERSION = 3`）**：外部渲染适配层会在 `BakedModel` 接口上注入 `default emitBlockQuads` 遮蔽 `FabricBakedModel` 默认方法。重映射器在 `ArtynisFrapiBridge.isFrapiAvailable(hierarchyLoader, false)` 为真时，对位于 `BakedModel` 继承链且声明了 6 个 `IForgeBakedModel` 扩展方法（5 参 `getQuads`、方块/物品 `getRenderTypes`、4 参 `getModelData`、2 参 `useAmbientOcclusion`、`getRenderPasses`）之一或 `BakedModelWrapper` 的具体类及抽象基类（跳过已有同名同签名方法的类），直接合成 `public isVanillaAdapter`、`emitBlockQuads`、`emitItemQuads` 具体方法转发至 `ArtynisFrapiBridge`，凭 JVM 类方法优先于接口 `default` 方法的规则统一覆盖默认 FRAPI 与外部渲染管线；无 FRAPI 时不合成任何引用 `RenderContext` 的签名。

```java
// 1) patches/ B5: SimpleBakedModelMixin / ClientLevelMixin / ItemBlockRenderTypesMixin
@Override public boolean isVanillaAdapter() { return ArtynisFrapiBridge.isVanillaAdapter(this); }
@Override public void emitBlockQuads(BlockAndTintGetter v, BlockState s, BlockPos p, Supplier<RandomSource> r, RenderContext c) {
    ArtynisFrapiBridge.emitBlockQuads(this, v, s, p, r, c);
}
// 帧首主线程刷新脏区块 ModelData：ArtynisFrapiBridge.refreshModelDataOnMainThread(clientLevel);
// 单层查询：RenderType rt = (RenderType) ArtynisFrapiBridge.getSingleForgeRenderLayerOrNull(state);
// 2) patches/ B7 & compat/ B9: 阴影通道抑制与方块渲染层覆盖
if (!ArtynisRenderHooks.isShadowPass()) { /* 派发 Forge RenderLevelStageEvent */ }
ctx.registerHook(ArtynisRenderHooks.HOOK_IS_SHADOW_PASS, BooleanSupplier.class, ExternalShaderApi::isShadowPass);
ctx.registerHook(ArtynisRenderHooks.HOOK_BLOCK_LAYER_OVERRIDE, Function.class, state -> resolveOverrideLayer(state));
```

## 4. Windows runner（`windows-latest`）首次生成、跨平台对照与容错结果

| 检查项（run `52548569851`） | Linux 服务端基准 | Windows 服务端 | Windows 客户端探测 | 结果 |
|---|---|---|---|---|
| 首次生成耗时 / 清单规模 | `33,318 ms` / 186 文件 (`283,430,461` B) | `31,350 ms` / 186 文件 (`283,430,461` B) | `30,717 ms` / 186 文件 (`283,430,461` B) | 通过 |
| Forge installer（client / server） | `16,689` / `15,482 ms`（`exit=0/0`） | `15,506` / `14,933 ms`（`exit=0/0`） | `15,592` / `14,195 ms`（`exit=0/0`） | 通过 |
| 进世界 / 无头阻塞点 | `exit=0`，跑满 40 刻 | `exit=0`，跑满 40 刻（总 `52,937 ms`） | 完成 904 类预补丁与 Indigo 注册，阻塞于无头 `LWJGL 3.3.1` 窗口创建（600 s 超时） | 符合预期 |
| 与开发 `.cache` 逐类对照 | 166 jar / 80,832 类 0 差异 | 166 jar（整文件 166 一致）/ 80,832 类 0 差异 | 同左缓存结构 | 0 差异 |
| Windows vs Linux 逐类对照 | 基准快照 `linux-class-hashes.json` | 受管 166 jar / 80,832 类 + 重映射 9 jar / 1,423 类 + 4 数据文件 = **82,255 类 0 差异** | — | 0 差异 |
| 7 项容错恢复（`win-resilience.json`） | 任务 19 已验 | 二次启动 `352 ms` 零重生成；截断/篡改/重映射截断、`taskkill /F /T` 中断恢复、断网列齐 4 文件与官方 URL | — | 7/7 通过 |

注：9 个重映射 jar 由各自平台运行期即时写出 ZIP 条目时间戳，故整文件哈希不同，但内部全部 1,423 个 `.class` 字节哈希一致（0 不一致）。

## 5. 过关条件 1–3 验证与回归对照总表

| 检查工作流 / 项目 | `main` 基线 run | `task/24` run | 原始产物核对数字 | 结论 |
|---|---|---|---|---|
| `Fast Check` | `52501261708` | `52548569839` | `:kernel:test`（含 B1/B3/Windows 新增单测）、`:verifier:test`、字节码与 FAPI 审计全过 | 通过 |
| 任务 24 修前复现 | — | `52525672614` | `b1`、`render_mod`、`b3` 3 项修前全部按预期失败 | 通过 |
| 任务 24 全套（`mode=all`） | — | `52548569851` | B1/B3 正向+3 项撤回、无 FRAPI 双端、发布扫描、Windows 82,255 类 0 差异、7 项容错全过 | 通过 |
| `full.yml` `task02` / `determinism` | `52498397221` | `52645787919` / `52647178312` | 随机 100/100；字节码 1620/1620、905+8 类 0 错；FAPI 218/146 新 0；Top-100 审计新 0；确定性 20/20 零差异 | 无新增失败 |
| `full.yml` `patch-reverts` / `adversarial` | `52498397221` | `52649035627` / `52652645450` | 补丁撤回 4/4 分片 `caught=89/89, unobs=2, mislabeled=0`；对抗改坏 3/3 分片 `caught=36/36, mislabeled=0` | 无新增失败 |
| 任务 07 条件 1–4 / 条件 5（Top-100） | `52498427101` / `52498412003` | `52645781202` | 条件 1–4 全过；条件 5 由 `main` 的 7/9 升至 **8/9**（`R1_sodium_stack` 14 模组进世界跑满 1200 刻 0 新错，非渲染新失败 0） | 无新增失败 |
| 任务 09 / 任务 10 `repros` | `52501264627` / `52498465609` | `52552039583` / `52552055960` | `task09_repros.json` `passed=true`；`task10_repros.json` R1–R6 + 撤回 + 兜底 `passed=true` | 无新增失败 |
| 任务 15 `repros` | `52498516235` | `52552067235` | `task15_item0.json`、`task15_item2.json`（含 2 项撤回）`passed=true`（`conflicts77` 因任务 13 合入 7 项现为 84 项，与 `main` 一致验 `repros`） | 无新增失败 |
| 任务 18 `repros` | `52498547737` | `52552085697` | `task18_repros.json` 适配目录/jar、错版本/禁用、2 项内核缺口与撤回全过 | 无新增失败 |
| 任务 19 `all`（Linux 回归） | `52501271946` | `52647884192` | 首次生成双端进世界、166 jar / 80,832 类 0 差异、7/7 容错、发布扫描与既有检查全过 | 无新增失败 |
