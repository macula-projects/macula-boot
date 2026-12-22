# Seata 客户端升级评审

## 第 1 轮 · Deploy · 2026-12-22

- 复核范围为 `15639939..fef0586ecf3c948650ece89667751be3b53c027c` 的全部变更。唯一运行时改动是父 POM 的 `seata.version`。
- 独立评审执行 Bugs、Security、Compliance，未发现影响合并的问题，无额外适用的合规要求。Important、Minor、Nit、Pre-existing 均为 0。重复抑制 0，独立复核驳回 0。
- 在干净副本用 Java 17 和 Mockito Java Agent 执行 `mvn -o -pl macula-boot-starters/macula-boot-starter-seata -am clean verify`，215 项全部通过，包含 2 项集成测试和 8 项 Starter 测试。所有 10 个 Apache Seata 组件均为 2.7.0。
- 最终联调在隔离内网运行 2.7.0 客户端与 Cloud 服务端，确认 Feign 传递 XID，AT 回滚后余额恢复、分支与锁全部清理。最终服务端使用 V1、V2 四张表，早期 V3 验证为历史记录。

## Recurring

扫描既有评审记录，本轮没有新增的重复缺陷类别。
