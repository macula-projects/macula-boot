# Plan: 应用治理与 Sentinel 流量防护 (from spec.md 2026-12-19)
Status: accepted

## Files that change

以 Cloud `ef9873df` 已确认的 [spec.md](../../../../macula-cloud/.sdlc/service-governance/application-governance/spec.md) 和 [prototype.html](../../../../macula-cloud/.sdlc/service-governance/application-governance/prototype.html) 为准。用户已确认 Boot、Governance 和 Admin 联动范围。本计划覆盖两仓，路径相对各仓根。以下花括号表示逐一展开，Java 类名对应同名 .java 文件。仅修改列明文件，未列入的存量改动保留。

**Boot** 的 `macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-sentinel/`。Java 包为 `dev.macula.boot.starter.cloud.sentinel`，主代码和测试分属 `src/main/java` 和 `src/test/java`。

- `pom.xml`、`README.md`。OpenFeign 与注解支持按需使用现有 BOM 的 optional 依赖，不新增强制依赖。
- 主代码 `SentinelManagementAutoConfiguration`、`SentinelSnapshotEndpoint`。新增 `SentinelResourceMetadata`、`SentinelResourceMetadataProvider`、`SentinelResourceIntrospector`、`SentinelSystemSnapshot`。沿用当前自动配置入口。
- 测试 `SentinelSnapshotTest`，新增 `SentinelResourceIntrospectorTest`、`SentinelSnapshotIT`。

**Cloud** 的 `macula-cloud-governance/`。以下 Java 路径相对 main 或 test 的 `dev/macula/cloud/governance/`。

- `README.md`、`pom.xml`（仅测试依赖）、`controller/SentinelController`、`service/SentinelRuleService`、`service/impl/SentinelRuleServiceImpl`、`pojo/vo/SentinelReportVO`，新增 `pojo/vo/SentinelResourceVO`。
- `service/support/sentinel/{SentinelMetricsClient,SentinelCapabilityResolver,SentinelRuleSupport}`，同包新增 `SentinelResourceCatalog`、`SentinelRuleValidator`。`service/support/config/{ConfigPublication,PublishCoordinator}`、`service/GatewayReleaseService`、`service/impl/GatewayReleaseServiceImpl`，复用现有接口发现与路由解析组件。
- 测试 `service/support/sentinel/{SentinelCapabilityTest,SentinelGovernanceIT}`，同包新增 `SentinelResourceCatalogTest`、`SentinelRuleValidatorTest`、`SentinelProtectionIT`。更新 `service/support/config/ConfigPublishTest`、`service/ConfigPublishIT`、`integration/GatewayRouteReleaseIT`。

**Cloud** 的 `macula-cloud-admin/`。以下页面均在 `src/views/governance/`。

- `README.md`、`src/api/model/governance/sentinel.js`、`src/locales/lang/{zh-cn,en}.js`、`sentinel/{index.vue,RuleForm.vue,ruleForm.js}`、`configs/index.vue`。普通配置编辑器保留专用只读跳转，移出 Sentinel 专用表单和发布交互。
- 新增 `sentinel/{useSentinel.js,resourceCatalog.js,rulePublication.js,ResourceOverview.vue,ResourceList.vue,ResourceDetail.vue,TrafficTrend.vue,SystemProtection.vue,RuleList.vue,RuleDrawer.vue,InstanceVerification.vue}`。复用现有 `ServiceWorkspace`、`EnvironmentSelect`、请求封装、Vue 3、Element Plus 和 ECharts。
- `tests/unit/governance.test.js`、`cypress/e2e/governance.cy.js`，新增 `tests/unit/{sentinelResources,sentinelPublication}.test.js`、`cypress/e2e/sentinel.cy.js`。

## Order of work

1. **快照契约，R1/R3/R5。** 在已有受保护的 `GET /actuator/sentinelruntime` 增加可选字段并保留原构造与原字段。用运行时资源标识取得 `entryType/resourceType`，结合已装配适配器、实际注册的 Feign 声明、已知埋点和可选应用提供者给出安全的服务别名、方法模板、类别及可靠参数位置。只读已加载元数据，禁止初始化懒加载客户端、执行调用或读取实参。`OUT` 也可能是自定义资源，声明、字符串前缀和参数个数均不足以证明方向或索引。相同名称证据冲突时标记待识别。未接入的 HTTP/RPC 客户端不虚构覆盖。
2. **指标与脱敏，R3/R5。** 读取 Sentinel 本机系统指标及入口节点的 QPS、并发和平均 RT。保留每资源原指标和已观察的断路状态。缺失或不支持返回空。静态模板允许已确认的逻辑服务名，过滤物理主机地址、凭据、实际路径参数、查询串和控制字符，无法安全表示的资源不开放编辑。保持 256 个资源、1024 条规则的摘要上限，新增目录也限量并标注截断。Boot 单测和集成验证通过后将本地构建产物放入隔离 Maven 仓供 Cloud 使用，不发布快照。
3. **治理目录，R1/R3。** 沿用 `GET /governance/api/v1/sentinel`，按需请求附加目录。保持旧参数和响应语义。已有租户平台、服务归属、Profile、实例身份和绑定检查先执行。以实际运行资源名为准，按服务、环境、方向和证据分组，返回 `resourceCatalog`、覆盖数、可用操作与缺失原因。受 `system:gateway-route:discover` 保护的 Springdoc 及授权的 Feign 候选只在需要时读取。发布路由只在 `system:gateway-route:read` 下从本租户当前有效目标已核验的发布内容提取最终路由 ID，排除草稿和失配版本。内部采集快照与响应模型分开，`SentinelMetricsClient` 和 `SentinelReportVO` 按返回字段白名单投影 `instances[].snapshot`，不能原样透传新增的声明、目标服务或内部元数据。轻量轮询永不携带候选声明，目录及实例响应在无对应权限时均剔除受限字段，不返回原始配置。只有两端分别获准且方法、服务和模板唯一匹配才允许跳转。无发现权限或发现失败仍可看获准监控。
4. **防护校验，R2/R3/R4。** 列表、普通预览、回滚预览与最终确认复用同一能力判定。以 `SENTINEL_GROUP` 及已绑定 Data ID 为准，检查所有目标实例对类型及所需解析器的支持，逐资源区分已观测、仅声明、缺证据及不可用。保留已有合法策略，新增或改写须校验资源与参数。服务端验证流控/隔离、熔断三种度量、热点索引、来源、系统指标、网关流控和分组。网关 `paramItem` 限合法枚举及必需名称。编辑分组和引用时双向检查当前目标及变更，确认时复用 `PublishCoordinator.reserve` 的租户平台行锁与现有未决记录。在同一租户平台上，`gw-flow` 和 `gw-api-group` 的相关写入先互查未决、再占用，不依赖操作者或当前 Profile。占用后至真正发出 Nacos 写请求前，重新核对对应文件、路由及分组。显式区分写入前和已尝试写入两个阶段，前置复核的冲突、超时、取消、读取失败及其余异常统一调用原有 `finish(CONFLICT)` 结束并释放占用，不把未写入的候选送去对账。只有已尝试写入且结果未知时保留占用并走对账。拒绝悬空引用，不增加数据库表。通用配置入口继续保护专用目标。
5. **发布及核验，R4/R5。** 按原始数组身份和完整版本编辑，保留同文件其他规则、顺序和未知字段。对无法无损回写、遮蔽及匹配冲突禁止覆盖。`flow` 的流控与并发隔离、`gw-flow` 的普通和参数流控分别共享文件。预览列出增删改、保留数、阈值为零、白名单、清空和跨环境订阅影响。确认只发 `previewId`，复用首发保护、CAS、回读、冲突、未决对账和完整历史回滚。核验按同一次采集的规则摘要给出逐实例结果，缺快照或缺摘要保持未知，不将加载和触发混同。
6. **Admin 页面，R1 至 R5。** 保留 `/governance/sentinel`、现有菜单和授权，页内标题「应用治理」。沿用环境枚举、staging 到 stg 映射和手动服务入口。概览、入站、出站、自定义、系统、网关按能力组织，按需加载统一规则列表和核验明细。搜索、筛选、分页和实例明细共用选择状态。由榜单、详情和规则列表进入同一抽屉，支持多规则选择、分类字段及单位转换，预览返回保留输入。切换目标或失权清除旧图表、弹窗、草稿和预览并取消请求。每 10 秒仅更新轻量报告，页面内最多 5 分钟，隐藏暂停，失败留缺口。按同类同名资源汇总 QPS，RT 展示各实例平均值的最大值。使用原生权限、双语和窄屏布局，评审样例不进入产品。
7. **联合验证。** 按下列证据顺序检查，再复核两个工作区的实际 diff。业务开关、管理端口、Gateway 认证、System 菜单数据、数据库和部署文件保持原状。真实部署、推送和规则发布均不在本计划内。

## Risks

- **旧版本与缺证据。** 默认 Governance 的 local 配置关闭 Sentinel，仅隔离测试显式开启。兼容旧快照及部分采集，不用注册健康推断启用。最多采集 8 个实例，超限、截断或激活环境不清晰时提示范围并保守限制写入，不能把遗漏值填零。
- **同名及跨环境。** Sentinel 可能按资源名合并统计。方向冲突的资源保留可见数据但不猜测分类。环境选择无法隔离共用物理订阅。前端不传自选目标或伪造能力，权限拒绝及连接变动按原契约处理。
- **并发与回退。** Nacos 按单文件保证更新，不承诺外部绕过治理服务写入时的跨文件原子性，回读发现依赖漂移要提示复核。共用规则必须基于已读取的整份版本。先上线兼容快照再升级治理和页面，软件可依次退回 Admin、Governance、Boot，无数据库迁移。已有规则保持原样，业务回滚独立走版本预览。正式发布顺序仅为兼容说明。
- **既有改动。** 保留 Cloud 的 Admin 表单、环境选择及原服务治理计划，按差异合并共享文件。无额外授权不修改其他模块或开启实际应用。

## Proof

1. Boot 的 `SentinelSnapshotTest`、`SentinelResourceIntrospectorTest` 与 `SentinelSnapshotIT` 覆盖独立端口和身份限制、自动配置启停与覆盖、可选类缺失、声明无请求、真实进出站及埋点、参数索引与敏感字段、冲突、上限与缺失指标。Java 17 目标模块按 `-am test` 和 `-am verify` 分别执行，对变更的 Java 文件检查 Checkstyle。
2. Governance 的目录、能力和规则单测覆盖租户隔离、无权限、错误绑定、老实例、截断、同名及无来源解析器。以同一份含 Feign 声明和网关候选的快照，分别断言授权目录、无发现或路由权限、轻量轮询三种完整序列化响应，未授权路径及轻量报告中不得残留受限声明。`SentinelGovernanceIT`、`GatewayRouteReleaseIT`、`ConfigPublishIT` 和 `ConfigPublishTest` 验证实际路由名、草稿隔离、合法旧规则、同组并发、跨操作者同时删除分组和新增引用的两种提交顺序、引用状态未知时的发布与对账、占用后复核超时和异常时零次写入且下一次可重新发布、发出写请求后超时保留占用、首发、过期、回滚、未决和禁止绕写。使用 Cloud 的 `-Plocal` 定向执行。
3. `SentinelProtectionIT` 使用一次性隔离的 Nacos、测试调用方、服务端和网关，分别验证流控、并发隔离、慢调用比例、异常比例和异常数三类熔断各自开路、半开探测成功恢复及失败重新开路、热点、名单、系统保护、网关参数及分组。记录发布回读、加载、实际响应与回退，任何外部条件缺失均单列，禁止退回使用本机开发平台。
4. Admin 的 Vitest 验证指标口径、采样缺口、未知字段保留、单位换算及共享文件差异。Cypress 覆盖调用两端、旧版与只读、权限变化、轮询与切换竞态、冲突对账、历史回滚、中英文、键盘以及桌面和 390px。运行相关单测、浏览器场景和 Docker 模式前端构建，区分模拟接口与真实联调结果。

## 实施记录与偏差（2026-12-19）

- Governance 已经通过现有依赖取得 Sentinel 网关适配器、参数流控与 Nacos 数据源，测试直接使用它们，未修改原计划列出的 Governance `pom.xml`。Boot 只增加两个 optional 依赖。
- 实测发现 Sentinel 会补齐默认来源、合并同类系统阈值，并在网关参数装载后分配内部序号。Boot 按可比的生效形式核验，仅忽略网关适配器生成的序号，业务参数索引仍参与规则判断。
- `SentinelProtectionIT` 在同一测试 JVM 中使用回环 HTTP 调用方、服务端和网关测试入口，接入真实 Sentinel 规则管理器、数据源和独立 Nacos。网关参数解析使用 Sentinel 适配器，测试入口按已加载的精确路径匹配分组。该验证不覆盖三个独立 Spring 服务进程、生产 Gateway 过滤链或真实用户登录链。
- 网关并发验证使用隔离 MySQL，分别以两种顺序让一方持有占用，另一操作者在不同环境竞争，随后验证未决冻结和释放。另以单测核对引用检查、占用后异常和请求次数。没有对已有租户执行并发删除或发布。
- 开发自检使用隔离构建副本与本机 Java 17，Cloud 以 `-Plocal` 运行。变更文件逐一核对同步，保留原工作区改动。Boot 9 个单测及 1 个集成用例通过。Governance 63 个单测及 16 个定向集成用例通过，另 3 个鉴权用例因未提供 HTTPS/OIDC 测试环境跳过。两仓变更 Java 文件 Checkstyle 通过。
- Admin 的 Vitest 346 项、Cypress 两组 40 项及 Docker 模式构建通过。浏览器场景使用模拟接口，含 1270px 桌面与 390px 窄屏。无开发平台 Nacos 写入、镜像切换或远端交付。实施完成确认与正式测试阶段仍由工程师决定。

## 2026-12-19 补充计划 · Alibaba Starter 的 Feign 适配

用户已指定统一在 Alibaba Starter 接入 Feign。原计划只发现声明。本次复用已有 Sentinel 和 OpenFeign 依赖，无新增业务开关，用户已确认只在显式配置 spring.cloud.sentinel.enabled=true 时默认接入 Feign，未配置总开关时保持原行为。

### Files that change

仅 macula-boot-starter-cloud-alibaba。更新 README.md、Sentinel.md，新增 config/SentinelFeignEnvironmentPostProcessor.java、META-INF/spring.factories、config/SentinelFeignEnvironmentPostProcessorTest.java 和 config/SentinelFeignIT.java。

### Order of work

1. 用测试复现应用启用 Sentinel 后，Feign 未产生运行资源。核对原生 Feign Builder 的条件。
2. 通过 Spring Boot 环境后处理器提供最低优先级的 feign.sentinel.enabled 默认值，沿用 Alibaba 原生 Builder 和应用覆盖。显式关闭 Sentinel 不触发默认接入。缺少相应类时退让。
3. 验证逻辑服务名、路径模板和出站资源，补充默认行为和关闭方式。仅改 Boot，不调整 Cloud、Tencent、网关及通用 Feign Starter，不发布任何规则。

### Risks

Spring Cloud Alibaba 在未配置总开关时默认启用 Sentinel。默认适配会改变既有调用链，因此只让明确启用 Sentinel 的服务继承。显式 Feign 配置和自定义 Builder 继续生效。

### Proof

用 ApplicationContextRunner 覆盖默认值、开关组合、用户覆盖及缺依赖。隔离回环 HTTP 集成测试确认真实 OpenFeign 调用产生可匹配的出站资源，关闭后不采集。执行目标模块测试、集成测试和变更文件 Checkstyle。

### 实施与开发自检

- 按计划仅在 Alibaba Starter 补充环境默认值，使用官方适配器，无新增依赖或计划偏差。保留调用方的显式 Feign 选项和自定义 Builder。
- 改动前，显式启用 Sentinel 时回环请求成功，但缺少出站资源。改动后，使用测试专用 application.yml 启用总开关，真实 OpenFeign 调用记录 `GET:http://inventory/stock/{sku}`。未配置、显式关闭总开关和单独关闭 Feign 的三种场景均请求成功且未产生该资源。
- Java 17 隔离构建通过 70 个单测、SentinelFeignIT 和 SentinelSnapshotIT 两个集成测试。3 个新增 Java 文件的 Checkstyle 均通过。未连接实际 Nacos、未发布规则、未部署镜像。正式测试阶段待工程师确认。

## 2026-12-19 应用治理模块命名修订

本节落实用户确认的模块与包名调整，更新上面已接受计划中的路径。Management 名称、源码和引用保持现状。其他框架接入另列，改名本身不增加拦截行为。

### Files that change

Boot 根 README.md、macula-boot-parent/pom.xml，以及 macula-boot-starters/macula-boot-starter-cloud 下的 README.md、pom.xml 和 macula-boot-starter-cloud-{alibaba,alibaba-scg}/pom.xml。原 macula-boot-starter-cloud-sentinel 改为 macula-boot-starter-cloud-alibaba-sentinel，迁移其 pom.xml、README.md、AutoConfiguration.imports 和全部 6 个生产类、3 个测试类。dev.macula.boot.starter.cloud.sentinel 改为 dev.macula.boot.starter.cloud.alibaba.sentinel。

Cloud 的 macula-cloud-governance 仅调整 service/support/sentinel 下 SentinelCapabilityResolver、SentinelRuleSupport、SentinelRuleValidator 和测试 SentinelGovernanceIT、SentinelProtectionIT、SentinelResourceCatalogTest 对 SentinelSnapshotEndpoint 的引用。

### Order of work

1. 保留工作区未提交实现，将模块、目录、Java 包与自动配置入口一起迁移。同步父 POM、聚合 POM、两个上游 Starter 和文档。
2. 更新 Governance 的直接引用，用当前 Boot 在隔离 Maven 仓库构建和验证 Cloud。既有的配置键、规则名、管理端口、端点 ID 及响应结构不变。

### Risks

直接依赖旧坐标或 import 原 Java 包的应用要同步迁移并重新编译。消费 Alibaba/Alibaba SCG 上层 Starter 时由同版父 POM 传递新坐标。回退时 Boot 及引用旧包的调用方一起回退。忽略本机构建产物，保留用户已有工作，不部署、推送或发布规则。

### Proof

检查无旧源码、自动配置和构建引用。核对打包的自动配置入口、Management 未变、Tencent 未引入。验证 Sentinel 与 Feign 的单测、回环集成、Cloud Governance 的编译、快照与目录测试。运行变更 Java 的 Checkstyle。

## 2026-12-19 开源框架与出站请求适配补充（用户已确认）

依据两仓已接受的应用治理 R1、R3、R5。用户选择覆盖 Boot 使用的框架和 IAM、System 的 RestClient、JDK HttpClient。沿用前面已确认的改名。参考 [Sentinel 官方适配清单](https://sentinelguard.io/zh-cn/docs/open-source-framework-integrations.html)、[1.8.9 适配模块](https://github.com/alibaba/Sentinel/tree/1.8.9/sentinel-adapter) 和本地 2025.1.0.0 依赖。类名均对应同名 Java 文件，测试位于同模块 src/test/java。

### Files that change

- Boot 在上述迁移清单基础上，更新 macula-boot-parent/pom.xml、cloud-alibaba/Sentinel.md、cloud-alibaba-sentinel 的 pom.xml、README.md、AutoConfiguration.imports、SentinelResourceIntrospector、SentinelResourceIntrospectorTest。在新包 dev.macula.boot.starter.cloud.alibaba.sentinel 内新增 SentinelAdapterAutoConfiguration、SentinelOperations、SentinelReactorAdapter、SentinelRocketMqAdapter 和对应测试 SentinelAdapterAutoConfigurationTest、SentinelOperationsTest、SentinelReactorAdapterTest、SentinelRocketMqAdapterTest、SentinelDubboIT、SentinelHttpIT。补充 macula-boot-starter-{dubbo,rocketmq} 的 README.md。模块名简写均含 macula-boot-starter- 前缀。
- Cloud Governance 复用改名清单中的 SentinelResourceCatalogTest，调整 SentinelResourceCatalog、SentinelMetricsClient 和 README.md 中的资源识别。没有配置发布协议或 Admin 菜单变化。
- Cloud IAM 的 README.md、config/{IamProviderClientConfiguration,IamLoginSecurityConfiguration,IamSecurityMaintenanceConfiguration}，integration/identity 下 dingtalk/{DingtalkClient,DingtalkDirectoryClient}、feishu/{FeishuClient,FeishuDirectoryClient}、github/GithubClient、wechat/WechatClient、wecom/{WecomClient,WecomDirectoryClient}，integration/{activation/KongMemberProfileLookup,geo/impl/ConfiguredIpGeolocationClient,geo/impl/TencentIpLocationTransport,revocation/http/HttpRevocationCallbackClient}、security/device/AndroidIntegrityVerifier。
- Cloud System 的 README.md、service/iam/support/{DingtalkAccountSourceAdapter,FeishuAccountSourceAdapter}。IAM 和 System 各自的 message/sms/{impl/CustomHttpSmsSender,support/CustomSmsHttpClient}。两个模块各加 config/SentinelOutboundIT，补充已有 IAM 的 IamProviderClientConfigurationTest、DingtalkClientTest、ConfiguredIpGeolocationClientTest 及 System 的 DingtalkAccountSourceAdapterTest、两个模块的 CustomHttpSmsSenderTest。Cloud 路径相对相应 dev.macula.cloud.<模块>。

### Order of work

1. 先独立完成已确认的名称迁移和跨仓引用核对。再以现有版本 Sentinel 1.8.9 写条件装配与集成测试。保留现有 Spring MVC、WebFlux、Gateway、OpenFeign 和注解适配，RestTemplate 使用 SCA 已有的 @SentinelRestTemplate。避免重复拦截 Servlet、Feign 和底层 OkHttp。Apache HttpClient 和 gRPC 按下方扩展方案接入。暂不引入 Zuul 等未选框架。
2. Dubbo 3.2.19 使用官方 sentinel-apache-dubbo3-adapter，版本由父 POM 管理。仅在显式选择它的 Dubbo 应用中引入，Boot 用测试依赖真实核验 SPI。该 JAR 自带自动激活的 Filter，不能通过 Spring 条件禁用，故不传递到普通 Starter。给出启用时的 Maven 依赖和停用时移除适配器或排除原生两端过滤器的示例。只在运行证据指向 RPC 时接受严格的 Dubbo Java 接口及方法签名，类型名不含实参，保留原资源名。Boot、Governance 两端均校验，同名冲突保留待识别。
3. 只在 Alibaba Starter、显式 spring.cloud.sentinel.enabled=true 且相应依赖可用时装配新增能力。RocketMQ 按官方手动埋点方式提供显式消费入口，用静态 group:topic 包围每次监听器处理，拒绝或业务异常交回原消费重试，保留灰度、事务和顺序语义。Reactor 对指定 Mono/Flux 使用官方 SentinelReactorTransformer，按订阅计数，保持异常、背压和取消。两者提供可运行测试和接入示例。两仓目前没有生产 Dubbo 接口或 RocketMQ 消费者。现有网关路由由 SCG 保护，不全局拦截 Reactor 或改动 MFA 链。
4. Boot 提供可覆盖的出站执行入口，未开启、缺少 Sentinel 时原样调用。IAM、System 通过构造器接入，每个实际的 RestClient 请求和直接 JDK HTTP 调用在发出前进入一次，覆盖响应体读取，JDK sendAsync 覆盖现有有界等待与取消。沿用现有请求工厂、禁用重定向、超时、响应体上限、中断和异常转换。按供应商和操作固定资源名，禁止采集 URL、请求头、参数、用户数据、凭据和响应体。不重复处理 RestClient 下的 JDK 传输、缓存命中和本地校验。拒绝时不发包，不伪造授权或发送成功，不扩大重试。
5. 在现有只读快照与治理目录中验证出站、RPC 入站、消费和内部资源的类别。只凭静态声明不显示运行流量，不推断热点参数。保持现有权限与脱敏。更新文档，隔离构建 Boot，再以相同构件验证 Cloud。

### Risks

- 官方 Dubbo SPI 是显式引入即生效的例外，文档需说明 Spring 总开关作用域。Tencent、通用 Feign 和独立 Dubbo、RocketMQ Starter 均不得传递新的 Alibaba 依赖。普通应用不增加业务开关。官方适配器缺失不能导致应用启动失败。
- 新的资源可能命中已有同名规则。对外调用只按固定操作命名，未明确匹配的资源不可自动提升权限。限流、异常、超时、取消和线程切换都必须释放资源。回退按同版 Boot 和 Cloud 一起执行。不触碰存量配置、数据库或 Nacos，不发布规则、部署镜像或推送。

### Proof

1. Boot 用 ApplicationContextRunner 和过滤类加载器覆盖显式开启、关闭、缺省、用户 Bean、缺可选依赖。真实 Dubbo 3 SPI 验证 Consumer、Provider、方法重载及禁用。RocketMQ 在不连接 Broker 的监听器测试中检查正常、受阻未调用、异常传播。Reactor 验证每次订阅、成功、失败、取消和拒绝。测试显式 RestTemplate 及 Feign 的回环请求。
2. Boot 和 Cloud 用隔离进程、合成凭据和本地 HTTP 验证正常响应、超时、错误状态、阻断零请求、清理和原有异常映射。核对敏感输入不进入资源名，RestClient 不被底层重复采集，包含 IAM 和 System 两种客户端。Governance 验证目录、指标、规则原名、同名歧义、越权和恶意签名。
3. 运行受影响模块 Maven 单测、定向 IT、变更 Java 的 Checkstyle 和隔离打包。验证依赖管理、自动装配清单、Tencent 隔离和 Governance 编译。区分模拟与真实外部设施测试，禁止使用真实身份和实际业务请求。

### 计划审查后的约束

- Dubbo 以官方 `-Dcsp.sentinel.dubbo.resource.use.prefix=true` 配合默认 `dubbo:provider:` 与 `dubbo:consumer:` 前缀区分方向。Sentinel 1.8.9 按名称合并资源，不能事后从同名节点还原双向调用。仅在适配器可用、前缀已开启、原始名称符合安全签名、COMMON_RPC 和 IN/OUT 方向一致时识别。适配器存在且缺少独立方向证据的 RPC 标记待识别或过滤，禁止据此新增或改写规则。补充同 JVM 同接口双向、无前缀和方向矛盾测试。文档说明已有无前缀规则不会自动迁移，不能在生产中静默改名。
- Governance 的 SentinelResourceCatalog 仅对已验证 Web 来源解析器的 Web 入站保留 authority。RPC、消息和未知适配器不继承 Web 证据。扩展同目录 SentinelRuleValidatorTest 和 SentinelResourceCatalogTest，验证同实例混合资源下的操作和发布拒绝。SentinelMetricsClient 已调用统一可见性检查，直接回归该路径，无须修改此文件。
- 在出站资源退出前以不含供应商内容的错误标记计入网络故障、超时和 HTTP 5xx，避免返回值型失败漏记、异常重复计数及重写业务结果。Kong exchange、腾讯定位和 Android 校验分别验证返回值、正常未命中、5xx、异常计数及受阻行为。在隔离测试 JVM 内用临时规则验证熔断后目标零请求并恢复测试状态，绝不向运行环境写规则。

### 2026-12-19 扩展方案 · Apache HttpClient 与 gRPC（用户已确认）

依照用户反馈把两者列入本期可选适配范围，继续使用现有 Sentinel 总开关。仅显式选用的业务客户端和服务端接入。禁止按类路径存在就全局包装第三方 SDK，不接管 Nacos、SnailJob 的内部通信。参考 [官方适配范围](https://sentinelguard.io/zh-cn/docs/open-source-framework-integrations.html)、[Sentinel 1.8.9 Apache 适配器 POM](https://repo.maven.apache.org/maven2/com/alibaba/csp/sentinel-apache-httpclient-adapter/1.8.9/sentinel-apache-httpclient-adapter-1.8.9.pom)、[Spring Boot 4.0 依赖管理](https://docs.spring.io/spring-boot/4.0/appendix/dependency-versions/coordinates.html)。

1. Apache HttpClient 5 Classic 是主路径。Spring Boot 4.0.8 管理 5.5.2，复用上文出站执行入口，按业务操作保护直接同步请求，覆盖响应体处理。4.x 同步客户端提供官方 sentinel-apache-httpclient-adapter 的按需示例和兼容性验证，不传递引入旧版 HTTP 栈。两条路径互斥，已由 Feign、RestClient、RestTemplate 保护的请求不再包第二层。官方 4.x 路径需核对资源命名，仅纳入能使用静态安全名称的调用。首版不含 Apache 异步客户端。
2. gRPC Java 使用官方 sentinel-grpc-adapter 提供的 ClientInterceptor 和 ServerInterceptor。在指定的业务 Channel 和服务上显式注册，首版仅保护 unary 方法，流式调用原样通过。按服务描述符确认的完整方法名展示客户端下游调用和服务端对外接口，禁止使用请求消息、地址或 Metadata 命名。保留原规则标识，不能只凭字符串或 OUT 推断方向。同进程同方法双角色或缺乏方向证据时禁止据此新增、改写规则。拒绝沿用官方 gRPC 状态，保留原取消、超时和错误语义。
3. 文件增量限于已列 Boot 父 POM、新 Alibaba Sentinel 模块的依赖、文档、自动配置及资源识别，新增 SentinelApacheHttpClientAdapter、SentinelGrpcAdapter 及 SentinelApacheHttpClientIT、SentinelGrpcIT。复用 Governance 的 SentinelResourceCatalog、SentinelResourceCatalogTest、SentinelRuleValidatorTest。按需引入依赖，确保无相关框架的应用照常启动。
4. 以回环 HTTP、进程内 gRPC 验证正常、阻断零业务调用、非成功状态、超时和取消清理，核对同名双角色、流式透传、无依赖及缺省开关、无重复采集、资源名无敏感信息。与之前的 JDK HttpClient 异步调用测试独立。

**gRPC 客户端接法需调整。** [1.8.9 官方客户端拦截器](https://github.com/alibaba/Sentinel/blob/1.8.9/sentinel-adapter/sentinel-grpc-adapter/src/main/java/com/alibaba/csp/sentinel/adapter/grpc/SentinelGrpcClientInterceptor.java) 在创建调用时取得异步资源。若 start 同步失败且没有后续通知，直接注册可能占用并发配额。客户端需要通过适配层处理启动失败、取消和关闭的竞态，保证只释放一次并保留原异常。验证不触发回调的 start 失败、重复终止通知和随后请求恢复通过。用户已确认包含此项的方案。

### 框架适配实施记录与偏差（2026-12-19）

- 在原有 SentinelResourceMetadata 中集中定义 gRPC 完整方法名和 Dubbo 默认方向前缀及签名校验，供 Boot 与 Governance 同时使用。这样两侧接受的语法一致，资源原名、快照字段、规则格式和发布协议保持不变。Governance 过滤了某台实例上的冲突证据时，同名资源也不能借其他实例获得写权限。
- IAM 增加同包 AndroidIntegrityVerifierTest，使用测试传输和合成凭据验证 400、500 与拒绝的不同结果。通过包内构造器注入测试传输，不改生产端点。部分登录测试仅装配认证组件，未加载自动配置。客户端在缺少执行入口时保留直接调用构造路径，完整应用仍优先注入已装配的入口。
- RocketMQ 测试依赖引入的 gRPC 1.53 与进程内测试所用的 1.76 不兼容。仅在测试依赖排除 RocketMQ 传递的 io.grpc 组件，使用应用真实的 RocketMQListener 接口，不升级应用的传输栈。Dubbo 使用官方 3.x SPI 与本地模拟 Invoker 验证，无须启动注册中心。没有接入真实 Broker 或远端供应商。
- 熔断回环测试固定使用无自动重试的请求工厂与 500，避免底层重试 503 让一次逻辑调用对应多次网络请求。生产请求工厂、超时、重试和中断策略不变。所有测试规则只在隔离 JVM 中载入并恢复。未改动 Nacos、认证流程、部署配置和镜像。

**实施自检。** 使用 Java 17 和隔离 Maven 本地仓库构建 Boot，再让 Cloud 使用相同构件。Boot 在 Alibaba Sentinel、Alibaba 和 Alibaba SCG 依赖范围内以 `*Sentinel*Test` 与 `Sentinel*IT` 运行 33 项，全部通过。Cloud 的 IAM、System、Governance 使用 `local` 构建配置运行默认命名的单元测试和两个 `SentinelOutboundIT`，共 1,459 项，1,455 项通过。4 项因缺少旧版 IAM 类、HTTPS 或 OIDC 测试环境而跳过。另行执行 `SentinelGovernanceIT` 的 13 项全部通过，使用模拟的 Nacos 和监控数据。未执行需要写入一次性 Nacos 的流量防护验证。Boot 26 个和 Cloud 34 个 Java 文件通过 Checkstyle，两仓通过 `git diff --check`。这部分为实现期间的自检，正式验证仍由后续阶段处理。

## 第三方 Feign 与 HTTP 适配器迁移（2026-12-19，用户已确认实施并验证）

依据 Cloud 的应用治理规格 R1、R3、R5 及用户确认的 Feign 优先方向。仅本节调整前述 HTTP 调用实现。目标是让业务层直接调用接口，不注入、调用或捕获 `SentinelOperations`。保留上一阶段已确认的其他功能、工作区改动和验证记录。

### Files that change

沿用本文件开头的路径约定，类名对应同名 Java 文件。以下为增量清单，禁止为了迁移改变现有内部 Feign 客户端或其网关 JWT 协议。

- Boot 的 `macula-boot-starter-feign` 在 `dev.macula.boot.starter.feign` 下新增 `config/ExternalFeignConfiguration`、`external/{ExternalOperation,ExternalFeignClient,ExternalFeignException}`、`config/ExternalFeignConfigurationTest`，更新 README.md。仅提供通用第三方客户端隔离、操作标识和扩展接口，不依赖 Alibaba。复用现有 OpenFeign 与 OkHttp。
- Boot 的 `macula-boot-starter-cloud-alibaba-sentinel` 调整 pom.xml、README.md、SentinelAdapterAutoConfiguration、SentinelOperations、SentinelApacheHttpClientAdapter、SentinelResourceIntrospector。新增 SentinelExternalFeignAdapter、SentinelRestClientInterceptor、SentinelJdkHttpClient。修改 SentinelAdapterAutoConfigurationTest、SentinelOperationsTest、SentinelApacheHttpClientIT、SentinelResourceIntrospectorTest、SentinelHttpIT，新增 SentinelJdkHttpClientIT。仅按需依赖 Feign Starter。相邻 `macula-boot-starter-cloud-alibaba` 更新 README.md、Sentinel.md，新增 `config/SentinelExternalFeignIT`。不修改父 BOM。
- Cloud IAM 更新 README.md、`config/{IamProviderClientConfiguration,IamLoginSecurityConfiguration,IamSecurityMaintenanceConfiguration}`，新增 `config/IamExternalHttpConfiguration`。固定地址接口放在 `integration/feign/{DingtalkApi,DingtalkLegacyApi,FeishuAccountsApi,FeishuOpenApi,GithubOAuthApi,GithubUserApi,WechatApi,WecomApi,TencentLocationApi,GooglePlayIntegrityApi}`。保留 `integration/identity` 现有子包的 DingtalkClient、DingtalkDirectoryClient、FeishuClient、FeishuDirectoryClient、GithubClient、WechatClient、WecomClient、WecomDirectoryClient 处理登录、缓存和目录映射，替换其中传输部分。同步修改 `integration/geo/impl/{ConfiguredIpGeolocationClient,TencentIpLocationTransport}`、`security/device/AndroidIntegrityVerifier`、`integration/activation/KongMemberProfileLookup`、`integration/revocation/http/HttpRevocationCallbackClient`。
- Cloud System 更新 README.md、新增 `config/SystemExternalHttpConfiguration`、`integration/feign/{DingtalkApi,DingtalkLegacyApi,FeishuOpenApi}`，修改 `service/iam/support/{DingtalkAccountSourceAdapter,FeishuAccountSourceAdapter,DirectoryHttpClient}`。两服务均调整 `message/sms/{impl/CustomHttpSmsSender,support/CustomSmsHttpClient}`、CustomHttpSmsSenderTest、`config/SentinelOutboundIT`，新增 `config/ExternalFeignIT`。厂商契约保持在各自服务内部，不改 System API。
- IAM 测试同步调整 IamProviderClientConfigurationTest、IamProtocolTest、DingtalkClientTest、DingtalkDirectoryClientTest、FeishuClientTest、FeishuDirectoryClientTest、GithubProviderAdapterTest、WechatClientTest、WecomClientTest、WecomDirectoryClientTest、WecomProviderAdapterTest、{Dingtalk,Feishu,Wechat,Wecom}LoginModeTest、ConfiguredIpGeolocationClientTest、TencentIpGeolocationClientTest、AndroidIntegrityVerifierTest、KongMemberProfileLookupTest。System 调整 DingtalkAccountSourceAdapterTest、FeishuDepartmentSelectionTest。Governance 仅改 README.md 和 `service/support/sentinel/SentinelResourceCatalogTest`，复用现有安全 HTTP 操作名、权限和规则核验。

### Order of work

1. 先固定当前调用清单、操作名、认证头、请求编码、异常分类和超时契约。对照原有应用测试及 Boot 的 HeaderRelayInterceptorTest 与 SentinelFeignIT。用显式 `@EnableFeignClients(clients=...)` 在 IAM、System 分别注册。固定 HTTPS 目标按域名拆分，用独立 contextId。浏览器授权地址、OAuth 回跳、登录票据、令牌缓存、MFA 和目录业务逻辑不变。
2. 在 Boot 的第三方 Feign 专用子容器中配置 `FeignClientConfigurer.inheritParentConfiguration()=false`、独立原生 Builder、无内部头/拦截器的专用客户端、无自动重试与重定向、关闭原始报文日志及安全错误解码。专用配置不进入全局组件扫描。仅允许契约声明的目标及厂商头，发送前核对 HTTPS 目标，阻断跨域、动态 URI 和内部认证串入。不能移除业务显式传入的厂商 Bearer。关闭 Sentinel 仍保留隔离。原内部 Feign、灰度、JWT 转发和官方 Sentinel Builder 全部保留。
3. Spring Cloud Alibaba 2025.1.0.0 官方 Feign 处理器把目标 URL 拼入资源名。外部接口使用中性的 `@ExternalOperation` 标记已有固定操作，Boot 在专用 Builder 的方法调用处接入一次保护，沿用 `http.<供应商>.<操作>`，包括多个域名、同路径不同业务和复用同一规则的变体。禁止同时经过官方二次采集或传输层二次采集。显式开启 Sentinel 且 Feign 保护有效时启用，遵守显式关闭及用户覆盖。未安装或关闭时只保留客户端本身。只采集固定操作标识，禁止采集实参、目标地址、请求头、令牌、响应体。快照仅承认已注册、显式使用第三方配置且具有有效标识的声明，不把真实地址放入 service 或 path，不触发外部接口发现。运行统计与规则均使用原名，冲突按现有规则降级。
4. Boot 保留通用适配能力。RestClient 在构建时对选定客户端安装拦截器，响应体关闭或读失败时释放。JDK 客户端装饰原 HttpClient，覆盖 send 与两个 sendAsync 重载，保留底层取消，使用异步入口一次释放。Apache 5 Classic 在构建时通过执行链拦截，仅选择一层保护，保留原 execute 调用兼容和响应体生命周期。仅在 Spring 装配中为选定客户端绑定固定操作名，不拦截 Feign 底层、Nacos 或第三方 SDK。复用原自动配置，不新增业务开关。
5. 先装入隔离 Maven 仓库，再迁移 IAM 和 System。钉钉、企业微信、微信、飞书、GitHub、腾讯 IP 定位及 Google Play 完整性解码走固定 Feign 接口。腾讯保持原查询串、签名输入、500 ms 连接、1 秒总预算和 64 KiB 读取上限。Google 保留原凭据取得、5 秒请求限制与无效和不可用的区别。各厂商保留原表单、JSON、查询串和分页契约，保留必要的非成功状态供业务判定。会员查档仍用独立 RestClient，短信、撤销仍用 JDK 客户端，由配置类装配。移除业务和生产构造器的 Sentinel 类型，保留现有超时、限长、取消、中断及禁止重定向策略。
6. 用最新 Boot 构件验证两仓，核对实际注册、错误路径和治理展示。仅交付本地代码、说明和验证结果。无 Nacos 写入、真实第三方请求、镜像更新、推送或发布。

### Risks

- 默认 Feign 会转发内部身份，默认错误解码可能输出原始响应。外部配置必须单独验证实际线上发送的头、日志、指标和异常。关闭父配置继承后，显式设置超时、编码、重试与客户端。显式 URL 和同名内部服务不可混用。
- 仅设置连接与读超时无法保证总耗时。腾讯用专用传输将期限覆盖取连接、请求与有界读取，超时取消真实交换。5xx、传输失败和超时按一次故障计数，正常未命中、合法 4xx 与业务拒绝不累计为供应商故障。拒绝调用不得消费授权码、伪造成功、降级放行或触发重发。
- 静态操作名需保持现有规则生效，禁止将 URL 作为别名替代真实执行键。保留旧快照和内部 Feign 协议。无数据迁移。回退时先恢复 Cloud 原客户端，再回退 Boot 增量，保留原规则和本地其他改动。

### Proof

- Boot 第三方与内部 Feign 同一 Spring 上下文，以本地测试传输验证继承隔离、厂商凭据、原内部 JWT 行为、错误脱敏、无重定向和零重试。检查自动装配、显式关闭、缺依赖、用户覆盖、仅一次计数、4xx/5xx、开路零请求、声明未调用和同名歧义。关闭时不降低凭据隔离。
- HTTP 适配器用回环服务验证响应体慢读、异常和关闭、异步取消竞态、同步启动失败、超时、中断、并发名额恢复及无重复保护。各框架保留原测试。只在测试 JVM 加载临时规则并恢复。
- Cloud 验证真实 Feign 编解码和本地合成供应商响应，保留微信各登录方式、钉钉多步骤、飞书授权、GitHub 表单、通讯录完整分页、腾讯查询编码与超限、Google 无效证明、会员查档 404、短信与回调契约。治理目录和监控投影验证原资源名、发现权限、无地址无凭据和可编辑条件。检查两服务业务源码无 SentinelOperations 调用，覆盖仅装配部分组件的登录测试。
- 运行受影响 Boot 模块 Surefire 和 Failsafe，Cloud 以 local 执行 IAM、System、Governance 单测及定向 IT，两仓检查变更 Java 的 Checkstyle、差异和构件一致性。跳过项与外部条件单列。

### Plan 审查后的实施约束

- Feign 13.6.1 的连接和部分读体错误会绕过 ErrorDecoder。通用 ExternalFeignConfiguration 在最外层封装一次方法调用，始终覆盖模板构造、传输、读体和解码失败。仅向上抛出保留故障分类、HTTP 状态和已有安全诊断字段的 ExternalFeignException，不持有原请求、原始响应、异常链或 suppressed 内容。保留中断标志和原有认证失败映射。对含合成授权码、查询串密钥及厂商令牌的失败请求，在开关两态核对异常对象、日志、监控标签和快照。父容器的 Builder 定制器也要纳入隔离验证。
- OkHttp 4.12.0 即使关闭连接重试，也可能在 503 携带 Retry-After 为 0 时再次发送。第三方专用传输在网络拦截器中移除可触发这次重发的 503 重试提示，保留原业务状态和响应体。每个业务请求只允许一次网络发送，包括可能的自动后续请求。使用真实 OkHttp 与回环服务器验证 GET、授权码 POST 分别返回上述 503 时只收到一次，故障只计一次，禁止重定向和 408 重发。测试地址和证书仅在测试作用域注入，生产不放松目标与 TLS 校验。
- 实例的 HTTP 节点和静态第三方声明同名时，显式核对已注册的操作、COMMON_WEB 和 OUT，匹配才复用原名，避免当前通用分支一概标为 UNKNOWN。检查同名冲突、未观测声明、缺少发现权限以及普通轮询均不泄露接口信息。

### 第三方 Feign 迁移实施记录与偏差（2026-12-19）

- IAM 注册 10 个固定站点契约，System 注册 3 个，共 34 个 Feign 方法。企业微信的网页和应用内用户查询继续共用 `http.wecom.currentUser`。按应用逐项比对固定调用和保留的动态调用，IAM 的 26 个、System 的 11 个操作名均与迁移前一致。内部 Feign 与官方 Alibaba Builder 保持原状，外部专用 Builder 复用 Spring 契约和编解码。两服务的生产代码不再引用 `SentinelOperations`。
- 补改 IAM 已有的 `authentication/thirdparty/provider/ProviderFailureDiagnostics.java`，在抛出异常前复用原有的数字错误码和权限白名单，保留钉钉子码及飞书授权判定。SpringEncoder 在 DEBUG 级别会格式化请求体，专用编码器隐藏 Map 的日志文本，同时保留实际编码。回环测试开启 DEBUG，检查授权码、厂商令牌、错误正文和查询串不出现在异常、日志、指标标签和资源名里。
- 补改 System 的 `service/iam/impl/DirectoryDepartmentSelectionService.java`。仅迁移目录适配器会使上层捕获不到原有 403，导致错误提示失真。用 `FeishuDepartmentSelectionTest` 验证 403 和 503 的差异。腾讯和 Google 契约使用 ResponseEntity，继续按精确 HTTP 状态判定业务结果。未改登录协议、授权规则或缓存键。
- RestClient 和 Apache 5 复用同步响应的读取与释放逻辑，JDK 客户端返回原始 Future 以保留取消传播。会员查档、短信及撤销回调只在 Spring 装配处选择适配器。保留原管理端口、认证及订阅配置。未发布规则、操作 Nacos、联系真实厂商、更新镜像或推送远端。

**实施自检结果。** 使用 Java 17、隔离 Maven 仓库和源码副本，未改写默认仓库。Boot 对 Feign、Alibaba Sentinel、Alibaba 和 Alibaba SCG 执行定向 `verify`，涵盖 Feign、请求头转发、Sentinel 与 Nacos 延迟注册单测和 `Sentinel*IT`，共 55 项通过。未运行需要真实 Nacos 的注册集成测试。Cloud 以相同 Boot 构件执行本地 `clean test -Plocal`，对 IAM、System、Governance 及依赖运行默认命名的单测和 `ExternalFeignIT`、`SentinelOutboundIT`、`SentinelGovernanceIT`，共 1,476 项，1,472 项通过，0 项失败，4 项因缺少旧版 IAM 会话类目录、HTTPS 回环服务和 OIDC Nacos 测试端点跳过。厂商接口用合成响应或本机回环验证。Boot 43 个和 Cloud 68 个 Java 文件的 Checkstyle 均为零违规。已核对 Boot 相关模块的源文件、隔离仓库中的产物及 Cloud 71 个同步文件，两个工作区差异检查均通过。

### 动态地址统一使用 RestClient（2026-12-19，用户对已确认方案的修订）

用户确认上一版，并要求动态地址也统一使用 RestClient。本节替换第 5 步中保留业务层 JDK HttpClient 的约定。固定站点仍用 Feign，保留 Boot 提供的通用 JDK、Apache 等可选适配器。

1. 更新 IAM、System 的外部 HTTP 配置和自定义短信客户端，以及 IAM 的撤销回调和定时任务装配。复用会员查档的专用 RestClient 模式，按操作分别注入，不复用内部认证头。由 Spring 的 JDK 请求工厂管理实际连接，只有 RestClient 层接入 Sentinel。
2. 维持 `http.sms.submit`、`http.iam.revoke`、`http.kong.memberProfile` 和原超时。短信与撤销继续限制 64 KiB，禁用重定向，不自动重发，保留中断、错误分类、回执与持久化重试语义。回调的 HTTPS、目标校验和独立 Bearer 规则保持原样。
3. 更新两服务 README、CustomHttpSmsSenderTest、SentinelOutboundIT 以及 IAM 的 IamRevocationDispatcherTest、IamSecurityConcurrencyIT。以模拟传输和本机回环验证正常请求、拒绝、慢响应、限长、超时、中断与重试，执行受影响模块回归和代码检查。沿用隔离构建，不写 Nacos、不更新镜像、不发布。

**实现细节。** Spring 7 的 JDK 响应在关闭时默认会排空正文，JDK 17 的响应流在等待读取时也可能忽略中断。为保留三处原有的有界接收、取消及错误计数，在 Boot Web 的 `interceptor` 下增加显式使用的 `BoundedResponseInterceptor`、同名测试和 README 说明。让它排在 Sentinel 内层，超限时提前关闭实际响应流，不注册全局 Bean，不引入依赖。会员查档已经使用独立 RestClient，原有未命中与签名处理保持不变。

**动态地址实施与验证（2026-12-20）**

- IAM 的会员查档继续使用 `kongMemberClient`，短信使用 `smsRestClient`，撤销使用 `revocationRestClient`。System 短信也改为 `smsRestClient`。各客户端分别装配。业务代码不再调用 JDK 的异步发送接口，移除了三份重复的回执订阅器。JDK 仅作为 Spring 请求工厂的底层传输，三个 Sentinel 操作名保持不变。
- 回环测试覆盖超限、禁止重定向、慢响应、收到响应头后的主动中断、限流零发送及并发名额释放。回调按独立凭据与逐令牌回执验证。MySQL 集成测试中多个身份可能共享一批待办，最初按请求次序模拟回执会误判，已改成按投递批次模拟，并验证失败时保留令牌、成功后再擦除。未改生产重试逻辑。
- Java 17 隔离构建通过。Web Starter 156 项单测、2 项集成测试通过。Cloud 以 local 运行 IAM、System 单测及 ExternalFeignIT、SentinelOutboundIT，1,395 项中首次通过 1,394 项。对缺少历史类的旧会话兼容测试，使用 Cloud `c364b4e852` 及本地缓存的同期 Crypto 依赖在临时目录编译基线，重跑该类 4 项全通过。另从 `cb83d11d` 提取历史建表夹具，用独立临时 MySQL 8.4 验证 IamSecurityConcurrencyIT，10 项通过。合计去重 1,563 项通过。Boot 2 个、Cloud 12 个 Java 文件 Checkstyle 零违规，已逐文件核对隔离构建源、Boot Web 构件和工作区差异。
- 第三方只使用回环与模拟应答。未接触现有业务库、真实供应商和 Nacos，未发布规则或更新镜像。隔离 Maven 仓库不替换本机默认依赖。

### 正式验证补记（2026-12-20）

- 用户已确认动态地址使用 RestClient 的实现。验证阶段发现 JDK HTTP 测试会在统计回调完成前读取计数。仅调整 `SentinelJdkHttpClientIT`，在短于服务端延迟的期限内核对 503 及取消后的异常次数和并发释放。
- 按 Cloud 已确认的 [设备登记计划](../../../../macula-cloud/.sdlc/iam-device-intelligence/plan.md)，将 `TotpCredentialRepositoryIT` 中模拟当前设备的过期版本替换为协议常量。生产认证逻辑、客户端和测试断言不变。
- 详见[验证记录](verification.md)。本轮未向 Nacos 写入或更新镜像，涉及真实发布的验证仍待独立环境。

### 按用户确认分开资源提示和规则发布检查

- 保留原管理端口、敏感资源过滤、快照上限和旧综合标志，补充运行资源覆盖标志。Governance 兼容只有综合标志的实例。运行资源或声明目录不全只提示部分资源未展示，继续禁止对没有可信证据的资源新建或修改规则。
- 已绑定类型逐实例核对规则摘要。缺失或格式异常仅限制受影响类型，网关流控与 API 分组联动检查。首次写入允许 Nacos 目标文件尚不存在，仍要求实例有有效摘要。订阅归属、环境冲突、实例不可用、实例上限、授权、文件读取和版本检查保持不变。预览、确认及回滚均按当时的快照校验。
- 在既有应用治理计划的 Boot 端点、Governance 判定及投影、Admin 提示和相关测试内实施。验证过滤后仍能预览、摘要缺失时拒绝、实例及环境变化、旧版兼容和两种提示并存。不向实际 Nacos 发布规则，不更新运行镜像。
- Boot Sentinel 单测 21 项和快照集成测试 4 项通过。Governance 单测及 SentinelGovernanceIT 通过 91 项，3 项因缺少 HTTPS、OIDC 条件跳过。确认发布与回滚均验证了缺少摘要时不会占用目标或写入。Admin 单测 370 项、Cypress 模拟接口 50 项通过。Docker 模式构建、ESLint 及两仓 10 个 Java 文件的 Checkstyle 通过。
- 只读获取本机四个服务的旧版快照，在进程外使用新 Governance 代码核对。IAM 提供 4 类规则摘要和 4 个订阅摘要，资源不全只影响展示。Gateway 提供 6 类规则摘要、未提供订阅摘要，仍不能发布。未核对真实 Nacos 写入，未切换运行镜像。

### 下游调用的客户端标注（2026-12-20）

- 继续使用 R1、R3 的适配器元数据。Boot 在已装配的 RestClient、JDK HttpClient、Apache HttpClient 5 适配层记录固定操作与客户端。复用原有有界目录，仅在实际节点匹配时标注，不增加网络探测或第二个 Sentinel 入口。同名冲突保留待识别。
- Admin 将「下游调用」的「所属位置」列改为「调用方式」，详情和搜索共用同一标签。内部和第三方 Feign 统一显示 Feign。缺少明细的旧版保留协议，缺少适配器显示「—」。Governance 沿用原有快照和目录契约，资源名、授权及规则发布不变。
- 开发自检使用 Java 17。Boot 的 32 项单测和 15 项集成测试通过。用同一回环地址验证三类 HTTP 客户端、同步与异步、同名冲突。Governance 通过临时 Maven 仓加载本次 Boot 构件，31 项定向测试通过。Admin 单测 373 项、模拟接口 Cypress 51 项通过。检查了桌面、390 像素窄屏和双语显示，Docker 模式构建及 Java Checkstyle 通过。ESLint 仅提示 Prettier 排版。未连接真实第三方，未部署镜像或发布规则。

### 下游调用的对端与协议（2026-12-20）

沿用已接受的 R1、R3 和框架适配计划。用户确认内部、外部、待识别三种展示，协议和客户端分列，原名保留在技术详情。补充只读展示，不改变规则、授权、服务调用或统计身份。

1. Boot 的 Alibaba Sentinel 模块在原 SentinelResourceMetadata 增加可选的外部接口说明并保留旧构造。在 SentinelResourceIntrospector 读取固定 HTTPS 第三方 Feign 的静态方法和安全路径模板，同操作多个变体共用一条统计。SentinelRestClientInterceptor、SentinelAdapterAutoConfiguration 仅在专用客户端显式表明外部调用时登记协议和方法。IAM、System 的 IamExternalHttpConfiguration、SystemExternalHttpConfiguration 只标记已有外部专用客户端。禁止采集实际地址、请求路径实参、参数、请求头和正文。
2. Governance 的 SentinelResourceCatalog 和 SentinelResourceVO 复用租户、分组、授权和有界的目标 OpenAPI 目录。内部接口唯一匹配时附带摘要和跳转。外部接口仅展示可信元数据，缺少依据时显示待识别，不以查找失败断定外部。声明路径只在有发现权限时出现，轻量轮询不透传。显示信息不参与规则判定。
3. Admin 的 resourceCatalog.js、useSentinel.js、ResourceList.vue、ResourceDetail.vue 和双语文案统一展示并可搜索目标、对端 API、协议和调用方式。保留现有跳转、统计、规则和响应式布局。
4. 同步模块 README。用 SentinelResourceIntrospectorTest、HTTP 适配与快照测试、SentinelResourceCatalogTest、SentinelOutboundIT、sentinelResources.test.js 和 sentinel.cy.js 验证同平台、外部多模板、动态协议、无权限、旧快照、冲突、同名聚合、跳转与窄屏。只做本地源码和隔离构建验证，不调用真实第三方、不发布规则、不切换镜像。

**下游目标实施自检（2026-12-20）**

- 已完成上述范围。可选外部接口变体按固定操作名聚合，每项至多 8 个。首次部署时旧采集实例没有路径变体，保留已经核实的客户端和逻辑操作。动态地址只有显式外部 RestClient 上报协议及方法。普通 HTTP、RPC 不凭名称判断内外关系。继续按原始 Sentinel 名称统计、校验和发布。
- Java 17 离线 Maven 定向验证通过。Boot 的 Alibaba Sentinel 23 项单测、13 项回环与快照集成，Alibaba 内外部 Feign 10 项单测、2 项回环集成。隔离 Maven 仓和 Cloud 源码副本验证 Governance 19 项、IAM 9 项、System 5 项。补充外部路径越权测试后，沙箱内 Mockito 不能附加 JVM，改用本地隔离副本重跑 19 项通过。两仓 11 个 Java 文件 Checkstyle 零违规。
- Admin 的 378 项 Vitest、Docker 模式构建及 15 项应用治理 Cypress 模拟接口用例通过。初轮英文搜索提示断言沿用了旧文案，修订后复测通过。覆盖 390、1024、1260 和 1560 像素、对端跳转、多路径查询、只读和租户切换。ESLint 无错误，有 Prettier 排版提示，未批量改写。没有向真实第三方发请求，未修改运行镜像或发布规则。

## 下游调用累计统计补充计划（2026-12-21）

2026-12-21 用户确认按本补充计划实施并验证，暂不更新镜像。依据 Cloud 同目录 2026-12-19 已确认的 spec.md 中 R1、R3、R5，以及本次飞书部门查询的反馈。原计划的已确认范围不变。

### Files that change

- Boot 的 `macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-alibaba-sentinel/`。更新 README.md、`dev.macula.boot.starter.cloud.alibaba.sentinel` 下的 SentinelSnapshotEndpoint.java、SentinelSnapshotIT.java，新增同包 SentinelOutboundCounter.java 和 SentinelOutboundCounterTest.java。相邻 `macula-boot-starter-cloud-alibaba` 仅补充 `dev.macula.boot.starter.cloud.alibaba.config.SentinelExternalFeignIT` 回环测试。
- Cloud 的 `macula-cloud-governance/`。更新 README.md、`dev.macula.cloud.governance.service.support.sentinel` 下的 SentinelMetricsClient.java 和 SentinelGovernanceIT.java。
- Cloud 的 `macula-cloud-admin/`。更新 README.md、`src/views/governance/sentinel/{resourceCatalog.js,ResourceList.vue,ResourceDetail.vue}`、`src/locales/lang/{zh-cn,en}.js`、`tests/unit/sentinelResources.test.js` 和 `cypress/e2e/sentinel.cy.js`。不改依赖、部署参数和业务调用。

### Order of work

1. Boot 在只读管理端点生存期用 Sentinel 1.8.9 的退出回调，按出站资源节点统计已完成调用，回调不可用时省略字段。排除阻断和熔断后的 Mock，沿用 Sentinel 的异常标记，未记录异常计成功，已记录异常计异常，不从业务返回体重判。一次出站执行计一次。累计请求数等于成功加异常，不含在途。完成时间与该次耗时按同一事件成对更新。仅向现有已识别的 OUTBOUND 资源返回可选统计，现有 QPS、RT、限流、Mock、规则发布均不变。
2. Governance 先沿用资源可见性与实例校验，再对新增统计白名单投影。成功与异常用非负十进制长整数字符串，累计请求数由两者相加。最近完成时间为毫秒时间戳，耗时以毫秒计。丢弃非法、超范围、缺字段和多余内容，保留原实时指标。完整报告和轻量轮询一致。
3. Admin 在「下游调用」列表直接显示累计请求数、最近调用时间和耗时，详情补充成功、异常和逐实例五项。保留现有实时列、筛选、操作和十秒刷新，中文与英文、桌面与窄屏同步。只合并可确认同一资源的实例，使用精确整数计算。取最近完成的一次及其耗时，同毫秒时用固定的实例顺序决定。明确标明统计从实例开始采集时起。仅有声明、无有效数据时显示「—」。覆盖不足标明实例数与部分统计，重复或方向不明不混算。刷新页面不累加快照，不补造历史趋势。

### Risks

- 当前运行实例重启或端点重建后重新计数，实例上下线会改变汇总，时钟偏差会影响跨实例先后。无历史回填，不新增持久化或读取业务日志。业务拒绝可能按适配器现有定义正常返回，成功仅指 Sentinel 未记异常。
- 仅保留有上限的节点统计，避免在调用路径解析目录、保存入参、响应、异常或连接信息。处理并发、异步、同名冲突和注销，观察异常不改变原始业务结果。缺证据不展示假零。使用旧端点、回退或混部时仍可读取原实时指标。
- 保持既有管理端口、网关授权、租户范围、资源数量和响应大小约束。不新增外部调用、规则、表或开关。可独立回退三个模块。本次只实施与验证，不更新镜像或发布规则。

### Proof

- Java 17 离线 Maven 单测、集成测试与 Checkstyle。使用真实 Sentinel 与外部 Feign 回环验证单次请求在秒级 QPS 归零后仍可见，多次读不重复计数。覆盖异常、拦截、异步、并发、上限、回调注销、同名方向、时间和耗时配对。Governance 用快照替身核验权限、旧格式、截断、非法数据及完整和轻量读取。
- Admin 用 Vitest 验证大整数、多实例、缺数、最新调用配对及重启，Cypress 模拟飞书查询后再进页面、刷新、旧实例及中英文窄屏。运行 ESLint 和 docker 模式构建。仅用合成回环，不访问真实飞书，不发布配置。

### 下游调用累计统计实施记录（2026-12-21）

- 按确认范围完成，未扩展文件或改变业务调用。Boot 用限额内的节点统计出站完成事件，退出观察器异常只丢弃该次样本。Governance 在既有可见性检查后投影四个字段。Admin 按当前实例快照汇总，列表在原实时指标下补充累计请求和最近调用，详情展开成功、异常与逐实例数据。统计从端点注册开始，重建后重新计数，缺数据不回填。
- 使用包含工作区原改动的隔离副本和临时 Maven 仓库。Java 17 下 Boot 两个相关模块及依赖的单测和 `Sentinel*IT` 合计通过 118 项。真实外部 Feign 适配器请求本机回环服务，等 1.2 秒后通过 QPS 为 0，成功调用仍为 1，异常与拦截分别验证。覆盖异步、并发、观察器异常、配额与注销。首次跨仓构建因本地 POM 中的 `${revision}` 未展开而中止，按仓库约定使用 `install -Pdeploy` 在隔离仓库生成可解析的 POM 后复测通过，无远程部署。
- Governance 单测通过 92 项，指定 Sentinel 集成测试通过 23 项。3 项需要专用 HTTPS 或 OIDC 环境，1 项需要可写的隔离 Nacos，均按环境条件跳过。两仓本次 7 个 Java 文件 Checkstyle 零违规。
- Admin 的 432 项 Vitest、30 项应用治理 Cypress 模拟用例、ESLint 错误检查和 Docker 模式前端构建通过。浏览器核对中文单实例和英文窄屏混合实例，十秒刷新后累计值不重复，旧格式显示「—」。构建保留已有大分块提示。未请求真实飞书，未发布规则或配置，未更新镜像。

2026-12-21 用户确认下游调用累计统计的实施结果符合补充计划，保留代码与验证结果，暂不更新镜像。

## 2026-12-21 补充计划 · 首次请求前配置限流、熔断
Status: accepted

2026-12-21 用户确认按补充计划实施并验证，暂不更新镜像、不发布规则。

承接应用治理规格 R2 至 R5。用户确认能确定真实资源名即可提前配置，未观测时指标仍显示「—」。本段替代原先普通资源必须已有流量和仅固定查询允许提前熔断的限制。范围为 Boot 和 Cloud 本地实现与隔离验证，不部署、不发布真实规则。

### Files that change

- Boot 的 macula-boot-starter-cloud-alibaba-sentinel 模块 README.md、dev.macula.boot.starter.cloud.alibaba.sentinel 下 SentinelResourceIntrospector.java、SentinelSnapshotEndpoint.java、SentinelManagementAutoConfiguration.java、新增 SentinelResourceProofProvider.java、SentinelResourceIntrospectorTest.java 和 SentinelSnapshotTest.java。macula-boot-starter-cloud-alibaba 模块 pom.xml、README.md、dev.macula.boot.starter.cloud.alibaba.config 下新增 SentinelResourceProofAutoConfiguration.java、META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports 以及新增 SentinelResourceProofAutoConfigurationTest.java、现有 SentinelMvcBlockIT.java、SentinelFeignIT.java、SentinelExternalFeignIT.java。
- Cloud 的 macula-cloud-governance 模块 README.md、dev.macula.cloud.governance.service.support.sentinel 下 SentinelResourceCatalog.java、SentinelRuleSupport.java、SentinelRuleValidator.java，新增同包 SentinelDeclaredResources.java，及测试 SentinelResourceCatalogTest.java、SentinelRuleValidatorTest.java、SentinelGovernanceIT.java、SentinelProtectionIT.java。
- Cloud 的 macula-cloud-admin 模块 README.md、src/views/governance/sentinel/ 下 resourceCatalog.js、rulePublication.js、ResourceList.vue、ResourceDetail.vue、RuleForm.vue、RuleDrawer.vue、useSentinel.js，src/locales/lang/{zh-cn,en}.js、tests/unit/{sentinelPublication,sentinelResources}.test.js、cypress/e2e/sentinel.cy.js。沿用现有 Java 17、Vue、Vitest 和 Cypress，复用父 POM 既有版本，Alibaba Starter 仅显式添加 optional 的 spring-webmvc 编译依赖以访问 MVC 映射，不向非 Web 应用传递 MVC。不新增表、配置项或授权。

### Order of work

1. Boot 在已有管理快照增加可选的静态资源核实信息，沿用独立管理端口、授权、长度和数量限制。仅从业务上下文已注册 MVC 映射、实际官方拦截器和生效命名设置核实每个方法及模板，区分 HTTP 方法前缀和 contextPath 是否参与命名。跳过不确定的自定义清洗、排除项和模板。只对实际被拦截的目标输出安全模板或匹配摘要，不发探测请求，不读取业务参数。核实每个 Feign 客户端的保护适配器及真实目标模板，关闭、绕开或自定义 Builder 时仅保留发现，不创建代理。外部 Feign 复用已绑定的保护器核实。显式自定义资源只接受已接入的固定埋点。缺少可选类时保持原行为。区分静态可配置与已观测，不制造流量。
2. Governance 对照授权 OpenAPI 和每台实例的目标映射与实际命名模式。使用固定上下文或核实过的入口前缀构造精确目标。动态转发前缀只承认每台实例都已出现并可核实的当前服务入口范围，按同一套官方命名规则与目标自身的 MVC 模板组合。对多实例逐一核对该接口的 HTTP 方法、模板与入口范围。详情与表单明确显示完整作用路径和范围，不承诺涵盖直连等其他入口。不能只凭其他接口样本或一台 OpenAPI 推断。跨实例不一致、混用入口无法唯一选择、同路径多方法无法隔离、映射缺失、原名碰撞时不猜测。已有运行资源始终保留原名。
3. 下游、显式自定义资源要求所有目标实例对可执行声明、原名、方向、适配器、服务、方法与模板一致。未观测只放开 flow、degrade，须有绑定、权限与有效声明。保留现有固定查询 JSON 独立校验，不把普通规则资格带给 Mock。网关仅允许已核实的发布路由或已加载 API 分组按原 ID、模式配置普通 gw-flow。前后端对未观测网关资源禁用参数入口及切换，服务端拒绝新增或改写带 paramItem 的规则，包括直接提交和回滚。热点、来源和系统保护不扩权。
4. 报告、预览、回滚、确认共用同一资格判定。按需复查声明或授权接口目录，保留已有未改规则与删除能力。权限撤销、绑定漂移、证据不全或歧义不得误发。轮询不拉取接口文档，原始核实信息不透传浏览器。旧实例没有新字段时保留原有运行资源与已核实查询的原有能力。
5. Admin 列表、详情、全部规则按服务端 actions 和可写类型判断，不再要求 observed 大于零。保留对外接口优先限流、下游调用限流和熔断的既有分工。未采到数据时数值为「—」，趋势不补零。能配置则展示按钮，无可信资源名时说明「暂无法确定资源名」，权限不足仍显示只读。刷新、首次出现真实流量及切换服务时不能把旧草稿或规则移到另一个资源上。

### Risks

入口和直连可能对应不同资源，多方法共用名称会扩大作用范围。仅有 OpenAPI 文档但全服务缺少可核实的动态入口时仍不可预配。旧规则、Nacos 目标、权限、JWT、订阅和已有 Mock 约束不变。回退代码不自动撤回已写入的规则。本次不接触真实规则。

### Proof

- Boot 用真实 MVC 和 Feign 回环验证首调前已核实的资源名与首次执行一致，覆盖转发前缀、直接入口、方法前缀、关闭 Feign 和自定义覆盖。无调用时不产生统计，静态声明过多、可选依赖缺失或自定义清洗时不猜测。
- Governance 覆盖全实例映射一致或不一致、名称冲突、目录缺失、旧实例、权限、已发布路由和分组、未观测参数规则直接提交与回滚拒绝、预览后证据变化、原样保留和删除。隔离验证首次请求限流和触发熔断后的拦截，覆盖预览、确认及回滚，只用内存替身与隔离回环。两仓改动 Java Checkstyle 与模块构建。
- Vitest、Cypress 与 build:docker 验证截图中的「—」与可点按钮同屏，双语、抽屉与全部规则、权限、已有 Mock、网关参数入口限制、轻量刷新、第一次有流量时保持相同名称和规则。正式发布只走测试替身。

### 首次请求前配置限流、熔断实施记录（2026-12-21）

- Boot 在独立管理快照提供可选的 `verifiedNames` 和 `webMapping`。核实已接入的固定声明、业务 MVC 拦截器及唯一方法模板，不为静态目标创建统计节点。管理端口和鉴权不变。
- 实测当前 Sentinel MVC v6 适配器即使开启 `http-method-specify` 也不拼接方法名，按实际行为上报。直连和 `X-Forwarded-Prefix=/api/system` 的回环请求都在首次调用时收到 429，Controller 未执行。真实 Feign 回环覆盖开关及自定义 Builder，外部 Feign 覆盖固定操作。另用测试提供者核对快照过滤，包含不可代理方法和不安全路径。
- Java 17、隔离的 Maven 本地仓库，离线构建 Alibaba Starter 及其依赖，运行单测和 `Sentinel*IT`，共通过 129 项。11 个变更 Java 文件的 Checkstyle 无违规。

本次按已确认的补充计划实施，无范围变更。以上为开发阶段隔离验证，已比对写回的 37 个文件，保留既有未提交工作。不更新镜像，不访问真实 Nacos 或发布业务规则，不提交或推送。

2026-12-21 用户确认首次请求前配置限流、熔断的实施结果符合补充计划，保留代码与验证结果，暂不更新镜像、不发布规则。
