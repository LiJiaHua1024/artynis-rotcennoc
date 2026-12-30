# 联互雅信（Artynis Rotcennoc）

在 Fabric 1.20.1 上运行 Forge 1.20.1 模组的兼容层，方向与 Sinytra Connector 相反。

**目前不能使用。** 项目仍在开发，没有可下载的版本。

*A compatibility layer for running Forge 1.20.1 mods on Fabric 1.20.1. Still in development, no release yet.*

## 现在能做到什么

- 下载量最高的 30 个 Forge 模组中，29 个能启动并进入世界。模组的功能还没有测过。
- 下载量靠前的 Fabric 模组分组运行时，非渲染模组和纯 Fabric 相比没有新增失败。
- 装 Sodium 能进入世界，画面是否正确还没有完整验证。Forge 版 Embeddium 和 Oculus 装不了。
- 游戏测试主要在 Linux 上运行。Windows 上带画面的客户端还没测过。

固定版本：Forge 47.4.32，Fabric Loader 0.20.1，Fabric API 0.92.13+1.20.1，Java 17。

## 做法

- 游戏启动时，把 Forge 对原版方法的改动应用到 Fabric 的 Minecraft 上。和 Fabric 模组冲突的方法单独手写。
- Forge API 使用原件，不重新实现。
- 同一段操作分别在真 Forge 和本项目上运行，比较事件、注册表、NBT、网络包和日志。真 Forge 的结果是唯一的标准。
- 通用代码里不按模组做特殊处理。某个模组需要单独适配时放在 `compat/`，只在装了对应版本时生效。

## 进度

| 阶段 | 状态 |
|---|---|
| 0 试路 | 完成 |
| 1 微内核 | 进行中，剩冻结前审查 |
| 2 验证器 | 完成 |
| 3 拆题 | 题目清单已生成，题目测试未写 |
| 4 大量做题 | 未开始 |
| 5 真实模组循环 | 未开始 |
| 6 验收和发布 | 未开始 |

各阶段的内容和过关条件见 [路线图](docs/ROADMAP.md)，技术决定和理由见 [决定记录](docs/DECISIONS.md)，实验和验收结果在 [reports](reports)。

## 构建

需要 JDK 17，并把 `JAVA_HOME` 指向它。

```
./gradlew build
```

验证器的说明见 [verifier/README.md](verifier/README.md)。

## 协议

LGPL-2.1-only，见 [LICENSE](LICENSE)。

本项目与 Sinytra、MinecraftForge、FabricMC 和 Mojang 均无隶属关系。仓库不包含 Minecraft 的 jar 或完整源码。代码主要由 AI 编写。
