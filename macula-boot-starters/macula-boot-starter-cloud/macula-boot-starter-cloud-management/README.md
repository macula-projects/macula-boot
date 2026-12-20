# 实例配置诊断

## 概览

通过独立的 Actuator 管理端口只读查看 Spring 当前加载的应用配置及来源，并查看打包的 `application.yml` 各文档，包括未激活的环境。与 Sentinel 开关无关。

## 组件坐标与依赖引入

在已启用 Actuator 的应用中引入 `dev.macula.boot:macula-boot-starter-cloud-management`，版本由 Macula Boot 父 POM 管理。

## 使用说明

启用已有管理链并配置独立管理端口，在 `management.endpoints.web.exposure.include` 追加 `applicationconfig`。只允许监控身份 GET `/actuator/applicationconfig`。使用自定义安全链的应用须显式限制该端点。没有传入文件路径、属性名或修改配置的操作。

返回激活环境、声明值、生效值和覆盖来源，以及经过结构化脱敏的各个 YAML 文档。只读固定的类路径资源，重新渲染时不包含注释、原始格式和凭据。只展示允许公开的普通字段，敏感值和无法安全识别的值显示为星号。原生 `env` 的脱敏规则不变。

为支持网关首次发布，标准 WebFlux 路由仅展示简单 ID、lb:// 服务名、单段 Path 前缀、StripPrefix 和数字顺序。其他 URI、请求头参数和复杂过滤器继续脱敏。

## 依赖快照

在已启用独立管理端口和监控身份的应用中，将 `dependencies` 显式加入 `management.endpoints.web.exposure.include`。仅允许监控身份 GET `/actuator/dependencies`。自定义管理链也须限制端口、身份与方法。移除该曝光项并重启即可停采。

根据类路径采集生效路由、Feign 逻辑服务声明、Druid 池状态、Redisson 命令和 RocketMQ 收发。按客户端别名展示聚合值，别名请使用非敏感逻辑名。最多返回 128 项，`truncated` 表示覆盖不完整。每次启动生成独立 `bootId`，同一进程两次快照的 `calls`、`failures`、`totalNanos` 差值用于计算吞吐和平均耗时。未启用 Sentinel 也能采集。

每个条目只包含适用于该依赖的可选读数。采集器只观察现有连接和回调，不主动借用连接、发起 Redis 命令或读取消息正文。未提供的字段按缺测处理。

| 字段 | 指标口径 |
| --- | --- |
| `pool` | Druid 的 `idle` 为已建立的空闲连接，`activePeak` 为该池活跃连接的峰值，`waitMillis` 为累计等待毫秒数。沿用池自身统计周期。 |
| `redis` | `inFlight` 为等待结果的命令数，批次按命令去重。`connections` 为当前已激活的 Netty 通道数，含订阅通道。`reconnects` 按同一客户端节点先断开后恢复的事件计量，首次建连和扩容不计。未恢复节点超过上限时该累计值缺测。 |
| `consumption` | `redeliveries` 统计本次投递时重试次数大于零的消息条数，若批次缺少元数据则此项缺测。`upTo10Ms`、`upTo100Ms`、`upTo1s`、`over1s` 统计消费回调耗时，区间依次为 [0,10]、(10,100]、(100,1000]、(1000,+∞) 毫秒，四项总和等于回调次数。 |

### SQL 和 Redis 操作统计

监控身份可在同一管理端口请求 `GET /actuator/dependencies?details=true`，得到按进程累计的 `databaseOperations` 和 `redisOperations`。默认请求只返回依赖摘要。每类在内存中最多保留 128 组，按总耗时降序返回前 10 组。各自的 `truncated` 表示只展示部分统计。操作行包括客户端别名、SQL 或命令与 Key、调用与失败次数、总耗时和最大耗时，时间单位均为纳秒。重启后从零累计。

Druid 解析单条 SQL，展示表、投影、关联、子查询和普通字面量，无需 MyBatis-Plus 映射。凭据比较支持函数和类型转换，`IN` 行值和子查询按列对应遮盖。预编译占位符保持为 `?`，不读取绑定参数或注释。批处理按一次执行统计。Redisson 按命令提取文本 Key，无需预先登记前缀。网关 JWT 键保留认证来源、租户和普通主体，遮盖令牌标识。多键用 ` | ` 分隔，脚本按 `numkeys` 仅读取显式 KEYS。不会读取 Value、Hash 字段、脚本正文、ARGV 或返回值。

按字段、键段和项目的缓存结构识别 AK、SK、密码、Token 及常用别名。值长 9 个字符及以上遮中间 4 位，5 至 8 位遮 2 位，3 至 4 位遮 1 位，1 至 2 位全部遮盖。普通值、键后缀、凭据首尾在诊断视图可见。缺乏字段语义的随机字符串无法可靠识别，截图请按业务数据处理。其他诊断功能沿用原有策略。

只在内存中按处理后的文本累计。单行上限 4096 个 UTF-16 单元，字节形式的 Key 最多读取 4096 字节，每条命令最多 64 个键。每类明细另有 14 KiB 预算。无法解析、二进制、无键或超限时用原因标记替代明细，不影响总数。

自动装配的 Redisson 客户端使用 `redis`。手工创建的客户端可按需获取 `RedisDependencyCollector`，在 `Redisson.create(config)` 前调用 `customize(config, alias)`，为每个客户端使用唯一、非敏感的固定别名。重复定制同一配置不会安装两次。

## 版权说明

Copyright 2026 Macula，遵循 Apache License 2.0。
