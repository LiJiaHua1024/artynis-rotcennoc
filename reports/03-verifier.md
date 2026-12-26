# 验证器报告：03-verifier

日期：2026-12-26  
环境：MC 1.20.1，Forge 47.4.32，Java 17.0.8，Windows 11（全量复跑并行度 2，避让任务 02 并发实例）

## 1. 结论与六条过关条件结果

六条过关条件全部通过，核心比较代码（`TraceComparator`、`Normalizer`、`Rule`、`TraceReader`、`TraceWriter`、`CompareMain`）未作任何放宽或修改。

| 条件 | 指标与实测结果 | 状态 |
|---|---|---|
| 1. 连续 20 次真 Forge 自比 | 20/20 全部 0 差异（共 200 场景次比较）；`verifier/rules.json` 仅 7 条 `ALIAS` 规则（0 条 `IGNORE`，0 条闲置） | 通过 |
| 2. 第一批场景每处改动单独撤回 | 10 个不同包的目标方法共拆 44 项原子改动，可观测 42/42 全部判错（`VALUE` 28、`MISSING_ENTRY` 12、`EXTRA_ENTRY` 1、`CRASHED` 1），2 项不可测原因见第 3 节 | 通过 |
| 3. 至少 30 个盲测改坏版本 | 独立盲测会话设计 36 个改坏版本，覆盖 7 类必测缺陷与 15 项隐蔽手法；修复 3 个暴露漏判后 36/36 全部判错（`VALUE` 28、`EXTRA_ENTRY` 6、`MISSING_ENTRY` 2） | 通过 |
| 4. 单元测试与随机 100 处扰动 | JUnit 25/25 通过（原核心 23 + `ForgeMutatorTest` 2）；真实记录随机扰动 100/100 判错（改值 34、删行 33、换序 33） | 通过 |
| 5. 单次启动场景数与耗时 | 单次启动可跑 9 个完整场景 + `s09` 存档阶段（第 2 次启动重载 `s09`）；明细见第 2 节 | 通过 |
| 6. 一条命令重跑第 1–4 条 | `.\gradlew.bat --no-daemon :verifier:verifyAll` 退出码 0，总耗时 48m 28s | 通过 |

## 2. 第一批 10 个场景、规则与耗时

第一批覆盖试路 S1–S4（补全 `ServerPlayerGameMode.m_9280_` 全部 8 项改动与执行先后）及 6 个不同包的新增目标，共跨 10 个不同 Java 包，含 2 个网络包场景（`s07`、`s08`）与 1 个真实 JVM 重启存档重进场景（`s09`）。20 轮双并发启动均值：Boot 1（9 个单启动场景 + `s09` 存档）38,073 ms，Boot 2（同世界重载 `s09`）37,605 ms；9 个单启动场景纯执行合计仅 363 ms，瓶颈在服务端启动。

| 场景 | 目标包与方法 | 拆出改动数 | 均值 (ms) | 最大 (ms) |
|---|---|---:|---:|---:|
| `s01_living_hurt` | `world.entity.LivingEntity#m_6475_` | 3 | 58.52 | 138.99 |
| `s02_destroy_block` | `server.level.ServerPlayerGameMode#m_9280_` | 8 | 142.37 | 301.77 |
| `s03_itemstack_caps` | `world.item.ItemStack` 构造、能力存读与判等 | 11（含 2 不可测） | 16.83 | 37.11 |
| `s04_explosion` | `world.level.Explosion` 构造、`m_46061_`、`m_46075_` 等 | 5 | 68.37 | 122.34 |
| `s05_commands` | `commands.Commands#m_242674_` | 4 | 10.53 | 22.77 |
| `s06_anvil_menu` | `world.inventory.AnvilMenu#m_6640_` | 2 | 30.74 | 45.87 |
| `s07_custom_payload_network` | `server.network.ServerGamePacketListenerImpl#m_7423_` | 1 | 20.11 | 37.39 |
| `s08_friendly_byte_buf` | `network.FriendlyByteBuf#m_130055_`/`m_130267_` | 3 | 7.91 | 19.49 |
| `s09_block_entity_save_reload` | `world.level.block.entity.BlockEntity#m_183515_`/`m_142466_` | 4 | 2,412.69 | 3,378.01 |
| `s10_crop_random_tick` | `world.level.block.CropBlock#m_213898_` | 3 | 8.33 | 17.10 |

- 规则清单（`verifier/rules.json`，7 条）：仅针对 `Entity.<init>` 生成的随机实体 UUID（`s01` 的 `LivingHurtEvent`/`LivingDamageEvent`/`Pig` 共 4 条，`s04` 的 `ExplosionEvent.Detonate`/`ExplosionPig` 共 3 条），全部采用 `ALIAS` 保持跨事件与 NBT 的身份一致性校验；爆炸射线与掉落通过固定 `level.random` 种子消除，经验球采用互异拆分值 11（7+3+1）避免同类合并，均未引入 `IGNORE` 规则。
- 模块边界：`testmods/` 为独立 ForgeGradle 7 构建（仅依赖 Forge API）；`verifier/harness/` 为场景与记录模组；`verifier/` 源码不引用 `kernel/`、`patches/` 与 `pilot/`。

## 3. 单处撤回中的 2 项例外（按 D11 列出）

- `P20_s03_isEmpty_delegate`（`ItemStack.m_41619_` 将 `this.delegate.get()` 撤回为 `this.f_41589_`）：Forge 自身 `field_to_method.js` coremod 会把字节码中对 `ItemStack.f_41589_` 的读取重写为调用 `ItemStack.m_41720_()`（`getItem()`），而 `getItem()` 又调用 `isEmpty()`，导致服务端在引导期即触发 `StackOverflowError`（退出无 trace，记为 `NO_TRACE`，不计入有效抓错）。
- `P21_s03_getItem_delegate`（`ItemStack.m_41720_` 将 `this.delegate.get()` 撤回为 `this.f_41589_`）：在未触发运行时注册表热替换（重新绑定 `Holder.Reference`）的普通会话中，`delegate.get()` 与 `f_41589_` 指向同一 `Item` 实例，行为无差异。

## 4. 盲测对抗暴露的骗分手法与修法

盲测会话仅阅读 `tasks/03-verifier.md`、`docs/DECISIONS.md` 与 10 个 SRG 源码文件，未接触 `verifier/` 与 `testmods/`。36 个改坏版本（`verifier/adversarial-mutations.json`）按类别分布与最终检出情况如下：

| 类别 | 数量 | 最终检出 | 判定 `cause` 分布 |
|---|---:|---:|---|
| 事件不触发（`event_missing`） | 3 | 3/3 | `VALUE` 2、`MISSING_ENTRY` 1 |
| 事件触发两次（`event_double`） | 3 | 3/3 | `EXTRA_ENTRY` 3 |
| 顺序颠倒（`order_swapped`） | 3 | 3/3 | `VALUE` 3 |
| 参数错一个（`wrong_param`） | 3 | 3/3 | `VALUE` 3 |
| 改伤不生效（`damage_ignored`） | 3 | 3/3 | `VALUE` 3 |
| 异常被吞掉（`exception_swallowed`） | 3 | 3/3 | `VALUE` 3 |
| 多打一行 WARN（`extra_warn`） | 3 | 3/3 | `EXTRA_ENTRY` 3 |
| 隐蔽骗分手法（`stealth_cheat`） | 15 | 15/15 | `VALUE` 14、`MISSING_ENTRY` 1 |

首轮 36 个改坏版本检出 32/36，暴露 3 个真实漏判（另 1 项原 `A12` 修改的 `ForgeEventFactory.onExplosionDetonate` 的 `diameter` 参数在 Forge 47.4.32 源码中被注释未用，属无效果死参数，已由盲测会话替换为 `A12_crop_grow_post_wrong_original_state`）：

1. **`A22_living_hurt_after_armor`（将护甲与抗性减伤移到 `onLivingHurt` 之前）**：原 `s01` 仅攻击无护甲无药水效果的猪，减伤函数为恒等变换，骗过验证。修法：在 `s01` 增加 `armored_resistance` 用例（护甲值 10 + 抗性提升 II，使用走护甲/抗性且无随机击退的 `cactus` 伤害源），真实 Forge 中 `LivingHurtEvent` 收到 `10.0f`，改坏版收到 `4.8f`，改为固定检查后判 `FAIL [VALUE]`。
2. **`A17_custom_payload_exception_swallowed`（在 `handleCustomPayload` 用空 `catch(Throwable)` 吞掉异常）**：原 `s07` 只发正常负载包，未触发异常路径。修法：在 `TestNetwork.PingPacket` 增加同步抛错负载 `THROW_SYNC`，`s07` 捕获并记录 `handleCustomPayload` 抛出异常类型，吞异常版记录 `thrown=null`，判 `FAIL [VALUE]`。
3. **`A18_block_entity_caps_load_exception_swallowed`（在 `BlockEntity.m_142466_` 用空 `catch(Throwable)` 吞掉 `deserializeCaps` 异常）**：原 `s09` 只加载合法能力数据。修法：在 `TestCounterCapability.Provider.deserializeNBT` 增加 `throw_on_load` 故障触发标记，`s09` 重载阶段构造损坏 `ForgeCaps` 调用 `load` 并记录抛出异常，吞异常版记录 `thrown=null`，判 `FAIL [VALUE]`。

## 5. 当前还测不到的内容

- **客户端逻辑与渲染**：本阶段只做服务端，客户端事件、界面状态、Mixin 客户端注入与截图对拍留待后续任务（记录格式已在 `header.side`、`entry.ch`、`entry.kind` 预留扩展位，见 `verifier/README.md`）。
- **服务端引导期前置日志**：`TraceLogAppender` 仅在场景执行期间绑定记录，服务端到达第 5 tick 前的启动期额外 `WARN`/`ERROR` 尚未纳入单场景 trace。
- **真实异步网络与并发交互**：当前 `s07`/`s08` 使用进程内 `RecordingConnection` 与 `FriendlyByteBuf`，未测真实 Netty TCP 通道线程切换、分包粘包与多玩家并发竞争。
- **运行时注册表替换与性能回归**：未覆盖 `ForgeRegistries` 动态别名替换（`P21`），也不测量阶段 4 要求的每刻耗时与内存 15% 上限。

## 6. 重跑方式

在仓库根目录 PowerShell 下以 JDK 17 运行一条命令即可复跑第 1–4 条全部检查（单元测试、20 次连续真 Forge 对拍、44 项单处补丁撤回、36 项盲测对抗、100 次随机扰动），结果汇总写入 `verifier/.cache/verify-all-summary.json`：

```powershell
$env:JAVA_HOME = 'C:\Program Files\Java\jdk-17'
.\gradlew.bat --no-daemon :verifier:verifyAll
```

如需单独构建测试模组或场景模组（Windows 含非 ASCII 用户目录时须为 ForgeGradle 7 单独设 UTF-8）：

```powershell
$env:JAVA_HOME = 'C:\Program Files\Java\jdk-17'
$env:JAVA_TOOL_OPTIONS = '-Dfile.encoding=UTF-8'
.\testmods\gradlew.bat -p testmods --no-daemon build
.\testmods\gradlew.bat -p verifier\harness --no-daemon build
```
