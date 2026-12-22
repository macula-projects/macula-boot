# Review findings: 当前环境生效配置

Stage: Plan. Reviewer: sdlc-reviewer. Depth: Deep. Round cap: 3.

两仓 REVIEW.md 均未指定 Stage 3 评审器，当前未安装 codex-plan-review。依 sdlc-build 采用只读 sdlc-reviewer，仅做 Plan 评审。以下为实际计划 Git blob。

## Round 1 — Plan

Boot d2a5fb3dfccf26a58a716bc9af7555884379c9cb，Cloud 710e5f264827b67e59ae656c19302c944c1c3d66。实际一轮，重复抑制 0 项。

- macula-boot/.sdlc/middleware-effective-config/plan.md:24 — Important — Gateway 分别绑定 spring.redis 和 spring.redis.system，可能漏报或混用资源范围 — 增加 redis 和 sysRedis 独立地址与资源范围验证。Response: fixed
- macula-cloud/.sdlc/middleware-effective-config/plan.md:65 — Important — 相同进程配置 A→B→A 使旧确认重新有效 — 把实际刷新序号纳入修订和核验，增加还原原值的回归。Response: fixed
- macula-cloud/.sdlc/middleware-effective-config/plan.md:63 — Minor — 容器构建上下文可能纳入密钥或挂载不可读 — 强制仓外生成，真实运行身份验证隔离与只读。Response: fixed

## Round 2 — Plan

Boot ae38d41081dca6bee523c000f4e951ba3e44e2ee，Cloud 12662650fa74b8f24a5f1b3eee59a1f3e0ceea40。仅核对两仓相对首轮的计划差异，首轮 3 项均已补入计划及验证，重复抑制 0 项，无新增发现。累计 2 轮。评审不代替工程师批准。

## 人工修订

第 2 轮后 Rain 出示平台接入截图，未批准旧计划，随后明确确认新增独立中间件运维账号并保留专用加密密钥。基于修订后的设计，只对该增量进行第 3 轮检查。

## Round 3 — Plan

Boot 469dbc54775fd6920a31dfafcd209f8b957dd1e1，Cloud 5dcebca443f0a8671ded8c58206d2433a0fe19a1。仅审查独立运维凭据增量，重复抑制 0 项。累计 3 轮，已达上限，停止评审。

- macula-cloud/.sdlc/middleware-effective-config/plan.md:82 — Important — 旧版换目标不会清理 V6 运维凭据，再升级会错用旧密码 — 修订原回退方案，先由新版停用并验空凭据，若无法完成则旧版冻结平台连接变更，恢复前重置，补回退后换目标再升级验证。Response: fixed in plan, pending human confirmation

原先只保留新增列并恢复旧镜像的回退方案不充分，须按上述修订重新确认。最后修订未再发起第四轮评审。

## 评审后由 Rain 修正连接方式

Rain 明确取消新增管理身份，确认改用平台连接中的单个配置密钥和既有监控连接。删除新增账号和授权配置的计划，保留三轮已发现的 Redis 别名隔离、刷新序号、仓外密钥挂载以及回退换目标约束，将最后一项应用于新增密钥列。依评审上限未发起第 4 轮。修订版交工程师确认，不把前三轮结果视为对新方案的批准。

## 账号密码版修订

实施开始后 Rain 澄清需要在平台接入新增「中间件配置访问」账号和密码，用它连接管理端口，不再使用专用密钥或新增 JOSE 依赖。已确认更新后的设计及生产传输保护要求。评审轮次上限不变，未发起第 4 轮，前三轮不视为对本版的批准。继续验证两路 Redis 的范围隔离、配置刷新序号和回退后换目标不复用凭据。原密钥文件交付问题随脚本和挂载移除，替换为管理端口隔离及密码不回显验证。
