# 任务 10 步骤 1：开发半基线冲突测量结果（关闭自动适配）

- 运行提交：`81d9925`（分支 `task/10`）
- GitHub Actions 运行：`52229043243`（`dev-static` + 6 分片 `dev-audit` + `dev-merge`，全绿，`Fast Check` `52229043356` 通过）
- 样本清单：`tools/task10_mods_lock.json`（Modrinth Fabric 1.20.1 排名 101–400 共 300 个模组；按 `sha256(project_id)[0]` 分半，开发半 `0..7` 共 143 个：非渲染 134 个，渲染 9 个；考试半 `8..f` 尚未运行）
- 重跑命令：

```bash
uv run --project tools python tools/run_task10_audit.py --split dev --static-only --out .cache/analysis/task10/static_dev.json
uv run --project tools python tools/run_task10_audit.py --split dev --adapt off --shard <1..6>/6 --out .cache/analysis/task10/shards/shard-<i>-of-6.json
uv run --project tools python tools/run_task10_audit.py --split dev --adapt off --merge-dir .cache/analysis/task10/shards --expected-shards 6 --static-json .cache/analysis/task10/static_dev.json --out .cache/analysis/task10/task10_dev_off.json
```

## 1. 总体数字

| 组别 | 样本总数 | 纯 Fabric 剔除 | 实测模组 | 通过 | 失败 | Mixin 冲突崩溃（占比） | 名单外冲突注入数（去重唯一注入） | 涉及模组数 | 名单内冲突 |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| 非渲染（判定口径） | 134 | 3 | 131 | 102 | 29 | 16 (12.21%) | 214 (163) | 27 | 0 |
| 渲染（D3 单列） | 9 | 0 | 9 | 5 | 4 | 1 (11.11%) | 4 (4) | 3 | 0 |

说明：非渲染组 29 个失败模组中，27 个自身存在名单外冲突注入，另 2 个（`copycats`、`create-deco`）自身名单外冲突为 0，仅因上游依赖（`create-fabric`）Mixin 冲突而崩溃。渲染组 4 个失败模组中，3 个自身有冲突，1 个（`sodium-dynamic-lights`）因依赖 `sodium` 崩溃。

## 2. 按失败类型分布（非渲染组，214 条名单外冲突注入）

| 失败类型 | 注入数 | 占比 | 典型结构 |
|---|---:|---:|---|
| `TARGET_DISAPPEARED_OR_MOVED` | 139 | 64.95% | Forge 将原版调用/字段/常量替换为 Forge 钩子或带上下文重载（如 `ItemStack.is` → `canPerformAction`、`Block.getFriction` → `IForgeBlockState.getFriction`、配方/触及距离常量 → 字段或 getter、火焰燃烧/光照/流体/工具钩子等） |
| `MATCH_OR_RETURN_COUNT_CHANGED` | 54 | 25.23% | Forge 插入事件取消提前 `RETURN` 或合并尾部 `RETURN`；或新增同名 `INVOKE`/`FIELD`/`STORE`/`LOAD` 导致命中数改变或 `ordinal` 偏移 |
| `LOCAL_VAR_OR_CAPTURE_CHANGED` | 16 | 7.48% | Forge 增删局部变量导致 `@Inject(locals=CAPTURE_*)` LVT 签名不匹配，或 `@ModifyVariable`/`@Local` 索引/序号偏移 |
| `FIELD_OR_SHADOW_CHANGED` | 2 | 0.93% | `KeyMapping.MAP` (`field_1658`) 字段类型由 `Map` 改为 `KeyMappingLookup`，`@Accessor` 无法匹配 |
| `OTHER_MIXIN_ERROR` | 1 | 0.47% | `Options.load` 多签名声明在 Forge 新增 `load(Z)V` 后同时命中 2 个方法（`sites 1->2`） |
| `OVERWRITE_OR_METHOD_COLLISION` | 1 | 0.47% | `@Overwrite` 覆盖已被 Forge 修改的方法（`ShulkerBoxBlockEntity`） |
| `SLICE_BROKEN` | 1 | 0.47% | `@Slice` 的 `from`/`to` 边界目标在 Forge 版方法中消失 |

检测来源覆盖（一条冲突可同时命中多源）：`STATIC_BROKEN` 150、`RUNTIME_LOAD_ERROR` 107、`STATIC_POSITION_SHIFTED` 52、`RUNTIME_SITE_COUNT_CHANGED` 22、`RUNTIME_SILENT_MISS` 6、`RUNTIME_MIXIN_FAILURE` 2、`STATIC_OVERWRITE` 1。

## 3. 纯 Fabric 基线剔除名单（3 个）

| 排名 | Slug | 剔除原因（纯 Fabric 0.20.1 + Fabric API 0.92.13 基线 `MixinEnvironment.audit()` 失败） |
|---:|---|---|
| 246 | `create-steam-n-rails` | `Mixin transformation of com.simibubi.create.content.contraptions.actors.roller.RollerBlockEntity$RollingMode failed` |
| 324 | `ends-delight` | `Mixin transformation of net.minecraft.class_314 failed` |
| 343 | `oceans-delight` | `Mixin transformation of net.minecraft.class_314 failed` |
