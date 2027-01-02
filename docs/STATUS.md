# 当前状态

更新：2027-01-02

- 阶段 0 试路：过关
- 阶段 1 微内核：过关，接口已冻结（2027-01-01）。三轮冻结前审查做完（任务 25、26、33、34）。30 个下载量最高的真实 Forge 模组里 29 个能启动并进入世界（功能没测）
- 阶段 2 验证器：服务端、快速模式、客户端通过
- 最近一次审阅：`reports/34-review.md`。任务 34 通过并合入 `main`
- 执行者：按任务分派，见 D14
- 仓库：https://github.com/LiJiaHua1024/artynis-rotcennoc ，公开

## 现在做

| 任务 | 分支 | 状态 |
|---|---|---|
| `tasks/35-question-test-framework.md`（写题工具和自动撤回） | `task/35` | 第二轮返工完成待验收（默认禁止白名单、AUTHORING、n1/n2、stage3/trial 重扫与一轮顾问修补已复验，见 `reports/35-question-framework.md`） |

用户说「验收 N」时验收任务 N。之后：试写 40 道服务端题，过了再放量（D35）。

## 之后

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
- 前 100 模组检查对渲染组失败仍放行。embeddium 现在能过（任务 34 的 T34A-5 修复），要去掉它的放行（`reports/34-review.md`）
