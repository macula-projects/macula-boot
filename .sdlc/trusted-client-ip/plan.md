# Plan: 统一 Gateway 的标准转发头 (from spec.md 2026-12-10)

Status: accepted

## Files that change

- Boot Commons 保留 `security/AccessRuleUtils.java` 的数字地址解析及测试，删除尚未发布的 `security/ClientIpHeaders.java` 和 README 对应说明。
- Boot Gateway Starter 修改 `config/GatewayProperties.java`、`GatewayAutoConfiguration.java`、入口和出站过滤器及其测试，更新 Gateway README。移除 `filter/ClientIpWebFilter.java`、`filter/ClientIpHeadersFilter.java` 与 `filter/ClientIpGatewayTest.java` 的专用协议实现，由 `filter/ForwardedHeadersWebFilter.java`、`filter/ForwardedRequestHeadersFilter.java` 及 `filter/ForwardedHeadersTest.java` 接替。调整 `bff/BffGatewayIT.java` 和 `BffTestAuthorizationServer.java`。
- Boot Web Starter 删除 `clientip/{ClientIpInfo,ClientIpResolver}.java`、`config/ClientIpProperties.java` 及其测试，恢复 `WebAutoConfiguration.java` 和相关测试，README 说明 Spring 的标准接入。
- Cloud Gateway 与 System 的 `application.yml`、README；System 的 `IamManagedHumanProviderTestService.java` 及相应测试；Admin 的 `nginx.conf`、`vite.config.js`、Dockerfile、README、Nginx 转发配置和入口文件；Cloud 的部署环境样例、Compose 和 README。Admin 只调整代理交给 Gateway 的转发元数据。IAM 由自己的入口独立处理，不修改 IAM 模块或 Admin 的 `/iam/**` 直连代理。

## Order of work

1. 保留已验证的 Commons 严格字面量解析。Gateway 使用官方 `spring.cloud.gateway.server.webflux.trusted-proxies` 正则配置可信代理。兼容出站能力仍用 `macula.gateway.forwarded-headers.enabled` 显式启用。Boot 新能力默认关闭，关闭时沿用已有的标准头过滤行为。Cloud 样例只在 Gateway 提供入口代理信任配置。Cloud System 保留 Spring 默认部署配置 `server.forward-headers-strategy: none`，通过受信代理部署配置显式改为 `framework`。Spring 自带的标准接收模式就是后端唯一所需的配置。
2. Gateway 保持 `server.forward-headers-strategy: none`。入口过滤从 Reactor Netty 底层连接取对端，在 BFF 处理前读取来源。直连时取 TCP 对端，只有配置内的代理能建立可信链。IP 从右向左逐跳核验，拒绝无法判断的重复、超长或非法链。网关认证和 IP 白名单继续使用底层直连地址。
3. 校验外部 scheme、authority、显式端口和前缀的单值及格式。对会影响重定向的 Host，再与 Gateway 的明确公开 Origin 列表比较，BFF 可复用已配置的 Origin。只有匹配才发布 authority，未获准的 Host 在依赖公开 authority 的入口拒绝或省略，客户端的原 Host 也不得通过 `PreserveHostHeader` 被用于绝对重定向。未配置公开 Origin 时仍可转发可信 IP。前置代理须先清理调用方的头，Cloud Admin Nginx 与 Vite 的业务代理按其受控入口信息覆盖。向 Gateway 转发 Admin 的 `/api/**` 和 `/bff/**` 时保留已获准的原始 Host 和非默认端口，以便 BFF 的精确 Origin 校验生效。TLS 已在外部终止的部署使用明确的公众 Origin 或可信外层代理重新生成的值，避免将 Admin Nginx 内部 HTTP 的 `$scheme` 当作外部协议。
4. Gateway 在已选 HTTP(S) 路由的最终出站头过滤阶段，移除现有 `Forwarded` 和全部原始 `X-Forwarded-*`，写回经过校验的单组标准头。安排在 SCG 常规头过滤之后，避免内置过滤器再追加。前缀叠加经验证的外层 `/api` 和 Gateway 路由实际裁剪的服务路径，只接受路径段边界。拒绝多重斜线、空路径段、点段、编码分隔符或点、反斜线、查询、片段和控制字符，无法确定裁剪时省略推导。WebSocket 和本地处理路径沿用现有契约，本轮只验证 HTTP 业务转发。
5. System 删除 Web 专用 CIDR 和 resolver 后，从 `HttpServletRequest.getRemoteAddr()` 读取地址。与标准方案无关的 IAM 检验、BFF 认证和路由保持现有逻辑。切换时先部署并验证所有可达 System 的 Gateway 节点均已启用标准头清理，确认 System 入口仅允许受信转发，再启用后端 `framework`。回滚 Gateway 前先关闭对应后端的 `framework`，或隔离回滚节点。

## Risks

- Spring 的 `framework` 会消费直连请求上的转发头。System 的监听地址或网络策略须确保经受信链路访问，共享容器网段不可当成独占入口的证据。本地源码变更不代表部署拓扑已验收。
- 外部协议、主机、端口和前缀会改变重定向与 URL 生成。安全边界依赖最外层代理覆盖输入，Gateway 必须拒绝冲突单值与不合法路径。
- 旧 Gateway 和关闭新能力的 Gateway 保留历史头处理。后端切换前核验所有可达节点具备清理能力，升级和回滚按两侧顺序执行。

## Proof

- Boot 单测覆盖直连与可信代理链、IPv4/IPv6、无代理信任、重复或无效来源、伪造 `Forwarded`、`X-Forwarded-*`、可信 Host/Proto/Port 校验及前缀段边界。验证最终出站只产生一组可信值，禁用模式与既有规则兼容。
- 使用 HTTPS 代理、真实 Gateway 与开启 `framework` 的 Tomcat。在相同业务路由分别覆盖普通 Bearer、匿名和 BFF，断言服务所见客户端 IP、scheme、host、port、context path 和重定向 URL。覆盖 TLS 终止、默认与非默认端口、格式合法但未获准的 Host、路径裁剪、重复伪造头以及对原 JWT 和 BFF 同源边界的回归。核对 Spring 对 IPv6 返回的方括号展示形式，System 验票按供应商调用所需的数字地址格式处理。
- Cloud 用本次 Boot 构建产物回归 System 人机测试和 Gateway，验证旧或未启用清理的 Gateway 配合默认部署时 System 不采信转发头。验证部署样例与 Admin 代理，确认没有 Web 专用 CIDR 或内部 IP 头残留。核对 System 网络入口约束并记录实际环境未部署。

## 实施记录

- 用户明确 IAM 由自己的入口处理。Cloud 同步时校验 IAM 文件与本轮开始时完全一致，Admin `/iam/**` 直连代理单独逐字对比通过。
- Admin Nginx 入口从环境变量生成转发配置，范围限 Gateway 的代理位置。受控前置代理已重新生成转发头时，可配置其来源范围。公开 Origin 默认复用既有 Admin BFF Origin，支持外部 TLS 终止和非默认端口。
- 通过本机 HTTPS Nginx、实际 Boot Gateway、使用 Spring `framework` 的 Tomcat 和临时 Redis 联测普通 Bearer、匿名和 BFF 请求。隔离 IAM 用桩完成登录，仅用于验证 Gateway 链路。

- 按用户要求收敛可信代理配置。原生 Spring 转发头对照探针中，BFF 后的 Servlet 收到 `127.0.0.1`，预期为 `203.0.113.22`。兼容过滤器继续按官方 `trusted-proxies` 匹配并重建标准头，删除自定义可信代理列表。
