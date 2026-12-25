## 概述

基于[Spring Cloud Alibaba](https://github.com/alibaba/spring-cloud-alibaba)
的微服务开源套件[Nacos](https://nacos.io/zh-cn/)、[Sentinel](https://sentinelguard.io/zh-cn/)等搭建微服务平台。

## 组件坐标

```xml
<!-- 微服务模块依赖 -->
<dependency>
    <groupId>dev.macula.boot</groupId>
    <artifactId>macula-boot-starter-cloud-alibaba</artifactId>
    <version>${macula.version}</version>
</dependency>

        <!-- 网关模块依赖 -->
<dependency>
<groupId>dev.macula.boot</groupId>
<artifactId>macula-boot-starter-cloud-alibaba-scg</artifactId>
<version>${macula.version}</version>
</dependency>
```

## 使用配置

以下按当前 [Alibaba Provider application.yml](../../../macula-boot-examples/macula-example-alibaba-provider1/src/main/resources/application.yml) 精简，Gateway / Consumer 使用相同的配置中心组织方式。示例值不是 Starter 默认值。

| 属性 | 示例值 / 说明 |
| --- | --- |
| `spring.profiles.active` | `@profile.active@` 由 Maven 资源过滤，默认构建 profile 为 local |
| `spring.profiles.group.docker` | `local`，Docker 复用本地配置并覆盖连接信息 |
| `spring.config.import` | 导入应用及应用-profile 两个 Nacos Data ID |
| `spring.config.nacos.*` | 示例自定义连接属性，按 profile 提供；通过占位符传入 `spring.cloud.nacos.*` |
| `spring.cloud.nacos.server-addr` / `username` / `password` | Nacos 地址与认证信息 |
| `spring.cloud.nacos.discovery.enabled` / `namespace` | 启用注册发现并显式指定命名空间 |
| `spring.cloud.nacos.discovery.metadata.version` | 示例为 `v1`，服务实例版本标签 |
| `spring.cloud.nacos.discovery.register-enabled` / `register-delayed` | 本模块延迟注册扩展，仅显式配置 `false` / `true` 时启用 |
| `spring.cloud.sentinel.transport.dashboard` / `port` | Sentinel 控制台地址 / 客户端通信端口 |
| `spring.cloud.sentinel.datasource.<名称>.nacos.*` | Sentinel 规则的 Nacos 地址、Data ID、namespace、data-type 和 rule-type |

```yaml
server:
  port: ${SERVER_PORT:5020}
spring:
  profiles:
    active: '@profile.active@'
    group:
      docker: local
  application:
    name: macula-example-alibaba-provider1
  config:
    import:
      - optional:nacos:${spring.application.name}.yml?refreshEnabled=true
      - optional:nacos:${spring.application.name}-${spring.profiles.active}.yml?refreshEnabled=true
  cloud:
    nacos:
      server-addr: ${spring.config.nacos.server-addr}
      namespace: ${spring.config.nacos.namespace}
      username: ${spring.config.nacos.username}
      password: ${spring.config.nacos.password}
      discovery:
        enabled: true
        namespace: ${spring.cloud.nacos.namespace}
        metadata:
          version: v1
---
spring:
  config:
    activate:
      on-profile: local
    nacos:
      server-addr: 127.0.0.1:${NACOS_SERVER_PORT:38848}
      namespace: ${NACOS_NAMESPACE:MACULA5}
      username: ${NACOS_USERNAME:nacos}
      password: ${NACOS_PASSWORD:nacos}
---
spring:
  config:
    activate:
      on-profile: docker
    nacos:
      server-addr: ${NACOS_SERVER_ADDR:nacos:8848}
      namespace: ${NACOS_NAMESPACE:MACULA5}
      username: ${NACOS_USERNAME:nacos}
      password: ${NACOS_PASSWORD:nacos}
```

`local` 使用 `NACOS_SERVER_PORT` 覆盖本机端口；远程地址可直接覆盖 `spring.config.nacos.server-addr`。`docker` 及共享环境使用 `NACOS_SERVER_ADDR` 提供完整地址。`dev/stg/pet/prd` 只保留配置中心连接信息，业务配置由对应 Data ID 提供；完整 Redis、Sentinel 和可观测性配置见上面的源文件。

`optional:` 仅表示导入可选，不保证注册中心等其他依赖不可用时应用仍可启动；生产环境是否允许缺失配置需明确选择。

### OpenFeign 下游调用

使用本 Starter 时，在调用方显式配置 `spring.cloud.sentinel.enabled=true`，即可默认启用 Alibaba 的 OpenFeign 适配器。未配置或关闭总开关时，Starter 保持应用原有的 Feign 行为。

如需只关闭 Feign 适配，设置 `feign.sentinel.enabled=false`。应用显式设置的 `feign.sentinel.enabled` 和自定义 `Feign.Builder` 优先。开关在启动时生效。

内部 Feign 继续使用官方适配器。固定站点使用 [第三方 Feign 配置](../../macula-boot-starter-feign/README.md#固定站点的第三方-feign-接口)，按 `http.<供应商>.<操作>` 统计。第三方请求独立于内部 JWT 和灰度头。动态目标的 RestClient、JDK 和 Apache 5 适配见 [HTTP 调用保护](../macula-boot-starter-cloud-alibaba-sentinel/README.md#http)。

调用方首次发起请求后，Sentinel 才会记录对应的出站资源。资源命名和示例见 [Sentinel 客户端支持](Sentinel.md#客户端支持)。

### 独立管理端口发现

Alibaba 2025.1.0.0 的 `NacosRegistration` 为同一个业务实例提供原生 `management.port`、`management.address` 和 `management.endpoints.web.base-path`。业务端口继续用于服务发现和负载均衡。部署中使用固定管理端口并显式配置 web base path。带非默认管理前缀的应用需要核对 metadata 与真实路径。当前原生读取 `management.server.servlet.context-path` 填充 `management.context-path`，Spring Boot 4 管理监听器使用 `management.server.base-path`。建议保留空管理前缀。有非默认前缀时可通过部署配置显式申报相同的 `management.context-path` metadata，并验证实际映射。

Macula Cloud System 通过内网 HTTP 读取 OpenAPI，使用注册 IP 和原生 `management.port`，无需额外声明协议。管理凭据由 Secret 分发。消费者应校验目标网段和管理路径，拒绝无效、缺失、随机或等于业务端口的管理端口。

`NacosManagementRegistrationIT` 使用隔离 Nacos 和测试专用分组。仅在本机启动专用测试 Nacos 后设置 `MACULA_TEST_NACOS_ADDRESS=127.0.0.1:<端口>` 运行。测试比较实际监听端口和远端实例 metadata，并清理创建的实例。

## 核心功能

请参考[官方文档](https://sca.aliyun.com/zh-cn/)

## 依赖引入

微服务模块

```xml

<dependencies>
    <dependency>
        <groupId>dev.macula.boot</groupId>
        <artifactId>macula-boot-starter-feign</artifactId>
    </dependency>

    <dependency>
        <groupId>org.springframework.cloud</groupId>
        <artifactId>spring-cloud-starter-loadbalancer</artifactId>
    </dependency>

    <dependency>
        <groupId>com.alibaba.cloud</groupId>
        <artifactId>spring-cloud-starter-alibaba-nacos-discovery</artifactId>
    </dependency>

    <dependency>
        <groupId>com.alibaba.cloud</groupId>
        <artifactId>spring-cloud-starter-alibaba-nacos-config</artifactId>
    </dependency>

    <dependency>
        <groupId>com.alibaba.cloud</groupId>
        <artifactId>spring-cloud-starter-alibaba-sentinel</artifactId>
    </dependency>

    <dependency>
        <groupId>com.alibaba.csp</groupId>
        <artifactId>sentinel-datasource-nacos</artifactId>
    </dependency>

</dependencies>
```

网关模块

```xml

<dependencies>
    <dependency>
        <groupId>dev.macula.boot</groupId>
        <artifactId>macula-boot-starter-cloud-gateway</artifactId>
    </dependency>

    <dependency>
        <groupId>com.alibaba.cloud</groupId>
        <artifactId>spring-cloud-starter-alibaba-nacos-discovery</artifactId>
    </dependency>

    <dependency>
        <groupId>com.alibaba.cloud</groupId>
        <artifactId>spring-cloud-starter-alibaba-nacos-config</artifactId>
    </dependency>

    <dependency>
        <groupId>com.alibaba.cloud</groupId>
        <artifactId>spring-cloud-starter-alibaba-sentinel</artifactId>
    </dependency>

    <dependency>
        <groupId>com.alibaba.cloud</groupId>
        <artifactId>spring-cloud-alibaba-sentinel-gateway</artifactId>
    </dependency>

    <dependency>
        <groupId>com.alibaba.csp</groupId>
        <artifactId>sentinel-datasource-nacos</artifactId>
    </dependency>
</dependencies>
```

## 版权说明

- spring-cloud-alibaba：https://github.com/alibaba/spring-cloud-alibaba/blob/2021.x/LICENSE


## Sentinel 运行诊断

仅 Alibaba 模式支持。使用独立内网管理端口和监控身份 GET `/actuator/sentinelruntime`，需包含 Actuator 和 Sentinel 运行状态组件，并在管理端点暴露清单加入 `sentinelruntime`。不开放原生 `sentinel` 的配置详情。关闭 Sentinel 时不提供快照。

显式启用 `spring.cloud.sentinel.enabled=true` 时，Starter 可为治理端核实首次请求前的资源名。MVC 使用业务容器实际注册的 Sentinel 拦截器、唯一方法和路径模板。当前 MVC v6 适配器使用上下文和路径模板，`http-method-specify` 不会给资源名添加方法前缀。转发入口由治理端根据各实例已有的入口记录核实，不能直接把 Controller 路径当作网关路径。

Feign 仅核实已有客户端上下文中的保护器和契约。关闭适配、覆盖目标地址、无法确认的自定义 Builder、MVC 自定义 URL 清洗及拦截范围均需等待实际运行证据。仅有接口文档或方法注解不能证明已接入保护。

## Sentinel MVC 入口拒绝

已由 Alibaba 的 WebMVC v6 拦截器保护的接口，默认返回 [统一的 HTTP 状态和 JSON Result](../macula-boot-starter-cloud-alibaba-sentinel/README.md#http-入口拒绝)。升级前先确认调用方能处理非 2xx 响应。应用已有的 `BlockExceptionHandler` Bean 或 `spring.cloud.sentinel.block-page` 跳转页优先。沿用 Alibaba 的启用条件，关闭 `spring.cloud.sentinel.enabled` 或 `spring.cloud.sentinel.filter.enabled` 时不接管入口。控制器主动返回的业务状态和认证协议保持原样。
