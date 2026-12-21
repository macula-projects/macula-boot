# Spec: 5.x Gateway BFF 可选 PKCE (from intent.md 2026-12-21)
Status: accepted

## Source intent
[兼容旧 OAuth 服务](intent.md)。依据用户确认的按客户端显式关闭方案、5.x 的 Java 8 / Boot 2.7 接口和仓库 Starter、测试规则。

## Requirements
1. 单入口 `macula.gateway.bff.oauth.pkce-enabled` 和多入口 `macula.gateway.bff.clients.<name>.oauth.pkce-enabled` 均默认开启。保留现有 OAuth 构造方法。
2. 开启时沿用 S256。显式关闭时不生成 verifier，授权请求省略两个 challenge 参数，换码表单省略 verifier。
3. 两种模式都保留机密客户端认证、固定回调、临时 Cookie、一次性 state 和会话隔离。失败不切换模式或重试换码。

## Non-goals
不改变主线、前端接口、令牌刷新、内省、CSRF、授权及下游 JWT。无自动探测、plain 模式或公共客户端支持。

## Design
由当前登记决定是否生成 verifier。授权和换码共用登录事务构建请求，回调在换码前核对事务与登记一致。继续使用 Spring Security 的授权码客户端。

## Data and interfaces
新增可选布尔配置。沿用 Redis 登录事务的 state、verifier 字段及 5 分钟有效期，兼容模式下 verifier 可空。已登录的会话结构不变。

## Flagged concerns
- 关闭 PKCE 会失去对授权码注入的防护，只有配置者可为旧服务显式关闭，non-blocking
- 不同副本的配置不一致可能使登录中断，拒绝不匹配的回调并提示重新登录，non-blocking

## Verification strategy
以 Spring 属性绑定测试验证默认值和覆盖。用隔离 Redis、真实 Gateway 与本地 OAuth 模拟端点检查两种模式的实际参数、失败处理、跨实例和跨 SPA 行为。
