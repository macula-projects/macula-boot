# Plan: 独立服务治理与统一配置管理 (from spec.md 2026-12-18)
Status: accepted

## Files that change
下列类名按所属模块 main/test Java 同名文件定位，资源相对 src/main/resources；花括号逐项展开。迁移清单见本节。

- Cloud 根 pom.xml、README.md、.agents/rules/architecture.md。macula-cloud-governance 新增 pom.xml、Dockerfile、README.md、MaculaGovernanceApplication、application.yml、logback-spring.xml、db/migration/V1__governance.sql、mapper/SysGatewayRouteVersionMapper.xml；新增 SystemClient、PlatformController、PlatformType、NacosConfigClient、ConfigController、ConfigService、PublishCoordinator、PublishRecord、PublishRecordMapper、SentinelController、SentinelCapabilityResolver、SentinelRuleService、SentinelMetricsClient 及对应 PlatformAccessIT、ConfigPublishIT、SentinelCapabilityTest、SentinelGovernanceIT、GovernanceManagementIT、GovernanceMigrationIT。
- macula-cloud-api/macula-cloud-system-api 新增 TenantFeignClient、TenantContextVO；System 新增 TenantContextQuery、TenantContextQueryTest，修改 SysTenantController、pom.xml、README.md、application.yml、SystemManagementEndpointsIT。保留 V56.37–47 历史脚本，新增 db/migration/V56.48__governance_access.sql、V56.49__governance_menu.sql、V56.50__governance_discovery_permission.sql。迁出原版本 Mapper XML 和 META-INF/services/com.alibaba.nacos.plugin.auth.spi.client.AbstractClientAuthService，治理服务同步更新 SPI 类名。
- Boot 的 macula-boot-parent/pom.xml 统一管理新 Starter 版本，macula-boot-starters/macula-boot-starter-cloud 下新增 macula-boot-starter-cloud-sentinel（pom.xml、README.md、SentinelManagementAutoConfiguration、SentinelSnapshotEndpoint、SentinelSnapshotTest、AutoConfiguration.imports），更新聚合 pom.xml、README.md 及 alibaba、alibaba-scg 两个 Starter 的 pom.xml、README.md；starter-security 的 ManagementSecurityAutoConfiguration、ManagementSecurityAutoConfigurationTest、README.md。仅 Alibaba 引用此公共模块，不向 Tencent 传递。两仓同步本需求的 intent.md、spec.md、plan.md、review-findings.md。
- Cloud Gateway 的 pom.xml、README.md、application.yml、GatewayRouteImportTest，新增 ReactiveManagementSecurityConfiguration、GatewayManagementIT。IAM 的 IamManagementSecurityConfiguration、IamManagementEndpointsIT、application.yml、README.md。
- Admin src/config/index.js、src/locales/lang/{zh-cn,en}.js、src/api/model/system/tenant.js、src/views/sys/tenant/save.vue；把 system/{gateway,serviceMonitor}.js 迁入 api/model/governance，新增 {platform,configs,sentinel}.js。src/views/sys/gateway 下 index.vue、apiTree.js、routeEditor.vue、releasePanel.vue、releaseImpact.vue 迁至 views/governance/routes。common/home 的 index.vue、Overview.vue、Diagnostics.vue、Environment.vue、monitor.js 迁至 views/governance/monitor，原 index.vue 从迁移前控制台版本恢复。新增 views/governance/{platform,configs,sentinel}/index.vue。tests/unit/{tenant-route-data-id,gateway-route-management,service-monitor,governance}.test.js、cypress/e2e/{gateway-route-management,service-monitor,governance}.cy.js。
- deploy 下 docker-compose.yml、.env.example、README.md、operations.md、init/mysql/init.sh、init/nacos/init.sh、scripts/{compose,governance-migrate,governance-rollback}.sh。不得把本机 .env、导出数据或凭据纳入提交。

### Java 迁移清单
以下源文件由 System 迁至 Governance 对应 main/test 包，替换包前缀和内部引用；原 GatewayMigrationIT 留在 System 验证历史升级，新增 GovernanceMigrationIT 验证跨库迁移。
- `main/java/dev/macula/cloud/system/controller/sys/SysGatewayRouteController.java`
- `main/java/dev/macula/cloud/system/controller/sys/SysServiceMonitorController.java`
- `main/java/dev/macula/cloud/system/mapper/sys/SysGatewayRouteMapper.java`
- `main/java/dev/macula/cloud/system/mapper/sys/SysGatewayRouteVersionMapper.java`
- `main/java/dev/macula/cloud/system/mapper/sys/SysTenantNacosMapper.java`
- `main/java/dev/macula/cloud/system/nacos/TenantNacosClient.java`
- `main/java/dev/macula/cloud/system/nacos/auth/TenantNacosAuthMode.java`
- `main/java/dev/macula/cloud/system/nacos/auth/TenantNacosAuthProperties.java`
- `main/java/dev/macula/cloud/system/nacos/auth/TenantNacosMseClientAuth.java`
- `main/java/dev/macula/cloud/system/nacos/auth/TenantNacosOidcClientAuth.java`
- `main/java/dev/macula/cloud/system/nacos/auth/TenantNacosOidcTokenClient.java`
- `main/java/dev/macula/cloud/system/pojo/entity/sys/SysGatewayRoute.java`
- `main/java/dev/macula/cloud/system/pojo/entity/sys/SysGatewayRouteVersion.java`
- `main/java/dev/macula/cloud/system/pojo/entity/sys/SysTenantNacos.java`
- `main/java/dev/macula/cloud/system/pojo/form/SysGatewayReleaseForm.java`
- `main/java/dev/macula/cloud/system/pojo/form/SysGatewayRouteForm.java`
- `main/java/dev/macula/cloud/system/pojo/form/SysTenantNacosForm.java`
- `main/java/dev/macula/cloud/system/pojo/query/SysGatewayRouteQuery.java`
- `main/java/dev/macula/cloud/system/pojo/vo/ServiceMonitorVO.java`
- `main/java/dev/macula/cloud/system/pojo/vo/SysGatewayApiInventoryVO.java`
- `main/java/dev/macula/cloud/system/pojo/vo/SysGatewayGroupVO.java`
- `main/java/dev/macula/cloud/system/pojo/vo/SysGatewayReleasePreviewVO.java`
- `main/java/dev/macula/cloud/system/pojo/vo/SysGatewayRouteVO.java`
- `main/java/dev/macula/cloud/system/pojo/vo/SysGatewayRouteVersionVO.java`
- `main/java/dev/macula/cloud/system/pojo/vo/SysTenantNacosVO.java`
- `main/java/dev/macula/cloud/system/service/sys/SysGatewayReleaseService.java`
- `main/java/dev/macula/cloud/system/service/sys/SysGatewayRouteService.java`
- `main/java/dev/macula/cloud/system/service/sys/SysServiceMonitorService.java`
- `main/java/dev/macula/cloud/system/service/sys/impl/SysGatewayReleaseServiceImpl.java`
- `main/java/dev/macula/cloud/system/service/sys/impl/SysGatewayRouteServiceImpl.java`
- `main/java/dev/macula/cloud/system/service/sys/impl/SysServiceMonitorServiceImpl.java`
- `main/java/dev/macula/cloud/system/service/sys/impl/SysTenantNacosService.java`
- `main/java/dev/macula/cloud/system/service/sys/support/gateway/GatewayApiDiscoveryService.java`
- `main/java/dev/macula/cloud/system/service/sys/support/gateway/GatewayDraftValidator.java`
- `main/java/dev/macula/cloud/system/service/sys/support/gateway/GatewayManagementOpenApiClient.java`
- `main/java/dev/macula/cloud/system/service/sys/support/gateway/GatewayReleaseImpact.java`
- `main/java/dev/macula/cloud/system/service/sys/support/gateway/GatewayReleaseRenderer.java`
- `main/java/dev/macula/cloud/system/service/sys/support/monitor/ManagementMonitorClient.java`
- `main/java/dev/macula/cloud/system/service/sys/support/monitor/ManagementTarget.java`
- `main/java/dev/macula/cloud/system/service/sys/support/monitor/MonitorDiagnostics.java`
- `main/java/dev/macula/cloud/system/service/sys/support/monitor/MonitorMetrics.java`
- `test/java/dev/macula/cloud/system/controller/sys/SysGatewayRouteControllerTest.java`
- `test/java/dev/macula/cloud/system/integration/GatewayApiDiscoveryIT.java`
- `test/java/dev/macula/cloud/system/integration/GatewayServiceCatalogIT.java`
- `test/java/dev/macula/cloud/system/integration/SysGatewayRouteDraftIT.java`
- `test/java/dev/macula/cloud/system/integration/SysGatewayRouteReleaseIT.java`
- `test/java/dev/macula/cloud/system/integration/SysServiceMonitorIT.java`
- `test/java/dev/macula/cloud/system/integration/SysTenantNacosIT.java`
- `test/java/dev/macula/cloud/system/nacos/auth/TenantNacosAuthPropertiesTest.java`
- `test/java/dev/macula/cloud/system/service/sys/impl/SysGatewayRouteServiceImplTest.java`
- `test/java/dev/macula/cloud/system/service/sys/support/gateway/GatewayApiDiscoveryServiceTest.java`
- `test/java/dev/macula/cloud/system/service/sys/support/gateway/GatewayReleaseImpactTest.java`
- `test/java/dev/macula/cloud/system/service/sys/support/gateway/GatewayReleaseRendererTest.java`
- `test/java/dev/macula/cloud/system/service/sys/support/monitor/ManagementTargetTest.java`
- `test/java/dev/macula/cloud/system/service/sys/support/monitor/MonitorDiagnosticsTest.java`
- `test/java/dev/macula/cloud/system/service/sys/support/monitor/MonitorMetricsTest.java`

## Order of work
1. 固化两仓已认可工作区清单、校验和与恢复点，核实未跟踪的 V56.37–47、原首页和本地 Flyway 历史。先在隔离 Nacos 3.2.4 验证密码、OIDC、MSE 的列表、详情、历史、CAS 和并发首发。没有原子仅创建能力时阻断该模式首发并提交决策，不用先查后写；未满足规格前不交付为完整支持。
2. 先制作兼容版 System，保留旧入口，在 V56.48 中为独立迁移验证角色增量登记新 URL，默认不授权普通角色；准备仅含该版本迁移的过渡构件。再建立独立治理库、Flyway、应用骨架和 System API 契约。通过 Boot Feign 透传网关 JWT，System 通过通用租户接口核验成员及目标范围并返回编码，接口动作由 Gateway 按 URL 授权。拒绝伪造租户、未认证请求和超时。治理库不读 System 表，默认租户编码及物理目标占用以已核验的平台信息替代跨库 SQL。
3. 迁移平台连接和凭据、服务目录、OpenAPI 与实例采集。每租户一条 ALIBABA 平台记录；拒绝 TENCENT 注册。默认租户继承环境连接，其他租户复用原绑定。保留 CryptoField、修订、禁止重定向、受信内网、租户与进程边界。连接变更清缓存并作废预览，未决发布禁止换目标。
4. 各实例继续拥有独立管理端口，保留原启停、OpenAPI 与监控身份分离、健康探针和各自已开放端点。Governance 自身同样分离管理端口，采集按注册 IP 和 management.port 直连，缺失时降级，禁止业务端口兜底。先验证 Boot 可选只读 Sentinel 端点，再接入 Servlet、IAM 独立链和 Gateway WebFlux 管理链。仅管理端口的监控身份可读，禁用或缺依赖不创建；不改业务 JWT/BFF，不经公网转发。
5. 先实现 SentinelCapabilityResolver 并建立路由与 Sentinel 的目标归属分类。未识别绑定或权限时拒写，确认时重验分类、别名和配置修订，预览后改绑则中止。再提取发布共用流程，依次迁移路由、增加通用配置、接入 Sentinel。按物理目标防抢占，绑定预览人/修订/摘要/时效，确认重验，CAS、幂等、超时回读、未知冻结、历史回滚生成新版本。敏感值保留原文但不回显，审计无正文。保护专用 Data ID、别名及启动/授权/绑定配置，普通新建、编辑、回滚均不得绕过。保留路由 Data ID 约定、Host、WebSocket、接口发现及三条平台入口。
6. 按平台、应用、环境、导入顺序和组件默认值解析 Nacos 配置，不加开关。校验适配器、资源、来源和实际规则绑定；配置关闭、不可读、冲突或不明均禁止发布。分别实现实时指标、限流、熔断降级、热点、系统、来源及网关规则。按实例比对已加载规则摘要，展示部分加载、待验证、触发和恢复。
7. 接入 Admin、菜单与部署。恢复租户基础表单和原控制台，治理功能迁至 /governance/api/v1 下的 platform、services、configs、routes、monitor、sentinel，切换租户清空旧响应。原角色按动作迁移，不向普通首页用户授予诊断或新增写权限。
8. 先在副本演练。先上线第 2 步兼容版 System 和授权契约，刷新 URL 授权缓存。备份并冻结旧写入，处理未决任务，迁移三个存量表并核对密文、记录数、版本及目标，重新发现目录。启动 Governance，仅放行迁移验证角色只读核对。更新 Gateway 本地和实际 Nacos 完整路由，用授权身份验证治理入口及拒绝路径。再上线移除旧实现的 System 与 V56.49，切换菜单、角色映射、权限缓存及 Admin，撤销验证授权并仅开放新端写入。旧版不再写入，旧表保留只读。真实环境迁移、发布、推送另行授权。

## Risks
- Nacos 认证模式与历史、首发能力可能不同。按模式留存证据，不能验证时停在能力验证阶段。原会话不可读，按已确认规格执行。
- 迁移不修改已执行的 SQL。失败时停止切换；有新写入时先冻结、核对反向增量并恢复兼容的配置与权限，再回退。无法无损映射的新功能数据保留治理库和备份，禁止丢弃或强行回滚。
- Boot 与 Cloud 同版本 SNAPSHOT 可能不一致。用隔离 Maven 仓库按顺序构建，核对最终包及镜像中的 Actuator、管理安全链和 Sentinel 依赖。既有服务未升级时只能显示已知证据。

## Proof
- R1/R6：验证新 Starter 独立消费和 Tencent 依赖树无新增 Sentinel。两仓定向 test、verify、package，独立启停 Governance；验证原首页、基础租户操作、已有规则及 HTTP/WebSocket 业务路由不受治理停机影响。
- R2/R4：隔离 MySQL、Redis、Nacos 覆盖新装、V56.47 升级、回退与重复执行。验证跨租户拒绝、默认租户、三种认证、草稿与历史、角色映射、旧快照、管理端口分离、日志范围和环境变量短中长脱敏。
- R3：并发新建只成功一次；覆盖外部改动、重复确认、超时、重启、回滚冲突、掩码误写及专用配置绕过以及预览后改绑。验证审计无凭据。
- R5：真实启用、关闭、缺失、多实例混合、无数据源、仅兼容地址和配置覆盖场景；七项能力逐项验证触发、恢复、规则回退与待验证提示。匿名、文档身份、非 GET、业务端口均不得读取诊断数据。
- Admin 执行 Vitest、Cypress、生产构建，覆盖权限、切换竞态、脱敏和菜单。外部能力未实测时单列，不以 mock 代替。

## 实施记录（2026-12-18）

- 已构建过渡版 System（旧入口、授权契约及 V56.48），工作区保留最终版。治理服务使用 9086，管理端口跟随各自部署。为避开 SCA 内建端点，快照使用 /actuator/sentinelruntime。服务目录沿用 monitor/services 与 routes/services 两个入口。Gateway 仍手工配置 import，Nacos 初始化不写路由。
- 按用户确认的现有链路由 Gateway 签发 JWT、Feign 自动透传、System 校验，通用租户查询仅返回租户信息。仅敏感配置和预览中的未决对账复用 Boot PermissionService。治理动作审计由 GovernanceAuditListener 写入治理库 V2，避免把请求正文转发给 System。
- 三张表保留原表名，迁移脚本在同一 MySQL 实例逐列校验。回退脚本只核对，不自动覆盖数据库和远端配置。隔离库已演练历史升级、验证角色撤销、含路由和版本的重复复制及差异阻断。真实数据与密文尚未迁移。
- Boot 和 Gateway 管理端口定向测试、Tencent 两个模块依赖树检查通过。Cloud 最终定向 package 63 项通过，3 项环境条件跳过。独立 GovernanceManagementIT、SysGatewayRouteDraftIT、ConfigPublishIT、GovernancePublishIT 通过。测试使用隔离的 MySQL、Redis、Nacos 3.2.4，草稿和配置 HTTP 测试替换 JWT 解码及远程 System 授权。密码模式验证了并发首发唯一成功、历史、预览、确认、重复确认、过期摘要拒绝及审计记录。
- Admin 定向 Vitest 25 项通过，生产构建通过，模拟 API 的 Cypress 27 项通过。真实 API 草稿用例跳过。全量 Vitest 7 项既有失败可在原副本复现。
- 未完成真实 IAM、Gateway、System、Governance 全链路授权和停机演练，未验证真实 Sentinel 全部规则触发、恢复及多实例加载。OIDC、MSE 无真实环境证据，统一配置对未核验的管理接口拒绝写入。现有路由保留专用版本流程。未执行真实迁移、镜像更新或推送，未自行确认实现或测试关卡。

## 治理接口权限简化（2026-12-18）

按用户要求移除治理服务的独立鉴权和逐请求用户查询。普通接口由 Gateway 校验 URL 权限，租户取自 JWT 和现有上下文，保留实例归属、目标归属及发布冲突校验。仅在需要租户编码时调用 TenantFeignClient。V56.50 将读取接口清单绑定到已有发现动作，保留既有 System 入口以便回退。

## 2026-12-18 用户确认的配置查看与编辑补充

沿用本计划 R3、R4、R5。环境枚举为 local、docker、dev、test、staging、pet、prd，staging 映射现有 stg。Admin 在 governance/configs、sentinel、共享服务目录、CodeMirror 组件、API 封装、语言包、单元和浏览器用例中实现环境选择、语法高亮、按类型格式化、只读查看和预览。保留原发布、脱敏占位、历史和对账契约。

按用户确认的范围提供已加载配置、实际生效值、覆盖来源和包含未激活环境的打包 application.yml。Boot 增加独立的 macula-boot-starter-cloud-management（父和聚合 POM、自动装配、ApplicationConfigEndpoint、ApplicationConfigSnapshot、测试和 README），与 Sentinel 开关无关。只有配置了独立管理端口、现有管理链和显式暴露时才提供固定只读端点，不扩大 env 权限。Boot Security 和 Cloud IAM、Gateway 分别校验管理身份，System、Governance、IAM、Gateway 引入及暴露该端点。Governance 复用 ServiceMonitorController、ServiceMonitorService、ManagementMonitorClient 的诊断授权、实例归属、限流及审计，在环境诊断接口增加配置视图。只读取固定类路径资源，结构化脱敏后重新展示各文档，不回传注释和原始正文。

验证分层覆盖配置来源、占位符、脱敏、不可信响应、条件装配、管理端口访问边界、编辑器、预览及租户切换。无需变更数据库、已部署的 Profile 或 Nacos 绑定。

## 2026-12-18 用户确认的网关首次发布预览补充

在独立路由文件尚未初始化的场景，沿用现有租户与发布权限，不执行预先导入或后台发布。Gateway 继续由部署手工指定 spring.config.import。

- Nacos 仍是已存在的路由配置来源。仅在精确目标由 Nacos 明确回答不存在、无该目标已发布或未决版本且非回滚时，才读取当前租户的 Gateway。错误、无权限、空文档、无效 YAML 或历史文件丢失都不能按首次发布处理。
- 沿用独立管理端口、已有监控身份和实例归属校验。复用 applicationconfig 提供的打包配置和生效订阅信息，仅识别安全的路由标识、服务名、Path、StripPrefix。核验 Gateway 当前订阅、三条受保护的入口和可用实例的一致性。预览显示来自 Gateway 的 application.yml，不能误报成 Nacos 已存在的配置。
- 预览只读。用户明确确认发布时复核来源、草稿、候选及配置摘要。远端仍须不存在，以首次创建 CAS 提交完整候选，防止覆盖并发写入。已存在的目标继续按远端原文摘要执行 CAS。回读、审计和幂等规则继续适用。
- 验证未创建、读取错误、实例不一致、已上线文件丢失、确认前远端新增或变更、预览展示及首次创建。现用 Nacos 不写入测试数据，不触发草稿发布。

本补充替代旧计划里“缺少独立路由文件须手工初始化”的限制。范围为 Boot 管理组件的 ApplicationConfigSnapshot 及测试，Cloud 的 TenantNacosClient、ServiceMonitorService 与实现、ManagementMonitorClient、GatewayReleaseServiceImpl、GatewayReleaseRenderer、GatewayReleasePreviewVO、配置首次创建 CAS 常量、路由预览与语言包、回归用例和模块文档。验证通过后仅更新本机 Gateway、Governance 和 Admin，保留旧镜像。

## 2026-12-18 System 的 Sentinel 规则订阅

用户确认按 R5 补全 local 和 docker 的规则订阅。System 复用现有 Nacos 地址、命名空间和认证，按 Boot 的 `<应用名>-<规则类型>-rules` 分别订阅流控、熔断、热点、系统保护和来源控制。不额外开启其他服务，不提供未经验证的请求来源。

- Boot 的 cloud-sentinel 模块在 pom.xml 按现有 BOM 引入可选数据源依赖。SentinelManagementAutoConfiguration、SentinelSnapshotEndpoint 读取实际装配的 Nacos 数据源，在原只读快照增加绑定摘要，禁止输出连接身份和规则正文。同步 SentinelSnapshotTest 和 README.md。
- Cloud 的 System application.yml、SystemSentinelConfigurationTest、README.md 覆盖两种环境和认证复用。Governance 的 SentinelCapabilityResolver、SentinelRuleSupport 保留 Nacos 声明检查，核对所有选中实例的订阅目标与适配器。未声明绑定时只接受已核验的约定目标。通用配置入口保护规则专用名称。更新 SentinelCapabilityTest、SentinelGovernanceIT 和 README.md。
- 用隔离测试验证订阅、目标一致性与冲突拒绝，不对当前 Nacos 发布规则。验证后按授权仅更新本地 System 与 Governance，保留旧镜像并核对其他服务未重建。
