# Intent: 5.x Gateway BFF 对接不支持 PKCE 的 OAuth 服务
Author: Rain Wang. Status: accepted.

## Problem
部分旧 OAuth 服务拒绝 PKCE 参数，5.x Gateway BFF 目前固定发送这些参数，使用此类服务的 SPA 无法完成登录。

## Proposed outcome
同一个网关可以兼容旧服务，已有客户端继续使用 S256，前端无需改动。

## Affected users and systems
5.x 的单 SPA 和多 SPA 网关、OAuth 机密客户端及负责配置的运维人员。

## Constraints
只改 5.x。继续由网关保管密钥和令牌，保留登录事务校验，禁止自动降级。

## Open questions
暂无。用户已确认上述兼容方案并指定在 5.x 分支实施。
