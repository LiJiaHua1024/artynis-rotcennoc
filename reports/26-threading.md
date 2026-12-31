# 任务 26 冻结前审查报告：`threading`（多线程）

## 1. 结论与数字

- 分支：`task/26-threading`（基线 `main` 提交 `7ea71ff`，修复提交 `cde8e34b1a175f09cc18ef6618933998a2f993a2`）。
- 发现并修复 `kernel/` 真实多线程缺陷 **6 处**（`D1`–`D6`）：未改内核时复现测试提交 `5a3a10e` 在 Actions 运行 `52786918690` 上 6 项全部失败；修复提交 `cde8e34` 在运行 `52788801160` 上 12 项并发测试（`KernelThreadingReviewTest`）与全套 `:kernel:test`（6 个套件 58 项测试）全部通过，`Fast Check` 运行 `52788801223` 通过。
- 审查并经多线程压力测试确认无缺陷路径 **6 条**（`C1`–`C6`），在运行 `52786918690` 与 `52788801160` 上均通过。
- 任务 07 条件 1–5 回归对比 `main` 基线运行 `52724836449`：**新增失败 0 项**（C1–C4 运行 `52789625849` 通过，C3 对拍 `48/50`；C5 运行 `52791420179` 通过 `8/9`，非渲染新增失败 `0`，D3 渲染类已知失败 `1` 组，与 `main` 一致）。单次同时运行的游戏任务峰值控制在 **4 个以内**（推送 0 个，C1–C4 为 2 个，C5 `max-parallel: 4`）。
- 没测：Windows 有桌面环境下的客户端多线程区块渲染进世界实机没测（远程模式仅在 Linux Actions + Xvfb/Mesa 下验证）。

## 2. 重跑方式

- 并发缺陷复现与干净路径压力测试：`./gradlew --no-daemon :kernel:test --tests "*KernelThreadingReviewTest*" --rerun-tasks`
- GitHub Actions 单元测试：`gh workflow run 26-threading.yml --ref task/26-threading -f mode=unit`
- 任务 07 条件 1–4（2 个游戏任务）：`gh workflow run 26-threading.yml --ref task/26-threading -f mode=task07-c1-c4`
- 任务 07 条件 5（峰值 4 个游戏任务）：`gh workflow run 26-threading.yml --ref task/26-threading -f mode=task07-c5`

## 3. 确认并修复的多线程缺陷（D1–D6）

| 编号 | 位置 | 复现测试 | 失败运行号 | 修复提交 | 通过运行号 | 根因与修复 |
|---|---|---|---|---|---|---|
| D1 | `ArtynisPatchInstaller` L125-169, L226, L369-395 | `t26_threading_d1_patchedClassesMapConcurrentLookupDuringMutation` | `52786918690` | `cde8e34` | `52788801160` | 注入 `GameTransformer.patchedClasses` 的 `HashMap` 在适配与回退扩容时令并发 `transform` 读到 `null`；改用 `ConcurrentHashMap`，并先注册 Forge 代码源再入类路径。 |
| D2 | `ArtynisMixinErrorHandler` L151-225；`MixinAutoAdapter` L42-111 | `t26_threading_d2_mixinTransformerProxyMonitorDropCorruptsReactiveFallback` | `52786918690` | `cde8e34` | `52788801160` | 动态代理捕获异常退出 `original` 监视器后，并发类加载线程改写非同步 `Locals` 缓存导致驱逐吞 `CME` 残留脏帧；改为跨回退重试全程持 `synchronized (original)` 并同步回滚表。 |
| D3 | `FrapiClientModelHelper` L119-135 | `t26_threading_d3_frapiModelDataRefreshLosesConcurrentOffThreadUpdates` | `52786918690` | `cde8e34` | `52788801160` | `refreshModelDataOnMainThread` 先拷贝 `posSet` 后调用 `getAt(ChunkPos)` 移除区块集合，窗口期内后台线程写入的坐标被静默丢弃；改为移除前后双次同步快照合并去重。 |
| D4 | `ModStateManager` L22-40 | `t26_threading_d4_modStateManagerConstructorUnsafeThisEscape` | `52786918690` | `cde8e34` | `52788801160` | 构造器首行提前发布非 `volatile` 的 `INSTANCE = this`，并发读线程触发 `stateMap` 空指针；改为 `volatile` 且在 `stateMap` 构建完毕后发布。 |
| D5 | `LanguageLoadingProvider` L32-98 | `t26_threading_d5_languageLoadingProviderConcurrentReloadRace` | `52786918690` | `cde8e34` | `52788801160` | `addForgeLanguage`/`addAdditionalLanguages` 原地 `clear()` 非同步列表与映射，并发查询出现空窗口或 `CME`；改为同步构建新快照后原子替换 `volatile` 引用。 |
| D6 | `SrgToIntermediaryMapper` L25-39, L204-223；`FMLLoader`；`FMLModContainer`；`ArtynisFmlBootstrap` L241-244 | `t26_threading_d6_srgMapperConcurrentHierarchyLoadAndLookupRace` | `52786918690` | `cde8e34` | `52788801160` | 映射器提前发布至反射桥后 `loadHierarchy` 仍改写 `HashMap`/`ArrayList` 触发并发遍历 `CME`；改为 `ConcurrentHashMap` + `CopyOnWriteArrayList`，补齐 `volatile` 并先发布 `backgroundScanHandler` 再投递扫描。 |

## 4. 查过且无问题的多线程路径与验证手段（C1–C6）

1. **C1 `EventSubclassApplier` 与 `ModLauncherFactory` 事件分发**：隔离类加载器改造 `Event` 与 8 个子类，8 线程栅栏并发触发 `<clinit>`、`addListener` 与 1,200 次 `post`（`t26_threading_clean1`，通过）。
2. **C2 `ArtynisFrapiBridge` 物品渲染旁路状态**：核查 `ThreadLocal<ItemBypassState>` 深度计数与异常恢复，8 线程各 2,500 轮交错压测验证零跨线程串扰（`t26_threading_clean2`，通过）。
3. **C3 `CompatHooks` 与 `ArtynisAdaptRuntime.bindOperation`**：核查 `ConcurrentHashMap` + `CopyOnWriteArrayList` 钩子链及每次调用独立 `captured.clone()` 与 `AtomicLong` 计数，8 线程各 2,500 次并发调用验证参数零串扰（`t26_threading_clean3`，通过）。
4. **C4 `ZipSecureJar` 与 `JarVersionLookupHandler`**：核查 `volatile` 不可变包集合与 `ConcurrentHashMap` 清单缓存，8 线程各 400 次并发读取 ZIP 条目与实现版本（`t26_threading_clean4`，通过）。
5. **C5 `ArtynisD32Bridge` 数据作用域与来源标记流**：核查 `FABRIC_DATA_SCOPE_DEPTH`、`CURRENT_REGISTRY_ENTRY_FABRIC` 两个 `ThreadLocal` 与 `FabricOriginBufferedReader`，8 线程各 3,000 轮交错嵌套压测（`t26_threading_clean5`，通过）。
6. **C6 `ArtynisCollisionDispatch` 调用栈代码源分类**：形式化核对 `CACHE.computeIfAbsent` 桶锁与 `clear()` 均不反向获取 `FORGE_CODE_SOURCES` 锁，并用 8 个独立 `URLClassLoader` JAR 各 2,000 次并发查询与注册压测（`t26_threading_clean6`，通过）。

## 5. 任务 07 条件 1–5 回归核对（原始产物对比 `main`）

| 检查项 | `main` 基线（`52724836449`） | `task/26-threading` | 新增失败 |
|---|---|---|---|
| 条件 1、2、4（客户端/服务端驱动与退出码） | 通过（`passed=true`） | 通过（运行 `52789625849`，`passed=true`） | 0 |
| 条件 3（50 场景对拍） | 通过（洁净 `48/50`，撤回对拍 `48/50`） | 通过（运行 `52789625849`，洁净 `48/50`，撤回对拍 `48/50`） | 0 |
| 条件 5（前 100 模组进世界 1200 tick） | 通过（`8/9` 组通过，非渲染新增失败 `0`，D3 渲染类 `1`） | 通过（运行 `52791420179`，`8/9` 组通过，非渲染新增失败 `0`，D3 渲染类 `1`） | 0 |
