# Spec: 统一管理端口账号 (from intent.md 2026-12-23)
Status: accepted

## Source intent
[已确认需求](intent.md) 规定服务端由 Compose 注入一组凭据，Governance 按租户使用 Admin 中保存的目标环境凭据。

## Requirements
1. 六个服务只接收 `MACULA_SECURITY_MANAGEMENT_USERNAME` 和 `MACULA_SECURITY_MANAGEMENT_PASSWORD` 这组管理凭据。移除各服务 application.yml 中的管理账号和密码，保留管理端口、启停和探针配置。
2. 同一账号可读取各服务已开放的 OpenAPI、监控和中间件端点。业务权限、Nacos 和中间件自身的认证保持独立。
3. Admin 平台连接页按租户只显示一组管理凭据。缺少凭据时提示配置，禁止借用本机、其他租户或旧账号重试。

## Non-goals
不新增端点，不改变业务登录，不修改已执行的迁移。本阶段不轮换真实密码、不改运行库、不部署。

## Design
按 2026-12-23 用户修订“别兼容了”，删除分账号模式、旧构造器和旧配置映射，不增加模式开关。Boot、IAM 和 Gateway 只注册一个管理身份，启用认证却缺少完整凭据时拒绝启动。保留独立端口、端点白名单和显式开放 middlewareconfig 的条件。
Governance 每次发送凭据前核验当前租户、连接修订、注册实例及管理地址归属。三类调用共用凭据，继续分别检查操作权限。配置、日志、审计和错误响应均不暴露密码。

## Data and interfaces
GET/PUT `/api/v1/platform` 改用 `managementUsername`，写入用 `managementPassword`，读取仅返回密码状态 `managementPasswordConfigured`。同租户、同目标、同用户名可留空保留密码，显式清空则停用。旧表单提交时提示刷新。
Governance 新增 V9，给 `gov_platform_connection_tenant` 添加成对可空的 `management_username` 和 `management_password_cipher`，沿用 CryptoField 加密和修订校验。旧列保留供回退，新版不读取旧凭据。

## Flagged concerns
- 配置切换: 原 OpenAPI 使用的 Spring 属性名与统一账号相同。升级前需清查外部配置，移除原文档账号绑定，避免沿用旧凭据扩大访问范围，non-blocking
- 账号合并: 一组凭据覆盖原三类权限，取代旧设计的身份分离要求。请评审人确认接受该范围，并限定在受保护的管理网络使用，blocking
- 升级切换: 建议不自动提升任何旧账号。运维需同步切换服务、Governance 和 Admin，并为每个租户重新填写一次。配置完成前相关读取暂停。请评审人确认 V9 和重新填写方案，blocking
- 回退: 旧列保留旧密文，回退需同时恢复匹配的旧服务配置和版本。旧列清理另行安排，non-blocking

## Verification strategy
依据两仓 AGENTS.md、架构、Starter、后端、前端、部署与测试规则及 REVIEW.md、bands.yaml，验证 Compose 注入、六服务允许和拒绝路径、仅旧变量时无法认证、原专用账号无法访问、探针、租户隔离、修订冲突与脱敏。在隔离库验证全新安装和 V8 升级，验证 Admin 中英文表单保存、保留、清空及三类调用。
