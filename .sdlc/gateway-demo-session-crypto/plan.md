# Plan: Gateway Demo 会话密钥复用 (from spec.md 2026-12-10)

Status: accepted

## Files that change

Macula Boot 的 `macula-boot-examples/macula-example-alibaba-gateway/` 下：

- `src/main/resources/static/crypto-demo/request.js` 和 `src/main/resources/static/crypto-demo/demo.js`
- `src/test/js/crypto-demo.test.cjs`
- `src/test/java/dev/macula/example/gateway/crypto/CryptoDemoIT.java`
- `README.md`

Macula Cloud 的 `macula-cloud-gateway/` 下：

- `src/main/java/dev/macula/cloud/gateway/crypto/impl/CryptoLocaleServiceImpl.java`
- 新增 `src/test/java/dev/macula/cloud/gateway/crypto/impl/CryptoLocaleServiceImplTest.java`
- `pom.xml` 和 `README.md`

## Order of work

1. Demo 的每个 `createRequest` 实例维护一组会话密钥，按 Gateway Origin 存入同一标签页的 `sessionStorage`。页面刷新恢复有效记录，并重新拉取策略清单。由同步选择逻辑核对当前 SM2 公钥和从生成时间起计算的 5 分钟有效期。初始化、清单刷新和受保护业务请求共用当前封装值。相同公钥的清单刷新不延长有效期，发现新公钥立即换钥。
2. 清单加载和业务请求取得本次密钥快照。已发送请求在轮换后仍用自身快照解密。只有当前元数据可更新共享密钥。异步取 Token 或签名后再次确认使用的元数据版本仍有效。若公钥或规则已切换，结束尚未发送的请求，调用方可按现有方式重试。沿用现有响应上下文释放、独立签名 nonce、跨源和普通业务请求行为。诊断展示脱敏 `sm4-key`，发送到 Gateway 的请求头保留封装值。
3. Cloud Gateway 的 `CryptoLocaleServiceImpl` 在现有 SM2 私钥生命周期内持有单实例 Caffeine 缓存。使用现有 BOM 管理版本，在模块 POM 显式声明库。对原封装字符串取 SHA-256 作为键，保留已有密文编码兼容。使用同键原子加载合并并发。只缓存成功解封且符合 32 位十六进制 SM4 密钥契约的值，失败沿用现有错误路径。缓存最大容量拟定 4096 条，写入后 5 分钟过期，命中不续期。将 SM2 与缓存作为同一代状态原子替换。每次解封只捕获一份状态，旧私钥的在途解封只能写入旧缓存。
4. 增加 Demo 和 Cloud 回归测试，补两个 README。使用 Demo 现有 HTTP 集成测试证明与原协议互通，Cloud 使用真实 SM2 并计数底层解封调用。

## Risks

- 短期复用仍使用 Demo 现有 SM4/ECB，重复明文块会留下相同的密文块。范围限定在 Demo 行为，Cloud 仅复用传入封装值匹配的解封结果。
- 缓存为进程内加速。重新部署、失效、淘汰或节点切换都可按原协议重新解封。缓存有效期独立于请求签名时间窗。缓存未命中时保留原解封开销。
- Cloud 各节点沿用自身 SM2 密钥。历史部署的公钥获取与业务请求节点亲和要求继续适用。缓存及其密钥材料不写入 Redis、响应、日志或外部监控。
- 两侧协议一致，可独立升级或回退。Boot 和 Cloud 源码分别遵循本仓库的实施计划审批。原清单端点改动由其现有 SDLC 工件跟踪。

## Proof

- Node `crypto-demo.test.cjs` 验证同页连续与并发调用共用封装值、清单加载合并、独立 nonce、时钟精确边界、同公钥刷新不续期、公钥变更换钥、取 Token 与公钥刷新交错、新实例隔离、旧请求响应正常解密、明文与跨源业务路径。单独断言线上封装值稳定及其在追踪信息中隐藏。
- Boot `CryptoDemoIT` 执行实际 HTTP、公钥、清单和签名加解密回归。补同一个 Axios 实例发两条真实 HTTP 业务请求的用例，证明两次使用同一封装值且响应均可解密。
- Cloud `CryptoLocaleServiceImplTest` 使用真实 SM2 数据，验证重复输入仅解封一次、并发合并、不同输入独立、失败不入缓存、写入固定 TTL、容量限制、SM2 实例隔离以及原编码兼容。覆盖旧加载在换代后完成也不能污染新私钥的缓存。通过可控时钟与计数断言检查行为，避免实际等待有效期。
- 两边按各自仓库规则执行受影响模块测试与变更 Java 文件 Checkstyle，记录集成测试环境及跳过项。检查两个仓库的源码差异均在各自范围内。

## 实施补充

用户要求缓存公钥，并在解密异常后重新取公钥。沿用 Demo 内存元数据缓存，清单遇到加密失败时重新取公钥并重试一次。业务遇到加密错误码或响应解密异常时刷新公钥和清单，保持原失败结果，避免重发已提交业务。Node 验证轮换恢复、一次重试上限和业务无重放。改动使用已列出的文件。

用户进一步明确同一标签页刷新后应保留密钥材料。Demo 使用按 Gateway Origin 隔离的 `sessionStorage` 保存公钥、SM4 密钥、封装值和初始到期时间，刷新时复用有效记录并重新获取清单。为区分浏览器刷新和主动重新获取公钥，同步调整 Demo 的初始化调用。存储受限时回退页面内存。Cloud 实施范围保持已批准的解封缓存。

交付审查后补充：清单解密失败或收到加密错误时，仅清除导致失败的那组密钥材料。公钥未变化时也重新生成封装值，保留并发已换新的材料和已发出请求的快照。
