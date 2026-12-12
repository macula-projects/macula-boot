# Spec: 5.x Gateway 加解密与签名演示 (from intent.md 2026-12-12)
Status: accepted

## Source intent

[已确认的迁移意图](intent.md)。

## Requirements

1. Gateway 在现有端口提供同源页面 `/crypto-demo/index.html`，页面和依赖随示例一起打包，无需前端构建或运行时 CDN。
2. 页面从现有公钥接口获取公钥，再解密保护清单。GET `/echo/{name}` 和 POST `/user` 演示请求加密、签名和响应解密，并显示协议过程。GET 保留 URL 中的路径变量，POST 沿用 Bearer Token 认证。
3. GET `/plain` 接收 `str`，返回统一 Result 中的 `Plain <str>`，用于对照普通请求。
4. 示例配置对 echo 和 user 强制加密与验签，保护清单默认要求加密；页面、echo 和 plain 可匿名访问，user 保持认证要求。

## Non-goals

范围限于 `macula-example-gateway` 和 `macula-example-consumer` 的示例，以及对应说明和验证。Gateway Starter、BFF、服务发现和部署配置沿用 5.x 基线。

## Design

迁移 main `dee06128` 的页面、Axios 拦截器、SM2/SM4 协议代码与随附许可证。浏览器复用 Demo 页面生命周期内的会话密钥，OAuth Token 来自页面输入，仅用于请求，展示内容隐藏完整 Token 和密钥。

在示例 Gateway 的 `application.yml` 设置 `macula.gateway` 的保护清单、强制开关及匿名规则。清单按 `StripPrefix` 执行前的 `/consumer/api/v1/consumer/echo/*` 和 `/consumer/api/v1/consumer/user` 匹配。保留原有匿名路径、OAuth 配置和 HTTP 8000／HTTPS 8443 入口。

## Data and interfaces

复用 `GET /gateway/protect/key` 和 `GET /gateway/protect/urls`，以及现有 SM2 封装、SM4 密文和 SHA-256 签名格式。Consumer 新增 `GET /api/v1/consumer/plain?str=...`，从 Gateway 通过 `/consumer/api/v1/consumer/plain` 访问，该请求由 Consumer 直接响应。现有 echo 与 user 继续调用 Provider。

## Flagged concerns

- Nacos 配置覆盖：实际生效的保护路径可能与本地 YAML 不同，说明中记录核对入口，页面沿用清单校验，non-blocking。
- 真实服务联调：echo 和 user 依赖示例 Provider，user 还需要有效 OAuth Token，自动化可先验证实际 Gateway 过滤链和浏览器端协议，non-blocking。

## Verification strategy

复用并适配 main 的 Node 测试和 Gateway HTTP 互通测试，按 Java 8 校验示例构建。验证加密清单、GET／POST 双向加解密、验签、缺少签名和普通请求，检查打包后的静态文件与配置。真实环境验证记录实际启动的服务和覆盖的用例。

设计依据为当前 SDLC 阶段规则、5.x Gateway Starter 文档和 main 示例契约。当前 5.x 工作区未发现独立的仓库或组织评审策略文件。
