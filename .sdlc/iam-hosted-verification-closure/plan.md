# Plan: IAM 统一登录与验证页面闭环 (from spec.md 2026-12-28)
Status: accepted

用户最终确认系统未上线，无旧协议兼容。敏感业务受管接口仅 POST /oauth2/mfa/gateway/check。首次带 business_context，重试以 mfa_token 替代 business_context，沿用原操作。未完成返回 MFA_PENDING。第三方登录 complete 独立保留。

## Files that change
以下路径相对各自仓库。新增文件以「新增」标注；未列出的源码不在本计划授权范围内。

Cloud，前缀 `macula-cloud-iam/src/main/java/dev/macula/cloud/iam/`：
- `service/mfa/MfaStepUpService.java`、`service/mfa/impl/DefaultStepUpService.java`：托管验证与原受管领取共用业务策略边界。
- `service/mfa/totp/IamTotpCredentialService.java` 拆分业务 TOTP 验证与证明写入，保留登录验证原行为。
- 新增 `service/mfa/HostedBusinessMfaService.java`、`service/mfa/impl/DefaultHostedBusinessMfaService.java`、`service/mfa/impl/HostedBusinessMfaStore.java`：独立托管业务会话、票据和完成结果。
- 新增 `controller/HostedBusinessMfaController.java`、`config/HostedBusinessMfaSecurityConfiguration.java`：精确匹配业务托管路径，保留 CSRF，不建立普通登录态。
- `protocol/oauth2/stepup/OAuth2MfaEndpoints.java`、`OAuth2MfaCheckController.java`、`OAuth2MfaRequestAdapter.java`：用 带 mfa_token 的 check 替换 verify，check 返回托管 URI。保留受管调用者准入。
- 修改 `config/StepUpSecurityConfiguration.java`，删除 `protocol/oauth2/stepup/OAuth2StepUpController.java`、`LocalMfaTokenIntrospector.java` 和专用 Bearer 控制链。
- `authentication/thirdparty/transaction/ExternalLoginTransactionService.java`、`ExternalLoginTransactionStore.java`：受限改密与重启终态。
- `controller/ExternalLoginPageController.java`、`ExternalLoginTransactionController.java`、`IamPasswordChangeController.java`：第三方事务的改密接管、页面返回与重启错误。
- `config/DefaultSecurityConfiguration.java`：核对登录托管页路由与会话角色，确保新增流程不能访问普通登录及个人中心权限。

Cloud，前缀 `macula-cloud-iam/src/main/resources/`：
- `templates/mfa.html`、`static/iam/mfa.js`：提取/适配可复用展示，登录行为不变。
- 新增 `templates/business-mfa-handoff.html`、`templates/business-mfa.html`、`static/iam/business-mfa.js`：独立业务页面与状态交互。
- `templates/password-change-required.html`、`templates/external-login-handoff.html`、`templates/direct-login-complete.html`：改密提示与返回应用行为。

Cloud，前缀 `macula-cloud-iam/src/test/java/dev/macula/cloud/iam/`：
- `service/mfa/totp/TotpCredentialServiceTest.java` 覆盖业务验码只消费动态口令、不提前发布证明。
- 新增 `controller/HostedBusinessMfaControllerTest.java`、`config/HostedBusinessMfaSecurityTest.java`、`service/mfa/HostedBusinessMfaIT.java`。
- `authentication/mfa/StepUpServiceTest.java`、`protocol/oauth2/stepup/OAuth2MfaRequestAdapterTest.java`、`BusinessMfaManagedCallerTest.java`。
- `protocol/oauth2/authorization/ExternalLoginContinuationIT.java`、`controller/IamPasswordChangeTemplateTest.java`、`controller/MfaChallengeControllerTest.java`。

- 更新 `config/StepUpSecurityTest.java`、`config/SentinelBlockResponseIT.java`、`security/request/LoginDefenseFilterTest.java`。删除 `config/StepUpBearerSecurityTest.java`，由新页面安全测试承接适用覆盖。

Cloud Gateway：
- 新增 `macula-cloud-gateway/src/test/java/dev/macula/cloud/gateway/HostedBusinessMfaGatewayIT.java`：实际 Gateway/BFF 安全链装配，使用可控 IAM/下游桩验证 Cookie、CSRF 与托管重试协议。

Cloud，文档与 Demo：
- `macula-cloud-iam/README.md`、`macula-cloud-gateway/docs/index.md`、`macula-cloud-iam/docs/index.md`、`macula-cloud-iam/docs/admin-guide/security.md`、`macula-cloud-iam/docs/diagrams/sensitive-mfa.mmd` 和对应 SVG。
- `macula-cloud-iam/docs/reference/client-api.md`、`gateway-api.md`。
- `macula-cloud-iam/docs/integration/sensitive-mfa.md`、`android.md`、`ios.md`、`miniapp.md`、`gateway-bff.md`。
- `macula-cloud-iam/docs/user-guide/security.md`、`docs/operations/acceptance.md`。
- `macula-cloud-iam/docs/demos/README.md`、`business/README.md`。
- `macula-cloud-iam/docs/demos/java/src/main/java/dev/macula/cloud/iam/demo/MockIam.java`、`BusinessMfaDemo.java`；`java/src/test/java/dev/macula/cloud/iam/demo/DemoServerTest.java`。
- `macula-cloud-iam/docs/demos/java/src/main/resources/verify.html`、`verify.mjs`、`verified.html`。
- `macula-cloud-iam/docs/demos/test/hosted-login.test.mjs`。
- 新增 `macula-cloud-iam/docs/demos/business/hosted-mfa.mjs`、`hosted-mfa.test.mjs`：可复用的打开托管页及挑战重试示例。
- `macula-cloud-iam/docs/demos/android/app/src/main/java/com/example/iamdemo/DirectLoginClient.kt`、`MainActivity.kt`。
- `macula-cloud-iam/docs/demos/ios/IamDemo/IamClient.swift`、`IamDemoApp.swift`。
- `macula-cloud-iam/docs/demos/miniapp/pages/login/index.js`：重启提示和应用恢复处理。

Boot，前缀 `macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-gateway/`：
- `src/main/java/dev/macula/boot/starter/cloud/gateway/mfa/SensitiveMfaIamClient.java`：Decision 增加 URI，带 mfa_token 的 check 替换 verify，移除旧构造签名。
- `src/main/java/dev/macula/boot/starter/cloud/gateway/mfa/SensitiveMfaGlobalFilter.java`：token-only 分支、MFA_PENDING 响应、URI 投影和控制路径豁免。
- `src/test/java/dev/macula/boot/starter/cloud/gateway/mfa/SensitiveMfaIamClientTest.java`、`SensitiveMfaGlobalFilterTest.java`：验证托管协议、非法输入和头剥离。
- `src/test/java/dev/macula/boot/starter/cloud/gateway/bff/BffGatewayIT.java`、`BffTestAuthorizationServer.java` 同步切换托管协议。
- `README.md`：仅说明托管补验。

两仓 `.sdlc/iam-hosted-verification-closure/` 的 intent.md、spec.md、plan.md、review-findings.md、verification.md 为本任务记录。Boot 文档引用 Cloud 权威设计并保留用户批准证据，不独立扩大范围。

### 实施中核对的文件差异

- 在 Cloud 的 `service/login/impl/DefaultIamSecurityCoordinator.java` 对第三方 Code 登录跳过普通改密会话写入。只有领取页面票据的会话能够获得本次改密主体，普通网页登录保持原行为。
- 在 Cloud 的 `static/iam/human-verification.js` 按受限表单选择同源业务人机接口。业务页复用 `static/iam/mfa.js` 和原有 `static/iam/mfa-handoff.js`，无需新增 `business-mfa.js`。现有 `templates/external-login-handoff.html` 已支持统一提示，仅在 `direct-login-complete.html` 增加改密完成提示。
- Cloud 的 `service/mfa/impl/HostedBusinessMfaIT.java` 与包内 Store 同包，替代计划的 `service/mfa/HostedBusinessMfaIT.java`，避免为测试扩大 Store 可见性。实际并发和回滚检查由该测试与 `authentication/mfa/StepUpServiceTest.java` 分担。
- 两仓对外契约、配置与数据库表均按已确认范围实施。额外的 H2 与 HTTP 回环检查使用仓库外临时程序，未增加项目依赖。

## Order of work
1. 在 Cloud 的 `codex/iam-hosted-verification-closure` 保持当前隔离；计划批准后，从 Boot 干净的本地 main 创建同名分支，登记同一跨仓计划。使用现有 Java 17、Spring Security、Thymeleaf、Redis Lua/CAS、JUnit/Mockito，不新增库或修改依赖版本。
2. Boot 只保留首次 check 和单挑战编号 带 mfa_token 的 check。首次 MFA_REQUIRED 必须带 verification_uri，缺失或非法时阻断。MFA_PENDING 返回 403，只有有效 SATISFIED 才准许补验重试通过。拒绝 factor/code 头和重复头，所有下游剥离补验头。删除 verify 客户端和旧控制路径豁免。
3. IAM 增加独立 HostedBusinessMfaService 接口及 Impl/Store。由受管适配层在持有原 Token 时登记 OAuth2Authorization 的服务端 ID、原 Token 摘要与挑战关联，Store 不保存原 Token、完整 SysUserDetails 或用户密码。页面操作通过 OAuth2AuthorizationService.findById 读取原授权，再调用已有 OAuth2MfaSubjectResolver.resolvePublishedAuthorization 复核主库发布记录、原 Token 摘要、账号/会话/客户端版本；若授权已刷新为不同 Token 则拒绝旧挑战。不从网页请求重建租户或身份。复用现有策略锁、账号安全 fence、发码和验证码内核。移除 verifyGateway、受管 verify、客户端直连发码与人机接口，保留登录和个人中心各自入口。
4. 将业务验证拆为页面验证与 Gateway 领取。页面成功将原挑战原子推进为 VERIFIED，记录固定 factor、verifiedAt、proofExpiresAt、原 owner/source/context/operationDigest；带 mfa_token 的 check 复核原活跃 Token 及策略后推进为 CLAIMED。保留同一上下文的幂等回执，TTL 不续期，不重复记操作名额。新增 CANCELLED 服务端终态和受限会话 + CSRF 的取消接口；PENDING/VERIFIED 可通过 CAS 取消，CANCELLED 禁止发码、验码和 带 mfa_token 的 check。验码的中间占用与取消使用同一版本竞争，禁止回滚覆盖取消终态；取消与领取并发时仅一个状态迁移成功，已 CLAIMED 的取消返回过晚，不宣称撤回已放行操作。SQL 事务失败或 Redis 转换不明时拒绝，不能重新开放一个已可能验证成功的挑战供另一页面消费。
5. 建立独立业务接管页面和安全链：GET 不消费 fragment 票据，同源 CSRF POST 领取；页面会话仅关联该挑战，不写普通登录 SecurityContext；全部页面操作复核归属。原 App 与网页环境分别审计。复用展示/通道组件，页面提供验证码错误、限流、设施失败、取消和完成状态。
6. 扩展第三方登录事务的 PASSWORD_CHANGE_REQUIRED 与 RESTART_REQUIRED 状态，复用已认证主体、绑定和设备证据，禁止在改密待办状态发布授权码。改密成功按原规则撤销，清理受限会话，complete 对原 verifier 返回 LOGIN_RESTART_REQUIRED；绑定后或 MFA 后再次检查出密码过期时同样转入受限改密。已有网页登录与绑定→MFA→同意链回归。
7. 更新 client-api.md 为托管入口导航，补全 App 个人中心交接说明。更新场景指南及 Demo：新业务示例只打开 IAM 页面并以原请求、原认证、挑战编号恢复；PKCE Code 示例遇到改密终态清理旧事务并提示重新登录，不无限自动取码。取消不恢复敏感写操作；正常返回时可重试，已完成请求不自动重复执行。
8. Boot 定向测试通过后，用现有 revision 通过目标模块及其依赖的 Maven install -Pdeploy -DskipTests -Dgpg.skip=true 将本次构件安装到本机 Maven 仓库，不执行 deploy/push、不修改依赖版本。确认 Cloud 解析到本次构件后运行 HostedBusinessMfaGatewayIT（真实 Gateway/BFF 链 + 可控 IAM/下游桩）；另记录真实 IAM/Gateway 协议联调。按 Proof 执行精准测试及必要构建，记录两仓差异、实际结果和未具备的真机条件。完成后交给用户确认实现范围，再进入正式 sdlc-test；不推送、发布或部署。

## Risks
- 主体快照只用于定位原挑战，不能代替现行账号、会话、授权和客户端状态核验；既有网页登录 Cookie 不参与切换挑战主体，原 Token 失效时托管验证及领取均拒绝。
- 旧 DefaultStepUpService 在验证码成功后删除挑战，必须先调整为可保留托管完成结果的状态转换，否则 Gateway 无结果可领；验证码仅由 IAM 受限页面接收，完成领取前不得产生可复用准入证明。
- Redis 与 SQL 没有共同事务：固定锁顺序，先保守占用状态，再按事务完成钩子收敛；崩溃窗口允许失败后重新发起，禁止重复放行；同一操作限量不得由页面和领取各计一次。
- 证明复用期限与挑战期限不同：页面票据和待领取记录不超过原挑战/Token期限；领取后的幂等回执不超过原记录及证明期限，不为恢复丢失响应延长证明。
- 现有缓存命中不计 IAM 窗口，保持此口径。没有原业务请求体摘要绑定，不宣称这是金额/收款人等交易内容的签署确认；不增加请求体持久化。
- 系统未上线，Boot、IAM、调用方与 Demo 同步切换，不支持混用或降级。无表迁移，Redis 使用隔离前缀。回滚按两仓及调用方配套版本整体恢复，临时挑战自然失效。密码变更已完成的安全撤销不得回滚。
- 自动回跳只使用已登记、适用于该流程的受信机制；没有匹配入口时显示返回提示，不借用普通 OAuth 回调发送非 OAuth 响应。不增加任意 return_url。原生、微信/企微 WebView 的实际恢复必须真机验收。
- 新增文件、接口或持久化方案超出清单时先记录偏差并评估是否需重新确认，不边实施边扩大契约。

## Proof
- R1/R4/R6：HostedBusinessMfaControllerTest 和 HostedBusinessMfaSecurityTest 验证 GET 不消费、CSRF、票据一次性、同源受限交互及登录态隔离；Demo 测试验证业务端不收集验证码，页面 URL/桥接不含 Access Token。HostedBusinessMfaGatewayIT 使用本次 Boot 构件装配实际 BFF 链，覆盖 Cookie 会话恢复、写请求缺少/正确 CSRF、URI 响应、token-only 重试、下游转发/拒绝及原 Token 留服务端；此桩协议证据与真实 IAM 联调分别记录。
- R2/R3：StepUpServiceTest、OAuth2MfaRequestAdapterTest、BusinessMfaManagedCallerTest 验证原用户/租户/应用/Token/场景/来源/策略不匹配，注销、过期、撤销、未知调用者及设施失败拒绝。HostedBusinessMfaIT 使用独立 Redis 与必要的隔离 SQL fixture 验证并发领取/消费、回执幂等、TTL 不续期、事务失败、限量不重复；检查 SMS、EMAIL、TOTP 在完成领取前及取消后不会为新的 check 提供本次可复用证据，覆盖取消与验码及 带 mfa_token 的 check 的并发竞争，取消成功后所有校验入口拒绝；CLAIMED 后取消明确失败，未完成和已取消均不转发业务。
- R3/R4：Boot SensitiveMfaIamClientTest 和 SensitiveMfaGlobalFilterTest 覆盖 URI 投影、缺字段阻断、带 mfa_token 的 check、MFA_PENDING、token-only、拒绝旧三头及重复头、缓存边界及下游剥离。沿用已有单测 HTTP mock，不连接真实外部供应商。
- R5/R6：ExternalLoginContinuationIT、IamPasswordChangeTemplateTest、MfaChallengeControllerTest 验证初始及绑定/MFA 后密码过期、受限主体、改密后旧事务不可换票、新事务可登录，普通绑定/MFA/同意不回归。
- R7：DemoServerTest、hosted-login.test.mjs、hosted-mfa.test.mjs 验证 Mock 合约和取消/恢复行为；核对文档链接和时序图，扫描两仓无旧调用。StepUpSecurityTest 断言旧受管验码与直连端点无处理器，SentinelBlockResponseIT 在新入口验证限流。BffGatewayIT 验证会话重试与下游剥离。Android/iOS 构建和小程序真机分开记录；缺少宿主/设备时明确列出未验证项。
- 先运行两仓上述目标测试；Cloud 使用 -Plocal，外部依赖测试只在隔离环境执行。随后运行受影响 IAM/Gateway 模块测试及必要构建、变更 Java 的 Checkstyle。既有要求的跨模块回归按实际改动范围执行，不把编译成功、跳过或 Mock 当作真实联调通过。

## 实施自检记录（2026-12-28，待用户确认实现范围）

- Boot 的 SensitiveMfaIamClientTest 和 SensitiveMfaGlobalFilterTest 共 10 项通过，BffGatewayIT 2 项通过。使用原版本安装到本机 Maven 缓存，未部署。
- Cloud 以 local profile 运行 IAM 与 Gateway 模块测试及选定 IT，分别为 1,045 项通过、1 项跳过和 18 项通过、1 项跳过。SysUserDetailsSerializationTest 的迁移基线用例缺少迁移前 classes。HostedBusinessMfaGatewayIT 需要 MACULA_BFF_REDIS_PORT，单独指定隔离 Redis 后 1 项通过，IAM 与业务服务为回环桩。收尾时补充 CSRF 领取不读取及不覆盖已有 IAM 登录的断言，最终 14 个 IAM 目标测试类共 125 项通过。各次执行覆盖有交集。
- 独立回环验证使用实际 Boot SensitiveMfaIamClient，经本机 HTTP 适配到 IAM MockMvc 的 Basic 认证、控制器、请求适配器和业务服务，调用托管控制器完成领取和邮件补验，经历 MFA_REQUIRED、MFA_PENDING、SATISFIED，重复领取得到相同回执。使用隔离 Redis、H2 事务与模拟证据写入失败检查回滚。原账号、OAuth 授权数据、策略和消息供应商使用测试替身，尚未在部署环境验证完整链路及真实 MySQL 持久化。
- Java Demo 9 项与 Node Demo 5 项通过，Android Debug 和 iOS 模拟器构建通过。未验证真机、实际第三方取码与回跳、小程序宿主和外部人机或消息供应商。没有执行全仓其他服务回归、推送或部署。
- 变更 Java 的 Checkstyle、页面 JavaScript 语法、文档相对链接及锚点、SVG 解析和两仓差异空白检查通过。旧业务直连端点和独立 verify 调用已移除，旧因素和验证码头只用于拒绝及剥离。
