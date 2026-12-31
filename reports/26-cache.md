# 任务 26 冻结前微内核审查报告：缓存（`cache`）

## 结论与验证摘要

- 分支：`task/26-cache`（基线提交 `7ea71ff4d9cc9272e088b4e24f80b1f0323e4116`）
- 发现并修复 `kernel/` 缓存缺陷：`5` 项（`C1`–`C5`），复现测试（`6` 个 JUnit 用例与 `4` 个 `KnotServer` 端到端场景）名称均带 `cache` 代号并长期保留。
- 修复前复现失败运行：`fast.yml` `52778414109` / `52787136996`（`5/5` 缺陷 JUnit 用例失败，无缺陷路径用例通过），`26-cache.yml` `52778414248` / `52787137005`（`KnotServer` 故障注入场景失败）。
- 修复提交：`516cd2ee2a9de10d1b667dd10f616d4a1d943e25`、`6dfe4620cbe758d166c47b4ecda3bb5265e78f93`（零第三方模组名/类名/路径判断，零空 `catch`）。
- 修复后通过运行：`fast.yml` `52792625929`（`success`），`26-cache.yml` `52792625758`（`success`：JUnit `6/6`、`KnotServer` 端到端 `4/4`、任务 19 玩家缓存韧性回归 `7/7`）。
- 任务 07 条件 1–5 回归（下载原始产物对比 `main` 基线运行 `52724836449`）：
  - `mode=c1-c4` 运行 `52795712684`（`success`）：条件 1/2/4 `passed=true`；条件 3 对比原版 Forge `48/50`、对比回退 Forge `48/50`，与 `main` 一致，`0` 新增失败。
  - `mode=c5` 运行 `52797405364`（`success`）：`9` 组中 `8/9` 通过，`new_failures_non_render=0`、`new_error_groups_non_render=0`、`unignored_extra_errors_non_render_total=0`（仅 D3 推迟的 `RENDER_MOD_D3=1`），与 `main` 完全一致，`0` 新增失败。

## 发现并修复的缺陷明细

| 编号 | 位置与根因 | 复现测试 | 失败运行 | 修复提交 | 通过运行 |
| :--- | :--- | :--- | :--- | :--- | :--- |
| C1 | `PlayerCacheProvisioner`：`verifyManifest` 未捕获非 UTF-8 `IOException` 与非法 JSON 字段类型/缺失字段异常导致启动中断；无清单时 `missingRequiredInputs` 仅检查 `size == 0` 放过截断非 zip 归档；`cleanManaged` 未清理陈旧 `remapped/` 派生缓存 | `KernelCacheFreezeReviewTest#testT26CacheC1PlayerProvisionerCorruptedManifestAndStaleRemapped`、`verify_task26_cache.py` 场景 `E1` | `52778414109`、`52787137005` | `516cd2ee` | `52792625929`、`52792625758` |
| C2 | `ForgeModRemapper` + `MixinRemapper`：模组重映射 `.stamp` 未纳入 `declaredMixinConfigs`、`modClassAts` 及 `SyntheticLambdaResolver` 实际解析结果；当目标方法在 Forge 补丁版与回退原版间切换或 AT 规则变更时误命中陈旧模组 jar | `KernelCacheFreezeReviewTest#testT26CacheC2ForgeModRemapperInvalidatesOnPostPatchLambdaAndAtChanges` | `52778414109`、`52787137005` | `516cd2ee`、`6dfe4620` | `52792625929`、`52792625758` |
| C3 | `ForgeApiRemapper` + `CacheStamp`：`remap.stamp`、`eventbus.stamp` 与精简运行时库 `.stamp` 仅校验文件字节长度与 `addedClasses().size()`，未校验源包 SHA-256、展开目录内核类树哈希、剥离类集合及 `addedClasses` 具体条目，且早期哈希逻辑需与未入类路径的 FML 类解耦 | `KernelCacheFreezeReviewTest#testT26CacheC3ForgeApiRemapperInvalidatesOnManifestContentAndSameSizeSourceChanges` | `52778414109`、`52787137005` | `516cd2ee`、`6dfe4620` | `52792625929`、`52792625758` |
| C4 | `ForgeModDiscoverer#writeCachedJijJar`：仅校验 `Files.size(dst) == cand.jarBytes().length`，未比对已落盘 `remapped/jij/` 归档 SHA-256，同尺寸字节损坏时直接复用并抛出 `ZipException` | `KernelCacheFreezeReviewTest#testT26CacheC4CorruptedSameSizeCachedJijJarIsDetectedAndRegenerated`、`verify_task26_cache.py` 场景 `E3` | `52778414109`、`52787137005` | `516cd2ee` | `52792625929`、`52792625758` |
| C5 | `ArtynisPatchInstaller#evictStaleClassInfo` + `MixinAutoAdapter#reloadMixinInSponge`：更新/回退类字节码后未清理 Sponge Mixin 静态 `Locals.calculatedLocalVariables` 缓存；无指定配置名重载已预热 `MixinInfo` 时在首个未预热或不匹配配置处提前返回 | `KernelCacheFreezeReviewTest#testT26CacheC5SpongeMixinPreparedCacheReloadAndLocalsEviction`、`verify_task26_cache.py` 场景 `E2` | `52778414109`、`52787137005` | `516cd2ee` | `52792625929`、`52792625758` |

## 已核查且无缺陷的缓存路径与主动验证方式

- `CacheStamp` 输出归档完整性校验：在 `testT26CacheCleanPathsActiveAudit` 中对同尺寸产物注入单字节翻转与前缀变更，验证 `CacheStamp.matches` 准确返回 `false`。
- 玩家首次生成、开发态与玩家态字节码一致性及二次启动复用：在 `verify_task26_cache.py`（运行 `52792625758`）中实跑 `KnotServer`，核对 `166/166` 个受管归档整包哈希一致、`80,832/80,832` 个类字节码 SHA-256 一致（`0` 差异），二次启动 `VERIFY_OK`（`186` 文件、`283,430,461` 字节、`227–289 ms`）无重下，且 `verify_task19_player.py resilience` `7/7` 故障恢复步骤全过。
- `ArtynisCollisionDispatch.CALLER_IS_FABRIC_CACHE`：在 `testT26CacheCleanPathsActiveAudit` 中使用独立 `CodeSource` 动态加载探针类，验证注册前返回 `true`、`registerForgeCodeSource` 清空缓存后立即翻转为 `false`。
- `JarVersionLookupHandler.MANIFEST_CACHE`：在 `testT26CacheCleanPathsActiveAudit` 中构造带子包 `Implementation-Version` 与主清单 `Specification-Version` 的测试 jar，主动调用祖先包回退查找验证缓存命中与返回值。
- `SafeClassWriter` 继承元数据缓存与 `MixinAutoAdapter` 同类多方法回退重解析：在 `testT26CacheCleanPathsActiveAudit` 中反射调用 `getCommonSuperClass` 验证纯字节码推导不触发 `Class.forName`，并对同一目标类连续回退两个方法验证 `patchedClassesByDot` 实时重读无陈旧 `ClassNode` 覆盖。
- `SrgToIntermediaryMapper` / `ArtynisReflectionBridge` / `SyntheticLambdaResolver` 单次启动期内映射表：经 `fast.yml`（`52792625929`）与任务 07 条件 1–5（`52795712684`、`52797405364`）实机回归核验无跨轮污染。

## 复跑命令

```bash
./gradlew --no-daemon :kernel:test --tests "*KernelCacheFreezeReviewTest*" --rerun-tasks
uv run --project tools python tools/verify_task26_cache.py --work-dir /tmp/task26-cache-e2e --out task26-cache-out/report.json
gh workflow run 26-cache.yml --ref task/26-cache
gh workflow run fast.yml --ref task/26-cache
gh workflow run 07-mod-loading.yml --ref task/26-cache -f mode=c1-c4
gh workflow run 07-mod-loading.yml --ref task/26-cache -f mode=c5
```
