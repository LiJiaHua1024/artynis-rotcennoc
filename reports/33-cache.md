# 任务 33 第二轮冻结审查报告：缓存方向（`cache`）

## 1. 结论与数字

- 审查范围：`kernel/` 全部磁盘缓存、玩家侧首次启动缓存（`PlayerCacheProvisioner`）、签名戳（`CacheStamp`）及进程内记忆化表。共确认并修复 **5 个真实缺陷（D1–D5）**，全部附带独立复现测试与独立修复提交，测试永久保留。
- 复现与回归结果：修复前在未改 `kernel/src/main` 的提交 `04005e9` 上，`T33CacheFreezeReviewTest` 6 个缺陷复现用例全部失败（运行 `52905122529` / `Fast Check` `52905122447`）；修复后在代码提交 `9867869`（及 `3933bf7` 运行 `52910661071`）上，`:kernel:test` `107/107` 通过（含 `T33CacheFreezeReviewTest` `7/7`、`KernelCacheFreezeReviewTest` `6/6`），`verify_task33_cache.py` `4/4` 通过，玩家缓存与开发缓存 `166/166` jar、`80,832/80,832` 类逐项一致，`verify_task26_cache.py` `4/4` 通过，`verify_task19_player.py resilience` `7/7` 通过（运行 `52910667943` / `Fast Check` `52910667983`）。
- 任务 07 条件 1–5 原始产物对比 `main`（基线运行 `52891108068`）：**新增失败 0 个**（全程并发游戏任务上限 `<= 3`，不超过 4 个）。
  - 条件 1、2、4（运行 `52910852527`，提交 `9867869`）：`passed=true`。C1 服务端冷启动、服务端热缓存命中（`28,983ms`，未重映射 `rotcennoc-testmod`）、客户端进世界 40 ticks 全部通过；C2 服务端与客户端真 Forge 对拍 `exact_equal=true`；C4 `5/5` 错误与冲突诊断一致。
  - 条件 3（运行 `52910852527`，提交 `9867869`）：`48/50` 干净 Forge 场景通过，2 个已知 D31 Fabric 优先项（`s12b_registry_codecs`、`s15b_structures_fix`），未解释失败 `0`，与 `main`（`48/50`）完全一致。
  - 条件 5（运行 `52912726819`，提交 `9867869`，`max-parallel: 2`，1200 ticks）：`9` 组中 `7` 组双端通过（分片 1、2、4、5 全部 `success`：`NR1`、`NR2`、`NR4`、`NR5`、`NR6`、`R1_sodium_stack`、`SRV_server_mixins`）；仅剩 `main` 已有的 2 个已知失败（`NR3` 客户端装 `architectury-api` 时 `LiquidBlock.getFluid()` 空指针［任务 32］，`R2_embeddium` 客户端 `ModelQuadFacing` 空指针［D3］），非渲染额外未忽略错误 `3` 条（与 `main` 相同），**相比 `main` 新增失败 0 个**。

## 2. 确认缺陷、运行号与修复提交

| 编号 | 位置与根因 | 失败运行号（`04005e9`） | 修复提交 | 通过运行号（`9867869`） |
|---|---|---|---|---|
| D1 | `PlayerCacheProvisioner`：`ensure` 无跨进程文件锁且固定 `.part`/`.tmp` 临时名导致双 JVM 并发启动互相清空目录；`verifyManifest` 未校验 `requiredInputs()` 全集、重复条目及 `forge-client/` 与 `forge-server/` 下未登记的残留文件 | `52905122529` / `52905122447` | `4ac9817` | `52910667943` / `52910667983` |
| D2 | `ForgeModRemapper` + `ArtynisPatchInstaller`：模组重映射戳缺少跨 jar 继承图摘要（`sharedSuperMap`/`sharedMetas`/`sharedInterfacesMap`）、`FabricBakedModel.class` 可见性与 Java 主版本，且语言提供器阶段 `lpContext` 未计入前置兄弟库累积哈希，导致跨库父类变为 `Event` 或 FRAPI 模型接口变化时命中陈旧缓存；`3933bf7` 剔除无关纯 Fabric 容器枚举以保持热重启缓存命中 | `52905122529` / `52905122447` | `0a45069`, `3933bf7` | `52910667943` / `52910852527` |
| D3 | `ArtynisPatchInstaller.prependD28MergedJarToClassLoader` + `CompatManager.materializeIsolatedCompatMixinJar`：`d28-merged-collisions-<hex>.jar` 仅按文件存在复用而无 `CacheStamp` 校验，同尺寸损坏不重建；`compat-mixins/` 隔离标签未纳入配置与 refmap 内容 SHA-256 且每次无条件覆写 | `52905122529` / `52905122447` | `6320f6b` | `52910667943` / `52910667983` |
| D4 | `CacheStamp` + `JarVersionLookupHandler`：`CodeSource` 仅接受 `file:` URI，遇到 `jar:file:...!/` 或嵌套归档 URL 时静默退化为空指纹或 `EMPTY_MANIFEST` 并永久缓存于 `MANIFEST_CACHE` | `52905122529` / `52905122447` | `8887496`, `ec4adb2` | `52910667943` / `52910667983` |
| D5 | `VanillaFallbackManager` + `ArtynisPatchInstaller`：回退原版方法或字段时 `evictClassInfo` 仅驱逐目标类自身，未按继承闭包驱逐子类与后代 `ClassInfo.cache` 及 `Locals.calculatedLocalVariables`；纯字段回退（无同文件耦合方法）漏记通知列表且 `adaptLateFabricMixins` 未追踪新增 `revertedFields` | `52905122529` / `52905122447` | `7372321` | `52910667943` / `52910667983` |

## 3. 已排查无新缺陷的缓存路径与主动验证手段

- `ForgeApiRemapper`（`forge-universal` / `added-mc` / `server-extra-mc` 的 `remap.stamp` 与 `eventbus.stamp`）：通过 `T33CacheFreezeReviewTest#testT33CacheCleanPathsActiveAudit` 与 `KernelCacheFreezeReviewTest#testT26CacheC3` 主动注入同尺寸字节篡改、清单哈希变更与二次时间戳复用检查。
- `SyntheticLambdaResolver` 与 `ForgeModRemapper` `LAMBDA` 戳行：在 `testT33CacheCleanPathsActiveAudit` 与 `testT26CacheC2` 中构造两版目标类合成 lambda 名称变化，实测 `resolve()` 输出切换且触发模组重映射戳失效。
- `ForgeModDiscoverer`（`remapped/jij/` 内嵌 jar 提取缓存）：在 `testT33CacheCleanPathsActiveAudit`、`testT26CacheC4` 与 `verify_task26_cache.py` `E3` 中构造 STORED 内嵌 jar，验证 SHA-256 命中复用与同尺寸篡改后的自动重提。
- `SrgToIntermediaryMapper`（映射表与跨 jar 类层级表）：在 `testT33CacheCleanPathsActiveAudit` 中构造 Mojmap + TSRG2 + Tiny v2 归档主动调用类、方法、字段继承链映射核对输出。
- `ArtynisCollisionDispatch`（`CALLER_IS_FABRIC_CACHE`）：在 `testT33CacheCleanPathsActiveAudit` 中以独立 `CodeSource` 动态定义探针类，验证 `registerForgeCodeSource` 前后布尔缓存清空重算。
- 玩家侧完整生成链路与异常恢复：在 `verify_task33_cache.py`（`KnotServer` 首次生成 + `verify_task19_cache_parity.py` `80,832` 类逐类比对 + 二次启动戳复用）及 `verify_task19_player.py resilience`（7 步截断、篡改、`SIGKILL` 强杀恢复、断网报错）中启动真实进程验证。
- 未测项：Windows 桌面有窗口客户端的缓存路径本次在 Linux Actions 运行器上没测。

## 4. 重跑命令

```bash
# 1. 分支缓存单元 + KnotServer E2E + 玩家缓存对拍与韧性回归（单作业）
gh workflow run 33-cache.yml --ref task/33-cache -f mode=review
./gradlew --no-daemon :kernel:test --tests "*T33CacheFreezeReviewTest*" --tests "*KernelCacheFreezeReviewTest*" --rerun-tasks
uv run --project tools python tools/verify_task33_cache.py --work-dir /tmp/task33-cache-e2e --out task33-cache-out/report.json

# 2. 任务 07 条件 1-4（2 作业）与限流条件 5（max-parallel=2，并发游戏作业 <= 2）
gh workflow run 07-mod-loading.yml --ref task/33-cache -f mode=c1-c4
gh workflow run 33-cache.yml --ref task/33-cache -f mode=t07-c5
```
