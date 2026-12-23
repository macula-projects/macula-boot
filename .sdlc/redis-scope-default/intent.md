# Intent: 简化 Redis 运维范围配置
Author: Rain. Status: accepted.

## Problem
排查当前 Redis 逻辑库里的 Key 时，普通连接和 Gateway 的 sysRedis 各需要一个整库开关。漏配开关且未指定前缀时，运维页无法查看或操作 Key。

## Proposed outcome
所有环境移除这两个开关。每条连接独立判断范围，未配置前缀时允许在当前逻辑库内检索、查看和执行已有单键操作。配置了前缀时，只允许访问该字面前缀下的 Key。

## Affected users and systems
使用 Governance 的运维人员、各服务的 Redis 连接和 Gateway 的 sysRedis。多个服务共用逻辑库时，无前缀的连接能看到同库其他服务的 Key。

## Constraints
保留租户、实例、连接、权限、脱敏和单键操作限制。不得因配置解析失败扩大范围。不改变业务 Redis 连接、数据库选择或 RocketMQ 规则。清理本机 .env 中对应的两个开关，保留其他配置。

## Open questions
无。
