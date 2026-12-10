# Review findings

## Plan — Round 1

默认 `codex-plan-review` 不可用，按 sdlc-build 使用 `sdlc-reviewer` 子代理。只运行 Plan pass，预算三轮，本轮执行一次。

- Important — 公共错误响应写出会覆盖 `Cache-Control`。已更新计划，清单统一通过保留 `no-store` 的端点路径写出，补充错误及 CORS 短路断言。
- Minor — 强制模式缺少旧路径匹配和请求方法边界的断言。已更新验证范围，覆盖普通 Gateway 的前缀路径及非 GET 请求。

## Deploy — Round 1

审查基线 `95813784`，范围为清单接口与 Gateway 回归。依据 `REVIEW.md` 执行 Bugs、Security、Compliance，独立复核确认风险。记录 1 项，重复 0 项，否决 0 项。

- Security · Important · 原加密分支在 WebFlux 请求线程同步解封 SM2，可能受同一私钥引擎锁影响。已改为有界专用调度器，新增单线程隔离与队列饱和回归。
- Bugs、Compliance 无其他发现。

## Deploy — Round 2

只复核上述修订及新增回归。发现 0 项，原有发现已解决。

## Recurring

公开网关入口的阻塞操作需隔离。沿用 `REVIEW.md` Security 对公开端点和外部可达拒绝服务的检查，本次用线程隔离、饱和拒绝和明文快路径测试固定边界。
