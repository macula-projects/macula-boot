# 验证记录

## 本次变更

- `node --test macula-boot-examples/macula-example-gateway/src/test/js/crypto-demo.test.cjs` 退出码 0，`tests 20, pass 20, fail 0, skipped 0`。
- 使用实际 JDK 8 执行 `mvn -o -pl macula-boot-examples/macula-example-gateway,macula-boot-examples/macula-example-consumer -am verify '-Dtest=!*' -Dsurefire.failIfNoSpecifiedTests=false -Dit.test=CryptoDemoIT -Dfailsafe.failIfNoSpecifiedTests=false -Dgpg.skip=true`，`Tests run: 9, Failures: 0, Errors: 0, Skipped: 0`，`BUILD SUCCESS`。此命令选择本次集成测试，原有单测另行运行。
- 隔离 HTTP 测试覆盖静态页面匿名访问、未认证的 `/user` 拒绝、加密清单、密钥复用、GET 与 POST 双向加解密、缺头与无效签名拒绝，以及普通请求。真实过滤器使用本机临时 HTTP 下游、nonce 存储和 Token 内省替身，真实业务部署尚未联调。
- Gateway 和 Consumer 均通过 JDK 8 打包，两份包内 YAML 与源码一致。Gateway 包内的 11 个 Demo 资源与 `main` 源码逐字节一致。隔离 HTTP 测试验证验签日志的生效级别为 INFO，测试日志中未出现验签原文。
- 本次调整示例配置及 Gateway 示例的 Failsafe 执行配置。评审策略、技能和钩子配置没有变化，无相关 eval。

## 仓库基线

- JDK 8 执行 `mvn -o -fae test -Dgpg.skip=true`，222 项进入测试报告，0 断言失败、9 环境错误。Redis 旧测试无法访问本机 `127.0.0.1:6379`，RocketMQ 旧测试报告 `RemotingConnectException: connect to null failed`，命令输出 `BUILD FAILURE`。
- 使用未修改的 `210994c0` 快照复测 Redis 与 RocketMQ 代表用例，同样在这两个模块得到 `BUILD FAILURE`，6 项用例出现相同类型的环境错误。
