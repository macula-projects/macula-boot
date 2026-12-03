# Plan: 统一会员激活与账号来源的加密实现 (from spec.md 2026-12-03)
Status: accepted

## Files that change

Macula Boot

- `macula-boot-starters/macula-boot-starter-crypto/src/main/java/dev/macula/boot/starter/crypto/secret/AuthenticatedSecretCipher.java`，删除。
- `macula-boot-starters/macula-boot-starter-crypto/src/test/java/dev/macula/boot/starter/crypto/secret/AuthenticatedSecretCipherTest.java`，删除。
- `macula-boot-starters/macula-boot-starter-crypto/README.md`，移除该类的用法。

Macula Cloud

- `macula-cloud-iam/src/main/java/dev/macula/cloud/iam/service/account/support/AccountSourceCredentialCrypto.java`，复用 cf1 编解码实现。
- `macula-cloud-iam/src/main/java/dev/macula/cloud/iam/service/account/support/AccountCredentialCipher.java`，新增 IAM 内的共用 cf1 实现。
- `macula-cloud-iam/src/main/java/dev/macula/cloud/iam/service/account/support/MemberActivationSessionStore.java`，通过同一实现读写激活会话。
- `macula-cloud-iam/src/main/java/dev/macula/cloud/iam/service/account/support/MemberActivationProperties.java`，移除激活会话专用的 cryptoKey 属性。
- `macula-cloud-iam/src/test/java/dev/macula/cloud/iam/integration/identity/ad/AccountSourceCredentialCryptoTest.java`，保留跨服务密文夹具，更新构造装配。
- `macula-cloud-iam/src/test/java/dev/macula/cloud/iam/service/account/impl/MemberActivationServiceTest.java`，更新配置夹具。
- `macula-cloud-iam/src/test/java/dev/macula/cloud/iam/service/account/support/MemberActivationSessionStoreTest.java`，新增会话命名空间、绑定、生命周期和配置异常测试。
- `macula-cloud-iam/src/test/java/dev/macula/cloud/iam/service/mfa/totp/TotpCredentialRepositoryIT.java`，使用现行 TOTP 签名及字段加密路径。
- `macula-cloud-iam/README.md`，更新会员激活配置说明。

## Order of work

1. 在 IAM 将账号来源的 cf1 标签生成、解析、常量时间验证和 CryptoManager 调用归并。保留账号来源的认证域、标签输入和公开读路径，通过已有 System 密文样本验证兼容。
2. 会员激活传入自身认证域及服务端生成的 Redis 会话键，切换到共用 cf1 实现。仅采用当前 IAM 配置的 AES 加密，缺少有效密钥或算法不符时拒绝保存。只切换 Redis 会话数据和租约的命名空间，保留原过期语义、限流键及会员摘要的命名空间和独立索引密钥。移除会员激活专用会话加密属性并更新文档。
3. TOTP 仓储测试通过现有 Spring 配置获取 SeedProtection，使用同一份身份、凭据 ID 和种子版本签名与解签，继续通过现有 MyBatis 加密拦截器落库。
4. Cloud 的生产与测试引用清除后，删除 Boot 类、专用单测和 README 章节。用独立 Maven 缓存或隔离构建证明 Cloud 使用的是删除该类后的 Boot 产物。

## Risks

- cf1 原始账号来源的标签输入变动会导致已有凭据不可读。固定使用原跨服务样本，校验错误来源拒绝。
- 会员激活依赖应用 AES 配置，使用独立认证域和会话绑定，拒绝无有效密钥的配置。由于当前功能未上线，旧激活会话随原 TTL 到期。
- **需明确接受的差异**。现有 AES 为 ECB，前缀或其他相同明文块可以在密文间被关联。HMAC 提供完整性和用途绑定。会员激活改用现有 cf1 会放弃原 GCM 的随机化保密性，计划批准时需要明确确认这一取舍。
- 移除的是 Boot 公开类型。变更须同时交付两仓库源码，防止 Cloud 从旧 SNAPSHOT 误编译通过。

## Proof

- 运行 Boot Crypto Starter 定向 Maven 测试，覆盖现有字段、配置加密及启停行为。
- 运行 Cloud 账号来源、会员激活服务和会话存储测试，覆盖旧 cf1 样本、篡改拒绝、跨会话和跨用途拒绝、TTL 和非法加密配置。
- 在具备隔离 MySQL 的环境执行 TOTP 仓储集成测试，验证改名后仍可正确解码、变更归属或签名时拒绝且数据库无明文种子。
- 发布产物构建检查 Boot Crypto JAR 已移除 AuthenticatedSecretCipher，Cloud 以该实际 JAR 编译并通过验证。交付改动和验证结果。

用户回复「YES」接受计划及 AES/ECB 的取舍。

## 实现阶段检查

- Boot Crypto Starter 使用 `mvn -o -pl macula-boot-starters/macula-boot-starter-crypto -am clean package`，28 项通过，无跳过。构建后的 Starter JAR 中已无 AuthenticatedSecretCipher。
- Cloud 使用替换了该 Starter JAR 的隔离 Maven 缓存执行目标测试。28 项通过，无跳过，其中 12 项为隔离 MySQL 8.4 上的 TOTP 仓储集成测试。System 旧 cf1 密文样本、激活会话写入/读取与绑定均验证通过。
