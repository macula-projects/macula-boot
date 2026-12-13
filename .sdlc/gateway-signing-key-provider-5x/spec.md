# Spec: Gateway 下游 JWT 签名密钥扩展（5.x，2026-12-13）
Status: accepted

## Source intent
[已确认的意图](intent.md)。设计依据包括 main 的 #77、5.x JWT 配置和现有覆盖测试。仓库中未发现额外的安全或数据处理政策文件。

## Requirements

1. 应用可使用与 main 相同的 `SigningKeyProvider.loadSigningKey()` 接口提供 RSA 私钥。
2. 保留 5.x 的 Java 8 兼容性、现有公开构造方法、Spring Bean 名称及 `macula.gateway.jwt` 的配置与默认值。默认 JKS 仍由应用提供，现有 Starter 打包方式延续。
3. 自定义 `JWKSource` 优先。仅覆盖 `JwtEncoder` 的应用仍可依赖框架装配的 `JWKSource`。显式配置错误时启动失败，错误消息沿用现有脱敏行为。
4. 默认签发器与 JWKS 端点共享启动时加载的密钥。JWKS 只发布公钥参数。

## Non-goals

范围限于 5.x Gateway 下游 JWT 签名密钥装配和兼容验证。

## Design

将现有 KeyStore 读取逻辑提取到 `KeyStoreSigningKeyProvider`，沿用资源限制和密码处理。成功加载时，仅实际使用默认 KeyStore 密码才发出告警。`JwtConfiguration` 在自定义 Provider 和自定义 `JWKSource` 均缺席时注册默认 Provider。Spring 向 `jwkSource(SigningKeyProvider)` Bean 工厂直接注入 Provider。容器使用同一签名来源装配 JWT 编码器和 JWKS 端点。

## Data and interfaces

`SigningKeyProvider.loadSigningKey()` 返回包含私钥的 `RSAKey`。框架创建默认 `JWKSource` 时校验其返回值，保留已有 `JwtEncoder` 和 JWKS 装配入口。

## Flagged concerns

- 示例 JKS 仍为公开材料: 5.x 为兼容旧部署保留默认配置，使用默认 KeyStore 密码时在加载成功后告警，生产环境需要配置独立密钥，non-blocking
- Bean 条件装配: 自定义 `JWKSource` 应绕过默认 KeyStore，即使 KeyStore 配置不可用，须在 Spring 上下文中验证覆盖行为，non-blocking

## Verification strategy

覆盖旧默认配置、显式错误配置、自定义 Provider 签发与 JWKS 公钥验签，以及自定义 `JWKSource` 和 `JwtEncoder` 的覆盖行为。运行 5.x Gateway 相关 Maven 测试。
