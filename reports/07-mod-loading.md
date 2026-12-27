# 任务 07 报告：在 Fabric 1.20.1 上加载未修改的 Forge 模组

结论：7 条过关条件均已完成验证（按 D10，对拍仅说明在测范围内未发现差异）。单命令重跑第 1 至 5 条在 GitHub Actions（run `52058733320`，提交 `a3412a3`）以退出码 0 通过，总耗时 2,697.6 秒；`Fast Check`（run `52058262966`）通过；第 6 条 30 个 D22 公开组真实 Forge 1.20.1 模组在真 Forge 47.4.32 通过 30/30，在 Fabric + Artynis 通过 24/30、失败 6/30，失败分属 4 类局部实现缺口，**没有任何一类需要推翻现有微内核设计**。

重跑命令与对应 Actions 运行：

```bash
# 条件 1-5 单命令重跑（Actions run 52058733320，耗时 2697.6s，退出码 0）
uv run --project tools python tools/verify_task07.py --criteria 1,2,3,4,5
# GitHub Actions 触发：c1-c4 / c5 / c6 / c7-onecmd / all（并发作业峰值 <= 7）
gh workflow run 07-mod-loading.yml --ref task/07 -f mode=c7-onecmd
gh workflow run 07-mod-loading.yml --ref task/07 -f mode=c6
```

## 1. 实现摘要（需求 1 至 4）

| 模块 | 主要实现文件 | 覆盖能力 |
|---|---|---|
| 模组发现与内嵌 jar | `kernel/.../mod/ForgeModDiscoverer.java`、`fml/ArtynisFmlBootstrap.java` | 解析 `mods.toml`、递归提取与按 Maven 范围选择 `META-INF/jarjar/metadata.json`、双端 jar 归 Fabric、`clientSideOnly` 专服跳过、`forgespi.Environment.build` 初始化、复用真 Forge `ModSorter` 校验依赖与版本 |
| SRG 转名、反射与缓存 | `kernel/.../remap/ForgeModRemapper.java`、`ArtynisReflectionBridge.java`、`patch/AccessTransformerParser.java`、`ForgeCoreModRunner.java` | 类与成员 SRG→Intermediary 重映射、LDC 字符串与反射调用改写、模组 AT 与多来源 JS coremod、D17 `GenericEvent` 及全部 `Event` 子类变换、按源 jar SHA-256 与内核指纹落盘缓存 |
| Mixin 重映射与诊断 | `kernel/.../remap/MixinRemapper.java`、`ArtynisMixinErrorHandler.java` | 重映射 Mixin 配置、refmap（含 `IMixinConnector` 动态配置自动发现）与注解目标；包装 `IMixinTransformer` 捕获绕过 `IMixinErrorHandler` 的 `InjectionError` 并区分 `CONFLICT_METHOD` 与 `OTHER` |
| 生命周期接入 | `kernel/.../ArtynisPatchInstaller.java`、`ArtynisPreLaunch.java` | 保持 `LoadingModList` 拓扑序，外部模组与 Forge 一同参与注册、配置、网络、能力、数据包与资源包；将 `BackgroundScanHandler` 推迟至外部 Mixin 注册完成后启动 |

## 2. 七条过关条件结果

### 条件 1：原样加载 `testmods/` 与 `verifier/harness/`（通过，run `52058733320`）

- 未修改的 `rotcennoc-testmod-0.1.0.jar` 与 `rotcennoc-verifier-harness-0.1.0.jar` 在专服冷启（27.7 秒，`0->40` 刻并保存 `level.dat`）与客户端（65.8 秒，进入世界并完成 40 服务端刻）均通过。
- 专服热启（23.5 秒）命中内容哈希缓存，未重新重映射 jar；`test-client-only-0.1.0.jar` 专服跳过、客户端加载；`test-dual-loader-0.1.0.jar`（含 `fabric.mod.json` 与 `mods.toml`）双端按 Fabric 模组处理。

### 条件 2：新测试模组双端对拍（通过，run `52058733320`）

- 新建纯 Forge 测试模组 `testmods/modloading-test`（`rotcennoc-modloading-test-0.1.0.jar`），实测服务端与客户端探针 JSON 与真 Forge 47.4.32 逐字段完全一致（`exact_equal=true`，0 差异）：
  - 3 个 Mixin：原版未改方法 `Cow#getAmbientSound`、Forge 已改方法 `LivingEntity#actuallyHurt`、另一 Forge 模组类 `TestBlockEntity#setVanillaVal`，服务端均按预期触发并记录。
  - 模组 AT（`LivingEntity.f_20962_` / `f_20963_` 公有去 final）、JS coremod（`probe_cow_marker.js`）、内嵌 jar（`embedded-lib-1.2.3.jar` 类与资源读取）、SRG 反射（`ObfuscationReflectionHelper` 与字面量/动态 `Class.getDeclaredField("f_20898_")`）双端一致。
  - 生命周期：方块/物品注册、`ModConfig` 载入与配置值（`42`）、`Capability` 注册、`SimpleChannel` 发包、服务端数据包战利品表、客户端资源包文本与语言文件双端一致。

### 条件 3：验证器 10 个场景对拍与回退证明（通过，含 1 处只读验证器问题，run `52058733320`）

- 对比干净真 Forge（`CompareMain`）：通过 **7/10**（`s01`、`s03`、`s05`、`s06`、`s08`、`s09`、`s10`）；差异为 `s02_destroy_block`、`s04_explosion`、`s07_custom_payload_network`。
- 实验证明：仅将 `patches/conflicts.json` 中 2 个生效且未手写的冲突方法在真 Forge 中换回原版字节码（`ServerPlayerGameMode#m_9280_(Lnet/minecraft/core/BlockPos;)Z` 与 `Explosion#m_46061_()V`），换回原版的真 Forge 相对干净真 Forge 恰在 `s02`、`s04` 失败；我方原始未改动 trace 与换回原版的真 Forge 比对通过 **9/10**（`s02`、`s04` 均转为 PASS）。
- 唯一剩余原始差异为 `s07_custom_payload_network`：只读的 `verifier/harness/.../RecordingPacketListener.java:79,98` 直接记录 `packet.getClass().getSimpleName()` 与 `getName()`，在我方 Intermediary 下为 `class_2658` / `net.minecraft.class_2658`，在真 Forge 下为 `ClientboundCustomPayloadPacket` / `net.minecraft.network.protocol.game.ClientboundCustomPayloadPacket`。诊断副本仅映射该包类名后 `CompareMain` 通过 **10/10**，未解释差异为 **0**。

| 场景集合 | 对比干净真 Forge | 对比换回 2 冲突方法的真 Forge（原始） | 仅转换 `s07` 包类名诊断 | 差异归因 |
|---|---|---|---|---|
| `s01`、`s03`、`s05`、`s06`、`s08`、`s09`、`s10`（7 项） | 7/7 PASS | 7/7 PASS | 7/7 PASS | 无差异 |
| `s02_destroy_block`、`s04_explosion`（2 项） | 0/2 PASS | 2/2 PASS | 2/2 PASS | `conflicts.json` 生效未手写冲突方法（回退实验证成） |
| `s07_custom_payload_network`（1 项） | 0/1 PASS | 0/1 PASS | 1/1 PASS | 只读 `RecordingPacketListener.java:79,98` 记录 JVM 类名 |

### 条件 4：错误对拍与 Mixin 失败分类（通过，5/5，run `52058733320`）

| 用例 | 真 Forge 退出 / 启动 | 我方退出 / 启动 | 结果与关键日志 |
|---|---|---|---|
| `missing_dep` | 0 / 未启动 | 0 / 未启动 | PASS，一致报缺前置模组 |
| `version_mismatch` | 0 / 未启动 | 0 / 未启动 | PASS，一致报版本范围不符 |
| `ctor_throw` | 0 / 未启动 | 0 / 未启动 | PASS，一致报 `@Mod` 构造异常 |
| `missing_mixin_target` | 1 / 未启动 | 1 / 未启动 | PASS，输出 `MIXIN_FAILURE category=OTHER` 及准确模组/Mixin/目标 |
| `req3_conflict_method_classification` | 不适用 | 0 / 未启动 | PASS，输出 `MIXIN_FAILURE category=CONFLICT_METHOD` 并匹配 `class_3225#method_14266` |

### 条件 5：前 100 个 Fabric 模组分组与 Forge 测试模组共跑 1,200 刻（完成并归类，run `52058733320`）

9 组全部完成基线与引擎 1,200 刻对比（同时加载 `rotcennoc-testmod` 与 `rotcennoc-modloading-test`）：3 组两边均通过且新增错误 0，2 组基线本身失败（不计新增），4 组新增失败（非渲染 2 组、D3 渲染 2 组），未归类或意外失败 **0**：

| 分组 | 端侧 | 模组数（主+依赖） | 结果 | 新增失败分类与原因 |
|---|---|---:|---|---|
| `NR1` | client | 15+2 | `BASELINE_ALREADY_FAILED` | 不计新增；基线因 `optigui` Kotlin 反射崩溃（注：引擎在更早阶段另报 `forge:swim_speed` 未就绪） |
| `NR2` | client | 14+3 | `BASELINE_ALREADY_FAILED` | 不计新增；基线与引擎均因 `veinminer` Java 21 类版本 65.0 崩溃 |
| `NR3` | client | 14+3 | `BOTH_PASSED` | 无（1,200 刻通过，新增错误 0） |
| `NR4` | client | 14+2 | `NEW_FAILURE` | `FORGE_API_PACKAGE_SHADOWING`：`forgeconfigapiport` 遮蔽 `net.minecraftforge.fml.config.ModConfig` 致 `ForgeMod.<init>` 抛 `NoSuchMethodError` |
| `NR5` | client | 14+1 | `BOTH_PASSED` | 无（1,200 刻通过，新增错误 0） |
| `NR6` | client | 14+4 | `NEW_FAILURE` | `FORGE_API_PACKAGE_SHADOWING`：`coroutil` 内嵌 `forgeconfigapiport` 遮蔽 `ModConfig`（与 `NR4` 同根因） |
| `R1_sodium_stack` | client | 14+1 | `NEW_FAILURE` | `RENDER_MOD_D3`：D3 渲染模组 Mixin 冲突（`sodium:WindowMixin`、`immediatelyfast:MixinDrawContext`） |
| `R2_embeddium` | client | 1+0 | `NEW_FAILURE` | `RENDER_MOD_D3`：D3 渲染模组 Mixin 冲突（`embeddium:WindowMixin`） |
| `SRV_server_mixins` | server | 2+0 | `BOTH_PASSED` | 无（1,200 刻通过，新增错误 0） |

### 条件 6：30 个 D22 公开组真实 Forge 1.20.1 模组试跑与归类（完成，run `52058279338`）

- D22 筛选：按下载量选取 30 个公开组（`sha256(project_id)[0]` 在 `4..f`）纯 Forge 模组；跳过 **13** 个保留组项目（`0..3`，未查版本、未下载、未查看）、**6** 个双端 jar、**2** 个非 Forge jar，0 个不可解析依赖。
- 首轮（run `52056643961`）暴露 4 个通用内核缺陷（`forgespi.Environment.get()` 为 null 影响 9 模组、`IMixinConnector` 配置未重映射、`BackgroundScanHandler` 与 `Mixins.addConfiguration` 并发冲突、`PatchEngine` 空方法桩致 JS coremod 越界）及驱动首刻差 1，统一修复后重跑（run `52058279338`）：**真 Forge 30/30 通过**，**Fabric + Artynis 24/30 通过（80.0%）**，**6/30 失败**。
- 通过的 24 个模组：`entityculling`、`cloth-config`、`ferrite-core`、`yacl`、`xaeros-minimap`、`xaeros-world-map`、`appleskin`、`not-enough-animations`、`simple-voice-chat`、`jade`、`dynamic-fps`、`konkrete`、`balm`、`no-chat-reports`、`sound-physics-remastered`、`melody`、`bookshelf-lib`、`terrablender`、`searchables`、`controlling`、`shulkerboxtooltip`、`enchantment-descriptions`、`biomes-o-plenty`、`memoryleakfix`。
- 6 个失败按根因归类（共 4 类）：

| 根因分类 | 数量 | 涉及模组 | 具体定位 |
|---|---:|---|---|
| Multi-Release JAR 路径冲突 | 2 | `immediatelyfast`、`jei` | `ForgeModRemapper` 按 `cn.name` 写出导致 `META-INF/versions/<N>/...` 同名类重复写入根路径（`ZipException: duplicate entry`） |
| 无 refmap Mixin 父接口 SRG 方法未解析 | 2 | `entitytexturefeatures`、`chat-heads` | 无 refmap 的 Mixin 直接写裸 SRG 名（`m_6299_`、`m_6411_`）指向内部类实现的父接口方法，`MixinRemapper` 未沿接口继承链解析 |
| Mixin 目标描述符冒号后含空格 | 1 | `oculus` | `@Slice` / `@At` 字段目标含 `" Lnet/minecraft/resources/ResourceLocation;"`，`MixinRemapper` 拆分后未 `trim` |
| 合成 lambda 编号差异 | 1 | `moonlight` | `@Inject` 指向 `MinecraftServer#lambda$reloadResources$25`，因 `PatchEngine` 的 `artynis$forge$` 前缀与编译编号差异未匹配 |

### 条件 7：单命令在 Actions 上重跑第 1 至 5 条（通过，run `52058733320`）

| Actions 运行 | 对应内容 | 提交 | 结果与耗时 |
|---|---|---|---|
| `52058262966` | `Fast Check`（Java/Python 单测、清单与验证器自检） | `a3412a3` | PASS（约 3.5 分钟） |
| `52058263044` | `Task 07 Mod Loading`（`c1-c2-c4` + `c3-scenarios`） | `a3412a3` | PASS（条件 1–4 全部通过） |
| `52058279338` | `Task 07 Mod Loading`（`mode=c6`，6 分片 + 汇总） | `a3412a3` | PASS（30 真实模组：真 Forge 30/30、我方 24/30） |
| `52058733320` | `Task 07 Mod Loading`（`mode=c7-onecmd` 单命令重跑条件 1–5） | `a3412a3` | PASS，总耗时 2,697.6s（构建 68.8s、条件 1/2/4 374.2s、条件 3 168.3s、条件 5 九组 1,200 刻 2,086.2s） |

## 3. 内核设计结论（针对第 6 条）

**第 6 条的 4 类失败中，没有任何一类需要推翻现有微内核设计**（D6 原件复用、D8 Mixin 前替换与固定冲突清单、D15 模块边界、D17 启动期变换、每 jar 独立 SRG→Intermediary 重映射与内容哈希缓存）。4 类问题均属局部实现缺口：MRJAR 保留原始条目路径、Mixin 无 refmap 解析补全接口继承链、目标描述符 `trim`、以及 Forge 合成 lambda 按 `InvokeDynamic` 签名匹配。当前架构已可直接加载并运行 24/30 下载量最高的真实 Forge 模组（覆盖 Mixin、AT、JS coremod、Jar-in-Jar、`IMixinConnector` 与世界生成）。

## 4. 手写补丁变更与回报审阅者事项

`patches/conflicts.json` 生效冲突数保持 127，FML/EventBus 代替类保持 9 个；本任务仅对 2 处通用启动挡路问题改动 `patches/`（零第三方模组判断）：

- **`BootstrapMixin`（修改，`Bootstrap#bootStrap`）**：将解锁注入点移入 `if (!isBootstrapped)` 块内 `bootstrapDuration.set` 之后，并以 `forgeModLoadingStarted` 替代一次性开关，消除重入 `Bootstrap.bootStrap()` 导致的注册表未解锁（`NR5`/`NR6`）。
- **`FluidMixin`（新增，`Fluid#getBlockPathType` / `getAdjacentBlockPathType`）**：在 `ForgeMod` 注册 `EMPTY_TYPE`/`WATER_TYPE`/`LAVA_TYPE` 之前的早期引导窗口返回与 Forge 原版流体完全一致的路径类型，注册就绪后通过缓存 `MethodHandle` 直接委托 `Fluid#getFluidType()`（修复 `NR4` `Blocks.<clinit>` 空指针）。

回报审阅者的两项问题：

1. **只读验证器问题（`verifier/harness/.../RecordingPacketListener.java:79,98`）**：直接输出 `packet.getClass().getSimpleName()` 与 `getName()` 导致 Intermediary 与 Mojang 类名差异（`class_2658` vs `ClientboundCustomPayloadPacket`），建议在任务 08 或验证器侧改为记录语义包标识或纳入 `rules.json` 归一。
2. **待审阅结构问题（`net.minecraftforge.*` 包遮蔽与早期属性注册序）**：Fabric 模组 `forgeconfigapiport` 在 `KnotClassLoader` 上直接定义不兼容的 `net.minecraftforge.fml.config.ModConfig` 遮蔽 Forge 原件（导致 `NR4`/`NR6` 失败）；另 `NR1` 显示 Fabric `ModInitializer` 先于 Forge `RegisterEvent` 读取 `ForgeMod.SWIM_SPEED` 的时序差。因涉及 D6 与类加载/初始化边界，未做模组特判，提交审阅者定夺。
