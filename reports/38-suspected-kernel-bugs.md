# 任务 38：写题第 2 到 12 批 8 道疑似内核缺陷排查与修复报告

结论：8 道 `SUSPECTED_KERNEL_BUG` 全部查清。其中 7 道确认为内核缺陷、补丁缺陷或 Fabric API 名单外冲突（按 D23 补充推出：P0 1 项、P1 1 项、P3 5 项），均已修复并在重启容器隔离判分中 `7/7 PASS`（运行 `53277407214`）；其余 1 道（`Q0684`）实测在真 Forge 上同样不稳定，按 D23 判定为不算缺陷，未改代码。

全量回归均已通过且核对原始产物，无新增失败：7 个写题分支原 `PASS` 的 `46/46` 题保持 `PASS` 且 `q/4-08` 解除崩溃污染后原 6 题恢复 `PASS`（运行 `53279024626`）；前 100 模组 `07-mod-loading.yml -f mode=c5` 9/9 组通过、新增失败 0（运行 `53279025191`，对照 `main` 运行 `53069134178`）；`full.yml` 0 错误通过（运行 `53279030843`）；`12-judge-selftest.yml` 25/25 作业通过（运行 `53279034236`）。

## 接手须知

- 分支：`task/38`（从 `origin/main` 提交 `3966c26` 切出；任务期间 `origin/main` 推进了 `2955c12` 与 `6085e6d` 两笔文档提交，合并时仅 `docs/STATUS.md` 需保留两边的表格行）。
- 修改范围：仅改动 `kernel/`、`patches/`、`.github/workflows/38-suspected-kernel-bugs.yml`、`reports/38-suspected-kernel-bugs.md`、`docs/STATUS.md`。未改动 `verifier/`、8 道题的场景与描述文件、`tools/` 或任何冻结接口；`kernel/` 与 `patches/` 中无任何第三方模组 ID、类名或路径判断（D30）。
- 工作流：`.github/workflows/38-suspected-kernel-bugs.yml` 已在最终提交将默认 `PUSH_MODE` 切回 `'none'`，不再在 push 时排队任务作业；手动重跑可通过 `workflow_dispatch` 选择 `diagnose`、`judge-8`、`judge-branches` 或 `mod-evidence`。
- 8 题总览：

| 题号 | 目标类与方法 | 归属 | D23 级别 | 处理 | 判分运行号 |
|---|---|---|---|---|---|
| `Q1106` | `Ingredient#fromNetwork` | Fabric API 名单外冲突（`fabric-recipe-api-v1`） | P0 | 已修（`03c886f`） | `53277407214` / `53279024626`（`PASS`） |
| `Q1006` | `ResultSlot#onTake` / `Recipe#getRemainingItems` | 补丁实现缺陷（`RecipeConflictMixin`） | P3 | 已修（`b8db3f1`） | `53277407214` / `53279024626`（`PASS`） |
| `Q1009` | `ArmorItem#<init>` | Fabric API 名单外冲突（`fabric-item-api-v1`） | P1 | 已修（`41a5371`） | `53277407214` / `53279024626`（`PASS`） |
| `Q0535` | `ReloadableServerResources#loadResources` | Fabric API 名单外冲突（`fabric-resource-conditions-api-v1`） | P3 | 已修（`555fa47`） | `53277407214` / `53279024626`（`PASS`） |
| `Q0461` | `GameTestRegistry#turnMethodIntoTestFunction` | 内核缺陷（`SrgToIntermediaryMapper`） | P3 | 已修（`a768b66`） | `53277407214` / `53279024626`（`PASS`） |
| `Q0462` | `GameTestRegistry#turnMethodIntoConsumer` | 内核缺陷（`PatchEngine` 孤儿 `add` lambda） | P3（同根因波及 `/reload`，见分节） | 已修（`c398321`） | `53277407214` / `53279024626`（`PASS`） |
| `Q0684` | `Entity#setPosRaw` | 场景不稳定（`QuestionArena` 异步区块加载竞态） | 不算缺陷 | 不改代码，提交证据 | `53274831821` / `53279024626`（真 Forge 复现） |
| `Q0698` | `Entity#move` / `EntityFluidBridge` | 补丁实现缺陷（`EntityFluidBridge`） | P3 | 已修（`f63bc43`） | `53277407214` / `53279024626`（`PASS`） |

---

## Q1106：`Ingredient#fromNetwork`

### 原因

属于 Fabric API 名单外冲突（`fabric-recipe-api-v1`）。

Forge 的自定义原料序列化协议在 `Ingredient#toNetwork` 中写入标志位 `-1` 后紧跟 `ResourceLocation`（serializer ID）与负载，并在 `Ingredient#fromNetwork`（`method_8086`）开头调用 `CraftingHelper.getIngredient(id, buf)`。Fabric API 的 `fabric-recipe-api-v1` 同样在 `Ingredient#fromNetwork` 头部注入拦截：读取 `-1` 后直接向 `CustomIngredientSerializer` 注册表查找 ID，查不到即抛出 `IllegalArgumentException`。结果任何 Forge 内置自定义原料（如 `forge:nbt`、`forge:compound`）及 Forge 模组通过 `CraftingHelper.register` 注册的自定义原料，在网络反序列化时全部崩溃，根本走不到 Forge 补丁体。原判分运行 `53244611106` 在启动游戏时直接复现该 `IllegalArgumentException`。

### 级别

按 D23 补充逐问推导：

1. 对照环境（真 Forge）是否也这样？否（真 Forge 正常反序列化）。
2. 能否在标准环境复现？能。任何使用 Forge `IIngredientSerializer` 自定义原料的模组在联机配方同步（`ClientboundUpdateRecipesPacket`）或配方网络反序列化时都会经过 `Ingredient#fromNetwork` 并直接抛异常导致进服断开或崩溃。
   - 已发布模组证据（D22 公开组，提取运行 `53288165926`）：`moonlight`（Modrinth `project_id=twkfQtEc`，SHA-256 前 8 位 `aa30b62e`，`moonlight-1.20-2.16.41-forge.jar`）的 `net.mehvahdjukaar.moonlight.api.resources.recipe.forge.BlockTypeSwapIngredientImpl` 继承 `AbstractIngredient`（`isSimple()` 返回 `false`），在 `init()` 中调用 `CraftingHelper.register`，内部类 `BlockTypeSwapIngredientImpl$1` 实现 `IIngredientSerializer` 并实现网络读写 `write(FriendlyByteBuf, ...)` 与 `parse(FriendlyByteBuf)`（内含递归调用 `Ingredient.m_43940_`）：
     ```text
     net.mehvahdjukaar.moonlight.api.resources.recipe.forge.BlockTypeSwapIngredientImpl#init():
        0: ldc           #206  // String block_type_swap
        2: invokestatic  #212  // Method net/mehvahdjukaar/moonlight/core/Moonlight.res:(Ljava/lang/String;)Lnet/minecraft/resources/ResourceLocation;
        5: getstatic     #149  // Field SERIALIZER:Lnet/minecraftforge/common/crafting/IIngredientSerializer;
        8: invokestatic  #216  // Method net/minecraftforge/common/crafting/CraftingHelper.register:(Lnet/minecraft/resources/ResourceLocation;Lnet/minecraftforge/common/crafting/IIngredientSerializer;)Lnet/minecraftforge/common/crafting/IIngredientSerializer;

     net.mehvahdjukaar.moonlight.api.resources.recipe.forge.BlockTypeSwapIngredientImpl$1#parse(FriendlyByteBuf):
       60: invokestatic  #67   // Method net/minecraft/world/item/crafting/Ingredient.m_43940_:(Lnet/minecraft/network/FriendlyByteBuf;)Lnet/minecraft/world/item/crafting/Ingredient;
     ```
   - 影响为抛出未捕获异常导致崩溃/联机进不去 → **P0**。

### 改了什么

按 D8 与 D31 在 `patches/` 用可叠加注入同时保住两边行为（提交 `03c886f`）：

- `patches/src/main/java/io/github/lijiahua1024/rotcennoc/patches/bridge/ForgeRuntimeBridge.java`：新增 `hasFabricCustomIngredientSerializer(ResourceLocation)`、`hasForgeIngredientSerializer(ResourceLocation)`、`getForgeIngredientFromNetwork(ResourceLocation, FriendlyByteBuf)`（查 `CraftingHelper.ingredients` 与 Fabric `CustomIngredientSerializer.get`）。
- `patches/src/main/java/io/github/lijiahua1024/rotcennoc/patches/mixin/IngredientNetworkConflictMixin.java`：`@Mixin(value = Ingredient.class, priority = 900)` 在 `fromNetwork`（`HEAD`）先 `markReaderIndex()` 预读头标记与 ID；仅当头标记为 `-1`、非 Fabric 已注册自定义原料、且为 Forge 已注册序列化器时，消费头字段并调用 `CraftingHelper.getIngredient` 返回；否则 `resetReaderIndex()` 原样交回 Fabric API 与原版逻辑，两侧互不破坏。
- `patches/src/main/resources/artynis_rotcennoc_patches.mixins.json`：注册 `IngredientNetworkConflictMixin`。

### 运行号

- 原失败运行：`53244611106`
- 公开模组字节码取证：`53287732547`、`53288165926`
- 修复后单独判分：`53277407214`（`Q1106 PASS`，自动撤回 `1/1`，分支 `1/1`，Artynis 对拍 `PASS`）
- `q/3-02` 分支回归：`53279024626`（`10/10 PASS`）

---

## Q1006：`ResultSlot#onTake` / `Recipe#getRemainingItems`

### 原因

属于补丁实现缺陷（`patches/` 下的 `RecipeConflictMixin`）。

`ResultSlot#onTake` 内部调用 `RecipeManager#getRemainingItemsFor`，最终进入 `Recipe#getRemainingItems(C)`。该方法是冲突方法，由 `RecipeConflictMixin`（`priority = 1500`）以 `@Inject(method = "getRemainingItems", at = @At("RETURN"))` 补回 Forge 的 `ItemStack#hasCraftingRemainingItem` / `getCraftingRemainingItem`。原实现在原版循环结束后又写了一遍循环调用 `container.getItem(i)` 来重读槽位物品。在 `Q1006Scenario` 中，测试容器按 `getItem(i)` 调用次数在后续读取时返回空栈，导致 `RecipeConflictMixin` 读到 `ItemStack.EMPTY`，进而没有触发 `getCraftingRemainingItem` 并连带让测试观测到合成玩家未被访问。

### 级别

按 D23 补充逐问推导：

1. 对照环境（真 Forge）是否也这样？否（真 Forge 只在单次循环里对每个槽位调用一次 `container.getItem(i)`）。
2. 能否在标准环境复现？否。原版 `TransientCraftingContainer#getItem(int)` 是幂等读，常规合成表重复读取同一槽位仍返回同一 `ItemStack`，因此已发布模组使用标准合成容器时仍能拿到 Forge 剩余物品。在 38 个 D22 公开组 Forge 模组扫描中（运行 `53274831821`、`53287732547`），`bookshelf-lib`（`uy4Cnpcm`）与 `farmers-delight`（`R2OftAxM`）确实调用了 `getCraftingRemainingItem` / `ForgeHooks.getCraftingPlayer`，但未发现公开模组实现“按调用次数变化返回值”的 `Container#getItem`。按 D23“拿不出证据按否算”，此问为否。
3. 真实玩家做什么会碰到？无明确玩家操作路径，仅定制有状态 `Container` 子类直接调用 `getRemainingItems` 才触发 → **P3**（改动极小，一并修复）。

### 改了什么

提交 `b8db3f1`：

- `patches/src/main/java/io/github/lijiahua1024/rotcennoc/patches/mixin/RecipeConflictMixin.java`：新增 MixinExtras `@WrapOperation` 拦截原版 `getRemainingItems` 循环内的 `Container#getItem(I)` 调用，通过 `@Share("capturedStacks") LocalRef<ItemStack[]>` 缓存当次循环实际读出的 `ItemStack`；`@At("RETURN")` 阶段直接复用缓存数组计算 Forge `getCraftingRemainingItem`，消除多余的 `container.getItem(i)` 调用。

### 运行号

- 原失败运行：`53263028518`
- 公开模组扫描：`53274831821`、`53287732547`
- 修复后单独判分：`53277407214`（`Q1006 PASS`，自动撤回 `2/2`，Artynis 对拍 `PASS`）
- `q/3-08` 分支回归：`53279024626`（`7/7 PASS`）

---

## Q1009：`ArmorItem#<init>`

### 原因

属于 Fabric API 名单外冲突（`fabric-item-api-v1`）。

原版 1.20.1 `ArmorItem#<init>` 只对 `material == ArmorMaterials.NETHERITE` 写入 `Attributes.KNOCKBACK_RESISTANCE`。Forge 补丁（`ArmorItem.java.patch#1.1`）改为只要 `this.knockbackResistance > 0` 就写入该属性修饰器（使用 `ARMOR_MODIFIER_UUID_PER_TYPE.get(type)`）。同时，Fabric API 的 `fabric-item-api-v1 :: ArmorItemMixin#fabric_knockbackResistance` 也在 `ArmorItem#<init>` 中针对非原版 `ArmorMaterials.NETHERITE` 且 `knockbackResistance > 0` 的材料再向 `ImmutableMultimap.Builder` 放入一条完全相同的 `KNOCKBACK_RESISTANCE` 修饰器。

两侧叠加后，任何 `knockbackResistance > 0` 的自定义护甲在构造完成时 `defaultModifiers` 里包含两条同 UUID 的击退抗性修饰器。通过 `javap` 核对 `AttributeMap#m_22148_`（`addTransientAttributeModifiers`，运行 `53274831821`），穿戴时 `AttributeInstance` 按 UUID 去重不会崩溃，但 `Item#getDefaultAttributeModifiers` 返回的 `Multimap` 含 2 条重复项（求和为 `0.5` 而真 Forge 为 `0.25`，客户端物品提示与读取修饰器集合的逻辑均和真 Forge 不一致）。原判分运行 `53266922405` 启动游戏复现了该 `0.5` 对 `0.25` 的差异。

### 级别

按 D23 补充逐问推导：

1. 对照环境（真 Forge）是否也这样？否（真 Forge 仅写入 1 条修饰器）。
2. 能否在标准环境复现？能。任何使用 `knockbackResistance > 0` 的 `ArmorMaterial` 并直接构造 `ArmorItem`（或未覆写 `defaultModifiers`/`getDefaultAttributeModifiers` 的 `ArmorItem` 子类）的已发布 Forge 模组在进入游戏初始化物品时都会触发，导致属性修饰器多映射翻倍与物品提示重复显示（注：排查中曾检出 `l_enders-cataclysm` 的 `Cataclysm_Armor`，但 `javap` 核对发现其构造器自行重建了 `defaultModifiers`，故不作证据引用）。
   - 已发布模组证据 1（D22 公开组，提取运行 `53287732547`、`53288165926`）：`mythic-upgrades`（Modrinth `project_id=ERH7cFoy`，SHA-256 前 8 位 `7ecbd4d2`，`mythicupgrades-forge-1.20.1-5.1.1.jar`）。`net.trique.mythicupgrades.item.MythicArmorMaterials` 在 `<clinit>` 给 `AQUAMARINE`/`CITRINE` 等枚举传入 `knockbackResistance = 0.1f` 并由 `m_6649_()` 返回；`net.trique.mythicupgrades.item.MythicItems.<clinit>` 直接 `new ArmorItem(...)`（无子类覆写）：
     ```text
     net.trique.mythicupgrades.item.MythicArmorMaterials#m_6649_():
        0: aload_0
        1: getfield      #79   // Field knockbackResistance:F
        4: freturn
     net.trique.mythicupgrades.item.MythicArmorMaterials#<clinit>:
       37: ldc           #185  // float 3.0f
       39: ldc           #186  // float 0.1f
       46: invokespecial #203  // Method "<init>":(...FFLjava/util/function/Supplier;)V
       49: putstatic     #160  // Field AQUAMARINE:Lnet/trique/mythicupgrades/item/MythicArmorMaterials;
     net.trique.mythicupgrades.item.MythicItems#<clinit>:
      608: new           #77   // class net/minecraft/world/item/ArmorItem
      612: getstatic     #452  // Field MythicArmorMaterials.AQUAMARINE:...
      615: getstatic     #456  // Field net/minecraft/world/item/ArmorItem$Type.HELMET:...
      625: invokespecial #459  // Method net/minecraft/world/item/ArmorItem."<init>":(Lnet/minecraft/world/item/ArmorMaterial;Lnet/minecraft/world/item/ArmorItem$Type;Lnet/minecraft/world/item/Item$Properties;)V
     ```
   - 已发布模组证据 2（D22 公开组，提取运行 `53287732547`、`53288165926`）：`enderite-cj-edition`（Modrinth `project_id=cKl6bfdo`，SHA-256 前 8 位 `f7f431ea`，`Enderite-CJ-forge-mc1.20.1-1.4.5.jar`）。`craftjakob.enderite.core.util.ModArmorMaterials` 在 `<clinit>` 给 `ENDERITE` 传入 `0.1f`、`GILDED_ENDERITE` 传入 `0.2f` 并由 `m_6649_()` 返回；`craftjakob.enderite.common.item.armor.EnderiteArmorItem` 仅调 `super(ArmorMaterial, Type, Properties)`，不写 `f_40383_` 也不覆写 `m_7167_`。
   - 不崩溃、不坏档，但行为和提示与真 Forge 不一致 → **P1**。

### 改了什么

按 D8 与 D31 在 `patches/` 用可叠加注入兼容两边（提交 `41a5371`）：

- `patches/src/main/java/io/github/lijiahua1024/rotcennoc/patches/mixin/ArmorItemConflictMixin.java`：`@Mixin(value = ArmorItem.class, priority = 1500)` 用 MixinExtras `@WrapOperation` 包装 `ArmorItem#<init>` 中的 `ImmutableMultimap$Builder#build()`，检查生成的 `ImmutableMultimap` 中 `Attributes.KNOCKBACK_RESISTANCE` 条目；仅当存在 2 条及以上共享 `ARMOR_MODIFIER_UUID_PER_TYPE.get(this.type)` 的重复条目时去重为 1 条，保留其余全部属性与第三方模组添加的自定义修饰器。
- `patches/src/main/resources/artynis_rotcennoc_patches.mixins.json`：注册 `ArmorItemConflictMixin`。

### 运行号

- 原失败运行：`53266922405`
- 公开模组字节码取证：`53287732547`、`53288165926`
- 修复后单独判分：`53277407214`（`Q1009 PASS`，自动撤回 `1/1`，分支 `1/1`，Artynis 对拍 `PASS`）
- `q/4-07` 分支回归：`53279024626`（`8/8 PASS`）

---

## Q0535：`ReloadableServerResources#loadResources`

### 原因

属于 Fabric API 名单外冲突（`fabric-resource-conditions-api-v1 :: LootManagerMixin`）。

`javap` 核对（运行 `53274831821`）显示：`DataPackContentsMixin#hookReload` 在 `ReloadableServerResources#loadResources` 入口把 `CURRENT_REGISTRIES` 放进当前线程 `ThreadLocal`；随后 `LootDataManager#reload` 在流里对 3 种 `LootDataType`（`PREDICATE`、`MODIFIER`、`TABLE`）依次调用 `scheduleElementParse`，其中 `LootManagerMixin#load` 把 `CURRENT_REGISTRIES.get()` 存入 `dynamicRegistryManagerMap`，紧接着调用 `CompletableFuture.runAsync(..., backgroundExecutor)`。当 `backgroundExecutor` 是同步执行器（如 `Runnable::run`）时，第 1 个 `LootDataType` 会在 `runAsync` 内部当场同步跑完，尾部的 `LootManagerMixin#runAsyncEnd` 执行 `CURRENT_REGISTRIES.remove()` 清空了当前线程的 `ThreadLocal`；轮到第 2 个 `LootDataType` 时 `LootManagerMixin#load` 存入了 `null`，进入 `LootManagerMixin#runAsync` 触发 `Objects.requireNonNull(null)` 抛出 `NullPointerException`。

启动游戏对照实测（运行 `53277407214`，产物 `q0535_pure_fabric.log`）：在**不装 Artynis 的纯 Fabric 1.20.1 + Fabric API 0.92.13** 服务端上以 `Runnable::run` 调用 `ReloadableServerResources.loadResources`，直接复现完全相同的 `NullPointerException`：
```text
Caused by: java.lang.NullPointerException
	at java.base/java.util.Objects.requireNonNull(Objects.java:209)
	at knot//net.minecraft.class_60.handler$zfn000$fabric-resource-conditions-api-v1$runAsync(class_60.java:1063)
```
而对照环境真 Forge 正常完成。

### 级别

按 D23 补充逐问推导：

1. 对照环境（真 Forge）是否也这样？否（对于 Forge 模组，对照环境是真 Forge，真 Forge 不崩；但该异常来自 Fabric API 自身在同步执行器下的行为，纯 Fabric 同样崩溃）。
2. 能否在标准环境复现？否。原版服务端启动和 `/reload` 传入的是异步线程池 `Util.backgroundExecutor()`，不会触发同线程清 `ThreadLocal`。在 38 个 D22 公开组 Forge 模组扫描中（运行 `53274831821`），`balm`、`bookshelf-lib`、`moonlight`、`curios`、`timeless-and-classics-zero` 均通过 `AddReloadListenerEvent` 注册重载监听器，未发现直接传同步执行器调用 `ReloadableServerResources#m_247740_` 的已发布模组。按 D23“拿不出证据按否算”，此问为否；记下可扫描特征：“直接调用 `ReloadableServerResources#m_247740_`（`loadResources`）并传入同线程执行器的 Forge 模组”。
3. 真实玩家做什么会碰到？无明确玩家操作路径，仅代码直接传同步执行器调用 `loadResources` 才触发 → **P3**（小改动可在 `patches/` 兼容且不破坏异步路径与 Fabric 资源条件检查，已修复）。

### 改了什么

按 D8 与 D31 在 `patches/` 用可叠加注入兼容（提交 `555fa47`）：

- `patches/src/main/java/io/github/lijiahua1024/rotcennoc/patches/bridge/ForgeRuntimeBridge.java`：新增 `wrapLootParsePreservingFabricRegistries(Runnable)`（通过 `FabricLoader.isModLoaded("fabric-resource-conditions-api-v1")` 守卫，反射缓存 `ResourceConditionsImpl.CURRENT_REGISTRIES`；执行 `Runnable` 前暂存并移除当前线程 `CURRENT_REGISTRIES`（同时防止开启 `-ea` 时 `LootManagerMixin#runAsync` 断言失败），在 `finally` 中恢复原值；异步线程原本为 `null` 时行为完全不变）。
- `patches/src/main/java/io/github/lijiahua1024/rotcennoc/patches/mixin/LootDataManagerSyncReloadMixin.java`：`@Mixin(value = LootDataManager.class, priority = 1500)` 用 MixinExtras `@WrapOperation` 包装 `scheduleElementParse` 中的 `CompletableFuture.runAsync(Runnable, Executor)`。
- `patches/src/main/resources/artynis_rotcennoc_patches.mixins.json`：注册 `LootDataManagerSyncReloadMixin`。

### 运行号

- 原失败运行：`53265743848`
- 诊断与纯 Fabric 复现：`53274831821`、`53277407214`（`q0535_pure_fabric.log`）
- 修复后单独判分：`53277407214`（`Q0535 PASS`，自动撤回 `1/1`，Artynis 对拍 `PASS`）
- `q/4-08` 分支回归：`53279024626`（`Q0535` 与此前受其崩溃日志污染的 6 题 `Q0548`/`Q0635`/`Q0728`/`Q0916`/`Q1204`/`Q1224` 全部 `PASS`；仅剩任务 37 的中间名日志题 `Q0576`/`Q1341`）

---

## Q0461：`GameTestRegistry#turnMethodIntoTestFunction`

### 玩家会不会走到

普通玩家正常游玩**不会**走到 `GameTestRegistry`。Minecraft 与 Forge 的 GameTest 框架仅在开发测试环境显式开启（`--gametest`、`-Dforge.enableGameTest=true` 或 `SharedConstants.IS_RUNNING_IN_IDE`）时才注册和扫描 `@GameTest`。38 个 D22 公开组模组扫描中（运行 `53274831821`），仅 `bookshelf-lib`（`uy4Cnpcm`）的 jar 里打包了开发期测试类 `BookshelfGameTests`/`TestSerialization`，正常游玩不会执行。

### 原因

属于内核缺陷（`kernel/` 下的 `SrgToIntermediaryMapper`）。

在诊断运行 `53274831821` 中对比重映射前后的 `Q0461Scenario$Q0461TestHolder.class`（`javap -v`，产物 `q0461_holder_javap.txt`）直接证实：
- 重映射前：`net.minecraft.gametest.framework.GameTest(templateNamespace="q0461ns", m_177046_="custom_tpl")`
- 重映射后：`net.minecraft.class_6302(templateNamespace="q0461ns", m_177046_="custom_tpl")`

注解类型本身从 `GameTest` 正确转成了 `net/minecraft/class_6302`，但注解成员名 `m_177046_` 没有转成 Intermediary 名 `method_35940`。原因是 `SrgToIntermediaryMapper.createRemapper()` 没有覆写 ASM `Remapper#mapAnnotationAttributeName(String descriptor, String name)`（ASM 9 默认直接原样返回 `name`）。于是运行期 `GameTest#template()`（即 `method_35940()`）读不到被遗留在 `m_177046_` 键下的值，只能拿到空字符串默认值，导致未应用注解里的模板名。

### 级别

按 D23 补充逐问推导：

1. 对照环境（真 Forge）是否也这样？否（真 Forge 正常读取 `template()`）。
2. 能否在标准环境复现？否。普通玩家正常游玩不会进入 `GameTestRegistry`，且在 38 个 D22 公开组模组扫描中未找到正常游玩期用到原版 SRG 成员名注解的已发布模组；按 D23 记下扫描特征：“运行时注解属性名含 `m_<数字>_` 的已发布 Forge 模组”。
3. 真实玩家做什么会碰到？仅在开启 GameTest 开发模式或代码直接调用注解映射路径时出现 → **P3**（属于通用重映射器遗漏，改动小且影响所有带原版 SRG 属性名的注解，已修并补永久单元测试）。

### 改了什么

提交 `a768b66`：

- `kernel/src/main/java/io/github/lijiahua1024/rotcennoc/kernel/remap/SrgToIntermediaryMapper.java`：在 `createRemapper()` 中覆写 `mapAnnotationAttributeName(String descriptor, String name)`，从 `L<owner>;` 解出内部类名并委托 `mapMethodNameBySrgOnly(owner, name)`，把 SRG 注解成员名（如 `m_177046_`）重映射到对应的 Intermediary 方法名（同时支持继承链查找与无参方法唯一解析）。
- `kernel/src/main/java/io/github/lijiahua1024/rotcennoc/kernel/remap/ForgeModRemapper.java`：递增 `MOD_REMAP_SCHEMA_VERSION` 至 `"modremap-v12-47.4.32"`，确保旧的重映射缓存自动失效。
- `kernel/src/test/java/io/github/lijiahua1024/rotcennoc/kernel/remap/T38KernelBugFixTest.java`：新增永久 JUnit 5 单元测试，验证普通类注解、方法注解与嵌套注解中 SRG 成员名重映射及非原版注解属性名透传。

### 运行号

- 原失败运行：`53266922405`
- 诊断运行：`53274831821`（`q0461_holder_javap.txt`）
- 单元测试（`Fast Check`）：`53277407170`、`53279024771`（均 `PASS`）
- 修复后单独判分：`53277407214`（`Q0461 PASS`，自动撤回 `1/1`，分支 `3/3`，Artynis 对拍 `PASS`）
- `q/4-07` 分支回归：`53279024626`（`8/8 PASS`）

---

## Q0462：`GameTestRegistry#turnMethodIntoConsumer`

### 玩家会不会走到

就 `Q0462` 本身的 `GameTestRegistry` 而言，普通玩家正常游玩**不会**走到（原因同 `Q0461`）。

但对 `patches/manifest.json` 中全部 13 条孤儿 `add` `lambda$*` 条目做全量审计（运行 `53274831821`，产物 `orphan_lambda_detail.txt`）后发现，同一内核缺陷不仅影响 `GameTestRegistry#turnMethodIntoConsumer`，还导致另外 5 个同描述符 Forge lambda 处于死代码状态，其中包含玩家在单人/联机执行 `/reload` 时可到达的 `MinecraftServer#reloadResources`（`lambda$reloadResources$26`，负责派发 Forge `OnDatapackSyncEvent`），以及 `TagLoader#build`（`lambda$build$6`）、`RecipeProvider#run`、`RegistriesDatapackGenerator#run`、`TagsProvider#getOrCreateRawBuilder`。

### 原因

属于内核缺陷（`kernel/` 下的 `PatchEngine`）。

Forge 补丁仅修改了 `GameTestRegistry#turnMethodIntoConsumer` 内部 lambda 体（增加 `constructor.setAccessible(true)` 以支持私有构造器），而外层方法 `m_177519_` 本身字节码未发生语义差异，仅 `InvokeDynamic` 指向的 lambda 名称从原版 `m_177510_` 变成了 Forge 编译出的 `lambda$turnMethodIntoConsumer$3`。因此 `patches/manifest.json` 只收了 `action="add"` 的 `lambda$turnMethodIntoConsumer$3`，没有把宿主方法 `m_177519_` 列为 `replace`。

`PatchEngine` 运行时虽然把 `lambda$turnMethodIntoConsumer$3` 作为新增方法加进了 `GameTestRegistry`（`class_4519`），但从未改写原版宿主方法 `m_177519_` 中的 `InvokeDynamic` 句柄，导致游戏运行到 `turnMethodIntoConsumer` 时依然调用原版没有 `setAccessible(true)` 的 `m_177510_`，从而抛出 `IllegalAccessException`。原判分运行 `53266928135` 启动游戏直接复现该异常。

全部 13 条孤儿 `add` `lambda$*` 审计结果（运行 `53274831821`，`orphan_lambda_detail.txt`）：
- 6 条为“宿主在原版中存在、非冲突方法、且原版与 Forge 对应 synthetic lambda 同描述符/同静态标志”的真漏改绑：`GameTestRegistry#lambda$turnMethodIntoConsumer$3`、`MinecraftServer#lambda$reloadResources$26`、`TagLoader#lambda$build$6`、`RecipeProvider#lambda$run$15`、`RegistriesDatapackGenerator#lambda$run$3`、`TagsProvider#lambda$getOrCreateRawBuilder$9`。
- 1 条（`LivingEntity#lambda$stopSleeping$11`）的宿主 `stopSleeping` 已有 `patches/` 手写 mixin（`LivingEntityConflictMixin`），不可再覆盖改绑。
- 3 条（`SoundEngine` 2 条、`Main` 1 条）的直接调用方不在原版中，属手写冲突类上的非原版链路。
- 1 条（`ServerGamePacketListenerImpl$1#lambda$onInteraction$0`）与 `ServerInteractSpecificReachMixin` 关联且描述符不同，不走同签名改绑。
- 2 条（`RegistrySynchronization#lambda$static$0` 与 `SpriteLoader#lambda$getStitchedSprites$8`）的原版与 Forge lambda 描述符不同（分别因返回类型 `ImmutableMap` 改为 `Map`、参数顺序 `(Map,II)` 改为 `(II,Map)`），当前同签名改绑逻辑保守跳过，记录在报告末尾供审阅者决定是否更新 `ManifestGenerator`。

### 级别

按 D23 补充逐问推导：

1. 对照环境（真 Forge）是否也这样？否（真 Forge 正常调用 `setAccessible(true)`）。
2. 能否在标准环境复现？就 `Q0462` 本身：否（普通玩家不走 `GameTestRegistry`）。（注：同根因波及的 `MinecraftServer#reloadResources` 属于玩家 `/reload` 可达路径，但本次未另对已发布 Forge 模组采集 `/reload` 运行日志验证，按规则标“未独立验证”，不据此拔高级别。）
3. 真实玩家做什么会碰到？就 `Q0462` 本身仅开发测试模式或直接调用触发 → **P3**（已用通用内核修复一并覆盖全部 6 条同签名孤儿 lambda，并补永久单元测试）。

### 改了什么

提交 `c398321`：

- `kernel/src/main/java/io/github/lijiahua1024/rotcennoc/kernel/patch/PatchEngine.java`：新增带 `Set<String> handwrittenMixinMethodKeys` 的 6 参构造器重载（保留原有 5 参构造器向后兼容，不改冻结接口）；新增 `rebindOrphanAddedLambdas`，对仅以 `add` 出现在 manifest 的 `lambda$*` 条目，若其原版宿主方法未被 manifest 处理、不在生效冲突名单中且不在本兼容层 `patches/` 手写 mixin 目标集合中，则按相同的 `InvokeDynamic` 方法名、描述符、句柄 tag 与 `ACC_STATIC` 标志精确定位对应的原版 `ACC_SYNTHETIC` lambda 方法，将其方法体替换为 Forge lambda 并经由 `ensureHelperPresent` 补齐引用到的 Forge 私有辅助方法。
- `kernel/src/main/java/io/github/lijiahua1024/rotcennoc/kernel/ArtynisPatchInstaller.java`：新增 `collectOwnPatchMixinTargets(ClassLoader)`，仅读取本兼容层自带的 `artynis_rotcennoc_patches.mixins.json` 及其 refmap（运行时收集到 124 个自有手写 mixin 目标方法键，无任何第三方模组判断），避免误改已有手写 mixin 的方法（如 `LivingEntity#stopSleeping`）。
- `kernel/src/test/java/io/github/lijiahua1024/rotcennoc/kernel/patch/T38OrphanLambdaRebindTest.java`：新增永久 JUnit 5 单元测试，覆盖同签名孤儿 lambda 改绑与辅助方法拉入、有手写 mixin 跳过、不同描述符保守跳过三类场景。

### 运行号

- 原失败运行：`53266928135`
- 诊断审计运行：`53274831821`（`orphan_lambda_detail.txt`）
- 单元测试（`Fast Check`）：`53277407170`、`53279024771`（均 `PASS`）
- 修复后单独判分：`53277407214`（`Q0462 PASS`，自动撤回 `1/1`，Artynis 对拍 `PASS`）
- `q/4-09` 分支回归：`53279024626`（`10/10 PASS`）

---

## Q0684：`Entity#setPosRaw`

### 原因

属于场景本身不稳定（`QuestionArena` 区块异步加载竞态），**不是内核或补丁缺陷**。

代码与启动游戏实测机制完全吻合：
1. `QuestionArena.ensureArenaLoaded` 在场地中心 `(2000, 100, 2000)`（区块 `125, 125`）对 `124..126` 强制加载（ticket level 31），该 ticket 会把外围 `122..128` 区块提升到 level 33（`ChunkStatus.FULL`）进入后台加载队列；但 `ensureArenaLoaded` 仅同步等待 `123..127` 完成，没有等最外环 `122..128`。
2. `Q0684Scenario` 注册了全局未过滤的 `ChunkEvent.Load` 监听器，把事件触发期间加载的**所有**区块坐标写入 `loadedChunks`。
3. 随后调用 `entity.setPosRaw(81920, 100, 81920)`（区块 `5120, 5120`）时，Forge 补丁调用 `level.getChunk(5120, 5120)` 触发 `ServerChunkCache#mainThreadProcessor.managedBlock(...)`，顺带排空了主线程队列中已异步完成的 `122..128` 外环区块回调，于是这些区块的 `ChunkEvent.Load` 是否落在本次监听窗口内完全取决于后台工作线程的完成时机。

启动游戏实测证据（两次独立运行均在**真 Forge 上直接复现**）：
- 诊断运行 `53274831821`（产物 `q0684_repeat_results.txt`）：同一提交的真 Forge 单独连跑 3 次 `Q0684`：
  - 真 Forge 第 1 次：`loadedChunks = ["5120,5120"]`
  - 真 Forge 第 2 次：`loadedChunks = ["125,122","126,122",...,"128,128","5120,5120"]`（多出 21 个 `122..128` 区块）
  - 真 Forge 第 3 次：`loadedChunks = ["5120,5120"]`
  - 真 Forge 合批 `(Q0460, Q0684)`：`loadedChunks` 同样出现 21 个 `122..128` 区块 + `"5120,5120"`。
- 官方容器判分运行 `53279024626`（`q/4-03` 分支，产物 `branches/q-4-03/summary.md`）：真 Forge 自身直接判定确定性失败与对照撤回失败：
  - 真 Forge 第 1 次：`loadedChunks` 含 14 个 `122..128` 区块加 `"5120,5120"`
  - 真 Forge 第 2 次：`loadedChunks = ["5120,5120"]`
  - 真 Forge 对照撤回 `control:Q0684:m_20343_` 自身以 `data/loadedChunks/0: "124,128" became "128,122"` 失败。

### 级别

按 D23 补充逐问推导：

1. 对照环境（真 Forge）是否也这样？**是**（真 Forge 自身两次运行与对照撤回均复现相同差异）→ **不算缺陷**。

### 改了什么

未改代码（遵守任务书边界：不修改 `verifier/` 与场景文件，提交证据交审阅者处理）。

### 运行号

- 原失败运行：`53263849027`
- 真 Forge 复现（单跑 3 次 + 合批）：`53274831821`（`q0684_repeat_results.txt`）
- 官方容器判分 `q/4-03` 复现真 Forge 确定性失败：`53279024626`（`q/4-03` 其余原 `PASS` 的 8/8 题 `Q0460`/`Q0694`/`Q0721`/`Q0835`/`Q0877`/`Q0940`/`Q1056`/`Q1166` 全部保持 `PASS`）

---

## Q0698：`Entity#move` / `EntityFluidBridge`

### 原因

属于补丁实现缺陷（`patches/` 下的 `EntityFluidBridge` 与 `EntityFluidConflictMixin`）。

在真 Forge（运行 `53272178463`）与 Artynis（运行 `53274831821`）上分别挂 JavaAgent 拦截 `Q0698Scenario$1#level()` 并打印完整调用栈，对比全部调用记录：
- 真 Forge 共调用 25 次 `level()`。
- Artynis 共调用 26 次 `level()`，多出的唯一一次调用栈命中 `EntityFluidBridge#update` 第 98 行：
  ```text
  Q0698Scenario$1.method_37908
    <- EntityFluidBridge.update(EntityFluidBridge.java:98)
    <- EntityFluidBridge.begin(EntityFluidBridge.java:72)
    <- net.minecraft.class_1297.handler$zbk000$artynis_rotcennoc_patches$artynis$forgeFluidUpdate
    <- net.minecraft.class_1297.method_5692 (updateFluidHeightAndDoFluidPushing)
    <- ... <- net.minecraft.class_1297.method_5784 (Entity#move)
  ```
原版与 Forge 在 `Entity#updateFluidHeightAndDoFluidPushing` 中都是直接读实例字段 `this.level`，不经过虚方法 `this.level()`；而 `EntityFluidBridge#update` 为取 `Level` 调用了 `entity.level()`，于是每进一次流体更新就比真 Forge 多 1 次虚方法调用。此外 `EntityFluidBridge#update` 原本缺少原版 `level.hasChunksAt(minX, minZ, maxX, maxZ)` 未加载区块早退保护，本次一并补齐。

### 级别

按 D23 补充逐问推导：

1. 对照环境（真 Forge）是否也这样？否（真 Forge 直接读字段，共 25 次）。
2. 能否在标准环境复现？否。原版 `Entity#level()` 仅返回 `this.level` 无副作用，正常游玩和已发布模组没有覆写 `Entity#level()` 计数或附带副作用的证据。
3. 真实玩家做什么会碰到？仅覆写 `Entity#level()` 做计数或附带副作用的定制子类才能观察到差异 → **P3**（改动极小且顺带补齐 `hasChunksAt` 保护，已修复）。

### 改了什么

提交 `f63bc43`：

- `patches/src/main/java/io/github/lijiahua1024/rotcennoc/patches/mixin/EntityFluidConflictMixin.java`：新增 `@Shadow private Level level;`，把 `this.level` 直接传给 `EntityFluidBridge.begin`。
- `patches/src/main/java/io/github/lijiahua1024/rotcennoc/patches/bridge/EntityFluidBridge.java`：`begin` 与 `update` 直接接收 `Level` 参数，移除 `entity.level()` 虚方法调用，并补上 `level.hasChunksAt(minX, minZ, maxX, maxZ)` 未加载区块早退判断。

### 运行号

- 原失败运行：`53263296526`
- 调用栈诊断运行：`53272178463`（真 Forge 25 次）、`53274831821`（Artynis 26 次）
- 修复后单独判分：`53277407214`（`Q0698 PASS`，自动撤回 `4/4`，分支 `4/4`，Artynis 对拍 `PASS`）
- `q/1-07` 分支回归：`53279024626`（`9/9 PASS`）

---

## 全量回归与原始产物核对

全部代码改动在提交 `c398321` 完成（后续 `553f3fa`、`2ee26ac`、`215a498` 与本报告提交均未修改 `kernel/` 或 `patches/`）。所有回归均已下载原始产物核对数字：

| 检查项 | 运行号 | 提交 | 结论与原始产物核对数字 |
|---|---|---|---|
| 修复的 7 道题判分（`judge_question_test.py --isolate docker --mode restart`） | `53277407214` | `c398321` | `PASS`，7/7 题全部 `PASS`（`Q1106` `1/1`、`Q1006` `2/2`、`Q1009` `1/1`、`Q0535` `1/1`、`Q0461` `1/1`、`Q0462` `1/1`、`Q0698` `4/4`，总耗时 `494.25s`） |
| 7 个写题分支回归（`judge-branches`） | `53279024626` | `553f3fa` | 原 `PASS` 的 `46/46` 题全部保持 `PASS`：`q/3-02` `10/10`、`q/3-08` `7/7`、`q/4-07` `8/8`、`q/4-09` `10/10`、`q/1-07` `9/9`、`q/4-08` `7/9`（`Q0535` 及原被其污染的 6 题均 `PASS`，仅剩任务 37 的 `Q0576`/`Q1341`）、`q/4-03` 原 `8/8 PASS` 保持（`Q0684` 在真 Forge 上复现不稳定） |
| 前 100 模组 `07-mod-loading.yml -f mode=c5` | `53279025191` | `553f3fa` | `PASS`：`groups_total=9`，`both_passed=9`，`new_failures_total=0`，`new_failures_non_render=0`，`new_error_groups_non_render=0`，`unignored_extra_errors_non_render_unique=0`，`new_failures_render_d3=0`。对照 `main` 运行 `53069134178`（同样 `9/9`、`0` 失败），无新增失败 |
| 全量检查 `full.yml`（`suite=all`） | `53279030843` | `553f3fa` | `PASS (0 errors)`：随机轨迹 `100/100`；客户端字节码（Xvfb+Mesa）`1623/1623` replace 方法、`905+8` 类、`0` 错；Fabric API 审计客户端 `244` 目标（`new=0`）、服务端 `163` 目标（`new=0`）；前 100 模组 `9` 组（`crashed=0`、`new_non_render=0`、`new_render=0`）；确定性 `20/20` 零差异；补丁撤回 `140/140` 抓到（`unobs=3`、`mislabeled=0`）；对抗变异 `36/36` 抓到（`mislabeled=0`） |
| 判分器自检 `12-judge-selftest.yml` | `53279034236` | `553f3fa` | `PASS`，`25/25` 作业通过 |
| 单元测试 `Fast Check` | `53277407170` / `53279024771` | `c398321` / `553f3fa` | `PASS`（含新增永久单测 `T38KernelBugFixTest` 与 `T38OrphanLambdaRebindTest`） |

重跑方式（远程模式由 GitHub Actions 执行）：
- 7 题或 7 个写题分支复核：`gh workflow run 38-suspected-kernel-bugs.yml --ref task/38 -f mode=judge-8` / `-f mode=judge-branches`
- 前 100 模组：`gh workflow run 07-mod-loading.yml --ref task/38 -f mode=c5`
- 全量与自检：`gh workflow run full.yml --ref task/38`、`gh workflow run 12-judge-selftest.yml --ref task/38`

## 交审阅者的后续事项

1. **`Q0684` 场景/场地修复建议**：`Q0684Scenario` 监听全局 `ChunkEvent.Load` 时未过滤目标区块坐标 `(5120, 5120)`，而 `QuestionArena.ensureArenaLoaded` 对 `124..126` 强制加载产生的 level-33 外环 `122..128` 未同步等齐。建议在 `Q0684Scenario` 中按目标区块过滤事件，或在 `QuestionArena.ensureArenaLoaded` 中扩大同步等待范围至 `122..128`（或同时处理）。
2. **`Q0462` 审计检出的 2 条不同描述符孤儿 lambda**：`net/minecraft/core/RegistrySynchronization#<clinit>` 的 `lambda$static$0()Ljava/util/Map;`（原版返回 `ImmutableMap`）与 `net/minecraft/client/renderer/texture/SpriteLoader#m_276091_`（`getStitchedSprites`）的 `lambda$getStitchedSprites$8(IILjava/util/Map;...)V`（原版参数为 `(Ljava/util/Map;II...)V`）因描述符与原版不同，当前 `PatchEngine.rebindOrphanAddedLambdas` 保守跳过以避免类型或栈槽错配。如需补齐这两处，建议后续由 `ManifestGenerator` 将对应宿主方法直接纳入 `replace` 清单。
