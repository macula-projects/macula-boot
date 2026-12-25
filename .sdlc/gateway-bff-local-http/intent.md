# Intent: Gateway BFF 本地 HTTP 调试
Author: 待确认. Status: accepted.

## Problem

Cloud 本地 Compose 通过 HTTP 暴露 Admin 和 IAM。Gateway 当前要求 BFF Origin 为 HTTPS，容器内 IAM 的 HTTP Token 地址也无法通过现有校验，因此无法用现有本地端口调试 Admin BFF。

## Proposed outcome

显式开启本地 HTTP 调试后，开发者可在浏览器通过回环地址完成 Admin BFF 登录、会话、业务 API 调用和登出。Gateway 可以用本地 Compose 的内部 IAM 地址完成换 Token 及续期。

## Affected users and systems

Macula Cloud 本地开发者、Gateway Starter、Cloud Gateway、IAM、System 和 Admin 的本地入口代理。

## Constraints

- 调试开关默认关闭。浏览器 HTTP 入口和回调限于回环地址。现有 HTTPS 接入继续可用。
- Admin 继续使用独立的 IAM 机密客户端和精确回调；OAuth Token 留在 Gateway。业务授权继续使用既有链路。
- 本次设计不改变当前运行环境中的 IAM 登记或凭据。镜像切换前单独核验实际本地入口和客户端配置。

## Open questions

当前无待确认的需求项。
