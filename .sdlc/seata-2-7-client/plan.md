# Macula Boot Seata 客户端升级

Status: accepted

2026-12-22，用户确认“一并升级 Boot 客户端到 2.7.0”，评估 2.6 后再次指定“还是用回2.7.0”。本计划对应 Macula Cloud 分布式事务项目中已确认的同版本联调范围。

1. 只调整 `macula-boot-parent/pom.xml` 中的 `seata.version`，由 2.5.0 升至 2.7.0。沿用 `org.apache.seata:seata-spring-boot-starter`，不改客户端接口。
2. 验证 Seata Starter 和依赖模块的编译、测试与实际依赖解析，检查 XID 传递。
3. 隔离运行 2.7.0 服务端、Nacos 和 MySQL，验证 AT 事务、分支、锁及回滚清理。不发布、不修改共享环境。

如发生兼容性问题，将客户端版本恢复为 2.5.0 并停止切换。
