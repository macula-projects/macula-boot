# Intent: 统一 Gateway 转发链路的可信客户端 IP
Author: Rain Wang. Status: accepted.

## Problem
客户端经 Gateway 访问 System 等后端服务时，后端看到的 TCP 对端是 Gateway。BFF 会清理入站转发头。目前只有人机配置测试的四个接口有专门的可信来源传递，普通 System API 没有统一方式获取客户端 IP。

## Proposed outcome
客户端直接访问 Gateway，或经可信代理访问 Gateway 时，后端业务能统一取得可信的客户端 IP。普通 API 与 BFF 请求遵循同一来源规则。没有足够可信的来源信息时，业务仍可取得实际连接对端，且能区分地址来源。

## Affected users and systems
Macula Boot Gateway 和后端服务接入方，Macula Cloud 的 System API 及人机配置测试。现有接口对客户端的调用方式沿用原约定。

## Constraints
客户端自行填写的转发头不能成为可信来源。统一能力应以可配置的信任边界为前提。现有 TCP 对端语义保留。API Key、HMAC 和应用 IP 白名单的准入规则沿用现行行为。

## Open questions
- 首次交付验证覆盖 System 的 Servlet 后端。是否同时覆盖响应式后端，待确认。
