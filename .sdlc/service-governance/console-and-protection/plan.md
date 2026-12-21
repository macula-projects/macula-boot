# Plan: Sentinel 拦截响应与第三方熔断 Mock · Boot (from spec.md 2026-12-18)
Status: accepted

2026-12-20 用户明确确认按 A、B、C 分阶段实施并验证，不部署、不发布规则。

本稿补充[已确认的治理规格](../spec.md)第 5、6 项。Cloud 同名计划中的 A 是管理端五页优化，不需要 Boot。B、C 分别定义跨仓增量，旧计划的批准不涵盖这些增量。

## Files that change

以 `macula-boot-starters/macula-boot-starter-cloud` 为根，以下模块均加 `macula-boot-starter-cloud-` 前缀。Java 类型相对模块下 main 或 test 的 `dev/macula/boot/starter/cloud/alibaba` 目录。自动配置清单指各模块的 `src/main/resources/META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports`。

- B · `alibaba-sentinel` 新增 `sentinel/SentinelBlockResponse.java` 与 `SentinelBlockResponseTest.java`，更新 README.md、pom.xml（仅在需要时直接引入框架已有的 macula-boot-commons）。复用 commons 的 Result、ApiResultCode，不改枚举。
- B · `alibaba` 的 pom.xml、README.md、自动配置清单，新增 `config/SentinelMvcBlockAutoConfiguration.java`、`config/SentinelMvcBlockIT.java`。在 `alibaba-scg` 新增自动配置清单、`config/SentinelGatewayBlockAutoConfiguration.java`、`config/SentinelGatewayBlockIT.java`，更新该模块 README.md 与 pom.xml。POM 限测试装配或缺失的可选编译依赖，沿用已管理的版本。
- C · `alibaba-sentinel` 的 README.md、pom.xml（仅 SDK 测试）与 `sentinel/{SentinelOperations,SentinelExternalFeignAdapter,SentinelRestClientInterceptor,SentinelAdapterAutoConfiguration,SentinelManagementAutoConfiguration,SentinelSnapshotEndpoint}.java`。同包新增 `SentinelMockContract.java`、`SentinelMockRegistry.java`、`SentinelMockDocument.java`、`SentinelMockSubscription.java`，更新测试 `SentinelOperationsTest.java`、`SentinelAdapterAutoConfigurationTest.java`、`SentinelSnapshotTest.java`、`SentinelHttpIT.java`，新增 `SentinelMockRegistryTest.java`、`SentinelMockSubscriptionIT.java`。
- C · `alibaba` 的 `config/SentinelExternalFeignIT.java`。另在 `macula-boot-starters/macula-boot-starter-feign` 的 `dev/macula/boot/starter/feign/config` 下更新 `ExternalFeignConfiguration.java` 和 `ExternalFeignConfigurationTest.java`，README.md 说明旧 Protection 接口兼容。Cloud 侧审批与交付独立记录。

## Order of work

1. **B · 入口响应。** 按 Sentinel 拦截类型构造 UTF-8 的 JSON Result。流量、并发、热点和网关限流统一 HTTP 429、C0401。降级与系统保护用 503、C0402。来源拒绝用 403、A0301。未知的 Sentinel 拒绝使用 503 / 99999（FAILED），禁止返回资源名、规则、堆栈、原异常或空成功。仅适用于 Sentinel 已接管的 HTTP API。保留 OAuth、MFA、授权拒绝、普通业务异常、非 HTTP 及下游真实错误的现有契约。
2. **B · 按栈装配。** Servlet 用 WebMVC v6 入口处理器，SCG 使用原生 BlockRequestHandler。测试恢复网关静态回调，避免污染其他上下文。仅原有 Sentinel 生效且对应栈存在时提供，避开管理上下文。用户定义的 Bean、显式 block 页面与自定义网关响应优先，不新增开关，不强制启用 Gateway。按响应式顺序区分原生拒绝和经由网关转发的下游状态，不改请求体、JWT、BFF、签名或 WebSocket。不得用全局异常兜底或重写所有 429、503。
3. **C · 适用范围与触发条件。** 保留原异常接口，在最外层适配器建立入口时仅记录无敏感内容的拒绝分类。只允许本次入口因 DegradeException 被拒绝时使用 Mock。资源为确定的外部固定操作，应用通过可选 Bean 明确登记允许模拟的只读接口、方法身份、响应字段约束、契约版本和返回值构造。Feign 使用兼容的默认重载传递方法，按精确声明绑定，保留原有自定义 Protection 和解码边界。RestClient 仅允许外部专用拦截器明确登记的固定读操作，校验请求方法及目标匹配。默认无登记。重名、动态目标无法核实、内部服务、凭据、认证、风控、同步、短信及交易操作均不启用。
4. **C · 独立静态内容。** 使用同一 Nacos 连接、namespace 与 SENTINEL_GROUP，按应用名派生 `<应用名>-degrade-mocks`。只有声明存在、确认已有 degrade 的物理订阅且支持同一目标时，按已有工厂公开参数复用实际地址、命名空间和认证，为 Mock 单独创建并关闭 Nacos SDK 的 ConfigService 与监听器。参数不可等效复用时不装配。禁止用会记录属性与内容的 Sentinel NacosDataSource 承载 Mock。预留 -degrade-mocks 后缀，按物理目标与全部已声明和运行中的原生订阅比对，即使文件未创建也拒绝碰撞和改绑。不修改五类原生数据源，不在请求线程访问配置中心或治理服务。与 Cloud 共用纯数据校验器，不加载应用提供的类。使用现有发布器支持的 JSON 数组，每个元素仅含固定资源、契约版本、熔断摘要和静态响应，空数组代表停用。上限 64 KiB、每操作 8 KiB、最多 64 条、深度 6，拒绝重复键与多余字段。静态 JSON 仅允许已声明的有限字段类型与范围，不允许脚本、表达式、请求插值、URL、Header、凭据或指定 Java 类型。按固定资源与契约版本绑定已加载的熔断规则摘要，版本不符即失效，原规则恢复到完全相同的摘要可能重新激活，界面须明确提示。
5. **C · 执行。** 以验证后的不可变快照原子替换。首次启动使用当前 SDK 的 getConfigAndSignListener 做远端查询和注册，禁止仅凭 getConfig、磁盘快照或 failover 启用。回调只触发失效和串行远端复核，复用同一监听并按代次丢弃迟到结果，重连重新核实，失联时停用。未建立可信订阅、内容撤销或无效、登记冲突、版本不匹配、非法返回类型、序列化失败均走原拒绝路径。Feign 返回应用声明的类型，RestClient 只允许固定 JSON 成功响应，字节受限。不能吞掉真实网络失败、非 2xx、用户异常、限流、系统保护或半开探测。既有调用不改变重试、埋点和熔断恢复行为。管理端口只读快照只给出可用资源、字段约束、契约和订阅摘要、加载结果及累计命中数，无返回正文或请求参数。

## Risks

- B 改变默认 HTTP 语义。先验证旧调用方与应用自定义覆盖，Cloud 先适配 Admin，再切服务，最后再考虑上线。项目内不新增 Servlet、Reactive 和可选 SDK 之间的硬依赖。回退需恢复原 System 处理器和配套 Starter。
- C 所有实例必须指向同一受控平台且证明允许同一操作。共用物理目标的多个租户或环境无法隔离时不开放。源配置不能单独授予 Mock 能力。明确声明是应用对业务语义的承诺，现有 IAM、System 不预置允许项。先撤销独立内容并核实停用，再回退应用，保留原生规则。
- C 不改变无治理连接、Sentinel 未启用或无 Mock 登记的应用。验证失败不得扩大授权。运行时配置使用隔离测试环境，禁止向实际 Nacos 写规则。不改部署、凭据和持久化结构。

## Proof

- B 用 Java 17 的定向 Maven test、verify、package 检查响应映射、自动配置导入、缺类、关闭、显式覆盖、默认开启语义。真实回环访问触发 MVC 与 Gateway 的各类入口拒绝，检查状态、Result、无重复写入、非 Sentinel 错误透传、独立管理端口及敏感内容。与 Cloud 验证旧版 HTTP 200、认证服务 503 和新版调用方。
- C 用单测验证静态字段约束、超限、重名、错版本、缺少能力、变更撤销、监听关闭及缺少 SDK。通过隔离 Nacos 与回环外部样例，对 Feign 和 RestClient 统计实际请求数，先真实故障、后熔断拒绝命中 Mock，再半开探测与恢复。覆盖 429、超时、底层异常、重复计数、旧 Protection 接口与非受控请求。另测未首发的目标冲突、监听中改绑、远端撤销后带旧快照离线重启、初始读取晚于撤销回调、断连恢复和无效负载。停止 Governance 后已有订阅继续工作，捕获应用、SDK 和 Sentinel 正常及异常路径日志，断言快照与日志不含凭据和正文。
- 改动 Java 文件运行 Checkstyle。使用隔离 Maven 仓给 Cloud 验证，标明测试、模拟与真实集成的区别，不发布远端构件或更新镜像。

## 2026-12-20 实施记录

- B 已按原生 MVC、Gateway 两个入口装配。只有识别到 Sentinel 入口拒绝才返回固定 Result。旧客户端按原签名执行，HTTP 非 2xx 由客户端保留协议含义。B 的 System 旧处理器对照测试复现 HTTP 200，替换后同一入口返回 HTTP 429，Feign 解码出 C0401。
- C 的应用声明使用固定 GET。Feign 只接收独立外部接口的无参方法与具体返回类型，使用默认重载传递已核实的方法身份。RestClient 限定外部专用工厂、精确 URI 和空请求体。未为现有身份、短信或业务写入接口登记。字段和操作的约束在两端共用。
- 增量说明。A 的前端检查与 B 独立进行，C 先共享静态文档协议，再组合加载器、服务端验证与表单。未增加新的依赖版本或配置键。复用现有 SDK 与测试依赖。回调只触发失效，后台每 2 秒核实连接与目标，正常连接每 30 秒复核原文。SDK 报告状态有延迟，失联时的停用时点以本机检测为准。固定目标变更须重启。熔断高峰复用已复制规则的摘要，变更时重新计算。
- 对照测试发现仅按最终属性绑定会漏掉被覆盖的原生声明，改为检查所有可枚举配置层和实际工厂。不存在专用内容也须拒绝冲突。监听晚到、连接中断、断线启动、重连、撤销、错类型、版本不符及构造中撤销均按拒绝处理。

### 开发验证

以 fcb6fae4 为基准，Java 17 和临时 Maven 仓。三个 Alibaba 模块及依赖执行 install，限制 Failsafe 为 Sentinel*IT。280 项单测、25 项集成测试通过，未跳过。改动的 25 个 Java 文件 Checkstyle 零违规。四个 Cloud 应用使用临时构件 clean verify 后逐包检查自动配置与旧处理器。未上传构件或更新镜像。

- 两个回环 HTTP 客户端均观察到真实 429、503、拒绝期零新增请求、半开恢复和准确命中。普通限流、动态 URI、其他方法及原错误均未被替换。回环测试不连接真实供应商。
- 额外在只绑定 127.0.0.1 的临时 Nacos 3.2.4 实例，用 3.1.1 客户端核实无文件、合成静态响应通知、撤销、关闭和日志，完成后移除容器。与运行中的开发平台完全隔离。原生熔断规则只加载至测试 JVM。断连、旧缓存与乱序回调使用受控 SDK 替身验证。未向任何 Nacos 发布 Sentinel 原生规则，未部署。
- 文件、测试与回环证据分别核对，未在生产网络验证。上述记录不代替人工验收。

## 2026-12-20 实施确认

用户在 sdlc-build 实施出口确认「符合计划，保留代码与验证结果，不部署、不发布规则」。本次止于本地代码与开发验证记录，未进入远端交付。

## 熔断抽屉自定义 JSON 返回值补充计划（2026-12-21）

2026-12-21 用户确认按本补充计划实施并验证，暂不更新镜像、不发布规则。基于两仓服务治理 spec.md 第 5、6 项和用户对阶段 C 的补充。已确认返回给 System 调用代码，正式通讯录同步遇到模拟响应停止写入。仅替换原计划中相关的无参限制、飞书目录排除项和抽屉交互。原先批准的范围继续有效。

### Files that change

- Boot 的 `macula-boot-starter-cloud-alibaba-sentinel` 模块 README.md、`dev.macula.boot.starter.cloud.alibaba.sentinel` 下 SentinelMockContract.java、SentinelMockDocument.java、SentinelExternalFeignAdapter.java、SentinelAdapterAutoConfiguration.java、SentinelManagementAutoConfiguration.java、SentinelMockRegistryTest.java、SentinelMockSubscriptionIT.java、SentinelAdapterAutoConfigurationTest.java。相邻 `macula-boot-starter-cloud-alibaba` 仅补充 config/SentinelExternalFeignIT.java。
- Cloud 的 `macula-cloud-system` 模块 README.md、`dev.macula.cloud.system` 下 config/SystemExternalHttpConfiguration.java、service/iam/support/FeishuAccountSourceAdapter.java、config/ExternalFeignIT.java、service/iam/support/FeishuDepartmentSelectionTest.java、新增 service/iam/impl/AccountSourceMockSyncTest.java。
- Cloud 的 `macula-cloud-governance` 模块 README.md、`dev.macula.cloud.governance.service.support.sentinel` 下 SentinelMockPolicy.java、SentinelResourceCatalog.java、SentinelMockPolicyTest.java、SentinelGovernanceIT.java。另修改 `dev.macula.cloud.governance` 下 pojo/dto/ConfigPayload.java、service/support/config/ConfigPublication.java 和 ConfigPublishTest.java。
- Cloud 的 `macula-cloud-admin` 模块 README.md、src/views/governance/sentinel 下 RuleDrawer.vue、MockResponse.vue、ResourceDetail.vue、ruleForm.js、rulePublication.js、useSentinel.js、src/locales/lang/{zh-cn,en}.js、tests/unit/sentinelPublication.test.js、cypress/e2e/sentinel.cy.js。复用配置管理的 JSON 编辑器。

### Order of work

1. Boot 在已有字段表单之外，增加返回 Jackson JsonNode 的静态 JSON 对象契约。限定已明确接入的固定 HTTPS ExternalFeign GET，按接口方法和操作名精确匹配。固定地址可以有路径模板，其中每个变量必须与显式命名的 @PathVariable 一一对应，例如飞书 departments 的 {id}。允许声明查询参数和 Authorization 请求头。禁止动态主机、请求体或运行时实参参与响应构造和上报。旧版字段表单和 RestClient 保持兼容。允许嵌套对象、数组和普通 JSON 值，限制深度、条数和大小，拒绝重复键、非安全数值、原型或类型注入、敏感字段和脚本。每次命中提供独立对象。上报新 JSON 契约前必须核实实际生效的 ExternalFeign 适配器使用同一个注册表。关闭 feign.sentinel.enabled、Protection 被替换或装配不唯一时不得凭静态声明提供该能力。避免在缺少 Feign 的环境加载其类型。只处理 Sentinel 因熔断拒绝发起的调用，触发阈值的真实失败、限流、超时和半开探测沿用原行为。
2. System 本次接入飞书 `http.feishu.users` 与 `http.feishu.departments` 两个分页读操作。管理员直接配置返回内容，不需要修改 Java。仅在内存中用专用对象类型标记模拟来源，不依赖响应字段、全局计数或线程状态。部门查询沿用原业务解析。账号同步在读取每页后、解析前识别模拟来源，立即终止整批，沿用已有失败记录，本批次已读取的真实页和模拟页均不得写入账号、资料、部门或绑定。手动和定时同步一致，来源连通性测试不把 Mock 当成真实成功。
3. Governance 复用现有租户、权限、订阅和预览校验，所有目标实例均须证实同一接口和契约。为未被调用的同批 JSON 接口允许唯一可核实的静态声明，防止只访问了一个接口时另一个阻塞整个配置。运行样本存在时须与声明一致。冲突、方向不明、截断无法判定、旧实例或混部缺少证据时禁止新增和修改，不降低其他适配器校验。仅在原生 degrade 预览里，由后端用 SentinelSnapshotEndpoint.ruleDigest 对完整候选内容生成预期摘要。前端保留这个值，全量重读的当前规则摘要和全部实例的加载摘要都必须等于它，再以此绑定 Mock。仅改响应时锁定最初读取的规则版本。两次确认之间若其他人发布不同内容，即便都已加载也停止，服务端在预览和确认时再次验证。校验返回内容，保留删除、历史、回滚、并发冲突和未决核对。
4. Admin 在红框直接选择「沿用异常」或「返回自定义 JSON」，允许新建时填写、校验、格式化和预览，提供可编辑的飞书分页示例。选回异常仅移除本资源的 Mock。仅改响应时直接走 Mock 预览。新增或改动熔断条件时在同一抽屉保留草稿，分两步预览确认，先发布熔断条件，再核实所有实例加载了本次预期版本，最后确认返回值。不自动重发，不宣称两次写入原子成功。未加载或部分成功时明确提示并允许重新检查。提示同一规则文件其他 Mock 的失效影响。切换资源、应用、租户或失去权限不得串用草稿。保留现有详情、命中次数及旧契约操作。

### Risks

- 第三方实际返回和模拟结果走同一个 Java 调用边界。编辑器只接受静态内容，示例不自动发布。禁止模拟登录、令牌、授权范围、支付、短信和内部服务，不把任何请求头或参数写入规则、快照或日志。保持现有文件限制和独立的 `SENTINEL_GROUP / <应用名>-degrade-mocks`，不改 Sentinel 原生数据格式、网关授权、数据库或部署配置。
- 多页请求即使仅最后一页命中 Mock，也不能把前几页作为完整快照落库。返回内容与业务协议不匹配仍按现有业务逻辑报错。两份文件之间存在短暂沿用原异常的窗口。中途变更、冲突或结果不明时停止后续写入。回退前移除新式响应并确认停用。

### Proof

- Java 17 定向单测和集成测试。真实 Sentinel、Feign 本机回环及隔离订阅替身覆盖打开熔断、返回嵌套 JSON、无实际网络请求、命中计数、普通失败、限流、半开恢复和撤销。以飞书实际方法签名验证注册、路径变量错配拒绝、关闭或覆盖适配器、注册表不匹配、缺少 Feign、旧契约及越界输入。System 验证真实解析、空列表、多页中途模拟、错误体、并发隔离和同步失败后零账号写入。Governance 验证两类接口仅一类有流量、混部、冲突、两次确认间 A 被已加载的 B 覆盖、过期摘要、撤销及权限。
- Admin 用 Vitest、Cypress 模拟接口核对中英文和窄屏、新建、编辑、关闭、两步确认、重读、异常、只读及切换资源。运行 Checkstyle、ESLint 和前端构建。本次仅实施并验证，不更新镜像，不请求真实飞书，不发布任何真实规则或 Mock。

## 2026-12-21 自定义 JSON 兜底实施记录

- 按用户在计划确认后的补充，业务代码自行处理熔断时不使用自定义 JSON。为此在阶段 C 已列出的 `SentinelMockRegistry.java` 增加 JSON 模式识别。适配器仅在申请入口遇到真实熔断拒绝时标记原有 REJECTED 异常，`withJsonFallback` 在业务处理返回后才为同名操作的未处理拒绝查找响应。业务返回值、null 和转换后的异常均保留。直接调用 Feign 不自动返回自定义 JSON。现有字段表单与 RestClient 行为保持不变。
- 业务方应把自己的 try/catch 放在传给兜底入口的调用内。框架不能自动判断调用栈外层是否另有 catch。拒绝为显式配置 Feign fallback 或 fallbackFactory 的方法登记 JSON。System 的飞书子部门、用户列表使用该入口。正式同步和试连在逐页解析前核实响应来源。
- Governance 对 JSON 操作核实唯一的固定 HTTPS GET 声明和已有运行样本。Admin 复用配置编辑器。仅修改返回值时核对打开时的版本。两份文件都修改时先确认完整熔断候选，待各实例都加载预期摘要且原返回值文件未变，再预览并单独确认 JSON。不自动重发，不更新镜像，不发布真实规则。

### 开发验证

- Java 17 离线临时副本。Boot 两个目标模块及依赖的单测和 Sentinel 集成测试共 123 项通过。真实 Feign 回环验证业务捕获、返回 null、异常转换、原样拒绝、限流、真实失败、命中次数、撤销与半开恢复。订阅使用隔离替身。
- System 定向验证 12 项通过，覆盖真实 Spring 上下文中两个飞书声明、部门解析、错误体、并发及第二页模拟时同步不进入数据写入事务。Governance 共 117 项通过，4 项因未启用专用 HTTPS、OIDC 或一次性 Sentinel 环境而跳过。验证同批未调用接口、混部或截断、版本替换、原生预览摘要、撤销及权限。Boot 与 Cloud 变更的 Java 文件 Checkstyle 零违规。
- Admin 的 Vitest 435 项和 Cypress 应用治理 38 项通过，ESLint 和 build:docker 构建通过。浏览器使用模拟接口，检查首次发布、只改返回值、切回异常、切换资源、两步确认、规则或响应中途变化、结果未明、只读与中英文窄屏。未访问真实飞书或配置中心，未部署。

## 2026-12-21 自定义 JSON 兜底实施确认

用户已确认符合补充计划，保留代码与验证结果。暂不更新镜像，不发布规则。

## 2026-12-21 补充计划 · 在下游熔断表单直接填写返回内容
Status: accepted

2026-12-21 用户确认按补充计划实施并验证，暂不更新镜像、不发布规则。

承接两仓 service-governance/spec.md 第 5、6 项和本计划 C。用户要求直接配置熔断时交给调用方的 JSON。取消用逐个方法登记、已存在的返回值、请求样本或命中记录作为填写前提。保持原生熔断、现有权限、独立发布和应用自身降级优先。

### Files that change

- Boot 的 macula-boot-starter-cloud-alibaba-sentinel 模块 README.md、dev.macula.boot.starter.cloud.alibaba.sentinel 下 SentinelMockContract.java、SentinelMockDocument.java、SentinelMockRegistry.java、SentinelAdapterAutoConfiguration.java、SentinelExternalFeignAdapter.java、SentinelMockRegistryTest.java、SentinelAdapterAutoConfigurationTest.java、SentinelMockSubscriptionIT.java。相邻 macula-boot-starter-cloud-alibaba 模块 config/SentinelExternalFeignIT.java。
- Cloud 的 macula-cloud-system 模块 README.md、dev.macula.cloud.system 下 config/SystemExternalHttpConfiguration.java、integration/feign/{FeishuOpenApi,DingtalkLegacyApi}.java、新增同包 FeishuDirectoryApi.java 与 DingtalkDirectoryApi.java、service/iam/support/{DirectoryHttpClient,FeishuAccountSourceAdapter,DingtalkAccountSourceAdapter}.java、config/ExternalFeignIT.java、service/iam/support/{FeishuDepartmentSelectionTest,DingtalkAccountSourceAdapterTest}.java、service/iam/impl/AccountSourceMockSyncTest.java。
- Cloud 的 macula-cloud-governance 模块 README.md、dev.macula.cloud.governance.service.support.sentinel 下 SentinelResourceCatalog.java、SentinelMockPolicy.java、SentinelRuleSupport.java、SentinelResourceCatalogTest.java、SentinelMockPolicyTest.java、SentinelGovernanceIT.java。
- Cloud 的 macula-cloud-admin 模块 README.md、src/views/governance/sentinel 下 RuleDrawer.vue、RuleForm.vue、MockResponse.vue、ResourceDetail.vue、resourceCatalog.js、ruleForm.js、rulePublication.js、useSentinel.js、src/locales/lang/{zh-cn,en}.js、tests/unit/{sentinelPublication,sentinelResponse,sentinelResources}.test.js、cypress/e2e/sentinel.cy.js。

### Order of work

1. Admin 在第三方 HTTP 出站熔断编辑区直接显示「熔断后处理 · 沿用原处理 / 返回自定义 JSON」。新建时默认沿用，切换即可输入、校验、格式化。使用空编辑器，不预填厂商样例，不触发下游请求。草稿只依赖所选资源、表单权限和用户输入，不依赖 mock 状态、contracts、独立文件读取成功、已有熔断规则或流量。没有选定资源时引导先选接口。有查看、发现和熔断编辑权限时，从全部规则新建也可以选目录中唯一可信的外部 HTTP 声明写草稿，即使 observed=0、actions=[]。界面将仅可起草的选项与可发布目标分开。保留旧字段表单入口。适用性和保存校验与编辑状态分开。移除详情和抽屉通用的「未上报」文案。旧字段模式、已确定的敏感业务不展示不可用的 JSON 选项。
2. 有已保存内容则回显，后台读取不得替换已编辑的值。发布前读取并核对完整文件，明确无文件才按空处理。读取失败或未知版本不得假定不存在或删除旧值。保留已读版本、检测并发，不盲目覆盖。切换为沿用原处理只在明确选择且预览确认后清除原项。轮询不清草稿，切换资源、租户、应用或权限失效时清理并防止旧请求晚到串值。
3. Boot 复用 ExternalFeign 现有方法、HTTPS 模板、资源名与 JsonNode 返回类型。把每个方法一个 Bean 的模式替换为按只读客户端类型批量解析，保留旧构造方式和字段协议。GET 保持 v1，特别是飞书原两项与已有文件逐项兼容。新增的查询组 POST 由批量入口使用专用版本 query-post-v1，固定标识只允许本机校验通过的 POST 批量项使用，旧入口不得冒用。仅对被应用划入纯查询组的固定第三方客户端开放，不从名字、GET 或 POST 猜业务性质。批量入口允许只读 POST 的静态映射和单个 Map 请求体形参，不读实参。拒绝自带 fallback 或 fallbackFactory、歧义、动态目标、非 JSON 和签名不匹配。沿用当前实际适配器核验和本机订阅。无接入的应用保持原行为。
4. System 将飞书和钉钉各自的部门详情、子部门、用户查询归入只读客户端，保留原资源名、请求与响应处理。令牌与授权范围留在原客户端。取消飞书两个按方法反射注册的 Bean，按查询客户端统一接入。调用方的公共查询入口兜底，仅捕获同一操作未处理的原始熔断拒绝。业务已捕获并返回、转译异常、真实失败、限流、超时或半开探测均不替换。调用栈外层任意 catch 无法预知，业务优先处理放在兜底入口内。命中时把用户输入的 JSON 对象交给原调用代码。正式同步、试连一旦命中则在任何业务解析、翻页或写库之前停止，部门选择保留现有解析和权限校验。授权根只能来自真实的授权范围，飞书详情的 open_department_id 和钉钉详情的 dept_id 必须与当前请求的授权根逐个一致，未通过即拒绝，不能借静态详情扩大可选范围。
5. Governance 复用现有资源目录和规则校验，仅当 JSON 的 query-post-v1、ExternalFeign 及查询组 POST 的声明、方法、协议和路径在各实例交叉吻合才允许只读 POST，拒绝旧格式 POST 和使用专用版本的 GET，旧协议仅 GET。各实例必须对同一目标和订阅一致。当前目录与校验会清空未观测资源的动作。仅对所有实例都能用唯一静态声明明确识别的外部查询，为零流量保留 degrade，仍标明未观测，其他动作保持原限制。在目录、预览与确认三处核对，非发现模式也要读取本机声明，不请求业务接口。无发现权限、歧义、缺失、截断或与实际样本冲突时不扩权。Admin 的聚合、入口、下拉、表单校验沿用治理端返回的可用动作，不能再统一按 observed 拦截。缺少执行支持或版本冲突时，保留草稿，预览前明确具体原因，不能先发布半套变更。核对完整规则摘要和原有两步确认，不假装已经生效。禁止任意脚本、模板、动态反序列化和凭据。登录、授权、交易写入和内部调用保持原处理。

### Risks

- 不用响应内容决定调用地址，不向管理端发送请求参数。自填的 JSON 可能与厂商格式不符，沿用原业务解析错误。仅运行时能够返回 JSON 的调用可发布自定义内容。用户填写不依赖服务返回样本，发布必须核实执行路径。
- 不新增表、权限、配置中心开关或依赖。混部时禁止新响应误发。两次确认间断开时按现有规则保留待核对状态。回退先撤销新增响应并核实加载，再退应用。执行范围为本地代码与隔离验证，不部署、不推送、不发布真实规则，不调用真实厂商。

### Proof

- Vitest 和 Cypress 覆盖零流量、无 mock 字段、无文件、目录迟到、读失败和冲突时仍能编辑，已有响应正确回显，主动清除与未编辑的区别，错误时零误发布，切换隔离和完整确认。覆盖全部规则进入、无样本且 actions 为空时可选并起草、不能绕过发布条件。检查双语、生产构建与抽屉实显。
- Boot 和 Cloud 运行 Java 17 定向单测、回环集成、编译打包与改动文件 Checkstyle。使用未写任何逐方法 Mock Bean 的新查询验证自定义 JSON，覆盖原飞书 v1 响应升级后与新增查询共存，拒绝冒用新版本、旧格式 POST 和错误方法。覆盖飞书 GET 与钉钉只读 POST、已有业务异常处理、旧格式、关闭、冲突、混部、半开恢复和限流。核实零调用可从列表进入，并能使用一致的静态声明完成预览与确认。覆盖未观测且缺声明、不可见、前后不一致时拒绝，其他动作不扩权。核实熔断期间零新增出站，真实失败不伪造。测试多个真实授权根收到相同静态详情或 ID 不符时拒绝。飞书和钉钉正式同步、试连命中模拟页时均不得成功或落库。

### 实施与开发验证记录 · 2026-12-21

- 按本补充计划完成。第三方 HTTP 查询在「熔断后处理」可直接选「返回自定义 JSON」。空白草稿不需要流量、规则、已有内容或 Mock 上报。读取失败或暂未核实执行支持时保留输入，阻止发布。提交前核对返回值文件，同步改动熔断条件和返回值时分别预览、确认。
- System 按只读客户端接入飞书和钉钉各三项查询，保留原资源名。现有飞书 GET 使用 v1，钉钉只读 POST 使用 query-post-v1。应用在兜底入口内自行处理的熔断优先。试连和正式同步命中模拟结果立即终止，授权范围与令牌未接入。调用栈外层的 catch 不可自动探测。
- 使用临时副本、隔离 Maven 仓库和 Java 17。Boot 定向测试 124 项通过，覆盖真实 Feign 回环的 GET 与只读 POST、已有业务处理、真实失败、熔断期间零新增出站和半开恢复。Cloud 的 System 368 项、Governance 120 项通过。另 4 项因未启用专用 HTTPS、OIDC 与一次性 Nacos 环境跳过。验证无流量静态声明、冲突、混部、多个授权根返回相同详情、正式同步不写入。两仓 27 个改动的 Java 文件 Checkstyle 零违规。
- Admin 的 438 项 Vitest、41 项 Cypress 应用治理用例与 build:docker 构建通过。浏览器使用模拟治理接口，验证空白编辑、读取异常、迟到响应、两次确认前的冲突、切换隔离、中英文与窄屏。ESLint 零错误，存在格式化告警，未整文件重排。测试副本补齐 IAM 共享模板路径后全量重跑通过。
- 实施文件和行为范围未变。逐一比对原工作区后写回，45 个文件与验证副本一致，git diff --check 通过。未调用真实第三方，未写入实际规则或更新镜像。

### 2026-12-21 下游熔断表单实施确认

用户已确认本次实现符合补充计划，保留代码与验证结果，暂不更新镜像、不发布规则。

## 2026-12-21 补充计划 · 仅在熔断拒绝时返回自定义 JSON
Status: accepted

2026-12-21 用户确认按修订稿实施并验证，只兜底熔断异常，不改业务逻辑、不部署、不发布规则。

承接两仓 service-governance/spec.md 第 5、6 项。按用户纠正，只改下游熔断兜底。在熔断表单选「返回自定义 JSON」即可自己填写，含截图中的 scopes。取消根据业务名猜测能否填 JSON 的限制。未改动的业务处理仍按原响应格式工作。

### Files that change

- Boot 的 macula-boot-starter-cloud-alibaba-sentinel 模块 README.md、SentinelMockContract.java、SentinelMockDocument.java、SentinelMockRegistry.java、SentinelMockRegistryTest.java，相邻 macula-boot-starter-cloud-alibaba 的 SentinelExternalFeignIT.java。
- Cloud 的 macula-cloud-system 模块 README.md、config/SystemExternalHttpConfiguration.java、integration/feign/{FeishuOpenApi,FeishuDirectoryApi,DingtalkDirectoryApi}.java、service/iam/support/{FeishuAccountSourceAdapter,DingtalkAccountSourceAdapter}.java、config/ExternalFeignIT.java、service/iam/support/{FeishuDepartmentSelectionTest,DingtalkAccountSourceAdapterTest}.java。
- Cloud 的 macula-cloud-governance 模块 service/support/sentinel/{SentinelMockPolicy,SentinelMockPolicyTest}.java、service/support/config/{ConfigPublication,ConfigPublishTest}.java。
- Cloud 的 macula-cloud-admin 模块 README.md、src/views/governance/sentinel/{ruleForm.js,RuleDrawer.vue,rulePublication.js}、src/locales/lang/{zh-cn,en}.js、tests/unit/{sentinelResponse,sentinelPublication}.test.js、cypress/e2e/sentinel.cy.js。

### Order of work

1. 先补回归，再去掉 Boot 以 .scopes 后缀拒绝查询的代码。运行时严格复用 SentinelOperations 的 DegradeException 判断和 withJsonFallback，只在同一调用的熔断拒绝未经业务处理时交还配置对象。不截获限流、超时、HTTP 错误、半开探测、业务异常或已被代码处理的结果。
2. System 飞书 scopes GET 使用现有 FeishuDirectoryApi，钉钉使用已有 DingtalkLegacyApi，只将这两处调用接入既有目录查询兜底。保留原资源名、地址、权限与响应解析。用户指定不改变 502、分页、部门选择、授权、试连或同步处理，不吞掉下游响应本身的业务错误。
3. Admin 对下游调用直接开放 JSON 输入，不用响应样本、名称黑名单或预置字段。旧字段表单保留。切换没有 externalApis 元数据的下游也能填写，不扩大可发布的原生动作。Boot、Governance 和 Admin 对齐静态 JSON 对象读写，取消一般业务词、字段名、普通文本的误拦，允许 auth_org_scopes、authed_dept 和普通消息。保留 JSON 结构和无损读写、文件容量、凭据保护与既有执行端匹配。专用返回文件按严格解析的结构检查敏感内容，真实凭据仍不可泄露，其他配置脱敏不改。未接入调用方可起草，不伪报生效。

### Risks

调用方会照常处理用户填写的返回，错误格式和业务错误码仍可能导致业务失败。原控制台保存方式、既有 GET v1、只读 POST 和历史返回值兼容。Boot 快照自动标明新 JSON 解析能力，不加用户开关。治理端仅对旧版无法解析的新内容核对各实例，预览和确认均复查，避免旧版拒收整份文件。回退旧版前恢复旧版兼容的内容。本次无数据迁移，不部署、不发布规则。

### Proof

- Boot 使用真实 Feign 回环触发熔断，验证原样返回、零新增出站、已处理异常和非熔断错误不会被替换。System 验证两处调用接入，保持原响应解析、分页、原有错误及同步行为。
- Governance 验证同声明新旧实例、混部、回退、保存预览、确认及回读。测试真实凭据仍受保护。Admin 用 Vitest、构建和 Cypress 覆盖截图入口及全部规则、填写和回显、切换资源、确认与回滚。

### 本轮实施与回归结果

2026-12-21 按修订稿完成代码和本地验证，实施范围无偏离。未改业务结果处理、权限、分页、试连或同步策略。未部署，未写真实 Nacos，未发布规则。

- 下游熔断表单可自行填写 JSON，去掉按操作名拦截的判断。原字段表单保留。飞书和钉钉的 scopes 沿用同一资源名和调用地址，接入既有兜底入口。只有同一调用未经业务处理的 Sentinel 熔断拒绝才会采用配置值。
- 在隔离副本和独立离线 Maven 仓库运行。先复现旧版拒绝 scopes、治理侧将正常消息误判为凭据、Admin 按名字隐藏入口。沙箱内 Mockito 和回环测试受限后在隔离副本完成重跑。
- Boot 两个 Alibaba 模块的 Sentinel 单测及集成测试通过 77 项。真实 Feign 回环验证了熔断时的原样返回与请求计数，以及限流、503、半开探测和业务代码已处理的结果不被替换。
- System 与 Governance 的单测及 Sentinel、ExternalFeign、ConfigPublish 集成用例通过 500 项。5 项依赖外部环境的用例按条件跳过。模拟配置中心核对新旧客户端、混部、回退、内容预览、确认、回读及凭据遮蔽。未调用真实第三方。
- Admin 全量 Vitest 通过 454 项，Docker 模式前端构建完成，Cypress 应用治理通过 47 项（接口由测试替身响应），覆盖授权范围填写、预览、确认、切换、回显和回滚。18 个改动 Java 文件 Checkstyle 无违规，前端改动文件 ESLint 代码检查通过（关闭 Prettier 规则）。

### 本轮实施确认

2026-12-21 用户确认符合计划，保留代码与验证结果，不部署、不发布规则。

### 2026-12-21 合并验证与审查修正

用户随后确认更新本地镜像，并要求将已验收的服务治理变更推送合并。本次连同 application-governance 下的累计统计与首次调用前配置一并复核。沿用第 5、6 项要求。为处理合并审查中的目录截断问题，补充 MVC 映射独立的截断提示及边界测试。此修正不增加远程操作、配置开关或规则。验证结果和复核见同目录 review-findings.md。
