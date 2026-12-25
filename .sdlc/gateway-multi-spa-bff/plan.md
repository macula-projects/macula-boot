# Plan: Gateway BFF 接入多个 SPA (from spec.md 2026-12-10)

Status: accepted

## Files that change

- Gateway Starter `src/main/java/dev/macula/boot/starter/cloud/gateway/bff/` 中的 `BffProperties.java`、`BffAutoConfiguration.java`、`BffRequestBoundaryFilter.java`、`BffSecurityConfiguration.java`、`BffSessionAuthenticationConverter.java`、`BffSessionEndpoints.java`。新增 `BffClientRegistration.java` 和 `BffClientRegistry.java` 管理单条登记和服务端会话组件。
- Gateway Starter `config/GatewayAutoConfiguration.java` 与 `filter/ForwardedHeadersWebFilter.java`，复用所有已启用 BFF 登记的公开 Origin。
- Gateway Starter `src/test/java/dev/macula/boot/starter/cloud/gateway/bff/` 新增 `BffClientRegistryTest.java` 和 `BffMultiSpaGatewayIT.java`，扩展已有的 `BffAutoConfigurationTest.java` 和 `BffTestAuthorizationServer.java`。保留原装配断言、客户端 IP 验证及单客户端测试入口。扩展 `filter/ForwardedHeadersTest.java` 验证第二登记的转发信息。
- Gateway Starter `README.md` 的 BFF 配置及本地验证部分。

## Order of work

1. 扩展 `BffProperties`，保留现有五参数构造器及访问器。绑定新的 `clients` Map，校验配置完整性、Cookie 安全的稳定登记名、新旧配置互斥和归一化 authority 唯一性。多登记统一主机名大小写和 HTTPS 默认端口，将同一规范化 Origin 用于匹配、浏览器 Origin 比对、固定回调及回跳。拒绝缺失、重复或含无效端口、路径、查询、用户信息的入口配置。旧配置继续使用原始公开 Origin、Cookie 名和 Redis 命名空间。
2. 将每条登记的确定参数交给既有 `BffOAuth2LoginHandlers`、`RedisBffSessionRepository` 和 `BffSessionService`，在启动时装配并复用。单登记继续保留现有可覆盖 Bean 和 `BffRequestBoundaryFilter` 构造入口。多登记在各自作用域初始化 OAuth 和会话组件。复用现有 Spring Boot、WebFlux、Redisson 及 Spring Security 依赖与自动配置入口。
3. 在入口 WebFilter 中用请求原始 `Host`（含端口）识别多登记。TLS 终止仍依据配置的公开 HTTPS Origin。拒绝不明确的 Host，从配置确定同源校验、授权回调与回跳地址。把选中的登记与请求类型写入 exchange，安全链匹配、会话凭据转换、BFF 端点和路由查找都沿用该登记。未登记 Host 的 BFF 专用端点按现有行为返回 404，普通 API 入口保持原路径。启用标准转发头处理时，将所有已验证的 BFF Origin 纳入现有公开入口集合，继续校验直接对端并保留现有兼容构造入口。
4. 为每条多登记启用独立登录、会话 Cookie 名。登录、回调、会话、刷新与登出只读写当前登记的 Cookie 和存储。延用 CSRF、OAuth 内省、URL 角色授权、保护元数据、MFA、出站目的地与内部 JWT 流程。业务请求继续清除整个 Cookie 头，避免向目标服务传递同一主机的其他 SPA Cookie。
5. 在现有测试旁建立两个本地 HTTPS 入口的跨登记回归，保留正在工作的转发头改动。README 给出旧配置保留、双端口代理保留公开 Host 和 IAM 精确回调、切换多登记需重新登录的说明。

## Risks

- 入口选择取决于可信代理保留公开 Host 和端口。以配置生成回调地址，单独验证调用者附带的 `Forwarded` 或 `X-Forwarded-Host` 不会选择其他登记。与已有转发头处理同时启用时也要检验顺序。
- 同主机不同端口的 Cookie 会被浏览器一并发送。使用稳定且互不碰撞的 Cookie 名，Redis 仍按 Origin 与 OAuth 客户端隔离。不同端口用于本地验证会话并行，生产需要主机级隔离时使用独立域名。
- 旧配置持续使用时原有会话可以读取。从旧配置切换到多登记会要求用户登录一次。回退可恢复旧配置的兼容入口，多登记副本需统一配置后再开放第二个 SPA。

## Proof

- 单测覆盖绑定、默认关闭、旧构造器、启用无配置、混用、重复入口、无效端口及 Cookie 名碰撞。自动配置测试验证单登记覆盖扩展点与多登记装配。配置大写主机和显式默认端口后，以浏览器 Origin 形式验证同源访问和固定回调。可信代理转发第二登记时验证正确的公开协议、主机、端口及路径前缀，覆盖伪造转发头无法改变登记。
- 用测试 IAM 与独立 Redis 执行 `BffMultiSpaGatewayIT`。两个入口并行登录和回调，断言不同客户端与完整回调地址。交换 Cookie、state 或 CSRF 时只能在各自登记使用。验证各自刷新、端口隔离、独立登出、未登记 Host、转发头和缺少会话。
- 用一个真实浏览器会话访问两个 HTTPS localhost 端口演示两组 Cookie 并存、分别调用 API 和登出，使用现有本地浏览器工具和临时 HTTPS 入口，记录实际结果。
- 运行 Gateway Starter Maven 单测、相关集成测试及变更文件 Checkstyle。旧单登记、显式 Bearer、URL 角色、保护元数据、MFA、出站路由边界和已有转发头回归一起执行。

## 实施记录

- 按用户补充要求，Cloud Gateway 的 `macula-cloud-gateway/src/main/resources/application.yml` 直接使用 `clients.admin`，删除旧的顶层 `origin` 和 `oauth`。保存原开关与环境变量，Portal 保留为可选登记示例。已用本轮 Starter 验证 Admin 单登记和启用 Portal 后的双登记属性绑定。
- 按 Cloud 的 `local`、`docker` profile 整理 BFF 和标准转发头。IDE 模式默认使用现有 Vite 端口和本机 IAM；容器模式覆盖继承的回环地址，保留外部 Origin、IAM 端点和可信代理的环境变量。使用 Spring Config Data 验证 profile 继承、覆盖及 BFF 绑定。
- 按用户要求将 Cloud Gateway 的标准转发头处理改为默认启用。同步 Spring、Compose、环境变量样例和文档，验证 Compose 默认值及显式关闭。
