# Intent: Gateway URL 保护清单加密
Author: 待确认. Status: accepted.

## Problem

`GET /gateway/protect/urls` 在认证链之前以明文返回整份 `crypto` 和 `sign` 路径规则，普通扫描器可直接收集规则以选择攻击目标。前端在登录前和登录后都需要这份清单，并依赖本地匹配避免业务请求逐条查询保护策略。

## Proposed outcome

沿用 `GET /gateway/protect/urls`。前端通过已有公钥封装一次性 SM4 密钥，携带密钥请求清单并在本地解密。初始化和刷新时批量获取规则，登录前后共用同一套流程。

兼容期开关默认关闭。缺少密钥时旧客户端仍得到原明文响应，提供有效密钥时返回加密响应。调用方完成迁移后，可按环境开启强制加密，拒绝缺少密钥的请求。提供了无效密钥、请求加密参数不完整或响应加密失败时，均报错且不返回清单明文。

## Affected users and systems

Macula Boot Gateway Starter、使用普通 Gateway 或 SPA/BFF 入口的客户端、Gateway 加解密示例、负责迁移与开启强制加密的运维人员。Macula Cloud Gateway 已引用当前端点，实际生产调用方待盘点。

## Constraints

- 沿用现有端点、公钥入口以及业务接口的密钥封装和响应加密协议。
- 强制清单加密由清单端点的独立配置控制。
- 仅返回 `crypto` 和 `sign`，继续排除 `sensitive` 场景映射。
- 保持 Gateway 和 SPA/BFF 的入口校验。兼容期结束后移除明文获取路径。能够执行公开握手的匿名客户端仍可获取清单，目标是降低普通扫描器直接读取规则的机会。

## Open questions

- 生产调用方的迁移范围和各环境开启强制加密的时间待确认。
