# Plan: Gateway BFF 本地 HTTP 调试 (from spec.md 2026-12-11)
Status: accepted

## Files that change

- Boot Gateway Starter 的 `bff/BffProperties.java`、`BffAutoConfiguration.java`、`BffClientRegistration.java`、`BffRequestBoundaryFilter.java`、`BffSessionEndpoints.java`，以及 Starter README。扩展 `BffClientRegistryTest.java`、`BffAutoConfigurationTest.java`，新增 `BffLocalHttpGatewayIT.java`，复用已有的 IAM 测试服务 `BffTestAuthorizationServer.java`。
- Cloud IAM 的 `security/OAuth2ResourcePolicy.java`、`protocol/oauth2/ProtocolAwareRegisteredClientRepository.java`、`protocol/oauth2/OAuth2ClientProtocolValidator.java`、`protocol/oauth2/stepup/OAuth2MfaSubjectResolver.java` 及 `src/main/resources/application.yml`。扩展 `ProtocolAwareRegisteredClientRepositoryTest.java`，新增 `OAuth2ClientProtocolValidatorTest.java`。
- Cloud System 的 `service/iam/impl/IamApplicationPolicyValidator.java`、`src/main/resources/application.yml` 和 `AdminBffApplicationPolicyTest.java`。在现有 `macula-cloud-system-api` 新增 `dev.macula.cloud.system.api.iam.AdminBffCallbackPolicy` 及其单测，供 IAM 和 System 复用回调检查。
- Cloud Gateway 的 `src/main/resources/application.yml`、README；Cloud Admin 的 `vite.config.js`、`nginx.conf` 及 `tests/unit/iam-proxy-cookies.test.js`。Cloud 的 `deploy/.env.example`、`docker-compose.yml`、`deploy/README.md`、`deploy/init/admin-bff-client.sql.example`。

## Order of work

1. 在 Boot 启动时校验本地模式。开关默认为关闭，显式启用时限定在 local 或 docker，其他已激活部署 profile 不能同时生效。HTTP Origin 和浏览器授权端点限于回环。HTTP Token 仅允许回环或明确配置的内部 IAM 服务名，校验 host、path 和 URI 结构。保留现有 HTTPS 登记所支持的回环 HTTP OAuth 端点，同时限本地模式才允许明确配置的容器服务名。延后新增的跨字段校验至已启用的登记校验，并保留原有公开构造入口。
2. 依据配置的协议和有效端口索引登记。拒绝同一 Host authority 的歧义登记、非法 Host 及转发头替代。HTTP 登记使用独立 Cookie 名，保留 host-only、HttpOnly、SameSite 和会话期限。原 HTTPS Cookie 与 Redis 键继续可用。业务路由继续清除 Cookie，Admin 的 IAM 直连代理只传递现用的 IAM Cookie，并验证重复凭据不会因代理筛选变成可用的单值。
3. IAM 与 System 使用同一个回调校验规则，本地 HTTP 只向已启用调试的独立 Admin BFF 机密客户端开放。IAM 在原有授权端点中为受管 BFF 明确校验完整 `redirect_uri`，包含端口。Spring Authorization Server 对回环 IP 的默认校验允许改变端口，此处要求精确匹配。错端口直接拒绝且响应不能跳转到该地址。运行时发令牌与 MFA 识别共用受管客户端策略，沿用 PKCE、scope、角色和内省契约。
4. Cloud 的 local 和 docker 配置传递 `ADMIN_BFF_LOCAL_HTTP_ENABLED`，其余 profile 继续使用 HTTPS。Compose 传递同一开关给三个后端服务，在实际调试启用前核对 BIND_ADDRESS 为回环且 IAM Token 只走本地容器网络。补好 `.env.example` 的回环 Origin、浏览器授权地址和容器 Token 地址示例。SQL 模板保留默认 HTTPS，显式选择本地时允许精确的回环 HTTP Origin；版本化模板只供显式执行。
5. 运行 Gateway、Cloud 后端和代理回归，使用隔离 IAM 登记、Redis、Compose 与真实浏览器验证当前用例。保留现有工作区改动和现行凭据。

## Risks

- Spring 默认允许回环 IP 的授权回调端口变化。增加受管 Admin BFF 专属精确回调校验，且审批拒绝不能使用请求提供的错误回调地址。
- 同一主机的不同端口仍共享浏览器 Cookie 发送范围。独立调试 Cookie、Redis Origin 命名空间、代理清理和本地绑定共同限定调试作用域。
- 当前真实本机 Client ID 对应的是旧 SPA 登记。用隔离测试验证模板，真实切换需要先登记独立客户端及精确回环回调，并核对凭据。不开启当前数据库变更或镜像切换。

## Proof

- Boot 配置及集成测试覆盖默认关闭、非本地 profile、外部 HTTP、Token 目标不匹配、混用歧义入口、非默认端口及 HTTPS 回归。以 `localhost`、`127.0.0.1` 和 `[::1]` 为回环正例。
- Cloud System 和 IAM 验证受管机密客户端登记、Token 和 MFA 识别。覆盖回调的协议、主机、端口和路径错误、普通 SPA 客户端及精确回调失败响应。对三个回环主机分别验证精确端口正确和错误。
- 在隔离 IAM 和 Redis 中，用浏览器验证 `http://127.0.0.1:5900` 类回环入口，覆盖登录、业务请求、写操作 CSRF、刷新、登出，以及两个端口的 Cookie 共存和 HTTPS 会话隔离。
- 渲染 Compose 两种开关值，并对 Vite、Nginx 代理验证真实请求头仅透传 IAM 所需 Cookie。将本轮 Boot Starter 安装至临时 Maven 仓库，从该仓库构建 Cloud Gateway、IAM、System 与 Admin 候选镜像，检查 Gateway 包内 Starter。使用独立 Compose 项目名、独立 MySQL/Redis 和未占用的回环宿主端口运行本地调试。核对三个后端的开关与端口绑定，验证浏览器能经宿主端口登录，Gateway 经 `macula-cloud-iam` 交换和刷新令牌。验证 SQL 模板默认保留 HTTPS，调试显式开启后才允许回环 HTTP。完成变更文件 Checkstyle。

## 实施记录

- Gateway 的 Client Registry 按登记而非 Host 别名建立会话组件，同一入口的默认端口别名共用该组件。
- IAM 的 OAuth 持久化装配、端点集成测试和 MFA 测试补齐了共享回调策略的注入与覆盖。System 在协议定义、注册表、服务和数据适配层传递已有受管应用标识，使 IPv6 回环约束只作用于 Admin BFF 例外。
- Cloud Admin 对 IAM 直连代理采用当前 IAM Cookie 的允许列表。遇到重复 IAM Cookie 时省略该 Cookie 头，避免代理替 IAM 选择身份。正常 Gateway 路径仍传输 BFF Cookie。
- 实施期间使用本轮 Starter 构建 Cloud 四个本地候选镜像。隔离 Compose 中，浏览器通过 HTTP 完成真实 IAM 登录，访问 Admin 当前使用的 `/api/system/api/v1/sys/users/me`，完成续期及登出。IAM 发布账本记录两次签发，隔离容器、网络和卷随后已清理。

## 回环 HTTP 默认规则

用户确认移除回环 HTTP 开关与 profile 判断。浏览器的 HTTP Origin、IAM 授权入口和已登记回调只接受回环主机。Web 服务端回调继续完整匹配 URI。Compose 内部 Token 使用显式指定的服务名，该例外仅用于回环 HTTP 浏览器入口。删去共享回调策略类及部署的回环开关，回调校验归入已有的 OAuth 协议校验。验证覆盖默认启用、任意 profile 的回环地址、非回环 HTTP 拒绝和错端口拒绝。
