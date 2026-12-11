# Gateway 5.x 独立审查

## 第 1 轮

- 阶段：Deploy。
- 范围：以 `be7842ad` 为基线的 Gateway BFF 与保护清单加密回移。5.x 分支没有 REVIEW.md，本轮使用主线 REVIEW.md 的 Bugs、Security、Compliance 规则。
- 独立审查和复核确认两项文档问题，均已修正。重复抑制 0，复核驳回 0。

| 级别 | 位置 | 发现及处理 |
| --- | --- | --- |
| Minor | Gateway Starter README 的 CryptoService 实现 | 以 UTF-8 字节构造 SM4 密钥与新增清单协议的 32 位十六进制契约不兼容。改用 HexUtil.decodeHex，并核对公钥格式及 SM2 封装说明。 |
| Minor | 同一实现的初始化代码 | 旧示例在 DEBUG 级别打印 SM2 私钥。移除示例中的密钥日志。 |

运行时代码审查未发现额外问题。Compliance 未发现适用要求未满足。文档外的生产和测试源码保持已验证版本。

## Recurring

本轮未发现需要新增治理条款的重复问题。
