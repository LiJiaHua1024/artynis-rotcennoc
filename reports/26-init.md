# 任务 26 审查报告：`init`（初始化时机）

## 结论与数字

- 分支：`task/26-init`（基于 `main` `a081bf3fd32f527e29b61487e97c75d532ee3868`）。未修改 `patches/`、`verifier/`、`settings.gradle`、`docs/STATUS.md`，`kernel/` 内零第三方模组名。
- 共查实并修复 **`kernel/` 初始化时机缺陷 6 项**（`INIT-1` 至 `INIT-6`），并主动验证 **无缺陷路径 7 项**（`C1` 至 `C7`）。
- 未改 `kernel/src/main/` 的失败基线提交：`e82ddd40cd516232749b268f940daddd85bf680a`
  - `Fast Check` 失败运行号：`52815919196`（JUnit 50 项通过 48 项，`INIT-4`、`INIT-5` 复现用例按预期失败）
  - `Task 26 Init Freeze Review` 失败运行号：`52815919128`（`INIT-1` 至 `INIT-6` 共 6 项全部失败）
- 独立 `kernel/src/main/` 修复提交：`dd7051d02efde59e2f30bbd444ebf39a244e31a5`（仅修改 10 个 `kernel/src/main/java/` 文件，测试代码零改动）
  - `Fast Check` 通过运行号：`52816529288`（JUnit 50/50 通过，含 `Task26InitTimingTest` 4 项；工作流提交 `8274a0c` 复跑 `52821403661` 通过）
  - `Task 26 Init Freeze Review` 通过运行号：`52816529307`（服务端 29,669 ms、客户端 28,945 ms 正常退出；缺陷复现 6/6 通过，无缺陷路径 7/7 通过；`8274a0c` 复跑 `52821404074` 通过）
- 任务 07 回归（对比 `main` 基线运行 `52724836449`）：
  - 条件 1–4（运行号 `52817171400`）：条件 1 服务端/热缓存/客户端通过，条件 2 双端一致，条件 3 48/50 场景一致且撤回冲突 0，条件 4 5/5 错误诊断通过，新增失败 **0**
  - 条件 5 前 100 模组进世界 1200 刻（运行号 `52821405879`，5 分片 `max-parallel: 3`，同时运行游戏作业数 `<= 4`）：9 组通过 8 组（非渲染 7/7 通过且新增未忽略错误 0，渲染组 `R1` 通过、仅 `R2` 属 D3 已知项），新增失败 **0**

## 重跑命令

- JUnit 单元检查：`./gradlew --no-daemon :kernel:test --tests "*Task26InitTimingTest*"`
- 端到端复现与无缺陷路径检查（GitHub Actions）：`gh workflow run 26-init-review.yml --ref task/26-init -f mode=repros`（本地需 Xvfb：`./gradlew --no-daemon :kernel:build :patches:build -x test && xvfb-run -a uv run --project tools python tools/verify_task26_init.py`）
- 任务 07 条件 1–4：`gh workflow run 26-init-review.yml --ref task/26-init -f mode=task07-c1-c4`
- 任务 07 条件 5：`gh workflow run 26-init-review.yml --ref task/26-init -f mode=task07-c5`

## 缺陷清单（均先在未改 `kernel/` 上复现失败，再独立提交修复）

| 编号 | 缺陷与根因（对照真 Forge 47.4.32） | 失败运行号 | 修复提交 | 通过运行号 |
|---|---|---|---|---|
| `INIT-1` | `ArtynisForgeBootstrap` D27 提前注册遗漏 `ForgeMod` 登记的 `CraftingHelper` 条件与原料序列化器（含 `minecraft:item`）、`forge:conditional` 配方序列化器、2 个内置战利品条件、9 个原版 `ItemDisplayContext`、属性旧名别名及 2 个内置数据包注册表；且 `entries.clear()` 清空了 `DeferredRegister#getEntries()` 视图而未置 `seenRegisterEvent=true`。修复：补齐上述内置项、保留 `entries` 并置 `seenRegisterEvent=true`，同时在 `FMLModContainer` 拦截 `"forge"` 容器重复的 `NewRegistry`/`RegisterEvent`（保留 `registerFluids`）。 | `52815919128` | `dd7051d` | `52816529307` |
| `INIT-2` | `DataPackRegistryEvent.NewRegistry` 在 `CREATE_REGISTRIES` 阶段派发后未及时同步至 Fabric `DynamicRegistries`（服务端滞后到 `loadMods` 结束，客户端滞后到 `completeClientModLoading`），导致 `FMLCommonSetupEvent` 与 `FMLClientSetupEvent` 期间查询不到自定义数据包注册表。修复：在 `ModStateManager` 的 `CREATE_REGISTRIES` 状态完成处及 `ArtynisClientForgeBootstrap#beginClientModLoading` 末尾立即调用 `syncDataPackRegistriesWithFabric()`。 | `52815919128` | `dd7051d` | `52816529307` |
| `INIT-3` | `MixinAutoAdapter` 只解析 `.mixins.json` 静态数组且按整份配置名去重，漏掉 `IMixinConfigPlugin#getMixins()` 动态返回的 Mixin 类；当 PreLaunch 增量适配触发退回原版时，已缓存的 `ClassInfo` 未用原版字节码重建。修复：按 `config::mixinClass` 去重并从已准备的 `IMixinConfig`（`mixins`/`pendingMixins`）采集动态 Mixin，对新增退回目标驱逐缓存后调用 `ClassInfo.forName` 重建。 | `52815919128` | `dd7051d` | `52816529307` |
| `INIT-4` | 为规避并发异常将 `startBackgroundScan()` 推迟后，PreLaunch 阶段 `IMixinConnector#connect()` 调用 `ModFile#getScanResult()` 返回 `null`；且 `ArtynisMixinErrorHandler` 代理安装晚于连接器类加载。修复：在 `ArtynisFmlBootstrap` 挂载按需同步扫描的 `LazyOnDemandScanFuture`，并在 `ArtynisPreLaunch` 入口最先安装 `IMixinTransformer` 包装器。 | `52815919196`、`52815919128` | `dd7051d` | `52816529288`、`52816529307` |
| `INIT-5` | `ArtynisPreLaunch` 在注册外部 Forge Mixin 前就调用了 `CompatAdapter#onPreLaunch`；`CompatContext` 在字节码提交后未拒绝 `keepMethodVanilla`/`keepFieldVanilla`/`registerClassTransformer`；`onPreLaunch` 内调用 `registerMixinConfig` 未实时写入 Sponge `Mixins`；且连接器内触发类加载时 `MixinProcessor#selectConfigs` 会抽空 `Mixins.getConfigs()` 导致漏写 `modId` 装饰与错误处理器归属。修复：调整为 `registerCompatMixins -> registerExternalModMixins -> invokeCompatPreLaunch`，补齐提交后状态守卫与实时注册，并合并读取 `Config.allConfigs` 完成装饰。 | `52815919196`、`52815919128` | `dd7051d` | `52816529288`、`52816529307` |
| `INIT-6` | Fabric `ClientModInitializer` 早于 `ClientModLoader.begin()` 执行，期间 `ClientModLoader.isLoading()` 为 `false`，触发真 Forge `ItemBlockRenderTypes#checkClientLoading` 抛 `IllegalStateException` 且使 `Options.broadcastOptions()` 加载期守卫失效。修复：客户端在 `unlockRegistriesForFabricInit()` 时提前置 `ClientModLoader.loading=true`，由 `ClientModLoader#finishModLoading` 在重载结束时复位为 `false`。 | `52815919128` | `dd7051d` | `52816529307` |

## 已查实无缺陷的初始化路径与验证手段

1. `C1` 早插件触发时机（`ArtynisEarlyPlugin#onLoad` 在任一目标类建立 `ClassInfo` 前完成 Forge+D17 补丁落地）：通过 `verify_task26_init.py` 实跑双端进程日志与类转换校验（运行 `52816529307`）。
2. `C2` SRG 映射表分阶段切换（早期 coremod 期保持 `FMLLoader.getNameFunction("srg")` 为空，补丁落地后立即切换至 Intermediary）：通过 `Task26InitTimingTest#t26InitCleanC2FmlSrgMappingSwitchOrder` 单元测试及测试模组 `@Mod` 构造期实调 `ObfuscationReflectionHelper.remapName` 验证（运行 `52816529288`、`52816529307`）。
3. `C3` `Bootstrap` 早期流体类型与原版快照保护（`Blocks.<clinit>` 前完成 `forge:fluid_type` 3 项原版流体预注册且原版注册表快照完整）：通过 Fabric 测试模组 `onInitialize` 实读 `ForgeRegistries.FLUID_TYPES` 与 `BLOCKS` 验证（运行 `52816529307`）。
4. `C4` 语言加载器清单版本解析（`JarVersionLookupHandler` 优先读取包级 Manifest Section 以区分 `javafml=47.4` 与 `minecraft=1`）：通过 `Task26InitTimingTest#t26InitCleanC4JarVersionLookupPrefersPackageSectionOverMainAttributes` 多段 Jar 实测及运行时 `FMLLoader.getLanguageLoadingProvider()` 验证（运行 `52816529288`、`52816529307`）。
5. `C5` FML 生命周期事件顺序、`@ObjectHolder` 注入、IMC 收发与客户端延迟冻结（服务端 6 阶段、客户端 7 阶段严格有序，`COMMON_SETUP` 前 `@ObjectHolder` 已填值，`BuiltInRegistries.freeze()` 延迟至 `completeClientModLoading`）：通过 Forge 测试模组全阶段探针与客户端启动日志验证（运行 `52816529307`）。
6. `C6` 已预处理 Mixin 类的字节码热重载（`MixinAutoAdapter` 在 PreLaunch 改写动态 Mixin 后调用 `MixinConfig#reloadMixin` 生效且目标类成功加载）：通过 `T26InitDynBoneMealMixin` 在服务端与客户端实际注入 `BoneMealItem` 验证（运行 `52816529307`）。
7. `C7` 客户端加载收尾重载 Forge 按键修饰键（`Options.<init>` 早于 `RegisterKeyMappingsEvent` 执行后，`ClientModLoader#finishModLoading` 调用 `Options.load(true)` 重新解析 `options.txt` 中的 `:ALT` 修饰键）：通过客户端预置 `options.txt` 并在加载完成后实读 `IForgeKeyMapping#getKeyModifier()` 为 `ALT` 验证（运行 `52815919128`、`52816529307`）。
