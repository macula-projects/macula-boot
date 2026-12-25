# Plan: Macula 网关路由管理与内部 API 发现 (from spec.md 2026-12-15)
Status: accepted.

## Files that change

阶段一 Boot 文件，子路径相对于各模块。

- `macula-boot-starters/macula-boot-starter-springdoc`
  - `pom.xml`
  - `README.md`
  - `src/main/java/dev/macula/boot/starter/springdoc/config/SpringdocManagementAutoConfiguration.java`
  - `src/main/resources/META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports`
  - `src/test/java/dev/macula/boot/starter/springfox/SpringDocIT.java`
  - `src/test/java/dev/macula/boot/starter/springfox/SpringDocApplication.java`
- `macula-boot-starters/macula-boot-starter-security`
  - `pom.xml`
  - `README.md`
  - `src/main/java/dev/macula/boot/starter/security/config/ManagementSecurityAutoConfiguration.java`
  - `src/main/java/dev/macula/boot/starter/security/config/ManagementSecurityProperties.java`
  - `src/main/resources/META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports`
  - `src/test/java/dev/macula/boot/starter/security/test/ManagementSecurityAutoConfigurationTest.java`
  - `src/test/java/dev/macula/boot/starter/security/test/ManagementSecurityIT.java`
- `macula-boot-commons`
  - `src/main/java/dev/macula/boot/constants/SecurityConstants.java`
- `macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-alibaba`
  - `README.md`
  - `src/test/java/dev/macula/boot/starter/cloud/alibaba/config/NacosManagementRegistrationIT.java`

Cloud 阶段二先落实 System/IAM 管理端点迁移，随后实现 System 持久化、发现及发布，Gateway 配置导入与刷新验证，Admin 编辑与发布流程。阶段二源码文件清单在阶段一运行证据齐备后，按仓库配置和实际接入方式补齐，再交人工评审。

## Order of work

1. **锁定基线和复现条件**（R1–R3、R7）。从两个仓库的当前 HEAD 核对版本、显式白名单、Springdoc 和管理上下文、Boot 延迟注册、Gateway ConfigData 与核心配置。准备隔离 HTTPS 服务、Nacos、MySQL 和两个 Gateway 实例，使用临时证书及凭据。记录已有探针、监控和文档使用方。
2. **完成 Boot 管理面**（R1–R3）。先实现失败关闭和管理安全链，再调整 Springdoc 默认值、匿名规则与 README，验证无 Actuator 应用和业务安全链。用真实 HTTPS 双端口和真实 Nacos 验证健康/监控、文档可达性、监听端口和注册不变式。阶段一验证通过后，再接入 Cloud。
3. **迁移 Cloud 管理面并验证兼容性**（R1–R3）。先通过阶段一 Boot 构建，在隔离环境接入 System/IAM 的管理配置，清理显式文档放行，迁移健康探针和监控，验证 IAM 独立安全链、业务 JWT 与 Gateway BFF。通过后再进入发现及路由开发。
4. **完成 Cloud 存储及作用域**（R4–R6、R8）。编写新增迁移、分组和配置目标管理、菜单权限、路由草稿、revision 和快照。环境、namespace/group、服务目标授权来自平台受控配置与当前权限上下文。配置发布权限独立于编辑权限。
5. **实现发现及路由编辑**（R4–R5）。引入有界 TLS 客户端和原生 metadata 解析，覆盖信任边界、同步差异及滚动版本。实现前缀、Path–Method 分组、原生路线校验及 WebSocket 输入。Admin 接入列表、路径树、三种导入粒度和手工编辑，展示通配影响。
6. **实现发布并验证 Gateway 原生刷新**（R6–R7）。先以隔离 Nacos 证实首次创建、CAS、超时和刷新语义，再完成发布占用、快照、对账与回滚。运行双实例矩阵。原生刷新或首次创建保护不足时，提交复现实证和应用级最小方案，人工确认后实施。更新运行手册和初次导入/回滚流程。
7. **完成 Admin 发布和端到端验收**（R6–R8）。显示 YAML、差异、状态、历史、重试和回滚，覆盖权限及失败交互。运行两仓最小相关测试和集成环境测试，按 REVIEW.md 完成 Bugs、Security、Compliance 三项审查并记录未验证项。

## Risks

- Boot 4 自定义链及管理子上下文可能产生业务链优先级变化。用两端口和现有 IAM/Resource Server 运行验证，管理认证缺失时关闭文档或明确失败。
- Nacos 配置推送、配置属性重绑、SCG 路由缓存是不同环节。以实际请求断言吸收更新、删除、关闭和回滚；重点验证非法配置与重启时的回退边界。
- 目标冲突及发布状态漂移。短事务保证草稿版本与不可变发布负载一致，使用 Nacos CAS 和对账处理失联窗口；验证不存在目标的原子创建能力或人工确认预初始化流程。结果未知时维持目标占用。仅在确认发布内容已写入且该请求后续不能再改变目标，或确认先前请求已终止或被远端版本条件隔离时解除占用。单次读到旧摘要不足以解除占用。重试复用原请求标识、不可变负载与预期版本，无法证明安全时保留待对账。
- 宽路径、重写规则和目标 URI 可能改变入口边界。用受控业务目标、核心入口防遮蔽及冲突校验，并验证 WebSocket 与 HTTP 的同路径行为。

## Proof

- Boot 对 Springdoc、Security、Cloud Alibaba 分模块运行 `mvn -pl <module-path> -am test`，并用 `verify` 运行独立管理 HTTPS 端口及 Nacos 注册集成测试。
- Cloud 运行 `mvn -pl macula-cloud-api,macula-cloud-api/macula-cloud-system-api,macula-cloud-system -am test -Plocal`，并对 IAM、Gateway 和 System 执行相关 Failsafe 测试。用隔离 MySQL/Nacos 和两个 Gateway 实例完成 spec 运行矩阵，验证草稿与线上不互相污染。
- Admin 运行相关 `npm run test:unit`、`npm run build` 及 `npm run test:e2e:ci`，记录运行环境与结果。
- 规划当前仅供人工评审。实施须依据两仓各自适用的人工门禁；生产凭据、真实配置、部署、合并、推送和镜像发布未经授权不得操作。

## 实施记录

- 双端口管理安全和监控权限由 Springdoc 模块的 `SpringDocIT` 统一验证。复用同一套管理 HTTPS、Actuator 和业务 JWT 测试应用，未新增独立 `ManagementSecurityIT`。Prometheus registry 仅加入 Springdoc 的测试依赖，用于验证真实抓取响应。运行结果见 [verification.md](verification.md)。

## 管理文档入口调整（2026-12-17）

用户已确认移除本地业务端口文档例外，取代 R1 中本地文档入口的约定。统一由管理端口提供文档，Swagger UI 默认关闭，显式使用原生开关和 Actuator exposure 后仅允许文档身份 GET。同步两模块 README 和 SpringDocIT，验证业务端口隔离和管理认证。

## 管理端口协议调整

按用户确认的方案，所有租户和环境默认使用内网 HTTP。移除两端的本地 HTTP 开关和 profile 判断，管理监听器仍可独立启用 TLS，System 的 OpenAPI 发现仅使用内网 HTTP 和原生注册字段。保留独立端口、认证、目标网段和路径约束。验证普通环境 HTTP、TLS、租户隔离和未授权请求。
