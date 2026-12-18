# Sentinel 运行状态

## 概览

为 Alibaba 服务和网关提供只读运行证据。腾讯云组件不依赖该模块。

## 组件坐标

`dev.macula.boot:macula-boot-starter-cloud-sentinel`，版本由父 POM 管理。

## 依赖引入

由 Alibaba 或 Alibaba SCG Starter 传递引入。诊断需应用提供 Actuator、Sentinel 和独立的管理安全链。

## 使用说明

保持独立管理端口及 `macula.security.management.enabled=true`，通过 `management.endpoints.web.exposure.include` 增加 `sentinelruntime`。仅允许内网监控身份 GET `/actuator/sentinelruntime`。请勿开放 Alibaba 自带的 `sentinel` 端点，避免暴露数据源和规则内容。

`spring.cloud.sentinel.enabled=false` 时不装配快照。仅在检测到 Sentinel 请求来源解析器 Bean 时声明来源控制能力，网关规则需注册 SentinelGatewayFilter。返回应用名、激活环境、支持类型、规范化规则摘要及最多 256 个资源的通过量、阻断量、异常量、平均耗时和观测到的断路器状态。每类超过 1024 条规则时省略摘要并标记截断。未观测到状态变化并不表示熔断器已恢复。配置中心写入结果与运行摘要独立核对。

`bindingDigests` 仅用于核对标准 JSON 规则订阅。它按规则类型返回已装配 Nacos 数据源的目标摘要，不包含地址、账号、密码或规则原文。同类型重复绑定、自定义路径等无法确认的目标不提供证据。订阅与规则加载分开核验，空规则集的摘要不能证明已经订阅。

## 版权说明

Apache License 2.0。
