# Plan: Gateway SPA BFF（来自 spec.md，2026-12-09，路由和客户端标识修订）
Status: accepted

## Files that change

- Gateway Starter 的 `pom.xml`、`README.md` 和 `src/main/resources/META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports`。增加条件装配、可选 OAuth2 Client 依赖和部署说明。
- 在 Gateway Starter 的 `src/main/java/dev/macula/boot/starter/cloud/gateway/bff/` 新增 `BffAutoConfiguration.java`、`BffProperties.java`、`BffRequestBoundaryFilter.java`、`BffRouteBoundaryFilter.java`、`BffSecurityConfiguration.java`、`BffSessionEndpoints.java`、`BffOAuth2LoginHandlers.java`、`BffSessionAuthenticationConverter.java`、`BffSessionService.java`、`RedisBffSessionRepository.java`。复用 Spring Security WebFlux OAuth2 Client 与响应式 Redis。
- 复用现有 `ResourceServerAuthorizationManager`、`AddJwtGlobalFilter` 和 `SensitiveMfaGlobalFilter`。
- Gateway Starter 同包的 `BffAutoConfigurationTest.java`、`BffRequestBoundaryTest.java`、`BffSessionServiceTest.java`、`BffGatewayIT.java`、`BffTestAuthorizationServer.java`、`BffDemoManual.java`。集成测试与手动验证入口共享本地授权码、刷新、内省、MFA 和受保护 API 测试服务，限定在测试运行时。
- 在 `macula-boot-examples/macula-example-alibaba-gateway/` 更新 `README.md`，新增 `bff-demo/index.html`、`bff-demo/nginx.conf` 和 `bff-demo/application-bff-demo.yml`。示例配置连接独立 SPA 和现有 `/consumer/api/v1/consumer/user` 路径，网关示例 profile 指向本地测试服务。仅在隔离的 BFF 示例 profile 覆盖 `protect-urls.crypto` 和 `protect-urls.sign` 列表，将 `/user` 移出两张清单并保留原 `/echo/*` 项，`/user` 仍受 OAuth 用户角色与 MFA 规则保护。README 记录启动共享测试服务和 Redis、载入示例配置、准备本地 HTTPS 及双副本验证的命令。示例客户端凭据通过环境变量提供。

## Order of work

1. 移除 `BffProperties` 的 `routes`、`Route` 和 `application`。Spring OAuth 注册 ID 使用 `oauth.client-id`。按固定格式对这个 ID 和公开 Origin 派生 Redis 版本化前缀，确保不同 Origin 不会共享会话，同配置副本可共享登录事务和续期。同步更改示例与 README。
2. BFF 入口保留公开 Host、同源及显式凭据校验。以 Gateway 路径分段语义识别入口，允许普通 URL 编码字符，并在分段或解码有歧义时拒绝请求。在前置 WebFilter 之前拦截网关本地 JWK、Token 清理及加密保护配置端点，保留路径原文用于现有路由解析。四个 BFF 会话端点继续独立处理，其余候选 API 请求统一经过会话投影、CSRF 和现有 URL 授权。
3. BFF 安全链完成会话认证和业务授权后，`BffSessionEndpoints` 中的 API 派发仅调用现有 `RoutePredicateHandlerMapping` 解析路由，使用同一个 Gateway `FilteringWebHandler` 执行 GlobalFilter 和路由过滤器。无业务路由匹配时结束请求，不能回退到 WebFlux Controller、静态站点或 Actuator。拒绝未支持的本地转发和 WebSocket。使用同一 exchange 保存入口路径及框架设置的路由属性。
4. `BffRouteBoundaryFilter` 在 HTTP 写出前根据实际选中的 Gateway 路由及负载均衡响应核验实际协议、地址与端口，拒绝由请求头或请求参数选择未经现有路由信任的外部目的地。按 Gateway 的 scheme prefix 语义支持 `lb://`、`lb:http://` 与 `lb:https://`。保留 Cookie/身份清理和内部 JWT 转换。既有 route ID 及目标 URI 均来自 Gateway 路由。
5. 调整测试样例，至少配置两条普通 Gateway API 路由，并使用相同 SPA 会话分别访问。运行单元测试、双副本 Redis 集成测试、Checkstyle 和同源浏览器示例，同时复核 Bearer 入口结果。

## Risks

- 开放会话认证后，所有现有 HTTP API 路由对 SPA 可尝试调用。现有方法谓词、URL 权限、租户和 MFA 继续决定授权结果。业务 URL 保持原样，路由派发限定在 Gateway 路由处理器，避免会话落到网关本地处理器。
- 路由目标由 Gateway 路由及其服务发现结果决定。若后续过滤器改变实际 HTTP 目标，转发前校验必须失败。测试固定目标、普通及显式指定 HTTP/HTTPS 协议的服务发现目标，并验证 WebSocket 协议被拒绝。
- 改用 OAuth 客户端和 Origin 命名空间后，旧原型会话需要重新登录，Redis 旧键按现有 TTL 清理。业务数据无需迁移。
- 真实 IAM 客户端与实际部署仍需接入方联调。首版登出结束当前 BFF 会话。

## Proof

- `BffAutoConfigurationTest` 证明启用配置只使用 Origin 与 OAuth 客户端等会话设置。新增或更新命名空间隔离断言，校验相同客户端和 Origin 跨副本共享、不同客户端或 Origin 隔离。
- `BffRequestBoundaryTest` 和 `BffGatewayIT` 验证两条现有 Gateway 路由无需 BFF 清单、已支持 HTTP 方法能按原规则通过、权限不足及目标改写失败。覆盖常见的 URL 编码业务路径和有歧义的路径分段，以及本地端点和未匹配路由的请求。验证 BFF 不进入普通 WebFlux 派发。通过现有单元测试回归原 Bearer、Query Token、API Key 与 AK/SK。
- 复跑 Gateway 单元测试、Redis 双副本验证与 HTTPS 浏览器示例，覆盖同源 CSRF、Token 边界、MFA、续期与退出。

## 实施记录

- 需求方将接入范围调整为所有现有 Gateway HTTP API 路由。以下已完成事项对应原逐路由清单方案。新范围见修订的 `spec.md` 及以上实施顺序。

- BFF 在独立安全链内、现有资源服务器认证之前投影由会话读出的 Bearer 凭据。入口已拒绝浏览器提供的显式凭据，既有内省、URL 授权和内部 JWT 过滤器可以直接复用，省去原计划对 `ResourceServerAuthorizationManager` 的修改。出站过滤器要求凭据已被替换，并校验 route ID、固定 HTTP 目标或服务发现实例。
- 示例从 Gateway Starter 的测试 classpath 启动两个网关和本地测试 IAM/API，通过独立运行的 Nginx 发布 SPA。示例配置由手动启动入口加载，已有 Alibaba 示例的默认服务发现、加密和签名配置无须调整。
- Build 阶段本地验证覆盖 Gateway 136 项单元测试、1 项双副本集成测试和变更 Java 文件 Checkstyle。Chrome 走通 HTTPS 同源登录、会话读取、MFA 补验及登出，页面未发出 Token 请求，浏览器存储为空。真实 IAM 客户端和实际业务部署仍待联调。
- 全 HTTP API 路由修订已移除 `macula.gateway.bff.routes` 和 `macula.gateway.bff.application`。服务端直接用 OAuth 客户端 ID 注册，并使用客户端 ID 和公开 Origin 派生 Redis 前缀。Gateway 路由匹配使用已验证的公开 HTTPS Origin，保留入口路径、业务方法和路由谓词。
- 修订后通过 Gateway 146 项单元测试、1 项双副本集成测试和变更 Java 文件 Checkstyle。Chrome 同一会话先访问带编码路径的订单路由，再完成用户接口 MFA。浏览器未发送 Token 请求，页面存储为空，登出后会话端点返回 401。验证使用本地 IAM 测试服务。
- 经确认，BFF 入口只识别一次请求类型，安全链及末端处理器共享该类型。会话端点与业务路由派发收敛为一个 WebHandler，移除独立的派发类。保留安全链顺序、路由目标守卫及 Redis 刷新和条件写入。
- 简化后通过 Gateway 153 项单元测试、1 项双副本集成测试和变更 Java 文件 Checkstyle。Chrome 复验登录、订单 API 返回 200、页面 Token 请求为 0，以及登出后会话端点返回 401。
- 交付审查恢复 SPA 同源入口的两个精确只读加密元数据端点，复用 `ResourceServerConfiguration.java` 中的 URL 角色豁免和拒绝响应。双副本集成测试覆盖强制加密签名路由及原 API 兼容性，示例 Nginx 同步转发两个元数据端点。
