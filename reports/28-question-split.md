# 任务 28 报告：拆题脚本和题目清单

## 1. 结论与重跑方式

- 目标版本：Minecraft `1.20.1`，Forge `47.4.32`（`userdev` 662 个 `.java.patch` 文件、1,938 个 hunk）。
- 拆题结果：共识别 1,505 个被 Forge 改动的原版外层方法（含归并进外层方法的 1,217 个 lambda、合成桥接方法与匿名/局部内部类成员），按 D7 合并后生成 **1,211 道题**（`verifier/split/questions.json`，4,453,067 字节，SHA-256 `c08a0c030db0b0aaef6da437a2c666da416f5d5ae92ea3d842b0269df6f8326e`）。
- 改动与冲突核对：2,737 个补丁编辑块拆分为 2,074 个题目编辑块（连同结构牵连与字节码交叉检查共 2,120 条题目原子改动）与 663 个非题目结构编辑块（D7 补充二的新增类 8、改父类 5、新增接口 80 类、新增字段 256、新增方法 724、AT 457 条，以及 D17 的 4 个 coremod、12 个扩展枚举、7 个 `@ObjectHolder` 类、5 个 `CapabilityToken` 子类）。`patches/conflicts.json` 的 136 个生效冲突方法全部落入 115 道 `conflict` 题，其余 1,096 道为 `replace` 题；客户端题 328 道、通用题 875 道、跨端合并题 8 道。
- 过关条件验证（GitHub Actions `28-question-split.yml` 运行 `52700420887`、`52701115961`；`fast.yml` 运行 `52700420786`、`52701115925` 全部通过）：
  1. 独立核对脚本 `tools/verify_question_split.py` 仅使用 Python 标准库自写 `.class` 与 `.java.patch` 解析器，不导入任何拆题脚本代码：核实 2,120 条题目改动每处恰好属于一道题，108 条题目依赖边构成有向无环图（0 环）。
  2. 连续两次运行 `tools/split_questions.py` 输出逐字节相同（`cmp -s` 退出码 0），提交后的 `verifier/split/questions.json` 与远程重新生成结果亦逐字节相同。
  3. 难度三档题数：易 **680** 道、中 **446** 道、难 **85** 道；随机种子 `28` 各抽 10 道样例见第 4 节。
- 重跑命令：
  - 生成清单：`uv run --project tools python tools/split_questions.py --out-dir verifier/split`
  - 独立核对：`uv run --project tools python tools/verify_question_split.py --split-file verifier/split/questions.json --samples-seed 28`
  - 远程触发：`gh workflow run 28-question-split.yml --ref task/28`

## 2. D7 合并后每道题含几个方法的分布与超 8 方法题目诊断

| 每题方法数 | 1 | 2 | 3 | 4 | 5 | 6 | 7 | 8 | 9 | 14 | 35 | 43 | 合计 |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| 题数 | 1095 | 72 | 26 | 4 | 2 | 4 | 1 | 2 | 1 | 2 | 1 | 1 | 1211 |

清单仍按现行 D7 生成。超过 8 个方法的题共 **5 道**，连接符号如下：
- `Q0121`（9 方法，1 类 `CreativeModeInventoryScreen`，`replace`）：共用新增字段 `CreativeModeInventoryScreen.currentPage`、`pages` 及新增方法 `CreativeModeTab#getTabsImage()`。
- `Q0850`（14 方法，5 类 `AbstractMinecart`/`MinecartItem`/`BaseRailBlock`/`PoweredRailBlock`/`RailState`，`replace`）：共用新增字段 `RailState.canMakeSlopes` 及新增方法 `AbstractMinecart#getCollisionHandler()`、`BaseRailBlock#getRailDirection(...)`、`PoweredRailBlock#isActivatorRail()`。
- `Q1001`（14 方法，3 类 `Level`/`Block`/`LevelChunk`，`conflict`）：共用改父类 `Level -> CapabilityProvider` 及新增字段 `Level.captureBlockSnapshots`、`capturedBlockSnapshots`、`restoringBlockSnapshots`、`freshBlockEntities`、`pendingFreshBlockEntities`。
- `Q0202`（35 方法，9 类 `ItemStack`/`BlockBehaviour` 等，`conflict`）：共用改父类 `ItemStack -> CapabilityProvider`、新增字段 `ItemStack.delegate`、`BlockBehaviour.lootTableSupplier`、`BlockBehaviour$Properties.lootTableSupplier`，以及跨类调用的新增方法 `Holder#get()`、`ItemStack#<init>(ItemLike,int,CompoundTag)`、`Rarity#getStyleModifier()`。
- `Q0159`（43 方法，7 类 `Entity`/`LivingEntity`/`ItemEntity`/`ServerPlayer`/`LocalPlayer`/`ClientLevel`/`ServerLevel`，`conflict`）：共用改父类 `Entity -> CapabilityProvider`、新增字段 `Entity.{canUpdate,forgeFluidTypeHeight,forgeFluidTypeOnEyes,persistentData}`、`ItemEntity.lifespan`，以及新增方法 `Entity#{canUpdate,captureDrops,changeDimension,getFluidTypeHeight,getMaxHeightFluidType,isInFluidType}`、`BlockParticleOption#setPos`。
- 对比题数（供审阅者评估是否改 D7）：若只按「写入和读取同一个新增字段」合并（共 74 个同时具备读写方的字段），总题数为 **1,404 道**（若计入经由新增 getter/setter 一跳读写同一新增字段，则为 **1,274 道**）。

## 3. 难度三档规则与题数

- **易（680 道）**：`landing == replace`，`side == common`，`method_count == 1`，`change_count <= 2`，增删总行数 `<= 15`，且无改父类、改原版字段类型或渲染模组冲突。
- **中（446 道）**：其余未达「难」阈值的 `replace` 题（客户端方法、2–3 个方法、3–5 处改动、16–60 行增删或仅 `render_only` 冲突）；或简单 `conflict` 题（1 个冲突方法、总方法 `<= 2`、增删 `<= 30` 行，且无改父类、改字段类型、`<init>` 冲突或 D3 渲染冲突）。
- **难（85 道）**：`replace` 题满足 `method_count >= 4`、`change_count >= 6`、增删 `> 60` 行或涉及改父类/改字段类型；或 `conflict` 题满足冲突方法 `>= 2`、总方法 `>= 3`、增删 `> 30` 行、改父类、改字段类型、`<init>` 冲突或 D3 渲染冲突。

## 4. 各档随机 10 道样例（`--samples-seed 28`）

### 易档随机 10 道
| 编号 | 主类 | 主方法（SRG） | 方法数 | 改动数 | 端 | 落地 | 依赖 |
|---|---|---|---|---|---|---|---|
| `Q0475` | `MinecraftServer` | `reloadResources (m_129861_)` | 1 | 1 | common | replace | `Q0486,Q0488,Q0570,Q0577` |
| `Q0499` | `ChunkMap` | `scheduleUnload (m_140181_)` | 1 | 1 | common | replace | 无 |
| `Q1046` | `ConcretePowderBlock` | `updateShape (m_7417_)` | 1 | 1 | common | replace | 无 |
| `Q1108` | `VineBlock` | `randomTick (m_213898_)` | 1 | 1 | common | replace | 无 |
| `Q0566` | `Pack$Info` | `compatibility (m_246438_)` | 1 | 1 | common | replace | 无 |
| `Q0627` | `LivingEntity` | `getVisibilityPercent (m_20968_)` | 1 | 1 | common | replace | 无 |
| `Q0503` | `ChunkMap` | `updateChunkTracking (m_183754_)` | 1 | 1 | common | replace | 无 |
| `Q1174` | `FlowingFluid` | `getNewLiquid (m_76035_)` | 1 | 2 | common | replace | 无 |
| `Q0929` | `Item` | `getUseDuration (m_8105_)` | 1 | 1 | common | replace | 无 |
| `Q0870` | `FoodProperties$Builder` | `build (m_38767_)` | 1 | 1 | common | replace | 无 |

### 中档随机 10 道
| 编号 | 主类 | 主方法（SRG） | 方法数 | 改动数 | 端 | 落地 | 依赖 |
|---|---|---|---|---|---|---|---|
| `Q0139` | `CreateWorldScreen` | `openFresh (m_232896_)` | 2 | 2 | mixed | replace | 无 |
| `Q0141` | `CreateWorldScreen` | `applyNewPackConfig (m_269431_)` | 1 | 1 | client | replace | `Q0995` |
| `Q0101` | `Screen` | `renderDirtBackground (m_280039_)` | 1 | 1 | client | replace | 无 |
| `Q0248` | `SpriteCoordinateExpander` | `normal (m_5601_)` | 1 | 1 | client | replace | 无 |
| `Q0112` | `KeyBindsScreen` | `init (m_7856_)` | 1 | 1 | client | conflict | 无 |
| `Q1127` | `HopperBlockEntity` | `suckInItems (m_155552_)` | 1 | 1 | common | conflict | 无 |
| `Q0095` | `ConnectScreen` | `connect (m_247688_)` | 1 | 1 | client | replace | 无 |
| `Q0463` | `HolderSetCodec` | `<init> (<init>)` | 3 | 4 | common | replace | 无 |
| `Q0128` | `HangingSignEditScreen` | `<init> (<init>)` | 1 | 1 | client | replace | 无 |
| `Q0135` | `PackSelectionModel$EntryBase` | `moveDown (m_7845_)` | 1 | 1 | client | replace | 无 |

### 难档随机 10 道
| 编号 | 主类 | 主方法（SRG） | 方法数 | 改动数 | 端 | 落地 | 依赖 |
|---|---|---|---|---|---|---|---|
| `Q0027` | `KeyMapping` | `setDown (m_7249_)` | 1 | 1 | client | replace | 无 |
| `Q0619` | `LivingEntity` | `<clinit> (<clinit>)` | 2 | 8 | common | replace | 无 |
| `Q0198` | `TerrainParticle` | `<init> (<init>)` | 1 | 1 | client | conflict | 无 |
| `Q0035` | `Minecraft` | `<init> (<init>)` | 1 | 13 | client | conflict | `Q0041` |
| `Q0072` | `BlockColors` | `register (m_92589_)` | 1 | 1 | client | conflict | `Q0068` |
| `Q0620` | `LivingEntity` | `<init> (<init>)` | 1 | 2 | common | replace | 无 |
| `Q0294` | `ItemEntityRenderer` | `render (m_7392_)` | 1 | 6 | client | replace | 无 |
| `Q0080` | `GuiGraphics` | `<init> (<init>)` | 6 | 12 | client | conflict | 无 |
| `Q0159` | `ClientLevel` | `tickNonPassenger (m_104639_)` | 43 | 72 | mixed | conflict | `Q0202,Q1001` |
| `Q0817` | `Player` | `attack (m_5706_)` | 1 | 11 | common | replace | `Q0202` |
