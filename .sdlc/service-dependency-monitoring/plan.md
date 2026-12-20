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

## 实施偏差与验证影响
- 2026-12-20，首次双端口验证发现本地 Springdoc Starter 快照缺少当前源码已有的 Actuator 和管理端口自动配置。试加三处 Cloud 直接依赖后，文档端点仍未就绪。已从当前 Boot 源码额外本地安装 Springdoc Starter，移除临时的直接依赖。三处 Cloud POM 保持原样，复核运行依赖树和实际端口隔离。
- 2026-12-20，ServiceMonitorIT 的原共享进程夹具用另一个租户占用平台保留的同一 Nacos 分组，触发正常的 409。改为在隔离实例的两个分组注册相同进程，独立验证进程归属，不放宽生产作用域。
- 实际 Servlet 链可在 Basic 认证前拒绝写操作，回归接受 401、403 或 405，同时断言监控身份 GET 成功、匿名和文档身份拒绝。IAM 业务端口遵循原登录跳转，测试核对 302、登录地址及响应无快照。生产认证流程没有调整。
- Redisson 的无回复批次无法观察逐条终态，故不参与命令计数。Gateway 和 Feign 仅关联能核实的逻辑服务。拓扑摘要只关联当前页服务，跨页、未接入、样本受限或缺失时保留覆盖提示。

## 构建阶段验证记录
- Boot 的管理端点、安全链和采集器定向验证通过，17 个单测、11 个集成测试。Sentinel 定向验证通过，20 个单测、4 个集成测试。覆盖真实 Feign 回环、Gateway 路由、Druid、Redis 命令、RocketMQ 收发与重试以及限流计数。只安装到本机 Maven 仓库。
- Cloud 四个应用均已打包并检查依赖及端点曝光。双端口测试均通过，System、IAM、Governance 的快照实际包含连接池读数和 Redis 条目。Gateway 使用真实 WebFlux 双端口测试应用。两仓本次涉及的 Java 文件 Checkstyle 均通过。
- Governance 30 个单测及 25 个定向集成测试通过，另有独立管理端口测试。ServiceMonitorIT 使用隔离 Nacos、MySQL、Redis、模拟 JWT 解码与回环管理服务验证租户归属、目标维护、修订冲突及 Redis 指标。验证了实际密文入库、解密使用、凭据保留和换绑拒绝。隔离 MySQL 限定采集账号仅能查询 performance_schema.global_status。隔离 Broker 实测 5 条待拉取、1 条处理中，消费完成后堆积及延迟归零。
- System 定向验证通过，16 个单测和 4 个集成测试覆盖空库、存量基线、迁移与权限缓存。Gateway 授权器分别使用内存规则和来自隔离 Redis 的五阶段规则样本验证。未用真实用户登录，也未在用户环境实测全链路。未验证生产 TLS 证书、真实多 Broker 集群，跨 Broker 汇总用回环样本验证。
- Admin 生产构建、相关 ESLint、全量 Vitest 365 项和 Cypress 63 项通过。浏览器使用模拟接口，含切租户、撤权、诊断与资源定位。补充布局边界断言后，服务监控 15 项复跑通过，核对 1420、1280 和 390 像素宽度。
- 验证结束后清理独立 MySQL、Redis、RocketMQ、Nacos 及临时凭据。未改开发数据库、部署配置或业务规则，未更新运行镜像。以上为开发验证，保留后续人工确认。

## 2026-12-20 用户对 Admin 展示范围的调整

- 用户确认从应用已有连接自动汇总连接池、数据库调用、Redis 命令和 MQ 收发，移除手工采集入口。此项取代原计划中 Admin 登记目标、填写凭据和选择绑定查看全局指标的步骤。保留既有后端接口和已保存数据，不新增或变更任何中间件账号。
- 复用当前租户每页一次的拓扑快照，按应用、依赖类型和客户端区分。用实例级累计值计算平均耗时及失败率，速率仅用同一进程连续有效采样的差值。区分实测零、缺失和部分覆盖。仅展示现有实例上报或可直接推算的指标。
- 支持拓扑节点拖动、画布平移、缩放及恢复布局，同范围刷新保留位置。窄屏保留关系列表。从拓扑可进入应用对应的中间件视图。
- 验证聚合、切换租户、权限变化、暂停和恢复、拖动及窄屏布局，确认无中间件目标读写。交付范围沿用用户确认的本地 Admin，保留旧镜像。

### 本次 Admin 调整的验证结果

- Docker 模式构建、相关 ESLint 和 369 项 Vitest 单测通过。Cypress 使用模拟接口，服务监控 18 项及服务治理 37 项通过。覆盖真实画布拖动、平移、缩放、恢复布局、窄屏、客户端定位、连续差分、暂停、撤权和无手工目标请求。核对了桌面和窄屏截图。
- 本地独立管理端口只读核对了 System、IAM、Governance 的 Druid 与 Redisson 读数，以及 Gateway 路由。四个实例均未上报 RocketMQ 收发，当前页面的 MQ 分栏使用模拟数据验证。未用真实用户登录。
- 按用户确认仅更新了本机 Admin，旧镜像已保留。首页返回 200，匿名拓扑接口返回 401，经 Nginx 读取的中间件、拓扑和采样脚本与镜像校验值一致。其余 14 个容器未重建，未写入 Nacos、数据库或变更采集凭据。

### 用户补充的客户端统计项

在既有应用采集器、白名单投影、实例详情和中间件汇总中增加可选读数。沿用现有文件、独立管理端口和租户边界。旧样本无新增字段时保留缺测状态，原有字段和构造方式不变。

1. Druid 读取实际空闲连接、单池活跃峰值和累计等待毫秒。应用汇总展示各池峰值中的最大值，避免把不同时间发生的峰值相加。
2. Redisson 沿用 NettyHook 统计未完成命令和打开的通道。按节点断开后重新连接的事件统计恢复次数，保留原监听器。不得发送额外命令或公开节点地址。
3. RocketMQ 从消费前的消息元数据统计实际重投条数，每次重投只计一次。消费回调耗时按 10、100、1000 毫秒分四个互斥区间，不记录消息、主题或标识。发送钩子没有稳定的重试序号，保留原有尝试数和失败数，不猜测重试。
4. 在原有定向单测、回环集成测试与浏览器用例中核对池读数、回调去重、缺测、区间边界、旧版兼容和多实例汇总。此次只补充代码与验证，不改 Sentinel 发布检查，不更新运行镜像。

### 客户端统计项验证记录

- Boot 管理模块通过 12 项单测和 12 项集成测试。使用 H2、独立回环 Redis 和临时 RocketMQ 5.3.1 验证，首次 Broker 启动后尚未注册默认路由，等待路由可查后重跑通过。消费首次失败、重投后成功，记录两次回调、一次失败和一条重投。节点恢复使用 Redisson 监听器事件测试，未对运行业务实例制造断线。
- Governance 监控相关 15 项测试全部通过。扩大到 Governance 全部单测后通过 77 项，另有 3 项 Nacos 认证用例因未提供专项环境跳过。JSON 往返覆盖旧字段缺省、长整数和多类型投影。两仓本次变更的 Java 文件 Checkstyle 均无违规。
- Admin ESLint、Docker 模式生产构建、370 项单测、55 项模拟接口浏览器测试通过。检查桌面与窄屏截图。未使用真实用户登录。
- 仅在本机 Maven 仓库安装新版 cloud-management 快照以验证跨仓引用，原本地构件已备份。临时组件已停止，既有容器和镜像标识保持不变。未改 Nacos、发布 Sentinel 规则或更新运行镜像。

### 用户确认的实例监控调整

1. 顶部只保留服务拓扑和服务列表，取代原需求 1 的独立中间件入口。服务列表在 JVM、HTTP 旁按当前实例上报的类型展示数据库、Redis、RocketMQ。收发共用一个 RocketMQ 标签，内部只列实际上报的方向。Feign 与网关路由归入服务调用。保留概览、线程、日志和环境变量的原有可见性、脱敏及按需诊断。
2. 使用计划内的 Admin 监控组件、双语文案、单测、浏览器用例和运行说明。补充同目录 `macula-cloud-admin/src/views/governance/monitor/Overview.vue`，将 HTTP 页的 JDBC 指标归回数据库。复用现有依赖接口，按租户、服务和选中实例只维护一份依赖采样，不为每个标签重复轮询。接入但尚无调用时仍可查看。失败、撤权、范围变化和迟到响应不沿用旧实例数据。
3. 从拓扑节点进入有该类客户端的服务及实例，用当前采样核对后定位标签。共用节点按使用方提供入口。没有采样依据或客户端消失时回到概览。中间件未上报不影响 JVM、日志和环境变量。
4. 重点验证无中间件、部分接入、零次调用、切换与撤权、拓扑定位、日志与环境变量、桌面和窄屏。验证通过后只更新本地 Admin，保留旧镜像，不改服务端、数据库、Nacos 或采集配置。

### 实例监控验证与本地交付

- 拓扑跳转时由 `macula-cloud-admin/src/views/governance/ServiceWorkspace.vue` 用当前目录关键词初始化搜索框。窄屏将标签折行，让日志和环境变量保持可见。依赖采集被拒后停止该请求，其余监控和按需诊断保持原有授权。
- ESLint、Docker 模式构建和 372 项 Vitest 测试通过。Cypress 使用模拟接口，服务监控 19 项、治理 37 项、应用治理 13 项通过。覆盖未上报、零调用、暂停与恢复、切换服务及实例、按拓扑定位、权限变化、日志筛选和环境变量脱敏。检查了宽屏和 390 像素视图。
- 仅切换本地 Admin，新镜像 `c8e216549024` 健康，回滚标签 `before-instance-tabs-20261220-174854`。通过 HTTP 对比 301 个静态文件均一致。首页和运行配置返回 200，匿名监控请求返回 401。其余 17 个容器身份与状态不变。未使用真实账号登录，未写入 Nacos 或更改服务端。

## SQL 模板与 Redis Key 模式补充计划（已确认，2026-12-20）

用户选择按脱敏方案实施并验证，查看改动范围后回复「OK」。验证后更新本地 System、IAM、Gateway、Governance、Admin，保留旧镜像。补充需求 3 的调用统计，沿用「服务监控 → 服务列表 → 实例」的数据库、Redis 页签。示例为 `SELECT … FROM sys_user WHERE id = ?` 和 `HGET macula:cloud:system:apps:*`。仅汇总应用接入后实际执行的操作，禁止回显 SQL 原文、参数、完整 Key、字段值和返回数据。

### Files that change

- Boot 在 `macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-management/` 更新 `README.md` 与 `pom.xml`，按现有版本引入可选的 `mybatis-plus-core` 获取当前应用静态映射。沿用已有 Druid、Redisson 和 Actuator。
- 该模块的 `src/main/java/dev/macula/boot/starter/cloud/management/` 更新 `DruidDependencyCollector.java`、`RedisDependencyCollector.java`、`DependencyRegistry.java`、`DependencySnapshot.java`、`DependencyEndpoint.java`，新增 `SqlTemplate.java`、`RedisKeyPattern.java` 和 `OperationStatistics.java`，由 `RedisDependencyCollector` 提供可选的具名客户端接入方法。同包 `src/test/java/` 更新 `DataDependencyIT.java`、`DependencyRegistryTest.java`、`DependencyEndpointTest.java`、`DependencyAutoConfigurationTest.java`，新增 `OperationStatisticsTest.java`。
- Cloud 的 `macula-cloud-gateway/` 更新 `README.md` 和 `src/main/java/dev/macula/cloud/gateway/config/RedisConfiguration.java`，新增 `src/test/java/dev/macula/cloud/gateway/config/RedisConfigurationTest.java`，在 `src/test/java/dev/macula/cloud/gateway/config/GatewayManagementIT.java` 验证管理端口。
- Cloud 的 `macula-cloud-system/` 更新 `src/test/java/dev/macula/cloud/system/integration/SystemManagementEndpointsIT.java`。另更新 `macula-cloud-governance/README.md`。在治理模块 `src/main/java/dev/macula/cloud/governance/` 更新 `pojo/vo/DependencyMonitorVO.java`、`controller/ServiceMonitorController.java`、`service/ServiceMonitorService.java`、`service/impl/ServiceMonitorServiceImpl.java`、`service/support/monitor/ManagementMonitorClient.java`、`service/support/monitor/DependencyTopology.java`。同包 `src/test/java/` 更新 `service/support/monitor/DependencyTopologyTest.java`、`service/support/monitor/MonitorDiagnosticsTest.java` 和 `integration/ServiceMonitorIT.java`。
- Cloud 的 `macula-cloud-admin/` 更新 `README.md`、`src/views/governance/monitor/index.vue`、`src/views/governance/monitor/InstanceDependencies.vue`、`src/views/governance/monitor/dependencies.js`、`src/locales/lang/zh-cn.js`、`src/locales/lang/en.js`、`tests/unit/monitor-dependencies.test.js`、`tests/unit/service-monitor.test.js` 和 `cypress/e2e/service-monitor.cy.js`。两仓同步本计划与 `review-findings.md`。

### Order of work

1. 在 Druid 执行事件内用现有解析器识别有长度和复杂度上限的单条增删改查。从固定语法、占位符及应用 MyBatis-Plus 静态表列映射重建简明模板。常量、注释、别名、绑定值和动态标识一律不复制。无映射或无法安全识别时只计操作类别。批处理按一次执行计，继续覆盖失败。隔离可选依赖，不查询数据库元数据。
2. 在 Redisson 原有去重逻辑中，按已知命令的 Key 位置，只匹配 `CacheConstants` 中明确选定的静态命名空间，按最长完整前缀输出固定模式。动态部分全部用 `*` 表示。未知前缀、二进制不可判别、脚本或多 Key 不推断参数，只计已知命令或「其他」。不读取 Value 和哈希字段，不保留参数引用，不修改缓冲区，不扫描 Redis。Gateway 手工创建的两个 Redisson 客户端未经过默认定制入口，在各自创建前按需调用同一采集器，分别以 `redis` 和 `sysRedis` 标注。只调用监控定制，不重放其他定制器，保留原连接配置和用户钩子，未启用依赖监控时保持原行为。
3. 按实例内的类型、现有客户端别名和模板汇总启动以来次数、失败数、总耗时与最大耗时，平均值由总耗时和次数计算。每实例每类最多保留 128 组，按总耗时降序各返回最多 10 组。超过上限明确标记部分展示，独立于原调用总数。只在内存累积，重启清空。
4. 复用独立管理端口 `GET /actuator/dependencies`，Admin 仅在服务列表的实例采样向 `monitor/dependencies` 显式传 `details=true`。Governance 的同名布尔参数默认关闭，启用时对已校验实例使用固定查询串 `?details=true`，不拼接透传其他内容。默认快照、拓扑节点、连线轮询及跨服务汇总的请求和响应均无明细。沿用原管理身份、网关鉴权、租户与实例校验。保留旧构造和缺省字段兼容。Governance 对类型、模板结构、长度、范围、归属和条数做校验，拒绝异常明细，正常摘要仍可查看。
5. 在现有指标下按数据源或 Redis 别名显示两张明细表，支持查看完整脱敏模板，标出累计统计范围、未上报、无调用或部分展示。复用已有采样与清空逻辑，保留日志、环境变量及未接入时隐藏对应页签的行为。

### Risks

- 采集器、管理响应、Governance 和页面均不得缓存或记录原文、异常正文、令牌或个人标识。仅在采集处临时匹配，避免日志及异步闭包携带内容。解析失败只影响明细，不影响原始结果、异常、重试和计时。
- 保留 Governance 128 KiB 读取限制。给明细设置独立字节预算，超出时先减明细并标记截断，摘要优先。旧实例与旧治理端分别兼容。无新接口、权限码、配置项、建表或持久化。
- 如确认本地更新，先保留旧镜像，验证后只切换接入采集的 System、IAM、Gateway、Governance 和展示端 Admin。按原镜像标签可逐个回退。保持 Nacos、数据库配置、Sentinel 规则及其他容器不变。

### Proof

- Boot 单测和 H2、隔离 Redis 回环集成验证真实普通及预编译 SQL、批处理、命令、流水线、重试、失败去重和累计耗时。用合成敏感串覆盖常量、注释、标识符、脚本、Key 后缀及 Value，断言快照和采集日志无泄漏。检查无可选依赖启动、超长与高基数输入、并发上限和序列化大小。
- System 在真实管理端口以已知样本分别验证无参数、`details=false` 和 `details=true`，核对 HTTP 状态、明细可见性及匿名、错误身份和业务端口拒绝。核对实例页与拓扑连线在两段 HTTP 请求中的查询参数和实际响应。
- Gateway 核对两个客户端独立计数、重复配置不重复安装、禁用及直连管理端口的授权边界。Governance 验证默认拓扑无明细、仅指定实例携带固定参数、旧版往返、错误与越界输入、跨租户拒绝、管理身份及响应预算，执行两仓 Java 变更的 Checkstyle。
- Admin 运行 Vitest、ESLint、Cypress 模拟接口和生产构建。检查桌面及窄屏、排序与毫秒换算、部分展示、旧实例、无调用、切换实例、撤权清空、日志和环境变量。若更新镜像，另核对容器健康、实际管理快照脱敏及页面资源，按真实与模拟证据分别报告。

### SQL 和 Redis 操作统计验证与交付（2026-12-20）

- 补充计划经用户查看并确认后实施。为直接引用 `CacheConstants`，管理模块在同一 POM 增加可选的 `macula-boot-commons`，沿用父 POM 版本。SQL 场景用 MyBatis-Plus 的静态映射核对表名和条件列，未知映射只留操作类别。Redis 未识别前缀、脚本与多 Key 命令不显示参数。管理明细以固定的模板字符范围、别名长度和每类最多十项限制体积，超过组数时标记部分展示。Governance 继续执行原有 128 KiB 读取限制。
- Boot 执行 `mvn -o -pl macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-management -am verify`，定向运行 `Dependency*Test`、`OperationStatisticsTest`、`ApplicationConfigEndpointTest` 与 `DataDependencyIT`。16 项单测和 8 项集成测试通过。真实 H2 验证常量和预编译参数归并，隔离回环 Redis 验证收发、失败和批处理。具名客户端、重复定制、未知命令及敏感标记均覆盖。
- Cloud 在隔离构建目录执行 `mvn -o -Plocal -am package` 和定向 `verify`。Gateway 6 项、Governance 16 项、System 5 项、IAM 9 项通过，另用独立 MySQL、Redis 和 Nacos 跑通 `SystemManagementEndpointsIT` 及 `ServiceMonitorIT`。补齐测试样本中实际存在的布尔字段。对同一个实例紧接查询摘要和明细曾触发 429，改为两个注册实例分别验证，原诊断限频不变。临时服务已停止。两仓实际涉及的 26 个 Java 文件执行 `mvn -o -N checkstyle:check`，无违规。
- Admin 执行 `npm run test:unit -- --run`、`npm run build:docker` 和服务监控 Cypress 浏览器测试，375 项单测和 19 项模拟接口用例通过。检查了桌面和 390 像素窄屏。8 个前端文件执行 `eslint -f json`，无错误，有 Prettier 排版提示。以上列出的最终测试无失败、错误或跳过。未用真实用户登录。
- 使用各自原有的 Sentinel 构件构建本地镜像，核对四个后端包的应用配置和数据库迁移未变。逐个切换并核验本地 System `68b0aff51bec`、IAM `ab1b2a4b7031`、Governance `e347934b6f0c`、Gateway `a1f2eab5dc3f`、Admin `caf1b1074c83`。旧镜像均留有 `before-sql-key-20261220-183532` 标签。5 个服务健康，另 13 个容器保持原样。
- 四个管理端口均验证无参数与 `details=false` 只返回摘要，`details=true` 返回有限的分组，匿名读取为 401。实测 System 有表名及静态 Key 模式，Gateway 的 `redis` 和 `sysRedis` 分开上报。部署检查当时 Gateway 只有脚本命令，因此只显示命令名。301 个静态资源与 HTTP 内容一致，IAM 登录页为 200，匿名经网关访问治理接口为 401。未改开发库数据或配置、未写开发 Nacos 配置或发布规则。以上为本地交付记录，未代替人工验收。

## 实例操作明细可见范围修订（已确认，2026-12-20）

用户明确选择按上述规则实施并验证，更新本地 System、IAM、Gateway、Governance、Admin，保留旧镜像。

沿用已确认的服务依赖监控链路。用户明确更正了 SQL 与 Redis Key 的可见范围，本节取代上一节的固定模板和 Key 前缀白名单，其他诊断页面保持原样。

### Files that change

- Boot 的 `macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-management/` 更新 `pom.xml`、`README.md`。包 `src/main/java/dev/macula/boot/starter/cloud/management/` 更新 `SqlTemplate.java`、`RedisKeyPattern.java`、`OperationStatistics.java`、`DependencyRegistry.java`、`DependencySnapshot.java`、`DruidDependencyCollector.java`、`RedisDependencyCollector.java`，新增 `OperationCredentialMask.java`。同包 `src/test/java/` 更新 `OperationStatisticsTest.java`、`DependencyRegistryTest.java`、`DataDependencyIT.java`、`DependencyAutoConfigurationTest.java`。
- Cloud 的 `macula-cloud-governance/` 更新 `README.md`，在 `src/main/java/dev/macula/cloud/governance/service/support/monitor/` 更新 `ManagementMonitorClient.java` 和 `DependencyTopology.java`。在同包 `src/test/java/` 更新 `DependencyTopologyTest.java`、`MonitorDiagnosticsTest.java`，并更新 `src/test/java/dev/macula/cloud/governance/integration/ServiceMonitorIT.java`。另更新 `macula-cloud-gateway/README.md`。
- Cloud 的 `macula-cloud-admin/` 更新 `README.md`、`src/views/governance/monitor/InstanceDependencies.vue`、`src/views/governance/monitor/dependencies.js`、`src/locales/lang/zh-cn.js`、`src/locales/lang/en.js`、`tests/unit/monitor-dependencies.test.js`、`tests/unit/service-monitor.test.js`、`cypress/e2e/service-monitor.cy.js`。两仓同步本需求的 intent、spec、plan 和评审记录。

### Order of work

1. 在采集点统一识别 AK、SK、密码、Token 和对应的常用名，包括 accessKeyId、apiKey、secretKey、clientSecret、pwd、access_token、refresh_token 和 JWT。按实际字段和既有缓存结构识别，不按任意子串猜测。9 字符以上遮中间 4 位，5–8 位遮 2 位，3–4 位遮 1 位，1–2 位全遮。按 Unicode 码点计数，处置后再聚合。
2. SQL 移除 MyBatis-Plus 表列白名单及新增的可选依赖。复用 Druid 解析器，保留普通语句结构、字段和字面量，含 JOIN、子查询和无实体映射的 JDBC。处理凭据比较、IN、UPDATE、INSERT 按列对应的多行值及凭据别名，保留原有 `?`。不拼接参数，不输出注释。不能安全识别的敏感表达式仅隐去对应值，不回显不确定原文。
3. Redis 不再要求 Key 前缀在列表里。按命令确定真实键位置，支持字符串、UTF-8 字节和缓冲区，单键、多键及 EVAL/EVALSHA 的显式 KEYS 区均与 Value、Hash 字段、脚本和 ARGV 分开。按项目实际结构处理 principal、jwt、application:apikey、user_btn_perms 中的凭据段，保留命名空间、用户名、租户号等普通段。IAM 的旧索引 `oauth2:token:resource-v3:<type>:<原始值>` 对 access_token、refresh_token、id_token 的原始值居中遮盖。新版带 `{iam-oauth2}:v3:` 的摘要索引按实际结构区分，不能误遮固定命名空间或将其当作旧版 Token。二进制、无键或协议不明时说明原因，绝不把未知参数当作 Key。
4. 保持 `details=true`、既有字段、每类 128 组、总耗时前 10 项及 128 KiB 总响应上限。按安全处理后的文本聚合，区分具体行与无法识别的汇总。控制每行长度和响应字节数，截断显示提示且不改变原总数。Governance 校验结构、同实例归属、限额和敏感值，拒绝未按约定处理的输入。Admin 使用纯文本，长行折叠可展开，说明无明细的原因。已丢弃的历史信息不回填。

### Risks

- 已授权的操作员可看到普通 SQL 字面量、完整普通 Key 和大部分凭据字符。屏幕与截图可能含业务标识。无语义标记的随机字符串无法可靠判断用途，已知凭据位置不得依靠长度和字符外观识别。旧版 Governance 不接受新格式，先切读端再切采集端，回退时顺序相反。仅在确认镜像范围后更新本机并保留旧镜像。
- 不持久化、不记录原始内容、异常或命令参数，不新增数据库或 Redis 请求。保护进程内聚合上限及原有超时、诊断限频、权限边界、重试和回调。禁止改变环境变量和日志脱敏。

### Proof

- Boot 覆盖多表、复杂 JDBC、常量、预编译、凭据别名及转义、短值、Unicode、注释、非法输入、真实 H2 和独立 Redis 的单键、多键、脚本、二进制、重试及失败。用合成输入核对敏感值不完整出现、普通文本不被重写，检查采集日志和快照。覆盖 IAM 三种旧版 Token 索引、新版摘要索引和相似普通 Key，验证 Governance 拒绝未经处理的原始 Token。
- Governance 验证旧快照、默认拓扑无明细、未处理输入、身份与实例越界、长行和总体积，检查两仓 Java 变更。Admin 验证普通值、展开、纯文本、空态、切换实例及窄屏。验证后如选择更新本机，核对五个容器的实际产物、健康与摘要边界，不改 Nacos、业务数据或 Sentinel 规则。

### 实例操作明细可见范围修订验证记录（2026-12-20）

- Druid 用语法树保留普通值、关联、子查询和 JDBC 占位符，移除 MyBatis-Plus 映射要求。Redisson 按协议提取普通文本键，脚本仅取显式 KEYS。按确认的码点区间遮盖凭据中间部分。明细仍限定在显式实例查询，摘要、日志、环境变量和鉴权不改。启动前丢弃的信息不回填。
- Boot 22 项单测、8 项集成验证通过。使用 H2 和独立回环 Redis 覆盖真实预编译、失败、批次、MGET 和 EVAL。Cloud 四服务 37 项验证及独立的 SystemManagementEndpointsIT、ServiceMonitorIT 通过。隔离的 MySQL、Redis、Nacos 测试容器已清理。两仓 27 个 Java 文件 Checkstyle 零违规。
- Admin 377 项单测和 19 项 Cypress 模拟接口用例通过，覆盖 1240 与 390 像素、按文本展示、展开收起及实例切换。Docker 模式构建通过。ESLint 无错误，仍有 Prettier 格式警告，未批量重排。没有模拟真实用户登录。
- 发布范围仅本地 macula-cloud-dev。已按 Governance、System、IAM、Gateway、Admin 顺序切换，运行镜像短 ID 依次为 bb2bfa284872、44c7dd631030、4a8945bf2cd6、788f57c50a42、24d937e785fe，旧镜像均保留在各自的 before-key-visibility-20261220-191802 标签。回退时先恢复采集端再恢复 Governance。核对新旧包的 application.yml、迁移资源及 Sentinel 依赖一致。未发布规则、修改业务数据、写入外部配置或推送远程仓库。
- 五个容器健康且未重启，其余 13 个容器未替换。301 项 Admin HTTP 资源哈希一致，IAM 登录页返回 200，未认证的明细请求返回 401。实际查询四个实例时，默认和显式关闭明细的摘要均不含操作行。将真实快照在内存交给构建出的 Governance 解码和投影，兼容 Gateway 整数与其他服务的十进制字符串，52 组全部保留。本次采样可见 27 组 SQL 与 23 组 Redis Key，System、Governance 各一组不支持的语句仅展示原因。只核对计数，不保存真实明细。
