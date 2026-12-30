# 任务 26 冻结前审查报告：`loading`（类加载顺序）

## 1. 结论与数字

- 审查方向：`loading`（类加载顺序、类路径注入顺序、字节码层级解析与扫描一致性）。分支 `task/26-loading` 基于 `main`（`7ea71ff`）创建，`patches/` 与 `verifier/` 零改动，`kernel/` 零第三方模组名特判。
- 确认并修复真实缺陷 **5 项（L1–L5）**，新增并永久保留回归测试 **7 项**（`KernelLoadingOrderTest` 4 项单测 + `tools/verify_task26_loading.py` 3 项 `KnotServer` 端到端测试）。
- 未修复内核复现（提交 `0e87097`，`kernel/src/main` 与 `7ea71ff` 一致）：`26-loading.yml` 运行 `52802689113` 失败（3/3 `KnotServer` 用例失败，3/4 新增单测失败），`fast.yml` 运行 `52802692617` 失败。
- 独立 `kernel/` 修复（提交 `b6a54ed`、`a4976d1`，相对 `0e87097` 测试零改动）：`26-loading.yml` 运行 `52805723757` 全部通过（`:kernel:test` 50/50 通过，`KernelLoadingOrderTest` 4/4 通过，`KnotServer` 3/3 通过），`fast.yml` 运行 `52805723719` 通过。
- 任务 07 条件 1–5 回归：在 `a4976d1` 上运行 `07-mod-loading.yml`（`mode=c7-onecmd`），运行号 `52806355648` 通过；与 `main` 基线运行 `52724836449` 逐项核对原始产物，**新增失败 0**。

## 2. 确认缺陷与修复记录

| 编号 | 位置与根因 | 未修复失败运行号 | 修复提交 | 修复后通过运行号 |
|---|---|---|---|---|
| L1 | 其他 Fabric 模组的 `IMixinConfigPlugin.onLoad` 可能先于 `ArtynisEarlyPlugin` 执行，且 `finishMixinBootstrapping()` 全程处于 `KnotClassDelegate.transformInitialized == false` 阶段，类加载直接读 `KnotClassLoader.urlLoader` 绕过 `GameTransformer.patchedClasses`，使同名 `net.minecraftforge.*` 类被定死为未合并的纯 Fabric 版本。修复：新增 `ArtynisBootstrapLanguageAdapter` 在 `mixin.configs` 与 `mixin.configs.queue` 置顶本内核配置，并将 D28 合并类缓存 jar 置于 `KnotClassLoader.urlLoader` 首位。 | `52802689113` | `b6a54ed`, `a4976d1` | `52805723757`, `52805723719` |
| L2 | `ArtynisPatchInstaller#evictStaleClassInfo` 仅按类名驱逐被补丁类自身的 `ClassInfo`，未清除 `superClass` 链已指向旧版父类的缓存子类条目，导致子类在后续 Mixin 检查中沿用补丁前层级。修复：不触碰 `ClassInfo` 内部静态基类常量，遍历缓存图谱递归移除全部受牵连子类 `ClassInfo`。 | `52802689113`, `52802692617` | `b6a54ed` | `52805723757`, `52805723719` |
| L3 | `ForgeModRemapper` 仅收集单 jar `superMap`，跨前置库 jar 继承 `IDynamicBakedModel` / `IForgeBakedModel` 的模组模型子类漏判层级且未挂载 `FabricBakedModel` 接口。修复：跨 jar 收集并传递接口映射，`ForgeModelFrapiSynthesizer` 回退读取 `ClassLoader` 字节码头部并在 FRAPI 可用时补齐 `FabricBakedModel` 接口与具体桥接方法。 | `52802689113`, `52802692617` | `b6a54ed` | `52805723757`, `52805723719` |
| L4 | `ArtynisPatchInstaller` 步骤 3 初始化 `ArtynisFmlBootstrap` 时即通过 `ServiceLoader` 加载外部 `FMLModType=LANGPROVIDER` 类，早于步骤 8 的 SRG→Intermediary 重映射与 Forge `CodeSource` 登记，导致引用 MC SRG 符号报 `NoClassDefFoundError` 且调用方来源误判。修复：在 `LanguageLoadingProvider` 扫描前先重映射外部语言提供器 jar 并注入类路径与 Forge 来源表。 | `52802689113` | `b6a54ed` | `52805723757` |
| L5 | `SrgToIntermediaryMapper`、`ForgeModRemapper`、`ZipSecureJar` 与 `ArtynisFmlBootstrap` 未按 `Multi-Release: true` 与 `Runtime.version().feature()` 解析 `META-INF/versions/<N>/`，导致 Java 8 基础类覆盖 Java 17 生效类，且 `META-INF/versions/21+` 条目进入 FML 注解扫描触发 `ClassNotFoundException`。修复：统一按当前运行 JDK 版本选取生效类并跳过高版本条目与 `module-info.class`。 | `52802689113`, `52802692617` | `b6a54ed` | `52805723757`, `52805723719` |

## 3. 任务 07 条件 1–5 与 `main` 基线核对

| 检查项 | `main` 基线（`52724836449`） | 本分支（`52806355648`） | 新增失败 |
|---|---|---|---|
| 条件 1（未改 jar 双端加载与热缓存） | 通过（`server=True, warm_cache=True, client=True`） | 通过（`server=True, warm_cache=True, client=True`） | 0 |
| 条件 2（自写测试模组双端对拍） | 通过（`server_equal=True, client_equal=True`） | 通过（`server_equal=True, client_equal=True`） | 0 |
| 条件 3（10 场景验证器对拍） | 通过（干净 48/50，撤回 48/50） | 通过（干净 48/50，撤回 48/50） | 0 |
| 条件 4（错误一致与 Mixin 诊断） | 通过（5/5） | 通过（5/5） | 0 |
| 条件 5（前 100 模组 1200t 世界运行） | 8/9 组通过（非渲染新增失败 0；`RENDER_MOD_D3=1`） | 8/9 组通过（非渲染新增失败 0；`RENDER_MOD_D3=1`） | 0 |

## 4. 查过且无缺陷的路径与验证手段

- **`SafeClassWriter` 栈帧重算零类加载隔离**：新增 `KernelLoadingOrderTest#testLoadingOrderVerifiedCleanSafeClassWriterNeverLoadsClasses`，以自定义 `TrackingUrlClassLoader` 拦截 `loadClass`/`findClass` 并对未加载子类做 `COMPUTE_FRAMES` 合并，实测 `loadedClasses` 为空且字节码帧准确合并至公共父类（运行 `52802689113`、`52805723757` 通过）。
- **`EventSubclassApplier` 多跳事件父类纯字节码解析**：在 `t26_loading_l5_multirelease_jar` 中构造跨版本 `MrConcreteEvent -> MrEventBase -> Event` 继承链并在 `KnotServer` 实测事件监听与派发，确认不触发 `Event` 提前类加载且 `esub=2`、`mr_event_posted=true`（运行 `52805723757` 通过）。
- **外部模组 Mixin 配置延迟至 `PreLaunch` 注册时序**：通过任务 07 条件 2、3、5 实测确认 `ArtynisEarlyPlugin.onLoad` 仅重映射 refmap 入队、由 `ArtynisPreLaunch.onPreLaunch` 在 `initializeTransformers()` 后统一注册，不提前加载目标原版类（运行 `52806355648` 通过）。
- **内核跨类引用与零第三方特判程序化扫描**：`fast.yml` 运行 `52805723719` 执行 `:kernel:check` 字节码与跨类引用检查通过；用脚本扫描 `kernel/src/main` 全部 73 个 Java 文件的字符串字面量对比 `top100_lock.json` 等 203 个第三方模组 ID，命中 0 处。

## 5. 重跑命令

```bash
./gradlew :kernel:test --tests "io.github.lijiahua1024.rotcennoc.kernel.KernelLoadingOrderTest"
uv run --project tools python tools/verify_task26_loading.py
uv run --project tools python tools/verify_task07.py --criteria 1,2,3,4,5
```
