# Spec: Gateway BFF 接入多个 SPA (from intent.md 2026-12-10)
Status: accepted

## Source intent

[已确认的多 SPA BFF 接入需求](intent.md)

适用规则包括仓库 AGENTS.md、REVIEW.md、架构规则、Starter 开发及测试规则。沿用已有 [Gateway SPA BFF 约定](../gateway-spa-bff/spec.md)中的同源、OAuth、代理和下游认证边界。

## Requirements

1. 同一 Gateway 可登记多个公开 HTTPS Origin。各 SPA 使用当前的 BFF 路径和原业务 API。相同主机名的不同端口可分别登记。
2. Gateway 为每条登记使用其 IAM 客户端和精确回调地址。登录事务、会话、CSRF 校验、刷新和登出均限于当前登记。
3. 同一浏览器可独立登录 `https://localhost:5173` 和 `https://localhost:5174`，无需 hosts。并行登录和任一侧登出均保留另一侧会话。
4. 各登记复用现有内省客户端、授权规则、MFA、保护元数据、路由边界和下游 JWT。未登记的入口访问域名继续适用既有 API 策略，访问专用 BFF 会话路径时返回 404。
5. 现有单客户端配置、Cookie 名、Redis 会话命名空间和请求契约继续可用。BFF 默认关闭。

## Non-goals

本轮集中在 Gateway Starter 的静态多 SPA 登记。动态注册、配置热更新、IAM 全局登出、按 SPA 新增业务授权层以及调整 IAM 的 scope 契约均留在本轮范围之外。

## Design

- 在现有入口 WebFilter 中，由配置好的公开 HTTPS authority 匹配请求 `Host`，包含端口。按 HTTPS 默认端口和主机名大小写归一化，禁止两条配置指向同一入口。TLS 可在可信入口代理终止，代理保留公开 `Host`。选中的登记保存在本次请求上下文，后续各阶段复用它。发往 IAM 的回调 URL 和登录后的跳转由该登记的配置构造。
- 按选中的公开 Origin 复用现有 Origin、Fetch Metadata 和 CSRF 校验。IAM 回调保留顶层导航例外，并在当前登记下核对及一次性消费登录 Cookie 和 state。会话认证从该登记加载有效 Access Token，继续交给既有 Security 和 Gateway 过滤链。
- 多登记模式为每条登记生成两个稳定 Cookie 名，例如 `__Host-macula-bff-admin-login` 和 `__Host-macula-bff-admin-session`。采用现有安全属性，登录 Cookie 使用 SameSite=Lax，会话 Cookie 使用 SameSite=Strict。认证、回调清理和退出只操作当前登记对应的 Cookie。代理业务请求时沿用现有 Cookie 与凭据清理规则。
- 各登记复用 Redis 中按公开 Origin 和 OAuth 客户端划分的命名空间。登录事务、刷新租约、会话 TTL 和登出保持现有原子操作。在命中当前登记后，缺少有效会话或发生认证失败时按现有状态码结束请求。

## Data and interfaces

- 新增 `macula.gateway.bff.clients.<登记名>.origin` 和 `macula.gateway.bff.clients.<登记名>.oauth.*`。登记名使用固定的小写字母、数字和连字符，并用于稳定的 Cookie 名。既有 `enabled`、空闲和绝对会话超时由各登记共用。
- 现有 `macula.gateway.bff.origin` 和 `macula.gateway.bff.oauth.*` 组成单客户端兼容入口。启用状态下只能选择一种配置方式。两种方式混配、登记为空、Origin 重复或缺少必填项均在启动时报错。
- 保持 `/bff/login`、`/bff/oauth2/callback`、`/bff/session`、`/bff/logout` 和现有 API 的请求及响应格式。IAM 各客户端分别登记带主机名与端口的精确授权回调。

## Flagged concerns

- 同主机端口共享 Cookie 传输: 独立 Cookie 名和 Redis 命名空间能避免端口间覆盖及会话串用。同一主机的服务仍会收到匹配该主机的 Cookie，因此不同端口适合作为本地功能验证。需要浏览器主机级隔离的部署使用不同主机名，non-blocking。
- 公共 Host 与代理: 入口重写 Host 或丢失非默认端口会导致登记无法匹配。选择依据为配置与入口校验后的 Host，公开回调地址不能由转发头动态改写。实现需验证代理路径和未登记入口的行为，blocking。
- 切换已有单客户端部署: 继续使用旧配置时原 Cookie 和会话可用。切换到多登记时使用新 Cookie 名，既有用户需重新登录一次。启用新 SPA 前应完成 Gateway 副本配置切换，non-blocking。

## Verification strategy

- 验证 BFF 关闭、旧配置启用、多登记启用、无登记、混配及重复 Origin。覆盖同一主机不同端口、默认端口归一化、误用转发头和未登记的 Host。
- 在独立测试 IAM 和 Redis 下，以一个浏览器访问两个 HTTPS localhost 端口，覆盖并行登录、分别回调、会话读取、写请求、刷新及登出。校验 IAM 收到各自的客户端身份和回调地址。核对同一主机上的两组 Cookie 均保留。
- 验证交换 Cookie 值、回调 state 或 CSRF 值时另一侧拒绝，且失败不会建立或删除另一侧会话。保留并运行既有单登记、普通 Bearer 请求、URL 授权、MFA、保护元数据和出站边界回归。
- 更新 Gateway Starter README，给出单客户端兼容和两个 localhost HTTPS Origin 的配置示例。
