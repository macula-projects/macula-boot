# Plan: Gateway 下游 JWT 签名密钥扩展（5.x，来自 2026-12-13 规格）
Status: accepted

## Files that change

- `macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-gateway/src/main/java/dev/macula/boot/starter/cloud/gateway/config/GatewayProperties.java`
- `macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-gateway/src/main/java/dev/macula/boot/starter/cloud/gateway/security/jwt/SigningKeyProvider.java`
- `macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-gateway/src/main/java/dev/macula/boot/starter/cloud/gateway/security/jwt/KeyStoreSigningKeyProvider.java`
- `macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-gateway/src/main/java/dev/macula/boot/starter/cloud/gateway/config/JwtConfiguration.java`
- `macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-gateway/src/test/java/dev/macula/boot/starter/cloud/gateway/config/JwtConfigurationTest.java`

## Order of work

1. 沿用 main 的 Provider 接口，将 5.x 的本地 KeyStore 加载逻辑移入默认实现。沿用现有依赖、资源限制、输入校验、密码清理和告警。
2. 在 `JwtConfiguration` 注册可覆盖的默认 Provider。按 main 的方式将 `SigningKeyProvider` 作为 `jwkSource(SigningKeyProvider)` Bean 工厂方法参数。保留两个公开构造方法。沿用现有 `JwtEncoder` 条件。
3. 添加兼容回归。用隔离 RSA 密钥或临时 KeyStore 覆盖 Spring 装配、签发、JWKS 和错误处理。

## Risks

- Spring 的缺省条件按注册顺序求值。用真实 Gateway 自动配置入口验证自定义 Bean 优先级及 JWKS 端点装配。
- 默认 JKS 由应用提供。测试在临时目录生成 JKS，通过测试类加载器加载 `classpath:jwk/jose.jks`。
- 新 Provider 返回 RSA 私钥时，JWKS 继续经现有端点输出公钥。返回空值或公钥时默认签名来源创建失败。
- 回退本次源码变更即可恢复原有装配。应用侧配置和密钥资源沿用原位置。

## Proof

用 `JwtConfigurationTest` 验证默认配置、显式错误配置、Provider 签发与 JWKS 公钥验签、无效 Provider、自定义 `JWKSource` 短路及容器的 `jwkSource` Bean 名称。复用 `SecurityHardeningRegressionTest` 验证自定义 `JwtEncoder` 和文件 KeyStore。运行 Gateway Maven 测试并按 Java 8 API 编译。

## 实施调整

按用户确认的告警规则，只在成功加载时实际使用默认 KeyStore 密码才告警。`GatewayProperties.java` 增加共享默认值常量，测试用相同 classpath 路径分别验证默认密码与自定义密码。

按用户最新要求直接向 Bean 工厂方法注入 `SigningKeyProvider`。按随后确认的范围删除无参 `jwkSource()`。调用方通过注入 `JWKSource` Bean 获取签名来源。
