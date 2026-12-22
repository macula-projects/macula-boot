# Intent: 中间件运维只看当前环境的生效配置
Author: Rain. Status: accepted.

## Problem
服务正在使用数据库或 Redis，运维页却因 Nacos 文件没有单独声明连接而显示未配置。重复选择环境还可能让查询或变更指向其他环境。

## Proposed outcome
选择当前租户的服务后，直接查看它在当前环境实际生效的数据库、Redis 和 RocketMQ 连接。从实例监控进入时沿用该实例。页面取消环境选择，接口也不能指定其他环境。区分未配置、无法核实和实例间配置不一致。

## Affected users and systems
租户运维人员、Admin、Governance 和接入的业务服务。

## Constraints
本修订取代原需求中“三类连接只取自 Nacos”的限制。保留租户隔离、凭据保护、变更确认和已有权限管理。关闭 Flyway 自动执行的服务仍支持人工迁移。生产 DML 只导出交运维。

服务完全离线且无法核实当前生效连接时，保留发布制品的离线 SQL 提取，暂停需要连接的操作并说明原因。此时不使用历史连接或其他环境的配置。

## Open questions
无。
