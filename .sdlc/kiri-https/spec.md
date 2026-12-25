# Spec: 清理本地 IP 和 HTTP 兼容逻辑 (from intent.md 2026-12-24)
Status: accepted

## Source intent
[已确认范围](intent.md)，含原生端和第三方联调。

## Requirements
1. 所有环境的普通 Origin、授权、Token、OAuth 回调及联调地址按显式 HTTP/HTTPS 配置通信，不增加域名、DNS 或回环地址特例。保留精确回调与原生应用身份校验。
2. BFF Cookie 的 Secure 与名称由配置 Origin 决定，HTTP/HTTPS 都可调试。登录续接不按本地地址或 Docker 网关推算入口。用户已单独确认取消因子管理和浏览器 Passkey/MFA 的服务端传输守卫，原会话与身份复核继续保留。
3. 同步清理 Admin、示例、脚手架、Android、iOS、小程序及会员激活联调配置。隔离测试可用本地传输。

## Non-goals
不改真实登记、数据、凭据或运行容器，不强改内部基础设施协议。

## Design
Boot 按显式 HTTP/HTTPS 公开入口工作。浏览器授权按配置的 HTTP/HTTPS Issuer 工作。Docker 换票与内省通过受控容器网络访问 IAM，Token 地址接受普通 HTTP/HTTPS URI，不维护本地主机白名单。Cloud Docker 使用 Kiri 入口，IDE local 保留回环地址并默认关闭 BFF，可配置入口和凭据后显式开启，代理须覆盖转发头。IAM 和 System 一致检查回调。保留出站私网限制，不添加 Kiri 白名单。

## Data and interfaces
删除本地调试键和开发 Cookie，更新模板和迁移说明。无表结构变更。

## Flagged concerns
- 现网切换前需同步 Issuer、回调、RP ID、代理 TLS 和证书信任，旧 Passkey 可能需重新登记。当前仅改代码，non-blocking
- Kiri 的 HTTPS 请求目前仍收到 HTTP 跳转。切换前须验证可信代理与实际跳转，blocking for rollout

## Verification strategy
按两仓 AGENTS、REVIEW 和模块规则验证正反例、代理、回调、Cookie、因子及原生和第三方契约，区分自动测试与真实环境证据。

## 最新用户修订
所有环境的普通 HTTP/HTTPS 地址均由配置选择，不新增 HTTPS-only 或主机类型例外。Cookie 与登记 Origin 一致。保留精确回调、身份与 CSRF 校验、出站网络保护和原生 AppLink 契约。因子管理和浏览器 Passkey/MFA 传输守卫已获用户单独授权取消。

用户已明确确认所有环境由配置选择 HTTP/HTTPS，普通 OAuth 回调、Origin、Admin 与联调 Demo 不使用 HTTPS-only 业务限制。原生 Debug 支持明文网络，Release 与 AppLink 身份约束保留。
