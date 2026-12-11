# Gateway BFF 与保护清单加密回移 5.x

Status: accepted

## 范围

以主线 #71、#72、#73、#74 的最终行为和 5.x 基线 `be7842ad` 为准。在 5.x 现有 Java 8、Spring Boot 2.7.18、Spring Cloud 2021.0.9、Spring Security 5.7 和 Jackson 2 上实现。

- Gateway Starter 支持默认关闭的同源 SPA BFF，保留单入口配置、多 SPA 登记和主线受限的本地 HTTP 模式。OAuth 授权码 + PKCE，Redis 存储登录事务、服务端 Token 和会话。浏览器使用会话 Cookie 和 CSRF 校验。
- `/gateway/protect/urls` 支持主线 SM2 封装 SM4 密钥的加密响应协议。默认保留无加密请求头的明文兼容行为。设置 `macula.gateway.protect-urls.force-crypto=true` 后要求加密请求头。公钥获取和业务加解密沿用 5.x 原协议。
- 修改 Gateway Starter 的 POM、自动配置登记、BFF、安全链、保护清单及相关 README 和测试。迁移范围限于这两项功能及其必要依赖。

## 实施顺序

1. 在 5.x 基线上建立隔离工作区。沿用 5.x BOM，通过可选 OAuth2 Client 依赖及装配条件保持既有使用方可启动。用 Java 8 兼容写法、Boot 2.7 配置绑定、Jackson 2、Redisson 3.25 和 Spring Security 5.7 对应接口移植 BFF 组件。核对自动配置顺序、默认关闭和既有 Bean 扩展点。
2. 单独为 BFF 入口匹配 OAuth 客户端、Cookie、Redis 命名空间和同源边界。使用配置确定回调地址，代理保留公开 Host，BFF 内部过滤来路转发身份头。BFF 会话中的 Token 进入 5.x 已有的 Opaque Token 内省、URL 角色授权、租户和下游 JWT 流程。验证实际路由和出站目的地。BFF 单独校验 CSRF，同源放行精确的 GET 保护元数据入口，既有 API 调用继续按 5.x 安全链处理。
3. 在清单路径上先处理 CORS 拒绝和预检，再验证成对且单值的 `sm4-key`、`sym-alg`。复用 `CryptoService` 和业务响应的序列化规则，在有界调度器处理清单解封与加密。清单响应使用 `Cache-Control: no-store`。解封、加密或排队失败沿用加密错误响应。保留 5.x 清单路径匹配和结果格式。
4. 更新 Gateway Starter README，记录保护清单加密客户端协议和 BFF 入口配置。

## 验证

- 保留 Gateway 原回归，补配置绑定、默认关闭、依赖缺失、清单开关、重复或非法加密头、CORS 预检与拒绝、无明文回退、业务签名和加密行为验证。
- 使用独立回环 Redis 和本地模拟 IAM，测单入口和多入口登录、PKCE、跨入口隔离、刷新、登出、CSRF、授权拒绝、原 API 认证及出站边界。验证 BFF 同源可读取并解密清单，浏览器无 OAuth Token。
- 执行实际 SM2/SM4 HTTP 互通及 5.x Gateway Starter 的 Maven 测试。用 Java 8 或 release=8 验证兼容性，明确区分当前基线、回移后的验证和外部联调。
- 当前基线 `be7842ad` 已通过 Gateway `SecurityHardeningRegressionTest`，6 项通过，失败、错误和跳过均为 0。

## 5.x 适配记录

- Spring Security 5.7 使用独立的 Opaque Token 认证过滤器复用原内省器，并将认证回退的响应写入延迟到订阅时。角色拒绝仍使用原 401 业务错误体。BFF 在自身安全链读取 `ignore-urls`，资源服务器配置沿用 5.x 基线。
- Redis Lua 使用 Redisson 3.25 的 `ReturnType.INTEGER`。Jackson 2 通过显式构造器保存同一会话 JSON 字段。
- 根据用户的范围纠正撤回 Gateway 浏览器示例和相关配置、通用转发头、独立业务签名日志及业务响应加密重构。测试夹具保留 Boot Actuator 自动配置，以运行 5.x 实际 Sleuth 路由。
