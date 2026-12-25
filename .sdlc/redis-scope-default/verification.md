# 管理端口与中间件快照验证

验证版本为 `2816c2b7`，覆盖统一管理凭据、实例生效连接、应用迁移清单及 Redis 当前逻辑库范围。

- [GitHub Actions](https://github.com/macula-projects/macula-boot/actions/runs/51331811922) 执行 `mvn --batch-mode verify` 和变更文件 Checkstyle，结果为 `Maven Verify SUCCESS`、`Checkstyle SUCCESS`。
- 本机在临时副本执行 `mvn -B -ntp -Dmaven.javadoc.skip=true -Dgpg.skip=true -Pdeploy install`，使用临时 Maven 仓库及独立 Redis 端口。管理认证 9 项、SpringDoc 4 项、配置视图 7 项、自动配置 6 项、连接识别 12 项、脚本 3 项、管理端口 1 项均通过。以下为部分原始结果。

```text
Tests run: 12, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.201 s -- in dev.macula.boot.starter.cloud.management.EffectiveConnectionsTest
Tests run: 1, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 3.639 s -- in dev.macula.boot.starter.cloud.management.MiddlewareConfigEndpointIT
```

已覆盖双 Redis 连接、旧范围字段拒绝、错误绑定、只读管理端口、明文隔离、刷新与重复请求、脚本来源与校验。跨库单键操作由配套 Cloud 集成用例验证。管理凭据与快照契约改变，升级须同步 Cloud。未更改 CLAUDE.md、技能或钩子，无适用的配置评估。

Verification is green.
