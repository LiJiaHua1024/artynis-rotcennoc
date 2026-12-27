# 任务 05 报告：让 Forge 47.4.32 在 Fabric 1.20.1 上初始化

结论：6 条过关条件全部通过（6/6）。未修改 Fabric Loader，共代替 9 个 FML/EventBus 类（上限 40，`forge-universal.jar` 代替 0 个），手写 8 处启动或进世界必需 Mixin（120 个冲突方法其余全部保持原版）。单命令重跑 `uv run --project tools python tools/verify_task05.py --top100-parallel 2` 在 GitHub Actions（run `52041157093`）实测 1,085.0 秒通过，退出码 0。按 D10，对拍结果仅说明在测范围内未发现差异。

## 1. 六条过关条件结果

1. **D17 启动期字节码改动与真 Forge 全类比对（通过）**
   - `patches/manifest.json` 覆盖 778 个已改/D17 类、8 个新增 MC 类、457/457 条 AT，以及从 Forge 原件读取的 D17 改动：4 份 JS coremod（`field_to_method` 8 类、`method_redirector` 22 类、`add_bouncer_method` 1 类、`field_to_instanceof` 0 类，共 31 类）、12 个 `RuntimeEnumExtender` 枚举、7 个 `ObjectHolderDefinalize` 类、5 个 `CapabilityTokenSubclass` 类。独立纯 Python 校验器 `verify_manifest.py --require-launch-transforms` 报 0 错误。
   - `BytecodeVerifier` 校验 1,630/1,630 个 `replace` 方法指令一致，905+8 个类 ASM 校验 0 错误。
   - 真 Forge 47.4.32 导出类与我方 Mixin 前类逐类比对（`verify_forge_class_diff.py`）：客户端 7,129 类（跳过 2 个重编号匿名类，61,748 精确匹配、13 coremod 语义匹配、1,869 未改重编译核对、127 冲突方法、7 冲突字段），服务端 5,251 类（47,348 精确匹配、13 语义匹配、1,386 未改重编译核对、80 冲突方法、4 冲突字段），双端意外差异均为 **0**。
2. **跨类引用检查（通过）**
   - `CrossClassReferenceVerifier` 在启用 Fabric `ClassTweaker` 并包含手写 Mixin 生效后目标类时，客户端扫描 598,186 条引用，未归类 **0**，访问权限/静态不匹配 **0**，仅 11 条归类缺失（原版 `MacosUtil` 调用受 `Minecraft.ON_OSX` 保护的 `ca.weblite.objc.*`）。
   - 服务端扫描 460,211 条引用，未归类 **0**，访问权限/静态不匹配 **0**，2,254 条归类缺失分属 9 类仅客户端或 DataGen 路径（`net.minecraftforge.client.*` 等 2,214 条、`DistExecutor` 保护 GUI 16 条、客户端发包 10 条、DataGen 5 条、`DualStackUtils#checkIPv6(String)` 4 条、`LogicalSidedProvider` 客户端分支 2 条、配置界面/流体客户端扩展/配方书各 1 条），专服运行期不可达。
3. **1,200 刻世界运行、保存、重启与日志对比（通过）**

| 端侧与阶段 | 基线（Vanilla Fabric） | Fabric + Forge | 多出 WARN（未归类） | 多出 ERROR |
|---|---|---|---|---|
| 专服 Phase 1（新建，1,200 刻） | `0->1200` 刻，6W / 0E，退出 0 | `0->1200` 刻，17W / 0E，`level.dat` 36,874B | 11（0） | 0 |
| 专服 Phase 2（重启，100 刻） | `1200->1300` 刻，6W / 0E，退出 0 | `1200->1300` 刻，6W / 0E，`level.dat` 36,875B | 0（0） | 0 |
| 客户端 Phase 1（新建，1,200 刻） | `0->1203` 刻（客户端 1,209），1,491W / 6E | `0->1207` 刻（客户端 1,208），1,512W / 6E，37,526B | 21（0） | 0 |
| 客户端 Phase 2（重启，100 刻） | `1204->1312` 刻（客户端 106），1,491W / 6E | `1209->1319` 刻（客户端 107），1,491W / 6E，37,576B | 0（0） | 0 |

   - Phase 1 多出 WARN 逐条归类（与真 Forge 首启一致，Phase 2 文件存在后归零）：`config/fml.toml` 首次建档修正 1 条；`serverconfig/forge-server.toml` 建档及 9 个默认键修正共 10 条；客户端另有 `config/forge-client.toml` 建档及 9 个默认键修正共 10 条。`verify_world_run.py` 对上述之外的任意多出 WARN、Phase 2 任意多出 WARN 或任意多出 ERROR 均直接判错。
4. **生命周期事件顺序与全注册表对拍（通过）**
   - 专服：ModBus 89/89 顺序完全一致，Forge 生命周期事件 9/9 完全一致（`IdMappingEvent`、`RegisterCommandsEvent`、`AddReloadListenerEvent`、`TagsUpdatedEvent`、`ServerAboutToStartEvent` 至 `ServerStoppedEvent`）。
   - 客户端：ModBus 147/147 满足因果顺序（run `52041157093` 原始序列亦完全一致；比较器允许真 Forge 自身在 `SimpleReloadInstance` 并发准备期存在的 6 项加载事件与 3 项模型事件交错），Forge 生命周期事件 1/1（`IdMappingEvent`）一致。双端 NightConfig 文件监听触发的非确定性异步 `ModConfigEvent$Reloading` 单独记录并排除出严格序比较。
   - `BuiltInRegistries`（双端 0 差异）：69 表 / 5,083 条 = 原版共有 66 表 5,067 条 + Forge 专属 3 表（`forge:entity_data_serializers`、`forge:fluid_type`、`forge:global_loot_modifier_serializers`）+ Forge 自带 16 条 + Fabric API 自带 **0** 条。`RegistryManager.ACTIVE` 37/37 表一致。
   - 专服 `Server RegistryAccess`（0 差异）：91 表 / 6,011 条 = 原版共有 86 表 5,995 条 + Forge 专属 5 表（上述 3 表加数据包注册表 `forge:biome_modifier`、`forge:structure_modifier`）+ 相同 Forge 自带 16 条 + Fabric API 自带 **0** 条。
   - **Forge 自带注册项（16 条）**：`forge:fluid_type`（`minecraft:empty`、`lava`、`water`）、`minecraft:attribute`（`forge:block_reach`、`entity_gravity`、`entity_reach`、`nametag_distance`、`step_height_addition`、`swim_speed`）、`minecraft:command_argument_type`（`forge:enum`、`forge:modid`、`minecraft:test_argument`、`minecraft:test_class`）、`minecraft:loot_condition_type`（`forge:can_tool_perform_action`、`forge:loot_table_id`）、`minecraft:recipe_serializer`（`forge:conditional`）。
   - **Fabric API 自带注册项（0 条）**：Fabric API 0.92.13 未向 `BuiltInRegistries` 或 `Server RegistryAccess` 写入默认条目。
5. **任务 02 Fabric 模组分组 Mixin 审计复测（通过）**
   - 仅 Fabric API：客户端 213 目标类（基线 211）、服务端 144 目标类（基线 142），新增 Mixin 失败与非 CNFE 类加载错误均为 **0**。
   - 前 100 模组全部 9 组（0 崩溃，非渲染新增失败 **0**，渲染组 10 项全在 D3 名单内且与任务 02 相同）：

| 分组 | 端侧 | 类别 | 目标类数 | 基线错误 | 引擎错误 | 新增失败 |
|---|---|---|---:|---:|---:|---:|
| NR1 / NR2 / NR3 | client | 非渲染 | 419 / 290 / 772 | 0 / 0 / 20 | 0 / 0 / 20 | 0 / 0 / 0 |
| NR4 / NR5 / NR6 | client | 非渲染 | 477 / 314 / 368 | 0 / 0 / 0 | 0 / 0 / 0 | 0 / 0 / 0 |
| SRV_server_mixins | server | 非渲染 | 160 | 0 | 0 | 0 |
| R1_sodium_stack / R2_embeddium | client | 渲染（D3） | 473 / 262 | 0 / 0 | 7 / 3 | 7 / 3（全在 D3 名单） |

6. **一条命令在 Actions 上重跑第 1 至 5 条（通过）**
   - `tools/verify_task05.py` 串联条件 1 至 5，无头 Linux 自动以 `xvfb-run` + Mesa 包装条件 3、4；`.github/workflows/05-forge-bootstrap.yml` 单作业执行并通过。

## 2. FML 原件复用与 9 个代替类名单

保留全部 `forge-universal.jar`（0 代替）以及 `fmlcore`、`fmlloader`、`eventbus`、`javafmllanguage`、`mclanguage`、`lowcodelanguage`、`forgespi`、`coremods` 的其余类原件，仅在 `kernel/` 中代替 9 个耦合 ModLauncher、`ModuleLayer` 或早期 GL 窗口的边界类（构建运行库时剔除原字节码，由 `KnotClassLoader` 加载我方同名类）：

| # | 代替类 | 来源 jar | 代替理由 |
|---:|---|---|---|
| 1 | `net/minecraftforge/eventbus/ModLauncherFactory` | `eventbus` | 绕过 ModLauncher `TransformingClassLoader`，在 `KnotClassLoader` 上定义 ASM 事件包装类 |
| 2 | `net/minecraftforge/fml/Bindings` | `fmlcore` | 通过 `KnotClassLoader` 发现 `IBindingsProvider`（原件依赖 JPMS `ModuleLayer`） |
| 3 | `net/minecraftforge/fml/ModStateManager` | `fmlcore` | 从 `KnotClassLoader` 加载 `IModStateProvider`（原件按 `ModuleLayer` 检索） |
| 4 | `net/minecraftforge/fml/loading/FMLLoader` | `fmlloader` | 替代 `Launcher.INSTANCE` 初始化 `Dist`、路径、SRG→Intermediary 映射与 `LoadingModList` |
| 5 | `net/minecraftforge/fml/loading/ImmediateWindowHandler` | `fmlloader` | 跳过 Forge 早期 GL 窗口服务，直接经 GLFW 建窗并回退至 `NoVizFallback` |
| 6 | `net/minecraftforge/fml/loading/JarVersionLookupHandler` | `fmlloader` | 从普通类路径和 Jar Manifest 读取版本（无 JPMS `ModuleDescriptor`） |
| 7 | `net/minecraftforge/fml/loading/LanguageLoadingProvider` | `fmlloader` | 在 `KnotClassLoader` 上加载 `javafml`、`lowcodefml`、`minecraft` 语言提供器 |
| 8 | `net/minecraftforge/fml/javafmlmod/FMLModContainer` | `javafmllanguage` | 通过 `KnotClassLoader` 加载 `@Mod` 主类与 `EventBusSubscriber`（替代 `ModuleLayer`） |
| 9 | `net/minecraftforge/fml/mclanguageprovider/MinecraftModLanguageProvider` | `mclanguage` | 直接构造内置 `minecraft` 虚拟 `ModContainer`（跳过 `ModuleLayer` 参数） |

## 3. 手写启动与进世界必需 Mixin（8 处）

120 个冲突方法其余保持原版；以下 8 处（加 1 个 `BuiltInRegistriesAccessor`）为挡住启动或进世界的最小手写集，位于 `patches/` 并仅通过 `:kernel` 公开桥接类调用 Forge（遵守 D15）：

| Mixin | 目标类与方法 | 手写理由 |
|---|---|---|
| `BootstrapMixin` | `Bootstrap#bootStrap` | `vanillaSnapshot()` 锁住 29 个 `NamespacedWrapper` 后临时解锁，让 Fabric 模组初始化可注册条目 |
| `BuiltInRegistriesMixin` | `BuiltInRegistries#freeze` / `validate` | 客户端推迟冻结至 `ClientModLoader` 完成；校验时保留原版检查并允许 Forge 空自定义表 |
| `MainMixin` | `Main#main`（D16 冲突） | 保留 Fabric `Hooks.startServer()`，随后触发 `ServerModLoader.load()`、数据包注册表同步与存档附加数据读取 |
| `MainShutdownThreadMixin` | `Main$1#<init>`（D16 伴随） | 原版 `Main#main` 构造关机线程写入原版合成字段，补复制到 Forge `val$dedicatedserver` 防关服 NPE |
| `MinecraftMixin` | `Minecraft#<init>` / `onGameLoadFinished`（D16） | 保留 Fabric `Hooks.startClient()`，在对应点调用 `ClientModLoader.begin()`、粒子/渲染钩子与 `completeModLoading()` |
| `LootDataTypeMixin` | `LootDataType#method_51204` | 恢复 2 参 `deserialize` 并委托 Forge 3 参版本，修复 Fabric API `LootManagerMixin` 链接断裂 |
| `LootTableMixin` | `LootTable`（D8 字段冲突） | `pools` 维持原版 `LootPool[]` 以兼容 Fabric `LootTableAccessor`，在其上实现 Forge `freeze`/`getPool`/`addPool`/`removePool` |
| `ScreenEffectRendererMixin` | `ScreenEffectRenderer#getViewBlockingState` | `renderScreenEffect` 为 D8 冲突保持原版，其每帧调用的 Forge 版 `getViewBlockingState` 缺空检查导致首帧 NPE，补判空 |

## 4. Fabric 与 Forge 注册及冻结时机

1. **Mixin 准备前**：`ArtynisEarlyPlugin` 安装补丁引擎（含 D17 coremod 与 FML 启动期变换）并向 `KnotClassLoader` 注入变换后的 `EventBus`、25 个 Forge 运行库、转名后的 Forge API 与 8 个新增 MC 类；`ArtynisPreLaunch` 初始化 FML 状态（`FMLLoader`、`FMLConfig`、`LoadingModList=[minecraft, forge]`）。
2. **`Bootstrap.bootStrap()`**：Forge `GameData.vanillaSnapshot()` 锁住 29 个 `NamespacedWrapper`；优先级 1100 的 `BootstrapMixin` 在尾部临时解锁，使紧随其后的 Fabric 模组初始化（`Hooks.startServer` / `Hooks.startClient`）可向 `BuiltInRegistries` 写入条目。
3. **专服**：`MainMixin` 在 `Hooks.startServer()` 之后重新加锁 29 个 `NamespacedWrapper`，执行 `ServerModLoader.load()`（`CONSTRUCT` → `NewRegistryEvent` → `RegisterEvent` → `GameData.freezeData()` → `FMLLoadCompleteEvent`），再将 Forge `DataPackRegistriesHooks` 同步至 Fabric `DynamicRegistries`，最后由 Fabric 完成 `BuiltInRegistries` 校验与冻结。
4. **客户端**：`MinecraftMixin` 在 `Hooks.startClient()` 之后重新加锁并启用延迟冻结标志，执行 `ClientModLoader.begin()`；Fabric API 在 `Minecraft.run()` 入口的早期 `freeze()`/`validate()` 被 `BuiltInRegistriesMixin` 推迟；待 `SimpleReloadInstance` 跑完加载阶段后，`onGameLoadFinished` 末尾调用 `ClientModLoader.completeModLoading()`、同步数据包注册表，再统一执行 `BuiltInRegistries.freeze()`、校验及 `CreativeModeTabs.validate()`。

## 5. 重跑方式

```bash
uv run --project tools python tools/verify_task05.py --top100-parallel 2
# GitHub Actions 触发（默认执行条件 1..5）
gh workflow run 05-forge-bootstrap.yml --ref task/05
```
