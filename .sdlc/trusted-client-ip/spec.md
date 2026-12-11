# Spec: 统一 Gateway 的标准转发头

Status: accepted

## Source intent

[已确认的需求](intent.md)要求为普通 API 与 BFF 提供统一的客户端地址。用户澄清由 Gateway 处理并转发标准 `X-Forwarded-*` 头，下游使用 Spring 的 `server.forward-headers-strategy: framework` 读取。

## Requirements

1. 普通 API、匿名 HTTP 路由和 BFF 共用 Gateway 的标准转发头策略。Gateway 以底层连接地址判断直接对端，仅从明确配置的入口代理解析外部转发信息。
2. Gateway 向后端发送经过校验的 `X-Forwarded-For`，并按有效的外部请求地址与路由信息处理 `X-Forwarded-Host`、`X-Forwarded-Proto`、`X-Forwarded-Port`、`X-Forwarded-Prefix`。调用方自带的原始 `Forwarded` 及 `X-Forwarded-*` 在向后端发送前清理，避免覆盖 Gateway 解析结果。缺少可信来源时按 Gateway 可验证的信息回退或省略。
3. System 通过 `server.forward-headers-strategy: framework` 启用 Spring 的标准处理。业务从 `request.getRemoteAddr()` 取客户端地址，其他请求 URL 属性沿用 Spring 的标准解析。移除尚未发布的专用 IP 头、后端 CIDR 配置和 Web Starter 解析器。

## Non-goals

Gateway 本身保持底层连接地址及既有 IP 白名单、API Key、HMAC、BFF 认证和 JWT 链路。地址投影仅用于 Gateway 到后端的 HTTP 转发。IAM 通过独立入口自行处理转发头，Admin 的 `/iam/**` 直连代理沿用原路径。正式环境网络调整及发布单独执行。

## Design

- Gateway 在 BFF 清理请求头前从原生连接捕获地址，按可信入口代理规则解析地址和外部请求信息。在实际 HTTP 出站阶段统一重建标准头。BFF 继续清理原始转发头，普通 API 经过同一个出站处理点。
- Gateway 对转发头先清理再设置，保证只有一组受控结果。核对 Spring Cloud Gateway 内置的转发头过滤顺序和追加行为，避免重复写入或让请求携带的 `Forwarded` 优先于生成的 `X-Forwarded-For`。协议和端口只接受合法值，路由前缀按 Gateway 已应用的路径改写派生。
- Servlet 使用 Spring 自带的转发头适配。Gateway 后端端口应由网络或部署入口限制，确保需要从标准头读取来源的服务仅接收受信链路发出的请求。可信入口代理的 IP/CIDR 只在 Gateway 配置。
- Cloud System 的人机配置测试直接调用 `HttpServletRequest.getRemoteAddr()`。删除原先的专用 Boot Web API 和 Cloud 配置，更新样例与迁移说明。

## Data and interfaces

- 保留 Gateway 的入口信任配置。Gateway 本身显式使用 `server.forward-headers-strategy: none`，后端使用 Spring 的 `framework`。标准头格式与 Spring Framework 一致。
- 后端 `getRemoteAddr()` 表示适配后的客户端地址。既有 Gateway 层的准入代码继续使用 Gateway 实际连接对端。

## Flagged concerns

- 后端直连: Spring 的 `framework` 模式会消费收到的转发头。上线前须确认后端入口只能由受信链路访问。Docker 未发布宿主端口仅约束宿主入口，共享网段上的可达性也要核对，blocking
- 外部 URL: `Host`、`Proto`、`Port` 和 `Prefix` 会影响生成链接与重定向。需验证 TLS 终止、默认端口、StripPrefix 和伪造值，blocking
- 滚动升级: 先确认所有发往启用后端的 Gateway 实例都会清理外部转发头，再启用 `framework`。降级 Gateway 之前先撤销对应下游来源信任或关闭其转发头适配，blocking

## Verification strategy

- 使用真实 HTTPS 代理、Gateway 和开启 `framework` 的 Tomcat。比较普通 Bearer、匿名和 BFF 业务看到的 `getRemoteAddr()`、scheme、host、port 和路径前缀。
- 覆盖直连 Gateway、单级和多级可信代理、IPv4 与 IPv6、伪造或重复的 `Forwarded` 和 `X-Forwarded-*`、代理不可验证时的处理，以及 Gateway 没有向上游转发未经处理的值。
- 回归 System 人机配置测试、应用 IP 白名单、BFF 同源边界及授权链，并验证旧自定义头和 Web Starter IP 解析器不再被调用。
