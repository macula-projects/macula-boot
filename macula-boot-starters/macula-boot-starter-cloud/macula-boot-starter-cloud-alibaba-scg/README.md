# Alibaba SCG

## 概览

基于 Spring Cloud Gateway 的 Alibaba 网关组件。

## 组件坐标与依赖引入

引入 `dev.macula.boot:macula-boot-starter-cloud-alibaba-scg`，版本由父 POM 管理。通过 Nacos 接入注册与配置中心。

## 版权说明

Apache License 2.0。


## Sentinel 运行诊断

仅 Alibaba 模式支持。使用独立内网管理端口和监控身份 GET `/actuator/sentinelruntime`，需包含 Actuator 和 Sentinel 运行状态组件，并在管理端点暴露清单加入 `sentinelruntime`。不开放原生 `sentinel` 的配置详情。关闭 Sentinel 时不提供快照。

## Sentinel 网关入口拒绝

已由原生 `SentinelGatewayFilter` 保护的 SCG 路由和 API 分组，使用 [统一的 HTTP 状态和 JSON Result](../macula-boot-starter-cloud-alibaba-sentinel/README.md#http-入口拒绝)。路由与参数限流均返回 HTTP 429、`C0401`。下游的 403、429、503 及响应内容继续原样转发，不触发自动重试。

仅在响应式网关及 Sentinel SCG 适配器实际装配时提供默认 `BlockRequestHandler`。应用已有的处理器、显式 `spring.cloud.sentinel.scg.fallback.mode` 或已登记的网关回调优先。关闭 `spring.cloud.sentinel.enabled` 时不提供本模块的默认响应。Alibaba 原生网关过滤器由 `spring.cloud.sentinel.scg.enabled` 单独控制，未配置时按其默认行为装配。
