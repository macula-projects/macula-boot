# 5.x Gateway 回移验证

验收范围为 Gateway BFF 和 `/gateway/protect/urls` 加密。基线 `be7842ad`，使用本地隔离 Redis、模拟 IAM 和测试下游。使用 `-Dmaven.compiler.release=8` 执行干净构建。

| 验证 | 实测结果 |
| --- | --- |
| Gateway Surefire 定向回归 | `Tests run: 22, Failures: 0, Errors: 0, Skipped: 0` |
| Failsafe `BffGatewayIT` | `Tests run: 2, Failures: 0, Errors: 0, Skipped: 0` |
| Java 文件 Checkstyle | `You have 0 Checkstyle violations.` |

```sh
GATEWAY_MODULE=macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-gateway
MACULA_BFF_REDIS_PORT=16437 mvn -o -B -pl "$GATEWAY_MODULE" -am clean test \
  org.apache.maven.plugins:maven-failsafe-plugin:3.5.6:integration-test \
  org.apache.maven.plugins:maven-failsafe-plugin:3.5.6:verify \
  -Dtest=BffAutoConfigurationTest,SecurityHardeningRegressionTest,ProtectUrlsEndpointFilterTest \
  -Dsurefire.failIfNoSpecifiedTests=false -Dit.test=BffGatewayIT -Dfailsafe.failIfNoSpecifiedTests=false \
  -Dmaven.compiler.release=8
```

覆盖 BFF 登录、PKCE、跨副本回调、双入口隔离、会话刷新和登出、CSRF、传统 Bearer、URL 角色拒绝、派生内部 JWT、同源清单及真实 SM2/SM4 响应。清单单测覆盖旧客户端兼容、强制加密、CORS 和错误响应。既有业务签名和加密请求作为回归用例。已恢复原资源服务器配置，并验证原 Bearer 请求继续通过。BFF 的 `ignore-urls` 用例验证有会话时跳过角色校验，无会话返回 401，写请求缺少 CSRF 时返回 403。

全仓测试、真实 IAM 和浏览器联调待验证。
