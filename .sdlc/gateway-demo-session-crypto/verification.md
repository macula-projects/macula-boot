# Gateway Demo 会话密钥复用验证

2026-12-10。**本次会话密钥复用的验收项全部通过。** 前端刷新复用、公钥轮换恢复、HTTP 加解密互通和 Cloud 本地解封缓存均有测试证据。

## 执行命令与结果

| 范围 | 命令 | 结果 |
| --- | --- | --- |
| Demo 前端 | `node --test macula-boot-examples/macula-example-alibaba-gateway/src/test/js/crypto-demo.test.cjs` | 19 项通过 |
| Macula Boot | `MACULA_BFF_REDIS_PORT=<port> IAM_CALLBACK_REDIS_IT_PORT=<port> mvn -o -fae --batch-mode verify` | 54 模块成功，669 项中 666 通过、3 项既有条件跳过 |
| Macula Cloud | `mvn -o -fae --batch-mode verify -Plocal` | 1477 项中 1372 通过、104 跳过、1 错误 |
| Cloud 基线 `f2197f49` | `mvn -o --batch-mode -pl macula-cloud-gateway -am verify -Plocal -Dtest=LoginRiskListPermissionTest -Dsurefire.failIfNoSpecifiedTests=false '-Dit.test=TinyIdGatewayIT#rejectsInvalidExpiredAndForbiddenRequests' -Dfailsafe.failIfNoSpecifiedTests=false` | 同一个 TinyID 用例同一断言错误 |
| 两个仓库的变更 Java 文件 | `mvn -o -N checkstyle:check "-Dcheckstyle.includes=<changed Java files>"` | 两仓 0 个违规，`git diff --check` 均通过 |

Boot 和 Cloud 全仓测试分别在临时副本执行。Boot 在副本中把测试 Redis 地址改为本次独立回环 Redis 的端口。Boot 跳过项来自 Kafka、RocketMQ 和 TinyID 的既有环境条件。Cloud 表中跳过数来自 Maven XML 的既有条件。Cloud 的 TinyID MySQL 集成测试使用 Testcontainers 启动隔离数据库。

```text
ℹ tests 19
ℹ pass 19
ℹ fail 0
Tests run: 8, Failures: 0, Errors: 0, Skipped: 0 -- in dev.macula.example.gateway.crypto.CryptoDemoIT
Tests run: 1, Failures: 0, Errors: 0, Skipped: 0 -- in dev.macula.boot.starter.cloud.gateway.bff.BffGatewayIT
Tests run: 4, Failures: 0, Errors: 0, Skipped: 0 -- in dev.macula.cloud.gateway.crypto.impl.CryptoLocaleServiceImplTest
TinyIdGatewayIT.rejectsInvalidExpiredAndForbiddenRequests:147 » Reactive java.lang.AssertionError: Forbidden URL reached downstream
You have 0 Checkstyle violations.
```

## 需求覆盖

- Demo 用同一标签页的 `sessionStorage` 恢复公钥、SM4 密钥和封装值。真实 HTTP 测试重建请求实例，确认两次请求使用相同封装值、响应均可解密、公钥只获取一次。
- 前端测试验证并发共用封装值、固定时间到期、刷新不续期、独立签名 nonce、公钥轮换后换钥、原请求响应仍可解密、业务请求失败只刷新元数据，以及清单加密失败仅重试一次。
- Cloud 缓存测试验证真实 SM2 封装、成功结果复用、失败不入缓存、同键并发、容量上限、固定 TTL、SM2 私钥换代时隔离旧的在途加载。
- 测试确认旧客户端可以向新版 Gateway 获取明文清单，新 Demo 请求了加密清单时拒绝明文。这是确认保留的兼容行为。

## 全仓基线记录

Cloud 全仓 Maven 的唯一错误属于 TinyID 路由用例，在未修改的基线也以同一断言失败。该用例与本次 Demo 和 SM2 解封缓存验收无关，仅保留为全仓运行记录。

Cloud 仅增加现有 BOM 管理的 Caffeine 直接依赖，未改配置键、评审配置、技能或钩子，无适用 eval。

## 交付审查修订复验

在未变更公钥的情况下，失败的清单请求改用新封装值重试一次。前端通过 20 项，Boot 全仓通过 667 项，3 项既有条件跳过。示例真实 HTTP 仍通过 8 项。

```text
ℹ tests 20
ℹ pass 20
ℹ fail 0
BUILD SUCCESS
```
