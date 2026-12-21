# 5.x Gateway BFF 可选 PKCE 验证

使用 JDK 8 和 Maven 3.9.6，基线 `a402f24c`。工作树中的 Gateway 使用隔离 Redis、模拟 OAuth 服务和测试下游，未连接实际旧 OAuth 服务。

## Gateway

```sh
GATEWAY=macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-gateway
mvn -o -B -pl "$GATEWAY" -am test -Dtest=BffAutoConfigurationTest -Dsurefire.failIfNoSpecifiedTests=false
# MACULA_BFF_REDIS_PORT 指向本次验证专用的回环 Redis
mvn -o -B -pl "$GATEWAY" -am test \
  org.apache.maven.plugins:maven-failsafe-plugin:3.5.6:integration-test \
  org.apache.maven.plugins:maven-failsafe-plugin:3.5.6:verify \
  -Dtest=BffAutoConfigurationTest,JwtConfigurationTest,SecurityHardeningRegressionTest,ProtectUrlsEndpointFilterTest \
  -Dsurefire.failIfNoSpecifiedTests=false -Dit.test=BffGatewayIT -Dfailsafe.failIfNoSpecifiedTests=false
```

两次退出码均为 0。配置用例包含在第二次的单测合计中。

```text
Tests run: 4, Failures: 0, Errors: 0, Skipped: 0
Tests run: 29, Failures: 0, Errors: 0, Skipped: 0
Tests run: 3, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

- 原构造和省略配置继续使用 S256，显式开关可绑定，关闭时缺少密钥仍拒绝启动。生成的 Spring 配置元数据中默认值为 true。
- 跨副本回调、同一网关混合登记成功。浏览器端与实际换码表单分别验证挑战、verifier、固定回调和 Basic 认证。关闭时两个挑战参数与 verifier 均缺席。
- 错误 state、重放和两种方向的配置不一致均返回 401，未调用换码端点。模拟端点拒绝授权码时只收到一次请求。会话隔离、刷新、CSRF、登出与原有授权测试通过。

## 其他检查

从主工作树执行 `mvn -o -B -N checkstyle:check`，以 `checkstyle.source.root` 指向 5.x，并用 `checkstyle.includes` 限定 6 个变更的 Java 文件。退出码 0，`You have 0 Checkstyle violations.`。5.x 的 `git diff --check` 通过，`javap` 显示 `major version: 52`。未改动技能、钩子或评审策略，无对应的配置评测。

`node --test macula-boot-examples/macula-example-gateway/src/test/js/crypto-demo.test.cjs` 退出码 0，`tests 20`、`pass 20`、`fail 0`、`skipped 0`。

## 全仓验证

在 5.x 基线加当前补丁的临时副本执行，确认 Gateway 源码和测试目录与工作树一致。只在副本中把测试资源里的本机 Redis 和 RocketMQ 端口改为隔离服务的回环端口。使用独立 Redis 进程和本地缓存的 `apache/rocketmq:5.3.1` 临时容器。

```sh
mvn -o -B -fae verify -Dgpg.skip=true \
  -Drocketmq.name-server=127.0.0.1:"$TEST_MQ_PORT" -Dspring.redis.port="$MACULA_BFF_REDIS_PORT"
```

退出码 0，63 个模块构建成功。按 XML 报告统计，全仓 Surefire 共 275 项，Failsafe 的 CryptoDemoIT 共 9 项。上面单独运行的 BffGatewayIT 另有 3 项。合计 287 项 Java 测试，失败、错误和跳过均为 0。

```text
Tests run: 9, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
Total time:  02:19 min
```

Verification is green.
