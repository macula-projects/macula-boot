# Spec: Gateway SPA BFF（来自 intent.md，2026-12-09）
Status: accepted

## Source intent

[已确认的 Gateway SPA BFF 需求](intent.md)

设计遵循仓库 AGENTS.md、REVIEW.md、Starter 开发规则和现有 Gateway 的认证、URL 授权、内部 JWT 及敏感接口 MFA 契约。OAuth 浏览器会话参考 [RFC 10017](https://www.rfc-editor.org/rfc/rfc10017.html#section-6.1)。

## Requirements

1. SPA 和 Gateway 独立发布。浏览器从同一 HTTPS Origin 加载 SPA、完成 BFF 回调并访问现有 Gateway HTTP API。
2. 浏览器使用会话 Cookie 请求业务 API。OAuth Access Token、Refresh Token 和客户端秘密仅在服务端处理。
3. 同一用户经 BFF 和原 API 入口调用同一业务路径时，使用相同的 URL 角色规则、业务租户、敏感接口 MFA、Gateway 路由及下游内部 JWT 契约。
4. BFF 默认关闭。启用时配置明确的 SPA Origin 和 IAM 客户端注册。该 Origin 上所有现有 Gateway HTTP API 路由支持 BFF 会话认证，复用原路由谓词、过滤器和目标配置。接入方无需配置单独的 `macula.gateway.bff.routes` 清单或逐条选入。原 Bearer、Query Token、API Key 和 AK/SK 入口继续兼容。
5. Gateway 多副本共享会话。过期、撤销、登出、存储不可用及 IAM 不可用均按既有信任边界处理，失败请求不得绕过认证或代理到下游。
6. 直接使用 `oauth.client-id` 作为 OAuth 客户端注册标识，取消 `macula.gateway.bff.application`。Redis 命名空间由 `oauth.client-id` 和公开 Origin 确定，共享配置的副本可以访问同一会话，不同 Origin 的会话独立。

## Non-goals

首期范围为 SPA 会话和现有 HTTP API 代理，覆盖 HTTP、HTTPS 及解析为 HTTP 或 HTTPS 的服务发现路由。页面数据编排、动态注册多个 SPA、WebSocket、Gateway 本地管理端点及 IAM 全局登出属于独立接入事项。

## Design

- 公共入口按路径把 SPA 静态内容转到独立发布的站点，把 BFF 端点和 API 请求转到 Gateway。业务路径原样进入既有 Gateway 路由解析，授权和敏感场景按原入口路径匹配。使用配置的公开 Origin 构造回调及跳转地址，仅接受可信入口传递的代理信息。其余 Host 和路径遵循各自的入口策略。
- Gateway 通过独立的 WebFlux 安全链接收 SPA 会话，使用 IAM confidential client、授权码、PKCE S256 及一次性 state。登录事务与发起浏览器绑定，回调成功后生成新会话标识。应用会话 Cookie 使用 host-only、Secure、HttpOnly 和 SameSite=Strict。跨站顶层 GET 回调使用短期 SameSite=Lax 登录事务 Cookie，成功或失败后清除。成功回跳到配置中的同源 SPA 地址。
- 对 BFF API，在 URL 授权前读取会话 Access Token，以现有 Opaque Token 内省建立 `BearerTokenAuthentication`。URL 授权管理器对已核验的 BFF 用户复用现有 Bearer 角色判定。现有 MFA 过滤器和内部 JWT 过滤器消费同一可信身份。BFF 入口拒绝浏览器附带的 Bearer、Query Token、API Key 和 AK/SK 凭据，剥离转发中的 BFF Cookie 和内部身份头，由现有过滤器生成下游凭据。
- BFF 保留自己的会话端点。为兼容既有前端加密和签名，`GET /gateway/protect/key` 与 `GET /gateway/protect/urls` 通过同源校验后交给原只读元数据过滤器。其他 SPA API 请求只交给 Gateway 路由映射，隔离其余网关前置端点。未命中 Gateway 路由的请求返回 404。实际 HTTP 目的地在转发前校验，服务发现路由核对所选实例。
- BFF 会话认证成功后，匹配原有 `ignore-urls` 的请求沿用现有 URL 角色豁免规则。角色授权拒绝沿用原 HTTP 状态及业务错误体。
- 会话、授权事务和 OAuth 凭据按 OAuth 客户端、公开 Origin 和会话隔离，并设置空闲与绝对有效期。Access Token 过期前按需刷新，同一会话的并发请求共享一次刷新结果。刷新写回校验会话版本，避免覆盖新 Token 或恢复已登出的会话。刷新凭据失效时清理会话并返回 401，依赖暂时不可用时返回 503。Access Token 内省缓存和 IAM 撤销机制沿用现有契约。会话读取和刷新不得阻塞 WebFlux 事件线程。
- 会话接口禁用缓存。写操作和登出要求会话绑定的 CSRF 请求头，BFF 不开放跨域凭据请求。业务 API 返回现有 MFA 挑战和重试语义，SPA 继续提交现有挑战/证明字段。Access Token 换代后如需重新挑战，沿用现有 MFA 响应契约。

## Data and interfaces

| 入口 | 行为 |
| --- | --- |
| `GET /bff/login` | 浏览器导航，启动 IAM 授权 |
| `GET /bff/oauth2/callback` | 校验登录事务、后端换 Token，随后跳转 SPA |
| `GET /bff/session` | 返回最小用户及会话状态和 CSRF 值，未登录返回 401 |
| `POST /bff/logout` | 校验 CSRF，使 BFF 会话及关联服务端凭据失效，清除 Cookie |
| 任一现有 Gateway HTTP API 路由 | 缺失会话返回 401。完成会话认证后沿用现有 API 请求、响应及鉴权语义 |

## Flagged concerns

- 首个验收对象。建议先用独立发布的示例 SPA 调用一条现有受保护 API，并加入敏感操作用例。需求方可指定真实 SPA。非阻塞，示例即可开展验证。
- 登出联动。建议第一版结束当前 BFF 会话，IAM 单点登录会话由 IAM 按自身策略管理。若要求全局退出，需确认 IAM 登出端点、回跳和撤销契约。非阻塞，当前范围可以独立交付，建议由需求方确认。
- IAM 客户端契约。真实部署前必须验证专用客户端的回调、PKCE、刷新和内省均符合规格，并确认服务端秘密注入。阻塞真实 IAM 联调验收，仓库内可用测试授权服务器先行验证。
- 路由与本地端点隔离。多个现有 API 路由自动接受同一套 BFF 会话，SPA 可尝试调用其现有方法。业务访问权限继续由 URL 角色、租户和 MFA 决定。须验证无路由匹配的请求及前置端点均无法借助会话访问网关本地处理器。该项阻塞实施验收。

## Verification strategy

- 通过浏览器和真实网关跑登录、当前会话、业务 API、续期、MFA 补验和登出。检查响应、URL、浏览器存储和下游请求，核对 OAuth 凭据只存在于预期的服务端交互。
- 对比 BFF 与显式 Bearer 请求的允许和拒绝结果、业务租户、敏感场景及下游 JWT。验证原 Bearer、Query Token、API Key 与 AK/SK 行为。
- 在两个不同现有路由及不同 HTTP 方法验证会话都可使用，并覆盖 URL 角色拒绝、实际出站目标变更拒绝、无路由匹配以及本地端点隔离。验证同源和跨源写请求、回调 state 失配和重复提交、无效会话。运行双副本交替回调、并发刷新和登出后旧会话重放，覆盖 Redis 与 IAM 故障。
- 验证 Starter 缺省禁用、启用及依赖装配，更新 Gateway README 中的同源发布拓扑和接入步骤。
