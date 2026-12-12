# Gateway 加解密与签名示例

启动 `macula-example-gateway` 后，打开 [浏览器 Demo](http://127.0.0.1:8000/crypto-demo/index.html)。HTTPS 入口为 [localhost:8443](https://localhost:8443/crypto-demo/index.html)，需要信任示例证书。页面和依赖由 Gateway 同源提供，无需 npm 安装或前端构建。

| 示例 | 操作和依赖 |
| --- | --- |
| 加密保护清单 | 页面从 `/gateway/protect/key` 获取 SM2 公钥，为当前标签页建立 SM4 会话密钥，再请求并解密 `/gateway/protect/urls`。 |
| 加密签名 GET | 输入路径变量和 `str`，调用 `/consumer/api/v1/consumer/echo/{name}`，观察加密 Query、签名和解密结果。需要 Gateway、Redis、Consumer、Provider1 及 Nacos 服务发现。 |
| 加密签名 POST | 填写有效 OAuth Bearer Token 和示例 JSON，调用 `/consumer/api/v1/consumer/user`，观察密文请求体、签名和解密后的对象。还需配置 Gateway 的 OAuth 内省服务。 |
| 普通 GET | 调用 `/consumer/api/v1/consumer/plain`，预期返回 `Plain <str>`。业务调用只需 Gateway 和 Consumer，Consumer 直接回显输入。 |

普通请求也可用 curl 验证。

```bash
curl --get 'http://127.0.0.1:8000/consumer/api/v1/consumer/plain' --data-urlencode 'str=A&B+中文'
```

保护清单匹配经过 `StripPrefix` 前的网关入口路径。若 Nacos 中的同名配置覆盖本地 `application.yml`，请核对页面显示的 `crypto` 和 `sign` 清单及生效的强制开关。两个清单应各含 echo 和 user，plain 应可直接访问。

`request.js` 提供 Axios 请求和响应拦截器，`crypto-client.js` 提供 SM2、SM4 和签名工具。页面展示密文和签名过程，隐藏会话密钥与完整 Token。第三方依赖的版本和许可证见 [vendor/README.md](src/main/resources/static/crypto-demo/vendor/README.md)。

## 验证

在仓库根目录使用 JDK 8 和 Node.js 18+。

```bash
node --test macula-boot-examples/macula-example-gateway/src/test/js/crypto-demo.test.cjs
mvn -pl macula-boot-examples/macula-example-gateway,macula-boot-examples/macula-example-consumer -am verify \
  '-Dtest=!*' -Dsurefire.failIfNoSpecifiedTests=false \
  -Dit.test=CryptoDemoIT -Dfailsafe.failIfNoSpecifiedTests=false -Dgpg.skip=true
```

`CryptoDemoIT` 通过真实 Gateway 过滤器与隔离 HTTP 下游验证协议，并用测试替身提供 nonce 存储和 Token 内省。真实服务联调按上表启动依赖后在浏览器操作。
