# 网关路由管理与内部 API 发现验证记录

## 2026-12-16 Boot 管理面

- 基于 `main` 的 `9727bfbb` 和当前工作区运行。Java 17，Nacos `v3.2.4` 使用一次性容器，仅绑定本机回环地址。测试后已停止并移除容器。
- 执行 `MACULA_TEST_NACOS_ADDRESS=127.0.0.1:28848 mvn -o -pl macula-boot-starters/macula-boot-starter-springdoc,macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-alibaba -am verify -Dit.test=SpringDocIT,NacosManagementRegistrationIT -Dfailsafe.failIfNoSpecifiedTests=false`。249 项单元测试和 4 项指定集成测试通过，0 失败、0 错误、0 跳过。日志为 `/tmp/macula-gateway-route-stage1-live.log`。
- `SpringDocIT` 使用临时证书和两个实际监听端口，验证 System 身份可读取管理端口上的 OpenAPI、未经授权的请求被拒绝、业务端口无文档映射、业务 JWT 正常、匿名健康仅返回最小状态，以及缺少独立端口时拒绝启动。
- `NacosManagementRegistrationIT` 启动真实应用并读取隔离 Nacos 的服务列表，确认只注册一个业务实例，注册端口与实际业务监听一致，管理监听独立，管理端口、地址和 Actuator 路径通过原生 metadata 上报。该用例以 HTTP 检查管理健康端点，HTTPS 和证书行为由 `SpringDocIT` 单独验证。
- 首次运行受到沙箱本地套接字限制。允许本机监听和回环访问后重跑成功。`git diff --check` 通过。
- 本轮证据未覆盖计划中的独立 `ManagementSecurityIT`、实际监控端点和 Cloud System/IAM/Gateway 运行验证，也未覆盖 Nacos 路由发布与双实例刷新。

## 2026-12-16 Boot 监控端点补充验证

- 执行 `mvn -o -pl macula-boot-starters/macula-boot-starter-springdoc -am verify -Dit.test=SpringDocIT -Dfailsafe.failIfNoSpecifiedTests=false`。233 项单元测试和 3 项指定集成测试通过，0 失败、0 错误、0 跳过。日志为 `/tmp/macula-gateway-route-monitoring.log`。
- 在真实 HTTPS 管理端口验证 Actuator `metrics` 和 `prometheus` 返回 JVM 内存指标。监控身份读取成功，匿名和业务 JWT 均收到 401，System 文档身份收到 403。业务端口访问默认 Actuator 指标路径返回 404。
- 双端口测试覆盖 Boot Starter 层的管理安全。Cloud 中 System、IAM、Gateway 的接入验证仍待阶段二实施。
