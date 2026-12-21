# Plan

本记录仅针对 2026-12-19 改名和框架适配补充。两仓未指定额外计划审查器，当前未安装 codex-plan-review，按 sdlc-build 回退为只读 sdlc-reviewer，最多三轮。原应用治理审查见 Cloud 同路径记录。

## 第 1 轮

审查 plan.md 第 87 行起。改名文件与引用一致。未重复报告既有 4 项。下面三项已写入本次补充约束。

- plan.md:124 — Important — 同 JVM 同名 RPC 节点会合并方向 — 通过 Dubbo 官方前缀和实际方向核验，缺证据禁用新增和改写，验证双向及冲突。
- plan.md:127 — Important — Web 来源解析器可能被误用作 RPC、消息来源依据 — 仅允许有来源证据的 Web 入站使用该操作，测试混合目录和发布拒绝。
- plan.md:126 — Important — 将 HTTP 5xx 变为结果值时可能漏记熔断异常 — 退出前记录一次脱敏故障并保留业务结果，覆盖正常未命中、异常计数和开路。

## 第 2 轮

仅复核 plan.md 第 140–144 行，前轮三项均有处理方式和验证场景，重复抑制 3 项，无新增发现。框架适配补充待工程师确认。

## 第 3 轮

仅复核用户新增的 Apache HttpClient、gRPC 范围。重复抑制 3 项，新增 1 项。已达到本轮计划审查上限。客户端接法需要调整，已列入计划，尚未实施和验证。

- plan.md:151 — Important — gRPC 客户端 start 同步失败且无关闭、取消通知会占用 Sentinel 并发配额 — 调整客户端适配层并验证失败清理、终止竞态及后续调用。

## 第三方 Feign 与 HTTP 适配器迁移 · Plan

前一次三轮审查处理的是已实施的框架适配。本节只审后续新增的第三方 Feign 迁移。沿用两仓 REVIEW.md，未安装 codex-plan-review，按 sdlc-build 回退至只读 sdlc-reviewer。每轮仅做 Plan，最多三轮。

### 第 1 轮

计划对象 fa8342de932be4c448ced27fa21f99779e3caf5f 第 166–200 行。重复抑制 0 项。两项均通过核对本地依赖源码确认，处理和验证约束已追加至计划。

- plan.md:183 — Important — Feign 传输错误绕过 ErrorDecoder，可能在异常中保留含授权码与密钥的 URL — 在 Sentinel 两种状态下都使用外部调用边界转换异常，断言日志、异常链和快照无敏感信息。
- plan.md:197 — Important — 关闭连接重试后 OkHttp 对 503 和 Retry-After 为 0 的响应仍会重发 — 专用传输阻止这类后续请求，以真实客户端和回环端点验证 GET 和授权码 POST 各只发一次。

### 第 2 轮

计划对象 58f85c95e64cbe6acf2c6fa29bc532c7be46bb98，仅复核新增的第 202–206 行。第 204 行包含异常脱敏及验证，第 205 行包含阻断自动重发及验证。重复抑制 2 项，新增发现 0 项。仅完成计划审查，未验证本次迁移代码。

## Code · 服务治理与依赖监控联合交付

2026-12-20。第 1 轮覆盖 `8e7e7588..8bc55a97`。每轮独立检查 Bugs、Security 和 Compliance，由另一位审查者核实发现。以下位置均以发现时源码为准。

### 第 1 轮

- ExternalFeignConfiguration.java:125 — Important — SpringEncoder DEBUG 会输出 DTO 和集合中的凭据。改用应用 JSON 映射器，回环校验实际请求以及日志。
- ExternalFeignClient.java:84 — Minor — 错误响应过大会抹去 4xx、5xx 分类。仅丢弃超限正文，验证原 HTTP 状态和 Sentinel 异常计数。
- SqlTemplate.java:133 — Important — 函数、行值与子查询可能暴露凭据列。采集和复核统一按列处理，保留普通值。
- OperationCredentialMask.java:127 — Minor — API Key 与 HMAC 用户索引中的普通用户名被当作凭据。增加命名空间和用户名回归用例。

### 第 2、3 轮

第 2 轮仅查上述修复及测试，抑制重复 4 项。SqlTemplate.java:166 — Minor — 长度条件被合并统计。保留五种内置长度函数的比较阈值。第 3 轮仅查该例外和测试，抑制重复 1 项，无新增。三轮到上限。各轮 Nit 0/5，核验驳回 0，Compliance 无独立新增发现。原问题均已修复。

## Recurring

沿用 REVIEW.md 的 Security 检查和既有敏感日志约束。第三方请求日志、异常和指标均以回环回归测试约束。SQL 采集与二次校验共用测试样本，覆盖凭据及普通值。

## Plan · 下游调用累计统计补充（2026-12-21）

第 1 轮，仅评审同目录 plan.md 中本次补充。两仓未指定额外计划评审器，未安装 codex-plan-review，按 sdlc-build 使用只读 sdlc-reviewer。上限三轮，实际一轮，无新增发现，重复抑制 0 项。此次评审不涉及源码与实施验收。

- Boot 计划 SHA-256 `4c4a2ccbf58b2051295fbdd5865973cc21388cc4940600057d3d86a74ff88e18`。
- Cloud 计划 SHA-256 `608ac87dcbdbc1589ddc0c085283f67599bdac15a4b2640e19e37f13beeaae94`。

## Plan · 首次请求前配置限流、熔断（2026-12-21）

两仓 REVIEW.md 未指定 Stage 3 评审器，未安装 codex-plan-review，按 sdlc-build 使用只读 sdlc-reviewer。仅评审新增计划，最多三轮，实际三轮，行号相对补充段。此记录不代表实现或验收。

### 第一轮

补充段 SHA-256 `ae987d08f04a64d5d4d8b9b496c467eab6f67a468e7ec4e4960d780d7b9f72e8`，新增 3 项，重复抑制 0 项。

- plan.md:13 — Important — 单台 OpenAPI 和其他接口不能证明所有实例的目标映射 — 逐实例核实目标 MVC 映射、拦截器和命名规则。动态前缀限定在已核实入口，歧义时只读。
- plan.md:14 — Important — 关闭 Feign 保护仍存在静态接口声明 — 核实适配器启用和实际绑定，覆盖显式关闭。
- plan.md:14 — Important — gw-flow 包含参数规则 — 前后端区分普通限流与带 paramItem 的规则，增加直接提交和回滚验证。

### 第二轮

仅审增量，SHA-256 `f2beb4df9803a8e9cd97d53f9587ec4ece18bfd8cb97eb8c43809e79c1fc05b0`。首轮三项已纳入方案，新增 0 项，重复抑制 3 项。

### 第三轮

仅审增量，SHA-256 `cb8320d180c964f08c095f2c81b04413afc11dd4344f5be50e8284b8ac655133`。明确可选 MVC 编译依赖和验证文件，新增 0 项，重复抑制 3 项。
