# Plan: 租户统一服务监控 (from spec.md 2026-12-17)
Status: accepted

评审增量：用户确认原生 Actuator，新增环境变量页签，首页替换控制台，沿用现有内网管理端口设置。

## Files that change
两仓同名 .sdlc/tenant-service-monitor 下同步 intent.md、spec.md、plan.md、review-findings.md。下列 Java 文件以模块 src/main/java 或 src/test/java 下同名类定位，花括号逐项展开。
- Boot 的 macula-boot-starter-security 中 ManagementSecurityAutoConfiguration、ManagementSecurityAutoConfigurationTest、README.md。
- Cloud 的 macula-cloud-{system,iam} 各自的 README.md、src/main/resources/application.yml、src/main/resources/logback-spring.xml、{System,Iam}ManagementEndpointsIT（对应各模块），IAM 的 IamManagementSecurityConfiguration，deploy/operations.md。
- System 的 TenantNacosClient、GatewayManagementOpenApiClient，新增 SysServiceMonitorController、SysServiceMonitorService、SysServiceMonitorServiceImpl、ManagementTarget、ManagementMonitorClient、MonitorDiagnostics、MonitorMetrics、ServiceMonitorVO、src/main/resources/db/migration/V56.47__service_monitor_menu.sql、ManagementTargetTest、MonitorDiagnosticsTest、MonitorMetricsTest、SysServiceMonitorIT。
- Admin 的 src/api/model/system/serviceMonitor.js、src/views/common/home/{index.vue,Overview.vue,Diagnostics.vue,Environment.vue,monitor.js}、src/locales/lang/{zh-cn,en}.js、tests/unit/service-monitor.test.js、cypress/e2e/service-monitor.cy.js。

## Order of work
1. 不新增 Starter、依赖或自定义端点。现有 Boot 管理安全链与 IAM 独立安全链只允许监控身份 GET 原生 logfile、threaddump、env。保留 OpenAPI 隔离和 IAM 既有依赖。System 和 IAM 显式配置管理端点，保留控制台输出，本地与 Docker 使用新的脱敏轮转文件，禁止复用升级前的日志文件。文件输出先脱敏，不能安全提供时禁用日志端点。
   env 在现有两条管理安全配置中使用原生 SanitizingFunction 先脱敏，只允许 systemEnvironment 中符合后文规则的低风险键展示完整值。未装配脱敏保护时保持全部值遮蔽。不增加网络访问控制或额外 Starter。
2. 两服务接入并验证管理端口。System 从登录上下文确定租户，复用 Nacos 连接、分页和监控凭据解密。目录只统计当前页，包含异常、停用和零实例。每次采集重新匹配租户、修订、服务、集群和实例，校验内网 IP、独立端口与固定路径。拒绝任意 URL 和重定向，凭据不出后端。日志、线程栈和环境变量按进程隔离，只有部署侧明确绑定为当前租户专用的进程才开放租户诊断。共享或无法确认独占归属时，仅允许平台租户下具备查看和诊断权限的人员在平台范围内排查。禁止用客户端参数或注册分组推断独占。
3. System 实现 services、instances、snapshot、logs、threads、environment 六个 GET 接口。受限并发读取 health 和 metrics，设置总超时及响应上限，按区块返回值、单位、采集时间、状态。按租户匹配 /dashboard 与 common/home 原菜单，保留 ID、父级、排序与角色关系，仅将默认名称改为系统监控。菜单及 API 资源沿用租户菜单角色模型，view 查看，view 加 diagnose 诊断。沿用现有审计，仅记录操作人、租户、实例、时间、结果，禁存诊断正文。诊断按租户、用户和实例限流，响应禁止缓存。日志以 HTTP Range 仅读末尾 256 KiB，校验分段响应、丢弃不完整行、二次脱敏，最多返回 200 行。拒绝无界下载。线程计数用 metrics，主动查看线程栈才读 threaddump，限时限量后提取脱敏名称、状态和必要栈帧。
   environment 仅返回当前实例系统环境变量的名称和经过二次安全清单过滤的值、脱敏标记。不返回其他属性来源，不将正文写入审计与持久化缓存。
4. Admin 保留 /dashboard 路由，直接替换 common/home 控制台内容，不另设入口。无查看权限时保留导航并提示无权限。左栏搜索和分页，右侧 IP 标签区分同 IP 多实例。分开展示注册、应用健康和采集状态。概览、JVM、请求与连接池、线程、日志按能力展示。目录 30 秒、当前实例 10 秒刷新，页面内存保留 15 分钟。切换清理、丢弃迟到响应，隐藏暂停。日志按级别和关键字过滤，线程按名称和状态筛选，栈与日志手动读取。环境变量沿用 diagnose 权限，按需查看、搜索和刷新，切换时清空。
5. 在隔离环境联调、同步文档。无新增业务表、历史采集、告警、远程写操作和新授权审计体系。

## Risks
- 内网 HTTP 已确认，须限制可信注册与网络范围，禁止对未核实目标发送凭据。旧服务未接入或缺少指标按项降级。切换实例不自动跳转到其他目标。
- 原生端点可能提供完整文件和转储，必须限制管理网络及监控身份。文件和诊断响应须遮蔽敏感字段，允许显示脱敏后的异常正文和堆栈。线程名称同样脱敏。管理链未生效时关闭诊断。回滚恢复原首页内容和菜单名，撤销新增权限绑定，移除诊断暴露，再回退应用。保留 Flyway 历史，既有凭据不变。

## Proof
- 验证原生端点授权、含敏感标记的旧日志不可读、文件脱敏、轮转、日志缺失、Range 分段与不支持分段、超大转储截断和拒绝。双端口集成验证 System、IAM 的监控、OpenAPI、匿名身份和非 GET 拒绝，管理内容不可经业务端口访问。
- 隔离 Nacos、MySQL、Redis 验证两租户指向同一进程时拒绝普通租户诊断、平台诊断仍校验角色，以及多租户、多实例、同 IP、异常及下线、重定向、超时、改密、越权、菜单缓存、审计与诊断限流。核对真实 CPU、内存、JVM、GC、线程、HTTP、连接池值和缺失项。
- Vitest 验证计数差分、重启断线、零分母、迟到响应、暂停恢复和权限变化。Cypress 与生产构建验证完整路径、窄屏、深浅主题、键盘操作及请求范围。检查凭据未进入浏览器，诊断正文不落库。覆盖首页重定向、原链接、不同租户与无权限进入，使用同名 Spring 属性和模拟密钥验证仅返回系统环境变量且敏感值全程遮蔽。

## 环境变量展示调整（用户确认）

只展示系统环境变量。端口、管理开关、运行环境、应用名、主机名、时区、语言、Java 版本和目录、Nacos 地址与命名空间、绑定地址、转发策略及 IAM 签发地址按变量名和格式完整显示。含用户信息或查询参数的签发地址不放行。其他值（含凭据）达到 16 个字符时保留首尾各 4 位，9–15 个字符保留首尾各 2 位，8 个及以下显示 `******`。空值保持为空，控制字符、占位符和已完全遮蔽的内容保持遮蔽。 Boot Commons 增加 EnvironmentValueMask 和 README 说明，供 Security、IAM 和 System 共用，避免三处规则不一致。验证非系统来源、占位符、长短凭据、重复遮蔽与页面展示。
