# 5.x Gateway 签名密钥验证

## Gateway 模块

```sh
mvn -o -pl macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-gateway -am test -Dtest=JwtConfigurationTest,SecurityHardeningRegressionTest,BffAutoConfigurationTest,ProtectUrlsEndpointFilterTest,BffGatewayIT -Dsurefire.failIfNoSpecifiedTests=false -Dmaven.compiler.release=8
```

退出码 `0`。

```text
Tests run: 29, Failures: 0, Errors: 0, Skipped: 1
BUILD SUCCESS
```

- `JwtConfigurationTest` 6 项通过。验证 Spring 直接注入 Provider 和 `jwkSource` Bean 名称、签发和 JWKS 公钥验签、自定义 `JWKSource` 优先、错误 KeyStore 与错误 Provider 的启动失败，以及同路径下默认密码告警和自定义密码静默。
- `SecurityHardeningRegressionTest` 6 项通过，包含文件 KeyStore 和自定义编码器依赖框架 JWKSource 的兼容性。
- `BffAutoConfigurationTest` 3 项、`ProtectUrlsEndpointFilterTest` 13 项通过。
- 以 `-Dmaven.compiler.release=8` 编译，`javap -verbose` 确认 Provider 字节码 `major version: 52`。`git diff --check` 通过。

## 依赖链与集成环境

使用同一模块路径运行 `mvn -o -pl … -am clean test -Dmaven.compiler.release=8`，退出码 `1`。Redis Starter 测试输出 `Tests run: 8, Failures: 0, Errors: 8, Skipped: 0`，连接 `127.0.0.1:6379` 时返回 `java.net.SocketException: Operation not permitted`，该次构建跳过下游 Gateway 模块。上面的独立 Gateway 测试覆盖其全部四个单测类。

`BffGatewayIT` 输出 `Tests run: 1, Failures: 0, Errors: 0, Skipped: 1`。该测试要求隔离 Redis 的 `MACULA_BFF_REDIS_PORT`，本次环境未设置该变量，且沙箱限制本地网络。

改为直接注入前运行全仓 `mvn -o -fae verify -Dmaven.compiler.release=8 -Dspring.kafka.bootstrap-servers=127.0.0.1:32909 -Dspring.kafka.producer.properties.max.block.ms=1000 -Drocketmq.name-server=127.0.0.1:32987`，退出码 `1`。Redis Starter 仍因本地套接字限制失败，RocketMQ Starter 报 `RemotingConnectException: connect to null failed`，Gateway 被 reactor 跳过。删除无参方法后重新执行了上面的 Gateway 命令。

## 审查配置

变更范围未涉及技能、钩子或评审配置，无适用 eval。
