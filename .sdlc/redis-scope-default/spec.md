# Spec: Redis 运维无需前缀配置 (from intent.md 2026-12-23)
Status: accepted.

## Source intent
按已确认的意图和最新反馈，移除整库开关，取消运维范围前缀配置。

## Requirements
1. 普通 Redis 和 Gateway 的 sysRedis 各自管理当前连接选定的逻辑库，无需配置开关或前缀。
2. 打开页面即可浏览 Key 目录。保留可选的前缀搜索和精确查找。
3. 清理 Compose、配置示例和文档。本机 .env 只删除两个 Redis 整库开关及对应说明。

## Non-goals
不改变业务 Key、Redis 连接、逻辑库选择、租户权限、脱敏、单键确认或 RocketMQ 规则。不增加批量操作，不部署。

## Design
Boot 只提供生效连接信息。Governance 校验租户、实例和连接后，允许在该逻辑库内查看 Key、修改单键 TTL 或删除单键。无法核实连接时拒绝操作。

## Data and interfaces
两路 Redis 管理快照移除 dedicated 和 prefix 字段。保留页面搜索参数，公开 API 和数据库结构不变。

## Flagged concerns
- 共享库：取消旧前缀限制后，同库其他服务的 Key 也在操作范围内。依赖前缀隔离的环境须在升级前分库或分实例，原 blocking 项已由 Rain 明确接受。
- 版本混用：旧 Governance 可能拒绝新快照，需协调升级，non-blocking。

## Verification strategy
用隔离 Redis 验证零配置浏览、目录和搜索、单键操作、跨库和跨租户拒绝。核对 Compose、.env 差异及 RocketMQ 回归。
