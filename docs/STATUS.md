# 当前状态

更新：2026-12-26

- 阶段 0 试路：过关
- 阶段 1 微内核：第 1 段（补丁引擎）通过，第 2 段进行中
- 阶段 2 验证器：服务端部分通过，客户端部分未开始
- 远程测试：通过，审阅见 `reports/04-review.md`
- 执行者：Gemini 4 Neon
- 仓库：https://github.com/LiJiaHua1024/artynis-rotcennoc ，公开

## 现在做，两个会话同时进行

| 任务 | 分支 | 文件夹 | 可以写的目录 |
|---|---|---|---|
| `tasks/05-forge-bootstrap.md` | `task/05` | `E:\artynis-05` | `kernel/`、`patches/`、`tools/` |
| `tasks/06-fast-verifier.md` | `task/06` | `E:\artynis-06` | `verifier/`、`testmods/` |

- 两边都可以在 `.github/workflows/` 新增自己的文件，文件名以任务编号开头，不改已有的工作流
- 每个任务同时运行的 Actions 作业不超过 9 个
- 需要查 Forge 或 Minecraft 的类时，读 `E:\artynis-rotcennoc\.cache` 里已下载的文件，只读不写

## 进度

- 任务 05：进行中（未完成）。做到：条件 1（D17+真 Forge 全类比对 0 意外差异，run `51949066037`）与条件 2（双端跨类引用 0 未归类，run `51956642761`）已过；双端完整引导通过（9 个 FML/EventBus 替代类、0 改 `forge-universal`）；条件 3（1,200 刻世界运行/保存/重启/日志对比）与条件 4（生命周期事件顺序+全注册表对拍）脚本及 `MainShutdownThreadMixin` 已推（`d0c2076`），条件 3–6 待验证。下一步：查 Actions `step4-worldrun`+`step5-parity` 结果并修任何多余 WARN/ERROR 或事件/注册表差异；重跑条件 5（Fabric API + Top 100 分组 Mixin 审计）；补条件 6 一条命令全跑并在 Actions 验收 1–5；写 `reports/05-forge-bootstrap.md`（60–120 行）。试过不行：`CoreModEngine` 启动缺 `Launcher.INSTANCE` 报 NPE（改 `coreModProvider=null` 由 `ForgeCoreModEngine` 预应用）；`SecureJar.from()` 缺系统类路径 `UnionFileSystemProvider`（改 `ZipSecureJar`）；AT `+f` 对原版非 final 方法加 `ACC_FINAL` 破坏 Fabric API `CustomIngredientImpl`（改为不加 `ACC_FINAL`）；删 `LootDataManager#method_51195` 破坏 Fabric API `LootManagerMixin`（改保留+`LootDataTypeMixin` 桥接）；编译期访问私有 `NetworkedRegistryData` 失败（改反射）。在跑 Actions：`d0c2076` 的 `Task 05 Forge Bootstrap`（`51958789551`）与 `Fast Check`（`51958789493`），本提交推送后会触发新一次同名工作流替代继续执行。
- 任务 06：未开始

## 等待决定

无

## 已知的坑

- 验证器是 Forge 模组，内核能加载 Forge 模组之后才能检查我们这边
- 一台 `ubuntu-latest` 只开 1 个游戏实例最快
- `full.yml` 可以对任务分支手动触发：`gh workflow run full.yml --ref task/05 -f suite=task02`
