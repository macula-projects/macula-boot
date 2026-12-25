# Plan: 中间件配置访问账号与当前生效配置 (from spec.md 2026-12-22)

## Files that change
Macula Boot 仓库。另一仓文件列在同名计划，步骤和验证共同适用。标注清理的路径只撤销本次未提交的草稿。
- `macula-boot-parent/pom.xml`（清理）
- `macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-management/pom.xml`
- `macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-management/README.md`
- `macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-management/src/main/java/dev/macula/boot/starter/cloud/management/ApplicationConfigAutoConfiguration.java`
- `macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-management/src/main/java/dev/macula/boot/starter/cloud/management/MiddlewareConfigSnapshot.java`
- `macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-management/src/main/java/dev/macula/boot/starter/cloud/management/MiddlewareConfigEnvelope.java`（清理）
- `macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-management/src/main/java/dev/macula/boot/starter/cloud/management/EffectiveConnections.java`
- `macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-management/src/test/java/dev/macula/boot/starter/cloud/management/ApplicationConfigAutoConfigurationTest.java`
- `macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-management/src/test/java/dev/macula/boot/starter/cloud/management/MiddlewareConfigEnvelopeTest.java`（清理）
- `macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-management/src/test/java/dev/macula/boot/starter/cloud/management/EffectiveConnectionsTest.java`
- `macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-management/src/test/java/dev/macula/boot/starter/cloud/management/MiddlewareConfigEndpointIT.java`
- `macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-management/src/main/java/dev/macula/boot/starter/cloud/management/ApplicationConfigEndpoint.java`（清理）
- `macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-management/src/test/java/dev/macula/boot/starter/cloud/management/ApplicationConfigEndpointTest.java`
- `macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-management/src/main/java/dev/macula/boot/starter/cloud/management/MiddlewareConfigEndpoint.java`
- `macula-boot-starters/macula-boot-starter-security/README.md`
- `macula-boot-starters/macula-boot-starter-security/src/main/java/dev/macula/boot/starter/security/config/ManagementSecurityProperties.java`
- `macula-boot-starters/macula-boot-starter-security/src/main/java/dev/macula/boot/starter/security/config/ManagementSecurityAutoConfiguration.java`
- `macula-boot-starters/macula-boot-starter-security/src/test/java/dev/macula/boot/starter/security/test/ManagementSecurityAutoConfigurationTest.java`

2026-12-23 反馈涉及的补充文件（Cloud 数据库与 Redis 文件同时在 tenant-middleware-operations 计划内）
- `macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-management/src/main/java/dev/macula/boot/starter/cloud/management/MigrationScripts.java`
- `macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-management/src/test/java/dev/macula/boot/starter/cloud/management/MigrationScriptsTest.java`

## Order of work
1. 清理上一版未提交的单密钥实现、V6 草稿、JOSE 依赖声明、密钥文件脚本及挂载，恢复原 applicationconfig 的只读脱敏行为。保留原有依赖树已有的 OAuth2 依赖。本次以账号和密码连接，不再生成、下发或录入额外密钥。
2. 先在 Boot 增加默认关闭、可覆盖的 GET /actuator/middlewareconfig，仅独立管理端口按需启用。macula.security.management.middleware-username 和 middleware-password 必须成对，沿用现有 Basic 和 BCrypt 约束。原安全链仅增加该端点专用账号，文档、监控和新账号互不代用。保留原属性构造兼容。校验单次请求标识，响应禁止缓存和记录。限制字段和大小，绑定当前服务、环境、进程与刷新序号。通过定向验证后本地 install。
3. EffectiveConnections 用 Spring Environment 与 Binder 按白名单取当前值，包含默认库、Druid 及 dynamic 别名、现有 Flyway 选项、Redis、RocketMQ 和资源范围。仅解析已激活层，含环境变量、启动参数、Nacos 刷新与占位符。保留普通 spring.data.redis。Gateway 按实际绑定的 spring.redis 和 spring.redis.system 分别形成 redis 与 sysRedis，地址、凭据、前缀和独占声明相互独立，后者使用 macula.middleware.redis.system。Flyway 白名单外的配置只标记不支持并禁止迁移，不静默忽略。不发送文件、整组配置或任意属性。拒绝未解析、歧义、自定义不支持的连接及超限数据，各类型独立判定。当前实例与 Governance 各自核对环境，仅允许既有单一环境或 docker 加 local 归一为 docker。
4. 接入 System、Governance、TinyID、IAM 和 Gateway。IAM 及响应式 Gateway 适配各自独立管理链，TinyID 补管理依赖和端口注册。Compose 透传可选的 MACULA_SECURITY_MANAGEMENT_MIDDLEWAREUSERNAME 和 MACULA_SECURITY_MANAGEMENT_MIDDLEWAREPASSWORD。管理网络隔离，生产部署用 TLS 或加密网络保护传输。
5. Governance V6 在 gov_platform_connection_tenant 新增 middleware_username 与 middleware_password_cipher 两个可空字段和配对约束。平台接口仅新增 middlewareUsername、middlewarePassword，读取只展示用户名、middlewarePasswordConfigured。用现有 CryptoField 加密、修订与审计机制，三组账号忽略大小写互斥。仅同租户、同目标、同账号留空保留，关闭时显式清空用户名与密码，缺两字段的旧客户端只在相同目标保留。平台保存不修改服务端账号。
6. Governance 在当前租户注册的健康实例中复用原监控实例标识、归属、管理端口、修订与网络校验，改用独立中间件配置账号。限时限量，不跟随重定向，不发送或记录浏览器指定的目标或凭据。移除运维专用 Nacos 文件解析及旧测试。全部健康实例可核实且一致时自动使用，否则标明差异或缺项，仅允许选择已核实的当前环境实例。指定实例失效不切换。区分账号未配置、认证失败、旧实例、离线、连接缺失、范围不明和冲突。
7. 保持 24 条业务路径。GET targets 接收 service 和可选 instanceId，返回只读环境、实例选项和脱敏连接目录。POST 用可选 instanceId 替代 profile，显式拒绝旧环境入参，提示刷新。目标及修订绑定租户、服务、实际环境、实例与进程、刷新序号、配置、平台连接修订和物理连接。查询、导出、预览和确认重新核对。原操作重放只读回执，不自动重试。保留地址与共享范围校验、Flyway 包校验和锁、非自动迁移、生产 DML 仅导出及离线提取。完全离线时提示使用发布工具。
8. Admin 在「平台接入」监控访问下增加「中间件配置访问」，开关、状态、用户名、密码、留空保留和统一保存沿用现有交互。中间件页只选服务，取消手填离线服务、环境选择、profile 入参和 Nacos 文件提示。监控跳转保留实例和页签。切换、离页和失权清除旧内容及预览。双语、README 和运维说明同步。公共契约确定后并行开发并联调。

## Risks
- 账号只用于服务管理端口。保留业务角色、网关接口权限和启动迁移行为。Basic 与真实连接参数仅可经受保护的管理网络传输，不交浏览器。禁止把其他服务或本机默认值作为目标。
- 先备份平台连接，升级 Boot 和接入服务，应用 V6 后切换 Governance 与 Admin。回退先停写、核对回执、关闭并清空新账号。无法清空时旧版冻结连接变更，再升级前重置。保留 V6 列及历史。此次不推送或部署。

## Proof
- 验证 Boot 自动配置、开关、普通脱敏视图兼容、五个服务的独立端口和账号隔离、缺失或重名、无 Nacos、配置覆盖与刷新、多源、单次请求校验和脱敏。检查无新增 JOSE 依赖和密钥脚本。
- GovernanceMigrationIT、TenantNacosIT、TenantMiddlewareAccessTest 覆盖新装、升级、保存、保留、清除、换目标、回退后重新升级、旧客户端及加密不回显。MiddlewareEffectiveConfigIT、MiddlewareOperationsIT、MiddlewareInstancesTest、MiddlewareTargetsTest、MiddlewareOperationServiceTest 覆盖真实 Spring、双租户、旧实例、多实例、环境冲突、Gateway 两路 Redis、请求篡改、同进程 A→B→A 旧确认拒绝和幂等。隔离实测 MySQL、Redis、RocketMQ，复跑 Flyway 校验、非自动迁移、生产 DML 只导出、离线提取和试读位点验证。
- 两仓 Maven test、verify、package 和 Java Checkstyle，Cloud 使用 -Plocal。Admin 执行 Vitest、构建、ESLint、Cypress，覆盖平台账号开关和保留、无环境选择、实例跳转、切换、403、窄屏、确认及导出。扩大回归并区分真实、模拟和未验证结果。

## Deviations
- 实施中 Rain 明确要求账号和密码取代单密钥。以 2026-12-22 确认的新版设计替换密钥相关步骤。文件列表含清理旧草稿的路径。评审达到三轮上限，未追加评审，保留仍适用的三项约束并改用账户隔离测试验证新的边界。

- 平台菜单按现有名称「平台连接」展示。为避免测试数据写到开发环境，真实管理端口和中间件回归使用回环临时设施。Boot 全仓附加测试在独立副本替换旧夹具的固定 Redis 端口并提供临时测试证书，原仓定向测试和打包独立记录。
- TenantNacosIT 中两个租户原先共用唯一的 namespace 与 group，且用平台保留组验证密码，实际先收到 409。分离两租户配置组，保留平台组拒绝断言，另用合法组验证凭据不会跨目标保留。真实 Nacos 在发布确认后短暂返回旧值，改为限时等待读回相同内容，未重发。补充账号保存、实例注册、读取生效配置、查表和拒绝旧环境参数的端到端验证。
- 先由 System 初始化临时共享库，再运行 IAM 完整管理测试。IAM 独立安全链用例写入临时日志目录。Cypress 验证使用模拟 HTTP 响应，实际服务链路由 Java 集成测试验证。

- 2026-12-23 Rain 明确各应用自己读取脚本，经管理端口提供给 Governance。本轮补充同路径可选读取清单及单文件，验证应用归属、单次请求、版本一致性、文件名和大小、摘要、旧实例与空目录。常规连接快照不带脚本。实例来源仅预览，保留原发布包执行和导出边界。按用户要求本地 Compose 通过未跟踪的 .env 开启全逻辑库 Redis 范围，保留其他环境和两路选择。元数据分页增加总数，Admin 使用底部页码和独立字段、索引分区。验证隔离 MySQL 和 Redis、管理 HTTP、分页与脚本浏览器交互。未授权更新运行环境。
- 2026-12-23 Rain 要求把迁移历史、变更脚本和发布包迁移合成「变更历史」。在已核实的同一数据库目标中合并执行历史、应用清单和可选的发布待办，分页保留原记录。Boot 清单补充 Flyway SQL 校验和，供比对可重复脚本。未执行项提示可复制的 Flyway 检查和迁移命令，按版本上限说明影响范围。保留已有发布包授权、导出、预览确认及生产限制，不从实例 SQL 发起执行。专项验证缺包、版本覆盖、校验和变化、失败、历史分页、命令和切换。
