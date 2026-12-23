# Plan: Redis 运维无需前缀配置 (from spec.md 2026-12-23)
Status: accepted

## Files that change
Boot 仓库清单，另一仓见同名计划。
- `macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-management/README.md`
- `macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-management/src/main/java/dev/macula/boot/starter/cloud/management/EffectiveConnections.java`
- `macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-management/src/test/java/dev/macula/boot/starter/cloud/management/EffectiveConnectionsTest.java`

## Order of work
1. Boot 的 EffectiveConnections 移除两路 Redis 范围字段的读取和快照白名单，保留普通连接及 Gateway 两路实际绑定、无效连接拒绝和 RocketMQ 独占规则。
2. Governance 按已核实连接的当前逻辑库确定范围。移除运维范围前缀依赖，保留现有响应结构、字面搜索、目录、精确查找、脱敏、单键预览确认和租户、实例、修订校验。客户端不得改选逻辑库。
3. Admin 清理两种语言的范围配置提示和旧前缀展示，保留两路切换、目录与搜索。同步文档和 Compose 示例，最后仅删除本机 .env 的两个 Redis 整库开关及说明，其他内容不变，不提交 .env。
4. 使用现有 Maven、Vue、Cypress 和隔离 Redis 验证。不改运行库、不切换镜像。

## Risks
共享库内不同服务的键可见且可单键操作，依赖前缀隔离的环境须先分库或分实例。新旧快照可能不互认，升级时协调切换 Boot 应用、Governance 和 Admin。回退须恢复配套版本和原范围配置。无数据库迁移。保留工作区已有修改。

## Proof
- EffectiveConnectionsTest、MiddlewareConfigEndpointIT 验证无配置可用、旧字段不进入快照、无效绑定拒绝。MiddlewareTargetsTest、MiddlewareInstancesTest、MiddlewareEffectiveConfigIT 验证双连接、跨租户拒绝、实例或连接修订失效。RocketMqOperationsTest 和目标解析回归覆盖 RocketMQ 独占规则。
- RedisOperationsTest 和 RedisOperationsIT 在独立测试数据上验证目录、分页、字面搜索、精确查找、脱敏、TTL 与单键删除。两个逻辑库使用同名键，核对跨库请求和引用无法越界，另一库保持不变。
- Admin 构建和 middleware.cy.js 验证零配置浏览、切换、搜索、双语提示和单键确认。用占位变量渲染 Compose，核对两个开关消失，静默比对本机 .env 只删指定行。
