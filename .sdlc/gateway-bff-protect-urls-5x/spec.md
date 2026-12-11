# Gateway BFF 与保护清单加密回移 5.x

Status: accepted

按用户确认的回移范围兼容 Java 8、Spring Boot 2.7 和 Spring Cloud 2021。行为来自主线合并的 SPA BFF、保护清单加密和多入口 BFF。

## Verification strategy

使用本地 IAM 和隔离 Redis 验证同源会话、跨入口隔离以及既有 API 授权链。使用实际 SM2/SM4 验证保护清单协议。完整回归范围见已批准的 plan.md。
