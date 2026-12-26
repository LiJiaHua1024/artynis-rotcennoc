# 任务 04 报告：远程测试、跨平台与本机限制

结论：五条过关条件全部通过（5/5）。任务 02 与任务 03 全部检查已在标准 `ubuntu-latest` 上跑通并完成分片汇总，未改动任何场景、规则、比较程序、改坏版本或冲突名单；本机默认限制为单实例、2 处理器线程、低优先级，且拦截未显式加参数的本机全量检查。

| 过关条件 | 实测结果与对应运行 | 状态 |
|---|---|---|
| 1. 任务 02/03 全量在 Linux 通过 | Run `51937267832`（`7800fcd`）全部 16 作业通过；除 `NR3` +1 目标类外全部数字与 Windows 一致 | 通过 |
| 2. Linux 与 Windows 真 Forge 记录对比 | 8/10 场景字节一致，2/10 共 45 处原始差异均为实体随机 UUID；`CompareMain` 10/10 通过 | 通过 |
| 3. 故意丢弃一个分片，汇总失败 | Run `51934984890`（`02d9dd9`）丢弃 `mod-audit` 第 2 片，`summarize` 报红退出码 1 | 通过 |
| 4. 故意加入改坏却标正常的版本，工作流失败 | Run `51935949335`（`37806f7`）追加 `A99` 标为 `expectedCatchable=false`，分片与汇总均报红 | 通过 |
| 5. 耗时、1/2/3 并发吞吐与本机占用 | 快速 2.9–5.0 min、全量 11.7 min；单机 1/2/3 实例 3.46/2.34/2.70 个/分；本机 CPU 峰值 16.14% | 通过 |

## 1. 任务 02 与任务 03 在 `ubuntu-latest` 上的全量结果（条件 1）

最新全量运行 `51937267832`（并发峰值 14 个 `ubuntu-latest` runner，不超过 15 上限：`prepare` 1 + Stage 2 并行 14 + `summarize` 1）。Minecraft、Forge、Fabric、Top 100 锁定模组清单（`tools/top100_lock.json`）及 ForgeGradle mavenizer 均通过 Actions 缓存复用；上传产物仅含 `.jsonl` 记录、`.json`/`.csv` 报告与 `.log` 日志（0 个 `.jar`）。

| 检查项 | Windows 基线数字 | Linux (`ubuntu-latest`) 实测 | 是否一致 |
|---|---:|---:|---|
| 补丁文件 / Hunk / AT 独立核对 | 662 / 1,938 / 457（0 错） | 662 / 1,938 / 457（0 错，清单 `git diff` 为空） | 一致 |
| 客户端字节码与 ASM（Xvfb + Mesa） | 883+8 类，1,553/1,553 替换（0 错） | 883+8 类，1,553/1,553 替换（0 错） | 一致 |
| Fabric API 审计（客 / 服目标类） | 211 / 142（新增 0 / 0） | 211 / 142（新增 0 / 0） | 一致 |
| Top 100 模组 9 组审计（分 2 片） | 3,518 目标，0 崩溃，0 非渲染，10 渲染 | 3,519 目标，0 崩溃，0 非渲染，10 渲染 | `NR3` +1（见下） |
| RETURN/TAIL 导出（总 / 非渲染 / 替换） | 33 / 26 / 21 | 33 / 26 / 21 | 一致 |
| 单元测试（Java / Python） | 25 / - | 34（含 9 项分片单测）/ 4 | 新增单测通过 |
| 20 次真 Forge 自比（分 4 片） | 20/20 零差异 | 20/20 零差异 | 一致 |
| 44 项单处补丁撤回（分 4 片） | 42/42 判错（28/12/1/1），2 不可测 | 42/42 判错（28/12/1/1），2 不可测 | 一致 |
| 36 项盲测改坏版本（分 3 片） | 36/36 判错（28/6/2） | 36/36 判错（28/6/2） | 一致 |
| 100 次随机扰动（改值 / 删行 / 换序） | 100/100（34 / 33 / 33） | 100/100（34 / 33 / 33） | 一致 |

- **`NR3` 差异说明**：Linux 下 `NR3` 目标类为 770，Windows 为 769，其余 8 组完全一致。核查模组源码确认，`debugify` 的 `MC-122477`（`RenderSystemMixin`）标为 `OS.LINUX` 专属修复，在 Linux 上由 `MixinPlugin` 启用并在基线与引擎下均无报错加载，Windows 上跳过。
- **客户端软件渲染试运行**：在 `xvfb-run` 与 `LIBGL_ALWAYS_SOFTWARE=1` 下，`glxinfo` 输出 `OpenGL renderer: llvmpipe (LLVM 22.1.2, 256 bits)`、`OpenGL 3.3 (Core Profile) Mesa 26.2.4`，`verify_bytecode.py --display-mode xvfb` 无错误通过。

## 2. Linux 与 Windows 真 Forge 基准记录对比（条件 2）

下载 `ubuntu-latest` 真 Forge 基准（`51931343135`）与本机 Windows 基准做逐字节与逐字段对比，再用现有 `verifier/rules.json`（7 条 `ALIAS`，0 新增）执行 `CompareMain` 对拍：

| 场景范围 | 场景数 | 字节级一致 | 原始字段差异数 | 差异来源 | `CompareMain` 判定 |
|---|---:|---:|---:|---|---|
| `s02`, `s03`, `s05`–`s10` | 8 | 8/8 一致 | 0 | 无（均为 LF，无路径或浮点差异） | 8/8 PASS |
| `s01_living_hurt` | 1 | 否 | 33 | 5 只猪的随机 `uuid` 与 `nbt/UUID/0..3` | PASS |
| `s04_explosion` | 1 | 否 | 12 | 2 只猪的随机 `uuid` 与 `nbt/UUID/0..3` | PASS |

**结论**：服务端标准答案不需要按平台分开，Linux 与 Windows 的真 Forge 基准可直接互通比较；后续客户端涉及画面截图对比时，再统一使用软件渲染器或按平台分别基线化。

## 3. 故障注入验证（条件 3、4）

- **故意丢弃分片（条件 3）**：在提交 `02d9dd9`（Run `51934984890`）中令 `mod-audit` 第 2 片不上传 `shard-2-of-2.json`。两片自身均成功，但 `summarize` 退出码 1，报 `Missing shard file: shard-2-of-2.json` 与缺失 `['NR2', 'NR4', 'NR6', 'R2_embeddium']`。4 类分片的缺片、空文件与坏 JSON 拦截另由 `ShardMergerTest` 与 `tools/test_tools.py` 覆盖。
- **改坏却标成正常（条件 4）**：修复了 `VerifierSuiteMain` 原先未对 `expectedCatchable=false` 项检查 `mo.ok()` 的缺口；在提交 `37806f7`（Run `51935949335`）中向 `verifier/adversarial-mutations.json` 临时追加移除 `ForgeHooks.onAnvilChange` 却标为 `expectedCatchable=false` 的 `A99_test_broken_labeled_normal`，结果 `adversarial (1)` 与 `summarize` 均失败退出码 1，报 `mislabeled=1` 与 `FAIL [VALUE]`。测试完成后已完整还原 `adversarial-mutations.json`（相对 `main` 零改动）。

## 4. 耗时、单机并发吞吐与本机限制实测（条件 5）

- **Actions 工作流耗时（`ubuntu-latest`）**：
  - 快速（`.github/workflows/fast.yml`）：首次冷缓存 4.97 分钟（`51931343135`）；5 次热缓存均值 3.12 分钟，范围 2.48–3.63 分钟（最新 `51937267951` 为 2.90 分钟）。
  - 全量（`.github/workflows/full.yml`）：热缓存 `verifier_parallel=2` 总计 11.15 分钟（`51932431066`，单次启动均值 38.0 s）；切换为 `verifier_parallel=1` 后总计 11.72 分钟（`51937267832`：`prepare` 3.05 min、14 路并发 7.52 min、`summarize` 0.93 min，单次启动均值 19.4 s）。
- **单机 1/2/3 实例吞吐实测（Run `51934107653`，统一样本 `A01`–`A06` 共 6 个单启动改坏版本）**：

| 单台 `ubuntu-latest`（4 vCPU / 16 GB）并发数 | 6 项总耗时 | 吞吐（改坏版本/分钟） | 均值（秒/个） |
|---:|---:|---:|---:|
| 1 个实例 | 104.10 s（1.73 min） | 3.46 | 17.35 |
| 2 个实例 | 153.64 s（2.56 min） | 2.34 | 25.61 |
| 3 个实例 | 133.45 s（2.22 min） | 2.70 | 22.24 |

4 vCPU 上多实例争抢启动期 CPU 导致吞吐下降，单机 1 实例最快（比 2 实例高 48%），故全量工作流默认单机并发设为 1，靠多机分片扩展。

- **本机限制实测**（Windows 11，Ryzen 5 5600X 6C/12T，31.91 GB RAM；默认 1 实例、`-XX:ActiveProcessorCount=2` + 2 核亲和 `0x3` + `BelowNormal` 优先级，跑 1 次双启动自比 105.2 s，0 差异）：
  - CPU：最大并发 Forge 实例 1 个；Forge 进程占整机 CPU 均值 13.50%、峰值 16.14%（理论上限 2/12 = 16.67%，未限制时整机 100%），前台高负载时自动让出至 5.71%。
  - 内存：Forge Working Set 均值 728.3 MB、峰值 1,759.9 MB（Private 峰值 1,781.0 MB，占整机 5.5%）；整机内存由 55.0% 升至均值 59.5%、峰值 63.0%（未限制时 80–90%）。
  - 全量闸门：非 CI 下未传 `--allow-local-full` 执行 `tools/verify_all.py` 或 `:verifier:verifyAll` 均被立即拒绝（退出码 2）。

## 5. 重跑方式

- **GitHub Actions**：任意分支推送触发 `Fast Check`；合并至 `main` 后可手动触发 `Full Verification`（按 `suite` 选 `all` / `task02` / `verifier` / 单项 / `benchmark`）。
- **本机检查**（先将 `JAVA_HOME` 设为 JDK 17）：
  - 编译与单测：`./gradlew --no-daemon build test`、`uv run --project tools python -m unittest discover -s tools -v`
  - 单次小范围自比：`./gradlew --no-daemon :verifier:verifierRun -PverifierArgs="determinism 1 1"`
  - 显式允许本机全量：`./gradlew --no-daemon :verifier:verifyAll -PallowLocalFull=true` 或 `uv run --project tools python tools/verify_all.py --allow-local-full`
