# 评审记录

## Plan

第 1 轮，基线 `210994c0`。当前工作区无 `REVIEW.md`，未发现 `codex-plan-review`，按 `sdlc-build` 使用 `sdlc-reviewer` 回退，仅执行 Plan pass。

- `plan.md:16` — Important — 清单和业务强制开关原先未明确，默认值无法落实规范 — 已写明开关及缺头拒绝验证。
- `plan.md:23` — Important — 示例 DEBUG 日志会记录包含 SM4 密钥的验签原文 — 已将示例日志设为 INFO 纳入计划，并要求核对生效级别和日志输出。
- `plan.md:30` — Important — 文件打包检查与下游桩不能证明页面公开访问和 OAuth 边界 — 已要求实际安全链的 HTTP 验证，并在服务可用时验证真实 Consumer 对照接口。

## PR

第 1 轮，评审提交 `ffb70287`，范围为本次 5.x 示例回移。当前分支无 `REVIEW.md`。执行 Bugs、Security、Compliance，发现 1 项，去重 0 项，独立复核驳回 0 项。

- `macula-example-gateway/README.md:28` — Minor — 专项验证命令会先运行 reactor 单测，Redis 基线错误可能阻止 Demo 互通测试启动 — 已让 README 使用验证记录中的测试选择参数。

Security、Compliance 无发现。
