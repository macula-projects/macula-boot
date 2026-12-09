# Intent: Gateway SPA BFF
Author: 待确认. Status: accepted.

## Problem

SPA 需要在浏览器中完成登录并调用现有受保护 API。现有 Gateway 的 API 入口要求调用方显式传递凭据，SPA 需要一种由网关代管 OAuth Token 的接入方式。

## Proposed outcome

SPA 和 Gateway 分别部署。浏览器从 SPA 域名加载页面，并通过同一域名访问指向 Gateway 的 BFF 入口。SPA 使用浏览器会话调用 API，OAuth Token 的获取和续期由 Gateway 在服务端完成。Gateway 确认用户身份后，沿用现有 API 的授权、路由、过滤和下游身份传递流程。同一用户通过两个入口访问同一 API 时，适用相同的业务权限和租户约束。

## Affected users and systems

使用 SPA 的用户、接入 Gateway 的 SPA 开发者、负责发布 SPA 与 Gateway 的运维人员、提供登录与发令牌的 IAM，以及 Gateway 后方的现有 API 服务。

## Constraints

- SPA 无需调用 OAuth Token 端点，Access Token 和 Refresh Token 只在服务端处理。
- SPA 页面与 BFF 对浏览器呈现为同一个 Origin。
- BFF 的范围覆盖登录会话与现有 API 代理。现有 API 调用方继续使用原有认证入口和业务接口。

## Open questions

- 首个验收使用哪个 SPA 和哪条受保护 API？
- SPA 退出是否需要同时结束 IAM 单点登录会话？
