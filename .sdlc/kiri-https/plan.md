# Plan: 清理本地 IP 和 HTTP 兼容逻辑 (from spec.md 2026-12-24)
Status: accepted

## Files that change
- Boot Gateway 的 AddJwtGlobalFilter、BffProperties、BffClientRegistration、BffRequestBoundaryFilter、BffSessionEndpoints、BFF 测试与 IAM 夹具。Alibaba 的 GatewayConfig、application.yml、Docker 配置、app.js、crypto-demo，archetype 的 Admin、部署模板和入口配置。
- Cloud 的 Gateway、IAM 配置，Admin .env 系列、config、adminAuthorizationCode、Vite、Nginx 与入口脚本，deploy 的 Compose、.env.example、operations，TinyID Dockerfile 和 README。
- IAM 的认证配置、Cookie、重定向、Passkey、TOTP、FactorManagementGuard、enrollment、account-security.js、Dockerfile 和旧入口脚本。IAM 与 System 的 OAuth2ProtocolDefinition、Issuer 使用方、会员激活地址校验和 KongMemberProfileLookup。
- IAM docs/demos 下 Android、iOS、Java、Web、小程序网络配置与调用。以上模块对应 README、接入文档、测试和夹具随契约修改。

## Order of work
1. 收紧 Boot BFF 和 Cloud 公开端点，保留明确指定的内部 Token 服务及同源代理。其余独立模块并行处理。
2. 去掉本地安全例外、开发 Cookie、原生明文许可和第三方宿主机特判。保留 PKCE、CSRF、原生身份、回调精确匹配和出站私网拦截。
3. TinyID 移除宿主映射与 EXPOSE，保留内部 9082 和 Gateway /tinyid/**。Java Demo 区分测试监听和对外 HTTPS，所有客户端共享 HTTPS 入口。
4. 本地使用截图的 macula-cloud-{admin,gateway,iam}.macula-cloud-dev.kiri.local。明确外部 HTTPS 和可信代理职责，检查登录跳转、文档和迁移清单。

## Risks
旧环境需同步更新回调、Issuer、RP 与信任链，切换前验证代理覆盖转发头。禁止伪造安全连接或关闭证书校验。回滚需配套恢复两仓版本和配置。

## Proof
通过 Maven、Vitest、示例测试和 Compose 渲染检查 HTTPS 正例、HTTP/IP 拒绝、Cookie、内部换票、登录续期登出、因子及原生和第三方契约。核对 TinyID 无发布端口。独立检查 IAM 的 HTTPS Location、Issuer、Secure Cookie 及直连伪造头拒绝，未验证前阻断切换。单列真机、真实登记及运行环境未验证项。
