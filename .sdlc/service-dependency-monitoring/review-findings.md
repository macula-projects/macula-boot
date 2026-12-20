# Plan

两仓 REVIEW.md 均未另行指定 Stage 3 审查器。未找到 codex-plan-review，按 sdlc-build 回退至只读 sdlc-reviewer。仅评审计划，预算最多三轮，第 2 轮起只查增量。两仓采用同一份计划。下列版本为 plan.md 的 Git blob 标识。

## 第 1 轮

版本 `b6867769afc18db654ba00c9c381f5af4a8f21db`。实际执行 1 轮，重复抑制 0 项。

- .sdlc/service-dependency-monitoring/plan.md:117 — Important — B56.50 的 urlPerm_unique 对方法和路径全局唯一，按租户复制会冲突或错配授权 — 仅由同租户的有效来源派生，已有冲突不借用、不覆盖，增加占用、缺来源与幂等验证。
- .sdlc/service-dependency-monitoring/plan.md:53 — Minor — 新增 V56.51 后两项集成测试仍假设只执行或登记 56.50 — 纳入 SystemIamSchemaAlignmentIT 和 AccountSourceMigrationIT，区分基线夹具与完整升级，同步运维次序。
- .sdlc/service-dependency-monitoring/plan.md:127 — Minor — 回退撤回映射并保留成功历史会导致再升级时不再生成映射 — 按迁移差异留底，核对来源后幂等恢复，覆盖授权缓存刷新与实际访问。
- .sdlc/service-dependency-monitoring/plan.md:132 — Minor — GatewayManagementIT 仅模拟过滤链，端点未曝光时仍可能通过 — 保留原用例并增加真实双端口 HTTP 验证，检查响应内容和身份边界。

四项已在 `36ada04eaf998a826d1e402ca91062a72d6d42f1` 的文件清单、顺序、风险和验证中修订。

## 第 2 轮

版本 `36ada04eaf998a826d1e402ca91062a72d6d42f1`。仅复核首轮增量，重复抑制 0 项。

- .sdlc/service-dependency-monitoring/plan.md:119 — Important — SysPermissionMapper.xml 从 sys_role_permission 读取实际角色，若只新增接口与菜单的关系，普通用户仍可能收到 403 — 仅对新增接口分方法继承同租户有效来源角色，按授权差异回退与恢复，并用非 ROOT 身份验证。

已核对 System 的 listPermRoles 和 Gateway 的反向角色判断。版本 `6cade1186505693aa49b959ccfd42ab9e48874fc` 按接口来源分别迁移数据，明确回退、恢复和撤权验证。保留网关统一鉴权，不指定具体角色或权限码。

## 第 3 轮

版本 `6cade1186505693aa49b959ccfd42ab9e48874fc`。只复核新增角色关联、回退恢复和非 ROOT 身份验证三处增量。重复抑制 0 项。No findings.

累计三轮，已达评审上限，停止评审。前两轮发现 2 项 Important 和 3 项 Minor，均纳入计划。迁移方式已改为按同租户来源接口分别继承读写关联，并保留存量授权。该结论仅针对计划，不代表代码已实施、测试已通过或工程师已批准。

## Plan · SQL 模板与 Redis Key 模式补充评审（2026-12-20）

本节仅评审新增范围。两仓采用同一份计划，均未指定 Stage 3 审查器。未找到 `codex-plan-review`，按 `sdlc-build` 使用只读 `sdlc-reviewer` 的 Plan 检查，预算三轮，第二轮起只复核增量。

### 补充第 1 轮

版本 `417d72c1cb55f2e12b0b941645eb4d28746190a4`。重复抑制 0 项。

- .sdlc/service-dependency-monitoring/plan.md:210 — Important — 实例采样和拓扑连线共用同一接口，连线也会请求 SQL 和 Key 明细 — 只允许实例页显式请求明细，其他调用默认取摘要，核对两段请求与响应。
- .sdlc/service-dependency-monitoring/plan.md:222 — Minor — 直接调用方法和模拟端点无法发现 Actuator 新参数必填或被忽略 — 加入 System 真实管理端口无参数、false、true 与身份边界测试。

已在版本 `c8038064d7945a5c16cadd105fcff93b3a0c3d31` 补齐前后端文件、参数传递及 HTTP 验证。另核对到 Gateway 手工创建两个 Redisson 客户端，绕过自动定制，两者须分别接入且保持现有连接与用户钩子。

### 补充第 2 轮

版本 `c8038064d7945a5c16cadd105fcff93b3a0c3d31`。只复核实例参数、真实管理端口校验与 Gateway 具名客户端接入的增量。重复抑制 0 项。No findings.

共两轮，首轮两项均纳入补充计划，等待工程师确认。未实施或部署。

## Plan · 实例操作明细可见范围修订（2026-12-20）

本节仅评审用户本次更正。两仓采用同一份计划，未指定 Stage 3 审查器。未找到 `codex-plan-review`，按 `sdlc-build` 使用只读 `sdlc-reviewer` 的 Plan 检查。预算三轮，第二轮起仅检查增量。

### 可见范围第 1 轮

版本 `380431d2d16533969f784072e2da8a19fb90fdc9`。重复抑制 0 项。

- .sdlc/service-dependency-monitoring/plan.md:250 — Important — IAM 的 MaculaOAuth2AuthorizationService.java:832 仍可能查询含原始凭据的旧 OAuth2 索引，直接显示会暴露 Token — 分开处理旧索引和新版摘要，补上 access_token、refresh_token、id_token 的遮盖、拒绝原文与普通 Key 回归测试。

已在版本 `a548b3b5767adfb5ec82387e46eb6cd3eea5be79` 的步骤 3 和验证范围中补齐。

### 可见范围第 2 轮

版本 `a548b3b5767adfb5ec82387e46eb6cd3eea5be79`。复核旧版 Token 索引的改动及验证内容，重复抑制 0 项。No findings.

本次两轮，第一轮的问题已在计划中处理。

## Code · 2026-12-20

本次管理端采集与第三方调用一同审查。[联合审查记录](../service-governance/application-governance/review-findings.md) 包含 SQL 子查询、行值、长度条件和 Redis 索引四类回归覆盖。三轮已完成，所有已确认问题均已修复。
