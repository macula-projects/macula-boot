# Spec: Gateway Demo 会话密钥复用 (from intent.md 2026-12-10)

Status: accepted

## Source intent

[已接受的意图](intent.md)要求 Demo 前端复用 SM4 密钥和 SM2 封装值，并由 Macula Cloud Gateway 复用成功解封的结果。

## Requirements

1. 同一标签页为同一 Gateway 公钥复用一组 SM4 密钥和 SM2 封装值，页面刷新后可以恢复尚未过期的记录。保护清单的加密加载与受保护业务请求可以使用同一组值。
2. 密钥的固定有效期为 5 分钟，从生成时开始计算。到期或加载到不同公钥后，后续请求生成并封装新密钥。刷新保留初始到期时间，新会话重新生成密钥。
3. 已发出的请求保存自身密钥上下文，轮换不改变其响应解密，且不重发业务请求。
4. 每次签名独立生成时间戳和 nonce。未受保护及跨源业务请求按原规则处理。密钥仅写入标签页 `sessionStorage`，避免跨会话持久化、请求诊断或日志。

5. Macula Cloud Gateway 对同一实例、同一 SM2 私钥和同一封装值复用成功解封的结果。缓存设固定有效期和容量上限，失败不入缓存。
6. 缓存仅影响解封次数，签名、时间戳、nonce、认证和授权仍按原请求执行。

## Non-goals

范围限定于 Macula Boot Demo 前端及 Macula Cloud Gateway 的本地加解密实现、相应测试和说明。Macula Boot Starter 的过滤器、Demo Java 服务和其他客户端沿用现有行为。

## Design

遵循仓库 `AGENTS.md`、`REVIEW.md` 和 `.agents/rules/testing.md`。在 `createRequest` 内维护单组密钥材料，并按 Gateway Origin 在当前标签页的 `sessionStorage` 记录公钥、原始密钥、封装值和固定过期时间。恢复时校验记录和有效期，存储不可用时使用页面内存。页面刷新复用有效记录并重新获取清单。主动刷新或加密异常重新取公钥。清单和受保护请求在发送前以现有 Gateway 公钥取得有效密钥。生成和封装同步完成，连续或并发请求共用有效密钥。用单请求上下文保留发送时使用的密钥，完成后释放。

Macula Cloud 的 `dev.macula.cloud.gateway.crypto.impl.CryptoLocaleServiceImpl` 在 `decryptSm4Key` 实现点使用进程内有界缓存。封装值的摘要作键，成功解封的 SM4 密钥作值。相同输入并发加载合并。缓存限定到当前 SM2 密钥实例，重启或密钥更换后重新建立。拟采用写入后 5 分钟过期，命中不延长有效期。Cloud 实施遵循其 `AGENTS.md`、`REVIEW.md` 和 `.agents/rules/backend-development.md`，源码修改前保留 Cloud 的已接受实施计划。

## Data and interfaces

公钥入口、清单入口、`sm4-key`、`sym-alg` 和响应格式沿用现有 Gateway 协议。密钥为 Demo 标签页会话及 Cloud 进程内的短时数据。缓存过期后恢复使用已有解封流程。缓存过期与协议中的凭据有效期独立。

## Flagged concerns

- SM4/ECB 会话内复用: 相同明文块产生相同密文块，影响机密性，限定为短时 Demo 行为，non-blocking
- 标签页存储: 同源脚本可读取 `sessionStorage`，因此仅用于 Demo。5 分钟有效期仍适用于浏览器恢复会话，non-blocking
- Cloud 缓存密钥生命周期: 解封结果保留在单个节点内存中，使用写入后过期和容量上限约束。不写入 Redis、日志或诊断输出，non-blocking
- Cloud 多副本: 每个实例仍使用自身现有 SM2 密钥。复用效果按同一节点验证，多副本公钥一致性或会话亲和沿用当前部署边界，non-blocking

## Verification strategy

- Node 测试验证相同请求实例的并发和连续请求复用封装值，签名 nonce 仍各自生成。模拟时钟验证到期轮换与旧请求成功解密，并覆盖公钥变化、同标签页刷新复用及新会话隔离。
- 运行实际 Gateway 示例的 HTTP 集成测试，验证原端点、签名和业务加解密仍互通。
- Cloud 测试用真实 SM2 封装值验证缓存命中、按键隔离、同键并发、过期和容量、失败不入缓存，并验证新实例无法沿用旧实例的解封结果。以实际 SM2 解封调用次数验证收益。
