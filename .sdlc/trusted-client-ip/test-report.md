# 可信客户端 IP 验证报告

Verification is green

## 当前方案 · Spring Cloud Gateway 标准转发头

验证使用隔离 Maven 仓库内的本次 Boot 构件、本地测试证书、临时 Redis 和 MySQL。验证时间为 2026-12-10，运行中的容器保持原状态。

| 范围 | 实际执行 | 输出 |
| --- | --- | --- |
| Macula Boot 全仓 | `mvn -o test` | `BUILD SUCCESS`，各模块汇总 `Tests run: 615, Failures: 0, Errors: 0, Skipped: 0`。 |
| Macula Cloud 全仓 | `mvn -o test -Diam.principal.baseline.classes=<c364b4e IAM 类目录>` | `BUILD SUCCESS`，各模块汇总 `Tests run: 1328, Failures: 0, Errors: 0, Skipped: 0`。System 349 项。 |
| 真实 Gateway BFF | `mvn -o -pl <Gateway Starter> -am verify -Dit.test=BffGatewayIT -Dfailsafe.failIfNoSpecifiedTests=false` | `BffGatewayIT` 输出 `Tests run: 1, Failures: 0, Errors: 0, Skipped: 0`，`BUILD SUCCESS`。 |
| HTTPS Gateway 至 Servlet | IPv4、IPv6 分别执行 `mvn -o -f <临时探针 POM> test -Dtest=StandardForwardedHttpsProbeTest` | 两次均输出 `Tests run: 1, Failures: 0, Errors: 0, Skipped: 0` 和 `BUILD SUCCESS`。 |
| System 权限、账本与人机配置 | 对临时 MySQL 执行 `mvn -o -pl macula-cloud-system -am test -Dtest=AdminBffHumanPermissionMigrationIT,IamManagedHumanProviderControllerTest,IamManagedHumanProviderTestServiceTest -Dsurefire.failIfNoSpecifiedTests=false` | `Tests run: 7, Failures: 0, Errors: 0, Skipped: 0`，`BUILD SUCCESS`。 |
| Admin | `npm run test:unit -- --run`、`npm run build` 及 Cypress 的登录、认证概览、人机配置三组用例 | `Tests 289 passed (289)`，生产构建成功，Cypress `All specs passed!`，10 项通过。 |
| 代理与配置 | 运行临时 Nginx 和 HTTPS Vite 代理探针，校验两仓 `git diff --check`、Boot `mvn -o -N checkstyle:check` 和 Cloud Compose 配置 | 10 项代理检查通过。Compose 保留原样输入的官方正则，System 默认 `none`。Checkstyle 输出 `You have 0 Checkstyle violations.`。 |

### 验证结论

- 使用单一官方 `spring.cloud.gateway.server.webflux.trusted-proxies`。只开 Spring 原生过滤器的对照探针中，BFF 后端的客户端地址断言为 `expected:<203.0.113.22> but was:<127.0.0.1>`。加入兼容过滤器且仅配置同一个官方代理正则后，普通 Bearer、匿名及 BFF 均通过。
- Tomcat 仅使用 Spring `framework`，验证了 `getRemoteAddr()`、外部协议、获准的 Host 与非默认端口、`/api/system` 上下文路径、重定向和不采信伪造头。IPv6 的 Spring 展示格式及 System 对供应商的数字地址参数也已有覆盖。测试用 IAM 桩完成 BFF 授权，出站仍携带内部 JWT。
- Boot 测试覆盖直连、可信代理链、重复或异常头、默认关闭、原鉴权与直连 IP 白名单。Cloud System 的角色、URL 权限、测试发起人及发布账本校验通过。Admin `/iam/**` 直连代理保持原样并通过独立探测。
- 正式网络隔离未调整。System 启用 `framework` 前仍需确认后端入口只接收受信转发，且所有可达 Gateway 已启用标准头清理。
- 保护配置文件及审查规则均未变更，无适用配置评测。

## 历史记录 · 已替代的专用来源头方案

## 执行记录

测试使用独立 Maven 仓库中的本次 Boot 构建产物。Cloud 在本地隔离副本中验证。本轮只写入验证报告。

| 范围 | 执行命令 | 实际输出 |
| --- | --- | --- |
| Boot 全仓单元测试 | `mvn -o test` | `BUILD SUCCESS`。各模块汇总 `Tests run: 619, Failures: 0, Errors: 0, Skipped: 0`。 |
| Cloud 全仓单元测试 | `mvn -o test` | `BUILD SUCCESS`。各模块汇总 `Tests run: 1327, Failures: 0, Errors: 0, Skipped: 1`。 |
| Cloud 历史 IAM 兼容补测 | 从 `c364b4e` 编译历史 IAM。运行 `mvn -o -pl macula-cloud-iam -am test -Plocal -Dtest=SysUserDetailsSerializationTest -Diam.principal.baseline.classes=<历史 IAM 类目录> -Dsurefire.failIfNoSpecifiedTests=false` | `Tests run: 4, Failures: 0, Errors: 0, Skipped: 0`，`BUILD SUCCESS`。包含全仓首次运行因缺少历史类目录跳过的 1 项。 |
| Boot BFF、Servlet 集成 | `mvn -o -pl <Gateway Starter>,<Web Starter> -am verify -Dit.test=ClientIpServletIT,BffGatewayIT -Dfailsafe.failIfNoSpecifiedTests=false`，配置一次性 Redis | `ClientIpServletIT` 2 项，`BffGatewayIT` 1 项，失败、错误与跳过均为 0，`BUILD SUCCESS`。 |
| Cloud 权限、令牌账本、System 管理测试 | `mvn -o -pl macula-cloud-system -am test -Dtest=AdminBffHumanPermissionMigrationIT,IamManagedHumanProviderControllerTest,IamManagedHumanProviderTestServiceTest -Dsurefire.failIfNoSpecifiedTests=false`，配置一次性 MySQL | `Tests run: 7, Failures: 0, Errors: 0, Skipped: 0`，`BUILD SUCCESS`。初次运行的数据库名未命中测试要求的 `macula_admin_bff_it_` 前缀，在 Flyway 执行前被拦截。按约定更换测试库名后通过。 |
| HTTPS 联合探针 | 以 IPv4 和 IPv6 客户端地址各运行一次 `mvn -o -f <临时探针 POM> test -Dtest=TrustedIpSystemHttpsProbeTest` | 每次 `Tests run: 1, Failures: 0, Errors: 0, Skipped: 0`，`BUILD SUCCESS`。 |
| 代码和配置检查 | Boot `mvn -o -N checkstyle:check`，Cloud System 改动的 Java 文件 Checkstyle，两仓 `git diff --check`，Cloud `docker compose --env-file deploy/.env.example --profile apps config --quiet` | 两侧 Checkstyle 均为 `You have 0 Checkstyle violations.`。Compose 和差异检查退出码均为 0。 |

## 需求证据

- Gateway 对直连客户端及多级可信代理使用同一套字面量解析，非法、重复、超长链及全可信代理链执行保守回退。针对改写式请求包装的 Gateway 集成测试确认仍读取底层连接。没有底层连接以及关闭发布时，保留头被清理，地址不会传递。
- Servlet 保留真实连接对端，只在直连 Gateway 与配对元数据均可信时解析业务地址。重复、伪造、无效或未知来源会回退。实际 Tomcat 和 HTTPS 探针验证了直接访问及关闭接收时的回滚语义。
- 临时 Nginx、真实 Gateway 与 Tomcat 联测普通 Bearer 与 BFF 会话，其业务层均收到预期的 IPv4 或 IPv6 地址和实际 TCP 对端。BFF 转发时使用内部 JWT。WebSocket 上游未收到保留头，出站过滤器的单测确认响应方向保持原样。
- Boot 全仓单测覆盖 API Key、HMAC、应用权限及直连 IP 白名单。Cloud 人机配置测试从公共解析器取得地址，System URL 权限、测试发起人和令牌账本校验回归通过。部署默认关闭，现有容器未改动。

## 配置评测

本次没有修改 `CLAUDE.md`、`AGENTS.md`、Skill、Hook、`REVIEW.md` 或 reviewer 定义，无适用的配置评测。

HTTPS 探针使用本机模拟 IAM 和测试证书。真实环境的可信 CIDR 仍需在部署时核对。
