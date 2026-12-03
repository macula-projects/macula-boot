# Intent: 统一认证加密调用入口
Author: 用户. Status: accepted.

## Problem
Macula Boot 的常规字段加密通过 CryptoManager 调用，Cloud IAM 的会员激活流程直接使用 AuthenticatedSecretCipher。业务调用需要自行选择入口和维护密钥装配。

## Proposed outcome
CryptoManager 提供可明确选择的 AES-GCM 认证加密能力。会员激活通过统一入口加密和解密 Redis 中的激活会话，并继续拒绝读取遭到篡改或属于另一会话的密文。

## Affected users and systems
涉及 Macula Boot Crypto Starter 的调用方及 Macula Cloud IAM 的会员激活流程。

## Constraints
保留会员激活独立的密钥来源、会话绑定及已有 v1 信封的读取能力。保留现有 AES、CryptoField 和配置加密的接口行为及密文读取能力。

## Open questions
CryptoContext 与认证加密调用参数的职责划分留待设计阶段确定。AuthenticatedSecretCipher 作为已公开的类型，本次先以消除业务直接依赖为目标。

用户回复「YES」确认本意图。
