# Gateway BFF 本地 HTTP 验收

验收日期 2026-12-11。Cloud 的 31 个实现文件逐一对照实际工作区与隔离验证副本。Boot 完整构建使用当前工作区的副本，测试端口指向隔离 Redis。

| 检查 | 执行与结果 |
| --- | --- |
| Boot 反应堆 | `mvn -o --batch-mode --fail-at-end verify` 返回 `BUILD SUCCESS`。Surefire 与 Failsafe 共 689 项，686 通过，0 失败，0 错误，3 个既有的 Kafka、RocketMQ 和 TinyID 环境用例跳过。单登记、多个 HTTPS SPA 和本地 HTTP BFF 的三个集成用例均通过。 |
| Cloud 反应堆 | `mvn -o --batch-mode --fail-at-end -Plocal test` 使用预迁移 IAM 类目录验证序列化兼容，返回 `BUILD SUCCESS`。共 1,335 项，0 失败、0 错误、0 跳过。IAM 和 System 验证三种回环回调和精确端口，错误端口返回 400 且无 Location。 |
| Admin | `npm run test:unit -- --run` 输出 `294 passed (294)`，`npm run build` 通过。Cypress 初次执行 157 个 Admin 用例，40 个 IAM 页面用例通过本轮生成的预览页面补跑，合计 197 通过。 |
| 双 HTTP 加 HTTPS 会话 | 使用隔离的 Chrome、Redis 和 Gateway，两个 HTTP 开发 Cookie 与一个 HTTPS Secure Cookie 共存。缺少 CSRF 写操作返回 403，合法写请求返回 200。退出 Admin 返回 204，该会话随后返回 401，其余会话返回 200。 |
| 真实 Compose | 使用嵌入新版 Starter 的 Gateway 候选镜像及隔离 MySQL、Redis、Nacos。浏览器经回环宿主端口登录，Gateway 使用 `macula-cloud-iam:9010` 的 Token 端点，Admin 访问 System 用户资料并登出。验收输出 `Real Compose passed: browser login, System API, refresh and logout; observed 2 IAM token publications.` |
| 代理、登记和配置 | 回环 Nginx 与 Vite 的 IAM Cookie 筛选及重复值检查通过。隔离 MySQL 登记模板通过 14 项检查。两种开关值的 Compose 渲染均检查 Gateway、IAM、System 值以及回环端口绑定。 |
| 格式和评审配置 | Boot 与 Cloud 变更 Java 文件 Checkstyle 输出 `0 Checkstyle violations`。仓库的评审策略、技能和 hook 没有变更，此轮无适用 eval。 |

独立 Compose 项目的容器、网络和数据卷已清理。本机日常环境的容器、IAM 客户端和数据库未参与验收。
