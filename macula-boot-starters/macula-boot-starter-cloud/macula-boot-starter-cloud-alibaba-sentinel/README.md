# Alibaba Sentinel 业务保护与运行状态

## 概览

为 Alibaba 服务提供按需启用的框架适配，并为服务和网关提供只读运行证据。腾讯云组件不依赖该模块。

## 组件坐标

`dev.macula.boot:macula-boot-starter-cloud-alibaba-sentinel`，版本由父 POM 管理。

升级时，直接依赖旧版 `cloud-sentinel` 的应用需改用上述坐标，并将 Java 包名从 `dev.macula.boot.starter.cloud.sentinel` 迁移到 `dev.macula.boot.starter.cloud.alibaba.sentinel` 后重新编译。管理端点和配置键保持不变。

## 依赖引入

由 Alibaba 或 Alibaba SCG Starter 传递引入。诊断需应用提供 Actuator、Sentinel 和独立的管理安全链。

## 使用说明

保持独立管理端口及 `macula.security.management.enabled=true`，通过 `management.endpoints.web.exposure.include` 增加 `sentinelruntime`。仅允许内网监控身份 GET `/actuator/sentinelruntime`。请勿开放 Alibaba 自带的 `sentinel` 端点，避免暴露数据源和规则内容。

`spring.cloud.sentinel.enabled=false` 时不装配快照。仅在检测到 Sentinel 请求来源解析器 Bean 时声明来源控制能力，网关规则需注册 SentinelGatewayFilter。返回应用名、激活环境、支持类型、规范化规则摘要及最多 256 个资源的通过量、阻断量、异常量、平均耗时和观测到的断路器状态。每类超过 1024 条规则时省略摘要并标记截断。未观测到状态变化并不表示熔断器已恢复。配置中心写入结果与运行摘要独立核对。

`resources[].flowBlocked` 是当前实例自快照端点注册回调以来，按资源累计的限流请求数（`long`）。普通流控、热点参数和网关流控按 Sentinel 的请求数 `count` 累加，熔断、来源控制和系统保护不计入。读取快照或撤回规则不会清零，端点重建后重新累计。回调可用且未观测到限流时返回 `0`，旧版本或回调不可用时省略字段。总阻断速率 `blockQps` 包含多种阻断原因，不能用来推算限流次数。

`bindingDigests` 仅用于核对标准 JSON 规则订阅。它按规则类型返回已装配 Nacos 数据源的目标摘要，不包含地址、账号、密码或规则原文。同类型重复绑定、自定义路径等无法确认的目标不提供证据。订阅与规则加载分开核验，空规则集的摘要不能证明已经订阅。

运行资源因敏感名称被过滤或超过 256 条时，`resourcesTruncated` 为真。`catalogTruncated` 单独表示声明目录不完整。二者只影响可见资源范围。每类规则超过 1024 条时，`ruleDigests` 省略该类摘要，空规则集仍提供摘要。为兼容旧治理服务，`truncated` 继续表示运行资源未完全展示或有规则摘要缺失。

每条运行资源保留原名，新增 `entryType`、`resourceType` 和 `metadata`。仅有 OUT 方向或证据冲突时归为 UNKNOWN。系统采样 `system` 提供 CPU 比例、Load、入口 QPS、并发和平均耗时（毫秒），不支持的值为空。静态声明 `declarations` 最多 256 条，`catalogTruncated` 表示目录不完整。只检查已注册的 OpenFeign 逻辑服务模板和单例的 `@SentinelResource`，不发起调用。请使用静态资源名，禁止把实参、密钥或物理地址放入资源名。

应用可以声明一个 `SentinelResourceMetadataProvider` 单例，为自定义埋点补充实际传给 Sentinel 的参数索引。例如 `SphU.entry("reserve", EntryType.OUT, 1, sku)` 对应的提供者返回 `List.of(new SentinelResourceMetadata("reserve", SentinelResourceMetadata.Kind.CUSTOM, "SphU", null, null, null, List.of(0)))`。声明本身无法证明资源运行或规则触发，参数下标从 0 开始。

### 业务调用保护

在 Alibaba 应用中显式设置 `spring.cloud.sentinel.enabled=true`。业务调用保护独立于管理端口。没有配置、关闭保护或没有 Sentinel Core 时，`SentinelOperations` 直接执行请求。应用可以提供同类型 Bean 覆盖默认实现。其他适配器只在显式开启且具备相应依赖时装配，使用可选注入或条件装配保留关闭时的原调用。

| 接入点 | 资源示例 | 接入方式 |
| --- | --- | --- |
| 第三方 Feign | `http.stock.read` | `ExternalFeignConfiguration` 和 `@ExternalOperation("stock.read")` |
| RestClient、JDK HttpClient、Apache HttpClient 5 Classic | `http.stock.read` | 在发送前以固定操作名包围一次实际请求 |
| Apache HttpClient 4.x | `http.legacy.read` | 应用显式添加官方适配器并指定固定提取器 |
| Dubbo 3 | `dubbo:provider:example.Stock:find(int)` | 应用显式添加官方 SPI，启用方向前缀后识别 |
| gRPC Java | `stock.V1/Find` | 在指定业务 Channel 或服务上注册一元方法拦截器 |
| RocketMQ Spring | `inventory:orders` | 在监听器中包围一次消息处理 |
| Reactor | `reactor.inventory.read` | 在指定 Mono 或 Flux 上按订阅保护 |

快照通过 `metadata.adapter` 标注调用方式。内部与第三方 Feign 分别为 `OpenFeign`、`ExternalFeign`。通过本 Starter 自动装配的 RestClient、JDK HttpClient 和 Apache HttpClient 5 适配器发起请求后，对应标识为 `RestClient`、`JdkHttpClient`、`ApacheHttpClient`。例如 RestClient 使用 JDK 发送请求时只标注 RestClient。仅能确认 HTTP 协议时保留 `HTTP`，同名客户端证据冲突时标记待识别。原有资源名和规则保持不变。

在「下游调用」中，内部 OpenFeign 保留逻辑服务名、方法和路径模板，治理端按租户目录核实对端。固定 HTTPS 第三方 Feign 仅从 `@ExternalOperation` 和映射声明提供 `metadata.externalApis`，包含协议、方法和静态路径模板。多个接口共用同一操作时至多列出 8 个变体，计数与规则仍归原资源。动态目标仅当专用 RestClient 在装配时调用 `factory.external("sms.submit")` 才声明为外部，运行时仅记录 HTTP 或 HTTPS 和请求方法。普通 `create` 不推断内外归属。协议表示客户端声明或发起请求的方式，不能证明代理到对端的最终传输方式。

实际调用后才有指标。资源名始终使用固定的供应商、操作、接口或方法名。禁止传入 URL、查询参数、消息内容、用户标识、令牌和请求头。每个客户端选择一层保护。OpenFeign 已使用官方适配器时保留原有资源，底层 OkHttp 或 Apache 不再包装。已有 `@SentinelRestTemplate` 由 Spring Cloud Alibaba 处理，使用固定的逻辑地址和路径模板。管理快照会过滤未验证的物理地址。

#### HTTP

固定 HTTPS 站点优先使用 [第三方 Feign 契约](../../macula-boot-starter-feign/README.md#固定站点的第三方-feign-接口)。显式开启 Sentinel 后，外部 Feign 按 `http.<操作名>` 保护。内部 Feign 沿用 Alibaba 官方适配器。显式设置 `feign.sentinel.enabled=false` 可以单独关闭 Feign 保护，外部客户端仍隔离内部身份。

动态目标在 Spring 装配时为独立客户端选择一个适配器。未装配时使用原客户端。以下示例中的 `restAdapters` 和 `jdkAdapters` 分别是 `ObjectProvider<SentinelRestClientInterceptor.Factory>` 和 `ObjectProvider<SentinelJdkHttpClient.Factory>`。

```java
var builder = RestClient.builder().requestFactory(requestFactory);
restAdapters.ifAvailable(factory -> builder.requestInterceptor(factory.create("stock.read")));
RestClient stock = builder.build();

var adapter = jdkAdapters.getIfAvailable();
HttpClient sender = adapter == null ? original : adapter.wrap("sms.submit", original);
```

RestClient 在响应关闭或读失败时释放入口。JDK 的两个 `sendAsync` 重载都返回原 Future，超时后由应用取消。需要覆盖整个读体过程时使用完成时已读完响应体的 BodyHandler。同步 `send` 保留中断语义。正常 4xx 保留业务判定，传输异常和 5xx 计为故障。限流按对应客户端的请求失败路径返回。

Apache 5 Classic 需要应用引入 `org.apache.httpcomponents.client5:httpclient5`。在现有 Builder 上安装执行链拦截器，由原调用者关闭响应。原有 `apacheAdapter.execute(...)` 仍可使用，同一请求只统计一次。

```java
var client = apacheAdapter.customize("stock.read", HttpClients.custom()).build();
```

仅在仍使用 4.x 的独立同步客户端中添加 `org.apache.httpcomponents:httpclient` 和 `com.alibaba.csp:sentinel-apache-httpclient-adapter`。使用下面的构造方式覆盖官方默认 URL 提取器。官方 4.x 适配器按底层 HTTP 执行计数，返回响应后即退出，未覆盖后续响应体解析。

```java
var config = new SentinelApacheHttpClientConfig();
config.setPrefix("http.");
config.setExtractor(request -> "legacy.read");
var client = new SentinelApacheHttpClientBuilder(config).build();
```

#### gRPC 和 Dubbo

使用应用现有的 gRPC Java 依赖，额外添加 `com.alibaba.csp:sentinel-grpc-adapter`。将 `SentinelGrpcAdapter` 返回的拦截器显式注册到指定服务，客户端和服务端分别接入。流式调用透传，受阻沿用官方 `UNAVAILABLE`。不修改 Nacos、SnailJob 或其他内部通道。

```java
var descriptor = StockGrpc.getServiceDescriptor();
channelBuilder.intercept(grpcAdapter.client(descriptor));
serverBuilder.addService(ServerInterceptors.intercept(stockService, grpcAdapter.server(descriptor)));
```

gRPC 使用原始完整方法名。同一应用同时作为同名方法的调用端和提供端时，Sentinel 无法按方向拆分同名统计，治理目录不会开放该目标的规则编辑。Dubbo 3 的 SPI 开启及方向前缀见 [Dubbo 接入说明](../../macula-boot-starter-dubbo/README.md#sentinel)。两种适配器均不自动推断热点参数，也不借用 Web 的来源解析器。

#### RocketMQ 和 Reactor

[消息监听器示例](../../macula-boot-starter-rocketmq/README.md#sentinel)使用固定消费组和主题。处理失败或拒绝必须交给容器执行原有重试或挂起策略。

Reactor 需要应用提供 `io.projectreactor:reactor-core` 和 `com.alibaba.csp:sentinel-reactor-adapter`。用 `SentinelReactorAdapter` 保护消费请求后才执行的工作，避免在创建发布者时执行有副作用的逻辑。

```java
Mono<Stock> result = reactorAdapter.protect("inventory.read", Mono.fromCallable(() -> inventory.find(id)));
Flux<Stock> items = reactorAdapter.protect("inventory.list", source);
```

每次订阅单独计数，保留正常结束、异常和取消语义。不注册全局 Reactor Hook。网关沿用原 SCG 过滤器。

## 版权说明

Apache License 2.0。
