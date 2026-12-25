# 当前生效配置与中间件访问账号验收记录

2026-12-23（上海） · 第四阶段 · 依据 [需求](intent.md)、[设计](spec.md) 和 [实施计划](plan.md)

**专项通过，项目整体验收未通过。** Rain 已确认实施完成并进入测试。本记录覆盖 Boot `f719c0eb` 和 Cloud `4ea04c62` 上的工作区变更。专项检查通过，仍有基线失败和未执行的外部条件测试。本轮未修改业务代码、测试断言、接口权限或启动迁移行为，未更新运行中的镜像。

## 需求与验证结果

| 验收项 | 实测与边界 |
| --- | --- |
| 平台连接 | `TenantMiddlewareAccessTest`、`TenantNacosIT`、`GatewayApiDiscoveryIT` 验证新增、同一目标留空保留、变更账号或目标、关闭清除、旧客户端省略字段、重复提交、跨租户及文档与监控账号隔离。检查加密存储及查询、保存响应不含密码。 |
| 管理端口 | System、Gateway、IAM、Governance、TinyID 均验证专用账号与独立管理端口。业务端口、匿名、监控、文档账号无法读取实际配置。普通配置视图保持脱敏，空或重放请求标识被拒绝。匹配的服务端账号需由接入方配置，平台保存不改服务端。 |
| 实际配置 | Boot 绑定当前 Spring 配置，覆盖本地配置、属性优先级、多源、未使用 Nacos 配置文档、环境冲突、刷新及 Gateway 两路 Redis。真实 `TenantNacosIT` 在独立库保存平台账号、注册服务实例、从实际管理端点获取连接、查询到 `gov_platform_connection_tenant`，附带旧 `profile` 字段收到 400。该测试用真实 Spring、Nacos、MySQL 和 Redis，JWT 解码及 System 租户查询为测试替身。 |
| 选择与写保护 | `MiddlewareEffectiveConfigIT` 使用实际 Spring 端点与回环 HTTP 夹具，`MiddlewareInstancesTest`、`MiddlewareTargetsTest`、`MiddlewareOperationServiceTest` 覆盖未核实与旧实例、多实例一致或分歧、刷新、重启、同进程 A→B→A、旧确认失效、幂等、超时回读和租户隔离。 |
| V6 与 Flyway | 空库建表、旧库升级、字段成对约束通过。回退兼容用旧字段读写并保留 V6 历史验证，未部署旧版本。MySQL 实测结构和注释、不同物理库、历史及校验漂移、未启用自动迁移时按序执行、与应用并发控制。隔离库按 `prd` 策略验证混合脚本和 DML 只导出、不越过阻塞版本，并回读模拟运维执行的结果。无生产库访问。 |
| RocketMQ 与 Redis | 回环 Broker 实测检索、发送、回读、消息正文、无消费轨迹时显示未知、按时间及位点独立试读。业务组提交位点前后均为 0。Redis 实测检索、类型、值、TTL、改期、单键删除和作用域限制。 |
| Admin | 模拟 HTTP 的浏览器流程覆盖平台账号开关、状态、保留密码、只读环境、实例跳转、切换、403 清空、离线提示、单次确认与生产 SQL 下载。核查 1200×700 和 390×700 视口。真实网关草稿回归另接隔离 Governance、MySQL、Redis 和 Nacos，使用临时 JWT 解码及租户查询替身。 |

管理端口与真实中间件联调仅在本机隔离环境验收。生产须按已确认的方案保护管理网络和传输，本轮未验证现场 TLS、网络策略或客户环境账号。

## Boot

在仓库执行以下命令，`M` 为 `macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-management,macula-boot-starters/macula-boot-starter-security`。以下命令均退出 0。全仓 clean verify 的隔离条件见下文。

```sh
mvn -o -pl "$M" -am test -Dtest=ApplicationConfigAutoConfigurationTest,ApplicationConfigEndpointTest,EffectiveConnectionsTest,ManagementSecurityAutoConfigurationTest -Dsurefire.failIfNoSpecifiedTests=false
mvn -o -pl "$M" -am verify -Dit.test=MiddlewareConfigEndpointIT -Dfailsafe.failIfNoSpecifiedTests=false
mvn -o -fae test
mvn -o -fae package
mvn -o -fae clean verify -Dmacula.it.redis.port="$PORT"
mvn -o -N org.apache.maven.plugins:maven-checkstyle-plugin:3.6.0:check -Dcheckstyle.includes="$files"
mvn -o -N org.apache.maven.plugins:maven-checkstyle-plugin:3.6.0:check
```

- 定向单测 33 项。两模块及依赖的验证通过 289 个单测和 1 个 HTTP 集成测试。56 模块 test 与 package 各通过 736 项。全仓 clean verify 使用隔离副本，将 5 个旧 Redis 夹具的固定端口指向临时实例，给 Gateway 提供临时测试证书。汇总来自报告及本轮日志。
- 全仓首轮 736 个单测和 109 个集成测试通过、5 项跳过。另用 `-Dit.test` 补测 `NacosManagementRegistrationIT`、`RocketMqDependencyIT`、`OrderServiceIT`。首次 Broker 禁止自动建主题，退出 1 并报告 `No route info of this topic`。另起允许创建随机 Topic 的一次性 Broker 后退出 0。事务消息测试只在临时副本切换 NameServer 并仅为该次命令启用默认关闭的测试。
- 去重后 850 项中 848 项通过。未运行 `KafkaProducerIT`（无本地 Kafka 服务及缓存镜像）和 `TinyIdClientIT`（缺少独立 Gateway、TinyID、test 业务及配套凭据）。Checkstyle 对 11 个变更 Java 文件与全仓 655 文件均通过。

```text
[INFO] Tests run: 1, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 4.046 s -- in dev.macula.boot.starter.cloud.management.MiddlewareConfigEndpointIT
XML reports Counter({('surefire-reports', 'passed'): 736, ('failsafe-reports', 'passed'): 109, ('failsafe-reports', 'skipped'): 5})
[INFO] BUILD SUCCESS
[INFO] You have 0 Checkstyle violations.
```

## Cloud 后端和交付制品

全仓使用 Java 17、`-Plocal`、本机离线依赖。为既有序列化测试指定历史类目录，用临时证书、信任库及回环 HTTPS 测试服务响应 STS。以下各行使用相同的测试环境，打包和并行专项使用逐文件核对的工作区源码副本。

```sh
mvn -o -B -ntp -Plocal -fae -Dgpg.skip=true -Djavax.net.ssl.trustStore="$TRUST" -Djavax.net.ssl.trustStorePassword="$TEST_PASSWORD" -Diam.principal.baseline.classes="$BASELINE" test
mvn -o -B -ntp -Plocal -fae -Dgpg.skip=true -Djavax.net.ssl.trustStore="$TRUST" -Djavax.net.ssl.trustStorePassword="$TEST_PASSWORD" -Diam.principal.baseline.classes="$BASELINE" verify
mvn -o -B -ntp -Plocal -fae -Dgpg.skip=true -DskipTests package
```

| 命令 | 本轮结果 |
| --- | --- |
| test | 退出 0，1,618 通过，1 个 OIDC Nacos 用例条件跳过。 |
| verify | 首次退出 1，`VerificationCodeServiceTest` 的临时 Redis 端口返回 `Can't decode replay: HTTP/1.0 400 Bad Request`。减少并发后完整重跑退出 0。按本轮 Surefire 和 Failsafe XML 统计 1,737 通过，154 跳过。 |
| package | 退出 0，9 个模块成功。比对独立构建产物，五个应用均含与 Boot 相同的 5 个管理类文件。三个使用 Starter 安全链的服务另各匹配 2 个安全类文件。Gateway 与 IAM 各自的管理安全链包含新端点。Governance 内嵌 V6 与源码相同。 |

```text
[INFO] Tests run: 4, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.378 s -- in dev.macula.cloud.iam.service.verification.impl.VerificationCodeServiceTest
[INFO] Tests run: 1030, Failures: 0, Errors: 0, Skipped: 0
[INFO] Tests run: 78, Failures: 0, Errors: 0, Skipped: 40
[INFO] BUILD SUCCESS
```

### 隔离集成测试

按模块使用 `mvn -o -B -ntp -Plocal -pl "$MODULES" -am verify -Dgpg.skip=true -Dtest="$TESTS" -Dsurefire.failIfNoSpecifiedTests=false -Dit.test="$ITS" -Dfailsafe.failIfNoSpecifiedTests=false`。依赖分别为 MySQL 8.4.6、Redis 7.4.5、Nacos 3.2.4 和 RocketMQ 5.3.1，一次性容器仅映射到回环，专项结束已清理。以下各组最终退出 0。各行含完整套件已执行过的测试，不能相加作为新增通过数。

| 模块与选择器 | 结果 |
| --- | --- |
| System + Governance 单测 `TenantMiddlewareAccessTest,Middleware*Test,RedisOperationsTest,Migration*Test,RocketMqOperationsTest` | 56 通过，含 24 个迁移策略断言用例 |
| 同组集成 `MiddlewareEffectiveConfigIT,MiddlewareOperationsIT,GovernanceMigrationIT,SystemIamSchemaAlignmentIT,DatabaseOperationsIT,MonitorTargetsIT,RedisOperationsIT,RocketMqOperationsIT` | Governance 23 通过，System 2 通过。另用 IAM 的 `SystemIamSchemaAlignmentIT` 回读，4 通过 |
| Governance `TenantNacosIT` | 3 通过，含平台保存到真实查表路径 |
| 先由 System 初始化共享测试库，再执行 `SystemManagementEndpointsIT,GovernanceManagementIT,IamManagementEndpointsIT,IamManagementIdentityIT,GatewayManagementIT,TinyIdManagementIT` | 五个服务共 11 通过 |
| Governance `GatewayRouteDraftIT,MiddlewareCollectorIT` | 首轮 12 项中通过 11 项。另启 Broker 的指标端口补测 `samplesRealBrokerUsingExactAllowedLabels`，验证未提供允许标签时返回空指标 |
| Governance `GovernancePublishIT,GatewayApiDiscoveryIT,ServiceMonitorIT,GatewayRouteReleaseIT,GatewayServiceCatalogIT,ConfigPublishIT,SentinelProtectionIT` | 真实 Nacos 发布回读、路由回滚、租户分组、认证、监控及 Sentinel 恢复共 11 项通过。OpenAPI 与监控目标使用回环 HTTP 夹具 |

RocketMQ 首次查询消息收到 502，命令退出 1。直接核查隔离 Broker 返回 `code=26 remark=subscription group [mqit%MACULA_DIAGNOSTIC_71] does not exist`。禁用自动建组的部署需事先准备租户诊断组。只在该 Broker 补建诊断组后复跑，业务组、Topic 和位点未修改。独立读取位点的下面一行在前后均出现。

```text
[INFO] Tests run: 56, Failures: 0, Errors: 0, Skipped: 0
[INFO] Tests run: 23, Failures: 0, Errors: 0, Skipped: 0
[INFO] Tests run: 3, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 24.49 s -- in dev.macula.cloud.governance.integration.TenantNacosIT
[INFO] Tests run: 1, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.719 s -- in dev.macula.cloud.governance.service.support.middleware.RocketMqOperationsIT
Verified single queue mqit%events at 127.0.0.1:20911, mqit%orders committed=0, setZeroIfNotFound=false
```

### 配置交付与离线提取

- 用 `docker compose --env-file "$TEST_ENV" -f deploy/docker-compose.yml --profile apps config` 分别跑 `--quiet` 与 `--format json`。关闭、仅原账号、启用新账号三组均退出 0，前两组不注入凭据。独立临时夹具按五个服务各自的 YAML、环境变量和实际安全链启动本机管理端口，三种状态共 15 项，命令退出 0。
- `python3 -B -m unittest discover -s deploy/scripts -p test_package_flyway.py -v` 与 `python3 -B deploy/scripts/package-flyway.py` 对两个打包 JAR 的离线提取均退出 0。使用虚构物理库标识，未连接数据库。逐份校验原始字节、文件清单和 SHA-256。
- `node --test macula-cloud-iam/docs/demos/test/hosted-login.test.mjs` 与 `mvn -o -ntp -B -f macula-cloud-iam/docs/demos/java/pom.xml test` 均退出 0，分别输出 `pass 1` 和 `Tests run: 6, Failures: 0, Errors: 0, Skipped: 0`。

```text
Compose enabled: five services checked, credentials injected into 5, management ports published=0, key mounts=0, quiet validation passed.
Management probes: 15 run, 0 errors
VERIFIED macula-cloud-system enabled: dedicated listener, ops=200, business/docs/monitor/anonymous denied, replay=400, missing nonce=400, no-store
Ran 3 tests in 0.033s
OK
macula-cloud-governance verified 6 SQL files byte-for-byte and SHA-256
macula-cloud-system verified 5 SQL files byte-for-byte and SHA-256
```

## Admin

在核对过 436 个文件的独立副本中执行。未覆盖开发目录中的构建输出。

- `npm run test:unit -- --run` 和 `npm run build` 均退出 0。构建保留 Sass 的 `@import` 弃用提示和大于 500 kB 的分块提示。
- `npm run test:e2e:ci` 的预览进程监听所有网卡，停止后该轮退出 1，不计入验收。改用 `start-server-and-test` 启动 `vite preview --strictPort --host 127.0.0.1` 和 `cypress run --e2e`，限定回环并隔离预览输出。首次完整运行 309 通过、1 失败、41 待环境，出现 `Unable to preload CSS for /assets/MockResponse-DmNlhNDN.css`。同一构建定向与完整复跑均退出 0，未复现，根因未证实。
- 第二轮 26 个 spec 中 310 通过，41 项按环境待执行。以渲染后的 IAM 页面补测 19 + 7 + 14 项，隔离 Governance 与真实 MySQL 补测 1 项路由草稿增删改，均退出 0。按用例合并后 351 项全部通过。额外使用测试数据检查 4 张桌面和手机截图，未重复计数。

```text
Test Files  45 passed (45)
Tests  497 passed (497)
✓ built in 29.42s
✔  All specs passed!                        01:05       49       49        -        -        -
✔  All specs passed!                        06:24      351      310        -       41        -
Across latest and isolated supplemental runs: 351 of 351 unique tests passed. Extras counted once by spec.
```

## 未通过项和条件限制

以下失败在当前工作区与 Cloud 原始 `4ea04c62` 的独立副本中均复现。未改动相关断言、业务权限或登录页面。

| 检查 | 本轮证据 |
| --- | --- |
| System 监控权限迁移 | 用两个独立空 MySQL 库与临时 Redis 运行 `mvn -o -B -ntp -Plocal -pl macula-cloud-system -am verify -Dgpg.skip=true -Dtest=SystemIamSchemaAlignmentTest -Dsurefire.failIfNoSpecifiedTests=false -Dit.test=MonitorDependencyPermissionIT -Dfailsafe.failIfNoSpecifiedTests=false` 的定向测试，均退出 1。第 97 行期望 B56.50 后执行一次，当前 V56.51 至 V56.54 共四次。后续的缓存及回退断言未执行。 |
| IAM 独立 Playwright | 两份源码分别用 `mvn -o -B -ntp -Plocal -pl macula-cloud-iam -am test -Dtest=IamProtocolTest#exportsRenderedPagesForResponsiveReview -Dsurefire.failIfNoSpecifiedTests=false` 重新渲染，均退出 0。用回环静态服务执行 `node macula-cloud-iam/src/test/ui/check-ui.cjs` 均在第 19 行退出 1。预览无外部登录链接，脚本期望 GitHub 及三种企业微信链接，后续断言未执行。 |
| Cloud Checkstyle | 用 Checkstyle 9.3 的 `com.puppycrawl.tools.checkstyle.Main -p "$props" -c .config/checkstyle.xml` 和仓库版权头检查变更的 32 个 Java 文件，退出 0。全仓 1,545 个文件与 HEAD 的 1,541 个文件均退出 204。去掉目录前缀逐条比较，90 个未改文件的 204 条错误相同。 |
| Admin ESLint | `node_modules/.bin/eslint --quiet` 检查 14 个改动文件退出 0。全量 `node_modules/.bin/eslint . --ext .vue,.js,.jsx,.cjs,.mjs --ignore-path .gitignore --format compact` 与静默检查均退出 1。8 个未改文件的 13 条错误与 HEAD 逐条相同。含警告时当前 37,541 条，HEAD 为 37,147 条。变更文件的 Prettier 格式警告从 5,027 增至 5,421，净增 394。未执行自动重排。 |

```text
MonitorDependencyPermissionIT.java:97
expected: 1
 but was: 4

AssertionError [ERR_ASSERTION]: Expected values to be strictly deep-equal:
+ actual - expected

+ []
- [
-   '/login/github',
-   '/login/wecom',
-   '/login/wecom/browser',
-   '/login/wecom/webview'
- ]

Checkstyle以 204 个错误结束。
Checkstyle counts: 204 204 distinct files: 90 new: 0 resolved: 0 on changed files: 0
Normalized lint output identical: True
✖ 13 problems (13 errors, 0 warnings)
```

Cloud 全仓 1,891 个测试按类名与方法名比对本轮 XML。原 154 个跳过项中 48 项已补测通过，1 项补测失败，105 项仍未执行。最终统计为 **1,785 通过、1 失败、105 未执行**。未执行的包括 System 55 项、IAM 49 项（其他独立库、初始业务数据、并发及身份接入夹具未启用）和 Governance 1 项 `TenantNacosAuthPropertiesTest.oidcAuthenticatesNamingAndAuthoritativeConfig`（缺少支持 OIDC 与 gRPC TLS 的专用 Nacos 实例）。以上未执行项及 Boot 的 2 项均未计为通过。

## 范围与评估

两仓 `git diff --check` 均退出 0。除本需求的 SDLC 文档外，Boot 14 个、Cloud 63 个变更文件均在批准范围内。未新增 JOSE 依赖、单密钥脚本、挂载或额外平台身份。未修改 `CLAUDE.md`、技能、钩子、`REVIEW.md`、控制等级或评审代理定义，未发现适用于本次变更的配置评测。当前停留在测试阶段。

## 2026-12-23 补充验证 · 实例脚本、Redis 范围和数据库页面

以下为本次反馈改动后的专项回归，前文的全仓结果与未通过项保持原结论。

- Boot 管理模块及依赖的 291 项单测、独立管理端口的 `MiddlewareConfigEndpointIT` 通过。另用三个临时可执行 JAR 分别装入 System、Governance、TinyID 制品的 5、6、1 份 SQL。经管理端口读回的原文与原文件字节一致，清单排除了依赖 JAR 中的测试文件，响应含 `no-store`。
- Cloud 对相同代码的独立副本使用 `-Plocal` 验证。Governance 单测通过 158 项，`TenantNacosAuthPropertiesTest` 有 3 项缺少外部 HTTPS 或 OIDC 测试环境而跳过。隔离 MySQL 的 `DatabaseOperationsIT` 10 项、隔离 Redis 的 `RedisOperationsIT` 8 项、使用回环管理端口和模拟租户及注册发现的 `MiddlewareEffectiveConfigIT` 2 项全部通过。变更 Java 文件通过 Checkstyle。
- Admin 构建、改动文件 ESLint 错误检查、497 项单测与 `middleware.cy.js` 14 项浏览器用例通过。浏览器使用模拟 HTTP，覆盖底部分页、字段和索引展示、无发布包时查看实例脚本、滚动升级期间指定实例、IAM 转到 System 和生产迁移限制。
- 仅核对 Compose 渲染结果。本机普通 Redis 与 Gateway 的 sysRedis 均启用当前逻辑库访问，示例配置保持关闭。本次没有更新运行中的应用，也没有对业务数据库执行迁移。

## 2026-12-23 补充验证 · 合并变更历史

本节只覆盖用户反馈后的改动。原项目级结论保留，未对运行中的业务库执行迁移。

- Boot 管理模块及依赖共 292 项单测通过。首次 `MiddlewareConfigEndpointIT` 因沙箱限制无法绑定回环端口，允许端口后单独复测通过。清单中的可选校验和覆盖 UTF-8、BOM 和不同换行。
- Governance 单测通过 158 项，3 项受外部 Nacos 环境限制跳过。隔离 MySQL 上的 `DatabaseOperationsIT` 13 项及 `MiddlewareEffectiveConfigIT` 3 项全部通过。其中一项使用真实 Spring 管理端点、回环 HTTP 和隔离库，模拟租户身份与服务发现，执行到 V1 后验证 V2 待执行、超过目标的版本受限，错误的修订被拒绝。另验证发布包与应用清单去重、脚本冲突、跨页、重复脚本和失败记录。
- Admin 构建及 497 项单测通过。Cypress 的 14 项中间件浏览器用例使用模拟业务接口，覆盖执行信息、按需预览、版本与可重复命令、复制文本、受信发布包导出、多实例选择和 IAM 共享库。修改的 Java 文件通过 Checkstyle，前端文件通过 ESLint 错误检查。
- Flyway 11.14.1 官方 CLI JAR 在隔离 MySQL 中实测页面命令。对含 V1、V2、V3 和 R 的目录运行 `flyway -locations=filesystem:./db/migration -target=2 info`，V3 状态为 `Above Target`。同参数运行 `migrate` 登记 V1、V2 和 R。修改 R 再使用 `-target=current` 执行 `info` 和 `migrate`，仅追加一次 R 的成功记录，版本保持 2。未对运行中的应用部署本轮页面。
