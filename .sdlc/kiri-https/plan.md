# Plan: 清理本地 IP 和 HTTP 兼容逻辑 (from spec.md 2026-12-24)
Status: accepted

## Files that change
- Boot Gateway 的 AddJwtGlobalFilter、BffProperties、BffClientRegistration、BffRequestBoundaryFilter、BffSessionEndpoints、BFF 测试与 IAM 夹具。Alibaba 的 GatewayConfig、application.yml、Docker 配置、app.js、crypto-demo，archetype 的 Admin、部署模板和入口配置。
- Cloud 的 Gateway、IAM 配置，Admin .env 系列、config、adminAuthorizationCode、Vite、Nginx 与入口脚本，deploy 的 Compose、.env.example、operations，TinyID Dockerfile 和 README。
- IAM 的认证配置、Cookie、重定向、Passkey、TOTP、FactorManagementGuard、enrollment、account-security.js、Dockerfile 和旧入口脚本。IAM 与 System 的 OAuth2ProtocolDefinition、Issuer 使用方、会员激活地址校验和 KongMemberProfileLookup。
- IAM docs/demos 下 Android、iOS、Java、Web、小程序网络配置与调用。以上模块对应 README、接入文档、测试和夹具随契约修改。

## Order of work
1. 收紧 Boot BFF 和 Cloud 公开端点，复用 IAM Issuer 并保留同源代理。其余独立模块并行处理。
2. 去掉本地安全例外、开发 Cookie、原生明文许可和第三方宿主机特判。保留 PKCE、CSRF、原生身份、回调精确匹配和出站私网拦截。
3. TinyID 移除宿主映射与 EXPOSE，保留内部 9082 和 Gateway /tinyid/**。Java Demo 区分测试监听和对外 HTTPS，所有客户端共享 HTTPS 入口。
4. Docker 使用截图的 macula-cloud-{admin,gateway,iam}.macula-cloud-dev.kiri.local。明确外部 HTTPS 和可信代理职责，检查登录跳转、文档和迁移清单。

## Risks
旧环境需同步更新回调、Issuer、RP 与信任链，切换前验证代理覆盖转发头。禁止伪造安全连接或关闭证书校验。回滚需配套恢复两仓版本和配置。

## Proof
通过 Maven、Vitest、示例测试和 Compose 渲染检查 HTTPS 正例、必要场景拒绝 HTTP、允许 HTTPS IP、Cookie、HTTPS 换票、登录续期登出、因子及原生和第三方契约。核对 TinyID 无发布端口。独立检查 IAM 的 HTTPS Location、Issuer、Secure Cookie 及直连伪造头拒绝，未验证前阻断切换。单列真机、真实登记及运行环境未验证项。

## 实施补充
- 按用户补充，移除 TinyID 宿主映射与 Dockerfile EXPOSE。保留服务注册、内部监听、管理健康检查与 Gateway 的 lb 路由。
- Alibaba 示例仅在 Docker 模式使用单端口，IDE 保留原证书和双端口。Consumer 的 index.html 资源改相对路径，Gateway 仅放行演示页及两个静态文件。示例反向代理继续访问 5099。
- JWT 签发保留已有 iss，缺省时取明确配置，未指定时不再自动补本机地址。部署须确认下游的签发者契约。

## 用户修订
- 本次只删除在原本要求 HTTPS 的场景为 HTTP 和回环入口新增的特殊处理。不要求 DNS 域名，不按主机类型拒绝 HTTPS，不改无关协议。
- 保留 IDE local 的回环地址。Kiri 仅限 Docker。以本次明确修订取代原规格中的域名和 IP 限制，补 HTTPS 主机名、IPv4、IPv6 和单标签回归。
- 用户确认仅 Gateway local 默认关闭 BFF。配置 HTTPS 入口及凭据后可显式开启，Docker 保留原开关行为。
- Gateway 授权、换票和内省统一由 IAM_ISSUER_URI 派生。Alibaba、Tencent 示例及 archetype 同步使用该变量。

- 用户撤回内部 TLS 部署并将 Docker 换票恢复为内网 HTTP。修复 Starter 对服务端固定 Token 地址的额外限制，支持普通 HTTP/HTTPS URI，继续要求浏览器 Origin 与授权端点 HTTPS。验证运行包实际包含当前 Starter。

- 用户要求取消额外 HTTP/HTTPS 限制。BFF 的 Origin、授权和 Token 采用显式 HTTP/HTTPS 配置，默认端口按协议规范化，Cookie 按配置 Origin 选择 Secure 与名称；新增 HTTP 登录、CSRF 及登出回归。跨仓更改范围因自动审批拦截等待明确确认。

- 用户明确确认所有环境按显式 HTTP/HTTPS 配置通信，移除新增 HTTPS-only URL 校验。保持精确回调、CSRF、出站网络保护及原生 AppLink 身份校验；移动端明文仅 Debug 开启。因子管理和 Passkey/MFA 的独立传输守卫暂保留。

- 用户已单独明确确认取消因子管理及浏览器 Passkey/MFA 的 request.isSecure() 守卫。删除守卫与无效错误提示，保留原会话、近期证据、CSRF、WebAuthn 验签及原生 AppLink/浏览器平台限制。
