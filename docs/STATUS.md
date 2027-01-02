# 当前状态

更新：2027-01-02

- 阶段 0 试路：过关
- 阶段 1 微内核：过关，接口已冻结（2027-01-01）。三轮冻结前审查做完（任务 25、26、33、34）。30 个下载量最高的真实 Forge 模组里 29 个能启动并进入世界（功能没测）
- 阶段 2 验证器：服务端、快速模式、客户端通过
- 阶段 3 拆题：进行中，见 ROADMAP 阶段 3
- 最近一次审阅：`reports/37-38-review.md`。任务 37、38 通过并合入 `main`
- 执行者：按任务分派，见 D14
- 仓库：https://github.com/LiJiaHua1024/artynis-rotcennoc ，公开

## 现在做

| 任务 | 分支 | 状态 |
|---|---|---|
<<<<<<< HEAD
| `tasks/36-question-trial.md`（写题） | 底座 `stage3/trial`，写题分支 `q/<编号>-<批次>` | 1–4 号题单做完，5、6 号第 2 批起在做（`reports/36-question-trial.md`） |
=======
| `tasks/36-question-trial.md`（写题） | 底座 `stage3/trial`，写题分支 `q/<编号>-<批次>` | 1–4 号题单做完，5、6 号做了第 1 批；新增 345 道，328 `PASS`（`reports/36-question-trial.md`） |
| `tasks/37-question-judge-fixes.md`（修写题暴露的判分器缺陷） | `task/37` | 9 项已完并过验，待审阅验收（`reports/37-question-judge-fixes.md`） |
| `tasks/38-suspected-kernel-bugs.md`（查 8 道疑似内核缺陷） | `task/38` | 待派发 |
>>>>>>> origin/task/37

用户说「验收 N」时验收任务 N。

## 接下来

1. 写好的题合进 `stage3/trial`，用合并后的判分器全部完整重判，再随机抽 30 道读场景源码（ROADMAP 阶段 3 过关条件 3）。
2. 归类写题人放弃的题（36 报告末节）：能判的退回题单重写，其余写原因进豁免或不适用清单。Q0684 的场景要按目标区块过滤事件（`reports/38-suspected-kernel-bugs.md`）。
3. 耦合改动成组撤回（952 道服务端题里 242 道），然后是客户端题和冲突题。

开放贡献前：限流和 fork 过滤、判分提速（D34）、挑错和 `join.txt`（D33）、启动日志写明适配关掉的改动。

## 已知的坑

- 适配自动合并的开关 `COMPAT_AUTOMERGE` 没打开。开放贡献要做的几项完成前不开
- `compat-pr.yml` 还没用 `main` 上的真实 PR 走过一遍
- Fabric mixin 用 `@Overwrite` 盖掉 Forge 新增方法、又没有适配时，游戏启动崩溃
- Forge 版 Embeddium 和 Oculus 装不了；Sodium 和 Embeddium 的画面显示没有完整验过
- 考试半 25 条没解决的注入里 8 条丢功能，其中 `zume` 的 5 条要靠 `compat/` 适配
- Windows 有桌面的客户端进世界没测
- 一台 `ubuntu-latest` 只开 1 个游戏实例最快
- 任务 08 工作流重跑失败任务时，下游可能下载到第一次的旧产物，要开新运行
- 前 100 模组检查对渲染组失败仍放行。embeddium 的放行在 `task/35` 上已去掉，未合入（`reports/34-review.md`）
- 两处描述符和原版不同的 Forge 新增 lambda 没有改挂（`RegistrySynchronization`、`SpriteLoader`，见 38 报告末节）
