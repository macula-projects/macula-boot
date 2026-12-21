# Sentinel 拦截与第三方熔断 Mock · 计划审查

## Plan · 第 1 轮

2026-12-20，Boot 草稿 aa4681bb、Cloud 草稿 0bc9f0fa。REVIEW.md 未另指定 Stage 3 审查者，未安装 codex-plan-review，按 sdlc-build 使用只读 sdlc-reviewer。仅 Plan，重复抑制 0，同类合并。Cloud 对应的发布边界与前端请求见同名审查记录。

- plan.md:20 — Important — Sentinel 1.8.9 的 NacosDataSource 不公开 ConfigService，变更记录可能包含连接属性与正文 — 改为复用公开参数，独立 SDK 监听器，捕获无效内容及日志验证。
- plan.md:21 — Important — Nacos Client 3.1.1 普通读取可能回退到本地快照，离线重启可能恢复已撤销内容 — 先验证远端并注册监听，处理离线及撤销竞态，覆盖旧快照与重连。
- plan.md:20 — Minor — 作者核对 Cloud 发布器只接受数组，顶层版本对象无法原样更新 — 改用数组，每项自带契约版本，空数组代表停用。

首轮意见已写入修订稿，未进行源码实施或人工批准。

## Plan · 第 2 轮

仅审查上一轮以来的改动。Boot 44014fe3、Cloud 28c04259，重复抑制 6 项，新增 1 项，未启动代码审查。

- Boot plan.md:17 — Minor — 未分类的 Sentinel 拒绝使用 503 / 99999，Admin 原分支可能继续误报认证故障 — Cloud B 已改为按已知来源区分降级、认证不可用和通用提示，补充普通 503、503 / 99999、503 / C0402 与认证依赖 503 的验证。

两轮结束，已在计划内处理，不代表已通过运行验证或人工批准。

## Plan · 2026-12-21 熔断抽屉自定义 JSON 返回值

两仓 REVIEW.md 未指定 Stage 3 专用评审器，未找到 codex-plan-review，按 sdlc-build 使用只读 sdlc-reviewer。仅 Plan，最多三轮。覆盖相同的跨仓补充段。

### 第 1 轮

补充段 SHA-256 `d883ad5115a234f80a672714bc1d8d85382d53f52b3434ae684336eebbb4d166`。3 项，重复抑制 0 项，全部采纳。

- 补充段:15 — Important — 部门查询包含 {id}，原约束不支持真实方法签名 — 增加固定模板与显式命名路径参数的一对一核验及回归用例。
- 补充段:17 — Important — 单凭静态目录无法证明 Feign 接受 Mock — 要求实际保护适配器使用相同注册表，覆盖关闭、替换和缺少依赖。
- 补充段:18 — Important — 当前全部实例加载的版本可能是其他人发布的另一版 — 首步预览返回规范化候选摘要，再与重读结果和实例逐个比较，补并发测试。

### 第 2 轮

补充段 SHA-256 `1245dad49c25ed29b90172f4947c62b2d210c17e453bcf2a5ceb440940b611ae`。只评审前述增量，首轮 3 项已补齐，新增 0 项，重复抑制 3 项。实际共两轮，未进行源码验收。

## Plan · 2026-12-21 下游熔断直接填写返回内容

沿用两仓 REVIEW.md。Stage 3 未专门指定评审器，未找到 codex-plan-review，按 sdlc-build 使用只读 sdlc-reviewer。仅 Plan，最多三轮。以下行号相对同名补充计划段落。

### 第 1 轮

草稿 SHA-256 `3fc58b3efba6e87086f69a9577f1db7ecbc20beed15673a31ccfcc9d97bf7b49`。重复抑制 0 项，三项均纳入修订。

- 补充段:11 — Important — 仅声明的接口在聚合和下拉中被过滤，首次配置选不到 — 将 RuleForm.vue、resourceCatalog.js、sentinelResources.test.js 列入计划，拆分编辑与发布状态，并覆盖零流量从全部规则进入。
- 补充段:17 — Important — 旧 JSON 协议不能证明 POST 属于只读查询，升级整组版本会使已有 v1 配置失效 — 保留旧 GET 版本，新增只读 POST 专用标记，双端严格验证并测试混部、方法错配与升级。
- 补充段:18 — Important — 相同的部门静态详情可能替换真实授权根 ID — 校验详情对应当前授权根，增加多根冲突回归。

### 第 2 轮

修订稿 SHA-256 `921de222df256921f4921f094c99c8d8861f13760d6edcf34fd80a6b3979c3cc`。仅复核增量，首轮三项均已补齐，重复抑制 3 项，新增 0 项。共两轮，未进行源码验收或测试。

## Plan · 2026-12-21 仅在熔断拒绝时返回自定义 JSON

两仓按 REVIEW.md 和 sdlc-build 做 Plan 评审。未指定其他 Stage 3 评审器，codex-plan-review 不可用，改用只读 sdlc-reviewer。最多三轮，实际两轮。行号相对补充段。

### 第 1 轮

草稿 SHA-256 `1036e643ad149e141fc4c8444083118a4bbceb8ec487090cd2bd1ab91de77d3c`，同类合并，重复抑制 0 项。

- 补充段:21 — Important — 同名旧版声明不能证明实例可解析新 JSON — 由快照自动区分，仅对旧版不能处理的新内容核验兼容性。
- 补充段:14 — Important — 通用配置全文脱敏可能把普通响应说明当作凭据而拒绝 — 补充 ConfigPublication 和 ConfigPublishTest 的专用结构处理和预览、确认、回读测试。
- 补充段:15 — Important — 对空列表擅自修改部门选择会改变分页和授权逻辑 — 按用户明确纠正，撤销业务层改动。只在原调用处返回 JSON，业务解析、502、空部门、权限和选择逻辑维持原状。

### 第 2 轮

修订稿 SHA-256 `ec87599f5f9feb6fee01ffd86f0c0c84bff7f91df3387ad5c137fd143f347ff0`。复核修订增量，重复抑制 3 项，新增 0 项。尚未进行本次实现或验收。

## Round 1 — Code — 8199dc22580e81356c02caad57b97a556a605c72

本次按 REVIEW.md 进行 Standard 深度的 Bugs、Security、Compliance 检查，评审器为 sdlc-reviewer，上限 3 轮。范围为本轮功能分支的完整变更，包括 console-and-protection 及 application-governance 补充计划。

Minor（Bugs）`SentinelResourceIntrospector.java:394–407` 对超过 256 条的有效 MVC 映射静默裁剪。独立复核确认。已单列 `webMappingTruncated`，治理页面合并显示目录提示，保留外部调用契约的独立判断。补充去重后 256、257、重新降至 256 条的同实例回归。无 Important、Nit 或 Pre-existing 项。Security 与 Compliance 未发现额外问题。

报告 1 项，重复抑制 0 项，独立复核排除 0 项。

### 验证记录

- Java 17 下执行 `mvn -o -fae verify`，56 个模块，`BUILD SUCCESS`。816 项通过，11 项按外部依赖条件跳过。Redis 使用本机独立进程，在临时副本替换测试端口。
- 变更的 34 个 Java 文件执行 `mvn -N checkstyle:check`，结果为 `You have 0 Checkstyle violations.`
- MVC 和 Gateway 回环各 3 项，Feign 回环 3 项、HTTP 4 项、订阅 4 项、注册表 7 项、计数器 3 项均通过。覆盖业务优先、无额外请求、实际 HTTP 错误、普通限流、半开探测和撤销。专用文件监听与乱序通知使用隔离测试，未向实际平台发布规则。
- 未改审查策略、技能、钩子或评审器定义，无对应评测变动。

### Recurring

敏感请求信息进入异常、日志或快照的问题由 REVIEW.md 的 Security 检查及 ExternalFeignConfigurationTest、SentinelExternalFeignIT、SentinelSnapshotIT 约束。

## Round 2 — Code — d491bc0ab8f0f2284d413043dabe5f7a1ad923c7

范围为从 `8199dc22` 至本轮代码提交的增量。sdlc-reviewer 依照 REVIEW.md 进行 Standard 深度的 Bugs、Security、Compliance 检查。已修复上一轮的 1 项 Minor，去重后超过 256 条才按本次快照单独提示 MVC 截断。

无新增问题，重复抑制 1 项，无需交由独立复核判定的新发现。第 1 轮 Recurring 所列机制继续适用。

### 复验

- Java 17 下执行 `mvn -o -fae verify`，56 个模块，`BUILD SUCCESS`。817 项通过，11 项按外部依赖条件跳过。Redis 使用本机独立进程，在临时副本替换测试端口。
- 变更的 34 个 Java 文件执行 `mvn -N checkstyle:check`，结果为 `You have 0 Checkstyle violations.`
- MVC 和 Gateway 回环各 3 项，Feign 回环 3 项、HTTP 4 项、订阅 4 项、注册表 7 项、计数器 3 项均通过。覆盖业务优先、无额外请求、实际 HTTP 错误、普通限流、半开探测和撤销。专用文件监听与乱序通知使用隔离测试，未向实际平台发布规则。
- 未改审查策略、技能、钩子或评审器定义，无对应评测变动。
