# 实施计划评审

默认 `codex-plan-review` 未安装，依照 `sdlc-build` 由独立子代理执行 Plan 检查。

## Plan Round 1

- `plan.md:8` — Important — 保护清单端点序列化整个配置对象，会扩大公开响应 — 限定为原签名和加密字段并补回归验证 — 已修订
- `plan.md:17` — Important — 单靠最终限量检查会先为超额用户发起挑战 — 增加不扣名额的挑战前检查，保留最终原子准入 — 已修订
- `plan.md:20` — Important — 过滤位置与载荷口径未定义，签名和加密请求的续接不可验证 — 使用入口路径和解密后的稳定载荷，明确过滤位置及回归覆盖 — 已修订
- `plan.md:18` — Important — 客户端缺少续接传输契约 — 定义挑战响应和重试头，更新接入指南及示例，验证最多一次转发 — 已修订

## Code Round 1

- Stage: Deploy，Standard 深度。依据两仓 `REVIEW.md` 执行 Bugs、Security、Compliance。
- Reviewed SHA: Boot `76708b7d7cc9eee6f942cb0ae973f3a078dc2711`，Cloud `a1115d6e48637cef6924663ff8c23d3b41758803`。审查包括已修改及未跟踪的功能源码。未提交文件的路径与内容摘要分别为 Boot `6d47a94af23aea8a7afd1dc85ea92479f0a77cb09b29f864a23c12217771a92b`、Cloud `0cc62a2d8bc41adf25892c78d1eb85d24fe8d220c63c19ea528428fd814c5763`。
- Scope: Boot Gateway Starter、Cloud Gateway 接入、IAM 证明和续接、System 限量策略及 Admin 编辑器。包含本轮验证期间修复的 IAM Basic 表单兼容。
- [验证报告](verification.md)已记录全仓 Maven、定向 Redis 和 MySQL、Admin Cypress 及回环联调证据。
- 审查子代理的命令执行宿主无法启动。主线程核对实际文件和 Spring Cloud Gateway 5.0.3 源码，独立复核子代理核对以下 5 项。重复抑制 0，复核驳回 0。Important 3、Minor 2、Nit 0、Pre-existing 0。Compliance 未发现适用规则的新违规。

### Important

1. **Bugs** · Boot `SensitiveMfaGlobalFilter.java:149`。IAM 准入发生在 Gateway 路由过滤器之前。启用 Spring Cloud Gateway 的路由级 `Retry` 时，可能重复向下游发送已经消费续接的业务请求。应在实际下游发送边界保证一次性，或者对受保护路由禁用会重复发送的配置，并覆盖失败后的转发次数。
2. **Security** · Boot `SensitiveMfaRequestBinding.java:48`，Cloud `DefaultStepUpService.java:223`。请求摘要与续接绑定未包括所选路由及入口 authority。其他平台可能按 Host 或 Header 将相同路径路由到不同服务，原操作的续接无法区分这些目标。将实际路由 ID 和能改变目标或操作语义的入口信息纳入绑定。
3. **Bugs** · Cloud `MfaSource.java:63`。Gateway 以 Ant 语义接受配置，IAM 对带 URI 变量的规则改用 `PathPatternParser`。两种匹配器对组合语法的接受范围不同，造成已命中规则的请求被 IAM 拒绝。为网关 URL 模式统一 Ant 校验语义，并保留既有受管业务模板。

### Minor

1. **Bugs** · Boot `SensitiveMfaIamClient.java:61`。用绝对路径推导检查地址时会丢失 IAM 部署前缀。保留标准内省路径之前的部署前缀，或者支持显式配置检查地址。
2. **Bugs** · Boot `SensitiveMfaGlobalFilter.java:113`。请求体超限异常处理覆盖下游链，可能把下游响应缓冲错误误报为 HTTP 413。将异常处理限制在请求体绑定阶段。

### Recurring

已查询两仓历史审查记录，未识别出需要新增规则的相同发现类别。

### Review gate

三项 Important 仍待修复。修复后需重新验证。评审结果存于工作区，未创建 PR，未提交、推送或部署。

## 简化版 Plan Round 1

默认 `codex-plan-review` 未安装，使用独立 Plan 评审。子代理的执行宿主不可用，本轮根据传入的计划全文和现行实现源码摘录完成。三项均已修订。

- `plan.md:19` — Important — 现有撤销回调采用异步投递，迟到时旧缓存仍可能被使用 — 缓存放行和写入前复用原 OAuth2 内省做权威校验，覆盖回调延迟、失败、未配置和在途响应。
- `plan.md:15` — Important — 模式未贯穿挑战，旧调用方可能误入新校验与限量 — 持久化 Gateway 模式，限定新限量只作用于该模式，补原接口与跨模式校验测试。
- `plan.md:18` — Minor — 规则变更或命中缓存时可能向下游传补验请求头 — 所有业务转发分支剥离保留的 MFA 头。
