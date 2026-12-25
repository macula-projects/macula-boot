# Review findings

## Plan — Round 1

当前仓库未指定独立 Plan 审查器，使用已有审查代理按 `sdlc-reviewer` 的 Plan pass 规则复核。预算三轮，实际一轮。

- Important — 显式关闭框架转发处理仍不足以排除自定义转换器。Gateway 改为读取 Reactor Netty 底层连接地址，地址缺失时跳过发布，并验证请求包装无法改变结果。
- Important — 回滚旧 Gateway 会使清理逻辑消失。增加先关闭接收或移除待降级节点信任的操作顺序及混合版本验证。
- Minor — 补充 WebSocket 和响应方向验证，确保出站过滤器只在 HTTP 请求分支发布元数据。

## Plan — 标准转发头修订

使用已有审查代理执行标准转发头修订的一轮 Plan pass。上面的首轮对应原先的专用来源头方案。

- Important — Admin Nginx 可接到任意格式合法的 Host，TLS 也可能在上一跳终止。计划明确公开 authority 校验、TLS 卸载的来源约束，以及 BFF 原始 Host 和非默认端口的保留。
- Important — Gateway 新功能关闭时直接开启 System 的 `framework` 会使旧链路的来源头被信任。计划明确后端部署默认关闭接收，启用前核查所有可达的 Gateway。
- Minor — Spring 直接使用 `X-Forwarded-Prefix` 构造上下文路径。计划补上歧义路径限制，并验证 Admin 和 Gateway 的真实裁剪结果。
