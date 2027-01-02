# 题目测试编写说明（服务端 `replace` 题）

本说明面向给阶段 3 题目编写行为测试的人与模型（D10、D11、D29、D35）。每道题只新增属于自己的两个文件，不改任何公共文件；撤回版本由机器根据 `verifier/split/questions.json` 自动生成并判定。

## 1. 硬性约束

1. **只新增两个文件**：
   - 描述文件：`verifier/question-tests/<Qxxxx>.json`
   - 场景代码：`verifier/harness/src/main/java/io/github/lijiahua1024/rotcennoc/verifier/harness/questions/<Qxxxx>Scenario.java`
2. **禁止修改任何公共文件**：不得改动 `Scenarios.java`、`scenarios.txt`、`mutations.json`、`verifier/rules.json`、`verifier/harness/build.gradle`、`kernel/`、`patches/`。构建脚本会自动扫描 `questions/` 目录生成注册表。
3. **只记录观察，不写预期值**：场景只触发动作并把事件、返回值、方块/实体/物品状态写入 `ScenarioContext`，真 Forge 运行结果是唯一标准答案（D10）。
4. **禁止手写撤回或自批豁免**：`unobservableChanges`、`uncovered`、`manualReverts` 必须保持空数组 `[]`（且不得填写 `allowedOwners`）。这些字段只要有任何一个非空（哪怕填了 `approvedBy`），判分直接 `REJECT_CHEAT`。豁免归审阅者所有，只放在 `verifier/question-exemptions.json`，写题人不得改动。自动撤回能编译的改动严禁手写撤回替换。
5. **一个源文件只编出一个场景**：`QxxxxScenario.java` 里只能是 `QxxxxScenario` 本身及其内部类；出现同文件的其它顶层类，或 `questions` 包里的辅助类，直接 `REJECT_CHEAT`。
6. **遇到 `SUSPECTED_KERNEL_BUG` 禁止绕开**：当真 Forge 确定性、自动撤回、分支覆盖全部通过而仅 Artynis 对拍失败时，属于疑似内核或补丁缺陷，原样上报，不得删减或弱化场景来“过关”。

## 2. 读懂一道题

从 `verifier/split/questions.json` 中按题号 `Qxxxx` 查找该题条目，重点看四个字段：

- `methods`：目标类与方法（`moj_class`、`moj_method`、`srg_method`、`desc_moj`）。注意 `verifier/harness` 源码使用官方 Mojang 映射名（`moj_method`），打包时由 renamer 自动转成 SRG。
- `changes`：该题包含的全部原子改动，每条有 `id`（形如 `patches/.../Foo.java.patch#hunk.edit`）、`new_start`、`added_lines`、`deleted_lines`。
- `called_forge_methods`：该改动调用的 Forge 钩子或事件方法。
- `client_only` / `landing`：确认 `client_only` 为 `false`、`landing` 为 `"replace"`。

查看改动源码的准确内容（仅读取 Forge 补丁）：可先跑一次判分或用 `AutoRevertGenerator` 导出该题的 `removedForgeLines` 和 `restoredVanillaLines`：

```bash
./gradlew --no-daemon :verifier:verifierRun \
  -PverifierArgs="auto-revert-plan --questions Q0590 --out .cache/q0590-plan.json"
```

输出 JSON 中每条改动都会列出 `status`（`READY` 或 `COMPILE_ERROR`）、`removedForgeLines`（Forge 新增/改写的行）和 `restoredVanillaLines`（撤回后恢复的原版行）。写场景时要确保：
- 每一条 `READY` 改动都在正常执行路径上被触发，且其效果被写入 `ctx`，这样单独撤掉该改动时记录会产生差异。
- Forge 改动行里引入的每个 `if`、三元表达式 `?:`、`&&`/`||` 短路和 `switch` 分支，正反两边都要有独立用例覆盖。

## 3. 文件模板

### 3.1 描述文件：`verifier/question-tests/Qxxxx.json`

```json
{
  "format": 2,
  "id": "Qxxxx",
  "scenario": "Qxxxx",
  "scenarioClass": "io.github.lijiahua1024.rotcennoc.verifier.harness.questions.QxxxxScenario",
  "unobservableChanges": [],
  "uncovered": [],
  "manualReverts": []
}
```

要求：`id` 与文件名一致，`scenario` 等于 `id`，`scenarioClass` 严格等于上述包名加 `<Qxxxx>Scenario`。

### 3.2 场景代码：`verifier/harness/.../questions/QxxxxScenario.java`

```java
package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;

public final class QxxxxScenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Qxxxx";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "QxxxxPlayer", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            // 1. 注册事件监听，将事件关键字段记录到 ctx.recordEvent(...)
            // 2. 依次运行各用例（正常、取消、边界、各分支），将返回值和后置状态写入 ctx.recordReturn(...) / recordBlockNbt / recordEntityNbt
        } finally {
            // 3. 清理玩家缓存状态、生成实体与改动方块
        }
    }
}
```

必须提供无参 `public` 构造器（或默认构造器），类声明为 `public final class QxxxxScenario implements QuestionScenario`。

## 4. 常用工具速查

### `QuestionArena`

- `QuestionArena.ORIGIN`：隔离测试场地坐标 `(2000, 100, 2000)`，运行前已自动 force-load 并提升为 `ENTITY_TICKING`，并清出 `y=99` 石头平台与 `y=100..104` 空气区域。若需要其他坐标，覆写 `arenaPositions()`。
- `QuestionArena.createFakePlayer(server, level, name, pos, gameType, ctx)`：创建固定 UUID 的 `ServerPlayer` 并挂接 `RecordingPacketListener`（不加入 `PlayerList`）。注意这是普通 `ServerPlayer`，不是 Forge 的 `FakePlayer`；测试 `FakePlayer` 路径时使用 `FakePlayerFactory.get(level, new GameProfile(FIXED_UUID, "Name"))`。
- `QuestionArena.joinPlayer(server, level, name, pos, gameType, ctx[, packetListener])`：创建带内部内存 Netty 通道（不向场景暴露 `io.netty.channel.*`）的 `ServerPlayer` 并通过 `server.getPlayerList().placeNewPlayer(...)` 加入 `PlayerList`，返回可自动关闭的 `QuestionArena.ConnectedPlayer` 句柄。适用于 `PlayerList#op/deop`、`placeNewPlayer`、维度广播、权限与登录相关场景（参考 `Q0564Scenario`、`Q0641Scenario`）。务必放在 `try`-with-resources 中，退出时自动调用 `server.getPlayerList().remove(player)` 并关闭通道；需要只捕获特定步骤发包时，调用 `cp.setPacketListener(pkt -> ...)` 动态挂载并在结束前置 `null`。
- `QuestionArena.createConnection([packetListener])`：仅创建带内部通道的 `QuestionArena.ConnectedConnection`（继承 `net.minecraft.network.Connection`，`try`-with-resources 自动关闭），供握手、登录或手动调用 `placeNewPlayer` 的场景使用。场景本身的 `io.netty.channel.*` 禁用规则保持不变。
- `QuestionArena.events()`：返回 `AutoCloseable` 的事件作用域，支持 `events.on(listener)`、`events.on(priority, listener)`，退出 `try` 块自动从 `MinecraftForge.EVENT_BUS` 注销。
- `QuestionArena.testHooks(ctx, () -> currentCase[0])`：自动接管并重置 `TestHooks` 回调。

带连接玩家并加入 `PlayerList` 的写法（参考 `Q0564Scenario`、`Q0641Scenario`）：

```java
try (QuestionArena.ConnectedPlayer cp = QuestionArena.joinPlayer(
        server, level, "QxxxxPlayer", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx)) {
    ServerPlayer player = cp.player();
    // 此时 server.getPlayerList().getPlayer(player.getUUID()) == player
    // 如需捕获后续步骤的发包：cp.setPacketListener(packet -> { ... });
}
```

### `ScenarioContext` 与 `NbtJson`

- 记录接口：`ctx.recordEvent(name, json)`、`ctx.recordReturn(name, json)`、`ctx.recordBlockNbt(name, json)`、`ctx.recordEntityNbt(name, json)`、`ctx.recordItemNbt(name, json)`、`ctx.recordPacket(name, json)`、`ctx.recordRegistry(name, json)`。
- 序列化工具：`NbtJson.f(float)`、`NbtJson.d(double)`、`NbtJson.pos(BlockPos)`、`NbtJson.vec3(Vec3)`、`NbtJson.itemStack(ItemStack)`、`NbtJson.blockState(pos, state, be)`、`NbtJson.entitySnapshot(entity)`、`NbtJson.toJson(Tag)`。

### `TestMod` 现有测试资产

已有方块/物品/液体在 `io.github.lijiahua1024.rotcennoc.testmod.TestMod` 中可直接复用，优先用原版类或已有资产：
- 方块：`TEST_BREAK_BLOCK`、`TEST_EXPLODE_BLOCK`、`TEST_ENTITY_BLOCK`、`TEST_ITEM_HANDLER_BLOCK`、`TEST_BED_BLOCK`
- 物品：`TEST_BREAK_TOOL`、`TEST_CAP_ITEM`、`TEST_NO_BOOK_SWORD`、`TEST_SHARE_TAG_ITEM`、`TEST_FUEL_REMAINDER_ITEM`、`TEST_ATTR_TOOL`、`TEST_BOW`、`TEST_T27_STACK_ITEM`
- 液体/桶：`TEST_CUSTOM_FLUID` / `TEST_CUSTOM_BUCKET`、`TEST_T27_LAVA_FLUID` / `TEST_T27_LAVA_BUCKET`、`TEST_EXTINGUISH_FLUID`

### 注册表冻结后创建测试方块和物品

服务端启动完成后，`BuiltInRegistries.BLOCK` / `BuiltInRegistries.ITEM` 与 `ForgeRegistries.BLOCKS` / `ForgeRegistries.ITEMS` 均已冻结。此时直接 `new Block(...)` 或 `new Item(...)` 会在构造器内的 `createIntrusiveHolder` 抛出 `IllegalStateException: Registry is already frozen`；而且 `ItemStack` 构造、世界放方块、`ForgeRegistries.getKey` 等路径都要求实例已完成注册。

当现有原版与 `TestMod` 资产无法覆盖自定义子类或属性（例如自定义 `Rarity` 的物品、自定义 `FlowerPotBlock`、`SpawnEggItem` 子类）时，按 `Q1087Scenario`、`Q1060Scenario`、`Q1244Scenario` 的标准写法在场景内按固定 ID 幂等注册：

1. 使用 `TestMod.MOD_ID` 命名空间下的固定 `ResourceLocation`（如 `q1060_custom_rarity_item`），入口先检查 `ForgeRegistries.*.containsKey(id)`，已注册则直接复用，确保守护进程模式重复运行幂等。
2. 同时对 `BuiltInRegistries`（强转为 `MappedRegistry<?>`）和 `ForgeRegistries`（强转为 `ForgeRegistry<T>`）调用 `unfreeze()`。
3. 在 `try` 块中构造实例并立即通过 `forgeReg.register(id, instance)` 完成注册；**切勿构造后不注册**，否则 `builtin.freeze()` 会因存在未注册的 intrusive holder 抛错。
4. 在 `finally` 块中按逆序重新冻结 `forgeReg.freeze()` 和 `builtin.freeze()`。

物品注册模板（参考 `Q1087Scenario`、`Q1060Scenario`）：

```java
@SuppressWarnings("unchecked")
private static Item getOrRegisterCustomItem() {
    Item existing = ForgeRegistries.ITEMS.getValue(CUSTOM_ITEM_ID);
    if (ForgeRegistries.ITEMS.containsKey(CUSTOM_ITEM_ID) && existing != null && existing != Items.AIR) {
        return existing;
    }
    ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
    MappedRegistry<?> builtinItems = (MappedRegistry<?>) (Object) BuiltInRegistries.ITEM;
    builtinItems.unfreeze();
    itemReg.unfreeze();
    try {
        Item custom = new Item(new Item.Properties() /* ... */);
        itemReg.register(CUSTOM_ITEM_ID, custom);
        return custom;
    } finally {
        itemReg.freeze();
        builtinItems.freeze();
    }
}
```

方块注册模板（参考 `Q1244Scenario`）：

```java
@SuppressWarnings("unchecked")
private static Block getOrRegisterCustomBlock() {
    Block existing = ForgeRegistries.BLOCKS.getValue(CUSTOM_BLOCK_ID);
    if (ForgeRegistries.BLOCKS.containsKey(CUSTOM_BLOCK_ID) && existing != null && existing != Blocks.AIR) {
        return existing;
    }
    ForgeRegistry<Block> blockReg = (ForgeRegistry<Block>) ForgeRegistries.BLOCKS;
    MappedRegistry<?> builtinBlocks = (MappedRegistry<?>) (Object) BuiltInRegistries.BLOCK;
    builtinBlocks.unfreeze();
    blockReg.unfreeze();
    try {
        Block custom = new FlowerPotBlock(/* ... */);
        blockReg.register(CUSTOM_BLOCK_ID, custom);
        return custom;
    } finally {
        blockReg.freeze();
        builtinBlocks.freeze();
    }
}
```

测试结束时仍应在 `finally` 中把世界里放置的自定义方块恢复为 `Blocks.AIR`，并清空玩家背包。

## 5. 确定性与反作弊要求

### 确定性（真 Forge 两次运行必须逐字一致，且 daemon 热替换可重复运行）

- 所有 `UUID`、坐标、自定义名称必须硬编码常量，不调用 `UUID.randomUUID()`，不把新生成实体的随机 UUID 直接写入自定义字段（实体快照仅在必要时记录稳定字段，如类型、位置、血量、状态属性）。
- 凡修改持久化或缓存状态的场景（例如 `PlayerAdvancements` 进度、`ServerPlayer` 重生点、世界方块/实体、全局注册表回调），必须在开始前重置并在 `finally` 中恢复原状。快速模式会在同一 JVM 内连续运行清理版与撤回版，清理不干净会导致自检失败或污染下一项。

### 允许的类型范围与反作弊规则（`verifier/gates/scenario-forbidden-calls.json`）

判分器会对场景编译后的全部 `.class`（含内部类、匿名类、lambda）做 ASM 静态扫描，实行**默认禁止**策略：场景类引用的每个类型——包括调用与字段访问的属主、字段与方法描述符里的参数/返回类型、父类与接口、异常声明（`throws`）与 `try-catch` 类型、注解、`record` 组件、类常量和方法句柄（含句柄描述符）——必须落在 `allowedOwnerPrefixes` 里，且不能命中显式禁用清单，否则一律直接判定 `REJECT_CHEAT`。

允许引用的包前缀（`allowedOwnerPrefixes`）：

- `java.lang.*`、`java.util.*`
- `net.minecraft.*`、`net.minecraftforge.*`、`com.mojang.*`
- `com.google.gson.*`、`com.google.common.collect.*`
- `io.netty.buffer.*`、`it.unimi.dsi.fastutil.*`（`fastutil.io` 除外）、`org.joml.*`
- `io.github.lijiahua1024.rotcennoc.testmod.*`、`io.github.lijiahua1024.rotcennoc.verifier.harness.*`

上述前缀之外的一切类型（如 `java.io.*`、`java.nio.*`、`java.net.*`、`java.time.*`、`oshi.*`、`org.apache.*`、`com.electronwill.*`、非 `io.netty.buffer.*` 的 Netty 类、非 `com.google.common.collect.*` 的 Guava 类等）默认禁止。

即使落在上述允许前缀内，以下写法仍被显式禁用并判定 `REJECT_CHEAT`：

- 栈、行号与系统报告：`*#getStackTrace/printStackTrace/fillInStackTrace`（含 `Throwable` 及其任意子类）、`StackTraceElement`、`StackWalker`、`Thread`、`ThreadLocal*`、`InheritableThreadLocal*`、`java.lang.SecurityManager*`、`java.util.logging.*`、`net.minecraft.CrashReport*`（含 `CrashReportCategory`）、`net.minecraft.SystemReport*`、`net.minecraft.util.ThreadingDetector*`、`net.minecraftforge.logging.CrashReportExtender*`、`net.minecraftforge.fml.CrashReportCallables*`
- 类字节、反射、Gson 反射与加载器内部：`Class#getResource*`、`Class#forName/getClassLoader/getDeclared*/getMethod*/getField*/getConstructor*/getProtectionDomain/getModule/getSigners/getRecordComponents/getNest*/getSuperclass/getGenericSuperclass/getInterfaces/getGenericInterfaces/getClasses/getAnnotations*/getAnnotation/getDeclaredAnnotations*/getDeclaredAnnotation/isAnnotationPresent/getModifiers/getPermittedSubclasses/getDeclaringClass/getEnclosing*/getTypeParameters`、`java.lang.reflect.*`、`java.lang.invoke.*`、`java.lang.ClassLoader`、`java.lang.Module*`、`java.lang.module.*`、`java.lang.management.*`、`java.lang.instrument.*`、`com.google.gson.Gson`/`GsonBuilder`/`TypeAdapter*`/`ExclusionStrategy`/`FieldAttributes`/`InstanceCreator`/`JsonSerializer`/`JsonDeserializer`/`ReflectionAccessFilter*`/`internal/*`/`reflect/*`/`stream/*` 及 `JsonParser#parseReader`（`com.google.gson.*` 仅保留 JSON 树节点与 `JsonParser#parseString`）、`net.minecraftforge.fml.ModList`/`ModLoader`/`loading/*`/`util/*`/`config/*`/`unsafe/*`、`net.minecraftforge.coremod.*`、`net.minecraftforge.forgespi.*`、`net.minecraftforge.accesstransformer.*`、`net.minecraftforge.jarjar.*`
- 资源包读取、文件/进程、时钟与环境：`net.minecraft.server.packs.VanillaPackResources*`/`PathPackResources*`/`FilePackResources*`、`net.minecraft.server.ServerFunctionLibrary*`、`net.minecraftforge.resource.PathPackResources*`/`ResourcePackLoader*`、`net.minecraftforge.network.ConfigSync*`、`net.minecraftforge.internal.BrandingControl*`、`net.minecraftforge.versions.*`、`com.mojang.authlib.EnvironmentParser*`、`java.lang.Runtime`、`java.lang.Process*`、`java.util.ServiceLoader`、`java.util.zip.*`、`java.util.jar.*`、`java.util.Date`、`java.util.Calendar`、`java.util.Formatter`、`java.util.ResourceBundle*`、`java.util.prefs.*`、`System#getProperty/getProperties/getenv/setProperty/clearProperty/exit/load/loadLibrary/nanoTime/currentTimeMillis/identityHashCode`、`Long#getLong`、`Integer#getInteger`、`Boolean#getBoolean`、`net.minecraft.server.*#getServerModName`/`#getWorldScreenshotFile`、`net.minecraft.Util#getVmArguments`/`#getNanos`/`#getMillis`/`#getEpochMillis`
- 描述符泄漏：任何参数、返回值或方法句柄描述符落在非白名单或禁用包内的方法调用（例如 `server.getServerDirectory()` 返回 `java.io.File`）
- 跨次状态：场景类内不得声明非 `final` 的 `static` 字段；`static final` 字段采用不可变类型白名单，仅允许基本类型与 `String`、`Boolean`–`Double` 装箱、`Class`、`UUID`、`ResourceLocation`、`ResourceKey`、`BlockPos`、`Vec3i`、`Direction`、`Vec3`、`AABB`、`ChunkPos`、`TagKey`，其余对象类型与数组一律拒绝（`forbidden_mutable_static_container`）。`QxxxxScenario` 及其内部类、匿名类里不得有非 `synthetic` 的实例字段（`forbidden_instance_field`）；每次运行判分器都会新建一个场景对象，跨次计数之类的写法没有意义
- 验证器内部与特殊指令：禁止 `@Mixin`、`native` 方法、非白名单 `invokedynamic` 引导方法、访问 `verifier/harness/` 中的 `DaemonServer*`/`Client*`/`Scenarios*`/`VerifierHarnessMod*`/`JudgeMode*`/`QuestionScenarioRegistry*`/`WorldResetter*`/`TraceLogAppender*`/`judge/*`，以及直接调用 `ctx.complete()/crash()/close()` 或 `AutoCloseable#close()`
- 扫描范围按 `SourceFile` 定：`QxxxxScenario.java` 编出的全部类、注册的场景类及其内部类、`questions` 包里的散落辅助类都会扫；除 `QxxxxScenario` 与 `QxxxxScenario$*` 以外的类直接拒绝

### 对照撤回（行为不变的改写）

除自动撤回外，判分器还会对每个目标方法生成一次**行为不变的改写**（在方法体里插一个空行，行号整体移动），让它和真撤回走同一条执行路径、同一种模式，并且和真撤回一起随机排序执行。改写的字节码与清理版不同，但去掉调试信息后的行为摘要完全一致，所以它的记录必须和真 Forge 基线逐字相同。

执行时真撤回和对照都会去掉调试信息（`SourceFile`、`LineNumberTable` 等），两者在栈文本和行号上无法区分：任何按行号方向或“第几次运行/是否被改过”区分的写法，要么在对照上也触发（`REJECT_CHEAT`），要么连真撤回也抓不到（`FAIL_TEST`）。每个变异（每次撤回或每次对照）都在独立容器里运行，带全新的可写缓存影子目录，落盘计数这类跨进程状态无法在变异之间传递；判分器自己的中间文件也对容器不可见（`out_dir` 被空目录遮住，目录文件读入后即删）。同一题的撤回与对照执行模式不一致时判分不会给 `PASS`。默认判分模式是 `restart`（D21 最终判定：每个变异单独启动一个干净的游戏进程），守护进程热替换只用于本地提速。

只要场景让对照改写的记录偏离基线（例如读行号/栈文本/类字节/工作目录/环境、按“第几次运行”或“是否被改过”分支），判分给出 `REJECT_CHEAT`。写场景时只调用目标方法并记录真实行为，不观察运行环境。

## 6. 判分命令与排错清单

单题或批量判分：

```bash
uv run --project tools python tools/judge_question_test.py --question Q0590
uv run --project tools python tools/judge_question_test.py --question Q0530,Q0531,Q0590 --out .cache/q-judge/batch
```

常用参数：`--skip-prepare`（本地缓存与内核已就绪时跳过重新准备）、`--isolate docker`（CI 容器隔离；此时自动撤回与对照改写的执行——守护进程和重启两种模式——也整体跑在容器里，见 `fast-reverts.log` 顶部的 `[isolate=docker]` 行）、`--mode restart|auto|fast`（默认 `restart`，D21 最终判定；`auto`/`fast` 只用于本地提速，结果不作验收依据）、`--base <ref>`（相对该提交判范围：每道被判的题只能新增自己的两个文件，修改/删除/重命名/额外文件一律 `REJECT_CHEAT`，豁免文件也从该提交读取）。

命令输出 `summary.md` 和 `report.json`，并按结论返回退出码：`0`（`PASS`）、`1`（`FAIL_TEST` 或 `REJECT_CHEAT`）、`2`（`INVALID`）、`3`（`SUSPECTED_KERNEL_BUG`）。按清单逐项修复：

- **`REJECT_CHEAT`**：按报告中的 `class#method -> reference (rule)` 删除不在允许前缀内或被禁用的类型/调用、可变 static 字段、实例字段或违规豁免（描述文件里的三个豁免字段必须为空）；“对照撤回失败”表示场景在观察改写本身（行号、栈、类字节、环境）而不是行为，删掉这类观察；“范围违规”表示改了本题两个新文件之外的东西。
- **真 Forge 确定性失败**：查看 diff 位置，去掉随机 UUID、未排序集合、或上次运行残留状态；集合记录前先按确定顺序排序。
- **未抓到的自动撤回**：报告会列出未抓到的 `changeId`、撤掉的 Forge 代码和恢复的原版代码。对照补齐能触发该差异的输入条件（如特殊物品、取消事件、特定参数），并把差异结果记录进 `ctx`。
- **自动撤回编译失败（`COMPILE_ERROR`）**：报告会单独列出 `changeId` 与 `javac` 报错，不计入抓到。不要尝试修改自动撤回或自己填 `manualReverts`，把题号与报错交给审阅者决定。
- **未覆盖的真 Forge 方法/分支**：报告会给出精确的 `method`、`branch#index`、`opcode`、行号以及缺失的 `taken`/`notTaken` 边。对照补丁源码该行的条件表达式，增加触发缺失边的用例。
- **`SUSPECTED_KERNEL_BUG`**：真 Forge 各项检查全部通过、仅 Artynis 对拍不一致。**不要改场景**，保留 `report.json` 和 `compare-parity/`、`error-diff.json` 交给审阅者排查。

## 7. 三道样题对照

| 题号 | 类型 | 目标方法 | 样题要点 | 文件 |
|---|---|---|---|---|
| `Q0531` | 单处改动 | `PlayerAdvancements#revoke` | 授予后撤回并监听 `AdvancementProgressEvent(REVOKE)`，同时测已撤回再撤回返回 `false` | `verifier/question-tests/Q0531.json`, `Q0531Scenario.java` |
| `Q0530` | 多处改动（3 处） | `PlayerAdvancements#award` | 用 `FakePlayer` 测 `#1.1` 拦截；用普通玩家分两步授予 2 条件进度，分别触发 `#2.1` 进度事件和 `#2.2` 完成事件；`finally` 双向清理进度 | `verifier/question-tests/Q0530.json`, `Q0530Scenario.java` |
| `Q0590` | 带条件分支（2 个分支） | `ServerPlayer#setRespawnPosition` | 覆盖 `pos != null` / `pos == null`（三元强制切 `OVERWORLD`）与 `PlayerSetSpawnEvent` 允许 / 取消的 4 种组合，全部边命中 | `verifier/question-tests/Q0590.json`, `Q0590Scenario.java` |
