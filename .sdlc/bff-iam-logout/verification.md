# Verification: 简化为 IAM 现有退出页

日期：2026-12-25。当前 spec/plan 已按用户“是”的明确确认修订，替代此前票据与 Cookie 机制。旧版测试结果不代表当前实现。

## 当前验证

- Boot Gateway：`mvn -o -B -ntp -pl macula-boot-starters/macula-boot-starter-cloud/macula-boot-starter-cloud-gateway -am test`，`Tests run: 185, Failures: 0, Errors: 0, Skipped: 0`，日志 `/private/tmp/bff-logout-simple-boot-test.log`。
- Boot HTTP/HTTPS、多 SPA 集成：独占 Redis 下执行 `verify -Dit.test=BffGatewayIT,BffMultiSpaGatewayIT -Dfailsafe.failIfNoSpecifiedTests=false`，`Tests run: 3, Failures: 0, Errors: 0, Skipped: 0`，日志 `/private/tmp/bff-logout-simple-boot-it.log`。
- IAM / Cloud Gateway：`mvn -o -B -ntp -Dmaven.repo.local=/private/tmp/kiri-iam.xgJeOA/m2 -Plocal -pl macula-cloud-iam,macula-cloud-gateway -am test`，IAM `Tests run: 1035, Failures: 0, Errors: 0, Skipped: 1`，Gateway `Tests run: 17, Failures: 0, Errors: 0, Skipped: 0`，日志 `/private/tmp/bff-logout-simple-cloud-test.log`。
- Admin：`vitest run --environment jsdom tests/unit/admin-auth-session.test.js tests/unit/userbar-logout.test.js`，`Test Files 2 passed (2)`、`Tests 11 passed (11)`。确认普通退出不二次弹窗、BFF 失败不导航、清缓存取消无请求、只返回现有 IAM URL，不接触 OAuth Token。
- Admin 构建：`npm run build:docker` 退出 0，`built in 10.91s`，日志 `/private/tmp/bff-logout-simple-admin-build.log`。
- Archetype：从当前包重新生成项目，`Tests 3 passed (3)`、`npm run build` 退出 0、Cypress `3 passing`；日志 `/private/tmp/bff-logout-simple-archetype.log`。
- Java 风格：两仓 `You have 0 Checkstyle violations.`；两仓 `git diff --check` 无错误。日志 `/private/tmp/bff-logout-simple-{boot,cloud}-style.log`。
- 最终 IAM logout 定向回归：`-Dtest=IamProtocolTest#logout* -Dsurefire.failIfNoSpecifiedTests=false`，`Tests run: 6, Failures: 0, Errors: 0, Skipped: 0`，日志 `/private/tmp/bff-logout-simple-iam-final-targeted.log`。
- 本地打包：`BUILD SUCCESS`；IAM 包不含 BffLogout 类及 bff-logout 模板资源，Gateway 内嵌 Starter 与当前 Boot 包字节一致；日志 `/private/tmp/bff-logout-simple-package.log`。未构建或切换运行镜像。

## 行为与边界

先退出 BFF，再导航 IAM 原确认页；在 IAM 取消时 Admin 已退出，IAM 登录保留。IAM 原 CSRF POST 与原生 LogoutHandler 负责会话和 Remember-me 清理。只对已启用 WEB_SERVER/BROWSER 客户端的登记 Origin/login 回跳，未知、危险或重复参数回落 IAM 原成功页。无新票据、Redis、Basic 退出接口、中转页或 Cookie 协议。保留此前单独验证过的 Remember-me 空绑定 Claim 修复。

本阶段不替换运行镜像、不改真实客户端或数据库。现有登录/第三方服务未进行新一轮运行环境手动验证；源码集成与构建证据据实记录。未改 REVIEW.md、CLAUDE.md、技能、Hook 或 reviewer，不触发配置 eval。

## 最终结果

Verification is green。上述命令退出码均为 0。IAM 既有一项历史序列化迁移夹具需要 `-Diam.principal.baseline.classes`，未提供则跳过，与当前退出改动无关。普通 `/logout` 的六项最终回归包含 GET 无副作用、旧 CSRF 不清会话、合法表单清理、上下文路径及登记回跳；未登记或危险回跳不会外跳。

此前失败的票据/双标签页夹具、Cookie 迁移及其结论已废弃，不作为当前交付契约。保留原 HttpOnly Cookie，不再要求因本功能升级 Cookie 协议或强制重新登录。此阶段仅源码、测试与本地构建交付，不审批或执行部署。

## 2026-12-25 本地镜像更新

用户在简化实现交付后明确要求“更新镜像”，授权本次本地 IAM、Gateway、Admin 重建，覆盖上文仅源码交付的阶段限制。使用 Kiri Docker context 和已有 macula-proxy-check 构建器，将刚验证过的 JAR/dist 复制到与仓库 Dockerfile 一致的运行层；无远端推送、凭据变更或其他服务更新。

- macula-cloud-iam：`sha256:ee9e2c33c47fcbb139569412543417b46fb52e75b91ec21af2752b9d7998ef0b`，真实容器已使用该镜像，health=healthy。
- macula-cloud-gateway：`sha256:107743aebaab3f534b644af468e21d295e4f3573a13afcdb0512d0f73fc03594`，真实容器已使用该镜像，health=healthy。
- macula-cloud-admin：`sha256:92a3aabc8e6d11882456308c1e1c23df5d3cccd105956ef9f6bcb6263847c9e3`，真实容器已使用该镜像，health=healthy。

三个镜像均已与验证产物核对：Java 包 SHA-256 相同；Admin 首页文件相同；Gateway 内嵌 Starter 字节已在打包时核对。IAM 镜像不含已撤销的 BffLogout 类与中转资源。

实际命令：`docker buildx build --builder macula-proxy-check --load ...`，随后 `docker compose --env-file deploy/.env -f deploy/docker-compose.yml --profile apps up -d --no-deps --no-build --force-recreate --wait --wait-timeout 180 macula-cloud-iam macula-cloud-gateway macula-cloud-admin`。退出码 0，输出 `Selected containers recreated and healthy`。

公开 HTTPS 校验不跳过 TLS 证书：Admin `/` 200，匿名 `/bff/session` 401，IAM `/logout` 200，实际页面包含唯一确认、CSRF 表单和已登记回跳字段。其余 11 个容器 ID 未变。没有操作用户浏览器或发起实际登录/注销；完整带登录状态流程仍以此前自动测试为证据。

证据目录 `/private/tmp/bff-logout-images-zxp4la69`：`images.json`、`switch.log`、`runtime-verification.json`。已保留 IAM 原运行镜像标签；原 Gateway/Admin 镜像 ID 已不在镜像库，故切换前备份其容器内实际 JAR/静态及 Nginx 产物到该目录 `running-artifact-backup/`。不清理已有镜像或数据卷。

## 提交前检查
全部本次变更 Java Checkstyle 两仓均 0；Cloud 清理四条导入/Javadoc 规范问题后通过，不改行为。日志 `/private/tmp/kiri-delivery-{boot,cloud}-style.log`。两仓 git diff --check 通过，独立 Code reviewer 和 fresh verifier 均无 surviving finding。
