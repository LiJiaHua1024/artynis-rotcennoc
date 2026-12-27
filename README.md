# 联互雅信（Artynis Rotcennoc）

在 Fabric 1.20.1 上运行 Forge 1.20.1 模组的兼容层，方向与 Sinytra Connector 相反。

**目前不能使用。** 项目处于早期开发。Forge 已能在 Fabric 上启动并进入世界，但还不能加载 Forge 模组，也没有可下载的版本。

*A compatibility layer for running Forge 1.20.1 mods on Fabric 1.20.1. Early development: Forge itself starts on Fabric, but no Forge mod can be loaded yet.*

## 做法

- 游戏启动时，把 Forge 对原版方法的改动应用到 Fabric 的 Minecraft 上。和 Fabric 模组冲突的方法单独手写。
- Forge API 使用原件，不重新实现。
- 同一段操作分别在真 Forge 和本项目上运行，比较事件、注册表、NBT、网络包和日志。真 Forge 的结果是唯一的标准。
- 不为单个模组写特殊处理。

## 进度

| 阶段 | 状态 |
|---|---|
| 0 试路 | 完成 |
| 1 微内核 | 进行中，共 8 段，前 2 段完成 |
| 2 验证器 | 服务端完成，客户端进行中 |
| 3 拆题 | 未开始 |
| 4 实现冲突方法，为改动写测试 | 未开始 |
| 5 真实模组测试 | 未开始 |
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
