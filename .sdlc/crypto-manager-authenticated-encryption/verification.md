# 验证记录

- Boot Crypto Starter 定向 `mvn -o -pl macula-boot-starters/macula-boot-starter-crypto -am clean package`，28 项通过，无跳过。新 JAR 无 AuthenticatedSecretCipher。
- Cloud 上一轮隔离 MySQL 8.4 执行 TOTP 仓储集成测试，12 项通过，无跳过。覆盖真实 SeedProtection 与字段加密。
- 交付阶段重新编译 IAM 并执行 16 项相关测试，覆盖账号来源原 cf1、会员激活流程、Redis 会话认证和 TOTP 服务。构建检查使用隔离缓存固定的新版 Crypto Starter，并比对实际嵌入 JAR。
- 改动不涉及评审配置、钩子或技能，本次验证为受影响模块的定向回归。
