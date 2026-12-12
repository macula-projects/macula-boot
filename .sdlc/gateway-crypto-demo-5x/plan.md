# Plan: 5.x Gateway 加解密与签名演示 (from spec.md 2026-12-12)
Status: accepted

## Files that change

- `macula-boot-examples/macula-example-gateway/src/main/resources/application.yml`。
- 同模块 `src/main/resources/static/crypto-demo/` 下的 `index.html`、`demo.css`、`demo.js`、`request.js`、`crypto-client.js`，以及 `vendor/` 下的 `axios.min.js`、`sm2.js`、`sm4.js`、`AXIOS_LICENSE`、`LICENCE_MIT`、`README.md`。
- 同模块 `pom.xml`，补齐测试所需的测试依赖与执行配置。
- 同模块 `src/test/java/dev/macula/example/gateway/crypto/CryptoDemoIT.java`、`src/test/js/crypto-demo.test.cjs` 和 `src/test/resources/crypto-demo/interop.json`。
- 同模块 `README.md`，补充演示入口、服务要求和测试方法。
- `macula-boot-examples/macula-example-consumer/src/main/java/dev/macula/example/consumer/controller/ConsumerController.java`。

## Order of work

1. 从 main `dee06128` 复制 Demo 静态资源和许可证，逐项核对 5.x 的 Result、请求头、签名输入及会话密钥复用行为。
2. 为 Consumer 添加 plain 接口。在示例 YAML 保留当前逗号分隔的认证白名单配置形式，增加页面和 plain，并按网关原始路径设置 echo、user 的加密和签名规则。启用 `crypto-switch`、`sign-switch`、`force-crypto`、`force-sign` 及嵌套的 `protect-urls.force-crypto`。将示例 Gateway Starter 日志级别设为 INFO，以免 5.x 验签调试日志输出签名原文。入口端口与路由配置沿用当前示例。
3. 移植 Node 测试和 HTTP 互通测试。用 Java 8 可用的集合、文件 API 和 HTTP 调用方式替换主线用法；按 5.x 过滤器的依赖与验签存储接口适配测试替身。使用 Maven 测试生命周期实际运行 `CryptoDemoIT`。
4. 补使用说明和运行命令，明确默认端口、OAuth、服务依赖以及 Nacos 配置核对方式。

## Risks

- 主线与 5.x 的过滤器和测试依赖版本不同，迁移以 5.x 既有接口为准。
- 强制保护启用后，调用示例 echo 和 user 的现有明文请求会被拒绝。README 记录新版调用方式及 plain 对照接口。
- 测试替身验证协议和过滤链。独立环境联调还依赖 Nacos、Redis、Consumer、Provider 和可用 OAuth Token。
- 回退时恢复示例 YAML、Consumer 对照接口和新增 Demo 文件即可，涉及的变更为示例配置与代码，数据无需迁移。

## Proof

- 运行 `node --test macula-boot-examples/macula-example-gateway/src/test/js/crypto-demo.test.cjs`。
- 用实际 JDK 8 构建 Gateway 和 Consumer 示例及其所需 reactor 模块，运行 `CryptoDemoIT`。验证清单缺少加密头时拒绝、业务路由缺加密头或签名时拒绝、GET／POST 互通、响应解密与 plain 路径，核对实际测试报告。
- 检查打包资源和生效日志级别，确认示例验签日志不输出含密钥的签名原文。通过启动示例或挂载实际安全链和静态资源处理的隔离 HTTP 测试，验证匿名页面请求返回 200、未认证的 `/user` 请求被拒绝。若可启动实际 Consumer，通过 Gateway 请求 plain 并检验响应。记录真实服务联调覆盖情况。

## 实施记录

- 将主线 `CryptoDemoIT` 内嵌的 Node 脚本提取到同模块 `src/test/js/crypto-demo-interop.cjs`，保留同一互通用例，并兼容 Java 8。
- Gateway 示例沿用根 POM 已提供的测试依赖。模块 POM 增加 Failsafe 配置，让 `mvn verify` 执行 `CryptoDemoIT`。
- `macula-example-consumer/src/main/resources/application.yml` 同时放行精确的 `/api/v1/consumer/plain` 路径。Consumer 自身也检查认证，Gateway 放行只能覆盖网关入口。
