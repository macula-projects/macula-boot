# Intent: Admin 退出联动 IAM
Author: 待确认. Status: accepted.

## Problem
Admin 退出只清理 BFF 会话，IAM 会话仍保留，再次进入 Admin 时可能直接恢复登录。

## Proposed outcome
退出 Admin 时由浏览器继续结束当前 IAM 登录，随后返回 Admin，全流程只在 Admin 确认一次，取消时两端会话均不受影响，保留两端 CSRF 校验。

## Affected users and systems
Admin 用户、Boot Gateway BFF、Cloud Gateway 与 IAM，以及使用同一 BFF 接入的 archetype。

## Constraints
只结束当前浏览器会话，不退出飞书账号，不宣称清除其他应用已经建立的会话。HTTP/HTTPS 按显式配置处理。

## Open questions
唯一确认保留在 Admin，已由用户明确选择；安全传递退出意图和返回契约在规格中确认。

接受依据：用户提出 Admin 退出联动 IAM，在说明“先退出 BFF、由浏览器完成 IAM 退出再返回 Admin、保留 CSRF”后明确回复 ok。

## 2026-12-25 简化修订
用户确认撤销票据和 Cookie 扩展，直接复用 IAM /logout；唯一确认保留 IAM 原确认页。以上述最新决定替代此前 Admin 唯一确认与自动中转要求。
