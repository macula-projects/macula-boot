# 验证记录

- Boot Gateway 使用 Redis 和临时 TLS 证书运行 BffGatewayIT、BffMultiSpaGatewayIT，均通过。Cloud Gateway 使用对应 Starter 运行 16 项测试，通过。配置覆盖 IDE 默认关闭、显式 HTTPS、Docker 默认入口和自定义 IAM Issuer。
- Cloud IAM、Gateway、System、TinyID 及依赖测试统计 1448 项，1 项已有跳过。Admin 受影响的三个 Cypress 套件 82 项通过。完整 Vitest 的租户路由用例和完整 Cypress 的治理用例在基线也会失败。
- Android 与 iOS 示例已编译，真机、厂商登录和真实回调登记待联调。示例 Compose 和 archetype 模板的 Gateway 均读取 IAM_ISSUER_URI。Cloud Compose 的 TinyID 无宿主端口映射。
- 当前运行容器无法解析 IAM 的 Kiri 名称。通过宿主机别名探测 443 时 TLS 握手失败。上线前须从 Gateway 验证 IAM HTTPS、证书、发现文档、登录跳转和回调。当前环境仍使用旧配置。

## 服务端 HTTP Token 地址修复
- 回归先重现 HTTP Token 地址被拒绝。修复后 Gateway 184 项单元测试及 BffGatewayIT、BffMultiSpaGatewayIT 两项集成测试通过。
- 当前 Starter 已安装到本地 Maven 仓库与隔离构建缓存。Cloud Gateway 16 项测试通过，应用包内 Starter 与本次测试 JAR 的 SHA-256 一致。
- 新 Gateway 镜像已部署且健康。原镜像含旧 HTTP Token 特判，修复后该逻辑已移除。

- BFF 显式 HTTP 配置已完成回归，Gateway 184 项单元及 3 项集成测试通过，包括 HTTP Cookie、登录、会话、CSRF 与登出以及原 HTTPS 多 SPA 流程。跨 IAM/System 的调整尚未执行。

## 因子管理传输校验补充
- 用户单独确认取消因子管理及浏览器 Passkey/MFA 的服务端传输硬限制。Cloud 删除相关守卫及旧页面错误提示，保留原会话、身份复核、近期证据和 CSRF。
- IAM 完整回归 1032 项，0 失败、0 错误、1 项既有跳过；个人安全中心 Cypress 19 项全部通过。
