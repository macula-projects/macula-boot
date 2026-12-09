# Intent: Gateway 敏感接口与 IAM MFA 联动
Author: Rain. Status: accepted.

## Problem

业务平台需要根据配置为手机号、真实姓名等敏感接口提供统一补验。前端需要得到明确的 MFA 提示，并在原请求上携带 IAM 的挑战及验证码完成补验。

## Proposed outcome

- 在 `macula.gateway.protect-urls.sensitive` 中按场景配置入口 URL Ant 表达式，Boot Gateway Starter 提供共享拦截。
- 无可复用证明时，Gateway 使用 IAM 敏感业务检查。需要补验时，Gateway 向前端返回 `MFA_REQUIRED` 和 IAM 发出的挑战句柄。前端向 IAM 请求发码，再携带原 Access Token、挑战句柄和 MFA 验证码重试原敏感请求。IAM 校验并消费挑战，Gateway 转发请求。
- Gateway 缓存 IAM 确认的通过结果，复用至 IAM 认可的截止时间。缓存命中直接走既有转发链，无需调用 IAM 敏感业务检查。
- IAM 滑动窗口仅统计实际经过 IAM 敏感业务准入的操作，Gateway 缓存命中的请求不计入该上限。各业务系统仍可对所有实际操作执行自己的配额规则。

## Affected users and systems

敏感接口用户、平台 Gateway、IAM、配置管理方及负责 MFA 交互的前端。访问上限继续使用 System 与管理端维护的 IAM 敏感业务策略。

## Constraints

- 统一由 Gateway 检查和验码，前端调用共享发码及人机验证入口。退役原检查和前端直接验码接口。
- 原 Access Token 及既有认证授权继续生效。MFA 证明的复用受主体、会话、场景和接口范围约束。
- 业务操作幂等与事务配额由各业务系统负责。

## Open questions

无。用户确认按参考图简化流程，并确认缓存命中无需执行 IAM 访问次数上限。
