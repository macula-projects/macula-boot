# Intent: Gateway Demo 会话密钥复用
Author: 待确认. Status: accepted.

## Problem

Gateway Demo 为每个受保护业务请求生成并封装一把新的 SM4 密钥。用户希望在一次打开的 Demo 页面中复用密钥和封装结果，以减少前端密钥封装和 Macula Cloud Gateway 的重复 SM2 解封。

## Proposed outcome

在同一浏览器标签页会话内复用 Gateway 公钥、SM4 密钥及对应的 SM2 封装值，页面刷新后继续复用尚未到期的记录。新会话或到期后的请求使用新的密钥材料。轮换前已发出的请求仍能完成响应解密。Macula Cloud Gateway 能跳过同一封装值的重复 SM2 解封。

## Affected users and systems

Macula Boot Gateway Demo 前端，以及 Macula Cloud Gateway 的 `CryptoLocaleServiceImpl`。

## Constraints

- 沿用现有协议。Gateway 后端改动限定于 Macula Cloud 的本地加解密实现。
- 每次业务请求继续按原协议执行签名，并生成各自的时间戳和 nonce。
- 密钥和封装值保留在当前标签页会话存储，禁止存入跨会话存储或日志。
- 现有示例使用 SM4/ECB。会话内复用同一业务密钥会暴露相同明文块之间的重复关系。

## Open questions

- 设计拟采用 5 分钟固定有效期。Cloud 本地缓存容量上限在实施计划中明确。
