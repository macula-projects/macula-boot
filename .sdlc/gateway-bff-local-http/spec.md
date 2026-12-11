# Spec: Gateway BFF 本地 HTTP 调试 (from intent.md 2026-12-11)
Status: accepted

## Source intent

[已确认的本地 HTTP 调试需求](intent.md)，延续 [多 SPA BFF 设计](../gateway-multi-spa-bff/spec.md)。适用 Gateway 与 Cloud 的 AGENTS.md、REVIEW.md、Starter 配置及测试规则。授权回调保持 [RFC 9700 的精确匹配原则](https://www.rfc-editor.org/rfc/rfc9700.html#section-2.1)。

## Requirements

1. Cloud 的 local 和 docker 可显式开启本地 HTTP BFF。默认关闭。浏览器入口接受 `localhost`、`127.0.0.1` 和 IPv6 回环地址，必须匹配已登记的端口及 Origin。
2. 在本地模式下，Gateway 可用显式配置的 Compose IAM 内部地址换取和刷新 Token。浏览器授权入口和回调仍使用浏览器可访问的地址。
3. IAM 和 System 的 Admin BFF 登记校验接受本地开关下的精确回环 HTTP 回调。机密客户端、PKCE、授权码、刷新和现有管理权限照常校验。
4. 已有 HTTPS 登记、Cookie、会话和其他 API 入口继续运行。HTTP 调试和 HTTPS 的登录态分别存储。

## Non-goals

本轮范围为本地 HTTP 调试。公网 HTTP、开放重定向、复用普通 SPA 客户端或内省客户端作为 Admin BFF 客户端，均在本轮范围之外。用户的现有客户端和凭据由部署配置管理。

## Design

- Gateway 根据配置识别回环 HTTP Origin。按实际协议规范化 authority 的默认端口，保持端口级登记规则。Host 用于查找预登记入口，OAuth 回调和回跳由配置构造。继续按同一 Origin 检查 CSRF、浏览器来源和登录 state。
- 单独区分面向浏览器的授权端点与面向 Gateway 的 Token 端点。本地 HTTP 授权端点仅允许回环。HTTP Token 可使用回环或显式指定的容器内 IAM 服务主机；该主机由部署配置指定，Cloud Compose 使用 `macula-cloud-iam`。请求参数和转发头不能决定 Token 目标。
- HTTP 登记采用专用开发 Cookie 名，保留 host-only、HttpOnly、Path 及原 SameSite 约束。HTTP Cookie 使用独立命名空间，HTTPS Cookie 沿用 Secure 和现有名字。Redis 命名空间继续含完整 Origin、客户端及端口。Admin 的 IAM 直连代理过滤新旧 BFF Cookie。
- IAM 发放和 System 保存客户端时按同一规则校验回环 HTTP 回调。仅本地 profile 的显式开关打开时允许此登记。授权端点以已保存回调地址进行完整匹配。部署登记模板同步支持开发回调，保留对独立机密客户端的要求。

## Data and interfaces

- Cloud 以 `ADMIN_BFF_LOCAL_HTTP_ENABLED=false` 为默认值，将本地调试配置传到 Gateway、IAM 和 System。Gateway Starter 暴露相应开发开关以及可选的内部 IAM HTTP 主机。
- Cloud 本地 Admin 典型入口为 `http://127.0.0.1:5900`。IAM 注册的回调为 `http://127.0.0.1:5900/bff/oauth2/callback`。Docker Gateway 的内部 Token 地址示例为 `http://macula-cloud-iam:9010/oauth2/token`。
- 新开关只在本地部署的应用配置中启用。保持现有 BFF HTTP API 路径和响应格式，HTTPS 配置原样可用。

## Flagged concerns

- 明文调试入口: HTTP 模式用于本机及受控的本地容器网络。Compose 的公网绑定与此模式不兼容，切换前核对宿主端口和代理的可达范围。回归必须覆盖关闭开关和非回环 HTTP 拒绝，blocking。
- 端口间 Cookie 发送范围: 浏览器会向同一主机的其他端口发送该主机的 Cookie。开发 Cookie 与 HTTPS Cookie 使用不同名称，并由 BFF 和 Admin 代理在发往后端前清理；同一主机的其他本地服务仍属于同一调试信任范围，non-blocking。
- 旧客户端登记: 当前本机使用的客户端缺少独立 BFF 登记。验收使用隔离夹具；切换真实环境前须核对客户端、回调和 IAM Token 连通性，blocking。

## Verification strategy

- Gateway 配置测试覆盖关闭开关、非本地 profile、非回环 Origin、错误回调端口、错误内部 Token 主机，以及现有 HTTPS 登记。
- 用一个浏览器和独立 Redis 跑回环 HTTP 的登录、Token 交换、业务 API、刷新和登出，并核对 HTTP 与 HTTPS 的 Cookie 及会话隔离。复跑多 SPA HTTPS 和可信转发头测试。
- 验证 IAM、System 和登记模板接受独立 Admin BFF 的精确回环回调，拒绝未显式启用的 HTTP 回调和普通客户端。核对 Docker Compose 渲染和 Admin 代理的 Cookie 清理。
