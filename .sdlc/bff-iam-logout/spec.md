# Spec: Admin 退出跳转 IAM 现有 logout
Status: accepted

## Source intent
用户确认撤销过度复杂方案，复用现有 IAM /logout。

## Requirements
1. Admin 普通退出先执行带 CSRF 的 BFF 本地退出，成功后浏览器跳转 IAM 现有 /logout。
2. 唯一确认保留在 IAM 原确认页；GET 无注销副作用，确认后通过带 CSRF 的 POST 清理原 IAM 会话和 Remember-me。
3. 成功后返回已登记客户端 Origin 的精确 /login，未知或无效返回地址回落 IAM 原成功页。
4. 删除退出票据、Redis 意图、新 Basic 接口、中转页及 BFF Cookie 新协议。HTTP/HTTPS 按配置。
5. BFF 失败不导航；清缓存维持本地退出；同步 archetype。保留此前其他工作，不切换运行镜像。

## Verification strategy
验证 BFF 本地退出、普通 HttpOnly Cookie、IAM 确认页/CSRF/返回校验、前端失败和无重复确认、清缓存、archetype 与构建。记录简化版实际结果，不沿用废弃机制验证结论。
