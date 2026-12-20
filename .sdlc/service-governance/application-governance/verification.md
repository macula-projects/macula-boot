# 应用治理与 Sentinel 适配验证记录

2026-12-20，Boot `8e7e7588` 与 Cloud `ef9873df` 的当前工作区。依据 [实施计划](plan.md) 与 [Cloud 已确认规格](../../../../macula-cloud/.sdlc/service-governance/application-governance/spec.md)。

**本地构建和可执行用例通过。** 本轮不向 Nacos 写入，不发布规则，不更新应用镜像。真实配置写入、实例加载、触发和回滚的端到端证据仍不完整。按 `sdlc-test` 保留此项待验证，不进入部署。

## 实测结果

| 范围 | 通过 | 失败或错误 | 未执行 |
| --- | ---: | ---: | ---: |
| Boot 全仓 | 749 | 0 | 4 |
| Cloud 全仓与补测 | 1,644 | 0 | 142 |
| Admin Vitest | 355 | 0 | 0 |
| Admin Cypress 与 IAM 预览补测 | 272 | 0 | 1 |

Maven 按每个模块 Surefire、Failsafe 的汇总行求和，并与逐类计数核对。Cloud 全仓 1,732 项中 144 项跳过，另有 4 个类因缺少 MySQL 报告为 0 项。独立 MySQL 补跑这 4 个类的 54 项，HTTPS 补跑既有跳过项中的 2 项。Cypress 首轮 273 项中 41 项待运行，后续使用 IAM 生成的页面补跑 40 项。专项重复运行不累加。

## 命令和输出摘录

Java 17.0.17、Maven 3.9.6。源码副本使用独立 Maven 仓库与用户目录，Redis 绑定本机随机端口，测试副本的 Redis YAML 仅调整端口。BFF 使用一次性 PKCS12，临时 HTTPS 端点的证书只在相应测试 JVM 信任。Cloud 使用本轮 Boot 构件。下面省略本机目录和测试进程参数。

- Boot 全仓 `mvn -fae verify`，退出码 0。以下原始输出来自最后一轮。

```text
[INFO] Tests run: 2, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.090 s -- in dev.macula.boot.starter.cloud.alibaba.sentinel.SentinelJdkHttpClientIT
[INFO] Tests run: 1, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 1.800 s -- in dev.macula.boot.starter.cloud.alibaba.config.SentinelExternalFeignIT
[INFO] BUILD SUCCESS
[INFO] Total time:  01:45 min
```

- Cloud 全仓 `mvn -Plocal -fae test -Dtest='*Test,*Tests,Test*,*TestCase,*IT,IT*,*ITCase' -Dsurefire.failIfNoSpecifiedTests=false`，退出码 0。旧会话兼容测试使用 `-Diam.principal.baseline.classes` 指向从 Cloud `c364b4e852` 隔离编译的历史类，临时构建使用同期 Crypto 依赖。以下依次摘录 IAM、System、Governance 和构建结果。

```text
[INFO] Tests run: 1142, Failures: 0, Errors: 0, Skipped: 54
[INFO] Tests run: 433, Failures: 0, Errors: 0, Skipped: 71
[INFO] Tests run: 102, Failures: 0, Errors: 0, Skipped: 19
[INFO] BUILD SUCCESS
[INFO] Total time:  01:29 min
```

- IAM 使用 `mvn -Plocal -pl macula-cloud-iam -am test -Dtest=IamSecurityConcurrencyIT,AccountSecurityPersistenceIT,LoginRiskListConcurrencyIT,TotpCredentialRepositoryIT -Dsurefire.failIfNoSpecifiedTests=false`。独立 MySQL 8.4 和 Cloud `cb83d11d` 的历史建表脚本。退出码 0，输出 `[INFO] Tests run: 54, Failures: 0, Errors: 0, Skipped: 0`。
- Governance 使用 `mvn -Plocal -pl macula-cloud-governance -am test '-Dtest=TenantNacosAuthPropertiesTest#oidcSdkPluginKeepsTokensSeparateAndRejectsRedirects+mseSdkPluginRefreshesAndIsolatesSigningCredentials' -Dsurefire.failIfNoSpecifiedTests=false`。回环 HTTPS 模拟 OIDC、跳转及 STS 轮换。退出码 0，输出 `[INFO] Tests run: 2, Failures: 0, Errors: 0, Skipped: 0`。
- Admin 执行 `npm run test:unit -- --run`、`npm run build:docker` 和 `start-server-and-test 'npm run preview -- --host localhost --strictPort' http://localhost:4173/ 'cypress run --e2e'`。配置网关代理指向不可用的回环端口，业务接口使用模拟响应。再用 `cypress run --e2e --spec ... --expose ...` 分别指定 IAM 账号安全、托管登录和 MFA 本地页面。全部退出码 0。

```text
Test Files  40 passed (40)
Tests  355 passed (355)
✓ built in 8.25s
✔  All specs passed!                        04:34      273      232        -       41        -
19 passing (16s)
7 passing (3s)
14 passing (5s)
```

## 需求和证据

| 范围 | 已验证 | 边界 |
| --- | --- | --- |
| R1、R3 资源、环境和授权 | 快照、权限过滤、同名歧义、当前实例环境和订阅校验。SentinelGovernanceIT 13 项通过 | 使用模拟注册中心和实例报告 |
| R2、R4 表单和发布 | Cypress 的 sentinel 11 项、governance 36 项、service-monitor 5 项通过。ConfigPublishTest 14 项覆盖分组、预检、冲突、未决对账和权限 | 浏览器通过模拟接口检查中英文、键盘、窄屏、操作范围和共享文件保护 |
| R5 与框架适配 | 回环 HTTP、OpenFeign、RestClient、JDK、Apache、进程内 gRPC、Dubbo SPI、Reactor、RocketMQ 监听器，验证错误、取消、拒绝、敏感字段和计数。IAM 与 System 的 ExternalFeignIT 及 SentinelOutboundIT 全部通过 | 合成凭据和应答。未连接真实厂商或消息 Broker |
| 客户端装配 | 固定域名走 Feign，动态地址走独立 RestClient。验证短信及撤销回执限长、超时、阻断和持久化重试 | 生产 IAM、System 已无 SentinelOperations、SentinelJdkHttpClient 和手写 sendAsync 调用 |
| 模块命名和装配 | 核对八个 Boot 模块构件内的类与自动配置清单，未找到旧模块或旧包引用。Management 未改动，Tencent 未加入 Sentinel | 未替换用户默认 Maven 仓库中的快照 |

## 失败与修正

1. 初次隔离 `mvn -Pdeploy -DskipTests=false install` 在 Archetype 的本地安装阶段退出 1，缺少 `org.apache.maven.resolver:maven-resolver-util:jar:1.9.27`。在临时仓库补齐依赖，单独重跑该模块安装返回 `BUILD SUCCESS`，退出码 0。
2. 启用 BFF 测试时出现 `JWT KeyStore 配置不完整`。提供临时签名证书后，三项 BFF 和八项 JWT 配置测试均通过。
3. JDK HTTP 取消测试偶发 `expected: 0`、`but was: 1`。观察回调可晚于原 Future 的 get 或 cancel 返回。改为等待并发归零和指定错误次数，期限 2 秒，短于服务端阻塞的 5 秒。五次独立执行 `-Dtest=SentinelJdkHttpClientIT` 均输出 `Tests run: 2, Failures: 0, Errors: 0, Skipped: 0`，全仓复跑也通过。
4. TOTP 隔离测试初次输出 `Tests run: 12, Failures: 0, Errors: 7, Skipped: 0`，原因为 `ACCOUNT_SECURITY_CHANGED`。按 Cloud 已接受的设备登记计划改用 `DeviceEvidenceProtocol.VERSION` 建立测试设备，替代过期的版本 2。未改变生产校验和测试断言。复跑输出 `Tests run: 12, Failures: 0, Errors: 0, Skipped: 0`。

## 未执行项和配置检查

- Boot 的 Kafka、RocketMQ、TinyID 和独立 Nacos 注册测试需要对应服务与显式开关。Cloud 未执行项包含其他独立数据库迁移与业务并发测试、管理端口环境、真实 OIDC Nacos 和服务发现测试。
- 依照本次不写入 Nacos 的范围，`SentinelProtectionIT`、`ConfigPublishIT` 和 `GatewayRouteReleaseIT` 没有启用。没有验证隔离 Nacos 的实际回读、半开探测与恢复、跨操作者发布和整份回滚。Cypress 另有 1 项依赖独立 Governance 和 MySQL 的真实草稿操作未执行。
- 两仓差异检查通过。按各仓规则对变更及新增的 Boot 38 个和 Cloud 94 个 Java 文件执行 `mvn -N checkstyle:check`，退出码均为 0，输出均为 `[INFO] You have 0 Checkstyle violations.`。已逐文件比对工作区与隔离副本。
- `CLAUDE.md`、技能、钩子、`REVIEW.md` 和评审代理定义均未变化，没有适用的配置 eval。两处验证修正均为测试代码。
