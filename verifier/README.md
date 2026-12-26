# 验证器

游戏里的场景把发生的事写成记录，比较程序在游戏外对比真 Forge 和被测一方的两份记录。

已有的是核心：`TraceWriter` 写记录，`TraceReader` 检查记录是否完整，`TraceComparator` 比较，`CompareMain` 是命令行入口。它们不依赖 Minecraft。

## 运行

```
CompareMain <scenarios.txt> <forge-dir> <actual-dir> <rules.json> <report.json>
```

每个场景一个 `<场景名>.jsonl`。`scenarios.txt` 每行一个场景名，少跑或多跑都会被发现。

| 退出码 | 含义 |
|---|---|
| 0 | 全部通过 |
| 1 | 至少一个场景和 Forge 不同，包括崩溃、没跑完、没有记录 |
| 2 | 结果不可信：Forge 那边没跑完、记录为空、场景对不上 |

检查「改坏的版本有没有被抓到」时，要同时看报告里的 `cause`。环境没启动起来也会得到 1，原因是 `NO_TRACE` 或 `INCOMPLETE`，这不算抓到。

## 记录怎么写

- 场景正常结束调用 `complete()`，抛出异常调用 `crash(e)`。两个都没调用，记录会被判为没跑完。
- `tick` 从场景开始时算起。
- `channel` 按线程分，例如 `server`、`network`。同一频道内严格比较顺序，不同频道之间不比较先后，所以同一线程上的事必须放在同一频道。
- 数值要带上类型。整数直接写；float 写成 `"5.5f"`，double 写成 `"5.5d"`，NBT 数值用 SNBT 写法，例如 `"1b"`。`1` 和 `1.0` 会被判为不同。
- 集合本身没有固定顺序时，记录前先排序。
- 日志的 WARN 和 ERROR 也作为记录写进来，不另外比较。

## 规则

`rules.json` 是数组，用来处理真 Forge 自己跑两次也会变的内容：

```json
[
  {
    "kind": "event",
    "name": "LivingDamageEvent",
    "path": "entity/uuid",
    "mode": "ALIAS",
    "domain": "entity",
    "reason": "实体 UUID 每次随机"
  }
]
```

- `ALIAS` 把随机身份按出现顺序编号，仍会检查「前后是不是同一个实体」。有身份含义的内容都用它。
- `IGNORE` 只用于没有这种关系的内容，例如真实时间。字段仍必须存在，类型也必须相同。
- 规则要写明类别、名称、字段和理由，不能忽略整条记录。`path` 里的 `*` 匹配一层。
- 能通过固定种子消除的差别，就不要写规则。

## 客户端扩展预留

记录格式 1 已为后续客户端校验留出位置，无需修改核心比较程序：

- `header.side`：服务端使用 `forge-server` / `actual-server`，客户端使用 `forge-client` / `actual-client`。
- `entry.ch`：服务端使用 `server`、`network`、`async`，客户端可增加 `client`、`render` 频道。
- `entry.kind`：服务端使用 `event`、`return`、`registry`、`block_nbt`、`entity_nbt`、`item_nbt`、`packet`、`log`，客户端可扩展 `screen`、`mixin_audit`、`screenshot` 等类别。

## 一条命令全量自检

在仓库根目录设 `JAVA_HOME` 为 JDK 17 后运行：

```powershell
$env:JAVA_HOME = 'C:\Program Files\Java\jdk-17'
.\gradlew.bat --no-daemon :verifier:verifyAll
```

该命令依次执行全部单元测试、20 次连续真 Forge 对拍、全部单处补丁撤回检验、36 项盲测对抗改坏版本检验以及 100 次真实记录随机扰动校验。

