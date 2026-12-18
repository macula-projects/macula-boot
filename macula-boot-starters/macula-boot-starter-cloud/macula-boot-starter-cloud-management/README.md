# 实例配置诊断

## 概览

通过独立的 Actuator 管理端口只读查看 Spring 当前加载的应用配置及来源，并查看打包的 `application.yml` 各文档，包括未激活的环境。与 Sentinel 开关无关。

## 组件坐标与依赖引入

在已启用 Actuator 的应用中引入 `dev.macula.boot:macula-boot-starter-cloud-management`，版本由 Macula Boot 父 POM 管理。

## 使用说明

启用已有管理链并配置独立管理端口，在 `management.endpoints.web.exposure.include` 追加 `applicationconfig`。只允许监控身份 GET `/actuator/applicationconfig`。使用自定义安全链的应用须显式限制该端点。没有传入文件路径、属性名或修改配置的操作。

返回激活环境、声明值、生效值和覆盖来源，以及经过结构化脱敏的各个 YAML 文档。只读固定的类路径资源，重新渲染时不包含注释、原始格式和凭据。只展示允许公开的普通字段，敏感值和无法安全识别的值显示为星号。原生 `env` 的脱敏规则不变。

为支持网关首次发布，标准 WebFlux 路由仅展示简单 ID、lb:// 服务名、单段 Path 前缀、StripPrefix 和数字顺序。其他 URI、请求头参数和复杂过滤器继续脱敏。

## 版权说明

Copyright 2026 Macula，遵循 Apache License 2.0。
