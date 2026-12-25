# Gateway BFF 多 SPA 计划评审

## Plan

未发现可调用的 `codex-plan-review`，使用独立 `sdlc-reviewer` 的 Plan pass。共两轮，第二轮仅核对修订。

### 第一轮

- `plan.md:7` — Important — 标准转发头只读取旧的单 Origin，第二登记的公开转发信息会丢失 — 已将所有验证后的登记 Origin 纳入现有转发头入口，并增加第二登记与伪造头验证。
- `plan.md:8` — Minor — `BffAutoConfigurationTest.java` 已存在 — 已改为扩展该文件并保留旧断言。
- `plan.md:15` — Important — 仅归一化 Host 会使大写主机或显式 HTTPS 默认端口通过登记选择后被同源检查拒绝 — 已要求同源比对、回调及回跳共用规范化 Origin，增加浏览器 Origin 形式的回归验证。

### 第二轮

修订覆盖了上述三个事项。未发现新增问题。

## Deploy · 第 1 轮

评审基线为 `a606681b18a0acc51bfc9793c5c830abfb551fbf`，范围为多 SPA BFF、回环 HTTP 和标准转发头的合并前差异。依据 REVIEW.md 独立检查 Bugs、Security 和 Compliance。原始发现 1 项，重复 0 项，验证驳回 0 项。

- Minor。登记接受展开的 IPv6 回环地址，浏览器改用压缩形式请求时会返回 404。现以同一规范形式匹配 Host 和生成回调，补测重复登记、Origin 边界和精确的回调地址。
