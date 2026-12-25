# Plan: Admin 退出跳转 IAM 现有 logout
Status: accepted

## Source approval
用户在指出原实现过度复杂后，明确回复“是”，确认撤掉退出票据、Redis 和 BFF Cookie 新协议，采用“退出 BFF → 跳转 IAM /logout → 返回 Admin”。此修订替代此前自动中转方案；唯一确认放在 IAM 现有确认页，Admin 不再二次弹框。

## Files that change
- Boot Gateway BFF 的 BffProperties、BffSessionEndpoints、BffSessionService、BffAutoConfiguration、BffClientRegistry、BffSessionAuthenticationConverter 及对应测试、README：撤销服务端票据客户端和 Cookie 对，仅保留可选 oauth.logout-uri 与成功响应跳转地址。
- 删除本次新增 BffLogoutClient、BffSessionCookies 及对应测试。
- Cloud IAM 删除本次新增 BffLogoutService、DefaultBffLogoutService、BffLogoutTicketStore、BffLogoutController、BffLogoutValidationFilter、BffLogoutSecurityConfiguration、中转模板/JS 和专用测试；恢复协议解析器，移除 IamProtocolTest 的票据测试。
- IAM LoginController、DefaultSecurityConfiguration、logout.html：复用原确认与 CSRF POST，仅增加已登记客户端 Origin 下精确 /login 的返回地址校验及表单传递；对应 IamProtocolTest。
- Cloud Admin 与 archetype 的 adminAuthSession.js、userbar.vue、相关测试、README：BFF 成功后直接跳转现有 IAM logout；清缓存仍本地退出。Gateway 配置删除 logout-intent-uri，logout-uri 改为 /logout。
- 删除本次专用票据隔离测试脚本及用例，更新上述模块文档和两仓本功能 SDLC 记录。保留已修复的普通密码 Remember-me 空 bindingId 问题。

## Order of work
1. 仅撤销本次票据/Cookie 机制，保留之前 HTTP/HTTPS 配置及登录修复，不整体重置工作区。
2. BFF 恢复原 HttpOnly Cookie 和本地退出，不调用 IAM；可选 logout-uri 加客户端 ID 与固定 Admin /login 作为返回参数。
3. IAM 原 /logout GET 展示确认，POST 保留 CSRF 和原 LogoutHandler；有效返回参数通过现有客户端登记校验，无效参数回落原 /login?logout，不接受任意外部跳转。
4. 前端普通退出不弹确认，BFF 失败不导航；成功按响应头跳转 IAM 确认页，缺省仍本地退出；清缓存保留原确认和本地流程。同步 archetype。
5. 验证受影响单元、HTTP/HTTPS Gateway IT、Admin 构建与生成模板检查。无运行镜像切换、推送或真实登记改动。

## Risks
Admin 先退出后用户可在 IAM 取消，这时 IAM 保持登录；页面明确提示。不再承担旧票据或跨标签页新 Cookie 协议。退出仍依赖 IAM 当前浏览器会话和其原 CSRF，GET 无注销副作用。

## Proof
Boot 回归配置默认关闭、普通 Cookie、本地 CSRF 退出、可选返回地址；IAM 原 GET/POST 和 CSRF、精确登记回跳、危险/未知返回拒绝、普通注销保持原成功页、Remember-me 清理；Admin 无重复确认、失败保留、不读取 OAuth Token、清缓存本地退出；两仓 diff --check、Java Checkstyle、Admin 构建、archetype 同步。已废弃票据测试的历史通过结果不作为简化版证据。

## 后续本地运行授权
用户明确要求“更新镜像”，已完成本地 IAM、Gateway、Admin 镜像构建、产物核对及三个容器重建。其余服务保持不变，无远端发布。实际证据见 verification.md 的本地镜像更新记录。
