# Spec: 统一会员激活与账号来源的加密实现 (from intent.md 2026-12-03)
Status: accepted

## Source intent
[已确认的意图](intent.md)。用户补充说明会员激活尚未上线，希望统一为一套加密方案。该补充覆盖原意图关于会员激活使用 AES-GCM、读取旧 v1 信封及单独装配加密密钥的约束。

## Requirements
1. 会员激活使用现有 CryptoManager 和 CryptoContext 做加密与解密，沿用应用已配置的字段加密算法。
2. IAM 在账号来源凭据和会员激活会话间复用同一套 cf1 密文认证逻辑。账号来源凭据按来源 ID 绑定，会员激活按 Redis 会话键绑定。篡改密文、跨会话和跨用途使用时拒绝读取。
3. 会员激活从新的 Redis 会话命名空间开始，仅写入 cf1。保留会话 TTL 和状态流程。调用切换后删除 Boot 中的 AuthenticatedSecretCipher、专用单测和 README 中对应入口。

## Non-goals
本次范围为 IAM 的调用归并及 Boot 中无调用方的独立 GCM 工具清理。CryptoManager、CryptoContext、AlgorithmType、配置加密及 System 写入的账号来源凭据格式沿用现有契约。

## Design
- 将 IAM 现有的 cf1 解析、HMAC 校验和 CryptoManager 调用整理为两处业务调用共用的实现。原账号来源的认证域、密钥派生和输入拼接沿用既有约定，确保 System 写入的凭据仍可读取。
- 会员激活分配独立的用途标识，通过现有应用加密配置派生认证用密钥。先校验密文和会话绑定，再调用 CryptoManager 解密。激活功能继续使用独立索引密钥生成 Redis 键和业务摘要。
- 取消会员激活原有独立会话加密密钥装配及 AuthenticatedSecretCipher 的生产调用。TOTP 仓储旧测试夹具改用实际 SeedProtection 和字段加密路径，保留种子改名可读、跨归属拒绝以及数据库不保存明文的断言。API、页面和 Redis 状态流转保留当前接口。

## Data and interfaces
- cf1 信封继续由格式标识、密文和认证标签组成。会员激活与账号来源使用各自的认证域。
- 会员激活旧会话由原 TTL 到期，切换后从新命名空间开始。更新相关配置文档。

## Flagged concerns
- 删除公开类型: 本地 Boot、Cloud、Samples 和 MSE 源码中，会员激活是唯一生产调用，TOTP 仅在旧测试夹具中使用。删除对仓库外调用属于 API 变更，用户已确认本次删除范围，non-blocking
- 配置边界: 会员激活依赖应用已配置的加密能力，缺失有效密钥或算法不提供保密性时必须拒绝写入，non-blocking

## Verification strategy
- 用现有账号来源密文样本验证兼容，检查 System 写入、IAM 读取及来源不匹配时的拒绝。
- 验证会员激活的会话保存、过期、篡改拒绝、跨会话以及跨用途拒绝。检查新命名空间、应用加密配置异常及原索引密钥行为。
- 运行 Boot Crypto Starter、IAM 账号来源、会员激活及 TOTP 仓储测试，核对配置说明与实际调用，验证源码和发布产物不再包含被移除的独立 GCM 类。

依据为仓库 AGENTS.md、REVIEW.md 和 sdlc-design 技能。

用户回复「OK」「确认」批准删除范围和本版规格。
