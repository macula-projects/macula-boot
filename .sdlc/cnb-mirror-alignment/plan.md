# Plan: CNB 镜像仓库地址对齐
Status: accepted

人工批准：用户于 2026-12-25 回复 YES，批准按此计划修改 cnb.yml。

范围修订：用户随后明确指出 macula-boot 为 public 仓库；GitHub 克隆改为匿名 HTTPS，移除该步骤的 token 注入、凭据助手与私有仓库措辞。CNB 推送仍使用 CNB_TOKEN，其余行为保持不变。

## Files that change

- `.github/workflows/cnb.yml`：GitHub 克隆源由 macula-projects/macula-cloud 改为 macula-projects/macula-boot，CNB 推送目标同步改为 macula-projects/macula-boot。

## Order of work

1. 人工批准本计划后修改上述两处仓库地址。
2. 保留 push、每日定时和手动触发器、contents: read 权限、CNB_TOKEN 引用、凭据分步注入、分支与标签镜像和 prune 行为。
3. 提取两段 shell 运行 bash -n，并检查最终差异和 git diff --check。若 actionlint 可用则运行；否则记录未执行。
4. 保留用户删除旧 `.cnb.yml` 的改动及新文件已有暂存状态，不提交、不推送、不触发远端镜像。

## Risks

镜像实际执行时会强制同步分支、标签并清理目标多余分支和标签。本次仅修正地址，不执行同步；CNB_TOKEN 仍由仓库 Secret 提供。

## Proof

GitHub origin、克隆源及 CNB 目标均对应 macula-projects/macula-boot；两段 shell 语法及 diff 检查通过。远端 token 权限和真实运行留待 GitHub Actions 验证。
