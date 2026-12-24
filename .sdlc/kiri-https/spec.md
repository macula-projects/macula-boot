# Spec: 清理本地 IP 和 HTTP 兼容逻辑 (from intent.md 2026-12-24)
Status: accepted

## Source intent
[已确认范围](intent.md)，含原生端和第三方联调。

## Requirements
1. 浏览器入口、Issuer、授权、Web 和原生 OAuth 网络回调、登出及联调地址统一 HTTPS 域名，移除回环、明文和 IP 特例。保留原生应用身份校验。
2. BFF 只发 Secure Cookie。Passkey、TOTP、登录续接不再判断本地地址或推算 Docker 网关。
3. 同步清理 Admin、示例、脚手架、Android、iOS、小程序及会员激活联调配置。隔离测试可用本地传输。

## Non-goals
不改真实登记、数据、凭据或运行容器，不强改内部基础设施协议。

## Design
Boot 只接受 HTTPS 公开入口。内部 Token 仅允许 HTTPS 或显式指定的容器服务，彻底解除与浏览器协议的耦合。Cloud 使用明确的外部域名，代理须覆盖转发头。IAM 和 System 一致检查回调。保留出站私网限制，不添加 Kiri 白名单。

## Data and interfaces
删除本地调试键和开发 Cookie，更新模板和迁移说明。无表结构变更。

## Flagged concerns
- 现网切换前需同步 Issuer、回调、RP ID、代理 TLS 和证书信任，旧 Passkey 可能需重新登记。当前仅改代码，non-blocking
- Kiri 的 HTTPS 请求目前仍收到 HTTP 跳转。切换前须验证可信代理与实际跳转，blocking for rollout

## Verification strategy
按两仓 AGENTS、REVIEW 和模块规则验证正反例、代理、回调、Cookie、因子及原生和第三方契约，区分自动测试与真实环境证据。
