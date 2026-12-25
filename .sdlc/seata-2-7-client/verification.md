# Apache Seata 2.7.0 客户端与服务端联调记录

## 当前版本

2026-12-22，按用户最终要求，Boot 父 POM 和 Cloud 服务端均使用 2.7.0。2.6.0 仅用于方案对比。

- Boot 回切后执行 `mvn -o -pl macula-boot-starters/macula-boot-starter-seata -am clean verify`，使用本地 Mockito Java Agent。213 项单测和 2 项集成测试通过，0 失败、0 错误、0 跳过。其中 Seata Starter 8 项。按 Maven 组名复核类路径，`org.apache.seata` 下的 9 个 `seata-*` 组件和 `json-common-core` 均为 2.7.0。
- 核对 2.6.0 和 2.7.0 两个版本的 `seata-all`，均包含 TM 和 RM，均未提供 TC 启动所需的 Server、ServerRunner 和 DefaultCoordinator。2.6.0 的官方源码包、二进制包中的服务端 MySQL 脚本完全相同，已包含 `vgroup_table`。

## 2.7.0 官方二进制单 JAR 复核

- 对照 Apache 发布的 SHA-512 验证 `apache-seata-2.7.0-incubating-bin.tar.gz`。在 Cloud 工作区执行 `mvn -o -Plocal -pl macula-cloud-seata -am clean package` 使用 Maven 本地缓存，11 项测试均通过。临时副本用 `-Dseata.archive` 验证指定包，两次成品的所有文件名及 CRC 一致。离线缺包和摘要不符均会终止构建。Seata 模块、测试和构建适配器 Checkstyle 为 0 违规。
- 最终 JAR 含 28 个 2.7.0 依赖。核对 214 个 `org.apache.seata.server` 类，其中 7 个适配 Boot 4 和 Jakarta 类型，另外 207 个与上游逐字节一致。保留 TC、SPI、LICENSE 和 NOTICE，排除原版 Console、事务组写接口与构建工具。V3 的 `vgroup_table` 定义与 2.7.0 官方 MySQL 脚本一致。
- 用 Boot 客户端的 2.7.0 解析器复核 Admin 的 4 份 Saga 导出样例，官方样例、改名后的样例、OrderSaga、CheckoutSaga 分别解析出 2、2、6、9 个节点。
- 在隔离内网中运行工作区成品、MySQL 8.4.6 和 Nacos 3.2.4。Flyway 提示已验证至 MySQL 8.1，实际 V1 至 V3 全部通过。Druid 两个连接池初始化成功，健康检查返回 `ok`。两个 Nacos 组分别只注册 9091 和 8091。
- 实际 Starter 的 `@GlobalTransactional` 触发 AT 更新 100 → 97，Feign 传递相同 XID。临时签名 JWT 直连全局事务、分支、全局锁接口，均返回 200 且命中该 XID。状态 18、19、20 返回 200，21 返回 400。抛出测试异常后金额恢复为 100，XID 解绑，undo_log、分支和锁为 0。全局记录约 54 秒后清零。短生命周期的客户端退出时，TC 在回滚成功日志之后记录了 `UnregRmProcessor` 向已关闭连接发送应答的错误。未修改上游注销逻辑，也未屏蔽错误。测试结束已清理临时容器及内网。

## 2.7.0 首次联调记录（早期源码构建）

2026-12-22，依据[客户端升级计划](./plan.md)验证 Macula Boot Starter 和 Macula Cloud 服务端的兼容性。业务应用按正常方式引入 JDBC、Nacos 和 MySQL 所需依赖。本次未发布 Boot 组件或替换现有环境。

### 构建和配置

- Boot 执行 `mvn -pl macula-boot-starters/macula-boot-starter-seata -am clean verify`。首次沙箱阻止 Web IT 监听端口，允许监听后同范围 215 项通过，0 失败、0 错误、0 跳过。其中 Seata Starter 的 Feign、MVC 共 8 项。检查 Surefire 实际类路径，9 个以 `seata-` 开头的 JAR 均为 2.7.0。
- Cloud 执行 `mvn -o -Plocal -pl macula-cloud-seata -am clean package`。11 项通过，0 失败、0 错误、0 跳过。对项目 Seata 业务源码及测试单独执行 Checkstyle，0 违规。验证六环境配置、Druid 与 WallFilter、注册组冲突、存储一致性、查询校验、租户和接口边界。全局事务校验遍历实际 `GlobalStatus`。补齐状态的成品再次启动容器时，自动审批两次超时，未重复实库事务。改用最终类路径的独立 MockMvc 和替身 Service 测试请求绑定，0、18、19、20 返回 200，21 和 -1 返回 400，非法状态未调用 Service。
- 核对 [官方发布](https://seata.apache.org/zh-cn/download/seata-server/) 和源码 SHA-512。首次下载、使用本地仓库缓存、离线指定 `-Dseata.archive` 均成功。隔离构建验证离线缺包和错误内容会失败。成品包含 28 个同版 Seata 依赖、TC、SPI、LICENSE 和 NOTICE，无原版 Console 和 VGroupMappingController。初始化脚本通过 `sh -n`，Compose 通过 `docker compose --env-file deploy/.env.example -f deploy/docker-compose.yml config --quiet`。

### 真实 AT 与管理查询

- 以下实库联调在补齐状态筛选前完成。仅使用本次隔离网络中的 MySQL 8.4.6、Nacos 3.2.4 和本地打包的服务。空库经 Flyway V1、V2、V3 迁移，重复启动校验通过。docker 使用模块配置，dev 在临时 Nacos 加载 `DEFAULT_GROUP/macula-cloud-seata-dev.yml`，没有服务端 properties。两个 Druid 连接池均初始化，`/health` 返回 `ok`。MACULA5 下 DEFAULT_GROUP 仅 9091，SEATA_GROUP 仅 8091。未登录访问事务管理接口，9091 返回 401，8091 返回 404。
- 使用实际构建的 Macula Boot Seata Starter、2.7.0 客户端、Nacos 客户端和 MySQL 驱动，临时 Spring 应用通过容器管理的 Service 上的 `@GlobalTransactional` 触发 AT，Feign 拦截器写入同一 XID。业务库使用同版 `undo_log`，订单金额 100 → 97。临时签名 JWT 经 HTTP 直连三个管理接口均返回 200 并命中该 XID。主动抛出异常后金额恢复到 100，XID 解绑，分支、锁和 undo_log 归零，后台任务随后回收全局记录。
- 首轮测试中，部分短生命周期客户端在退出时触发 TC 的 `UnregRmProcessor` 发送响应时连接已关闭。回滚成功日志早于该错误。核对 2.7.0 源码，客户端使用单向注销报文，服务端仍发送应答。保留上游实现及日志，dev 复测时未复现。该现象与事务清理分开核验。

### Admin 与 Saga

- `npm run test:unit -- --run tests/unit/seata-saga.test.js tests/unit/seata-management.test.js` 共 20 项通过。Vite 构建通过，有分块体积提示。Cypress 运行 `seata-management.cy.js` 共 4 项通过，含新版状态筛选和分支显示。中英文覆盖 21 个全局状态和 16 个分支状态。
- 使用 2.7.0 官方设计器的 `public/test.json` 验证相对布局和无修改往返一致性。以 2.7.0 的 StateMachineParserImpl 解析官方样例、节点改名后的样例、浏览器导出的 OrderSaga、含异常和补偿的 CheckoutSaga，分别为 2、2、6、9 个节点。未执行或发布状态机。
- 浏览器使用模拟登录、菜单和接口，真实 AT 直接校验了 Seata HTTP API。未进行真实 IAM 和 Gateway 到 Admin 的端到端验收，未操作共享环境或发布镜像。
