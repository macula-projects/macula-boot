# Intent: Macula 网关路由管理与内部 API 发现
Author: 待需求发起人确认. Status: accepted.

## Problem

管理员缺少从可信服务发现接口、可视化编辑路由以及审计发布和回滚的统一入口。运营需要在发布前明确变更影响，并判断 Gateway 是否收到配置。业务端口和管理端点共用暴露边界时，文档可能经 Gateway 泄露。

## Proposed outcome

服务仅在独立的受保护管理端口提供 OpenAPI。管理员能从 Nacos 服务中发现已文档化的 API，按服务、目录和 Path + Method 生成路由，也能配置 WebSocket 路由。保存只更新 MySQL 草稿，显式发布才把完整配置同步 Nacos，各 Gateway 实例动态更新。管理员能查看差异、发布历史和同步状态，并将历史快照回滚为新版本。

## Affected users and systems

平台管理员、发布人员、运维与监控人员、已接入 Gateway 的业务调用方。先交付 Macula Boot 的 Springdoc/Security 及 Nacos 验证，再交付 Macula Cloud 的 System、Admin 和 Gateway 配置集成。

## Constraints

沿用 Spring Boot、Springdoc、Nacos 和 SCG 原生能力。保留业务认证、JWT、BFF、加签加解密与接口鉴权模型。API 清单只提供路由候选。禁止恢复已废弃的鉴权配置或新增 Gateway 黑名单。生产管理凭据仅通过受控密钥设施注入。源码实施需要人工接受规划，真实环境操作需要明确授权。

## Open questions

- 首批纳管服务、可信 namespace/group、证书和凭据分发、监控及探针迁移清单由平台运维提供。
- 首发前由发布负责人确认各 Gateway 目标的完整有效基线，以及保留路由和允许转发的业务范围。
- 原生刷新与 Nacos 首次发布的运行证据待隔离环境验证。若需要 Gateway 应用补充或 Nacos 初始化方案，另由人工确认。
