# Review findings: Admin 退出联动 IAM

## Plan
Stage 3 未配置专用 reviewer，codex-plan-review 未安装，按 sdlc-build 回退至 sdlc-reviewer 子代理。只执行 Plan pass，总预算最多 3 轮。评审不替代人类 gate。

### Round 1
实际独立评审 1 轮，4 项 Important、1 项 Minor。
- Important：ApplicationProtocolResolver 不识别新端点，且 MFA SubjectResolver 的受管调用方校验不等于 Token 所属客户端校验。修复计划加入协议解析器及测试，单独核对客户端与原授权归属和版本。
- Important：LogoutFilter 早于既有 Session 有效性校验，GET 还可能触发登录或 Remember-me 恢复。修复计划明确 GET/POST 在 Remember-me 和 LogoutFilter 前校验原会话及家族，无效时原地展示失败。
- Important：前端世代判断不能拦截迟到的同名 Set-Cookie，确认期间换号还可能退出新会话。修复计划增加确认前会话快照，以及会话独立命名凭据 Cookie 和非认证选择 Cookie，退出不修改共享选择 Cookie。
- Important：既有测试 Mock 了会话注册表与 Remember-me，不能证明真实完整链路。修复计划新增隔离真实 IAM/Gateway/持久化联调夹具及浏览器延迟响应回归。
- Minor：新增退出客户端的装配位置缺文件清单。修复计划补列 BffAutoConfiguration 和 BffClientRegistry，加入禁用、覆盖与多登记测试。

### Round 2
实际独立评审 1 轮，累计 2 轮，1 项新增 Important、1 项新增 Minor。
- Important：标签页内 generation/sessionId 无法识别其他标签页的新登录。修复计划明确非认证选择 Cookie 允许同源脚本读取，确认前捕获共享选择值，确认后及导航前再次同步比较，发生变化就丢弃旧结果。真正凭据仍为会话独立命名的 HttpOnly Cookie。
- Minor：再次 BFF 登录可复用 IAM 家族，不能称为新 IAM 家族。修复联调计划分别覆盖“BFF 新登录复用同家族但阻止旧导航”和“真实 IAM 重新认证产生不同家族后旧票据拒绝”。

### Round 3
实际独立评审 1 轮，累计 3 轮。仅核对第 2 轮后的修订，未发现新增或未解决的 Important、Minor。人类尚未确认 plan.md，不写源码。

## Implementation review

计划已由用户明确确认后实施。以下为主代理按 REVIEW.md 分开的三遍源码检查，不冒称外部独立 Code reviewer。

- Bugs：核对单次确认取消、失败不删 BFF、先固定会话再退出、跨标签页迟到 Set-Cookie 与导航、清缓存 localOnly、未配置联动退回原 204、archetype 自身依赖及上下文路径。真实联调发现 Remember-me 可选绑定 Claim 空值问题，已修复并补回归。未发现剩余 Important/Minor。
- Security：独立核对精确无状态 Basic 端点、调用方与授权归属、版本及发布状态、原登录家族、精确返回 Origin/login、CSRF/LogoutFilter/Remember-me 顺序、Redis 单次消费、票据 fragment 清理/无缓存/无 Referrer、HttpOnly 凭据及固定目的地址。未削弱普通注销的 CSRF；未发现剩余 Important/Minor。
- Compliance：本次适用项目约束为不操作真实登记/凭据/运行环境、不泄露敏感材料、Java 17/Javadoc/版权、接口先于 Impl、文档及测试同步。源码和隔离脚本满足；未发现另行适用的法规要求，不虚构合规认证。无新依赖或迁移。

实际测试证据见 verification.md。没有执行推送、发布、镜像切换或人类 gate 自批。

## 用户要求的简化修订

用户确认复用现有 IAM /logout，撤销前述票据/Cookie 设计。旧 Plan 评审和验证仅作历史记录，不再要求保留其机制。本次修订无新增依赖、存储、端点或会话协议；复用原 CSRF 与 LogoutHandler，唯一扩展为已登记 Origin/login 返回地址。

Bugs：核对 BFF 失败不清前端/不导航，缺省退出保持原行为，清缓存仅本地，HTTP/HTTPS 与多入口 Cookie 恢复原契约。
Security：GET 仍不注销，POST 保留当前 CSRF，表单提交后再次校验客户端启用状态和精确登记回跳，不采用任意 URL。
Compliance：保留此前工作区修改，不改真实登记、凭据、运行镜像；删除本次合成票据夹具及其废弃说明。

## Code review round 1 — 2026-12-25

Stage: PR review。Reviewed SHA: `60a6b0d1cfadcde206a984b2dc7434a592a1096c`（该基线至当前工作区 diff HEAD，包含本功能 untracked，未含 ignored deploy/.env）。Depth: Standard，依据 REVIEW.md。本次同时交付 kiri-https 和 bff-iam-logout 的最新已确认方案。

- 独立 reviewer 对各仓分别执行 Bugs、Security、Compliance 三遍；两仓均无 Important、Minor、Nit，重复抑制 0。
- fresh-context verifier 核对空 surviving finding 集及实际 diff/验证日志，确认无范围遗漏；rejected 0。
- 不重新要求用户已否决的 HTTPS-only、票据/Redis 或新 Cookie 协议。回跳、CSRF、用户身份和出站保护按已确认方案保留。
- 全部变更 Java Checkstyle：Boot 0，Cloud 修正 2 个重复 import、1 个无用 import 和内部 enum 的 @since 后为 0；这些由 linter 负责，不作为 Code finding。行为验证沿用刚完成的功能回归；只做导入/Javadoc 修正，没有功能变化。

### Recurring
本轮没有 surviving finding，未新增需要编码的重复缺陷类。已有编码包括 AGENTS.md 的敏感材料/配置约束和 Checkstyle 的导入及 Javadoc 规则，未修改评审策略或相关 eval。

用户已明确授权“提交推送合并”；不将代理评审当作人类 gate 自批。通过 PR 的实际检查后再按该授权合并。
