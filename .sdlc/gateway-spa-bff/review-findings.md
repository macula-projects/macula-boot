# Gateway SPA BFF 评审记录

## Plan

默认 `codex-plan-review` 未安装，使用独立 `sdlc-reviewer` 子代理执行 Plan pass。评审结果用于修订计划，实施仍需人工确认。

### 第 1 轮

- `plan.md:14` — Important — 入口路径清单无法约束实际路由目标 — 增加实际 route ID 与目标校验，验证变更后的拒绝行为。已修订。
- `plan.md:10` — Important — 静态示例缺少可启动的授权服务器、MFA 和业务 API 测试服务 — 列明共享测试服务、手动入口和示例配置。已修订。
- `plan.md:17` — Important — 既有安全链和路由 CORS 配置可能向跨域放行会话及 CSRF 数据 — 明确独立同源策略和双层 CORS 边界，补充允许旧入口跨域的回归条件。已修订。

### 第 2 轮

- `plan.md:10` — Important — 示例用户接口默认强制加密与签名，静态 SPA 无法直接到达用户授权及 MFA — 在隔离示例 profile 移除该接口的加密签名匹配项，保留用户和 MFA 准入。已修订。首轮三项修订已通过复查。

### 第 3 轮

独立评审确认示例 profile 修订关闭了第 2 轮问题，本轮无新增发现。

### 全 HTTP API 路由修订，第 1 轮

- `plan.md:15` — Important — 原路径校验一律拒绝编码字符，使部分既有 API 路径无法使用 BFF — 明确采用兼容 Gateway 的路径分段语义，覆盖正常编码与歧义路径。已修订。
- `plan.md:17` — Important — 服务发现目标校验仅识别 `lb://`，遗漏 Gateway 支持的显式 HTTP/HTTPS 协议前缀 — 增加 scheme prefix 解析及相应测试。已修订。

### 全 HTTP API 路由修订，第 2 轮

独立评审确认正常路径编码和服务发现协议前缀两项修订均已覆盖，本轮无新增发现。

## Deploy

依据 REVIEW.md 执行 Bugs、Security、Compliance。评审基线为 `437a892a4952b182095d14724a40edca64152958`。

### 第 1 轮

范围为提交前完整工作区变更。三项经独立验证，重复 0 项，驳回 0 项。Compliance 未发现适用问题。

- Important。BFF SPA 域名拦截已有浏览器建立加密和签名请求所需的元数据。已恢复两个精确的同源只读 GET 入口，集成测试验证实际签名和加密响应。
- Important。BFF 会话调用已有 URL 豁免路径时仍要求角色，导致已有 API 授权不一致。已复用原 URL 匹配器并保留会话认证。
- Minor。BFF 返回空的 URL 授权拒绝响应。已复用原 401 业务响应处理器。

### 第 2 轮

范围为第 1 轮的兼容性修订。三项均已关闭，重复 0 项。

- Minor。示例入口需要显式转发两个元数据端点。已更新 Nginx 与接入文档。
- Pre-existing。Cloud 与 Alibaba 示例的默认 `CryptoService` 为每个进程独立生成 SM2 密钥。部署文档记录共享密钥或代理亲和性要求。集成测试从处理加密请求的实例获取公钥。
