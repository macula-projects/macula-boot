# Spec: Gateway URL 保护清单加密 (from intent.md 2026-12-10)

Status: accepted

## Source intent

[已接受的意图](intent.md)要求在原清单端点复用现有加解密协议，支持兼容迁移和独立强制加密。

## Requirements

1. 继续通过 `GET /gateway/protect/urls` 拉取清单，登录前后使用同一流程，清单只包含 `crypto` 和 `sign`。
2. `macula.gateway.protect-urls.force-crypto` 默认 `false`。两个加密头都未提供时，兼容模式返回原明文结构，强制模式返回缺少密钥的业务错误。
3. 两种模式均支持有效的 `sm4-key` 与 `sym-alg: SM4`，以既有业务响应协议加密 `Result.data`。
4. 任一加密头存在便按加密请求处理。缺项、空值、重复头、不支持的算法、密钥解封失败或响应加密失败均返回加密错误，错误正文和日志不包含密钥、清单正文或底层异常消息。
5. 清单端点各类响应禁止共享缓存。保留普通网关的 CORS 短路和 SPA/BFF 的既有同源入口校验。
6. 示例客户端初始化或显式刷新时获取并解密清单，合并并发加载，后续请求本地匹配。请求过加密清单的客户端遇到明文、错误或解密失败时停止依赖清单的请求。

## Non-goals

范围限于清单响应保护、示例客户端和迁移配置。业务接口协议、认证授权规则、登录状态判定、公钥端点响应以及密钥管理机制沿用现有行为。

## Design

- 遵循仓库 `AGENTS.md`、`REVIEW.md`、`.agents/rules/starter-development.md` 和 `.agents/rules/testing.md`。
- `ProtectUrlsEndpointFilter` 继续在安全链前短路处理元数据。其 CORS 决策与预检退出先于读取清单或解封密钥。已有的入口路径识别继续覆盖同一端点，开启强制加密后，同一过滤器能识别的路径均不能获取明文清单。
- 通过现有 `CryptoService` 复用 SM2 解封和 SM4 加密。只有可直接共用且保持原语义的响应数据加密逻辑从 `CryptoGlobalFilter` 提取。清单端点自行实现可选或强制的头校验，业务过滤器的现有匹配、请求解密和响应包装逻辑保持原有契约。
- 先生成完整密文再写响应，失败时只返回业务错误。使用 HTTPS 加载公钥和清单。浏览器为每次清单加载生成新密钥，完成后仅在客户端内存中缓存解析后的策略。完成迁移后逐环境开启强制开关。

## Data and interfaces

沿用 `/gateway/protect/key`、`/gateway/protect/urls`、`sm4-key`、`sym-alg` 和现有 `Result` 外壳。兼容响应的 `data` 是清单对象，加密响应的 `data` 是使用 `CryptoService.encrypt` 生成的密文字符串。强制模式完全缺头时使用 `API_CRYPTO_KEY_NOT_EXIST`，已尝试加密但参数无效或处理失败时使用 `API_CRYPTO_ERROR`。清单响应设置 `Cache-Control: no-store`。客户端依据已发送的加密头和响应数据类型判断响应契约。清单开关对应 `GatewayProperties.ProtectUrl.forceCrypto`，独立于业务接口的 `macula.gateway.force-crypto`。

## Flagged concerns

- 匿名客户端能模拟握手: 强制加密消除直接读取明文的路径，能执行公开握手的客户端仍可获得规则。与已接受的防普通扫描目标一致，non-blocking
- 复用业务 SM4 协议: 整体仍使用现有实现，依赖 HTTPS 校验传输端点与完整性。公开入口增加 SM2 解封成本，应先验证头部和入口边界，部署时按需要利用既有边缘限流，non-blocking
- 跨域前端: 新的自定义请求头可能触发预检，需要确认已有 CORS 策略允许这两个头。同源 SPA/BFF 继续使用原入口校验，non-blocking
- 分环境启用时间: 生产调用方需先完成迁移。默认兼容交付，开启前由各环境确认调用方与 CORS 配置，non-blocking

## Verification strategy

- 配置绑定验证默认兼容与显式开启。端点测试覆盖明文兼容、真实密文可解、强制模式缺头、半组头、空值、重复头、未知算法、解封失败、加密失败、清单投影和禁止缓存。
- 验证预检与拒绝来源不会调用加密服务，BFF 同源入口可取得密文，原业务接口加解密和公钥端点继续按现有契约工作。
- 示例测试覆盖公钥先获取、加密头、解密解析、并发合并、业务请求本地匹配、失败时无明文回退。README 补接口示例、CORS 和切换说明。
