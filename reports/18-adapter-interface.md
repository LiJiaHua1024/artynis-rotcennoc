# 任务 18 报告：D30 单个模组适配接口与两个内核缺口修复

## 1. 结论、数字与重跑入口

1. **D30 适配接口（过关条件 1）**：通过（run `52456944366`）。自写纯 Fabric 模组 `testmods/fabric-compat-test`（`artynis_fabric_compat_test 0.1.0`）配合适配 `compat/artynis-compat-test` 运行 4 个场景，目录加载与独立 jar 放 `mods/` 加载均与纯 Fabric 逐字段一致（`s1=1/dirt`, `s2=bow:true/shield:true/apple:false`, `s3=1/climb:true`, `s4=37`），`FarmlandTrampleEvent=1`、0 条 `PRE_MIXIN`/`REACTIVE` 兜底，4 种数据规则、`CompatClassTransformer`、`CompatHooks` 与条件 Mixin 均已执行；撤掉适配失败（`exit=1`），版本不匹配（`>=9.0.0` vs `0.1.0`）不生效（`SKIPPED_VERSION_MISMATCH`）并写 WARN 日志且失败，`-Dartynis.compat.enabled=false` 跳过（`SKIPPED_DISABLED`）且失败。
2. **两个内核缺口（过关条件 2）**：通过（修前复现 `52451953325`；修后与撤回 `52456944366`）。
   - 第 3 项（Forge 模组 Mixin 不触发 `REACTIVE`）：修前触发 3 次 `REACTIVE` 回退并整类回退 `LivingEntity`；修后 0 次回退并记录跳过日志、直接暴露 `MIXIN_FAILURE`；撤回 `VanillaFallbackManager#isForgeMixinFailure` 恢复 3 次回退与整类回退。
   - 第 4 项（Forge 模组前导 `/` 调 `ClassLoader.getResource*`）：修前 6/6 前导 `/` 用例失败、2/2 对照通过；修后 9/9 全部通过；撤回 `ForgeModRemapper#rewriteClassLoaderResourceCalls` 后 6/6 前导 `/` 再次失败。
3. **回归与边界（过关条件 3）**：在 `task/18`（基线 `main` `d7002cd`）上，`Fast Check`、`full.yml` 全套、`07-mod-loading` 条件 1–5、`09-loading-fixes`、`10-auto-adapt repros` 均无新增失败。任务 15 尚未合并到 `main`，验收合并前需先将 `main` 合入 `task/18` 复跑。D15、D30 和 `patches/` 无需改动（`patches/`、`verifier/`、`MixinAutoAdapter.java`、`Rule*.java` 均未触碰）。真实 Forge Embeddium 客户端进帧渲染本任务「没测」。
4. **重跑入口**：`uv run --project tools python tools/verify_task18_repros.py --items compat,reactive,resource --verify-reverts --out .cache/analysis/task18/task18_repros.json`；CI 为 `gh workflow run 18-adapter-interface.yml --ref task/18 -f mode=repros`（修前复现用 `-f mode=prefix-repro`）。

## 2. D30 适配接口完整说明

- **统一加载路径（`CompatPackLoader`）**：爆炸目录（`compat/<adapter>/`、`<gameDir>/artynis-compat/<adapter>/`、`-Dartynis.compat.dirs` 路径列表）与独立发布的 `.jar`（`<gameDir>/mods/*.jar` 或 `artynis-compat/*.jar`；不含 `fabric.mod.json` 与 `META-INF/mods.toml`）均通过 `CompatPackLoader#loadFromPath` 解析 `META-INF/artynis-compat.json`（`schema_version: 1`），走完全相同的发现、校验与激活逻辑。提供开关 `-Dartynis.compat.enabled`（默认 `true`）与诊断报告 `-Dartynis.compat.reportOut`。
- **启用条件与版本匹配（`CompatManager` + `CompatVersionMatcher`）**：检查 `environment`（`*`/`client`/`server`）与 `targets[]` 中全部 `{mod_id, loader("any"|"fabric"|"forge"), version_range}`。`version_range` 支持 Fabric SemVer 谓词（`>=0.1.0 <0.2.0`、`^1.2.0`、`*`）和 Maven 区间（`[1.0,2.0)`），未闭合或非法区间判定为 `SKIPPED_INVALID_VERSION_RANGE`。未装目标模组记 INFO 跳过；版本不匹配记 WARN（`[ArtynisCompat] SKIP adapter=<id> reason=VERSION_MISMATCH ...`）且不生效；任何未激活的包绝不加入 `KnotClassLoader`、不实例化入口类、不注册 Mixin。
- **四种声明式数据规则（`CompatRuleEngine`，透明支持 Intermediary 与 Mojang/SRG 符号映射）**：
  - `retarget_injection`：改写目标 `mixin` + `handler`（可选 `handler_desc`/`annotation`）的 `method`、`at`（按注解 schema 自动区分单 `@At` 与 `@At[]`）、`slice`、`constant`、`convert_to`、`variable_index`/`variable_ordinal`、`local_params`（`@Local`）、`cancellable`、`require`，未改字段按原 refmap 固化为 Intermediary 并置 `remap=false`。采用两阶段协议：Pre-AutoAdapt 先暂摘该注解使 `MixinAutoAdapter` 跳过此 handler（避免兜底或覆写 `ordinal`），Post-AutoAdapt 恢复并写入改写后的注解。
  - `skip_injection`：剥离匹配注入器注解与参数注解，将方法降级为 `private @Unique`，在 `MixinAutoAdapter` 前执行，防止对目标方法触发原版兜底。
  - `keep_vanilla`：按 `target_class` + `method` 或 `field` 调用 `VanillaFallbackManager`（层标记 `COMPAT:<adapterId>`）保持单方法或 `changed_field` 耦合组为原版。
  - `rename`：按 `scope[]`、`kind("class"|"method"|"field")`、`owner`、`from`、`desc`（可选）、`to` 使用 ASM `ClassRemapper` 同步改写声明、调用与字段访问、lambda handle 及 `@Invoker`/`@Accessor`。
- **代码 SPI 与四阶段时序（`kernel/api/compat/`，遵循 D15）**：`compat/` 仅依赖 `io.github.lijiahua1024.rotcennoc.kernel.api.compat.*`（`CompatAdapter`、`CompatContext`、`CompatClassTransformer`、`CompatTransformContext`、`CompatHooks`、`CompatModView`）及运行期 ASM/Mixin/SLF4J，不依赖 Minecraft、Forge 或 Fabric API。启动四阶段顺序：Phase 1（Pre-AutoAdapt：按需 `addToClassPath`、`CompatAdapter#register`、`keep_vanilla`/`skip_injection`/`rename`/暂摘 `retarget_injection`）-> `MixinAutoAdapter` -> Phase 2（Post-AutoAdapt：提交 `retarget_injection`、执行 `CompatClassTransformer`）-> Phase 3（Post-Forge-Remap：对外部 Forge 模组类补跑延迟规则与 transformer）-> Phase 4（`ArtynisPreLaunch`：注册条件 Mixin 配置、调用 `CompatAdapter#onPreLaunch`）。

## 3. 适配作者可照抄的示例

独立目录或独立 jar 放同一套结构（完整可运行参考见 `compat/artynis-compat-test/`）：

```json
{
  "schema_version": 1,
  "id": "example_compat",
  "version": "0.1.0",
  "environment": "*",
  "targets": [{ "mod_id": "target_fabric_mod", "loader": "fabric", "version_range": ">=1.0.0 <2.0.0" }],
  "rules": [
    {
      "type": "retarget_injection", "mixin": "com/example/mixin/FarmMixin", "handler": "onFall", "annotation": "@Inject",
      "at": { "value": "INVOKE", "target": "Lnet/minecraftforge/common/ForgeHooks;onFarmlandTrample(Lnet/minecraft/class_1937;Lnet/minecraft/class_2338;Lnet/minecraft/class_2680;FLnet/minecraft/class_1297;)Z", "ordinal": 0 }
    },
    { "type": "skip_injection", "mixin": "com/example/mixin/BlockMixin", "handler": "oldRedirect", "annotation": "@Redirect", "reason": "replaced by SPI" },
    { "type": "keep_vanilla", "target_class": "net/minecraft/world/entity/LivingEntity", "method": "m_6147_()Z", "reason": "keep trapdoorUsableAsLadder call" },
    { "type": "rename", "scope": ["com/example/mixin/EntityHelperMixin"], "kind": "method", "owner": "com/example/mixin/EntityHelperMixin", "from": "canUpdate", "desc": "()Z", "to": "compat$canUpdate" }
  ],
  "mixins": ["example_compat.mixins.json"],
  "entrypoints": ["com.example.compat.ExampleCompatAdapter"]
}
```

```java
// build.gradle compileOnly: kernel jar + org.ow2.asm:asm-tree + net.fabricmc:sponge-mixin (no MC/Forge/FAPI)
public final class ExampleCompatAdapter implements CompatAdapter {
    @Override public void register(CompatContext ctx) {
        ctx.registerHook("example_compat:enabled", BooleanSupplier.class, () -> true);
        ctx.registerClassTransformer(Set.of("net/minecraft/world/entity/LivingEntity"), (cls, cn, tctx) -> {
            String m = tctx.mapMethodToIntermediary("net/minecraft/world/entity/LivingEntity", "m_21254_", "()Z");
            // Edit MethodNode m()Z in-place via ASM and return true when modified.
            return false;
        });
    }
}
// Conditional Mixin (example_compat.mixins.json): @Mixin(targets = "net.minecraft.class_1309", remap = false)
```

## 4. 任务 10 与任务 14 真实失败逐项核对

核对原始产物：任务 10 考试半未由通用规则解决的 77 条（52 回退 + 25 残余，run `52261580170`）、开发半 76 条（55 回退 + 21 残余，run `52259003133`）及任务 14 渲染摸底 17 处冲突与缺口（`reports/14-render-probe.md`）。

| 失败来源与典型案例 | 涉及条数/位置 | 表达方式 | 数据规则能否表达 / 缺什么 |
|---|---|---|---|
| `@ModifyVariable` 局部变量序数变化（`pehkui` `GameRenderer#pick` 5、`friends-and-foes`/`illager-invasion` `PatrolSpawner` 2、`ukus-armor-hud` `BossHealthOverlay` 1、`create`/`artifacts` `LivingEntity#travel` 等） | 考试半 12、开发半 11 | `retarget_injection`（`variable_index`/`variable_ordinal` + `at.ordinal`） | 数据规则可直接表达 |
| 注入点计数变化、`SLICE_BROKEN`、`require=0` 失配、`@ModifyConstant` 换同类型调用（`zume` 5、`repurposed-structures` `29->30`、`viafabricplus` `ShovelItem`、`MultiPlayerGameMode#getPickRange` 4、`artifacts` `1->2`） | 考试半 15、开发半 12 | `retarget_injection`（`at`/`slice`/`convert_to: "@ModifyExpressionValue"`） | 数据规则可直接表达 |
| `changed_field` 耦合（`KeyMapping.MAP` 7）、`@Overwrite`（`pehkui` `Container`、`libjf` `ShulkerBox`、Sodium 5 处）、7 个 Reach 重写方法（交任务 13 进 `conflicts.json`）、`LocalCapture` LVT 剧变（`servercore`/`replaymod`）、语义不同的 `RETURN` 折叠（`onClimbable` `4->2` 等） | 考试半 46、开发半 38、任务 14 5 处 | `keep_vanilla`（单方法或 `changed_field` 耦合组；任务 14 的 `renderChunkLayer`/`renderClouds`/`ParticleEngine#render` 走 D8 `patches/`） | 数据规则可直接表达（但放弃对应 Forge 改动；需双保时改走 `patches/` 或代码 SPI） |
| 语义等价的提前 `RETURN` 折叠（任务 14 `ElytraLayer#render`/`EntityRenderer#renderNameTag`、任务 10 `MinecraftServer#loadLevel` `2->1` 等） | 考试半 2、开发半 4、任务 14 2 处 | 无需适配 | 无需规则 |
| 目标调用签名/返回类型变化（`LivingEntity#isBlocking` `UseAnim->boolean`、`Player#attack` `instanceof->canPerformAction`、`EnchantmentMenu` `int->float`、`GuiGraphics` 4->6 参、`FireBlock`/`Explosion`/`artifacts` `getFriction`） | 考试半 2、开发半 11 | `skip_injection` + 代码 SPI（`CompatClassTransformer` 或条件 Mixin） | **数据规则表达不了**：缺 handler 签名改写、类型转换与多参桥接生成 |
| 任务 14 `BakedQuad#<init>` 5->6 参薄委托（Sodium） | 任务 14 1 处 | B1 扩展 R3，或代码 SPI（`skip_injection` + 转发桥） | **数据规则表达不了**：`@Inject(RETURN)` 缺第 6 参，直接改 `method` 报参表不匹配 |
| 任务 14 跨模组状态与字段改方法（Iris 阴影通道与 `block.properties`、Sodium `BiomeMixin` 绕过 `field_to_method`、`SpriteContentsInterpolationMixin` mip 保护、动态光照/AABB/流体 overlay） | 任务 14 B9–B11 | 代码 SPI（`CompatHooks` + `CompatClassTransformer` + 条件 Mixin） | **数据规则表达不了**：需要运行时跨模组调用、字节码字段读改方法调用与自定义保护 |
| 方法/字段名碰撞（300 模组未现显式碰撞，Forge 新增 `Entity#canUpdate()` 等存在碰撞风险） | 过关条件 1 S4 | `rename` | 数据规则可直接表达 |

## 5. 过关条件 1–3 验证记录

| 检查项 | 运行编号 | 原始产物核对数字 | 结果 |
|---|---|---|---|
| 修前复现（第 3、4 项） | `52451953325` | Item 3: 3 次 `REACTIVE` 回退含整类 `LivingEntity`；Item 4: 6/6 前导 `/` 失败、2/2 对照通过 | 通过（按预期复现） |
| 任务 18 过关条件 1 + 2 | `52456944366` | 条件 1: 目录与独立 jar 均匹配纯 Fabric、`FarmlandTrampleEvent=1`、0 意外兜底、撤掉/错版本/关闭均败；条件 2: 修后双过、撤回双败 | 通过 |
| `Fast Check` | `52456944384` | 38/38 Java 单测通过（含 `CompatFrameworkTest` 及 `VanillaFallbackManager`/`ForgeModRemapper` 新单测） | 通过 |
| `full.yml` `task02` / `determinism` | `52459369134` / `52460720243` | 1629/1629 字节码 0 错、FAPI 审计 0 新增、Top-100 审计 0 新增；`zeroDiff=20/20` | 通过 |
| `full.yml` `patch-reverts` / `adversarial` | `52462054169` / `52465736042` | `caught=81/81`（`unobs=2`, `mislabeled=0`）；`caught=36/36`（`mislabeled=0`） | 通过 |
| 任务 07 条件 1–4 | `52458035373` | C1 冷热/双端、C2 双端与真 Forge 一致、C3 0 `unexplained`、C4 5/5 失败模式全过 | 通过 |
| 任务 07 条件 5（Top-100） | `52459361646` | 与 `main` 基线 `52281596882` 逐组完全一致：`NR2`/`NR4`/`NR5`/`SRV` 通过；`NR1`/`NR3`/`NR6`/`R1`/`R2` 为 `main` 既有问题，0 新增失败 | 无新增失败 |
| 任务 09 / 任务 10 `repros` | `52458012777` / `52458024533` | D27/D28/Item4(4a–4d)/Window 及撤回全过；R1–R6、6 项单规则撤回与条件 3 兜底全过 | 通过 |
