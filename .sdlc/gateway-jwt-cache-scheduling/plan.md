# Gateway 派生 JWT 缓存调度修复

状态为已接受。2026-11-29，Rain 确认修复并更新本机 Gateway。

- 本机 Admin 登录间歇返回 500。Gateway 日志显示 `AddJwtGlobalFilter.generateJwtToken` 的阻塞 Redis 读取遇到 `InterruptedException`。
- 在 Gateway Starter 的既有测试类复现认证上游线程在取消后被中断的情况。将派生 JWT 的 Redis 读写和签发放到独立的有界弹性调度任务中。保持可信主体获取、签名、缓存键、有效期、请求头清理和失败传播逻辑。
- 运行 Gateway 相关回归，以确切构建产物更新本机 Gateway 镜像并核对实际登录。变更范围为 Gateway Starter 过滤器、测试和 README。

## 验证

- 旧实现的中断回归在 Redis 读取时失败。修复后 Gateway 模块 114 项测试通过，两个变更 Java 文件 Checkstyle 为零违规。
- 本机镜像沿用运行中的 Gateway 依赖，只替换通过测试的 `AddJwtGlobalFilter.class`。更新后使用真实浏览器会话重新加载控制台，用户、租户、菜单三个请求均返回 200。验证期间未再出现已定位的 Gateway 中断错误。
