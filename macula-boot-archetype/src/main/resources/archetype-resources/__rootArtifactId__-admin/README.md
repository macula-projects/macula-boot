# ${rootArtifactId} Admin

Vue 3/Vite 管理端。业务 API 经生成项目 Gateway，会话由 Gateway 管理。

## Recommended IDE Setup

[VSCode](https://code.visualstudio.com/) + [Volar](https://marketplace.visualstudio.com/items?itemName=Vue.volar) (and
disable
Vetur) + [TypeScript Vue Plugin (Volar)](https://marketplace.visualstudio.com/items?itemName=Vue.vscode-typescript-vue-plugin).

## Customize configuration

See [Vite Configuration Reference](https://vitejs.dev/config/).

## 本地配置

Admin 通过同源 `/bff/login` 登录，Gateway 处理 OAuth 回调、换票和刷新。业务请求走 `/api`。

在 IAM 登记机密客户端，精确回调为 Admin HTTPS Origin 加 `/bff/oauth2/callback`。给 Gateway 配置 `ADMIN_BFF_ORIGIN`、`IAM_ISSUER_URI`、`ADMIN_BFF_CLIENT_ID`、`ADMIN_BFF_CLIENT_SECRET`，并设置 `ADMIN_BFF_ENABLED=true`。IDE 可保留回环代理目标，调试会话时通过受信任的 HTTPS 入口访问 Admin。

## 安装与开发

```sh
npm ci
```

### 开发服务器

```sh
npm run dev
```

浏览器访问 `http://127.0.0.1:5800`。启动前应先在 IDE 中运行生成项目 Gateway，或确认 `VITE_APP_GATEWAY_PROXY_TARGET` 指向一个可访问的 Gateway。

### 生产构建

```sh
npm run build
```

容器模式构建：

```sh
npm run build:docker
docker build -t ${rootArtifactId}-admin .
```

### 单元测试

```sh
npm run test:unit
```

### Cypress 登录链路测试

```sh
npm run build
npm run test:e2e # or `npm run test:e2e:ci` for headless testing
```

### ESLint

```sh
npm run lint
```

### BFF 联动退出

Gateway 可选配置 `oauth.logout-uri` 为现有 IAM `/logout`，沿用 IAM Issuer，不增加前端 `.env` URL。普通退出先以 CSRF POST 清理 BFF，成功后跳转 IAM 原确认页；仅在 IAM 确认一次，再通过原 CSRF POST 清理 IAM 会话和 Remember-me，返回已登记 Origin 的 `/login`。在 IAM 取消时 Admin 已退出，IAM 保持登录。清缓存仍仅本地退出。未配置该地址时维持 BFF 本地退出。使用原有 HttpOnly Cookie，不引入票据、Redis 意图或新 Cookie 协议。
