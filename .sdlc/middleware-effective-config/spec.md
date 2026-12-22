# Spec: 中间件运维只看当前环境的生效配置 (from intent.md 2026-12-22)
Status: accepted.

## Source intent
[Rain 已确认的补充需求](intent.md)，替代原中间件运维的连接来源和环境选择约定。

## Requirements
1. 只选服务即可查看当前租户、当前环境的数据库、Redis 和 RocketMQ。去掉环境选择和手填离线服务名。从监控进入时保留所选实例和页签。
2. 采用目标实例实际生效的配置，包括打包配置、Nacos、环境变量和启动参数的最终覆盖结果。区分未配置、未接入、无法核实、共享范围不明和实例配置不一致。
3. 在「服务治理 → 平台接入」的监控访问下增加独立的「中间件运维访问」。沿用开关、配置状态、用户名、密码和统一保存。访问账号由当前租户的服务共用，保存不更改各服务端账号。
4. 服务在线但关闭 Flyway 自动执行时仍能预览、导出和确认迁移。完全离线时保留制品离线提取。生产 DML 只导出。

## Non-goals
不改配置管理页、启动迁移行为、网关授权或角色。不给浏览器提供连接串、账号和密码，不提供任意配置查询或 SQL 执行入口。

## Design
- Governance 复用当前租户的实例发现、管理端口、进程归属与修订校验。Nacos 用于服务发现。连接只取目标实例按 [Spring 规则](https://docs.spring.io/spring-boot/4.0/reference/features/external-config.html) 解析的固定属性，覆盖默认库、多数据源、Flyway、Redis、RocketMQ 和资源范围。保留现有脱敏配置视图。无法确认的自定义连接不猜测。
- 在 Boot 增加默认关闭的[只读管理端点](https://docs.spring.io/spring-boot/4.0/reference/actuator/endpoints.html)。仅独立管理端口的中间件运维身份可读。OpenAPI 与监控身份均不可读，中间件运维账号不能读取文档或监控内容。按租户、服务和环境隔离专用密钥，使用标准 [JWE](https://www.rfc-editor.org/rfc/rfc7518.html) 加密响应，绑定一次性请求、进程和短有效期。Governance 校验后仅在内存中使用。禁止明文回退、缓存、日志和审计正文。密钥独立交付，不复用监控口令。
- 三组账号名称忽略大小写后须互不相同。平台保存时仅当租户、连接目标和用户名未变才可留空保留密码，关闭后保存清除对应凭据。保留旧客户端省略字段时的兼容行为，换目标不沿用旧凭据。复用既有加密、修订与脱敏机制，密码不回显。无独立账号时明确引导配置，禁止回退其他账号。
- 服务端核对 Governance 和目标的激活环境，现有 docker 与 local 组合归为 docker。环境不明确或不同则拒绝。多实例配置一致时自动使用，存在差异时提示选择当前环境的具体实例。未能核实全部实例时不能把部分结果视为一致。实例变化、配置刷新或凭据轮换后，旧确认失效。
- 保留共享资源范围、地址校验、五分钟预览、幂等回执和迁移包校验。离线时明确提示无法连接，无需连接的 SQL 提取仍由发布工具完成。

## Data and interfaces
- 现有 24 个业务接口路径不变。目录传 service 和可选 instanceId，后续操作绑定返回的目标及修订。移除 profile 入参，旧请求带环境时拒绝并提示刷新。切换租户、服务或实例时清除详情和预览。
- 新增内部 GET /actuator/middlewareconfig，仅接受一次性请求标识。System、IAM、Gateway、Governance、TinyID 及接入服务按需启用。Governance V6 在 gov_platform_connection_tenant 增加可空的 middleware_username 和 middleware_password_cipher 及成对约束。旧租户默认关闭。平台接入沿用原接口，读取只返回用户名及密码是否已配置，保存允许传入新密码。无新增表。先升级 Boot 和业务实例，再切换 Governance、Admin。

## Flagged concerns
- 接入与信任边界: 治理服务需要短时使用实际连接凭据。原设计复用监控身份。本次改为独立访问账号，须同步配置各服务的管理端口并先应用 V6。已确认的专用密钥继续用于加密响应，由部署流程只读交付，页面不管理密钥，blocking
- 共享资源: 现有本地服务提供 Redis 连接，未声明租户键范围。能识别连接，但范围明确前不能浏览或修改共享数据，non-blocking

## Verification strategy
1. 验证平台页开关和状态、密码留空保留、换目标与关闭、三组同名拒绝、加密存储、旧客户端、升级以及三个身份互相隔离。
2. 用真实 Spring 实例验证没有 Nacos 连接文档也能识别连接，覆盖环境变量覆盖、配置刷新、多实例差异、旧实例、离线与跨租户拒绝。验证端口、身份、错密钥、重放、脱敏和旧确认失效。
3. 隔离验证三类中间件、关闭自动迁移、生产 DML 限制及离线提取。浏览器验证无需选择环境、从监控定位实例、切换清理和异常提示。
4. 按两仓 AGENTS.md、架构、Starter、后端、前端、测试、依赖和部署规则及 REVIEW.md、bands.yaml 执行 Maven、Checkstyle、Vitest、构建与 Cypress，分别记录真实依赖和模拟结果。
