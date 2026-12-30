# compat 适配提交格式（判分器 `tools/compat_judge.py`）

一个 PR 只新增一个目录 `compat/<目录>/`。目录名用小写字母、数字、`-`、`_`，适配 `id` 等于目录名把 `-` 换成 `_`。
已合并的目录由人改（模组出新版本就开新目录），同一模组版本只能有一个适配。

```
compat/<目录>/
  compat-spec.json                                  目标模组、依赖、下载地址和哈希
  script.json                                       操作脚本
  src/main/resources/META-INF/artynis-compat.json   内核读取的适配声明（格式见 reports/18-adapter-interface.md）
  src/main/resources/<名字>.mixins.json             条件 mixin（可选）
  src/main/java/**.java                             代码型适配（可选）
  README.md                                         说明（可选）
```

其他文件类型（包括 `build.gradle`、jar、符号链接）一律拒绝。判分器用自己的命令编译（`javac -proc:none`）。
可编译依赖：kernel 的 `kernel.api.compat`、ASM、Sponge Mixin、SLF4J。包名必须含 `compat.<id>`，mixin 配置名以 `<id>` 开头。
代码里不许用：文件、网络、进程、反射、环境变量和系统属性、时钟、随机数、内核内部类、Mixin 的全局接口、
`@Overwrite` 和 `@Redirect`（D8）、`context.environment()`（只判服务端，代码不许分端行事）。
`CompatModView` 只能用字面量查询声明过的目标模组。类转换器只能改 Minecraft 的类。适配类不许和目标模组的类重名。

## compat-spec.json

```json
{
  "format": 1,
  "targets": [
    {"mod_id": "examplemod", "loader": "fabric", "version": "1.2.3+1.20.1",
     "source": {"type": "modrinth", "project_id": "AbCdEfGh", "version_id": "IjKlMnOp",
                "url": "https://cdn.modrinth.com/data/AbCdEfGh/versions/IjKlMnOp/examplemod-1.2.3.jar",
                "sha512": "128 位小写十六进制"}}
  ],
  "dependencies": []
}
```

- `loader`：`fabric` 或 `forge`，所有目标相同。混合组合没有单一的原加载器，由人决定（D30）。
- `version`：jar 里声明的版本原文。声明里的 `version_range` 必须只匹配这一个版本：Fabric 写 `=1.2.3+1.20.1`，Forge 写 `[1.2.3]`。
- 目标按 Modrinth 项目 ID 的 SHA-256 首位分组，0 到 3 是保留组（D22），直接拒绝。
- `dependencies` 只能是目标（直接或间接）声明为必需的模组，字段同 `targets`，去掉 `loader`。Fabric API 已自带。
- `fixture` 来源（`{"type": "fixture", "name": ..., "tree": ...}`）指 `verifier/compat-fixtures/` 里的样例模组，只用于自测和演练。

## script.json

```json
{"format": 1, "radius": 8, "steps": [ {"op": "command", "cmd": "setblock ~0 ~0 ~0 minecraft:stone"}, ... ]}
```

位置都相对场地原点（每次判分随机），水平不超过 `radius`。总刻数不超过 1200，步数不超过 200。

| 操作 | 字段 | 说明 |
|---|---|---|
| `command` | `cmd` | 只允许改世界和实体的命令（setblock、summon、damage、data、effect 等） |
| `summon` | `ref, type, pos, nbt?, yaw?` | 生成实体，`ref` 供后面引用 |
| `player` | `ref, pos, gamemode?, yaw?, pitch?` | 脚本玩家，不在世界的玩家列表里 |
| `hold` | `ref, hand(main/off), item, count?, nbt?` | 手里放物品 |
| `use_item` / `use_item_on` | `ref, hand` / 另加 `pos, face` | 玩家右键 |
| `start_using` / `stop_using` / `release_using` | `ref, hand?` | 任意生物的物品使用 |
| `attack` / `interact` / `break_block` / `move` | `ref, target? pos?` | 玩家动作和传送 |
| `tick` | `count(1-200)` | 等待 |
| `read_block` | `label, pos, nbt?` | 方块状态（和方块实体 NBT） |
| `read_entity` | `label, ref, nbt_keys?` | 位置、生命、格挡、攀爬、手持物、效果等 |
| `read_entities` / `read_inventory` / `read_score` | 见 `tools/compat_lib/script.py` | |

至少一个 `read_` 操作。Forge 独有的数据（`ForgeData`、`ForgeCaps`、`forge:` 前缀的键和属性、UUID）比较时忽略。

## 过关要求

1. 范围和格式：上面的规则。
2. 目标：下载地址、哈希、项目、版本与 Modrinth 一致，jar 里的模组 ID 和版本与声明一致。
3. 编译通过；禁用调用扫描（文件、网络、反射、环境变量、内核内部类、识别判分环境）为零。
4. 脚本在目标模组自己的加载器上跑两遍结果相同；去掉目标模组后读到的结果不同。
5. Fabric + Artynis 带适配的结果和原加载器相同，声明的每条规则和转换都生效。
6. 去掉适配后结果不同或跑不完。适配有多个部分时（每条规则、每个条件 mixin、入口代码各算一部分，规则和 mixin
   合计最多 8 个），单独去掉任意一部分也要如此。脚本看不出差别的部分，机器没法判，交给人。
7. 把目标版本改掉后，适配不启用并写日志。
8. 适配生成的字节码里没有新的禁用引用；日志没有多出的 ERROR；验证器的服务端场景没有新增失败。

本地无法判分。开 PR 后由 `Compat PR` 工作流运行，结果在 PR 的 `compat-judge` 状态里。
