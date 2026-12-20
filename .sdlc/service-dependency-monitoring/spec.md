# Spec: 服务依赖监控 (from intent.md 2026-12-20)
Status: accepted

## Source intent
[已确认的需求](intent.md)要求在当前租户内定位性能瓶颈及受影响的上下游。

## Requirements
1. 「服务监控」默认打开「服务拓扑」，顶部切换「服务列表」「中间件监控」。保留实例选择和原有诊断，不新增菜单。
2. 点击节点看直接上下游、健康和异常。连线从使用方指向依赖方，标明配置、代码声明或实际调用。点击查看可用的 QPS、平均耗时、异常率和限流次数。
3. 按实例、数据源展示连接池活跃数、上限及等待数。分别统计数据库访问、Redis 命令、RocketMQ 发送和消费的次数、耗时及失败率。
4. 中间件按租户独立配置只读采集。共享实例的总量只展示一次，不分摊给应用。
5. 拓扑独立于 Sentinel。启用且具备查看权限时，从连线定位应用治理资源。多个候选先选择，无法匹配时说明原因。

## Non-goals
不建设历史指标库、告警平台或全链路追踪，不发布规则，不改变业务重试和消息确认行为。

## Design
- Governance 按当前租户的 Nacos 目录建图。Boot 的 cloud-management 在独立管理端口提供只读 `GET /actuator/dependencies`，仅允许监控身份访问。按需启用 Druid、Redis 和 RocketMQ 采集，未接入的实例仍展示注册状态。
- 以生效路由、客户端声明和应用采样为依据。按服务、客户端别名和租户内绑定关联目标，不能确认时分开展示。只用能归到该连线的调用数据，限流次数取自获准读取的 Sentinel 资源，避免重复计数。
- 拓扑可见时每 30 秒分批刷新可见节点摘要，标明覆盖数。只对选中实例、连线或中间件每 10 秒取详情。限制并发、超时和响应大小，页面隐藏暂停。切租户或连接修订变化时清空旧数据，丢弃迟到响应。
- MySQL 读取[全局状态](https://dev.mysql.com/doc/refman/8.4/en/performance-schema-status-variable-tables.html)中的连接数和运行线程数。Redis 用 [INFO memory](https://redis.io/docs/latest/commands/info/) 读取已用内存。RocketMQ 读取 [Broker 指标](https://rocketmq.apache.org/docs/observability/01metrics/)，按消费组和主题区分待消费、处理中未确认及消费延迟。

## Data and interfaces
- 在 `/governance/api/v1` 下新增 GET `monitor/topology`、`monitor/dependencies`、`monitor/middleware`。「平台连接」用 GET、PUT `platform/monitor-targets` 维护采集目标。
- System 通过现有菜单和接口授权数据分别关联监控查看、平台连接维护。Gateway 统一按应用、HTTP 方法和路径鉴权。接口与角色的对应关系可在 System 调整，不新增按钮权限或固定角色授权。
- 本次涉及的 Admin 监控页、服务目录和平台连接页移除固定权限码判断，沿用动态菜单和网关返回结果。收到 403 时停止相应轮询并清空对应数据。诊断和 Sentinel 数据分别走各自已授权的接口，拓扑接口不代取受限内容。
- Governance 不写死权限码、不重复检查用户角色。沿用 JWT 租户上下文，校验实例归属、采集目标及修订号。独立管理端口仍要求监控身份。
- 治理库新增 `gov_monitor_target_tenant`，记录租户、类型、别名、部署端批准的目标绑定、采集范围、凭据和修订号。凭据用 CryptoField 加密，不回显，换目标不沿用旧密钥。禁止任意地址、查询和重定向。
- 指标带来源、范围、单位、采样时间和状态。相邻有效样本按实际间隔计算速率，用总耗时及失败数的增量除以调用增量。首样、断采、重启或分母为零时相应派生值显示「—」。未配置、无权限、采集失败与实测零值分开显示，不把缺数判为宕机。响应和日志不含凭据、SQL 原文、Redis 键值或消息正文。

## Flagged concerns
- [采集范围]: 原监控只轮询选中实例。需评审确认新增管理端点，并允许可见拓扑按批读取摘要, blocking
- [存储]: 需评审确认治理库新增租户采集目标表, blocking
- [数据覆盖]: 仓库的 Broker 配置未启用指标导出。未接入时显示「未配置」。旧实例或缺少适配器时只展示可验证的信息, non-blocking
- [署名]: 需求署名待发起人确认，不影响行为验收, non-blocking

## Verification strategy
- 在 System 调整方法和路径授权，刷新既有缓存后验证网关允许和拒绝，含可查看监控但不能维护目标、直接请求 PUT、撤权后清除数据。检查本次链路无固定权限码或重复角色判断。
- 用隔离环境验证双租户拒绝、凭据变更、目标越界、管理端口隔离、接口映射升级与回退。两个应用共用同一库时，核对两组独立连接池和一份数据库负载。
- 用已知调用量、失败数与消息堆积校验指标。覆盖重启、断采、部分失败、无 Sentinel 和资源定位。用 Vitest、Cypress 及生产构建验证页签、诊断、切租户和暂停恢复。
- 遵循两仓 AGENTS.md、REVIEW.md、bands.yaml、相关架构、Starter、前后端及测试规则和既有监控与治理规范。未发现额外组织级品牌或数据处理规则。
