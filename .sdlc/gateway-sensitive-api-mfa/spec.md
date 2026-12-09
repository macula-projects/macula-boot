# Spec: Gateway 敏感接口与 IAM MFA 联动 (from intent.md 2026-12-08)
Status: accepted

## Source intent

[Gateway 敏感接口与 IAM MFA 联动](intent.md)。本版采用用户提供的挑战、发码、重试和缓存流程。

## Requirements

1. Boot Gateway Starter 按 `macula.gateway.protect-urls.sensitive` 的 Ant 清单拦截入口路径。场景值与 IAM 精确匹配，多场景歧义拒绝转发。普通接口、MFA 控制入口以及既有认证授权沿用原行为。
2. 无有效缓存时，Gateway 通过受管客户端调用 `POST /oauth2/mfa/gateway/check`。错误响应统一使用 `Result` 并保留原 HTTP 状态。需要补验时 `code` 为 `MFA_REQUIRED`，`data` 包含 `mfa_token`、剩余秒数和支持的验证方式。`mfa_token` 使用 IAM 的 `challengeId`。
3. 前端通过 IAM 现有发码接口请求验证码，然后用原 Access Token、`mfa_token`、因素类型和验证码重试原接口。Gateway 把这些补验字段提交给受管 IAM 校验入口。IAM 校验挑战属于当前用户会话、场景和入口接口，验证并消费挑战。失败和过期分别返回明确状态，原请求不转发。发码使用现有人机校验和频控，保留现行验证预算。
4. 成功后 Gateway 按 IAM 返回的绝对到期时间缓存通过结果。缓存范围包括当前用户凭据、场景及入口接口，并受匹配规则版本约束。正常认证授权通过且缓存命中时直接转发，不调用 IAM 敏感业务接口，不计入 IAM 限量。缓存期不续延。缓存未命中且 IAM 不可用时拒绝转发。
5. IAM 滑动窗口按租户、用户和场景统计实际经 IAM 放行的操作。待补验、校验失败和缓存命中均不占名额。同一挑战成功最多占一个名额。达到上限返回 HTTP 429，已有操作频率触发 MFA 与业务指标阈值各自沿用原语义。
6. 日志和业务下游不接收 MFA 验证码及挑战凭据。保留申请、发码、校验和放行的审计语义，包括缓存放行记录。

## Non-goals

业务请求体摘要、独立续接票据、业务写入幂等和事务额度由本次范围之外的机制处理。登录 MFA 沿用现行契约。原受管业务检查及前端直接验码入口下线，业务指标仅由受管调用方通过网关检查入口提交。

## Design

- Gateway 沿用 Starter 共享实现及现有受管 Client 认证。认证身份和匹配场景来自网关服务端，前端只提交挑战及补验所需字段。Gateway 在读取补验字段后从转发请求清除这些字段。
- IAM 复用挑战服务对原用户会话、设备、因素、验证码和挑战状态的校验，复用既有短时挑战消费机制。网关模式按入口方法与规范路径核对挑战来源，仅绑定接口范围。现有 `SATISFIED` 或 `MFA_NOT_REQUIRED` 结果可直接放行当前冷请求；只从受管校验返回的有权威截止时间的通过结果写入 Gateway 缓存。
- 限额预检在发起挑战前，成功准入在 IAM 原子占名额。重复提交的已消费挑战不得再次授予新的准入。Gateway Starter 使用 `business_context` 提交可信操作 ID。自定义受管 Gateway 可通过同一入口上报业务服务确认的金额或数量。指标按键映射到精确十进制字符串，键约定业务口径。
- 适用两仓的 `AGENTS.md`、`REVIEW.md`、架构规则与现有 IAM 受管调用安全契约。新流程启用前先发布支持该模式的 IAM。历史验证和评审记录对应上一版实现，按本版重新验证。

## Data and interfaces

- `POST /oauth2/mfa/gateway/check` 是唯一的敏感业务检查入口，采用 Ant 来源规则。前端控制入口仅保留发码及人机验证。撤回上一版实验字段 `request_digest`、`continuation` 与 `mfa_proof`。
- 新受管校验入口接受原 Access Token、当前场景和来源、挑战 ID、因素及验证码。成功返回现有通过状态及权威截止时间。前端仍通过现有 IAM 发码和人机校验入口。访问上限仍使用既有策略 JSON 扩展，无额外数据库表。
- IAM 审计记录挑战生命周期，Gateway 记录缓存准入。任何记录均避免输出 Token、验证码、完整业务参数和原始请求体。

## Flagged concerns

- Token 撤销时效: 用户确认 Access Token 的认证、到期和撤销交由现有 Gateway 认证链。MFA 缓存复用需先有该链认证的主体，沿用现有回调传播时效，non-blocking。
- 限量统计口径: Gateway 缓存命中不计入 IAM 次数，实际业务总访问量可以高于 IAM 上限。文案须标出统计范围，业务系统按需保留独立限额，non-blocking。
- 来源与因子兼容: Gateway URL 模式统一 Ant 校验。涉及金额或数量的现有规则仍需业务服务提供指标。保留现有因素和发码安全，不引入另一份 OTP 机制，non-blocking。

## Verification strategy

1. 验证两端 Ant 语义一致、普通接口和控制路径兼容，以及旧受管检查和前端直接校验端点已退役。
2. 验证挑战发起、发码、错误或过期验证码、并发消费、原 Access Token 重试和转发前字段清除。使用真实 Redis 验证主体、会话、场景和入口接口隔离。
3. 验证缓存命中不发 IAM 检查请求、不计入窗口，缓存失效后执行原流程。验证配置变化、入口认证拒绝和 IAM 不可用，回归原有撤销回调。
4. 验证只对 IAM 实际放行计数、超额 HTTP 429、窗口恢复、管理端保存回显及 System 与 IAM 的新旧策略兼容。
