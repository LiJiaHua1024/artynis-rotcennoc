# 任务 19 报告：在玩家电脑上生成 Forge 改好的类

## 结论

六条过关条件全部通过。任务 19 工作流 run `52454433537` 的 4 个 job 全部成功；合并前检查任务 07 条件 5（run `52455582783`）与 `main` 基线（run `52281596882`）逐项相同，没有新增失败。

- 条件 1 通过：全新游戏目录（无 `.cache`、无 `-Dartynis.cache.dir`、无 manifest/conflicts 覆盖）下，服务端和客户端都完成首次下载生成并进入世界。mods 里只有 Fabric API、kernel jar、patches jar 和自写 Forge 测试模组 `forge-world-enter-driver-0.1.0.jar`。
- 条件 2 通过：玩家生成缓存里的 166 个 jar、80,832 个类逐个 SHA-256 与开发脚本 `.cache` 完全一致；0 个不一致、0 个缺失、0 个多出，166 个 jar 整文件也一致。不一致数：0，无需解释。开发缓存里多出的 4 个 jar（fabric-api、fabric-installer、forge-userdev、minecraft-client）属于测试启动器，不是内核生成的内容。
- 条件 3 通过：第二次启动校验 186 个文件（283,430,461 字节）耗时 240 ms，不重新生成；截断、追加改动、删除半成品后重做均通过；重映射缓存（forge universal 与模组重映射 jar）截断后也能被发现并重新生成；生成中途 SIGKILL（退出 -9）后重启识别中断并重做；断网时退出码 1，日志列出 4 个缺失文件、官方 URL 和失败原因。
- 条件 4 通过：发布 jar 扫描 0 个 Minecraft 类/资源。kernel jar 152 项，patches jar 51 项；禁止项（`net/minecraft/` 非 forge、`com/mojang/`、`assets/minecraft/`、`data/minecraft/`、`assets/realms/`、嵌套 jar）均为 0。
- 条件 5：数字见下表。
- 条件 6 通过：`:kernel:test`、`:verifier:test` 通过；既有任务 07 条件 1、2、4 全部通过（`task07_c1_c2_c4.json` 的 `passed=true`）；条件 5 与 `main` 基线无新增失败。

## 条件 5 数字

| 项目 | 服务端 job | 客户端 job |
|---|---|---|
| 首次生成耗时（PROVISION_DONE elapsed） | 38,945 ms | 33,068 ms |
| 其中 Forge installer client / server | 19,813 / 17,941 ms | 17,185 / 14,721 ms |
| 首次启动总耗时（到进程退出） | 68,724 ms | 91,116 ms |
| 首次启动网络接收量（/proc/net/dev 非 lo） | 256,953,996 字节 | 257,031,364 字节 |
| 缓存占用（`.artynis-cache` 全目录） | 290,738,694 字节 / 206 文件 | 290,738,684 字节 / 206 文件 |
| 清单跟踪文件 | 186 个 / 283,430,461 字节 | 186 个 / 283,430,461 字节 |
| 直接下载（installer、universal、mcp_config、intermediary） | 13,665,602 字节 | 13,665,602 字节 |
| 之后启动多花的时间（校验清单） | 240 ms（186 文件全量 SHA-256） | 未单独测（同逻辑，服务端已测） |
| 之后启动总耗时（同一目录第二次） | 19,705 ms | 未单独测 |

说明：客户端和服务端都会生成同一份完整缓存（内核两端都读取 client/server 的 SRG jar、mappings 与 Forge 运行库）；首次生成约 24–39 秒，之后每次启动增加约 0.24 秒哈希校验。

## 实现

- 新增 `kernel/.../cache/PlayerCacheProvisioner.java`：首次启动从官方来源下载 Forge 47.4.32 installer、universal jar、mcp_config、Intermediary 到 `<gameDir>/.artynis-cache/downloads`，用游戏自己的 Java（`java.home`）以 `--installClient` / `--installServer` 运行 Forge installer 生成 SRG jar、mappings 和运行库；完成后写 `.artynis-cache-manifest.json`（186 个文件的 size + SHA-256）并删除进行中标记。
- 新增 `kernel/.../cache/CacheStamp.java`：内核自己生成的重映射缓存 jar 也把输出 size + SHA-256 写进 stamp，被截断或改动时重新生成。
- `KernelConfig.cacheDir()`：玩家环境（无 `artynis.cache.dir`）改用 `FabricLoader.getGameDir()/.artynis-cache`；开发/验证器显式传入 `artynis.cache.dir=.cache` 时行为不变；检测到开发缓存已完整（无清单）时跳过玩家生成。
- `ArtynisPatchInstaller.installOnce` 在读取任何缓存文件前调用 `PlayerCacheProvisioner.ensure`。
- 生成器不写任何第三方模组 ID/类名/路径判断；仓库和发布 jar 不含 Minecraft 代码或资源，只运行时从官方 Maven/Forge installer 下载。没有遇到许可或来源阻塞。
- 新增脚本：`tools/verify_task19_player.py`（服务端/客户端首次启动、容错用例）、`tools/verify_task19_cache_parity.py`（逐类哈希对照）、`tools/verify_task19_release_scan.py`（发布物扫描）、`.github/workflows/19-player-side.yml`（4 个 job，同时最多 4 个游戏实例）。

## 条件 6 条件 5 对照

| 指标 | `main` run 52281596882 | `task/19` run 52455582783 |
|---|---|---|
| groups_total | 9 | 9 |
| both_passed | 4 | 4 |
| new_failures_total | 5 | 5 |
| new_failures_non_render | 2 | 2 |
| new_error_groups_non_render | 1 | 1 |
| new_failures_render_d3 | 2 | 2 |

失败分组相同：NR1、NR3（MIXIN_FAILURE_OTHER）、NR6（NEW_ERROR_LOG）、2 个渲染组（RENDER_MOD_D3）。没有新增失败。

## 怎么重跑

- 全部任务 19 检查：推送 `task/19`，或 `gh workflow run 19-player-side.yml --ref task/19 -f mode=all`。
- 单项：`-f mode=server|client|resilience|existing`。
- 本地脚本（在已构建的仓库里）：`uv run --project tools python tools/verify_task19_player.py server --run-dir /tmp/task19-server --out task19-out/server.json`；对照用 `tools/verify_task19_cache_parity.py --dev-cache .cache --player-cache /tmp/task19-server/.artynis-cache --out task19-out/parity.json`；扫描用 `tools/verify_task19_release_scan.py --jars kernel/build/libs/artynis-rotcennoc-kernel-0.1.0.jar patches/build/libs/artynis-rotcennoc-patches-0.1.0.jar --out task19-out/release-scan.json`。
- 合并前条件 5：`gh workflow run 07-mod-loading.yml --ref task/19 -f mode=c5`。
- 原始产物：run 52454433537 的 `task19-server-reports`、`task19-client-reports`、`task19-resilience-reports`、`task19-existing-reports`；run 52455582783 的 `task07-c5-merged`。

## 没做或未测

- 未在真实 Windows 玩家目录上跑（只在 Ubuntu CI 验证；Windows 路径拼接按 Java NIO 实现，未实测）。
- 未测断网时「部分下载成功、Forge installer 中途断网」的报错文案（已测直连下载全部失败；installer 失败路径会把日志尾部带进异常）。
- 未测玩家端用旧版 Java 17 以外的运行时（模组声明 Java >=17，安装器使用同一个 `java.home`）。
