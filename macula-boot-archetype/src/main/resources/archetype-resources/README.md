# ${rootArtifactId}

## 可观测性

所有可运行后端模块默认引入 `macula-boot-starter-observability`，提供 OTLP Metrics、Traces、Logs 以及 Logstash JSON 结构化日志。网络导出默认关闭；local/docker 的开关、采样率、endpoint 和资源属性直接维护在各模块 `application.yml`，不通过 deploy/Compose 环境变量注入，共享环境由对应 Nacos Data ID 提供。

Gateway 已启用 `spring.reactor.context-propagation=auto`。API-only、聚合 POM 和前端模块不会引入运行时可观测性依赖。

## 运行步骤

```shell
cp deploy/.env.example deploy/.env
./deploy/scripts/compose.sh config
./deploy/scripts/compose.sh up
```

默认模式启动 MySQL、Redis、Nacos 和幂等初始化任务。Service1 启动时由 Flyway 自动创建示例表，不再需要手工导入 SQL。Java 服务可在 IDE 中按 Service1/Basic/OpenAPI/Thirdparty、Admin BFF、Gateway 的顺序启动。
本地基础设施默认使用 `2xxxx` 宿主机端口，Gateway 使用 `6000`，Admin 使用 `5800`，不会占用 Macula Cloud 的标准端口；其他应用模块只在 Compose 网络内可达，不映射宿主机端口。
Admin 通过同源 `/bff/login` 登录，Gateway 处理 OAuth 回调、换票和刷新。业务请求走 `/api`。

完整容器模式使用：

```shell
./deploy/scripts/compose.sh up-apps
```

在 IAM 登记机密客户端，精确回调为 Admin HTTPS Origin 加 `/bff/oauth2/callback`。给 Gateway 配置 `ADMIN_BFF_ORIGIN`、`IAM_ISSUER_URI`、`ADMIN_BFF_CLIENT_ID`、`ADMIN_BFF_CLIENT_SECRET`，并设置 `ADMIN_BFF_ENABLED=true`。IDE 可保留回环代理目标，调试会话时通过受信任的 HTTPS 入口访问 Admin。

### BFF 联动退出

Gateway 可选配置 `oauth.logout-uri` 为现有 IAM `/logout`，沿用 IAM Issuer，不增加前端 `.env` URL。普通退出先以 CSRF POST 清理 BFF，成功后跳转 IAM 原确认页；仅在 IAM 确认一次，再通过原 CSRF POST 清理 IAM 会话和 Remember-me，返回已登记 Origin 的 `/login`。在 IAM 取消时 Admin 已退出，IAM 保持登录。清缓存仍仅本地退出。未配置该地址时维持 BFF 本地退出。使用原有 HttpOnly Cookie，不引入票据、Redis 意图或新 Cookie 协议。
