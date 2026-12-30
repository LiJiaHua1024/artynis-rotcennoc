# 当前状态

更新：2026-12-30

- 阶段 0 试路：过关
- 阶段 1 微内核：进行中，冻结前审查进行中（`task/26-errors` 已提交出错处理缺陷复现测试，等待失败运行确认）
- 阶段 2 验证器：服务端、快速模式、客户端通过
- 最近一次审阅：`reports/23-29-review.md`。任务 23、24、27、28、29 通过并合入 `main`
- 执行者：按任务分派，见 D14
- 仓库：https://github.com/LiJiaHua1024/artynis-rotcennoc ，公开

## 现在做

| 任务 | 分支 | 状态 |
|---|---|---|
| `tasks/26-freeze-review.md`（`errors` 出错处理） | `task/26-errors` | 进行中：已提交 E1–E6 复现测试与 `26-errors.yml`，跑修复前失败基线 |
| `tasks/25-freeze-sabotage.md`、`tasks/30`、`tasks/31` | 各自任务分支 | 并行或待开 |

用户说「验收 N」时验收任务 N。

## 之后

1. 在 Actions 上确认 E1–E6 修复前复现失败运行号，再单独提交 `kernel/` 修复并确认通过运行号
2. 跑任务 07 条件 1–5（并发游戏任务不超过 4 个），核对与 `main` 比无新增失败，写 `reports/26-errors.md`
3. 冻结审查一轮无新问题后冻结内核（D23），进入阶段 3

## 已知的坑

- 适配自动合并的开关 `COMPAT_AUTOMERGE` 没打开，任务 30 堵上前不开
- 题目的撤回清单还没按拆题清单核对（任务 31）
- 内核渲染桥、类层级字节码读取、反射异常解包、缓存清单校验共 6 组出错处理缺陷正在 `task/26-errors` 修复
- Forge 版 Embeddium 和 Oculus 装不了；Sodium 和 Embeddium 的画面显示没有完整验过
- Windows 有桌面的客户端进世界没测
- 一台 `ubuntu-latest` 只开 1 个游戏实例最快
