# Plan: 中间件运维只看当前环境的生效配置 (from spec.md 2026-12-22)

## Files that change
Macula Boot 仓库。另一仓文件列在同名计划，步骤和验证共同适用。
- `macula-boot-parent/pom.xml`
- `macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-management/pom.xml`
- `macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-management/README.md`
- `macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-management/src/main/java/dev/macula/boot/starter/cloud/management/ApplicationConfigAutoConfiguration.java`
- `macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-management/src/main/java/dev/macula/boot/starter/cloud/management/MiddlewareConfigSnapshot.java`
- `macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-management/src/main/java/dev/macula/boot/starter/cloud/management/MiddlewareConfigEnvelope.java`
- `macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-management/src/main/java/dev/macula/boot/starter/cloud/management/EffectiveConnections.java`
- `macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-management/src/test/java/dev/macula/boot/starter/cloud/management/ApplicationConfigAutoConfigurationTest.java`
- `macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-management/src/test/java/dev/macula/boot/starter/cloud/management/MiddlewareConfigEnvelopeTest.java`
- `macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-management/src/test/java/dev/macula/boot/starter/cloud/management/EffectiveConnectionsTest.java`
- `macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-management/src/test/java/dev/macula/boot/starter/cloud/management/MiddlewareConfigEndpointIT.java`
- `macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-management/src/main/java/dev/macula/boot/starter/cloud/management/ApplicationConfigEndpoint.java`
- `macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-management/src/test/java/dev/macula/boot/starter/cloud/management/ApplicationConfigEndpointTest.java`

## Order of work
1. Boot 沿用现有 GET /actuator/applicationconfig 和监控身份，普通请求返回原有脱敏视图。仅当接入服务配置专用文件且 Governance 提供一次性 middlewareNonce 时返回加密连接信息。默认关闭，可覆盖，缺类、未接入、缺密钥或无效请求均不返回原文。保持原 Java 调用兼容。父 POM 统一 Nimbus JOSE + JWT 10.9.1，不改安全链、角色、授权规则和其他端点。
2. EffectiveConnections 用 Spring Environment 与 Binder 按白名单取当前值，包含默认库、Druid 及 dynamic 别名、现有 Flyway 选项、Redis、RocketMQ 和资源范围。仅解析已激活层，含环境变量、启动参数、Nacos 刷新与占位符。保留普通 spring.data.redis。Gateway 按实际绑定的 spring.redis 和 spring.redis.system 分别形成 redis 与 sysRedis，地址、凭据、前缀和独占声明相互独立，后者使用 macula.middleware.redis.system。Flyway 白名单外的配置只标记不支持并禁止迁移，不静默忽略。不发送文件、整组配置或任意属性。拒绝未解析、歧义、自定义不支持的连接及超限数据，各类型独立判定。当前实例与 Governance 各自核对环境，仅允许既有单一环境或 docker 加 local 归一为 docker。
3. 当前租户、本环境在平台连接仅配置一个随机 256 位密钥。部署工具用 HMAC-SHA256 按固定用途、租户、环境和服务生成配套服务密钥。应用只读挂载自身文件，Governance 使用平台密钥按相同规则取得对应服务密钥，不通过请求发送密钥。使用 Nimbus JWE，限定 dir 和 A256GCM，拒绝压缩与未知头。绑定协议、租户、环境、服务、进程、刷新序号、单次随机请求和签发时间，30 秒有效。监听环境刷新并复核序号。限制报文大小和字段，禁缓存和明文回退，不记录正文。验证 Boot 后本地 install。
4. 通过现有管理组件接入 System、IAM、Gateway、Governance 和 TinyID，TinyID 补独立管理依赖与端口注册。Python 工具只在仓库和镜像构建上下文外的私有目录生成材料，拒绝覆盖、越界、符号链接及终端输出密钥。Compose 只读挂载，默认无需密钥即可使用原管理功能。
5. Governance V6 仅给 gov_platform_connection_tenant 增加可空的 middleware_config_key_cipher，默认关闭。平台接口新增 middlewareConfigKey 和 middlewareConfigEnabled，查询只返回 middlewareConfigKeyConfigured。沿用 CryptoField、乐观修订和审计脱敏。仅同租户同目标留空保留，显式关闭保存清空，旧客户端省略时同目标保留，换目标不得沿用。监控、文档、Nacos 的账号和授权均不变。
6. Governance 在当前租户已注册健康实例中按归属、管理端口及修订校验，复用监控连接，限时限量，不跟随重定向。删除本功能专用 Nacos 文件解析及旧测试。MiddlewareInstances 核实响应与来源。全部实例可核实且一致时自动使用，否则明确差异或缺项，只允许选择当前环境已核实的实例。选定实例失效不自动切换。缺密钥、未配置监控、未接入、离线、未配置连接、共享范围不明和配置冲突分开提示。
7. 保持 24 条业务路径。GET targets 接收 service 和可选 instanceId，返回只读环境、实例选项和脱敏连接目录。POST 用可选 instanceId 替代 profile，显式拒绝旧环境入参，提示刷新。目标及修订绑定租户、服务、实际环境、实例与进程、刷新序号、配置、密钥版本和物理连接。查询、导出、预览和确认重新核对。原操作重放只读回执，不自动重试。保留地址与共享范围校验、Flyway 包校验和锁、非自动迁移、生产 DML 仅导出及离线提取。完全离线时提示使用发布工具。
8. Admin 在「平台接入」监控访问下增加「中间件配置密钥」，沿用开关、配置状态、留空保留和统一保存。中间件页只选服务，取消手填离线服务、环境选择、profile 入参和 Nacos 文件提示。监控跳转保留实例和页签。切换、离页和失权清除旧内容及预览。双语、README 和运维说明同步。公共契约确定后并行开发独立模块并联调。

## Risks
- 只在隔离管理网络使用。共享 Redis 和 RocketMQ 需能识别授权范围。密钥轮换或运行实例配置变化使原确认失效。禁止将其他服务或本机默认值当成目标连接。
- 不新增身份，不改网关和接口权限，不改原有业务启动迁移或配置管理。先备份平台连接、升级 Boot 和接入服务，应用 V6 后配套切换 Governance 和 Admin。回退先停写、核对回执、关闭并清空密钥。无法清空时旧版冻结平台连接变更，恢复前重置。保留 V6 列及历史。本次不推送或部署。

## Proof
- Boot 自动配置、真实管理端点、原脱敏视图兼容、缺类与开关、无 Nacos、配置覆盖与刷新、多源、错密钥、过期、重放和脱敏。检查五个服务的原管理访问边界。工具和容器测试验证不同服务的只读挂载与密钥隔离。
- GovernanceMigrationIT、TenantNacosIT、TenantMiddlewareAccessTest 覆盖新装、升级、保存、保留、清除、换目标、回退后重新升级、旧客户端及加密不回显。MiddlewareEffectiveConfigIT、MiddlewareOperationsIT、MiddlewareInstancesTest、MiddlewareTargetsTest、MiddlewareOperationServiceTest 覆盖真实 Spring、双租户、旧实例、多实例、环境冲突、Gateway 两路 Redis、请求篡改、同进程 A→B→A 旧确认拒绝和幂等。隔离实测 MySQL、Redis、RocketMQ，复跑 Flyway 校验、非自动迁移、生产 DML 只导出、离线提取和试读位点验证。
- 两仓 Maven test、verify、package 和 Java Checkstyle，Cloud 使用 -Plocal。Admin 执行 Vitest、构建、ESLint、Cypress，覆盖平台密钥开关和保留、无环境选择、实例跳转、切换、403、窄屏、确认及导出。扩大回归并区分真实、模拟和未验证结果。
