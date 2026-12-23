# Spec: 中间件配置访问账号与当前生效配置 (from intent.md 2026-12-22)
Status: accepted.

## Source intent
[当前环境生效配置](intent.md)。Rain 明确用平台连接新增的账号和密码替代单密钥。

## Requirements
1. 平台接入新增「中间件配置访问」开关、用户名、密码和状态，与监控、OpenAPI 并列，统一保存。
2. 只选服务。读取当前租户、当前环境运行实例生效的数据库、Redis 和 RocketMQ 连接。从监控进入保留实例和页签。
3. 保留手动迁移、完全离线时的制品 SQL 提取、生产 DML 只导出，以及其他已交付的运维操作。

## Non-goals
不增加平台用户、业务角色或接口权限。不新增 JOSE 依赖、专用密钥或密钥文件。不改监控、OpenAPI 原有访问范围、配置管理和启动迁移行为。

## Design
2026-12-23 按 Rain 指定的读取方式补充。沿用中间件专用管理身份和实例核实流程，按需获取本应用 db/migration 下的 B、V、R SQL 清单与单个脚本。脚本原文只走已审计的 SQL 详情接口。对照进程、修订、清单和文件摘要，不读依赖包。实例脚本仅查看，独立发布包继续用于迁移和导出。IAM 共享库由 System 提供。Redis 在本机使用明确的整库范围，其他环境独立声明。

- Governance 通过注册中心发现归属已核实的健康实例，用独立账号以 HTTP Basic 访问固定管理端口的 GET /actuator/middlewareconfig。服务端按需配置同组账号密码，仅允许该账号读取此端点，不回退监控账号。普通配置视图保持脱敏。
- 服务按白名单提取 Spring 当前生效值。校验服务、环境、实例、进程、刷新序号和单次请求标识。全部实例一致时自动使用，否则只允许选择已核实的实例。变更后旧确认失效。
- 仅同租户、同目标、同用户名可留空保留密码，关闭保存清除。三组账号不得重名。沿用 CryptoField 加密入库和修订控制，响应、日志、审计不回显密码或连接详情。

## Data and interfaces
沿用平台接口，保存 middlewareUsername、middlewarePassword，查询返回用户名与 middlewarePasswordConfigured。V6 增加两个可空配对字段。24 个业务路径不变，传 service 和可选 instanceId，拒绝指定 profile。

## Flagged concerns
- 管理网络: Basic 和返回的实际凭据需要受保护的传输。沿用现有隔离管理网络，生产需由 TLS 或加密网络保护。接入服务须配置匹配的账号密码，平台保存不替服务改密码，blocking
- 共享资源: Redis 和 RocketMQ 范围不明时禁止操作，non-blocking

## Verification strategy
按两仓 AGENTS.md、架构、Starter、后端、前端、测试、依赖和部署规则及 REVIEW.md、bands.yaml 验证账号隔离、升级与回退、无 Nacos 文档、多实例和刷新、跨租户拒绝、三类中间件实测、离线提取、生产 DML 和页面交互。
