# Intent: 5.x Gateway 加解密与签名演示
Author: Rain Wang. Status: accepted.

## Problem
5.x Gateway 已支持接口加解密、验签和加密保护清单，但现有示例缺少 main 分支的浏览器演示。使用 5.x 的开发者无法从示例页面直接验证受保护请求和普通请求。

## Proposed outcome
启动 5.x 示例服务后，可以在 Gateway 同源页面打开 `/crypto-demo/index.html`，获取公钥和加密保护清单，演示 GET `/echo/{name}` 与 POST `/user` 的请求加密、签名和响应解密，并通过 GET `/plain` 对照普通请求。受保护请求按现有 Gateway 规则验签，`/user` 继续要求 OAuth 认证。

## Affected users and systems
使用 5.x 示例验证 Gateway 接入的开发者，以及 `macula-example-gateway` 和 `macula-example-consumer` 两个示例模块。

## Constraints
以 main 的 Demo 行为为准，兼容 5.x 的 Java 8、Spring Boot 2.7 和现有 Gateway 协议。范围限于演示页面、示例配置、普通对照接口及对应验证和使用说明。入口沿用 5.x 示例监听端口。

## Open questions
暂无。
