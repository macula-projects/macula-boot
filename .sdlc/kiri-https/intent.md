# Intent: 清理本地 IP 和 HTTP 兼容逻辑
Author: 待确认. Status: accepted.

## Problem
Kiri 已提供域名和 HTTPS。登录、回调、会话、因子管理、原生客户端和第三方联调仍为本地 IP 或 HTTP 维护例外。

## Proposed outcome
Docker 使用 Kiri HTTPS 入口，IDE 保留回环配置。检查并删除浏览器、原生客户端和第三方联调中为旧入口设置的特殊处理，同步清理配置、示例和文档，验证登录、续期、登出、因子管理和集成契约。

## Affected users and systems
Macula Boot Gateway、示例与脚手架，Macula Cloud Admin、Gateway、IAM、System、部署材料及相关客户端和联调方。

## Constraints
保留容器内部必要通信、端口绑定、健康检查和隔离测试。Kiri 域名限 Docker，不额外限制主机类型。保留精确回调、身份、Cookie 和出站访问保护。未经授权不改真实登记、凭据和运行环境。

## Open questions
无。
