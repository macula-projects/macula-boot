# 实例配置诊断

## 概览

通过独立的 Actuator 管理端口只读查看 Spring 当前加载的应用配置及来源，并查看打包的 `application.yml` 各文档，包括未激活的环境。与 Sentinel 开关无关。

## 组件坐标与依赖引入

在已启用 Actuator 的应用中引入 `dev.macula.boot:macula-boot-starter-cloud-management`，版本由 Macula Boot 父 POM 管理。

## 使用说明

启用已有管理链并配置独立管理端口，在 `management.endpoints.web.exposure.include` 追加 `applicationconfig`。只允许管理身份 GET `/actuator/applicationconfig`。使用自定义安全链的应用须显式限制该端点。没有传入文件路径、属性名或修改配置的操作。

返回激活环境、声明值、生效值和覆盖来源，以及经过结构化脱敏的各个 YAML 文档。只读固定的类路径资源，重新渲染时不包含注释、原始格式和凭据。只展示允许公开的普通字段，敏感值和无法安全识别的值显示为星号。原生 `env` 的脱敏规则不变。

为支持网关首次发布，标准 WebFlux 路由仅展示简单 ID、lb:// 服务名、单段 Path 前缀、StripPrefix 和数字顺序。其他 URI、请求头参数和复杂过滤器继续脱敏。

## 中间件配置访问

Governance 从独立管理端口读取当前运行实例的数据库、Redis 和 RocketMQ 生效连接。此端点含实际连接凭据，默认关闭。仅在隔离管理网络中开放，生产环境使用 TLS 或加密网络，并关闭反向代理、追踪和应用日志中的请求认证头与响应正文记录。禁止通过业务网关或浏览器转发。

1. 用 `MACULA_SECURITY_MANAGEMENT_USERNAME` 和 `MACULA_SECURITY_MANAGEMENT_PASSWORD` 注入统一管理账号。
2. 在 `management.endpoints.web.exposure.include` 中显式列出 `middlewareconfig`。通配符不会启用，排除项优先。只授权管理账号 GET 并保留 no-store。
3. 在平台接入按租户填写相同的管理凭据。单独停用此端点时移除曝光项并重启。

Governance 使用 HTTP Basic 调用 `GET /actuator/middlewareconfig?nonce=<随机标识>`。每次请求使用 `MiddlewareConfigSnapshot.newNonce()` 生成的 32 字节随机数，采用无填充 Base64URL 编码。实例拒绝缺失、无效或 30 秒内重复的标识。成功返回 `nonce`、`service`、`profile`、`bootId`、`generation` 和 `values`，只供治理端本次操作使用。治理端必须核实租户下的实例归属、请求标识、服务和环境，确认变更前重新核对进程与刷新序号。响应不进入缓存。

可选参数 `migrations=list` 返回当前实例制品的 `migrations.files`，每项包括 `script`、`sha256` 和 `bytes`。用新的单次标识及 `migrations=<清单中的 SHA-256>` 获取同一清单及单个 `migrations.sql`。普通查询不读取文件也不返回该字段。仅识别唯一 Spring Boot 启动类所在可执行 JAR 的 `BOOT-INF/classes/db/migration/` 或该应用编译目录下的 `db/migration/`。只读直接位于其中的标准 B、V、R UTF-8 SQL，排除依赖、回调和子目录。不接受路径、文件名或客户端指定的类路径。单文件上限 2 MiB，合计 512 个文件、16 MiB。清单无文件与未升级端点缺少此字段的含义不同。

清单的 `checksum` 供 Governance 对照 Flyway 默认 UTF-8 SQL 执行记录，忽略起始 BOM 及换行。旧清单缺失该值时无法判定可重复脚本是否变化。管理端响应仅供 Governance 内部验证，脚本原文可能含业务数据。治理端应核对文件名和原始字节摘要，独立授权列表与详情，禁止记录正文。查看脚本不会触发 Flyway，也不能代替迁移执行前的发布校验。

环境只接受 `local`、`docker`、`dev`、`test`、`stg`、`pet`、`prd` 中的一项，`docker` 与 `local` 同时激活时按 `docker` 处理。无法确认环境或读取中发生刷新时返回 503。实例会在 Spring Cloud 发布 `EnvironmentChangeEvent` 时增加序号。采集仅依据 Spring 当前激活的配置源，按绑定优先级处理启动参数、环境变量、Nacos 与占位符。程序自行创建或修改的客户端参数无法据此推断。

| 连接 | 允许的范围 |
| --- | --- |
| 数据库 | `spring.datasource`、`spring.datasource.druid` 和其命名数据源、`spring.datasource.dynamic.datasource.<别名>` 的 URL、用户名与密码，最多 32 个库。 |
| Flyway | 仅投影人工迁移可识别的选项。未支持的选项产生 `spring.flyway.unsupported=true` 并阻止迁移。关闭启动迁移仍可进行人工迁移。 |
| Redis | 普通应用读取 `spring.data.redis`。网关分别读取 `spring.redis`、`spring.redis.system`。每条连接仅管理其选定的逻辑库，两个客户端的凭据和库号互不继承。快照已移除 Redis 运维前缀和独占声明，需与 Governance 同步升级。依赖前缀隔离的环境须先分库或分实例。 |
| RocketMQ | NameServer、生产和消费的命名空间、认证及 TLS 配置、轨迹 Topic。使用 `macula.middleware.rocketmq` 下的 `topics`、`groups`、`broker-ports` 限定范围。只有独占资源才能设置 `dedicated=true`。 |

仅发送白名单字段，连接字段合计限 60 KiB。无法解析的占位符、连接歧义、超限数据或不支持的配置使用对应域的 `unsupported=true` 标记，不回退到本机默认连接。缺失连接不会根据其他环境或打包文档推测。应用可提供自定义 `MiddlewareConfigEndpoint` Bean 替换默认实现，并须保持以上安全边界。

## 依赖快照

在已启用独立管理端口和管理身份的应用中，将 `dependencies` 显式加入 `management.endpoints.web.exposure.include`。仅允许管理身份 GET `/actuator/dependencies`。自定义管理链也须限制端口、身份与方法。移除该曝光项并重启即可停采。

根据类路径采集生效路由、Feign 逻辑服务声明、Druid 池状态、Redisson 命令和 RocketMQ 收发。按客户端别名展示聚合值，别名请使用非敏感逻辑名。最多返回 128 项，`truncated` 表示覆盖不完整。每次启动生成独立 `bootId`，同一进程两次快照的 `calls`、`failures`、`totalNanos` 差值用于计算吞吐和平均耗时。未启用 Sentinel 也能采集。

每个条目只包含适用于该依赖的可选读数。采集器只观察现有连接和回调，不主动借用连接、发起 Redis 命令或读取消息正文。未提供的字段按缺测处理。

| 字段 | 指标口径 |
| --- | --- |
| `pool` | Druid 的 `idle` 为已建立的空闲连接，`activePeak` 为该池活跃连接的峰值，`waitMillis` 为累计等待毫秒数。沿用池自身统计周期。 |
| `redis` | `inFlight` 为等待结果的命令数，批次按命令去重。`connections` 为当前已激活的 Netty 通道数，含订阅通道。`reconnects` 按同一客户端节点先断开后恢复的事件计量，首次建连和扩容不计。未恢复节点超过上限时该累计值缺测。 |
| `consumption` | `redeliveries` 统计本次投递时重试次数大于零的消息条数，若批次缺少元数据则此项缺测。`upTo10Ms`、`upTo100Ms`、`upTo1s`、`over1s` 统计消费回调耗时，区间依次为 [0,10]、(10,100]、(100,1000]、(1000,+∞) 毫秒，四项总和等于回调次数。 |

### SQL 和 Redis 操作统计

管理身份可在同一管理端口请求 `GET /actuator/dependencies?details=true`，得到按进程累计的 `databaseOperations` 和 `redisOperations`。默认请求只返回依赖摘要。每类在内存中最多保留 128 组，按总耗时降序返回前 10 组。各自的 `truncated` 表示只展示部分统计。操作行包括客户端别名、SQL 或命令与 Key、调用与失败次数、总耗时和最大耗时，时间单位均为纳秒。重启后从零累计。

Druid 解析单条 SQL，展示表、投影、关联、子查询和普通字面量，无需 MyBatis-Plus 映射。凭据比较支持函数和类型转换，`IN` 行值和子查询按列对应遮盖。预编译占位符保持为 `?`，不读取绑定参数或注释。批处理按一次执行统计。Redisson 按命令提取文本 Key，无需预先登记前缀。网关 JWT 键保留认证来源、租户和普通主体，遮盖令牌标识。多键用 ` | ` 分隔，脚本按 `numkeys` 仅读取显式 KEYS。不会读取 Value、Hash 字段、脚本正文、ARGV 或返回值。

按字段、键段和项目的缓存结构识别 AK、SK、密码、Token 及常用别名。值长 9 个字符及以上遮中间 4 位，5 至 8 位遮 2 位，3 至 4 位遮 1 位，1 至 2 位全部遮盖。普通值、键后缀、凭据首尾在诊断视图可见。缺乏字段语义的随机字符串无法可靠识别，截图请按业务数据处理。其他诊断功能沿用原有策略。

只在内存中按处理后的文本累计。单行上限 4096 个 UTF-16 单元，字节形式的 Key 最多读取 4096 字节，每条命令最多 64 个键。每类明细另有 14 KiB 预算。无法解析、二进制、无键或超限时用原因标记替代明细，不影响总数。

自动装配的 Redisson 客户端使用 `redis`。手工创建的客户端可按需获取 `RedisDependencyCollector`，在 `Redisson.create(config)` 前调用 `customize(config, alias)`，为每个客户端使用唯一、非敏感的固定别名。重复定制同一配置不会安装两次。

## 版权说明

Copyright 2026 Macula，遵循 Apache License 2.0。
