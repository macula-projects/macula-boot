# Spec: IAM 统一登录与验证页面闭环 (from intent.md 2026-12-28)
Status: accepted

用户最终确认系统未上线，无旧协议兼容。敏感业务受管接口仅 POST /oauth2/mfa/gateway/check。首次带 business_context，重试以 mfa_token 替代 business_context，沿用原操作。未完成返回 MFA_PENDING。第三方登录 complete 独立保留。

## Source intent
[已接受的 intent.md](intent.md)：默认在 IAM 完成登录和身份验证，减少接入方页面与跨端集成成本。

## Requirements
1. Web、SPA、BFF、App 和小程序收到敏感业务挑战后，可以打开 IAM 托管页面完成 SMS、EMAIL 或 TOTP 补验，无需实现验证码、人机验证和重发倒计时页面。
2. 托管业务补验绑定原用户、租户、应用、认证会话、原 Token、场景、入口规则和操作；网页登录状态不能切换挑战归属。
3. IAM 页面成功只代表验证完成。原应用恢复原业务请求，Gateway 校验完成结果后才允许进入业务授权和执行链；取消、过期、失败及设施异常保持阻断。
4. BFF 浏览器不接触 Access Token；原生 App 不向网页 URL、消息桥或回跳地址交付 Access Token。浏览器通过顶层导航打开 IAM，托管页面只调用 IAM 同源接口。
5. 第三方 Code 登录遇到密码过期时提供受限 IAM 改密入口；改密成功撤销旧登录成果、结束原事务，明确通知应用重新取厂商 Code 并发起登录。
6. 登录 MFA、业务 MFA 和个人中心会话保持独立；已有登录、绑定、恢复账号、激活和个人安全页面继续复用。
7. client-api.md 和各端指南以托管入口、返回及恢复行为为主，区分应用入口与 IAM 页面内部操作；相关 Demo 覆盖新路径。

## Non-goals
不新增登录 grant，不扩大敏感业务允许因素，不将 Passkey 自动加入业务 MFA；不重做已有个人中心、原生 Passkey 桥接或会员激活。不改变业务授权、业务幂等、现有策略和证明缓存的计数口径；不发布或部署远端环境。

## Design
### 策略与职责
遵循 AGENTS.md、.agents/rules/architecture.md、backend-development.md、testing.md、REVIEW.md 和 bands.yaml。通用 Gateway 行为进入 Macula Boot；Cloud IAM 负责挑战、页面和平台编排。未发现额外适用的组织品牌或合规技能。REVIEW.md 的 Bugs、Security、Compliance 检查在实现评审中分别记录；bands.yaml 的示例基线不作为本次上线证据。

### 敏感业务托管流程
- 保留既有 /oauth2/mfa/gateway/check 的受管身份与原 Token 校验。需要补验时，增加 verification_uri；Gateway 将其投影到 MFA_REQUIRED 的 data，前端校验 IAM Issuer 后完整打开链接。
- URI 指向独立业务补验接管页，一次性页面票据放 fragment；GET 仅显示确认，IAM 同源 CSRF 保护的 POST 领取票据。页面会话只能访问该业务挑战，不能获得登录态或个人中心权限。票据与业务挑战 ID 分离。
- 使用独立业务补验 Controller 和 Service，复用 mfa.html 的展示组件、人机验证和发码能力，不复用登录挑战的消费或 Token 发布逻辑。页面显示业务场景及脱敏目标，验证成功不发送原业务请求。
- 页面校验依据原挑战的主体、策略及安全版本；网页自身 IP/UA 单独作为审计信息，不覆盖 Gateway 原入口上下文，不用 App 与系统浏览器 UA 相等作为归属条件。
- 验证完成后，IAM 保存待 Gateway 领取的完成记录。客户端返回原应用，携原认证和 X-Macula-Mfa-Token 重试原业务请求，不再提交 factor/code。Gateway 使用同一 check 端点校验原挑战、来源、活跃 Token 和当前安全状态，再使用现有缓存及转发链。
- 待领取记录首次领取原子消费。领取已成功但响应丢失时，同一已绑定上下文可在原截止时间内幂等取得同一结果；不同主体或来源不能领取。不因重试延长证明期限，不重复占用同一 operationId 的名额。
- 完成页提供明确的返回原应用提示；平台支持时可用既有受信回调或受约束的完成通知恢复。不得接受任意 return_url，不将 postMessage、回跳参数或网页显示作为验证成功依据。无法自动返回时，正常返回应用后续接；未完成的重试仍被阻断。

### 密码过期
第三方 Code 登录新增受限改密待办状态，通过已有 verification_uri 机制接管；只允许当前已认证主体处理改密，不能发布 Token。复用既有密码规则、本人验证与撤销逻辑。成功后原事务进入 restart_required 终态，complete 返回 LOGIN_RESTART_REQUIRED；页面提示重新登录，App 清理旧事务并重新取 Code。普通托管密码过期流程保持原行为。

### 既有页面与文档
个人安全入口统一指向 /account/security；App 优先使用已实现的 mobile-account-center 会话交接。原生端只保留厂商取码、设备证据、系统浏览器/认证会话、回跳及必要系统凭据调用。client-api.md 补充托管能力导航、App 个人中心交接和两类挑战的独立说明，关联各端 Demo。

## Data and interfaces
- check 响应及 Gateway data 增加 verification_uri（首次 MFA_REQUIRED 必填，缺失或无效时阻断）；mfa_token、expiresIn、factors 保留。
- 新增独立业务托管页面及其同源详情、发码、人机验证、验码接口；全部校验领取该挑战的受限会话和 CSRF，禁止浏览器提供任意收件地址或主体。
- 重试仍 POST /oauth2/mfa/gateway/check：受管 Basic 认证，携原 token、scene_value、source_method、source_path、source_patterns、rules_digest、client_ip、user_agent、mfa_token；返回 MFA_PENDING、SATISFIED（含 proofExpiresAt）或明确拒绝。页面未完成不得消费挑战。
- 系统未上线，敏感业务统一走 IAM 托管页面。重试只接受原认证和单个 X-Macula-Mfa-Token。拒绝验证码、因素及重复补验头，转发前剥离所有补验头。移除受管 /oauth2/mfa/gateway/verify 和客户端 /oauth2/mfa/challenges/**，不提供降级路径。
- Redis 保存页面票据摘要、受限会话归属、验证完成及领取状态，TTL 不超过原挑战与 Token 有效期；证明截止时间沿用策略上限。消费、完成、取消和领取必须具备原子并发控制，设施失败拒绝放行。持久审计复用现有 SENSITIVE_ACCESS 事件，不新增业务表。
- 登录事务增加受限改密及 restart_required 状态，保留既有 verifier 证明和一次性领取约束。发码、验码和人机验证仅由受限业务页面调用内部能力。受管 Basic 凭据和 Client 登记不变。

## Flagged concerns
- Macula Boot 联动：当前过滤器只接受三项补验头，且响应模型没有托管 URI；需要在 sibling macula-boot 独立功能分支修改通用 Starter，并与 Cloud 协同验证。用户已确认跨仓范围；实现时在 Boot 独立分支推进，resolved。
- 密码变更后的续接：建议保留现有撤销语义，改密成功终止原事务并重新登录，而不是续发旧事务授权码；用户已确认改密后重新登录，resolved。
- 跨端自动返回：系统浏览器、宿主 WebView 的恢复方式不同，首版保证正常返回应用后可恢复，自动返回按已有受信机制逐端验收；真机结果不得以 Mock 替代，non-blocking。
- 既有缓存计数：当前 Starter 缓存命中直接放行，不逐次调用 IAM。本次保持现有口径，并验证新路径不重复计数；不得将它描述成每次业务请求的全量限制，non-blocking。

## Verification strategy
1. IAM 精准测试：页面票据只能领取一次；GET 不消费；CSRF、跨用户/租户/应用/Token/场景/来源拒绝；登录与业务挑战不能互用；过期、撤销、策略变化、取消、验证码错误及设施故障阻断。
2. Redis 集成验证：并发领取、完成、消费、响应丢失后的幂等重试，TTL 不续期，同一操作不重复计数。明确记录外部依赖及跳过情况。
3. Boot 测试：URI 投影、token-only 成功、拒绝旧三头与缺失 URI、BFF 主体、非法混合头、缓存期限、下游剥离及失败关闭；Cloud Gateway 做装配与协议联调。
4. 密码过期测试：第三方 Code 返回托管待办，受限页面只改当前账号；成功后旧登录撤销、旧事务不能换票，新登录可完成；已有绑定/MFA/同意流程回归。
5. 页面和 Demo 验证：loading、错误、倒计时、取消、完成和返回恢复；分别记录 PC、BFF、Android、iOS、小程序的 Mock、集成和真机证据。按改动运行目标 Maven -Plocal 测试和必要前端构建，不在设计阶段声称通过测试。
