/*
 * Copyright (c) 2026 Macula
 * macula.dev, China
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *    http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package dev.macula.boot.starter.cloud.gateway.bff;

import java.net.InetSocketAddress;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.proc.SecurityContext;
import cn.hutool.core.util.HexUtil;
import cn.hutool.crypto.SmUtil;
import cn.hutool.crypto.asymmetric.KeyType;
import cn.hutool.crypto.digest.DigestUtil;
import dev.macula.boot.starter.cloud.gateway.filter.ForwardedHeadersWebFilter;
import dev.macula.boot.starter.cloud.gateway.filter.ForwardedRequestHeadersFilter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.redisson.api.RedissonReactiveClient;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.reactive.function.server.RouterFunction;
import org.springframework.web.reactive.function.server.RouterFunctions;
import org.springframework.web.reactive.function.server.ServerResponse;
import org.springframework.web.server.WebFilter;

import static org.assertj.core.api.Assertions.assertThat;

import dev.macula.boot.constants.CacheConstants;
import dev.macula.boot.result.ApiResultCode;
import dev.macula.boot.starter.cloud.gateway.constants.GatewayConstants;
import dev.macula.boot.starter.cloud.gateway.crypto.CryptoService;
import tools.jackson.databind.json.JsonMapper;

/**
 * 使用两个真实 Gateway 实例和共享 Redis 验证 SPA 会话与原 API 流程。
 *
 * @author Macula
 * @since 6.1.0
 */
@EnabledIfEnvironmentVariable(named = "MACULA_BFF_REDIS_PORT", matches = "[0-9]+")
class BffGatewayIT {

    private static final String ORIGIN = "https://spa.example.test";
    private static final String HOST = "spa.example.test";
    private static final String LEGACY_ORIGIN = "https://legacy.example.test";
    private static final String SIBLING = "https://other.example.test";
    private static final String API = BffTestAuthorizationServer.USER_PATH;
    private static final String ORDER = BffTestAuthorizationServer.ORDER_PATH + "/订单";
    private static final String LOCAL_PATH = "/local-only";
    private static final String FIXTURE_PEER_OVERRIDE = "X-Bff-Fixture-Peer-Override";

    /** HTTP Origin 可完成登录、会话读取和带 CSRF 的登出，Cookie 属性与配置一致。 */
    @Test
    void configuredHttpOriginCompletesLoginAndLogout() throws Exception {
        String origin = "http://spa.example.test";
        try (var iam = new BffTestAuthorizationServer(0, "fixture-secret");
                var context = gateway(iam, "bff-http-" + UUID.randomUUID(), 0, origin, "fixture-secret")) {
            var client = web(context);
            var login = client.get().uri(BffProperties.LOGIN).header(HttpHeaders.HOST, HOST).exchange()
                    .expectStatus().isSeeOther().returnResult(Void.class);
            var loginCookie = login.getResponseCookies().getFirst("macula-bff-login");
            assertThat(loginCookie.isSecure()).isFalse();
            assertThat(loginCookie.isHttpOnly()).isTrue();
            URI callback = WebTestClient.bindToServer().build().get()
                    .uri(BffTestAuthorizationServer.fixtureUri(login.getResponseHeaders().getLocation()))
                    .exchange().expectStatus().isFound().returnResult(Void.class).getResponseHeaders().getLocation();
            assertThat(callback.toString()).startsWith(origin + BffProperties.CALLBACK);
            var completed = client.get().uri(callback.getRawPath() + "?" + callback.getRawQuery())
                    .header(HttpHeaders.HOST, HOST).cookie(loginCookie.getName(), loginCookie.getValue())
                    .exchange().expectStatus().isSeeOther().expectHeader().location(origin + "/").returnResult(Void.class);
            var session = completed.getResponseCookies().getFirst("macula-bff");
            assertThat(session.isSecure()).isFalse();
            assertThat(session.isHttpOnly()).isTrue();
            var current = client.get().uri(BffProperties.SESSION).header(HttpHeaders.HOST, HOST)
                    .cookie(session.getName(), session.getValue()).exchange().expectStatus().isOk()
                    .expectBody(Map.class).returnResult().getResponseBody();
            client.post().uri(BffProperties.LOGOUT).header(HttpHeaders.HOST, HOST).header(HttpHeaders.ORIGIN, origin)
                    .cookie(session.getName(), session.getValue()).exchange().expectStatus().isForbidden();
            var logout = client.post().uri(BffProperties.LOGOUT).header(HttpHeaders.HOST, HOST)
                    .header(HttpHeaders.ORIGIN, origin).header(BffProperties.CSRF_HEADER, current.get("csrf").toString())
                    .cookie(session.getName(), session.getValue()).exchange().expectStatus().isNoContent().returnResult(Void.class);
            assertThat(logout.getResponseCookies().getFirst(session.getName()).getMaxAge()).isZero();
            assertThat(logout.getResponseCookies().getFirst(session.getName()).isSecure()).isFalse();
        }
    }

    /** 登录事务和刷新在两副本间共享，补验后沿原路由转发内部 JWT。 */
    @Test
    void sameOriginLoginAndProxyAcrossTwoGatewayReplicas() throws Exception {
        String application = "bff-it-" + UUID.randomUUID();
        try (var iam = new BffTestAuthorizationServer(0, "fixture-secret");
                var first = gateway(iam, application, 0, ORIGIN, "fixture-secret");
                var second = gateway(iam, application, 0, ORIGIN, "fixture-secret")) {
            var a = web(first);
            var b = web(second);
            a.get().uri(API).header(HttpHeaders.HOST, HOST).exchange().expectStatus().isUnauthorized();
            a.options().uri(BffProperties.SESSION).header(HttpHeaders.HOST, HOST)
                    .header(HttpHeaders.ORIGIN, SIBLING).header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "GET")
                    .exchange().expectStatus().isForbidden().expectHeader().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN);
            var login = a.get().uri(BffProperties.LOGIN).header(HttpHeaders.HOST, HOST).exchange()
                    .expectStatus().isSeeOther().returnResult(Void.class);
            var loginCookie = login.getResponseCookies().getFirst(BffProperties.LOGIN_COOKIE);
            assertThat(loginCookie.getSameSite()).isEqualTo("Lax");
            URI authorize = login.getResponseHeaders().getLocation();
            URI callback = WebTestClient.bindToServer().build().get().uri(BffTestAuthorizationServer.fixtureUri(authorize))
                    .exchange().expectStatus().isFound()
                    .returnResult(Void.class).getResponseHeaders().getLocation();
            var completed = b.get().uri(callback.getRawPath() + "?" + callback.getRawQuery())
                    .header(HttpHeaders.HOST, HOST).header("Sec-Fetch-Site", "cross-site")
                    .cookie(loginCookie.getName(), loginCookie.getValue()).exchange().expectStatus().isSeeOther()
                    .expectHeader().location(ORIGIN + "/").returnResult(Void.class);
            var session = completed.getResponseCookies().getFirst(BffProperties.SESSION_COOKIE);
            assertThat(session.isSecure()).isTrue();
            assertThat(session.isHttpOnly()).isTrue();
            assertThat(session.getSameSite()).isEqualTo("Strict");
            b.get().uri(callback.getRawPath() + "?" + callback.getRawQuery()).header(HttpHeaders.HOST, HOST)
                    .cookie(loginCookie.getName(), loginCookie.getValue()).exchange().expectStatus().isUnauthorized();

            var one = CompletableFuture.supplyAsync(() -> currentSession(a, session.getValue()));
            var two = CompletableFuture.supplyAsync(() -> currentSession(b, session.getValue()));
            String csrf = (String) one.join().get("csrf");
            assertThat(two.join()).containsEntry("csrf", csrf);
            assertThat(iam.refreshCount()).isOne();
            assertThat(one.join()).containsEntry("user", BffTestAuthorizationServer.USER)
                    .doesNotContainValue(iam.latestAccessToken());

            a.post().uri(API).header(HttpHeaders.HOST, HOST).cookie(session.getName(), session.getValue())
                    .exchange().expectStatus().isForbidden();
            a.get().uri(API).header(HttpHeaders.HOST, HOST).cookie(session.getName(), session.getValue())
                    .exchange().expectStatus().isForbidden().expectBody().jsonPath("$.data.mfa_token")
                    .isEqualTo(BffTestAuthorizationServer.CHALLENGE);
            a.get().uri(API).header(HttpHeaders.HOST, HOST).cookie(session.getName(), session.getValue())
                    .headers(BffGatewayIT::mfa).exchange().expectStatus().isOk().expectBody()
                    .jsonPath("$.tenantId").isEqualTo(73).jsonPath("$.user").isEqualTo(BffTestAuthorizationServer.USER)
                    .jsonPath("$.cookieForwarded").isEqualTo(false).jsonPath("$.proofForwarded").isEqualTo(false);
            a.post().uri(API).header(HttpHeaders.HOST, HOST).header(HttpHeaders.ORIGIN, ORIGIN)
                    .header(BffProperties.CSRF_HEADER, csrf).cookie(session.getName(), session.getValue())
                    .headers(BffGatewayIT::mfa).exchange().expectStatus().isOk()
                    .expectHeader().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN);
            a.get().uri(ORDER).header(HttpHeaders.HOST, HOST).header(HttpHeaders.ORIGIN, ORIGIN)
                    .cookie(session.getName(), session.getValue())
                    .exchange().expectStatus().isOk().expectBody().jsonPath("$.tenantId").isEqualTo(73);
            a.get().uri(BffTestAuthorizationServer.ORDER_PATH + "/ungranted").header(HttpHeaders.HOST, HOST)
                    .cookie(session.getName(), session.getValue()).exchange().expectStatus().isUnauthorized()
                    .expectBody().jsonPath("$.code").isEqualTo(ApiResultCode.ACCESS_UNAUTHORIZED.getCode());
            a.get().uri(LOCAL_PATH).header(HttpHeaders.HOST, HOST).cookie(session.getName(), session.getValue())
                    .exchange().expectStatus().isNotFound();
            a.get().uri("/oauth2/jwks").header(HttpHeaders.HOST, HOST)
                    .cookie(session.getName(), session.getValue()).exchange().expectStatus().isNotFound();
            a.get().uri(BffTestAuthorizationServer.PLAIN_PATH).header(HttpHeaders.HOST, HOST)
                    .header("X-Forwarded-For", "203.0.113.5")
                    .header("X-Forwarded-Proto", "https").header("X-Forwarded-Host", HOST)
                    .header("X-Forwarded-Prefix", "/api")
                    .header("Forwarded", "for=192.0.2.66;host=untrusted.example.test")
                    .header(FIXTURE_PEER_OVERRIDE, "fixture")
                    .cookie(session.getName(), session.getValue()).exchange().expectStatus().isOk()
                    .expectBody().jsonPath("$.user").isEqualTo(BffTestAuthorizationServer.USER)
                    .jsonPath("$.clientIp[0]").isEqualTo("203.0.113.5")
                    .jsonPath("$.forwardedHost[0]").isEqualTo(HOST)
                    .jsonPath("$.forwardedProto[0]").isEqualTo("https")
                    .jsonPath("$.forwardedPrefix[0]").isEqualTo("/api")
                    .jsonPath("$.forwardedPresent").isEqualTo(false);
            a.get().uri(BffTestAuthorizationServer.PLAIN_PATH).header(HttpHeaders.HOST, "api.example.test:8443")
                    .header("X-Forwarded-For", "203.0.113.5")
                    .header("X-Forwarded-Proto", "https").header("X-Forwarded-Host", "api.example.test:8443")
                    .header("X-Forwarded-Port", "8443")
                    .headers(headers -> headers.setBearerAuth(iam.latestAccessToken()))
                    .exchange().expectStatus().isOk().expectBody()
                    .jsonPath("$.clientIp[0]").isEqualTo("203.0.113.5")
                    .jsonPath("$.forwardedPort[0]").isEqualTo("8443");
            b.get().uri(BffTestAuthorizationServer.PLAIN_PATH).header(HttpHeaders.HOST, "api.example.test")
                    .headers(headers -> headers.setBearerAuth(iam.latestAccessToken()))
                    .exchange().expectStatus().isOk().expectBody().jsonPath("$.user").isEqualTo(BffTestAuthorizationServer.USER);
            requireEncryptedAndSignedApi(a, session.getValue());

            b.get().uri(API).header(HttpHeaders.HOST, "api.example.test")
                    .header(HttpHeaders.ORIGIN, LEGACY_ORIGIN).headers(headers -> {
                        headers.setBearerAuth(iam.latestAccessToken());
                        mfa(headers);
                    }).exchange().expectStatus().isOk().expectHeader().valueEquals(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN,
                            LEGACY_ORIGIN).expectBody().jsonPath("$.tenantId").isEqualTo(73);

            var firstRepository = first.getBean(RedisBffSessionRepository.class);
            var secondRepository = second.getBean(RedisBffSessionRepository.class);
            String failedSessionId = BffSessionService.secret();
            long expiry = Instant.now().plusSeconds(45).toEpochMilli();
            var failedSession = new RedisBffSessionRepository.Session(BffTestAuthorizationServer.UNAVAILABLE_TOKEN,
                    null, expiry, expiry, BffSessionService.secret());
            assertThat(firstRepository.create(failedSessionId, failedSession, Duration.ofSeconds(45)).block()).isTrue();
            a.get().uri(BffProperties.SESSION).header(HttpHeaders.HOST, HOST)
                    .cookie(BffProperties.SESSION_COOKIE, failedSessionId).exchange().expectStatus().isEqualTo(503);
            firstRepository.logout(failedSessionId).block();
            var current = firstRepository.read(session.getValue()).block();
            var settings = first.getBean(BffProperties.class);
            var redis = first.getBean(RedissonReactiveClient.class);
            var otherOrigin = new BffProperties(true, URI.create(SIBLING), settings.oauth(), null, null);
            var oauth = settings.oauth();
            var otherClient = new BffProperties(true, settings.origin(), new BffProperties.OAuth("other-client",
                    oauth.clientSecret(), oauth.authorizationUri(), oauth.tokenUri(), oauth.scopes()), null, null);
            assertThat(new RedisBffSessionRepository(redis, otherOrigin).read(session.getValue()).block()).isNull();
            assertThat(new RedisBffSessionRepository(redis, otherClient).read(session.getValue()).block()).isNull();
            String staleOwner = BffSessionService.secret();
            assertThat(firstRepository.claim(session.getValue(), current, staleOwner, Duration.ofSeconds(3)).block()).isTrue();
            b.post().uri(BffProperties.LOGOUT).header(HttpHeaders.HOST, HOST).header(BffProperties.CSRF_HEADER, csrf)
                    .cookie(session.getName(), session.getValue()).exchange().expectStatus().isNoContent();
            assertThat(secondRepository.finish(session.getValue(), current, staleOwner, current.session(),
                    Duration.ofMinutes(1)).block()).isFalse();
            a.get().uri(BffProperties.SESSION).header(HttpHeaders.HOST, HOST).cookie(session.getName(), session.getValue())
                    .exchange().expectStatus().isUnauthorized();
        }
    }

    /** 使用实际同源元数据、SM2 包装和 SHA256 签名通过启用强制保护的路由。 */
    private void requireEncryptedAndSignedApi(WebTestClient client, String session) {
        var mapper = JsonMapper.builder().build();
        byte[] metadata = client.get().uri(GatewayConstants.PROTECT_KEY_ENDPOINT).header(HttpHeaders.HOST, HOST)
                .header(HttpHeaders.ORIGIN, ORIGIN).exchange().expectStatus().isOk().expectBody().returnResult().getResponseBody();
        String publicKey = mapper.readTree(metadata).path("data").asString();
        String path = BffTestAuthorizationServer.SECURE_PATH;
        client.get().uri(GatewayConstants.PROTECT_URLS_ENDPOINT).header(HttpHeaders.HOST, HOST).exchange()
                .expectStatus().isOk().expectBody().jsonPath("$.code")
                .isEqualTo(ApiResultCode.API_CRYPTO_KEY_NOT_EXIST.getCode());
        String metadataKey = UUID.randomUUID().toString().replace("-", "");
        var sm2 = SmUtil.sm2(null, HexUtil.decodeHex(publicKey));
        String wrappedMetadataKey = sm2.encryptHex(metadataKey, KeyType.PublicKey);
        byte[] encryptedMetadata = client.get().uri(GatewayConstants.PROTECT_URLS_ENDPOINT).header(HttpHeaders.HOST, HOST)
                .header(HttpHeaders.ORIGIN, ORIGIN).header(GatewayConstants.SM4_KEY, wrappedMetadataKey)
                .header(GatewayConstants.SYM_ALG, "SM4").exchange()
                .expectStatus().isOk().expectHeader().valueEquals(HttpHeaders.CACHE_CONTROL, "no-store")
                .expectBody().returnResult().getResponseBody();
        String cipher = mapper.readTree(encryptedMetadata).path("data").asString();
        var urls = mapper.readTree(SmUtil.sm4(HexUtil.decodeHex(metadataKey)).decryptStr(cipher));
        assertThat(urls.path("crypto").get(0).asString()).isEqualTo(path);
        assertThat(urls.path("sign").get(0).asString()).isEqualTo(path);
        assertThat(urls.has("sensitive")).isFalse();
        client.post().uri(GatewayConstants.PROTECT_KEY_ENDPOINT).header(HttpHeaders.HOST, HOST).exchange()
                .expectStatus().isNotFound();
        client.get().uri(path).header(HttpHeaders.HOST, HOST).cookie(BffProperties.SESSION_COOKIE, session)
                .exchange().expectBody().jsonPath("$.code").isEqualTo(ApiResultCode.API_SIGN_PARAMS_NOT_EXIST.getCode());
        String key = UUID.randomUUID().toString().replace("-", "");
        String wrappedKey = sm2.encryptHex(key, KeyType.PublicKey);
        String timestamp = Long.toString(System.currentTimeMillis());
        String nonce = UUID.randomUUID().toString();
        String signature = DigestUtil.sha256Hex(path + key + timestamp + nonce);
        byte[] response = client.get().uri(path).header(HttpHeaders.HOST, HOST)
                .cookie(BffProperties.SESSION_COOKIE, session).header(GatewayConstants.SM4_KEY, wrappedKey)
                .header(GatewayConstants.SYM_ALG, "SM4").header(GatewayConstants.SIGNATURE_NAME, signature)
                .header(GatewayConstants.TIMESTAMP_NAME, timestamp).header(GatewayConstants.NONCE_NAME, nonce)
                .exchange().expectStatus().isOk().expectBody().returnResult().getResponseBody();
        String encrypted = mapper.readTree(response).path("data").asString();
        assertThat(mapper.readTree(SmUtil.sm4(HexUtil.decodeHex(key)).decryptStr(encrypted)).path("user").asString())
                .isEqualTo(BffTestAuthorizationServer.USER);
    }

    /** 获取指定网关实例的当前浏览器会话。 */
    @SuppressWarnings("unchecked")
    private Map<String, Object> currentSession(WebTestClient client, String session) {
        return client.get().uri(BffProperties.SESSION).header(HttpHeaders.HOST, HOST)
                .cookie(BffProperties.SESSION_COOKIE, session).exchange().expectStatus().isOk()
                .expectBody(Map.class).returnResult().getResponseBody();
    }

    /** 写入共享敏感请求补验头。 */
    private static void mfa(HttpHeaders headers) {
        headers.set("X-Macula-Mfa-Token", BffTestAuthorizationServer.CHALLENGE);
        headers.set("X-Macula-Mfa-Factor", "TOTP");
        headers.set("X-Macula-Mfa-Code", BffTestAuthorizationServer.MFA_CODE);
    }

    /** 启动真实 Gateway 测试应用，并为当前应用登记 URL 角色。 */
    @SuppressWarnings("unchecked")
    static ConfigurableApplicationContext gateway(BffTestAuthorizationServer iam, String app, int port,
            String origin, String secret, String... additionalOptions) {
        String redisPort = System.getenv("MACULA_BFF_REDIS_PORT");
        var options = Stream.of(
                "--server.port=" + port, "--server.address=127.0.0.1", "--server.forward-headers-strategy=none",
                "--spring.application.name=" + app, "--spring.cloud.discovery.enabled=false",
                "--spring.data.redis.port=" + redisPort, "--spring.data.redis.host=127.0.0.1",
                "--spring.security.oauth2.resourceserver.opaquetoken.client-id=" + BffTestAuthorizationServer.CLIENT,
                "--spring.security.oauth2.resourceserver.opaquetoken.client-secret=" + secret,
                "--spring.security.oauth2.resourceserver.opaquetoken.introspection-uri=" + iam.origin() + "/oauth2/introspect",
                "--macula.gateway.bff.enabled=true",
                "--macula.gateway.bff.origin=" + origin,
                "--macula.gateway.bff.oauth.client-id=" + BffTestAuthorizationServer.CLIENT,
                "--macula.gateway.bff.oauth.client-secret=" + secret,
                "--macula.gateway.bff.oauth.authorization-uri=" + iam.authorizationUri(),
                "--macula.gateway.bff.oauth.token-uri=" + iam.tokenUri(),
                "--macula.gateway.protect-urls.sensitive[fixture][0]=" + API,
                "--macula.gateway.security.ignore-urls[0]=" + BffTestAuthorizationServer.PLAIN_PATH,
                "--macula.gateway.force-crypto=true",
                "--macula.gateway.protect-urls.force-crypto=true",
                "--macula.gateway.protect-urls.crypto[0]=" + BffTestAuthorizationServer.SECURE_PATH,
                "--macula.gateway.protect-urls.sign[0]=" + BffTestAuthorizationServer.SECURE_PATH,
                "--spring.cloud.gateway.server.webflux.routes[0].id=fixture",
                "--spring.cloud.gateway.server.webflux.routes[0].uri=" + iam.origin(),
                "--spring.cloud.gateway.server.webflux.routes[0].predicates[0]=Path=" + API,
                "--spring.cloud.gateway.server.webflux.routes[1].id=fixture-orders",
                "--spring.cloud.gateway.server.webflux.routes[1].uri=" + iam.origin(),
                "--spring.cloud.gateway.server.webflux.routes[1].predicates[0]=Path=" + BffTestAuthorizationServer.ORDER_PATH + "/**",
                "--spring.cloud.gateway.server.webflux.routes[2].id=fixture-plain",
                "--spring.cloud.gateway.server.webflux.routes[2].uri=" + iam.origin(),
                "--spring.cloud.gateway.server.webflux.routes[2].predicates[0]=Path=" + BffTestAuthorizationServer.PLAIN_PATH,
                "--spring.cloud.gateway.server.webflux.routes[3].id=fixture-secure",
                "--spring.cloud.gateway.server.webflux.routes[3].uri=" + iam.origin(),
                "--spring.cloud.gateway.server.webflux.routes[3].predicates[0]=Path=" + BffTestAuthorizationServer.SECURE_PATH,
                "--spring.cloud.gateway.server.webflux.globalcors.cors-configurations.[/**].allowed-origins=" + LEGACY_ORIGIN,
                "--spring.cloud.gateway.server.webflux.globalcors.cors-configurations.[/**].allowed-methods=*",
                "--spring.cloud.gateway.server.webflux.globalcors.cors-configurations.[/**].allowed-headers=*",
                "--spring.cloud.gateway.server.webflux.globalcors.cors-configurations.[/**].allow-credentials=true");
        var context = new SpringApplicationBuilder(Gateway.class, ForwardedHeadersWebFilter.class,
                ForwardedRequestHeadersFilter.class).web(WebApplicationType.REACTIVE)
                .run(Stream.concat(options, Stream.of(additionalOptions)).toArray(String[]::new));
        var redis = (RedisTemplate<String, Object>) context.getBean("sysRedisTemplate");
        for (String rule : List.of(HttpMethod.GET + ":" + API, HttpMethod.POST + ":" + API,
                HttpMethod.GET + ":" + ORDER, HttpMethod.GET + ":" + LOCAL_PATH,
                HttpMethod.GET + ":" + BffTestAuthorizationServer.SECURE_PATH)) {
            String key = app + ":" + rule;
            redis.opsForHash().put(CacheConstants.SECURITY_URL_PERM_ROLES_KEY, key, List.of(BffTestAuthorizationServer.ROLE));
            context.addApplicationListener(event -> {
                if (event instanceof org.springframework.context.event.ContextClosedEvent) {
                    redis.opsForHash().delete(CacheConstants.SECURITY_URL_PERM_ROLES_KEY, key);
                }
            });
        }
        return context;
    }

    /** 连接启动在本机端口上的 Gateway。 */
    private WebTestClient web(ConfigurableApplicationContext context) {
        int port = ((WebServerApplicationContext) context).getWebServer().getPort();
        return WebTestClient.bindToServer().baseUrl("http://127.0.0.1:" + port).responseTimeout(Duration.ofSeconds(20)).build();
    }

    /**
     * 真实 Gateway 自动配置所需的最小测试应用。
     * @since 6.1.0
     */
    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    static class Gateway {
        /** 使用仅在本次测试进程中存在的签名密钥，避免依赖本机或部署环境的密钥库。 */
        @Bean
        JWKSource<SecurityContext> fixtureSigningKeys() throws JOSEException {
            return new ImmutableJWKSet<>(new JWKSet(new RSAKeyGenerator(2048).keyID("fixture").generate()));
        }

        /** 安装和生产保护配置端点及过滤器一致的测试加解密服务。 */
        @Bean
        CryptoService fixtureCryptoService() {
            var sm2 = SmUtil.sm2();
            return new CryptoService() {
                /** 返回用于测试客户端包装密钥的 SM2 公钥。 */
                @Override
                public String getSm2PublicKey() {
                    return HexUtil.encodeHexStr(sm2.getQ(false));
                }

                /** 用测试私钥解开 SM4 密钥。 */
                @Override
                public String decryptSm4Key(String key) {
                    return sm2.decryptStr(key, KeyType.PrivateKey);
                }

                /** 用测试 SM4 密钥加密响应。 */
                @Override
                public String encrypt(String plainText, String sm4Key) {
                    return SmUtil.sm4(HexUtil.decodeHex(sm4Key)).encryptBase64(plainText);
                }

                /** 用测试 SM4 密钥解密请求。 */
                @Override
                public String decrypt(String secretText, String sm4Key) {
                    return SmUtil.sm4(HexUtil.decodeHex(sm4Key)).decryptStr(secretText);
                }
            };
        }

        /** 模拟请求包装修改可见对端，验证 IP 发布仍使用真实连接。 */
        @Bean
        @Order(Ordered.HIGHEST_PRECEDENCE + 4)
        WebFilter fixturePeerOverride() {
            return (exchange, chain) -> {
                if (!exchange.getRequest().getHeaders().containsHeader(FIXTURE_PEER_OVERRIDE)) {
                    return chain.filter(exchange);
                }
                var request = exchange.getRequest().mutate().remoteAddress(new InetSocketAddress("192.0.2.88", 443)).build();
                return chain.filter(exchange.mutate().request(request).build());
            };
        }

        /** 为 BFF 无路由匹配时的本地处理器隔离测试提供真实端点。 */
        @Bean
        RouterFunction<ServerResponse> localOnlyRoute() {
            return RouterFunctions.route().GET(LOCAL_PATH, request -> ServerResponse.ok().bodyValue("local")).build();
        }

        /** 测试使用同一个专用 Redis 实例承载系统规则和网关数据。 */
        @Bean("sysRedisTemplate")
        RedisTemplate<String, Object> systemRedis(RedisTemplate<String, Object> redisTemplate) {
            return redisTemplate;
        }
    }
}
