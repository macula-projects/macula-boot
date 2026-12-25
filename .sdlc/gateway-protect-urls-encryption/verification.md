# Gateway URL 保护清单加密验证

2026-12-10。Verification is green.

## 执行结果

- Gateway 定向 Surefire 验证使用 `mvn -pl macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-gateway -am test -Dtest=GatewayPropertiesTest,ProtectUrlsEndpointFilterTest -Dsurefire.failIfNoSpecifiedTests=false`。
- 前端使用 `node --test macula-boot-examples/macula-example-alibaba-gateway/src/test/js/crypto-demo.test.cjs`。
- 全仓使用 `MACULA_BFF_REDIS_PORT=<port> IAM_CALLBACK_REDIS_IT_PORT=<port> mvn -o -fae --batch-mode verify`。工作区内容复制到临时目录，副本的 5 处测试资源指向仅监听回环地址的独立 Redis，避免操作已有 Redis。54 个 reactor 模块成功。
- `mvn -o -N checkstyle:check "-Dcheckstyle.includes=<changed Java files>"` 和 `git diff --check` 均通过。

```text
Tests run: 4, Failures: 0, Errors: 0, Skipped: 0 -- in dev.macula.boot.starter.cloud.gateway.config.GatewayPropertiesTest
Tests run: 12, Failures: 0, Errors: 0, Skipped: 0 -- in dev.macula.boot.starter.cloud.gateway.filter.ProtectUrlsEndpointFilterTest
Tests run: 1, Failures: 0, Errors: 0, Skipped: 0 -- in dev.macula.boot.starter.cloud.gateway.bff.BffGatewayIT
Tests run: 7, Failures: 0, Errors: 0, Skipped: 0 -- in dev.macula.example.gateway.crypto.CryptoDemoIT
ℹ tests 15
ℹ pass 15
ℹ fail 0
You have 0 Checkstyle violations.
BUILD SUCCESS
```

全仓 XML 报告汇总 668 项。Surefire 605 项通过。Failsafe 63 项中 60 项通过，Kafka、RocketMQ 与 TinyID 各有 1 项按既有外部环境条件跳过。失败与错误均为 0。

## 需求覆盖

| 验证项 | 结果 |
| --- | --- |
| 配置与兼容矩阵 | 验证独立开关绑定、默认明文、加密返回、强制模式缺头，以及旧前缀与非 GET 请求无法获取明文。 |
| 错误、投影和缓存 | 验证不完整、空值、重复或不支持的头，密钥或加密服务失败，均不返回清单明文。排除敏感场景，保留 `no-store`。 |
| 入口边界 | 预检、来源拒绝均无正文且不触发加密。同源 BFF 在没有业务会话凭据的元数据请求中取得可解密清单。原 BFF 业务签名与加密回归通过。 |
| 真实协议与前端 | 本地 HTTP Gateway 与实际 Node/Axios、SM2/SM4 双向互通。首次或刷新时请求清单，并发加载合并。业务请求独立生成密钥并本地匹配，尝试请求密文后拒绝明文、坏密文及业务错误。 |

首次定向集成验证中，示例的签名回放测试从 Node 自定义适配器转发元数据请求时漏掉加密头，记录为 `网关未返回加密保护清单。`。已在计划内的 `CryptoDemoIT.java` 修正适配器，定向复跑和全仓复跑均通过。

本次增加一个默认关闭的 Gateway 配置项。SDLC 评审配置、技能和钩子未修改，无适用配置 eval。

## 交付审查修订复验

在独立回环 Redis 与临时副本重新执行同一全仓 Maven 验证。54 个 reactor 模块成功，670 项中 667 项通过，3 项按既有条件跳过。加密队列饱和、线程隔离、明文兼容快路径和现有跨域、BFF、HTTP 互通均通过。

```text
Tests run: 13, Failures: 0, Errors: 0, Skipped: 0 -- in dev.macula.boot.starter.cloud.gateway.filter.ProtectUrlsEndpointFilterTest
Tests run: 8, Failures: 0, Errors: 0, Skipped: 0 -- in dev.macula.example.gateway.crypto.CryptoDemoIT
BUILD SUCCESS
```

## Alibaba Gateway 示例默认启用清单加密

- Node 示例单测 20 项通过。
- `ProtectUrlsEndpointFilterTest` 13 项、`CryptoDemoIT` 8 项，通过临时本地端口运行，0 失败、0 错误、0 跳过。验证示例配置拒绝缺少密钥的清单请求，SM2 封装的 SM4 密钥可以解密清单，保护业务仍执行加密与签名。
- 核对构建产物中的 local 配置，Docker profile 继承此配置。示例手动启动工具和文档引用一并删除，自动化 Gateway BFF 测试保留。审查配置、技能及钩子未变更。
