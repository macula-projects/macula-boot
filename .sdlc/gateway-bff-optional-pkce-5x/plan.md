# Plan: 5.x Gateway BFF 可选 PKCE (from spec.md 2026-12-21)
Status: accepted

已确认的实施范围限于 5.x Gateway BFF 的客户端配置、登录事务和 OAuth 请求构建。

## Files that change
- `macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-gateway/src/main/java/dev/macula/boot/starter/cloud/gateway/bff/BffProperties.java`
- `macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-gateway/src/main/java/dev/macula/boot/starter/cloud/gateway/bff/BffSessionService.java`
- `macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-gateway/src/main/java/dev/macula/boot/starter/cloud/gateway/bff/RedisBffSessionRepository.java`
- `macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-gateway/src/main/java/dev/macula/boot/starter/cloud/gateway/bff/BffOAuth2LoginHandlers.java`
- `macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-gateway/src/test/java/dev/macula/boot/starter/cloud/gateway/bff/BffAutoConfigurationTest.java`
- `macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-gateway/src/test/java/dev/macula/boot/starter/cloud/gateway/bff/BffGatewayIT.java`
- `macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-gateway/README.md`

## Order of work
1. 在 BffProperties.OAuth 保留原构造并为构造绑定增加默认开启的 pkceEnabled。
2. BffSessionService 按登记生成可空 verifier，RedisBffSessionRepository.Login 保留原字段。一次性消费时拒绝与配置不符的事务，避免缺少 verifier 时静默降级。
3. BffOAuth2LoginHandlers 只对带 verifier 的事务设置 S256 参数和换码属性，沿用 client_secret_basic 和原刷新逻辑。
4. 补充属性与 HTTP 回归，更新单入口和多入口 README，说明风险、切换和回退。

## Risks
只为明确不支持 PKCE 的机密客户端关闭。先将全部副本升级后再修改开关，模式变更时进行中的登录可能要重来。回退前恢复默认配置并等待旧登录事务过期，已有会话不迁移。

## Proof
BffAutoConfigurationTest 覆盖原构造、单入口默认与显式开关、无密钥拒绝。BffGatewayIT 用隔离 Redis 和本地 HTTP 模拟端点核对 S256、关闭时三个参数完全缺席、Basic 认证和固定回调，覆盖混合入口、跨副本登录、错误 state、重放、配置不匹配、授权码拒绝时无降级重试，以及既有刷新、CSRF 和会话隔离。按 Java 8 API 编译并运行 Gateway 回归。
