# 任务 02 报告：补丁引擎与全量核实

结论：六条过关条件全部通过（6/6）。静态分析实际漏判 11 项，低于 D8 推翻门槛（20 项），「默认替换 + 冲突手写」及 `GameTransformer` 方案成立。全量重跑命令实测 237.1 秒通过，退出码 0。

## 1. 六条过关条件结果

1. **清单与补丁核对（通过）**
   - 从 Forge 47.4.32 的 662 份补丁文件提取 1,938 处改动，归属率 1,938/1,938（`unowned=0`，其中 17 处仅源码差异、无执行逻辑变化）；同时覆盖 457/457 条 Access Transformer、8 个新增 MC 类、5 处非匿名父类变更、81 个新增接口、270 个新增字段和 10 个描述符变更字段（7 个冲突保持原版，3 个替换）。
   - `patches/manifest.json` 动作仅含 `replace`（1,553）、`add`（976）、`conflict`（120）；`patches/conflicts.json` 共 132 条（120 条生效，12 条 `render_only` 不生效）。实测 `GameTransformer.patchedClasses` 确认 D16 入口方法共 4 个：客户端 `Minecraft.<init>`、`ClientBrandRetriever.getClientModName`，服务端 `net.minecraft.server.Main.main`、`MinecraftServer.getServerModName`，均已列入生效冲突。
   - 独立纯 Python 校验器 `tools/verify_manifest.py`（自写 `.class` 与 diff 解析，不与 Java 生成器共用代码）核对 0 错误。
2. **字节码一致与 ASM 校验（通过）**
   - 在真实 Fabric Loader 0.20.1 客户端 Mixin 生效前，逐类检查 883 个已改类（755 个补丁类 + 128 个仅 AT 类）与 8 个新增 MC 类（共 891 类）。
   - 1,553/1,553 个 `replace` 方法指令与转名后的 Forge 版逐条一致（允许 lambda 改名），0 不一致，0 项 ASM 校验错误，0 项同类字段引用缺失。Forge API 使用真实 `forge-1.20.1-47.4.32-universal.jar`（1,169 类）转名，并挂载 26 个无冲突运行库。
3. **仅 Fabric API 审计（通过）**
   - 客户端 211 个 Mixin 目标类、服务端 142 个目标类，基线与带引擎对比新增 Mixin 失败均为 0，新增非 CNFE 类加载错误均为 0。
4. **前 100 模组分组审计（通过）**
   - 补充 3 个外部前置库（`mezz_config`、`silk-all`、`glitchcore`）后 100/100 模组全部可加载，分 9 组执行基线对比（累计审计 3,518 个目标类：非渲染 2,786、渲染 732）。
   - 初轮对比纯静态清单发现 11 项非渲染静态漏判（<= 20），全部记入 `patches/runtime_conflicts.json`；按 D7 字段与构造耦合展开后，生效冲突由 89 条增至 120 条（其中涉及 Fabric API 的生效冲突由 28 条增至 50 条，供任务 1.7 排期参考）。
   - 重跑全 9 组：0 崩溃，所有非渲染组新增失败均为 0；渲染组新增失败 10 项（R1 7 项、R2 3 项），全部落于 D3 已标记的 12 条 `render_only` 清单内。名单外模组注入失败时，`ArtynisMixinErrorHandler` 会记录模组 ID、目标类与方法且不吞错。
5. **RETURN/TAIL 返回数变化清单（通过）**
   - 共检出 33 个方法，已导出至 `reports/02-patch-engine/return-count-changes.csv`：26 个含非渲染模组注入（21 个 `replace`、5 个 `conflict`），7 个仅渲染模组（5 个 `replace`、2 个 `conflict`）。
6. **一条命令重跑与顺手清理（通过）**
   - `uv run --project tools python tools/verify_all.py` 与 `.\gradlew.bat verifyPatchEngine` 均可串联重跑条件 1 至 5（实测 237.1 秒，退出码 0）。根目录残留的 `forge-1.20.1-47.4.32-installer.jar.log` 已删除，`tools/setup_cache.py` 改在 `.cache/logs/` 下运行安装器。

## 2. 前 100 模组分组与最终审计数据

| 分组 | 端侧 | 类别 | 主模组数 | 补充前置/外部库 | 目标类数 | 基线错误 | 引擎错误 | 新增失败 |
|---|---|---|---:|---|---:|---:|---:|---:|
| NR1 | client | 非渲染 | 15 | 2 组内 + `mezz_config` | 418 | 0 | 0 | 0 |
| NR2 | client | 非渲染 | 14 | 3 组内 + `silk-all` | 288 | 0 | 0 | 0 |
| NR3 | client | 非渲染 | 14 | 3 组内 | 769 | 20 | 20 | 0 |
| NR4 | client | 非渲染 | 14 | 2 组内 | 475 | 0 | 0 | 0 |
| NR5 | client | 非渲染 | 14 | 1 组内 | 312 | 0 | 0 | 0 |
| NR6 | client | 非渲染 | 14 | 4 组内 + `glitchcore` | 366 | 0 | 0 | 0 |
| SRV_server_mixins | server | 非渲染 | 2（复用） | 无 | 158 | 0 | 0 | 0 |
| R1_sodium_stack | client | 渲染 | 14 | 1 组内（`cloth-config`） | 472 | 0 | 7 | 7（全在 D3 名单） |
| R2_embeddium | client | 渲染 | 1 | 无 | 260 | 0 | 3 | 3（全在 D3 名单） |

说明：NR1–NR6 覆盖全部 85 个非渲染模组，R1/R2 覆盖全部 15 个渲染模组（Sodium 与 Embeddium 互斥分两组），SRV 覆盖含服务端 mixin 的 `no-chat-reports` 与 `owo-lib`。NR3 的 20 项错误在基线和带引擎下完全一致，均系 EMI 在未装 JEI 时的可选 JEMI 类 `NoClassDefFoundError`。渲染组 10 项新增失败涉及 R1 的 `class_1041`（`sodium`）、`class_332`（`immediatelyfast`）、`class_702`（`iris`）、`class_7764`（`sodium`）、`class_793`（`moreculling`）、`class_846`（`sodium`）、`class_901`（`continuity`）与 R2 的 `class_1041`、`class_7764`、`class_846`（`embeddium`），全部命中 D3 静态渲染冲突名单。

## 3. 静态分析漏判清单与错误类型（11 项）

| # | 目标类与成员（Mojang / Intermediary） | 触发模组与 Mixin | 静态分析错因分类 |
|---:|---|---|---|
| 1 | `ShaderInstance.<init>` (`class_5944`) | `fabric-api` `ShaderProgramMixin` | 构造函数委托改写 |
| 2 | `ShaderInstance$1.m_142138_` (`class_5944$1#method_34233`) | `fabric-api` `ShaderProgramImportProcessorMixin` | 匿名类 `targets` 未匹配 |
| 3 | `Player.m_6298_` (`class_1657#method_18808`) | `supplementaries` `PlayerProjectileMixin` | `INVOKE_ASSIGN` 局部表帧偏移 |
| 4 | `ScreenEffectRenderer.m_110718_` (`class_4603#method_23067`) | `puzzles-lib` `ScreenEffectRendererFabricMixin` | `@ModifyVariable(STORE)` 类型未判别 |
| 5 | `TagFile.remove()` (`class_7475#remove`) | `fabric-api` `TagFileMixin` | 新增方法与 Mixin 同名碰撞 |
| 6 | `ChestBlockEntity.m_155250_` (`class_2595#method_31664`) | `lithium` `ChestBlockEntityMixin` | 新增方法与 `@Intrinsic` 碰撞 |
| 7 | `BlockColors.f_92571_` (`class_324.field_1995`) | `fabric-api` `BlockColorsMixin` | 字段描述符变更破坏 `@Shadow` |
| 8 | `ItemColors.f_92674_` (`class_325.field_1996`) | `fabric-api` `ItemColorsMixin` | 字段描述符变更破坏 `@Shadow` |
| 9 | `LootTable.f_79109_` (`class_52.field_943`) | `fabric-api` `LootTableMixin` | 字段描述符变更破坏 `@Shadow` |
| 10 | `ParticleEngine.f_107293_` (`class_702.field_3835`) | `fabric-api` `ParticleManagerMixin` | 字段描述符变更破坏 `@Shadow` |
| 11 | `PotionBrewing$Mix.f_43532_` (`class_1845$class_1846.field_8962`) | `emi` `BrewingRecipeRegistryRecipeAccessor` | 字段描述符变更破坏 `@Accessor` |

静态分析共暴露 6 类系统性盲区：
- **字段描述符变更未扫描（5 项）**：静态扫描仅覆盖方法注入点，未检查 `@Shadow`/`@Accessor` 字段签名；Forge 修改的 10 个字段中有 5 个破坏非渲染模组，按 D7 保持原版并连带将读写它们的 23 个方法记为 `conflict`。
- **Forge 新增方法碰撞未扫描（2 项）**：静态只扫描被修改的原版方法，未检查 Forge 新增方法与 Mixin 无 `@Overwrite` 方法或未加前缀 `@Intrinsic` 接口方法的同名冲突。
- **构造函数委托改写（1 项）**：Forge 将 `ShaderInstance.<init>` 改为 `this(...)` 委托，导致非静态 `@ModifyArg` 落于 `this()` 之前（该方法原仅因渲染模组被标为 `render_only`，对 Fabric API 误判不受影响）。
- **匿名内部类目标漏扫（1 项）**：Mixin 以字符串 `targets` 指向匿名类 `class_5944$1`，静态映射未关联其补丁方法。
- **`INVOKE_ASSIGN` 局部表帧偏移（1 项）**：静态分析在 `INVOKE` 处而非 `ASTORE` 后比对局部表，漏掉了 `[Predicate, I, ItemStack]` 重排为 `[Predicate, ItemStack, I]` 导致的 `LocalCapture` 失败。
- **`@ModifyVariable(STORE)` 隐式类型过滤未模拟（1 项）**：静态只统计 `STORE` 总数，未检查被存类型由 `BlockState` 变为 `Pair<BlockState, BlockPos>` 导致隐式类型匹配归零。

## 4. RETURN/TAIL 静默风险清单（33 项）

完整 33 项见 `reports/02-patch-engine/return-count-changes.csv`。下表列出阶段 3 须优先写行为测试的部分高频 `replace` 非渲染方法（共 21 项中的代表 8 项）：

| 方法（Mojang / SRG） | RETURN 变化 | 注入模组与位置 |
|---|---:|---|
| `ItemStack.m_41622_` | 3 → 1 | `fabric-api`: `@Inject@RETURN` |
| `Options.m_92140_` | 2 → 1 | `fabric-api`, `balm`, `jei`: `@Inject@RETURN` |
| `ServerPlayer.m_6667_` | 1 → 2 | `fabric-api`: `@Inject@TAIL` |
| `LivingEntity.m_8119_` | 1 → 2 | `visuality`: `@Inject@TAIL` |
| `ServerLevel.m_8872_` | 2 → 3 | `collective`, `fancymenu`: `@Inject@RETURN` |
| `MultiPlayerGameMode.m_233746_` | 5 → 8 | `fancymenu`: `@Inject@RETURN` |
| `MouseHandler.m_91526_` | 2 → 5 | `konkrete`, `puzzles-lib`: `@Inject@TAIL` |
| `GuiGraphics.m_280302_` | 2 → 1 | `moonlight`: `@Inject@RETURN`; `puzzles-lib`: `@Inject@TAIL` |

## 5. 反射访问 Fabric Loader 内部字段的风险说明

`ArtynisPatchInstaller` 反射访问两处非公开内部字段：`net.fabricmc.loader.impl.game.patch.GameTransformer.patchedClasses`（读写预处理后的 MC 类字节码）与 `org.spongepowered.asm.mixin.transformer.ClassInfo.cache`（清除可能提前缓存的元数据）。实测表明仅靠 `PreLaunchEntrypoint` 过晚——首个 `preLaunch` 加载类前 `MixinProcessor.prepareConfigs()` 已按原版字节码缓存父类 `java/lang/Object`，导致 Lithium 与 BadOptimizations 报 4 处 `Delegate constructor lookup failed`；现改由零 mixin 配置 `artynis_rotcennoc.mixins.json` 触发 `ArtynisEarlyPlugin.onLoad()`，在 `selectConfigs()` 阶段抢先安装补丁。

主要风险与缓解：
- **内部 API 变更**：`GameTransformer` 与 `ClassInfo` 均属 `impl`/内部类，升级 Fabric Loader 或 Mixin 可能改名、改类型或冻结集合。当前 D2 钉死 Fabric Loader 0.20.1 与 Mixin 0.8.7，任何升级必须重跑 `verify_all.py`。
- **反射失败暴露**：若运行参数收紧模块封装或字段签名变动，安装器立即抛异常中止启动，不降级、不静默吞错。
- **插件执行顺序**：若有第三方 `IMixinConfigPlugin` 更早触发 MC 目标类加载，`ClassInfo.cache` 驱逐仅能修复未定义类的元数据，无法回退已进入 JVM 的类。前 100 模组实测 0 例，阶段 5 真实模组循环中需继续监控。

## 6. 重跑方式

以下命令自动定位 D2 的 JDK 17（`C:/Program Files/Java/jdk-17`）并顺序验证条件 1 至 5：

```powershell
uv run --project tools python tools/verify_all.py
# 或通过 Gradle 任务
$env:JAVA_HOME = 'C:\Program Files\Java\jdk-17'
.\gradlew.bat verifyPatchEngine
```

单项脚本：`tools/generate_manifest.py`、`tools/verify_manifest.py`、`tools/verify_bytecode.py`、`tools/verify_fabric_api.py`、`tools/run_top100_audit.py`、`tools/export_return_changes.py`（均以 `uv run --project tools python <脚本>` 执行）。
