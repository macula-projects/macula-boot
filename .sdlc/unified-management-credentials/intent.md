# Intent: 统一管理端口账号
Author: Rain. Status: accepted.

## Problem
OpenAPI、监控和中间件运维各用一组管理账号，部署和租户配置都要维护三组凭据，轮换密码时容易漏改。

## Proposed outcome
Docker Compose 通过 `MACULA_SECURITY_MANAGEMENT_USERNAME` 和 `MACULA_SECURITY_MANAGEMENT_PASSWORD` 向各服务注入一组管理凭据，`application.yml` 不再声明管理账号或密码。

Admin 的平台连接页按租户只填写一组目标环境的管理凭据。Governance 用当前租户的这组凭据读取 OpenAPI、监控和中间件信息，支持跨环境管理。

## Affected users and systems
部署和运维人员、Macula Boot、System、IAM、Gateway、Governance、TinyID、Seata 和 Admin。

## Constraints
统一账号只能访问各服务已开放的管理端点。保持租户隔离、业务授权和健康探针行为。缺少租户凭据时禁止回退到 Governance 自身或其他租户的凭据。已保存的密码不回显、不写入日志。Nacos 和中间件自身的账号保持独立。

## Open questions
无。
