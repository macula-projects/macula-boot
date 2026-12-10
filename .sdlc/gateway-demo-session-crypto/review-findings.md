# Review findings

## Plan — Round 1

默认 `codex-plan-review` 不可用，按 sdlc-build 回退到 `sdlc-reviewer`。只运行 Plan pass，预算三轮，执行一轮。

- Important — 异步取 Token 后的旧请求可能把共享密钥切回旧公钥。已规定只允许当前元数据发布共享密钥，并补异步刷新交错测试。
- Important — 单独清空缓存可能允许旧私钥的在途解封把结果写回共享缓存。已要求 SM2 和缓存按同一代状态原子替换，并补在途加载隔离断言。
- Minor — 会话封装值进入 Demo 诊断。已计划隐藏 `sm4-key` 并验证真实请求头与诊断输出。
- Minor — 原 HTTP 集成测试无法证明连续请求复用封装值。已将 `CryptoDemoIT.java` 纳入计划，增加真实 HTTP 多请求验证。

## Deploy — Round 1

独立审查了 Boot Demo 和 Cloud 解封缓存的工作树差异，基线分别为 `95813784`、`f2197f49`。按两仓 `REVIEW.md` 执行 Bugs、Security、Compliance，记录 1 项，重复 0 项，否决 0 项。

- Bugs · Minor · 恢复的会话密钥材料损坏时，重新取到相同公钥仍会复用失败的封装。已在重试前丢弃本次使用的失败材料，保留其他并发请求的密钥快照，新增相同公钥恢复测试。
- Cloud 改动范围内未发现问题。使用旧本地 Boot 快照的 TinyID 结果已另行复核当前 Boot 构件。

## Deploy — Round 2

只复核上述修订及新增回归。发现 0 项，原有发现已解决。
