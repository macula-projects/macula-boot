# Alibaba SCG

## 概览

基于 Spring Cloud Gateway 的 Alibaba 网关组件。

## 组件坐标与依赖引入

引入 `dev.macula.boot:macula-boot-starter-cloud-alibaba-scg`，版本由父 POM 管理。通过 Nacos 接入注册与配置中心。

## 版权说明

Apache License 2.0。


## Sentinel 运行诊断

仅 Alibaba 模式支持。使用独立内网管理端口和监控身份 GET `/actuator/sentinelruntime`，需包含 Actuator 和 Sentinel 运行状态组件，并在管理端点暴露清单加入 `sentinelruntime`。不开放原生 `sentinel` 的配置详情。关闭 Sentinel 时不提供快照。
