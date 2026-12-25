# Spec: Macula 网关路由管理与内部 API 发现 (from intent.md 2026-12-15)
Status: accepted.

## Source intent

[intent.md](intent.md) 为同批提交评审的意图草案。

## Requirements

1. **R1 管理端口**。Springdoc Starter 直接引入 Actuator，使用原生管理端点。业务端口与 Gateway 业务路由均无文档或 UI 映射。独立固定管理端口、认证或装配不满足时，启动失败或关闭文档。文档仅经管理端口提供。
2. **R2 管理身份**。授权的 System 服务身份只能 GET OpenAPI。无凭据、错误凭据、普通 JWT 和其他服务身份均不得读取。监控身份独立授予所需端点权限，探针可在受控网络访问最小健康状态，其余管理端点默认拒绝。
3. **R3 原生注册**。一个服务实例保留业务地址和端口。固定管理端口及路径来自 Nacos 原生 metadata，OpenAPI 发现固定使用内网 HTTP。缺失、不合法、不可达或与业务端口相同的管理目标显示明确原因，且不回退。
4. **R4 发现清单**。管理员在获授权环境与分组同步健康可信实例。以环境/namespace/group/service、原始 Path 和 Method 唯一识别操作，保留可选 operationId、summary、tags。支持路径树、搜索、增改删差异及滚动版本不一致提示。失败保留上次有效清单，清单同步与草稿、发布各自独立。
5. **R5 路由编辑**。列表支持搜索、筛选、分页、草稿/发布状态。编辑 ID、名称、URI、order、predicates、filters、metadata、备注及启停，支持删除与多 Gateway 分组。支持服务/目录/精确 API 导入、手工 Path、外部前缀及 StripPrefix、受限 HTTP(S) 目标与 WebSocket。
6. **R6 安全发布**。预览完整 YAML 和版本差异。保存只写草稿；显式发布或回滚才提交受控目标。校验核心入口、冲突、转发目的及标准 SCG 配置。保留历史与审计，处理并发、外部修改、失败、未知结果和幂等对账。
7. **R7 动态消费**。Gateway 仅从 Nacos 配置消费完整路由列表；双实例实测新增、修改、删除、停用和回滚。无 Data ID 时启动使用本地核心配置，运行时无效更新保留上一个可用配置。UI 以“已同步 Nacos / 待确认生效”呈现尚未确认的版本。
8. **R8 管理端权限与交互**。沿用现有菜单、角色和接口权限模型，服务端分别控制读取、发现、编辑、发布及回滚，并校验目标作用域。Admin 覆盖加载、空态、错误、重复提交、YAML 预览、差异、发布历史、回滚与 WebSocket 编辑。

## Non-goals

范围限定于管理端点、发现和路由控制面。Gateway Starter 的业务认证、JWT、BFF、签名、加解密及接口授权继续使用原有机制。禁止新增 Gateway 黑名单、恢复 only-auth-urls 或 default-required-check-url、按发现清单自动分配接口权限、要求补 Swagger 注解、额外注册 management 服务或从请求链路查询 System。

## Design

### Boot 管理面

- 基线为 Spring Boot 4.0.8、Springdoc 3.1.1、Alibaba 2025.1.0.0。Springdoc Starter 当前使用 MVC UI 依赖，拟直接加 Actuator，采用 `springdoc.use-management-port=true`；管理 HTTP 出口为管理 context path + Actuator web base path + `/openapi`。默认关闭 UI，无安全管理装配则关闭文档或明确失败。保留显式本地开发方式及迁移说明。管理端口由应用提供，示例 19091；禁止随机、禁用或同端口模式作为发现入口。[Springdoc Actuator 支持](https://springdoc.org/modules.html)
- Security Starter 在 Actuator 和管理认证条件成立时配置独立无状态 Servlet 安全链。建议键为 `macula.security.management.*`，认证链用专用 AuthenticationManager/Provider 和密码编码校验，与业务 Resource Server 分离。使用 Boot 4 EndpointRequest 匹配真实管理上下文，包含 links 及非授权管理端点的拒绝边界；单测及双端口 HTTP 测试锁定过滤链优先级。Springdoc 启用安全管理模式时须验证认证实际装配，避免关闭管理认证或覆盖 Bean 后开放文档。[Spring Boot Actuator 安全](https://docs.spring.io/spring-boot/reference/actuator/endpoints.html)
- 当前共享默认列表仍含 `/actuator/**`、Swagger 和 API Docs 匿名路径；移除所涉规则并保留无关静态资源规则。Cloud System/IAM 有显式 Swagger 配置，IAM 另有 health 放行；按迁移后的真实端口与探针配置处理。Gateway application.yml 有一条旧 only-auth-urls 残留，Boot 当前无同名绑定，Cloud 清理该残留。核对本地及现行部署资料，真实环境配置变更另行授权。
- 本地 Alibaba 2025.1.0.0 源码显示 NacosRegistration 从环境读取 web base path，并在管理端口可用时记录管理端口、Servlet 管理 context path 和 bind address。Boot 的延迟注册监听 ApplicationReadyEvent。按原生行为验证监听值和业务注册；管理绑定通配地址使用业务实例 IP，具体地址须经平台批准并属于该实例，loopback 不用于跨容器发现。默认路径 /actuator，缺失 context path 时为空；启用非默认路径时显式上报并核对实际映射。System 固定通过内网 HTTP 访问管理端口，无需上报协议，凭据不得进入 metadata。
- Docker 不对宿主机发布服务业务/管理端口，Gateway 业务入口按需发布；Bridge 内仍须认证。K8s 通过实际支持 NetworkPolicy 的 CNI 仅允许 System/监控进入管理端口，禁止 Gateway 等其他工作负载，管理端口不经过外部入口。同步修订健康探针和监控说明，可采用各自经授权的探针方式。

### Cloud 发现和编辑

- 服务目录以已配置的环境、namespace/group、可信服务和健康实例为准。服务专用凭据由 Secret 提供，仅在验证目的实例、网段、端口、身份绑定和授权路径后发送。拒绝重定向、任意 URL、越界地址及不可信 metadata 路径；限定并发、超时、响应体、解析深度和操作数。只解析 OpenAPI 路径操作，不访问 servers 或外部引用。
- 实例按接口清单摘要分组展示版本差异。清单一致后才整体更新当前已知有效清单；不一致时提供按实例版本查看的差异和诊断，避免默默丢弃旧接口。隐藏、排除或未文档化的映射不进入发现。服务和目录通配须在获准业务前缀内并提示未来子路径自动纳入，任何可能把控制面路由导入的配置无法发布。
- 路由使用 SCG 原生 Path/Method、StripPrefix 等定义。只合并除 Path 外匹配与行为完全相同的项，逐 Path 保持原 Method 集合。Predicate、Filter、metadata 参数按受控类型及值域校验，拒绝无法确认安全效果、破坏核心路由或可把流量转达管理面的配置；检查 Gateway 应用自有入口及双向前缀重写。核心路由校验同时看 ID、匹配优先级和目标，无法证明不会遮蔽时拒绝。
- WebSocket 提供手工编辑入口，服务发现模式用 SCG 原生 `lb:ws://` / `lb:wss://`，批准的直连目标可用 `ws://` / `wss://`。REST OpenAPI 不推断 WebSocket 端点；同 Path 的 HTTP 与 WebSocket 路由用握手条件及顺序区分，保留鉴权及前缀处理。实测握手与双向消息，并说明刷新对新连接与已建立连接的行为。[SCG WebFlux Global Filters](https://docs.spring.io/spring-cloud-gateway/reference/5.1-SNAPSHOT/spring-cloud-gateway-server-webflux/global-filters.html)

### Cloud 发布及刷新

- 每个受控环境与 Gateway 分组映射唯一配置目标，按同一物理目标去重。独立 optional routes Data ID 只包含 `spring.cloud.gateway.server.webflux.routes`。本地 System/TinyID 是现有基线的一部分，首次发布先对照环境实际有效路由。每次发布含全部启用路由，核心路由常驻。禁用、删除和空列表绑定单独验证，空列表不能绕过有核心路由的目标校验。
- 发布按草稿 revision 和发布目标在短 DB 事务内占用并封存快照，再调用 Nacos，最后单独事务落结果。记录预期旧摘要与待发布摘要，外部变更走冲突流程；已有 Data ID 用带预期摘要的 Nacos CAS，首次建立验证 Nacos 对不存在目标的写入语义及并发保护。超时、进程中断先回读及对账，未知结果阻止新发布占用同一目标；重试复用快照及请求标识。回滚从历史成功快照重新校验和发布，新版本记录来源。
- Gateway 先验证 ConfigData 原生刷新链。已检查本地 SCG 5.0.3 源码，RefreshScopeRefreshedEvent 会触发路由刷新，但不能据此推定数组解绑、首次监听、非法配置或重启回退正确。必要时在 Gateway 应用内提出候选配置整体验证和最后有效快照切换的最小补充，另行确认。通过两个实例的实际请求或受控观测确认，UI 一期可仅显示已同步 Nacos 和待确认。

## Data and interfaces

- 建议 `sys_gateway` 管理作用域和授权配置目标；`sys_gateway_route` 保存草稿路由，唯一键 gateway_id + route_id；`sys_gateway_route_version` 保存完整 YAML、结构快照、输入 revision、摘要、操作人、时间、回滚来源和发布状态；每次远程尝试/对账保留可审计记录，已发布快照不可编辑。
- 建议 `sys_service_api` 以最小清单模型存储服务、Path、Method、可选描述以及同步版本；不引入 API 资产平台。System 沿用 MyBatis-Plus、适用的 BaseEntity、标准审计字段及 Form/Query/DTO/VO。新增 Flyway 迁移，当前最新增量为 V56.36，实施时复核编号。
- 建议 System REST 根路径 `/api/v1/sys/gateways`，下辖分组路由、发现、预览、发布、版本、重试及回滚。沿用现有请求封装和权限指令，服务端对各动作与分组做校验。无需新增 Feign 契约。状态覆盖待发布、发布中、已同步 Nacos、失败、结果未知和已确认生效；未提供确认信号时不推进到已确认。

## Flagged concerns

- 双端口安全装配与兼容：管理子上下文、异常配置失败策略、IAM 独立安全链、现有健康检查和监控需要真实 HTTP 结果才能纳管，blocking
- 真实环境目标和核心路由：可信服务、证书、目标权限及各环境路由基线需要运维/发布负责人确认，blocking（首次真实环境发布）
- Nacos 首次写入及 Gateway 刷新：验证首次创建、远端冲突检测、旧列表元素清除及非法配置回退；原生能力不足时需对补充方案单独确认，blocking（阶段二运行验收）
- 集群生效确认：一期可以只记录已同步 Nacos 并提供双实例运行证据，UI 展示待确认，non-blocking

## Verification strategy

- 配置装配测试覆盖 Actuator 缺失、认证禁用、Bean 覆盖、固定/同端口/缺少端口及错误凭据。双端口 HTTPS 集成覆盖文档与 UI 不映射、授权 GET、错误/普通 JWT/越权身份、非 GET、端点最小暴露、无注解映射、隐藏映射、证书拒绝、业务 JWT/BFF/探针/监控回归。
- 隔离 Nacos 验证原生 metadata、延迟注册、实际端口、坏目标/证书、滚动实例差异及同步失败保留。MySQL/Flyway 验证升级与权限、并发发布、进程中断、未知对账、CAS、首次 Data ID、外部变更、幂等及回滚。
- 两个 Gateway 实例验证路由生效和失效、完整快照、核心入口、非法配置、启动缺项、Nacos 中断、WebSocket 握手/消息和认证拒绝。验证已启动实例的最后有效配置与冷启动边界。
- Vitest、Cypress 及生产构建覆盖 Admin 关键操作。静态检查、模拟和真实运行分别记录，真实运行使用隔离基础设施。

## 管理端口协议调整

按用户确认的方案，所有租户和环境默认使用内网 HTTP。移除两端的本地 HTTP 开关和 profile 判断，管理监听器仍可独立启用 TLS，System 的 OpenAPI 发现仅使用内网 HTTP 和原生注册字段。保留独立端口、认证、目标网段和路径约束。验证普通环境 HTTP、TLS、租户隔离和未授权请求。
