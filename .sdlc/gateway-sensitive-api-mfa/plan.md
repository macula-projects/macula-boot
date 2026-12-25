# Plan: Gateway 敏感接口与 IAM MFA 联动简化版 (from spec.md 2026-12-08)
Status: accepted

## Files that change

- Boot Gateway Starter：更新 `GatewayAutoConfiguration.java`、`SensitiveMfaGlobalFilter.java`、`SensitiveMfaIamClient.java`，删除上一版的 `SensitiveMfaRequestBinding.java` 及测试。新增 `SensitiveMfaProofCache.java` 及其 Redis 集成测试。更新 `SensitiveMfaAutoConfigurationTest.java`、`SensitiveMfaGlobalFilterTest.java`、`SensitiveMfaIamClientTest.java` 和模块 README。
- Cloud Gateway：更新 `macula-cloud-gateway/README.md` 和 `application.yml` 的接入提示，继续使用 Boot Starter。
- Cloud IAM 安全入口：更新 `OAuth2MfaEndpoints.java`、`StepUpSecurityConfiguration.java`、`ProtocolAwareRegisteredClientRepository.java`、`OAuth2MfaCheckController.java`、`MfaSource.java`。将 `OAuth2MfaCheckService.java` 及同名测试重命名为 `OAuth2MfaRequestAdapter.java` 及同名测试。更新 `StepUpSecurityTest.java` 和 `BusinessMfaManagedCallerTest.java`。
- Cloud IAM 业务实现：更新 `MfaStepUpService.java`、`DefaultStepUpService.java`、`SensitiveMfaAdmissionCounter.java`、`StepUpServiceTest.java`、`SensitiveMfaAdmissionCounterIT.java`、`SensitiveMfaProofAndContinuationIT.java`。撤回上一版新增的 `SensitiveMfaProofStore.java`、`SensitiveMfaContinuationStore.java` 及相应旧测试。
- Cloud System/Admin：保留 `LoginMfaPolicyCatalog.java`、`SensitiveBusinessMfaPolicyIT.java`、`LoginMfaPolicyEditor.vue`、`mfa-policy.test.js`、`mfa-policy.cy.js` 的窗口配置与测试，更新管理端限量口径。IAM 模块策略目录保留访问上限字段。
- 文档与示例：更新 IAM `docs/api-reference.md`、`docs/integration-guide.md`、Java demo 的 `BusinessMfaDemo.java`、`MockIam.java`、`DemoServerTest.java`，将旧的续接示例替换为挑战和验证码流程。

## Order of work

1. 检查仅提供 `POST /oauth2/mfa/gateway/check`，沿用请求表单和状态。Starter 调用 `POST /oauth2/mfa/gateway/check` 选择 Gateway URL 模式，并通过现有 `business_context.operationId` 给一次冷检查提供服务端操作标识。撤回旧版摘要、独立续接和证明引用参数。旧的检查、挑战详情和两条直接验码路径退役。Gateway URL 模式只用 Ant 校验来源，在挑战记录中保存该模式后返回原 `challengeId`，Gateway 通过 `Result.code` 输出错误码，通过 `Result.data.mfa_token` 输出挑战句柄。
2. 增加 `POST /oauth2/mfa/gateway/verify`，沿用现有受管 Basic 鉴权和原用户 Token 解析。明确注册该 POST 入口及 Client 注册视图。复用现有 IAM 挑战校验、因素验证和原子消费。挑战绑定原用户会话、场景和网关入口范围。校验时复核入口方法、路径和网关来源规则版本。通过后返回权威证明截止时间，过期和验证码错误分别返回稳定状态。共享发码、人机校验和验证预算。验码入口只接受 Gateway 创建的挑战。
3. 仅 Gateway URL 模式在发起挑战前预检上限，并在每个冷请求实际准入前原子占名额。挑战请求的限量操作 ID 取原挑战记录，校验失败或仍在等待补验时不占名额。消费后再次提交相同挑战不得取得新准入，临界并发仅允许剩余名额内的操作。共同使用现有 IAM Redis，保留原频率和金额等业务指标机制。
4. Gateway 冷请求调用 IAM 检查或校验。前端 retry 使用原 Authorization、`X-Macula-Mfa-Token`、`X-Macula-Mfa-Factor` 与 `X-Macula-Mfa-Code`，所有业务转发分支均剥离补验头，包括普通 URL、缓存命中和配置刷新后的未匹配请求。IAM 成功校验返回的绝对到期时间决定缓存 TTL，并受原 Token 到期时间约束。缓存关联 Token 摘要与敏感场景、原始入口方法和路径、选中的路由、请求 authority、可信客户端环境及当前规则版本。路由和 authority 仅用于区分同路径的入口目标，参与现有来源规则摘要和缓存键。Gateway 不读取请求体，继续使用现行转发机制。为默认 HTTP 客户端保留 IAM 部署路径前缀，并在受管请求上加超时。
5. Gateway 在共享 Redis 按已认证 Token 的摘要和接口范围存储 短期通过结果。缓存命中且证明未到期时直接转发。Gateway 入口认证链负责 Access Token 的认证、到期和撤销。MFA 过滤器使用该链传入的主体和原 Token 作为 IAM 调用与缓存的归属信息。读取证明失败时，由 IAM 实时判定敏感业务。保留脱敏日志及接入所需的 CORS 请求头。

## Risks

- Access Token 的撤销传播沿用原 Gateway 认证链的失效口径，包括回调延迟。MFA 层从认证链取得身份，证明缓存另按 IAM 给定时限到期。
- IAM 窗口只统计实际经 IAM 放行的冷请求。Gateway 缓存命中期间的实际业务调用可以超过这个上限，管理端和接入文档须显示该口径。
- 自定义受管 Gateway 可继续通过统一入口提交可信金额和数量。普通 Gateway Starter 缺少指标时沿用 IAM 拒绝语义。上线先更新 IAM 与 System，再启用新版 Starter 和敏感 URL 配置。旧挑战自然到期，重新访问业务入口可获得新挑战。

## Proof

1. Boot 验证 Ant 配置、普通路径、入口范围、重复字段拒绝、控制入口排除、缓存命中无 IAM 调用、所有转发分支均剥离 MFA 字段。检查含前缀 IAM URI 与既有签名、加密、鉴权兼容。
2. Boot Gateway Redis 集成验证跨实例共享、绝对时效、规则和 Token 隔离，原有撤销回调另做回归。
3. IAM 验证专用 Basic 契约、其他客户端拒绝、旧入口退役、原 Token 与挑战绑定、发码安全、OTP/TOTP 失败和过期、并发消费，以及 IAM 第 5 次准入、第 6 次拒绝和窗口恢复。验证冷请求放行一次占名额，缓存命中零占名额。
4. System 空库回读含窗口的策略。Admin 单测、Cypress 和构建验证访问上限口径与回显。Boot 和 Cloud 全仓测试及回环 HTTP 联调覆盖首次挑战、发码、携带原 Access Token 重试、缓存直接转发和撤销后重新判定。

## 实施记录

- IAM 挑战来源中增加可选 Gateway 模式字段，采用可缺省值读取历史 Redis 记录。原检查、原挑战发码和原因素验证仍有兼容回归。
- 构建阶段定向检查通过。Boot Gateway 20 项含临时 Redis 证明缓存及撤销回调，Cloud IAM 37 项含临时 Redis 额度竞争，Cloud Gateway 权限回归 1 项，Java 示例 4 项，Admin 策略单测 8 项及生产构建通过。简化版全仓验证与正式服务联调属于后续验证阶段。

- 用户确认 Access Token 检查由入口认证链独立负责。移除 MFA 过滤器两处二次内省及客户端方法。缓存命中零 IAM 调用，补验成功只调用受管校验；认证链和撤销回调继续沿用原实现。

- OAuth2 接口适配器重命名为 `OAuth2MfaRequestAdapter`。路径常量由 `OAuth2MfaEndpoints` 提供，MFA 校验仍由共享 `MfaStepUpService` 执行。三个协议及安全回归类共 15 项通过。
