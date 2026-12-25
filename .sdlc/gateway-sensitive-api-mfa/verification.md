# Gateway 敏感接口与 IAM MFA 验证

本文件记录上一版独立续接方案的测试，不作为简化版的验收证据。简化版的构建阶段定向检查见实施计划。

2026-12-08。Cloud 验证在与工作区源码一致的临时副本执行。Gateway 的依赖使用本次从 Boot 源码构建的本地 SNAPSHOT。Maven 使用隔离本地仓库 `/tmp/macula-sensitive-mfa-m2` 和显式 Mockito Java agent。

## Maven、管理端及数据库

| 实际命令或范围 | 结果 |
| --- | --- |
| Boot `mvn -o test` | 564 项，零失败、零错误、零跳过，`BUILD SUCCESS`。其中 Gateway Starter 输出 `Tests run: 121, Failures: 0, Errors: 0, Skipped: 0`。 |
| Cloud `mvn -o test` | 1,311 项，零失败、零错误、1 项既有条件跳过，`BUILD SUCCESS`。跳过的是需要迁移前 IAM 构件目录的 `SysUserDetailsSerializationTest` 用例。 |
| Boot 全仓 `mvn -o -fae verify` | `BUILD SUCCESS`，625 项，零失败、零错误、4 项环境条件跳过。跳过 RocketMQ、TinyID、撤销回调与 Kafka 的外部服务用例。 |
| Cloud 全仓 `mvn -o -fae verify` | `BUILD SUCCESS`，1,473 项，零失败、零错误、104 项条件跳过。与本需求有关的 Redis、System 空库和历史主体反序列化用例均已在独立环境补跑。 |
| 历史主体兼容 | 从历史版本 `c364b4e` 独立执行 `mvn -o -pl macula-cloud-iam -am -Plocal -DskipTests compile`，再用 `-Diam.principal.baseline.classes=<历史构件目录>` 定向运行 `SysUserDetailsSerializationTest`。输出 `Tests run: 4, Failures: 0, Errors: 0, Skipped: 0`。 |
| IAM `mvn -o -pl macula-cloud-iam -am test -Dtest=SensitiveMfaAdmissionCounterIT,SensitiveMfaProofAndContinuationIT,StepUpServiceTest,BusinessMfaManagedCallerTest -Dsurefire.failIfNoSpecifiedTests=false` | 独立 Redis，`Tests run: 33, Failures: 0, Errors: 0, Skipped: 0`，`BUILD SUCCESS`。 |
| System `mvn -o -pl macula-cloud-system -am test -Dtest=SensitiveBusinessMfaPolicyIT -Dsurefire.failIfNoSpecifiedTests=false` | MySQL 8.4.13，独立空库，Flyway `Successfully applied 5 migrations`，到达 `v56.30`。输出 `Tests run: 2, Failures: 0, Errors: 0, Skipped: 0`。 |
| IAM 示例 `mvn -o -f macula-cloud-iam/docs/demos/java/pom.xml test` | `Tests run: 4, Failures: 0, Errors: 0, Skipped: 0`。 |
| Admin `npm run test:unit -- --run`、`npm run build` | `Test Files 33 passed (33)`、`Tests 326 passed (326)`。生产构建成功，有既有分块大小提示。 |
| Admin 预览与 `cypress run --e2e --spec cypress/e2e/mfa-policy.cy.js` | `7 passing`。覆盖访问窗口与最大次数的保存、回显和窄屏布局。 |
| Admin `npm run test:e2e:ci` | 20 个 spec，`All specs passed!`，159 项通过、40 项标记待验证、零失败。 |

Cloud 首轮全仓测试在 `StepUpSecurityTest.nativeBasicAuthenticatesCurrentGateway` 报 `No value at JSON path "$.status"`。调整 Controller 让原表单继续经过已有服务入口，并增加支持新表单字段的 Basic 授权测试。重跑结果为全仓通过，`StepUpSecurityTest` 6 项通过。

## 跨模块链路

使用临时 JUnit 夹具，通过回环 HTTP 把实际 Boot Gateway Starter 过滤器和 IAM 业务实现接到下游探针，IAM 使用临时 Redis，测试账号、目录和挑战因素由夹具提供。运行 `mvn -o -pl macula-cloud-iam -am test '-Dtest=StepUpServiceTest#sharedGatewayIamAndDownstreamOverLoopback' -Dsurefire.failIfNoSpecifiedTests=false`。测试使用原 Token 完成补验后重试原请求，验证后续使用缓存证明，第 6 个不同操作被拦截。普通 URL 未调用 IAM。实际输出如下：

```text
Gateway wire: MFA_REQUIRED -> SATISFIED, 5 forwarded, sixth HTTP 429, ordinary URL bypasses MFA
Tests run: 1, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

真实用户登录、完整部署拓扑和实际业务下游未在这次回环测试中运行。

## 配置与评估

未修改 `CLAUDE.md`、SDLC skill、hook 或审查策略，无适用评估。未发布构件，也未修改部署环境。

## 结论

上一版完成需求范围的组件、数据库及回环联调验证。全量测试按各项目既有条件执行，未启用的外部集成和待验证用例已记录。
