# 任务 26 冻结前审查报告：`loading`（类加载顺序）

## 1. 结论与数字

- 审查方向：`loading`（类加载顺序、类路径注入顺序、Multi-Release 字节码层级解析与扫描一致性）。分支 `task/26-loading` 从 `main`（`7ea71ff`）创建，`patches/` 与 `verifier/` 零改动，`kernel/` 零第三方模组特判。
- 按 D23 执行三轮审查直到零新增确认问题：
  - **第 1 轮**：确认并修复缺陷 **5 项（L1–L5）**。未修复基线（`0e87097`）在 `26-loading.yml` 运行 `52802689113`、`fast.yml` 运行 `52802692617` 复现失败；独立 `kernel/` 修复提交 `b6a54ed`、`a4976d1` 在运行 `52805723757`、`52805723719` 通过，任务 07 条件 1–5 运行 `52806355648` 通过（新增失败 0）。
  - **第 2 轮**：复审全量加载链路，确认并修复缺陷 **3 项（L6–L8）**。仅新增测试的基线提交 `d3317e5` 在 `26-loading.yml` 运行 `52821650936`、`fast.yml` 运行 `52821650963` 复现失败；独立 `kernel/` 修复提交 `23838cd`（测试零改动）在 `26-loading.yml` 运行 `52823560768`（`KernelLoadingOrderTest` 9/9 通过，`KnotServer` 5/5 通过）与 `fast.yml` 运行 `52823560734`（`:kernel:test` 55/55 通过）全部通过。
  - **第 3 轮**：逐行复核 `kernel/src/main` 全部 75 个源码与资源文件并执行程序化扫描，确认 **新增确认缺陷 0 项**，达到 D23 收敛条件。
- 永久保留新增测试 **14 项**（`KernelLoadingOrderTest` 9 项单测 + `tools/verify_task26_loading.py` 5 项 `KnotServer` 世界运行测试）。
- 任务 07 条件 1–5 最终回归：在 `23838cd` 上运行 `07-mod-loading.yml`（`mode=c7-onecmd`），运行号 `52826459066` 通过；与 `main` 基线运行 `52724836449` 逐项核对原始产物，**新增失败 0**。

## 2. 确认缺陷与修复记录（共 8 项）

| 编号 | 位置与根因 | 未修复失败运行号 | 修复提交 | 修复后通过运行号 |
|---|---|---|---|---|
| L1 | 其他 Fabric 模组的 `IMixinConfigPlugin.onLoad` 可早于 `ArtynisEarlyPlugin` 执行，且 `finishMixinBootstrapping()` 处于 `KnotClassDelegate.transformInitialized == false` 阶段，类加载直读 `KnotClassLoader.urlLoader` 绕过 `GameTransformer.patchedClasses`，将同名 `net.minecraftforge.*` 类定死为未合并版本。修复：新增 `ArtynisBootstrapLanguageAdapter` 在 `mixin.configs` 与 `mixin.configs.queue` 置顶本内核配置，并将 D28 合并类 jar 置于 `KnotClassLoader.urlLoader` 首位。 | `52802689113` | `b6a54ed`, `a4976d1` | `52805723757`, `52805723719` |
| L2 | `ArtynisPatchInstaller#evictStaleClassInfo` 仅按类名驱逐被补丁类自身的 `ClassInfo`，未清除 `superClass`/`outerClass` 已指向旧版父类的缓存子类条目。修复：在缓存图谱上不动静态基类常量，沿继承与外部类引用递归驱逐受牵连子类 `ClassInfo`。 | `52802689113`, `52802692617` | `b6a54ed` | `52805723757`, `52805723719` |
| L3 | `ForgeModRemapper` 仅收集单 jar `superMap`，跨前置库 jar 继承 `IDynamicBakedModel`/`IForgeBakedModel` 的模组模型子类漏判层级且未挂载 `FabricBakedModel` 接口。修复：跨 jar 收集并传递接口映射，`ForgeModelFrapiSynthesizer` 回退读取 `ClassLoader` 字节码头部并在 FRAPI 可用时补齐接口与具体桥接方法。 | `52802689113`, `52802692617` | `b6a54ed` | `52805723757`, `52805723719` |
| L4 | `ArtynisPatchInstaller` 步骤 3 初始化 `ArtynisFmlBootstrap` 时即通过 `ServiceLoader` 加载外部 `FMLModType=LANGPROVIDER` 类，早于步骤 7 的 SRG→Intermediary 重映射与 Forge `CodeSource` 登记。修复：在 `LanguageLoadingProvider` 扫描前先重映射外部语言提供器并注入类路径与 Forge 来源表。 | `52802689113` | `b6a54ed` | `52805723757` |
| L5 | `SrgToIntermediaryMapper`、`ForgeModRemapper`、`ZipSecureJar` 与 `ArtynisFmlBootstrap` 未按 `Multi-Release: true` 与 `Runtime.version().feature()` 解析 `META-INF/versions/<N>/`，导致基础类覆盖 Java 17 生效类且高版本条目触发扫描报错。修复：统一按运行 JDK 版本选取最高生效条目并跳过高版本条目与 `module-info.class`。 | `52802689113`, `52802692617` | `b6a54ed` | `52805723757`, `52805723719` |
| L6 | `ForgeModDiscoverer` 在 `LanguageLoadingProvider.addAdditionalLanguages` 重载前仅按原始文件名顺序安装 `LANGPROVIDER`，未先挂载配套 `LIBRARY`、传递引用的 `GAMELIBRARY`（含 JiJ 语言标准库）及父 `LANGPROVIDER`。修复：闭包收集前置依赖库并按原始字节码类层级拓扑排序（`LIBRARY -> GAMELIBRARY -> LANGPROVIDER`）后再触发语言提供器重载。 | `52821650936`, `52821650963` | `23838cd` | `52823560768`, `52823560734` |
| L7 | `ArtynisPatchInstaller#isLibraryAlreadyFullyProvided` 跳过全部 `META-INF/` 条目，当 Multi-Release 库的基础类已在类路径上而 `META-INF/versions/17/` 新增类缺失时误判为已完整提供并丢弃该库。修复：解析生效 Multi-Release 版本条目并校验逻辑资源路径在目标 `ClassLoader` 上是否存在。 | `52821650936`, `52821650963` | `23838cd` | `52823560768`, `52823560734` |
| L8 | Fabric Loader `0.20.1` 挂载模组文件系统未传 `releaseVersion`，`ForgePackageCollisionMerger` 仅扫描根目录 `net/minecraftforge`，漏扫 Multi-Release 模组与 Forge 原件中 `META-INF/versions/<N>/net/minecraftforge/*` 类，使版本化冲突类绕过 D28 合并并在运行期覆盖 Forge 原件。修复：在两侧同步扫描并按运行 JDK 选取最高生效版本化 `net.minecraftforge.*` 类参与 D28 合并。 | `52821650936`, `52821650963` | `23838cd` | `52823560768`, `52823560734` |

## 3. 任务 07 条件 1–5 与 `main` 基线核对

| 检查项 | `main` 基线（`52724836449`） | 本分支（`52826459066`） | 新增失败 |
|---|---|---|---|
| 条件 1（未改 jar 双端加载与热缓存） | 通过（`server=True, warm_cache=True, client=True`） | 通过（`server=True, warm_cache=True, client=True`） | 0 |
| 条件 2（自写测试模组双端对拍） | 通过（`server_equal=True, client_equal=True`） | 通过（`server_equal=True, client_equal=True`） | 0 |
| 条件 3（10 场景验证器对拍） | 通过（干净 48/50，撤回 48/50） | 通过（干净 48/50，撤回 48/50） | 0 |
| 条件 4（错误一致与 Mixin 诊断） | 通过（5/5） | 通过（5/5） | 0 |
| 条件 5（前 100 模组 1200t 世界运行） | 8/9 组通过（非渲染新增失败 0；`RENDER_MOD_D3=1`） | 8/9 组通过（非渲染新增失败 0；`RENDER_MOD_D3=1`） | 0 |

## 4. 查过且无缺陷的路径与验证手段

- **`SafeClassWriter` 栈帧重算零类加载隔离**：`KernelLoadingOrderTest#testLoadingOrderVerifiedCleanSafeClassWriterNeverLoadsClasses` 用自定义 `ClassLoader` 拦截 `loadClass`/`findClass` 对未加载子类做 `COMPUTE_FRAMES` 合并，实测 `loadedClasses` 为空（运行 `52823560768` 通过）。
- **`sortEntriesByClassHierarchy` 跨库拓扑顺序与环路回退**：`KernelLoadingOrderTest#testLoadingOrderVerifiedCleanSortEntriesByClassHierarchyTopologicalAndCycleSafe` 构造逆字典序三层继承库与双 jar 循环引用，实测父库严格先于子库且循环输入不丢项、不死循环（运行 `52823560768` 通过）。
- **`LanguageLoadingProvider` 工作线程异构 TCCL 隔离**：`KernelLoadingOrderTest#testLoadingOrderVerifiedCleanLanguageLoadingProviderIgnoresMismatchedWorkerTccl` 将当前线程 TCCL 设为隔离空 `URLClassLoader` 后执行语言扫描，确认 `ServiceLoader` 固定绑定内核类加载器而非 TCCL（运行 `52823560768` 通过）。
- **`EventSubclassApplier` 多跳父类纯字节码解析与 `PreLaunch` 外部 Mixin 延迟注册**：`t26_loading_l5` 与 `t26_loading_l6` 在 `KnotServer` 实测跨版本与跨 jar 多跳 `Event` 子类变换与派发不触发 `Event` 提前加载；任务 07 条件 2、3、5 实测外部 Mixin 在 `initializeTransformers()` 后统一注册（运行 `52823560768`、`52826459066` 通过）。
- **Forge 替换类清单一一对应、跨类引用与零第三方特判程序化扫描**：脚本核对 `kernel/src/main/java/net/minecraftforge/**` 9 个替换类与 `ForgeApiRemapper.REPLACED_CLASSES_BY_JAR` 9/9 完全一致（漏剥离 0）；`fast.yml` 运行 `52823560734` 执行 `:kernel:check` 跨类引用检查通过；扫描全部 Java 字符串字面量对比 203 个第三方模组 ID 命中 0 处。

## 5. 重跑命令

```bash
./gradlew :kernel:test --tests "io.github.lijiahua1024.rotcennoc.kernel.KernelLoadingOrderTest"
uv run --project tools python tools/verify_task26_loading.py
uv run --project tools python tools/verify_task07.py --criteria 1,2,3,4,5
```
