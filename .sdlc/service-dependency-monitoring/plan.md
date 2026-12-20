# Plan: 服务依赖监控 (from spec.md 2026-12-20)
Status: accepted

## Files that change
以下为两个仓库各自根目录下的精确路径。两仓同步本需求的 intent.md、spec.md、plan.md 和 review-findings.md。

**macula-boot**

- `macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-management/pom.xml`
- `macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-management/README.md`
- `macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-management/src/main/resources/META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports`
- `macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-management/src/main/java/dev/macula/boot/starter/cloud/management/DependencyAutoConfiguration.java`
- `macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-management/src/main/java/dev/macula/boot/starter/cloud/management/DependencyEndpoint.java`
- `macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-management/src/main/java/dev/macula/boot/starter/cloud/management/DependencySnapshot.java`
- `macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-management/src/main/java/dev/macula/boot/starter/cloud/management/DependencyRegistry.java`
- `macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-management/src/main/java/dev/macula/boot/starter/cloud/management/DruidDependencyCollector.java`
- `macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-management/src/main/java/dev/macula/boot/starter/cloud/management/RedisDependencyCollector.java`
- `macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-management/src/main/java/dev/macula/boot/starter/cloud/management/RocketMqDependencyCollector.java`
- `macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-management/src/main/java/dev/macula/boot/starter/cloud/management/FeignDependencyCollector.java`
- `macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-management/src/main/java/dev/macula/boot/starter/cloud/management/GatewayDependencyCollector.java`
- `macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-management/src/test/java/dev/macula/boot/starter/cloud/management/DependencyAutoConfigurationTest.java`
- `macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-management/src/test/java/dev/macula/boot/starter/cloud/management/DependencyEndpointTest.java`
- `macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-management/src/test/java/dev/macula/boot/starter/cloud/management/DependencyRegistryTest.java`
- `macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-management/src/test/java/dev/macula/boot/starter/cloud/management/DataDependencyIT.java`
- `macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-management/src/test/java/dev/macula/boot/starter/cloud/management/RocketMqDependencyIT.java`
- `macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-management/src/test/java/dev/macula/boot/starter/cloud/management/HttpDependencyIT.java`
- `macula-boot-starters/macula-boot-starter-security/README.md`
- `macula-boot-starters/macula-boot-starter-security/src/main/java/dev/macula/boot/starter/security/config/ManagementSecurityAutoConfiguration.java`
- `macula-boot-starters/macula-boot-starter-security/src/test/java/dev/macula/boot/starter/security/test/ManagementSecurityAutoConfigurationTest.java`
- `macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-alibaba-sentinel/README.md`
- `macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-alibaba-sentinel/src/main/java/dev/macula/boot/starter/cloud/alibaba/sentinel/SentinelManagementAutoConfiguration.java`
- `macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-alibaba-sentinel/src/main/java/dev/macula/boot/starter/cloud/alibaba/sentinel/SentinelSnapshotEndpoint.java`
- `macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-alibaba-sentinel/src/main/java/dev/macula/boot/starter/cloud/alibaba/sentinel/SentinelFlowCounter.java`
- `macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-alibaba-sentinel/src/test/java/dev/macula/boot/starter/cloud/alibaba/sentinel/SentinelSnapshotTest.java`
- `macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-alibaba-sentinel/src/test/java/dev/macula/boot/starter/cloud/alibaba/sentinel/SentinelSnapshotIT.java`

**macula-cloud**

- `macula-cloud-gateway/README.md`
- `macula-cloud-gateway/src/main/resources/application.yml`
- `macula-cloud-gateway/src/main/java/dev/macula/cloud/gateway/config/ReactiveManagementSecurityConfiguration.java`
- `macula-cloud-gateway/src/test/java/dev/macula/cloud/gateway/config/GatewayManagementIT.java`
- `macula-cloud-iam/README.md`
- `macula-cloud-iam/src/main/resources/application.yml`
- `macula-cloud-iam/src/main/java/dev/macula/cloud/iam/config/IamManagementSecurityConfiguration.java`
- `macula-cloud-iam/src/test/java/dev/macula/cloud/iam/config/IamManagementEndpointsIT.java`
- `macula-cloud-system/README.md`
- `macula-cloud-system/src/main/resources/application.yml`
- `macula-cloud-system/src/test/java/dev/macula/cloud/system/integration/SystemManagementEndpointsIT.java`
- `macula-cloud-governance/README.md`
- `macula-cloud-governance/src/main/resources/application.yml`
- `macula-cloud-governance/src/test/java/dev/macula/cloud/governance/integration/GovernanceManagementIT.java`
- `macula-cloud-system/src/main/resources/db/migration/V56.51__monitor_dependency_urls.sql`
- `macula-cloud-system/src/test/java/dev/macula/cloud/system/integration/MonitorDependencyPermissionIT.java`
- `macula-cloud-system/src/test/java/dev/macula/cloud/system/migration/SystemIamSchemaAlignmentIT.java`
- `macula-cloud-system/src/test/java/dev/macula/cloud/system/integration/AccountSourceMigrationIT.java`
- `macula-cloud-gateway/src/test/java/dev/macula/cloud/gateway/security/MonitorDependencyPermissionTest.java`
- `macula-cloud-governance/src/main/resources/db/migration/V4__monitor_target.sql`
- `macula-cloud-governance/src/main/resources/monitor/MySqlStatusMapper.xml`
- `macula-cloud-governance/src/main/java/dev/macula/cloud/governance/controller/ServiceMonitorController.java`
- `macula-cloud-governance/src/main/java/dev/macula/cloud/governance/controller/PlatformController.java`
- `macula-cloud-governance/src/main/java/dev/macula/cloud/governance/pojo/entity/MonitorTarget.java`
- `macula-cloud-governance/src/main/java/dev/macula/cloud/governance/pojo/form/MonitorTargetsForm.java`
- `macula-cloud-governance/src/main/java/dev/macula/cloud/governance/pojo/vo/MonitorTargetVO.java`
- `macula-cloud-governance/src/main/java/dev/macula/cloud/governance/pojo/vo/DependencyMonitorVO.java`
- `macula-cloud-governance/src/main/java/dev/macula/cloud/governance/mapper/MonitorTargetMapper.java`
- `macula-cloud-governance/src/main/java/dev/macula/cloud/governance/service/MonitorTargetService.java`
- `macula-cloud-governance/src/main/java/dev/macula/cloud/governance/service/impl/MonitorTargetServiceImpl.java`
- `macula-cloud-governance/src/main/java/dev/macula/cloud/governance/service/ServiceMonitorService.java`
- `macula-cloud-governance/src/main/java/dev/macula/cloud/governance/service/impl/ServiceMonitorServiceImpl.java`
- `macula-cloud-governance/src/main/java/dev/macula/cloud/governance/service/support/monitor/ManagementMonitorClient.java`
- `macula-cloud-governance/src/main/java/dev/macula/cloud/governance/service/support/monitor/MonitorTargetBindings.java`
- `macula-cloud-governance/src/main/java/dev/macula/cloud/governance/service/support/monitor/DependencyTopology.java`
- `macula-cloud-governance/src/main/java/dev/macula/cloud/governance/service/support/monitor/MiddlewareCollector.java`
- `macula-cloud-governance/src/main/java/dev/macula/cloud/governance/service/support/monitor/MySqlStatusMapper.java`
- `macula-cloud-governance/src/main/java/dev/macula/cloud/governance/service/support/monitor/MySqlMetricsReader.java`
- `macula-cloud-governance/src/main/java/dev/macula/cloud/governance/service/support/monitor/RedisMetricsReader.java`
- `macula-cloud-governance/src/main/java/dev/macula/cloud/governance/service/support/monitor/RocketMqMetricsReader.java`
- `macula-cloud-governance/src/main/java/dev/macula/cloud/governance/service/support/sentinel/SentinelMetricsClient.java`
- `macula-cloud-governance/src/test/java/dev/macula/cloud/governance/integration/GovernanceMigrationIT.java`
- `macula-cloud-governance/src/test/java/dev/macula/cloud/governance/integration/ServiceMonitorIT.java`
- `macula-cloud-governance/src/test/java/dev/macula/cloud/governance/integration/MonitorTargetsIT.java`
- `macula-cloud-governance/src/test/java/dev/macula/cloud/governance/integration/MiddlewareCollectorIT.java`
- `macula-cloud-governance/src/test/java/dev/macula/cloud/governance/service/support/monitor/DependencyTopologyTest.java`
- `macula-cloud-governance/src/test/java/dev/macula/cloud/governance/service/support/monitor/MonitorTargetBindingsTest.java`
- `macula-cloud-governance/src/test/java/dev/macula/cloud/governance/service/support/sentinel/SentinelGovernanceIT.java`
- `macula-cloud-admin/README.md`
- `macula-cloud-admin/src/locales/lang/zh-cn.js`
- `macula-cloud-admin/src/locales/lang/en.js`
- `macula-cloud-admin/src/api/model/governance/serviceMonitor.js`
- `macula-cloud-admin/src/api/model/governance/platform.js`
- `macula-cloud-admin/src/views/governance/monitor/index.vue`
- `macula-cloud-admin/src/views/governance/monitor/monitor.js`
- `macula-cloud-admin/src/views/governance/monitor/Topology.vue`
- `macula-cloud-admin/src/views/governance/monitor/dependencies.js`
- `macula-cloud-admin/src/views/governance/monitor/InstanceDependencies.vue`
- `macula-cloud-admin/src/views/governance/monitor/Middleware.vue`
- `macula-cloud-admin/src/views/governance/serviceDirectory.js`
- `macula-cloud-admin/src/views/governance/platform/index.vue`
- `macula-cloud-admin/src/views/governance/platform/MonitorTargets.vue`
- `macula-cloud-admin/src/views/governance/configs/index.vue`
- `macula-cloud-admin/src/views/governance/configs/InstanceConfig.vue`
- `macula-cloud-admin/src/views/governance/sentinel/useSentinel.js`
- `macula-cloud-admin/src/views/governance/sentinel/resourceCatalog.js`
- `macula-cloud-admin/tests/unit/service-monitor.test.js`
- `macula-cloud-admin/tests/unit/monitor-dependencies.test.js`
- `macula-cloud-admin/tests/unit/governance.test.js`
- `macula-cloud-admin/tests/unit/sentinelResources.test.js`
- `macula-cloud-admin/cypress/e2e/service-monitor.cy.js`
- `macula-cloud-admin/cypress/e2e/governance.cy.js`
- `macula-cloud-admin/cypress/e2e/sentinel.cy.js`
- `deploy/operations.md`

## Order of work
1. 先锁定兼容边界。两仓共用已确认的 intent、spec 和本计划。以工作区现有管理端口和 Sentinel 适配为起点，保留在途修改。先补失败用例，再逐项实现。下面的接口、表名和采集范围与 spec 一致。发布、部署和修改本地运行库均不在本次范围。
2. Boot 的 cloud-management 增加独立管理端口只读 GET /actuator/dependencies。按独立端口、端点曝光、依赖存在及用户 Bean 条件装配，默认不向其他应用开放。摘要与详情用同一端点，按白名单输出实例启动标识、时间、逻辑服务名、客户端别名、关系来源、单位、计数与可用状态。限制条目和响应大小，标明截断。拒绝任意路径和目标参数。Boot 通用安全链只允许监控身份在管理端口 GET。
3. Boot 复用父 POM 版本，依赖均按需引入。读取生效的网关路由、Feign 声明，按实际路由和客户端调用记录完成、失败、耗时。Druid 按数据源读取活跃、上限、等待并统计语句执行。Redisson 通过现有定制入口串接 NettyHook，按命令完成计量，批量不重复。RocketMQ 用生产及消费回调分开计数。保留用户钩子、异步终态、重试、确认及异常传播，采集失败不干扰业务。只记有限维度的聚合量，排除监控自身流量，不收集 URL 参数、SQL、Redis 键值或消息内容。
4. Sentinel 为可选增强。在已有 Sentinel 端点上增加可选的资源级限流累计次数，仅对明确的流控事件计数，排除熔断、授权等其他拒绝。注册和释放本模块自己的回调，保留其他回调。Governance 只扩展既有 Sentinel 响应白名单，沿用资源可见范围。旧快照缺计数则显示「—」，不以 blockQps 推算次数。Boot 定向验证并本地安装同版依赖后再验证 Cloud。
5. Cloud 新增 Governance V4 的 gov_monitor_target_tenant，使用 BaseEntity、租户隔离、目标唯一约束及修订校验。System V56.51 保留 urlPerm_unique 对 url_perm 的全局唯一约束。三条监控 GET 以现有 GET monitor/snapshot 为来源，平台目标 GET 和 PUT 各以相同方法的 platform 为来源。每条新路径只承接其唯一来源记录的租户与同租户有效菜单，不能遍历租户复制。同归属的已有映射及授权原样保留。只对本次新建的接口记录，在同一事务内按各自来源的 sys_role_permission 关联继承同租户、启用、未删除的角色，保持反向角色语义。读写分开，按实际新主键关联，无角色时不授予任何角色，不能从同一菜单扩散权限。无来源、菜单归属不符、目标被其他租户或菜单占用时不写入、不借用，运维前后核对并报告冲突，未解决前不开放相关功能。不新增菜单、按钮、权限码、固定角色或 IAM 授权分支。保持 B56.50 和治理 V1–V3 不变。System、IAM、Gateway、Governance 复用原有管理端口与身份，IAM 和 Gateway 自有安全链同步限制方法、端口和身份。刷新现有权限缓存，由 Gateway 按应用、方法、路径统一鉴权。
6. Governance 在 /governance/api/v1 下提供 GET、PUT platform/monitor-targets。租户来自 JWT 上下文。只接受本租户部署清单里的绑定 ID、允许的服务/别名及采集范围。绑定固定协议、地址、端口和凭据身份，阻止重定向、跨租户共享泄露和任意查询。用现有 CryptoField 机制加密，响应只含配置状态。凭据留空仅同一绑定和身份可复用，换目标或身份须重新提供。变更原子生效，过期修订返回 409，旧客户端关闭。真实凭据不进入日志、审计正文、样例及版本库。
7. 每个绑定独立使用只读身份。MySQL 用独立会话和固定 Mapper XML 读取 global_status 的 Threads_connected、Threads_running，隔离治理业务数据源。Redis 限 INFO memory 的 used_memory。RocketMQ 只从批准的 Broker 指标地址 GET，按授权消费组、主题分出 ready、inflight、lag latency，跨 Broker 去重，部分覆盖明确提示。共享实例总量不分摊。没有授权查看整体实例的租户仅查看本应用指标。未启用导出时显示未配置，不修改 Broker。
8. 新增 GET monitor/topology、monitor/dependencies、monitor/middleware。复用 Nacos 目录、进程归属、不透明实例 ID 和版本复核。按租户、连接修订、服务、客户端别名和已核准的目标关联，证据分别标明配置、声明和实测。方向从使用方到依赖方，歧义分开，未接入只显示注册信息。仅投影租户内服务级关系摘要，不暴露原始路由、Feign 方法、地址或诊断内容。拓扑接口不代取 Sentinel 资源。限页、限并发、限时、限量，单个失败保留其他结果并标明覆盖。实例、目标或连接变化使旧结果失效。
9. Admin 先清理监控页、平台连接、共享服务目录及其配置页诊断入口对固定权限串的依赖。使用动态菜单及真实请求结果，不额外探测权限。按请求范围处理 403，停止对应刷新、清理旧数据、拦截迟到响应。目录被拒时保留原手填服务能力，诊断被拒不影响普通监控。配置页保留 Nacos 回退。平台连接用现有表单样式维护采集目标。使用既有诊断与 Sentinel 接口单独取数，不在新代码重复判断角色。
10. Admin 默认「服务拓扑」，与「服务列表」「中间件监控」用顶部页签切换。复用 Vue、Element Plus、ECharts，沿用主题和中英文，窄屏按上下游列表展示。点节点看直接依赖和健康异常，点连线看可归属的 QPS、耗时、异常率和可用限流次数。按应用、方向、资源标识定位应用治理，多候选先选，无匹配说明原因。保留服务选择、实例与原诊断。拓扑可见摘要 30 秒分批刷新，只有选中详情 10 秒刷新，手动刷新与轮询不重叠，隐藏、离页、切租户时停采或取消并隔离旧响应。
11. 按实例启动标识、修订、指标来源分组。相邻有效样本按时间差计算速率，以增量求平均耗时和失败率，多实例按调用量加权。重启、回退、断采、零分母不生成伪值。来源、统计范围、单位、时间、未配置、无权限、采集失败和实测零值均可辨。补齐 README 与运维说明，记录隔离验证条件、覆盖和未验证项。

## Risks
- 原有接口授权和诊断权限必须分离。验收新增映射时检验实际网关结果，不能靠按钮隐藏证明拒绝。连接切换、租户撤权、共享中间件、旧请求和管理端口直连是隔离边界。新表及只读端点的设计范围已经确认，无权自行部署。
- 运维说明区分空库先 B56.50、存量库核对已登记 56.50 的流程，再执行 V56.51 和治理 V4、校验历史与映射、刷新缓存、验证后端和 Admin。升级前后同时留存 URL、来源和 sys_role_permission 的差异。回退先停采、回旧页面、收回端点曝光，恢复兼容服务，保留加密表和 Flyway 历史。仅当目标的 URL、归属及整组授权都与升级记录一致时，事务内先撤本次新增的角色关联再撤对应新增 URL，保留所有既有及人工改动。再升级不重放成功的 V56.51。确认目标空缺、来源归属和有效角色集合未变后，按留底记录幂等恢复 URL 及关联到新主键的角色。已恢复则跳过，遇冲突或授权变动停止该项并报告，避免恢复已撤销权限。每次变更刷新缓存并实测访问。未接入、旧版、Broker 无指标源或采集超时均允许局部缺数。需求署名仍待确认。
- 排除无界标签、采集自身流量、重叠计数和连接泄漏。没有身份依据、采样时间不一致或目标不明确时不拼接。无历史指标库、告警平台、全链路追踪、规则发布和消息处理策略变更。

## Proof
1. Boot 用 DependencyAutoConfigurationTest、DependencyEndpointTest、DependencyRegistryTest 验证关闭、缺依赖、用户覆盖、独立端口、只读、容量及脱敏。DataDependencyIT、HttpDependencyIT、RocketMqDependencyIT 用隔离数据库、Redis、RocketMQ 和回环 HTTP 校验声明无流量、已生效路由、已知成功/失败量、异步取消、批量、重试和消费确认不变。SentinelSnapshotTest/IT 区分实际限流、熔断和未启用，核对旧回调保留。
2. Cloud 四个管理端口 IT 均实测独立的业务和管理监听端口。GatewayManagementIT 保留模拟过滤链用例，增加真实 WebFlux 双端口启动和 HTTP 调用。断言端点实际注册、返回实例及依赖摘要字段、业务端口拒绝、匿名与错误身份拒绝、监控身份 GET 成功且写入拒绝。GovernanceMigrationIT、MonitorDependencyPermissionIT、MonitorDependencyPermissionTest 验证新装、升级、回退、跨租户、方法区分和改授权刷新缓存后的允许/拒绝，含直接 PUT。SystemIamSchemaAlignmentIT 和 AccountSourceMigrationIT 将只测基线的夹具明确限定到 56.50，另验证完整迁移。覆盖空库先 B56.50 后 V56.51、存量库登记 56.50 后仅追加 V56.51、再次运行零变更，保留种子、凭据与归档历史断言。迁移与网关联测覆盖跨租户同路径占用、无来源、同租户现有映射、读写分属不同菜单、人工变更保留及撤回后两次恢复。以非 ROOT 身份逐阶段校验 URL 和角色关系、缓存重载后原有查看者可读、仅平台维护者可写，读写不串权，反向角色拒绝。覆盖无来源角色、失效角色、跨租户角色和回退后撤权，证明无需手工补权且重装不恢复已撤权限。检查新链路无固定权限码、不新增角色检查。
3. MonitorTargetsIT、MonitorTargetBindingsTest、MiddlewareCollectorIT 覆盖密文实际落库、同绑定保密留空、换绑、冲突、地址越界、重定向、非授权范围、只读与超时。用两应用共享库验证两组独立池和一份全局负载。对照 MySQL、Redis 与有已知堆积的 Broker，核对分组、缺指标及无敏感数据。ServiceMonitorIT、DependencyTopologyTest、SentinelGovernanceIT 验证无 Sentinel、来源分离、归属、摘要上限、旧实例和局部失败。
4. 先跑两仓目标模块的 Maven 单测、指定 IT 和打包，Cloud 用 local。前端用 Vitest、Cypress 和生产构建验证三页签、窄屏、异常状态、首样与差分、切换和撤权、停采、诊断、无匹配及多候选定位。验证监控只读操作不触发发布和业务写入。真实依赖在隔离环境复核，缺少条件时单列，不用模拟结果代替。
