# 试路报告：01-pilot

日期：2026-12-26
环境：MC 1.20.1，Forge 47.4.32（提交 `ff5a886`），Fabric Loader 0.20.1，Fabric API 0.92.13+1.20.1，Java 17.0.8

## 1. 判定结论与静态统计数字

判定规则落入**第 1 行：默认替换，冲突的方法用插入**（推荐据此更新 D8；本报告不修改 `docs/DECISIONS.md`）。

- 补丁核对：Forge 47.4.32 源码（`MinecraftForge` `1.20.1` 分支 `ff5a886`）与 `userdev.jar` 均为 **662** 个补丁文件、**1,938** 处改动块、**874** 处只加不删，与任务书基线完全一致。
- 方法统计：将 1,938 个改动块通过行号表对齐到 `forge-1.20.1-47.4.32-client.jar`，共识别 **1,621** 个被 Forge 修改的原版方法（普通方法 1,245、`<init>` 198、`<clinit>` 64、合成/lambda 114），另含 961 个 Forge 新增方法与 83 个类头修改类。
- 样本通过率：替换（加载器前置与 `preApply` 均）通过 **4/5**（满足 `>= 4`）；插入通过 **4/5**。
- 静态扫描范围：Fabric API 0.92.13+1.20.1 与 Modrinth 1.20.1 下载量前 100 的 Fabric 模组（递归展开 `META-INF/jars` 并去除第三方重复内嵌的 Fabric API 子模块），共扫描 274 个 jar、2,926 个 mixin 类、4,150 条注入，命中 **1,605** 条重叠记录，完整明细见 `reports/01-pilot/overlap.csv`。

| 分组 | 命中方法数 | 不受影响 | 注入点/局部变了 | 整个方法被覆写 | 判断不了 | 必须手写 | 占 1,621 方法比例 |
|---|---:|---:|---:|---:|---:|---:|---:|
| 非渲染模组（含 Fabric API，共 86 项） | 494 | 414 | 72（Fabric API 占 28） | 3 | 5 | **75** | **4.63%**（<= 20%） |
| 渲染模组单独统计（15 个） | 87 | 70 | 14 | 3 | 0 | 17 | 1.05% |
| 全部模组合并（101 项） | 518 | 425 | 82 | 6 | 5 | 88 | 5.43% |

- 判定阈值核对：非渲染模组「必须手写」为 **75 / 1,621 = 4.63%**，远低于 20% 门槛；「判断不了」为 5 个方法（占被注入方法 **1.01%**、占全部被改方法 0.31%，低于 10% 抽测线），即使将 5 个全部计入冲突仍仅 4.94%。
- 渲染模组界定（15 个，按 D3 口径）：`sodium`、`iris`、`embeddium`、`indium`、`sodium-extra`、`reeses-sodium-options`、`immediatelyfast`、`entityculling`、`moreculling`、`distanthorizons`、`continuity`、`lambdynamiclights`、`entitytexturefeatures`、`entity-model-features`、`euphoria-patches`。
- 非渲染 `@Overwrite`（3 个）：`lithium`（`Level.m_6325_`）、`c2me-fabric`（`ChunkMap.m_140258_`）、`modernfix`（`Minecraft.m_193585_`）；渲染 `@Overwrite`（3 个）全部来自 `sodium`。
- 非渲染「判断不了」（5 个方法，8 条注入）：`owo-lib` 在 `Minecraft.<init>` 与 `Main.main` 注入 Fabric/Quilt Loader 运行时钩子 `Hooks.startClient/startServer`；`betterf3`（`KeyboardHandler.m_90893_`）与 `fzzy-config`（`PlayerList.m_11261_`）使用未映射目标名；`malilib`（`LevelRenderer.m_109599_`）slice 未匹配；`fabric-api`（`DropperBlock.m_5824_`）目标未映射。

非渲染模组重叠方法数前 10（排除 `fabric-api` 本身，第三部分实测名单）：

| 排名 | 模组 slug | 重叠方法数 | 重叠注入数 | 断链/覆写注入数 | 声明必需前置库 |
|---:|---|---:|---:|---:|---|
| 1 | `puzzles-lib` | 110 | 168 | 13 | `forge-config-api-port` |
| 2 | `collective` | 74 | 85 | 5 | 无 |
| 3 | `architectury-api` | 73 | 96 | 13 | 无 |
| 4 | `fancymenu` | 44 | 92 | 2 | `konkrete`、`melody` |
| 5 | `lithium` | 42 | 69 | 7 | 无 |
| 6 | `balm` | 37 | 46 | 4 | 无 |
| 7 | `modernfix` | 36 | 57 | 4 | 无 |
| 8 | `debugify` | 30 | 36 | 4 | 无 |
| 9 | `c2me-fabric` | 26 | 30 | 2 | 无（自带 `c2me-base`） |
| 10 | `owo-lib` | 24 | 42 | 1 | 无 |

## 2. 五个样本乘两种方式结果

| 样本 | 目标与关键观测 | 真 Forge | 替换 (GT) | 替换 (preApply) | 插入 (Mixin) |
|---|---|---|---|---|---|
| S1 | `LivingEntity.m_6475_`：改伤扣血 5.5，两钩子取消均 0 扣血，顺序一致 | 通过 | 通过 | 通过 | 通过 |
| S2 | `ServerPlayerGameMode.m_9280_`：否决留块，Fabric 事件 1/1/1，经验 13 | 通过 | **失败** | **失败** | 通过 |
| S3 | `ItemStack`：`extends CapabilityProvider`，3 参构造，无数据时存读一致 | 通过 | 通过 | 通过 | **失败** |
| S4 | `Explosion`：坐标 `(30.5,100.5,30.5)`，删实体 0 伤，`onBlockExploded=1` | 通过 | 通过 | 通过 | 通过 |
| S5 | `ChatScreen.m_241797_`：指令新界面保留，普通消息关闭聊天框 | 通过 | 通过 | 通过 | 通过 |
| 合计 | — | 5/5 | **4/5** | **4/5** | **4/5** |

失败机制原因与代码位置：

- **替换在 S2 失败**：Forge 将 `ServerPlayerGameMode.m_9280_` (`class_3225.method_14266`) 中的 `Block.playerWillDestroy` (`method_9576`) 和 `Block.destroy` (`method_9585`) 移入新私有方法 `removeBlock`。替换方法体后，Fabric API 的 `fabric-events-interaction-v0.mixins.json:ServerPlayerInteractionManagerMixin.breakBlock`（`locals = CAPTURE_FAILHARD`）在类加载时抛出 `org.spongepowered.asm.mixin.injection.throwables.InjectionError: Critical injection failure ... (0/1) succeeded. Scanned 0 target(s)`（位置：`org.spongepowered.asm.mixin.injection.struct.InjectionInfo.postInject:526`）。`GameTransformer` 与 `preApply` 两种接入点触发完全相同的失败。
- **插入在 S3 失败**：SpongePowered Mixin 禁止改变目标类 `superName`。尝试 `@Mixin(ItemStack.class) extends CapabilityProvider<ItemStack>` 在编译期即被注解处理器拒绝（`Superclass ... was not found in the hierarchy of target class net.minecraft.world.item.ItemStack`），运行期对应校验位于 `org.spongepowered.asm.mixin.transformer.MixinInfo$State.validate`。改写为 `implements ICapabilityProvider` 加 `<init>` 尾部注入后，`ItemStack` 父类仍为 `java.lang.Object`；且 `org.spongepowered.asm.mixin.transformer.MixinPreProcessorStandard.attachMethods` 会剥离 Mixin 类的 `<init>`，既无法新增 3 参构造方法 `ItemStack(ItemLike, int, CompoundTag)`，也无法把原版 `Object.<init>()` 重定向为 `CapabilityProvider.<init>(Class, boolean)`。

## 3. 和 Fabric 模组一起跑的结果

组合：Fabric API 0.92.13+1.20.1 + 第一部分重叠最多的 10 个非渲染模组（`puzzles-lib` 110、`collective` 74、`architectury-api` 73、`fancymenu` 44、`lithium` 42、`balm` 37、`modernfix` 36、`debugify` 30、`c2me-fabric` 26、`owo-lib` 24，括号为命中方法数）+ 其 `fabric.mod.json` 声明的 3 个必需前置库（`forge-config-api-port`、`konkrete`、`melody`）。在生产版 Fabric 0.20.1 客户端启动并进入平坦单人世界执行全部 S1–S5：

| 运行模式 | 进世界 | Mixin 失败 | ERROR 行 | S1 | S2 | S3 | S4 | S5 |
|---|---|---:|---:|---|---|---|---|---|
| 基线（不启用补丁） | 是 | 0 | 4 | 未通过 | 未通过 | 未通过 | 未通过 | 未通过 |
| 替换（全量 S1–S5） | **否** | **2** | 4 | 未测 | 崩溃 | 未测 | 未测 | 未测 |
| 替换（跳过冲突 S2：S1/S3/S4/S5） | 是 | 0 | 5 | 通过 | 未启用 | 通过 | 通过 | 通过 |
| 插入（全量 S1–S5） | 是 | 0 | 5 | 通过 | 通过 | 失败 | 通过 | 通过 |

基线的 4 条 ERROR 来自离线认证与未下载可选资产包；后两组多出的 1 条 ERROR 为 `debugify` 后台拉取 Mojira 缓存网络失败，与兼容层无关。除已知 S2 冲突外，替换与插入均无新增 Mixin 报错，样本结果与单独测试完全一致。

## 4. 估算用的数字

本机环境：6 核 12 线程 CPU，31.9 GB RAM（测试期间可用 ~13 GB），Windows 11，Java 17.0.8。

| 基准项 | 样本数 | 启动均值 (s) | 中位数 (s) | 范围 (s) | 峰值 RSS 均值 (MB) |
|---|---:|---:|---:|---|---:|
| 真 Forge 47.4.32 无头服务器 (`-Xmx2G`) | 5 | 16.80 | 16.99 | 15.51–18.12 | 1,279.4 |
| Fabric 0.20.1 + Fabric API 无头服务器 (`-Xmx2G`) | 5 | 14.10 | 13.40 | 12.80–17.15 | 1,175.9 |
| 并发 Fabric 无头服务器 2 / 4 / 6 实例 (`-Xmx1G`) | 各 1 轮 | — | — | 最慢 30.4 / 54.8 / 59.7 | 合计 2,132 / 4,460 / 6,771 |

本机 6 实例并发全部就绪且保活稳定（单实例 ~1.13 GB）；结合 6 核启动争用与日常可用内存，本机稳定并发建议 4–6 个无头服务器（独占 32 GB 内存时理论约 8–10 个）。

| 样本 | 替换配置行数 | 替换尝试次数 | 插入手写行数 | 插入尝试次数 |
|---|---:|---:|---:|---:|
| S1 | 6 | 1 | 55 | 2（首轮漏 `ordinal=0` 致 `onLivingDamage` 触发两次） |
| S2 | 7 | 2（GT 与 preApply 均失败） | 61 | 2（首轮遇 `Block.popExperience` `protected` 补 `@Invoker`） |
| S3 | 22 | 2（首轮缺跨类 `Holder.get()`） | 38 | 2（直继被拒绝；改接口组合仍缺父类与构造） |
| S4 | 12 | 1 | 116 | 1 |
| S5 | 6 | 1 | 23 | 1 |
| 通用骨架 | 428（引擎+PreLaunch） | — | 32（Plugin） | — |

- Gemini Work 云端能否启动 MC 1.20.1 服务器：**没测**（本会话无云端环境）。

## 5. 出乎意料的发现与对 DECISIONS 的影响

1. **跨类补丁依赖与 AT 可见性放宽（D7 现行规则需补充）**：替换 S3 时 `ItemStack.isEmpty/getItem` 抛出 `NoSuchMethodError: class_6880$class_6883.get()`，因 Forge 在另一补丁 `Holder.java.patch` 才让 `Holder` 继承 `Supplier` 并添加 `default get()`；S2 调用的 `Block.popExperience` 原版为 `protected`，依赖 Forge `accesstransformer.cfg` 放宽为 `public`。D7 目前仅合并同方法共用新增符号的题，未覆盖跨类新增方法/扩展接口（`IForge*`）与 AT 依赖；若不在阶段 1 微内核底座预置 Forge AT 与基础扩展接口或在阶段 3 显式建跨类依赖，单题将无法独立运行。
2. **Fabric Loader 入口钩子不可整方法替换**：`owo-lib` 在 `Minecraft.<init>` 与 `Main.main` 注入 Fabric Loader 运行时写入的 `Hooks.startClient/startServer`。若替换引擎直接覆写这两个方法，会抹除 Fabric 模组初始化入口；微内核须将此类 Loader 入口方法列入强制插入白名单。
3. **替换接入点优选 `GameTransformer` 而非 `preApply`**：两种接入点在 5 样本上结果均为 4/5，但 `preApply` 须为每个目标写空壳 `@Mixin` 且严格区分 `class` 与 `interface`（如 `Holder` 接口放进类锚点会触发 `MixinInfo$SubType.validateTarget` 报错），无法早于 `priority < 0` 的第三方 Mixin，且 Mixin `ClassInfo` 在 `preApply` 前已按原版建成。通过 `PreLaunchEntrypoint` 写入 `GameTransformer.patchedClasses` 零锚点、兼容类与接口、早于所有 Mixin 和 `ClassInfo`，并基于既有字节码保留 Loader 钩子（代价是反射访问 Loader 内部字段）。
4. **Forge 安装产物与 lambda 编号实证**：Forge 47.4.32 安装产物 `forge-1.20.1-47.4.32-client.jar` 与 `server.jar` 内容相同，包含全部 1,442 个被改类（Mojang 类名 + SRG 成员名，而非 `joined.tsrg` 中的 `C_xxx`），结合 `client-mappings.txt`、`joined.tsrg`、`intermediary-1.20.1-v2.jar` 启动重映射仅需 0.7s；S3 `forgeInit()` 引入的新 lambda `lambda$forgeInit$10` 经自动拷贝并重命名（`pilot$forge$lambda$...`）后未与 Fabric 编号冲突。
5. **对 DECISIONS 的逐条核对**：D1–D6、D9–D14 目前均站得住；D8 可据本报告落定为「默认替换，冲突方法用插入」；D7 需要补充跨类补丁依赖与 Forge AT 的归属规则；另阶段 2 验证器需覆盖 Forge 早退 `return` 对无 `ordinal` `@Inject(RETURN)` 的语义影响。

## 6. 重跑命令

所有命令在仓库根目录 `e:\artynis-rotcennoc` 的 PowerShell 下以 Java 17（`$env:JAVA_HOME = 'C:\Program Files\Java\jdk-17'`）执行：

```powershell
# 第一部分：核对补丁数、拉取 Top 100 模组、编译并运行静态冲突分析生成 reports/01-pilot/overlap.csv
uv run --project pilot/tools python pilot/tools/count_patches.py
uv run --project pilot/tools python pilot/tools/fetch_modrinth.py
$lib = "pilot\.cache\forge-server\libraries"
$cp = "$lib\org\ow2\asm\asm\9.9.1\asm-9.9.1.jar;$lib\org\ow2\asm\asm-tree\9.9.1\asm-tree-9.9.1.jar;$lib\org\ow2\asm\asm-commons\9.9.1\asm-commons-9.9.1.jar;$lib\org\ow2\asm\asm-analysis\9.9.1\asm-analysis-9.9.1.jar;$lib\org\ow2\asm\asm-util\9.9.1\asm-util-9.9.1.jar;$lib\com\google\code\gson\gson\2.10.1\gson-2.10.1.jar"
& "$env:JAVA_HOME\bin\javac.exe" -encoding UTF-8 -cp $cp -d pilot/analyzer/build pilot/analyzer/PilotAnalyzer.java
& "$env:JAVA_HOME\bin\java.exe" -Xmx2G "-Dfile.encoding=UTF-8" -cp "pilot/analyzer/build;$cp" PilotAnalyzer

# 第二部分：一条命令重跑真 Forge 与 Fabric 替换(GT/preApply)/插入全部 S1-S5
uv run --project pilot/tools python pilot/run_pilot_part2.py

# 若修改实验源码需重编译：
#   Forge Oracle：编译运行 pilot/forge-oracle/BuildForgeOracle.java
#   Fabric Pilot：cd pilot/fabric-pilot; .\gradlew.bat --no-daemon build

# 第三部分：Fabric API + 重叠最多 10 个非渲染模组同跑
uv run --project pilot/tools python pilot/tools/run_part3.py

# 第四部分：无头服务器 5 次启动/内存/并发基准与手写行数统计
uv run --project pilot/tools python pilot/tools/bench_servers.py
uv run --project pilot/tools python pilot/tools/count_handwritten_loc.py
```
