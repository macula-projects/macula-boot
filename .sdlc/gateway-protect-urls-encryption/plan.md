# Plan: Gateway URL 保护清单加密 (from spec.md 2026-12-10)

Status: accepted

## Files that change

Gateway Starter 的模块目录为 `macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-gateway`。Java 路径相对于各自的 `src/main/java/dev/macula/boot/starter/cloud/gateway` 或 `src/test/java/dev/macula/boot/starter/cloud/gateway`。

- 主代码 `config/GatewayProperties.java`、`filter/ProtectUrlsEndpointFilter.java`、`filter/CryptoGlobalFilter.java`、新增 `filter/CryptoResponseData.java`。
- 测试 `config/GatewayPropertiesTest.java`、`filter/ProtectUrlsEndpointFilterTest.java`、`bff/BffGatewayIT.java`。
- 模块 `README.md`。

示例模块目录为 `macula-boot-examples/macula-example-alibaba-gateway`。

- `src/main/resources/static/crypto-demo/request.js`、`src/test/js/crypto-demo.test.cjs`。
- `src/test/java/dev/macula/example/gateway/crypto/CryptoDemoIT.java`、`README.md`。

## Order of work

1. 在 `GatewayProperties.ProtectUrl` 增加默认关闭的 `forceCrypto`，补配置绑定测试。
2. 在两个过滤器所在包提取包内可见的 `CryptoResponseData`。共用现有业务响应的数据值序列化和 `CryptoService.encrypt` 调用，保留业务过滤器对空字段、非 JSON 响应及异常的既有处理。两处直接复用 `CryptoService.decryptSm4Key`，无需添加一层包装或修改服务接口。
3. 清单端点沿用路径识别。在清单分支开始时设置 `Cache-Control: no-store`，保留现有来源拒绝和预检短路。两个头均未提供时按开关选择原明文结果或 `API_CRYPTO_KEY_NOT_EXIST`。任一头存在则校验两个头均为单值、非空并使用 SM4，拒绝容器保留为逗号合并值的重复头。解封、加密成功后再写入带密文 `data` 的响应。非法头、密钥或加密失败统一返回 `API_CRYPTO_ERROR`，错误正文、日志和响应头均不暴露密钥或清单。清单成功和错误均使用端点自身的响应写出路径，保留 `no-store`。单独保留公钥请求的响应契约。
4. Web 示例复用 `crypto-client.js` 的密钥生成、包装、解密能力。初始化先取公钥，再用一次性 SM4 密钥调用原清单端点，以独立元数据 Axios 实例发送头部。检查 `data` 为密文字符串，解密、解析和验证后才缓存。保留原并发合并、显式刷新与本地匹配行为。初始化失败继续阻止业务请求，下一次初始化允许重试。
5. 补配置、端点、BFF、示例 Java/JS 验证。文档给出可执行配置示例、兼容矩阵、请求头、跨域 CORS 预检、回退和启用顺序。

## Risks

- 先部署支持加密响应且保留默认兼容模式的 Gateway，再升级前端。只发送加密请求的新前端需要命中已升级的 Gateway 实例。兼容期间前端可回退到原版本。打开强制模式后，如需临时恢复旧客户端，先关闭配置开关。
- CORS 拒绝、预检和 BFF 同源限制发生在密钥解封之前。对旧路径识别命中的前缀路径、不同方法也执行同一清单强制判断，避免通过兼容入口取得明文。
- 匿名请求可执行公开握手，目标是降低直接明文扫描。沿用 HTTPS 和现有基础设施限流。无需密钥管理、依赖或持久化变更。

## Proof

- 用 `GatewayPropertiesTest` 查看默认值、显式开启和独立于业务开关的绑定。
- 用 `ProtectUrlsEndpointFilterTest` 验证明文/密文矩阵、`sensitive` 排除、`no-store`、错误不回退、预检和拒绝来源不调用加密服务、公钥与非目标路径保持既有行为。覆盖单个头、空头、重复头及合并值、未知算法、解封失败和加密失败，验证清单错误、预检及来源拒绝的 `no-store`，并验证普通 Gateway 的前缀路径及非 GET 请求在强制模式下拿不到明文。
- 用 `CryptoDemoIT` 走本地 SM2/SM4 实际密钥与清单密文，并继续跑已有业务请求加解密用例。用 `BffGatewayIT` 验证同源元数据的密文可解、清单加密未改变会话和业务过滤链。按各测试现有前置条件确认本地 Redis 或容器环境。BFF 测试通过 `MACULA_BFF_REDIS_PORT` 启用。
- 用 `node --test macula-boot-examples/macula-example-alibaba-gateway/src/test/js/crypto-demo.test.cjs` 验证公钥与清单的调用顺序、有效头部和清单解密、并发只加载一次、后续本地匹配及失败无回退。
- 按测试规则先运行 Gateway Starter 定向 Surefire 测试与示例 Node 测试，再运行涉及模块的 Failsafe 集成测试。按仓库规则检查变更 Java 文件与 README。

## 交付审查修订

公开清单只在加密分支把 SM2 解封和 SM4 加密交给专用有界调度器。单工作线程、32 个排队任务，达到容量时使用原加密错误契约。预检、明文和公钥分支沿用同步短路。端点关闭时释放调度器。沿用计划内的过滤器和端点测试，补线程隔离、排队饱和及明文路径验证。
