# Plan: 统一管理端口账号 (from spec.md 2026-12-23)
Status: accepted

## Files that change
Boot 文件如下。两仓同名计划合并执行。新增 V9 和 SeataManagementIT，其他文件按下列步骤修改。

- `macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-management/README.md`
- `macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-management/src/main/java/dev/macula/boot/starter/cloud/management/ApplicationConfigAutoConfiguration.java`
- `macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-management/src/test/java/dev/macula/boot/starter/cloud/management/ApplicationConfigAutoConfigurationTest.java`
- `macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-management/src/test/java/dev/macula/boot/starter/cloud/management/MiddlewareConfigEndpointIT.java`
- `macula-boot-starters/macula-boot-starter-security/README.md`
- `macula-boot-starters/macula-boot-starter-security/src/main/java/dev/macula/boot/starter/security/config/ManagementSecurityAutoConfiguration.java`
- `macula-boot-starters/macula-boot-starter-security/src/main/java/dev/macula/boot/starter/security/config/ManagementSecurityProperties.java`
- `macula-boot-starters/macula-boot-starter-security/src/test/java/dev/macula/boot/starter/security/test/ManagementSecurityAutoConfigurationTest.java`
- `macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-management/src/test/java/dev/macula/boot/starter/cloud/management/ApplicationConfigEndpointTest.java`
- `macula-boot-starters/macula-boot-starter-springdoc/README.md`
- `macula-boot-starters/macula-boot-starter-springdoc/src/test/java/dev/macula/boot/starter/springfox/SpringDocIT.java`

## Order of work
1. Boot 删除分账号属性、旧构造器、旧配置映射和注册分支，保留 Bean 覆盖机制。管理认证启用时只创建一个 Spring Security 身份，赋予原三类受限读取权限。启用认证时校验完整凭据、独立端口及 BCrypt 长度。同步调整 middlewareconfig 注册与敏感值过滤，保留显式包含、排除优先、禁用条件和探针例外。在隔离 Maven 仓库中构建供 Cloud 使用。
2. 六服务删除 YAML 账号密码映射，保留端口、开关和曝光清单。IAM 和响应式 Gateway 删除专用账号和重名校验，只使用统一管理凭据，保留原安全链边界。更新认证和 Sentinel 回归用例。
3. Governance 新增 V9 成对可空列及约束，不回填、不改旧迁移。GET/PUT /api/v1/platform 仅用 managementUsername、写入 managementPassword、读取 managementPasswordConfigured。识别旧表单并拒绝保存，提示刷新。按租户和修订更新，复用 CryptoField，目标和用户名不变才可留空保留，显式清空则关闭。密文中同时封装版本、租户、管理用户名及保存时实际 Nacos 地址、命名空间、组的规范化标识。默认租户从部署解析目标，展示状态和保留密码前比对，失配要求重填。审计不记请求或响应正文。
4. 三类请求复用 TenantNacosClient 统一取密入口。将实例归属判断提取到 ManagementTarget，OpenAPI 选择、监控摘要和诊断、拓扑、中间件扇出逐个校验受信注册实例、当前租户、管理地址及修订后才发送。发出请求前重新解析有效目标，同时比对实例发现时的目标和密文绑定，失配即停止。保留固定路径、独立业务权限和响应修订校验，凭据缺失或失效禁止回退。更新客户端错误提示。
5. Admin 将三个配置区合成一组，处理停用、保留、切换目标、切租户清空草稿、旧页面冲突和中英文提示。Compose 和 .env.example 移除三组旧凭据，不加模式开关，管理凭据仅透传 MACULA_SECURITY_MANAGEMENT_USERNAME 和 MACULA_SECURITY_MANAGEMENT_PASSWORD，保留 Redis 范围设置。更新示例及各模块切换和回退说明。

## Risks
本次为不兼容升级，所有调用方同步重编译。原文档账号的 Spring 属性名与新账号相同，升级前必须核对外部配置覆盖，移除旧绑定，单独设置统一凭据。统一凭据可访问已开放的三类数据，仅在受保护网络使用。新版需同步切换并在 Admin 按租户重填，旧凭据不会自动升级。切换前备份租户、连接目标及配置。回退时停用新版，逐租户比对备份和实际目标，目标改变或无法确认时先恢复匹配的旧目标或停用旧凭据，再启动旧服务。保留旧列及 V9，按旧版 Flyway 校验策略验证可启动。保留已有工作区改动。不改本机 .env、真实密码、运行库，不发布或部署。

## Proof
- Boot 用 ManagementSecurityAutoConfigurationTest、ApplicationConfigAutoConfigurationTest、MiddlewareConfigEndpointIT 和 SpringDocIT、ApplicationConfigEndpointTest 验证认证启停、缺值拒绝、仅旧变量时启动失败、旧专用身份拒绝、统一凭据读文档、显式曝光与脱敏。Cloud 用 local profile 跑六服务管理端口测试，覆盖统一身份成功、错误身份拒绝、未曝光端点、业务端口隔离与探针。以占位变量静默验证 Compose 六服务仅注入一组管理凭据，检查旧变量、旧构造器、分账号绑定和模式开关均已移除。
- GovernanceMigrationIT 在隔离 MySQL 验证空库和 V8 升级、约束、旧密文不变及无自动授权。在隔离库演练改目标后的回退，验证旧版不向新目标发旧凭据。默认租户保持数据库修订不变，分别切换部署地址、命名空间或组，验证旧密码不能保留、不能发出。TenantNacosIT 和平台测试覆盖新旧表单、加密、不回显、保留、清空、改目标、修订冲突。GatewayApiDiscoveryIT、ServiceMonitorIT、MiddlewareEffectiveConfigIT 和相邻单测使用受控实例验证同一凭据成功、未配置不回退、跨租户或目标失效不发送、拒绝越权和日志脱敏。
- Admin 运行 Vitest、构建、Cypress 平台和中间件用例，检查双语、首次填写、留空、清除、切换租户、错误提示。核对差异不含真实凭据、旧迁移或业务登录改动。
