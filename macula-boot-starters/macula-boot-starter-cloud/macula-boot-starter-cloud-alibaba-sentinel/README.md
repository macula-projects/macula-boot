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

已识别的下游资源可以附带 `resources[].calls`。快照端点注册后，每次放行并完成的出站调用计一次。未被 Sentinel 记录为异常的计入 `successCount`，其余计入 `exceptionCount`。次数用十进制字符串表示，两者之和为已完成请求数。业务返回码的含义由各适配器决定。限流、熔断等被阻断的请求和熔断后的 Mock 不计入下游调用。

`lastCompletedAt` 为最近一次完成时的 Unix 毫秒时间戳，`lastDurationMs` 为同一次调用的毫秒耗时。快照读取和 QPS 窗口滚动均不清零，实例或端点重建后重新统计。没有观测到完成事件、计数资源达到上限或回调不可用时省略 `calls`。不存储请求和响应内容，也不读取历史日志。

`resources[].flowBlocked` 是当前实例自快照端点注册回调以来，按资源累计的限流请求数（`long`）。普通流控、热点参数和网关流控按 Sentinel 的请求数 `count` 累加，熔断、来源控制和系统保护不计入。读取快照或撤回规则不会清零，端点重建后重新累计。回调可用且未观测到限流时返回 `0`，旧版本或回调不可用时省略字段。总阻断速率 `blockQps` 包含多种阻断原因，不能用来推算限流次数。

`bindingDigests` 仅用于核对标准 JSON 规则订阅。它按规则类型返回已装配 Nacos 数据源的目标摘要，不包含地址、账号、密码或规则原文。同类型重复绑定、自定义路径等无法确认的目标不提供证据。订阅与规则加载分开核验，空规则集的摘要不能证明已经订阅。

运行资源因敏感名称被过滤或超过 256 条时，`resourcesTruncated` 为真。`catalogTruncated` 单独表示声明目录不完整。MVC 模板去重后超过 256 条时，另报 `webMappingTruncated=true`。治理端汇总显示目录提示，独立的下游契约仍按本身的完整性核验。每类规则超过 1024 条时，`ruleDigests` 省略该类摘要，空规则集仍提供摘要。为兼容旧治理服务，`truncated` 继续表示运行资源未完全展示或有规则摘要缺失。

每条运行资源保留原名，新增 `entryType`、`resourceType` 和 `metadata`。仅有 OUT 方向或证据冲突时归为 UNKNOWN。系统采样 `system` 提供 CPU 比例、Load、入口 QPS、并发和平均耗时（毫秒），不支持的值为空。静态声明 `declarations` 最多 256 条，`catalogTruncated` 表示目录不完整。检查已注册的 Feign 模板和单例的 `@SentinelResource`，不发起调用。请使用静态资源名，禁止把实参、密钥或物理地址放入资源名。

接入 `SentinelResourceProofProvider` 时，快照可以附带 `verifiedNames`（已核实绑定的声明名）和 `webMapping`（MVC 方法与路径模板、方法前缀、上下文及转发模式）。各自最多 256 项，仅用于治理端核对首次请求前的普通限流和熔断目标。没有适配器或无法核实时省略相应信息。静态声明不会创建统计节点，也不会提供热点参数或来源访问控制的依据。

应用可以声明一个 `SentinelResourceMetadataProvider` 单例，为自定义埋点补充实际传给 Sentinel 的参数索引。例如 `SphU.entry("reserve", EntryType.OUT, 1, sku)` 对应的提供者返回 `List.of(new SentinelResourceMetadata("reserve", SentinelResourceMetadata.Kind.CUSTOM, "SphU", null, null, null, List.of(0)))`。声明本身无法证明资源运行或规则触发，参数下标从 0 开始。

### HTTP 入口拒绝

Alibaba MVC 与 Alibaba SCG Starter 仅在各自的原生入口回调中返回 UTF-8 的 JSON `Result`。响应的 `success` 为 `false`，`msg` 来自 `ApiResultCode`，不含资源名、规则、参数或异常详情。

| 拒绝原因 | HTTP | code |
| --- | --- | --- |
| 频率、并发、热点参数、网关流控 | 429 | `C0401` |
| 熔断降级、系统保护 | 503 | `C0402` |
| 来源访问控制 | 403 | `A0301` |
| 其他 Sentinel 拒绝 | 503 | `99999` |

原先通过 HTTP 200 读取失败结果的调用方，应先兼容非 2xx 的错误分支，再升级服务。判定限流、降级时同时检查 HTTP 状态和业务码。认证、业务错误、出站请求和非 HTTP 适配器保持原处理，不按状态码重写响应。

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

#### 第三方只读接口的熔断模拟响应

默认没有任何操作允许返回模拟值。应用必须先确认外部查询只用于读取，静态响应不会影响身份、权限、风控、交易、消息发送或数据同步。可以按只读客户端接入，也可以沿用单个操作的字段契约。同一资源重复登记时关闭本应用的模拟能力。SDK 缺失、未启用 Sentinel 或没有可核实的订阅时保持原拒绝路径。

例如为固定的外部状态查询声明一个布尔字段。调用时用外部专用工厂 `factory.external("stock.read")`，请求 URI 与契约完全一致。动态地址、查询参数、带请求体的请求以及普通 `factory.create` 客户端不会命中。

```java
@Bean
SentinelMockContract stockRead() {
    var available = new SentinelMockDocument.Field("boolean", null, null, null);
    return SentinelMockContract.restClient("stock.read", URI.create("https://supplier.example/stock"),
        "v1", Map.of("available", available));
}
```

第三方 Feign 可改用下面的声明。只登记目标为固定 HTTPS 站点、使用 `ExternalFeignConfiguration` 的无参 GET，方法必须携带唯一的 `@ExternalOperation("stock.read")`，返回具体业务类型。应用提供的构造器只能从已校验字段构造结果，不能调用网络或产生写入。两种示例只能选择一个。

```java
@Bean
SentinelMockContract stockRead() throws NoSuchMethodException {
    var available = new SentinelMockDocument.Field("boolean", null, null, null);
    return SentinelMockContract.feign(SupplierApi.class.getMethod("read"), "v1", Map.of("available", available),
        node -> new Stock(node.get("available").booleanValue()));
}
```

第三方只读查询可以用一个 Bean 返回 `SentinelMockContract.jsonQueries(CatalogQueries.class, StockQueries.class)`。框架从已有 `@ExternalOperation`、HTTPS 模板和 `JsonNode` 签名生成绑定，无需逐方法配置 Bean 或预置返回值。按客户端实际职责登记查询，包含授权范围查询（如 `feishu.scopes`）。框架不根据操作名推断用途。GET 沿用 v1，读取类 POST 要求单个 `@RequestBody Map`，使用专用版本 `query-post-v1`。框架只检查签名，不上报参数或读取请求体。每个调用仍经下方统一入口交给业务先处理。

对于固定 HTTPS 站点返回 Jackson `JsonNode` 的 GET，可以用 `SentinelMockContract.feignJson(method, "v1")` 登记。只允许显式命名的路径变量、查询参数和 Authorization 头。声明了 Feign fallback 或 fallbackFactory 的客户端不适用。启用该模式还需要唯一且使用同一注册表的 ExternalFeign 保护器。

```java
return SentinelExternalFeignAdapter.withJsonFallback("vendor.users", () -> readWithBusinessHandling());
```

把已有的 try/catch 放在 `readWithBusinessHandling` 内。业务降级结果（含 null）和转换后的业务异常优先。只有同名操作的原始熔断拒绝传出时才尝试兜底。直接调用 Feign 仍抛出原分类异常。框架不会推断外层调用栈上的 catch。每次返回独立对象。涉及正式同步时，须在每页解析或复制前检查 `SentinelMockContract.isMock(response)`，命中立即终止整批。

- 只有真实的 Sentinel 熔断拒绝会尝试返回静态值。流量限制、业务异常、真实 HTTP 错误、连接失败和半开探测仍执行原有处理。RestClient 返回固定 JSON 200，Feign 按方法类型校验返回值。两者都不增加向对端的请求或探测次数。
- 从已运行的 Nacos 熔断订阅复用连接参数，独立监听同一命名空间的 `SENTINEL_GROUP / <应用名>-degrade-mocks`。此后缀保留给模拟配置。回调先失效，再从服务端复核。每 2 秒检查连接和绑定，正常时每 30 秒复核远端内容。断连被检测到后停用，不能依靠离线文件启动。更换物理目标后须重启应用。业务请求不访问治理服务和 Nacos。
- 在应用治理中维护独立的 JSON 数组。字段表单每项只允许 `resource`、`version`、`degradeDigest`、`response`。整份最多 64 KiB、64 项，单项序列化后最多 8 KiB、16 个字段。布尔值用 `boolean`，安全整数用 `integer` 和上下界，枚举字符串用 `string` 和常量列表。字段必须与声明完全相符。禁止脚本、表达式、地址、凭据和动态类型。
- JSON 模式另有 `"format":"json"`。同样受文档和单项字节限制，响应为静态对象，容器深度最多 4 层、每个对象最多 32 个键、每个数组最多 64 项。可用普通文本、安全整数、布尔值和 null。请求参数不会参与构造。
- 快照中的 `mock.jsonFormatVersion=2` 表示允许 `auth_org_scopes` 等正常业务字段和普通消息。仍会检查凭据和可执行内容。混部时只发布所有实例都能读取的内容，回退旧版前先恢复旧版兼容的返回文件。
- 原生熔断规则按整份文件的规范化摘要绑定，变化时停用，恢复原摘要可能重新启用。删除条目或使用空数组撤销。独立管理端口仅在可信订阅存在时显示 `mock` 的契约、绑定与文件摘要、启用资源、实例累计命中，不提供正文、方法参数或实际地址。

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
