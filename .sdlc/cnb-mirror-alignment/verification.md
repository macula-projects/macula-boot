# Verification: CNB 镜像仓库对齐

- GitHub 源与 CNB 目标均为 macula-projects/macula-boot；公开 GitHub 仓库匿名克隆，无 GitHub token 注入。
- CNB_TOKEN 仅在推送步骤注入，保留分支/标签强制同步及 prune，未扩大 GitHub 权限。
- 两段 shell 的 bash -n 通过；git diff --check 通过。
- 本机 actionlint 不可用；真实 GitHub 工作流解析与 CNB 同步结果待远端执行确认。
- 用户于 2026-12-25 明确要求推送合并、清理本地；该授权取代计划早期“不提交/不推送”的执行限制。
