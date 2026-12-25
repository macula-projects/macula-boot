# Gateway SPA BFF 验证

## 交付审查修订复验

2026-12-10。按下文同一独立 Redis 和临时副本方式重跑全仓 `mvn -o -fae --batch-mode verify`。54 个模块成功，报告汇总 662 项，其中通过 659 项，失败与错误均为 0。Kafka、RocketMQ 和 TinyID 仍各有 1 项既有环境跳过。

```text
Tests run: 156, Failures: 0, Errors: 0, Skipped: 0
Tests run: 1, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 4.308 s -- in dev.macula.boot.starter.cloud.gateway.bff.BffGatewayIT
BUILD SUCCESS
```

新增验证从同一实例获取公钥与保护规则，对强制加密签名 API 进行 SM2 密钥包装和 SHA-256 签名，接收并解密 SM4 响应。确认两个既有 URL 授权豁免入口得到相同的业务结果，并校验 BFF 角色授权拒绝的 401 业务码。现有保护配置过滤器 7 项测试通过。

```text
HTTPS SPA metadata key: 200
HTTPS SPA metadata urls: 200
Cross-Origin metadata: 403
You have 0 Checkstyle violations.
```

## Maven 与代码检查

在与工作区代码一致的临时副本运行全仓验证。默认 Redis 端口 6379 已被占用，副本内的 Redis 测试资源地址改为本次独立回环 Redis 16391，工作区的测试配置保持原样。BFF、MFA 缓存和 Token 撤销回调集成测试显式指向该实例。

```sh
MACULA_BFF_REDIS_PORT=16391 IAM_CALLBACK_REDIS_IT_PORT=16391 mvn -o -fae --batch-mode verify
```

```text
Tests run: 153, Failures: 0, Errors: 0, Skipped: 0
Tests run: 7, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.023 s -- in dev.macula.boot.starter.cloud.gateway.filter.ProtectUrlsEndpointFilterTest
Tests run: 1, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 4.205 s -- in dev.macula.boot.starter.cloud.gateway.bff.BffGatewayIT
BUILD SUCCESS
```

Maven 退出码为 0，54 个 reactor 模块成功。按新生成的 Surefire 和 Failsafe 报告汇总 659 项，其中通过 656 项，失败与错误均为 0。Kafka、RocketMQ 和 TinyID 各有 1 项既有外部服务条件跳过，与 BFF 相关的集成测试均执行。

`mvn -o -N org.apache.maven.plugins:maven-checkstyle-plugin:3.6.0:check -Dcheckstyle.source.root=<本次变更 Java 文件目录>` 输出 `You have 0 Checkstyle violations.` 和 `BUILD SUCCESS`。工作区差异空白检查通过。

## BFF 验收证据

| 验证项 | 结果 |
| --- | --- |
| 自动配置及同源入口 | 默认禁用、缺少可选依赖、用户 Bean 覆盖、会话端点方法、跨源请求和显式凭据拒绝均通过。BFF 入口保留现有 API 与本地端点区分。 |
| 双副本及现有 API 流程 | 回调跨实例、同会话并发只刷新一次、登录事务不可重复消费、不同客户端或 Origin 会话隔离、登出后的旧刷新结果被拒绝。两个既有 API 路由共享会话，编码业务路径和同源写请求通过。无角色和无路由的请求被拒绝。验证内部 JWT、租户、MFA 及去除下游 Cookie 和补验头。 |
| 路由、传统认证与依赖故障 | 出站目标改写拒绝测试覆盖固定目标及解析后的负载均衡实例。Bearer、Query Token、API Key 与 AK/SK 回归通过。测试 IAM 内省返回 503 时，Gateway 返回 503。独立 Redis 故障实测如下。 |
| 浏览器 | 隔离 Chrome 使用 Nginx HTTPS 同源入口、独立 SPA 和两个网关副本。订单接口返回 200，用户接口补验前返回 403、提交 TOTP 后返回 200。浏览器 Token 请求为 0，浏览器存储条目为 0，登出后会话端点返回 401。 |

Chrome 实测输出。

```text
{"order":200,"user":[403,200],"tokenRequests":0,"storageItems":0}
401
```

在已有登录会话时停止本次独立 Redis，实测输出。

```text
Session with Redis available: HTTP 200
Session after isolated Redis shutdown: HTTP 503
```

以下为交付审查前的端点对照记录。该行为因既有浏览器加密协议依赖两个只读端点而在交付审查中修订。

```text
spa.example /gateway/protect/key -> 404
spa.example /gateway/protect/urls -> 404
legacy.example /gateway/protect/key -> 200
legacy.example /gateway/protect/urls -> 200
```

## 配置与环境

本次没有变更 AGENTS.md、CLAUDE.md、技能、Hook、REVIEW.md 或评审代理，无适用的配置 eval。浏览器和双副本验证使用本地测试授权服务器。真实 Macula IAM 专用客户端、生产路由和实际下游需在部署环境联调。
