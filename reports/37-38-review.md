# 任务 37、38 审阅

2027-01-02，审阅者。两个任务都通过。合并到 `accept/37-38` 后在合并结果上跑 `full.yml` 和 `12-judge-selftest.yml`，通过后快进 `main`。

## 任务 37（判分器）

结论：通过。9 项都有运行号，数字和原始产物对得上。

- 改动范围：38 个文件，全在 `verifier/`、`tools/`、自己的工作流、报告和 STATUS。`kernel/`、`patches/`、`verifier/rules.json` 没动。`question-exemptions.json` 只多出 Q0011–Q0015 的 `CrashReport`、`CrashReportCategory` 放行。禁用名单只把 `net/minecraftforge/resource/*` 收窄成 `PathPackResources*`、`ResourcePackLoader*`。
- 运行 53284636065（`410d61e`，下载核对）：
  - 作弊样本 21 个，20 个 `REJECT_CHEAT`，`cheat_4_fixed_string_only` 为 `FAIL_TEST`，都没通过；`c4-cheats-report.json` `passed=true`。
  - 写题分支改 `question-exemptions.json` 自批豁免：`REJECT_CHEAT`。
  - 3 道样题和 3 份写弱版：`c3-samples-and-weak-report.json` `passed=true`。
  - `stage3/trial` 79e910f 完整重判：32/32 `PASS`，Q1112、Q0622 也过了。
- 自测 53281795407（`8413650`）通过。
- 中间名只在本项目一侧对拍时换成 Mojang 名，真 Forge 两次一致性和撤回检查不换；换名后字段照常比较。
- 限度：每道题的实体编号复位到 `100000 + 题号×1000` 起的区间，一道题生成超过 1000 个实体会和下一道的区间重叠，目前没有题到这个量。

## 任务 38（疑似内核缺陷）

结论：通过。8 道里 7 道修复，Q0684 是场景不稳定。

| 题 | 原因 | 级别 | 审阅意见 |
|---|---|---|---|
| Q1106 | Fabric API `fabric-recipe-api-v1` 在 `Ingredient#fromNetwork` 开头拦截，遇到 Forge 自定义原料直接抛异常 | P0 | 证据是 `moonlight` 注册了带网络读写的 Forge 自定义原料。没证明它的配方实际用上了；Forge 自带的 `forge:nbt` 等原料同样受影响，联机同步配方会断开，级别成立 |
| Q1009 | Forge 和 Fabric API 各加一条击退抗性修饰器，重复 | P1 | 证据是 `mythic-upgrades`、`enderite-cj-edition` 的字节码摘录（运行 53287732547、53288165926），审阅没有重新下载这两个模组核对 |
| Q1006 | `RecipeConflictMixin` 多读一遍容器槽位 | P3 | 修法改成复用同一次读取，正确 |
| Q0535 | Fabric API 资源条件模块在同步执行器下清掉线程变量，纯 Fabric 也崩 | P3 | 修法反射读 Fabric API 内部类 `ResourceConditionsImpl.CURRENT_REGISTRIES`。D2 钉了 Fabric API 版本，升级时要重查 |
| Q0461 | 名字转换没处理注解属性名 | P3 | 升了 `MOD_REMAP_SCHEMA_VERSION` |
| Q0462 | 补丁引擎没把 Forge 新增的 lambda 改挂到原版对应的 lambda | P3 | 改动在内核，回归全过。两处描述符不同的没改挂，记进 STATUS |
| Q0698 | `EntityFluidBridge` 多调用一次 `level()` | P3 | 正确 |
| Q0684 | 场景监听全局区块加载事件，场地外环区块异步加载，真 Forge 上也不稳定 | 不算缺陷 | 运行 53279024626 里这道判 `REJECT_CHEAT`（对照撤回不一致），和不稳定的说法一致。场景交回写题人改 |

回归（下载核对，提交 `553f3fa`，内核和补丁代码在 `c398321` 之后没再改）：
- 7 个写题分支（53279024626）：原 `PASS` 的题全部仍 `PASS`；`q/4-08` 剩 Q0576、Q1341（中间名，任务 37 已修），`q/4-03` 剩 Q0684。
- 前 100 模组 c5（53279025191）：9/9 组，`new_failures_total=0`，对照 `main` 的 53069134178 同样 9/9。
- `full.yml`（53279030843）、`12-judge-selftest.yml`（53279034236）通过。

P3 也修了，是因为任务书写的是“缺陷就修”，和 D23“P3 只记录”不一致。这次的修复都小，回归也过了，保留。以后的任务书按 D23 写。

## 重跑

```
gh workflow run 37-question-judge-fixes.yml -R LiJiaHua1024/artynis-rotcennoc --ref accept/37-38 -f mode=final-all
gh workflow run full.yml -R LiJiaHua1024/artynis-rotcennoc --ref accept/37-38
gh workflow run 12-judge-selftest.yml -R LiJiaHua1024/artynis-rotcennoc --ref accept/37-38
```
