# Plan

未安装 codex-plan-review，按 sdlc-build 回退到只读 sdlc-reviewer。只执行 Plan，最多三轮。

## 第 1 轮
重复抑制 0。以下三项已修订，待复查。
- plan.md:81 — Important — 旧 System 缺新授权契约与 URL — 先构建兼容版和 V56.48，验证角色核验新入口后再以 V56.49 切菜单，解除冻结前确保单写。
- plan.md:9 — Important — 新 Starter 缺统一版本 — 纳入 Boot 父 POM，验证独立消费和 Tencent 隔离。
- plan.md:78 — Important — 专用目标分类晚于普通配置发布 — 前置绑定解析，无法确定时拒写并在确认时重验改绑。

## 第 2 轮
仅复查修改内容。首轮三项均已覆盖，无新增发现，重复抑制 0。计划待人工确认。

# Deploy

## 第 1 轮

审查 5d9df042c67741318a46f65293ca5c306269883a 相对 9727bfbb 的全部变更。Standard，Bugs、Security、Compliance。未发现需要修改的 Boot 问题，重复抑制 0，独立核验驳回 0。跨仓库审查中涉及使用方配置的问题由 Cloud 修复并回归验证。

管理端口与配置快照沿用独立鉴权和脱敏边界。变更文件 Checkstyle、645 项单元测试及 GitHub Maven Verification 均通过。本地 BFF、Web 和 Springdoc 验证使用临时测试证书和隔离 Redis，8 项通过，需独立 Nacos 的 1 项跳过。
