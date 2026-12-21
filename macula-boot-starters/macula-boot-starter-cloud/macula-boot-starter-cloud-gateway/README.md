## 概述

网关服务模块，给每个平台应用依赖用的。主要提供token认证、鉴权、接口加解密等功能。

## 组件坐标

```xml

<dependency>
    <groupId>dev.macula.boot</groupId>
    <artifactId>macula-boot-starter-cloud-alibaba</artifactId>
    <version>${macula.version}</version>
</dependency>

<dependency>
<groupId>dev.macula.boot</groupId>
<artifactId>macula-boot-starter-cloud-alibaba-scg</artifactId>
<version>${macula.version}</version>
</dependency>
```

## 使用配置

```yaml
spring:
  gateway:
    routes:
      - id: macula-cloud-system
        uri: lb://macula-cloud-system
        predicates:
          - Path=/system/**
        filters:
          - StripPrefix=1
  security:
    oauth2:
      resourceserver:
        opaquetoken:
          client-id: e4da4a32-592b-46f0-ae1d-784310e88423
          client-secret: secret
          introspection-uri: http://127.0.0.1:9010/oauth2/introspect     
  redis:																# 网关自己的redis配置
    database: 0										
    host: 127.0.0.1
    port: 6379
    system:															# macula-cloud的system模块的redis配置
      database: 0
      host: 127.0.0.1
      port: 6379
macula:
  gateway:
    sign-switch: true                       # 接口签名全局开关，默认true
    force-sign: false                       # 是否强制校验指定URL的接口签名，默认false
    crypto-switch: true           			# 接口加解密全局开关，默认true
    force-crypto: false           			# 是否强制校验指定URL的接口要不要加解密，默认false
    protect-urls: 						    # 需要保护的URL，前端可通过/gateway/protect/urls获取
      crypto:                               # 加密
        - /system/xxx/**
        - /mall/api/v1/xxx/**
      sign:                                 # 签名
        - /system/xxx/*
        - /mall/api/v1/**
    security:
      ignore-urls: /usr/xxx,/bbb/xxx  		# 忽略认证的路径，Ant Path格式
      only-auth-urls: /usr/xx, /bbb/xxx 	# 仅需认证无需鉴权的路径
```

## 核心功能

### Token认证

将oauth2的token转换为JWT传递给微服务，微服务通过JWT获取用户信息和角色信息。

1. 前端访问gateway接口，在HTTP请求头添加` Authorization Bear xxxxx`
2. gateway收到token后，调用iam服务器的introspect url返回用户信息和角色信息（同时会以token有效期来缓存用户信息）
3. 通过AddJwtFilter将用户信息和角色信息转为JWT Token放入请求头给后续的微服务的安全模块校验认证（JWT也会缓存）

### AK/SK认证

将hmac的签名等信息转为JWT传递给微服务，微服务通过JWT获取用户信息和角色信息。

1. 如果请求携带hmac信息，则校验签名，根据appId检查应用，如果应用有租户ID，则设置到租户上下文
2. 通过AddJwtFilter生成JWT，具体同上

### URL安全

根据用户的角色和URL所需角色对比，控制URL权限。

1. macula-cloud-system模块在维护菜单、角色等信息后会定时将URL和角色关系缓存到redis

2. gateway根据请求URL匹配redis中的URL角色关系找出访问该URL所需角色

3. 根据当前用户的角色列表是否满足上一步的角色要求决定是否放行

{{% alert title="提示" color="primary" %}}

可以配置URL是否认证或者鉴权

{{% /alert %}}

### 接口的加解密和签名

网关要支持接口加解密和签名的话，首先要实现CryptoService，加解密所需方法。比如接入密钥服务系统。

```java
/**
 * {@code CryptoService} 接口加解密服务
 *
 * @author rain
 * @since 2023/3/22 19:36
 */
public interface CryptoService {

    /**
     * 获取用于加密前端生成的SM4Key的公钥
     *
     * @return 公钥
     */
    String getSm2PublicKey();

    /**
     * 解密前端传过来经过非对称加密的SM4 KEY
     *
     * @param key 加密过的sm4 key
     * @return SM4KEY明文
     */
    String decryptSm4Key(String key);

    /**
     * 加密数据
     *
     * @param plainText 明文
     * @param sm4Key    加密的密钥
     * @return base64密文
     */
    String encrypt(String plainText, String sm4Key);

    /**
     * 解密数据
     *
     * @param secretText base64密文
     * @param sm4Key     解密的密钥
     * @return 明文
     */
    String decrypt(String secretText, String sm4Key);

}
```

本地加解密实现示例如下：

```java
/**
 * {@code CryptoLocaleServiceImpl} 本地加解密服务
 *
 * @author rain
 * @since 2023/3/23 22:01
 */
@Component
public class CryptoLocaleServiceImpl implements CryptoService, InitializingBean {
    private SM2 sm2;

    @Override
    public String getSm2PublicKey() {
        return HexUtil.encodeHexStr(sm2.getQ(false));
    }

    @Override
    public String decryptSm4Key(String key) {
        return sm2.decryptStr(key, KeyType.PrivateKey);
    }

    @Override
    public String encrypt(String plainText, String sm4Key) {
        return SmUtil.sm4(HexUtil.decodeHex(sm4Key)).encryptBase64(plainText);
    }

    @Override
    public String decrypt(String secretText, String sm4Key) {
        return SmUtil.sm4(HexUtil.decodeHex(sm4Key)).decryptStr(secretText);
    }

    @Override
    public void afterPropertiesSet() throws Exception {
        KeyPair pair = SecureUtil.generateKeyPair("SM2");
        sm2 = SmUtil.sm2(pair.getPrivate(), pair.getPublic());
    }
}
```

#### 加密返回保护清单

客户端先请求 `GET /gateway/protect/key`，生成 16 字节随机 SM4 密钥并用 32 位十六进制表示。用 SM2 公钥封装该值，然后以 `sm4-key` 和 `sym-alg: SM4` 调用 `GET /gateway/protect/urls`。返回的 `data` 为 Base64 密文，用同一 SM4 密钥解密并解析 `crypto`、`sign` 两个路径数组。跨域调用时在 CORS 配置中允许这两个请求头。清单响应含 `Cache-Control: no-store`。

`macula.gateway.protect-urls.force-crypto` 默认为 `false`，兼容完全省略两个加密头的旧客户端。建议先升级全部 Gateway 副本，再升级客户端，最后按需开启强制加密。强制模式缺少两个头时返回 `B0402`。头部不完整或无效、解封或加密失败返回 `B0401`。业务加密由原有 `macula.gateway.force-crypto` 单独控制。

#### 前端流程

- 密钥协商
    - 前端获取公钥，再按上一节协议获取需要加密或签名的路径
    - 前端根据URL规则判断是否要加密和签名
    - 前端生成 16 字节随机 SM4 密钥，用 32 位十六进制表示后以 SM2 公钥封装，将封装值放入 HTTP 请求头`sm4-key`
- 请求加密
  - 前端对GET的Query参数param1=value1&param2=value2用上述随机串key进行SM4加密（注意param要排序）
  - 前端对POST的JSON Body用上述key进行SM4加密
    - 前端GET请求的加密参数附加在URL?data=xxx中，POST请求的加密参数也是以JSON格式放在data这个key中
  - 加密后以Base64编码（GET请求要encodeURI，Base64含有+=/等符号）
  - 请求头添加sym-alg，标识加密算法SM4
- 请求签名（加密后的，非空参数值才参与签名）
    - 生成当前时间戳，为UTC 1970年1月1日0时开始的毫秒数(Unix 时间戳)
    - 随机生成nonce随机串，注意要保证随机唯一性
    - GET请求签名sha256(path+param1=value1&param2=value2...+key+timestamp+nonce)
    - POST请求签名sha256(POST签名体 = path+param1=value1&param2=value2...+SHA-256=sha256(body))
      +key+timestamp+nonce)
    - SHA256是16进制字符串格式
    - timestamp、signature、nonce、algorithm（默认SHA-256）放入Header
    - 签名算法支持MD2、MD5、SHA-1、SHA-256
- 响应解密
  - 响应体的加密内容在JSON串的data这个key中，使用SM4解密

#### 后端流程

- 验证签名
    - 后端根据URL规则和macula.gateway.force-sign判断是否强制验证签名
    - 后端根据验签规则验证签名，不通过则返回错误
- 请求解密
    - 后端根据macula.gateway.force-crypto判断是否强制加解密，如果请求URL在列表中但是没有携带sm4-key则返回错误
    - 后端解密请求数据，然后将加密的返回数据替换Result的data
- 响应加密
    - 根据需要对响应加密，放入Result的data字段中

### 配置System的Redis

网关的URL与角色对应关系数据、应用数据是缓存在macula-cloud的system模块的redis中，需要配置system的redis。利用多redis配置方式来进行配置：

```java
/**
 * {@code RedisConfiguration} Redis配置
 *
 * @author rain
 * @since 2023/4/21 11:50
 */
@Configuration
public class RedisConfiguration {
    @Bean
    @ConfigurationProperties(prefix = "spring.redis")
    public RedisProperties redisProperties() {
        return new RedisProperties();
    }

    @Bean
    @ConfigurationProperties(prefix = "spring.redis.system")
    public RedisProperties sysRedisProperties() {
        return new RedisProperties();
    }

    @Primary
    @Bean(destroyMethod = "shutdown")
    public RedissonClient redissonClient(ApplicationContext ctx, RedisProperties redisProperties) throws Exception {
        Config config = RedissonConfigBuilder.create().build(ctx, redisProperties, new RedissonProperties());
        return Redisson.create(config);
    }

    @Bean(destroyMethod = "shutdown")
    public RedissonClient sysRedissonClient(ApplicationContext ctx, RedisProperties sysRedisProperties)
        throws Exception {
        Config config = RedissonConfigBuilder.create().build(ctx, sysRedisProperties, new RedissonProperties());
        return Redisson.create(config);
    }

    @Bean(name = "sysRedisTemplate")
    public RedisTemplate<String, Object> sysRedisTemplate(
        @Qualifier("sysRedissonClient") RedissonClient sysRedissonClient) {
        //数据泛型类型
        RedisTemplate<String, Object> template = new RedisTemplate<>();
        //设置连接工厂（Jedis或Lettuce）
        template.setConnectionFactory(new RedissonConnectionFactory(sysRedissonClient));

        //设置key的序列化方式---String
        template.setKeySerializer(RedisSerializer.string());
        template.setHashKeySerializer(RedisSerializer.string());
        //初始化RedisTemplate的参数设置
        template.afterPropertiesSet();
        return template;
    }
}
```

### SPA BFF

SPA 使用接口加密或签名时，同源入口还需转发 `GET /gateway/protect/key` 和 `GET /gateway/protect/urls`。两者在同源校验后提供现有公钥和保护规则。启用加密的多副本部署应为 `CryptoService` 配置共享 SM2 密钥，或确保获取公钥和提交加密请求到达同一实例。

BFF 会话经过认证后，原有 `macula.gateway.security.ignore-urls` 继续豁免 URL 角色校验。角色授权拒绝采用既有 HTTP 401 及业务错误体。

每个 SPA 独立发布。入口代理在同一 HTTPS Origin 提供页面，并把 `/bff/` 端点和业务 API 请求转给同一 Gateway。代理保留公开 `Host`（含非默认端口）和 Gateway 路由使用的业务路径，并清理客户端传入的 `Forwarded` 和 `X-Forwarded-*`。Gateway 根据 `Host` 选择登记，从登记的 Origin 构造回调和登录回跳。TLS 可在入口代理终止。

在使用 Gateway 的应用中引入可选依赖 `org.springframework.security:spring-security-oauth2-client`，由 Macula Boot 管理版本。通过既有资源服务器配置提供 IAM 内省端点。为每个 SPA 在 IAM 登记支持授权码和刷新授权的机密客户端。BFF 使用 `client_secret_basic` 和客户端获准的 OAuth Scope，默认启用 PKCE S256。

仅当旧 OAuth 服务不支持 PKCE 时，将单入口的 `macula.gateway.bff.oauth.pkce-enabled` 或指定入口的 `macula.gateway.bff.clients.<name>.oauth.pkce-enabled` 设为 `false`。此时授权跳转省略 `code_challenge` 和 `code_challenge_method`，换码省略 `code_verifier`。网关仍校验登录 Cookie 和一次性 `state`，仍须配置客户端密钥。这些校验无法替代 PKCE 对授权码注入的防护，网关不会在换码失败后自动降级。

#### 单 SPA 配置

单入口使用 `macula.gateway.bff.origin` 和 `macula.gateway.bff.oauth.*`。在 IAM 登记精确回调 `https://app.example.com/bff/oauth2/callback`。

```yaml
macula:
  gateway:
    bff:
      enabled: true
      origin: https://app.example.com
      idle-timeout: 30m
      absolute-timeout: 8h
      oauth:
        client-id: orders-web
        client-secret: ${BFF_CLIENT_SECRET}
        pkce-enabled: true  # 默认值，仅对不支持 PKCE 的旧服务设为 false
        authorization-uri: https://iam.example.com/oauth2/authorize
        token-uri: https://iam.example.com/oauth2/token
```

#### 多 SPA 配置与本地联调

使用 `macula.gateway.bff.clients.<name>.origin` 和 `macula.gateway.bff.clients.<name>.oauth.*` 按 SPA 分别登记。登记名使用小写字母、数字和连字符，并用于生成稳定的 Cookie 名。全局 `idle-timeout` 和 `absolute-timeout` 适用于所有登记。启用时须在单 SPA 和多 SPA 配置中选一种，缺少必填项或重复 Origin 会拒绝启动。HTTPS 默认端口和主机名大小写会归一化。

```yaml
macula:
  gateway:
    bff:
      enabled: true
      idle-timeout: 30m
      absolute-timeout: 8h
      clients:
        admin:
          origin: https://localhost:5173
          oauth:
            client-id: admin-web
            client-secret: ${BFF_ADMIN_CLIENT_SECRET}
            authorization-uri: https://iam.example.com/oauth2/authorize
            token-uri: https://iam.example.com/oauth2/token
        orders:
          origin: https://localhost:5174
          oauth:
            client-id: orders-web
            client-secret: ${BFF_ORDERS_CLIENT_SECRET}
            authorization-uri: https://iam.example.com/oauth2/authorize
            token-uri: https://iam.example.com/oauth2/token
```

分别在 IAM 登记以下精确回调。

| SPA | 浏览器入口 | IAM 回调 |
| --- | --- | --- |
| admin | `https://localhost:5173` | `https://localhost:5173/bff/oauth2/callback` |
| orders | `https://localhost:5174` | `https://localhost:5174/bff/oauth2/callback` |

两个本地 SPA 使用浏览器信任的 `localhost` HTTPS 证书，无需修改 `hosts`。两个入口的 `/bff/**` 和业务请求均代理到同一个 Gateway。Vite 联调时为对应代理设置 `changeOrigin: false`，使 Gateway 分别收到 `Host: localhost:5173` 和 `Host: localhost:5174`。每个页面用相对路径调用自己的 BFF 和 API。在同一个浏览器分别登录后，退出一侧，另一侧的会话仍可使用。

启用后，所有现有 Gateway HTTP API 路由接受 SPA 会话认证，无需逐条配置 BFF 路由。Gateway 复用原路由谓词、目标、URL 授权、租户 与内部 JWT 流程，并在出站前校验实际 HTTP 目标。服务发现路由支持 `lb://`、`lb:http://` 和 `lb:https://`。本地管理端点和 WebSocket 各自使用独立入口。

浏览器导航到 `GET /bff/login` 登录。前端调用 `GET /bff/session` 读取当前用户和 `csrf`，调用写操作及 `POST /bff/logout` 时传入 `X-BFF-CSRF`。未登录或会话结束时返回 `401`，临时依赖失败时 BFF 会话接口返回 `503`。登出结束当前登记的 BFF 会话。未登记 Host 访问 BFF 专用端点返回 `404`，普通 API 继续沿用既有规则。浏览器不调用 IAM Token 端点。

多 SPA 模式为每条登记使用独立的登录和会话 Cookie，例如 `__Host-macula-bff-admin-login` 和 `__Host-macula-bff-admin-session`。浏览器会向同一主机的不同端口发送匹配该主机的 Cookie。Gateway 只读写当前登记的 Cookie，业务转发时移除整个 Cookie 头。需要浏览器主机级隔离的部署为各 SPA 使用独立主机名。

Gateway 副本使用同一个网关 Redis 和同一套 BFF 登记。Redis 按公开 Origin 与 OAuth `client-id` 隔离各登记。从单 SPA 切换至多 SPA 后用户需重新登录。更改登记名、客户端或 Origin 后亦需重新登录。完成所有副本配置切换后再开放第二个 SPA。

先升级所有副本，再按登记切换 PKCE。登录与回调使用的 PKCE 模式不一致时，网关返回 `401`，用户需重新登录。已建立的会话不受开关影响。回退到仅支持 PKCE 的版本前，先恢复默认配置并等待 5 分钟，让未完成的登录事务过期。

#### 本地 HTTP 调试

浏览器 Origin 默认允许回环 HTTP。调试入口使用 `localhost`、`127.0.0.1` 或 IPv6 回环，并在 IAM 登记精确回调，例如 `http://127.0.0.1:5900/bff/oauth2/callback`。调试入口的宿主端口绑定在回环地址。

浏览器 HTTP 授权地址也使用回环。若 Token 端点在受控的本地 Compose 网络内，通过 `macula.gateway.bff.local-http-token-host` 指定实际 IAM 服务名，例如 `macula-cloud-iam`，然后使用 `http://macula-cloud-iam:9010/oauth2/token`。该内部 HTTP Token 服务例外只用于回环 HTTP 浏览器入口。

开发模式的登录和会话 Cookie 单独命名，HTTPS 登记保留原有 Cookie。开发 Cookie 仅用于本机调试，保留 HttpOnly 和 SameSite。Gateway 仍校验同源、state 和写请求的 CSRF；浏览器通过同源入口访问业务路径。

生产环境限制 Redis 访问并保护 Redis 持久化数据与客户端秘密。入口访问日志应排除 Cookie、Authorization 和回调查询参数。BFF 默认关闭。停用时先停止从 SPA 入口向 Gateway 转发 BFF 请求，再设置 `macula.gateway.bff.enabled=false`。

## 依赖引入

```xml
<dependencies>
    <dependency>
        <groupId>org.springframework.cloud</groupId>
        <artifactId>spring-cloud-starter-gateway</artifactId>
    </dependency>

    <dependency>
        <groupId>org.springframework.cloud</groupId>
        <artifactId>spring-cloud-starter-loadbalancer</artifactId>
    </dependency>

    <dependency>
        <groupId>org.springframework.boot</groupId>
        <artifactId>spring-boot-starter-oauth2-resource-server</artifactId>
    </dependency>

    <dependency>
        <groupId>dev.macula.boot</groupId>
        <artifactId>macula-boot-starter-redis</artifactId>
    </dependency>

    <dependency>
        <groupId>dev.macula.boot</groupId>
        <artifactId>macula-boot-commons</artifactId>
    </dependency>

    <dependency>
        <groupId>com.nimbusds</groupId>
        <artifactId>oauth2-oidc-sdk</artifactId>
    </dependency>

    <dependency>
        <groupId>com.github.ben-manes.caffeine</groupId>
        <artifactId>caffeine</artifactId>
    </dependency>
</dependencies>
```

## 版权说明

- oauth2-oidc-sdk：https://github.com/hidglobal/oauth-2.0-sdk-with-openid-connect-extensions/blob/master/LICENSE.txt
- caffeine：https://github.com/ben-manes/caffeine/blob/master/LICENSE
- spring-cloud-gateway：https://github.com/spring-cloud/spring-cloud-gateway/blob/main/LICENSE.txt

## JWT 签名与请求缓存配置

网关在 `macula.gateway.jwt` 下支持 `key-store`（默认 `classpath:jwk/jose.jks`，file/classpath）、`key-store-type`（默认 JKS）、`key-store-password`、`key-alias`（默认 jose）、可选 `key-password`。默认加载保留原资源和密码约定；5.x 签名资源仍由应用提供，不在 Starter 新增私钥。生产应配置独立 RSA 私钥，使用公开内置材料存在身份伪造风险。显式资源、密码或别名错误时启动失败，不回退。

JWKSource 与 JwtEncoder 分别按类型退让，自定义编码器仍可依赖默认 source。密码不进入配置对象 toString 或加载异常。可通过对应 Spring 环境变量覆盖配置，真实凭据不写入仓库。

`macula.gateway.max-cached-body-size` 默认 10MB（10 MiB），必须为正且不超过 int 字节容量；保留原缓存分支、已有 Object 缓存短路、链构造与订阅时机，聚合超限返回标准 413。Opaque 身份缓存读取时检查 exp，TTL 使用剩余有效期，无 exp 时最多 5 分钟；阻塞 Redis 调度到 boundedElastic。密钥和请求/响应明文不再写日志。

派生 JWT 键只在原前缀后增加 `id:` / `u:`，保留 5.x 的租户 `a` 段，区分 JWT_ID 与主体名。旧未分类键不回读，按原 TTL 自然过期；撤销继续调用同一 buildKey。应用隔离沿用各网关独立缓存的部署方式；本次不迁移 6.x API Key 或 IAM 协议。
