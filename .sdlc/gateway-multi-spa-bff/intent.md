# Intent: Gateway BFF 接入多个 SPA
Author: 待确认. Status: accepted.

## Problem

一个 Gateway 实例目前只能登记一个 SPA Origin 和一套 BFF OAuth 客户端。两个 SPA 使用不同域名或不同本地端口时，无法分别使用自己的 IAM 客户端和登录会话，同时由同一个 Gateway 提供 BFF 入口。本地使用同一主机名的不同端口时，同名登录和会话 Cookie 还会互相覆盖。

## Proposed outcome

一个 Gateway 可同时接入多个 SPA。浏览器通过各 SPA 自己的 HTTPS Origin 访问现有 BFF 和 API 路径。每个 SPA 使用对应的 IAM 客户端完成登录、回调和续期，并独立退出。另一个 SPA 的登录和会话不受影响。

本地可使用 `https://localhost:5173` 和 `https://localhost:5174` 同时验证两套登录、回调、会话及登出，无需修改 hosts。生产 SPA 可使用不同域名，各自在 IAM 登记精确的回调地址。

## Affected users and systems

接入 Gateway 的 SPA 用户和开发者、配置入口代理及 Gateway 的运维人员、管理 OAuth 客户端登记的 IAM 管理人员，以及 Macula Boot Gateway Starter。

## Constraints

- 按已登记的公开 HTTPS Origin 区分 SPA，匹配包含非默认端口。每个 SPA 从自己的 Origin 调用 BFF 与 API。
- 同一主机名的不同端口使用各自的登录临时 Cookie 和会话 Cookie，跨 SPA 的回调、会话或 CSRF 值无法用于另一条登记。
- OAuth Token 保留在服务端。各 SPA 沿用 Gateway 共用的 IAM 内省客户端，以及既有 URL 角色授权、路由和下游身份传递。
- 现有单客户端配置和浏览器接入方式继续可用。

## Open questions

当前无待确认的需求项。
