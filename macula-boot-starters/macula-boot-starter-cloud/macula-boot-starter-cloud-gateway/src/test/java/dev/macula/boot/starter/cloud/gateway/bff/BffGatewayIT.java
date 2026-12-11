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

import cn.hutool.core.util.HexUtil;
import cn.hutool.crypto.SmUtil;
import cn.hutool.crypto.asymmetric.KeyType;
import cn.hutool.crypto.asymmetric.SM2;
import cn.hutool.crypto.digest.DigestUtil;
import cn.hutool.json.JSONUtil;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import dev.macula.boot.constants.CacheConstants;
import dev.macula.boot.constants.SecurityConstants;
import dev.macula.boot.starter.cloud.gateway.constants.GatewayConstants;
import dev.macula.boot.starter.cloud.gateway.crypto.CryptoService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.test.web.reactive.server.EntityExchangeResult;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.util.StreamUtils;
import org.springframework.web.util.UriComponentsBuilder;
import org.springframework.web.util.UriUtils;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 通过 5.x 实际 Gateway 安全链和 Redis 验证 BFF 会话及加密元数据。
 * @author Macula
 * @since 5.0.27
 */
@EnabledIfEnvironmentVariable(named = "MACULA_BFF_REDIS_PORT", matches = "[0-9]+")
class BffGatewayIT {
    private static final String FIRST = "admin.example.test";
    private static final String SECOND = "portal.example.test";
    private static final String API = "/fixture/orders";
    private static final String SECURE = "/fixture/secure";
    private static final String SM4_KEY = "0123456789abcdef0123456789abcdef";
    private static final String DENIED = "/fixture/denied";
    private static final String IGNORED = "/fixture/ignored";

    @TempDir
    Path temporary;

    /** 验证单入口绑定、PKCE、Redis 会话续期、URL 角色决策及保护清单协议。 */
    @Test
    void singleSpaPreservesGatewayAuthorizationAndMetadata() throws Exception {
        try (Fixture iam = new Fixture(); ConfigurableApplicationContext first = gateway(iam, false);
                ConfigurableApplicationContext second = gateway(iam, false)) {
            WebTestClient a = client(first);
            WebTestClient b = client(second);
            a.get().uri(BffProperties.SESSION).header(HttpHeaders.HOST, FIRST).exchange()
                    .expectStatus().isUnauthorized();
            ResponseCookie session = login(a, b, iam, FIRST, BffProperties.LOGIN_COOKIE, BffProperties.SESSION_COOKIE);
            assertThat(session.isHttpOnly()).isTrue();
            assertThat(session.isSecure()).isTrue();
            assertThat(session.getSameSite()).isEqualTo("Strict");
            String wrapped = encryptedMetadata(a);

            String csrf = currentSession(b, FIRST, session);
            sendsEncryptedBusinessResponse(a, session, wrapped);
            assertThat(iam.refreshes.get()).isEqualTo(1);
            a.get().uri(API).header(HttpHeaders.HOST, FIRST).cookie(session.getName(), session.getValue())
                    .exchange().expectStatus().isOk().expectBody().jsonPath("$.user").isEqualTo("fixture-user");
            a.get().uri(DENIED).header(HttpHeaders.HOST, FIRST).cookie(session.getName(), session.getValue())
                    .exchange().expectStatus().isUnauthorized().expectBody().jsonPath("$.code").exists();
            a.get().uri(IGNORED).header(HttpHeaders.HOST, FIRST).exchange().expectStatus().isUnauthorized();
            a.get().uri(IGNORED).header(HttpHeaders.HOST, FIRST).cookie(session.getName(), session.getValue())
                    .exchange().expectStatus().isOk().expectBody().jsonPath("$.user").isEqualTo("fixture-user");
            a.post().uri(IGNORED).header(HttpHeaders.HOST, FIRST).cookie(session.getName(), session.getValue())
                    .exchange().expectStatus().isForbidden();
            a.get().uri(API).header(HttpHeaders.HOST, "api.example.test").headers(h -> h.setBearerAuth("access"))
                    .exchange().expectStatus().isOk();
            a.post().uri(API).header(HttpHeaders.HOST, FIRST).cookie(session.getName(), session.getValue())
                    .exchange().expectStatus().isForbidden();
            a.post().uri(API).header(HttpHeaders.HOST, FIRST).header(HttpHeaders.ORIGIN, "https://" + FIRST)
                    .header(BffProperties.CSRF_HEADER, csrf).cookie(session.getName(), session.getValue())
                    .exchange().expectStatus().isOk();
            a.get().uri("/gateway/protect/urls").header(HttpHeaders.HOST, FIRST)
                    .header(HttpHeaders.ORIGIN, "https://foreign.example.test").header("sm4-key", wrapped)
                    .header("sym-alg", "SM4").exchange().expectStatus().isForbidden();
            b.post().uri(BffProperties.LOGOUT).header(HttpHeaders.HOST, FIRST).header(BffProperties.CSRF_HEADER, csrf)
                    .cookie(session.getName(), session.getValue()).exchange().expectStatus().isNoContent();
            a.get().uri(BffProperties.SESSION).header(HttpHeaders.HOST, FIRST).cookie(session.getName(), session.getValue())
                    .exchange().expectStatus().isUnauthorized();
        }
    }

    /** 验证同一网关分别处理两个 SPA 的固定回调和 Redis 命名空间。 */
    @Test
    void multiSpaKeepsSessionsAndCallbacksSeparate() throws Exception {
        try (Fixture iam = new Fixture(); ConfigurableApplicationContext gateway = gateway(iam, true)) {
            WebTestClient web = client(gateway);
            ResponseCookie first = login(web, web, iam, FIRST, "__Host-macula-bff-admin-login",
                    "__Host-macula-bff-admin-session");
            ResponseCookie second = login(web, web, iam, SECOND, "__Host-macula-bff-portal-login",
                    "__Host-macula-bff-portal-session");
            String firstCsrf = currentSession(web, FIRST, first);
            String secondCsrf = currentSession(web, SECOND, second);
            assertThat(firstCsrf).isNotEqualTo(secondCsrf);
            web.get().uri(BffProperties.SESSION).header(HttpHeaders.HOST, SECOND)
                    .cookie(second.getName(), first.getValue()).exchange().expectStatus().isUnauthorized();
            web.post().uri(BffProperties.LOGOUT).header(HttpHeaders.HOST, FIRST).header(BffProperties.CSRF_HEADER, firstCsrf)
                    .cookie(first.getName(), first.getValue()).exchange().expectStatus().isNoContent();
            assertThat(currentSession(web, SECOND, second)).isEqualTo(secondCsrf);
            web.get().uri(BffProperties.SESSION).header(HttpHeaders.HOST, "unregistered.example.test")
                    .header("X-Forwarded-Host", FIRST).exchange().expectStatus().isNotFound();
        }
    }

    /** 走浏览器可见的授权跳转，回调可以由另一 Gateway 实例处理。 */
    private ResponseCookie login(WebTestClient start, WebTestClient finish, Fixture iam, String host,
            String loginName, String sessionName) {
        EntityExchangeResult<byte[]> redirect = start.get().uri(BffProperties.LOGIN).header(HttpHeaders.HOST, host)
                .exchange().expectStatus().isSeeOther().expectBody().returnResult();
        URI authorization = redirect.getResponseHeaders().getLocation();
        Map<String, String> query = UriComponentsBuilder.fromUri(authorization).build().getQueryParams().toSingleValueMap();
        assertThat(query.get("code_challenge_method")).isEqualTo("S256");
        iam.challenge.set(query.get("code_challenge"));
        String callback = UriUtils.decode(query.get("redirect_uri"), StandardCharsets.UTF_8);
        assertThat(callback).isEqualTo("https://" + host + BffProperties.CALLBACK);

        ResponseCookie cookie = redirect.getResponseCookies().getFirst(loginName);
        assertThat(cookie).isNotNull();
        EntityExchangeResult<byte[]> result = finish.get().uri(BffProperties.CALLBACK
                + "?code=fixture-code&state=" + query.get("state")).header(HttpHeaders.HOST, host)
                .cookie(loginName, cookie.getValue()).exchange().expectStatus().isSeeOther()
                .expectHeader().location("https://" + host + "/").expectBody().returnResult();
        ResponseCookie session = result.getResponseCookies().getFirst(sessionName);
        assertThat(session).isNotNull();
        return session;
    }

    /** SPA 只收到用户及 CSRF 值。 */
    private String currentSession(WebTestClient web, String host, ResponseCookie cookie) {
        byte[] body = web.get().uri(BffProperties.SESSION).header(HttpHeaders.HOST, host)
                .cookie(cookie.getName(), cookie.getValue()).exchange().expectStatus().isOk()
                .expectBody().jsonPath("$.user").isEqualTo("fixture-user").jsonPath("$.access_token").doesNotExist()
                .returnResult().getResponseBody();
        return JSONUtil.parseObj(new String(body, StandardCharsets.UTF_8)).getStr("csrf");
    }

    /** 验证真实 SM2 封装和 SM4 解密后的 URL 清单。 */
    private String encryptedMetadata(WebTestClient web) {
        web.get().uri("/gateway/protect/urls").header(HttpHeaders.HOST, FIRST).exchange()
                .expectStatus().isOk().expectBody().jsonPath("$.code").isEqualTo("B0402");
        byte[] body = web.get().uri("/gateway/protect/key").header(HttpHeaders.HOST, FIRST).exchange()
                .expectStatus().isOk().expectBody().returnResult().getResponseBody();
        String key = JSONUtil.parseObj(new String(body, StandardCharsets.UTF_8)).getStr("data");
        String clear = SM4_KEY;
        String wrapped = SmUtil.sm2(null, HexUtil.decodeHex(key)).encryptHex(clear, KeyType.PublicKey);
        byte[] encrypted = web.get().uri("/gateway/protect/urls").header(HttpHeaders.HOST, FIRST)
                .header(HttpHeaders.ORIGIN, "https://" + FIRST).header("sm4-key", wrapped).header("sym-alg", "SM4")
                .exchange().expectStatus().isOk().expectHeader().valueEquals(HttpHeaders.CACHE_CONTROL, "no-store")
                .expectBody().returnResult().getResponseBody();
        String ciphertext = JSONUtil.parseObj(new String(encrypted, StandardCharsets.UTF_8)).getStr("data");
        String urls = SmUtil.sm4(HexUtil.decodeHex(clear)).decryptStr(ciphertext);
        assertThat(JSONUtil.parseObj(urls).getJSONArray("crypto")).containsExactly(SECURE);
        return wrapped;
    }

    /** 用清单协商的密钥完成真实业务请求签名及响应解密。 */
    private void sendsEncryptedBusinessResponse(WebTestClient web, ResponseCookie session, String wrapped) {
        String timestamp = Long.toString(System.currentTimeMillis());
        String nonce = UUID.randomUUID().toString();
        String signature = DigestUtil.sha256Hex(SECURE + SM4_KEY + timestamp + nonce);
        byte[] response = web.get().uri(SECURE).header(HttpHeaders.HOST, FIRST)
                .cookie(session.getName(), session.getValue()).header(GatewayConstants.SM4_KEY, wrapped)
                .header(GatewayConstants.SYM_ALG, "SM4").header(GatewayConstants.SIGNATURE_NAME, signature)
                .header(GatewayConstants.TIMESTAMP_NAME, timestamp).header(GatewayConstants.NONCE_NAME, nonce)
                .exchange().expectStatus().isOk().expectBody().returnResult().getResponseBody();
        String ciphertext = JSONUtil.parseObj(new String(response, StandardCharsets.UTF_8)).getStr("data");
        String plain = SmUtil.sm4(HexUtil.decodeHex(SM4_KEY)).decryptStr(ciphertext);
        assertThat(JSONUtil.parseObj(plain).getStr("user")).isEqualTo("fixture-user");
    }

    /** 启动完整 WebFlux Gateway，配置独立 Redis、实际路由和临时 JWT 私钥。 */
    @SuppressWarnings("unchecked")
    private ConfigurableApplicationContext gateway(Fixture iam, boolean multi) throws Exception {
        String app = "bff-test-" + UUID.randomUUID();
        Path store = temporary.resolve("signing.jks");
        if (!store.toFile().exists()) {
            String executable = Paths.get(System.getProperty("java.home"), "bin", "keytool").toString();
            Process keytool = new ProcessBuilder(executable, "-genkeypair", "-alias", "jose", "-keyalg", "RSA",
                    "-dname", "CN=Gateway-Test", "-validity", "1", "-storetype", "JKS", "-keystore",
                    store.toString(), "-storepass", "fixture-password", "-keypass", "fixture-password")
                    .redirectErrorStream(true).start();
            assertThat(keytool.waitFor(20, TimeUnit.SECONDS)).isTrue();
            assertThat(keytool.exitValue()).isZero();
        }
        List<String> options = new ArrayList<>(Arrays.asList(
                "--spring.config.name=bff-test", "--server.port=0", "--server.address=127.0.0.1",
                "--spring.application.name=" + app, "--spring.cloud.discovery.enabled=false",
                "--spring.redis.host=127.0.0.1", "--spring.redis.port=" + System.getenv("MACULA_BFF_REDIS_PORT"),
                "--spring.security.oauth2.resourceserver.opaquetoken.client-id=fixture",
                "--spring.security.oauth2.resourceserver.opaquetoken.client-secret=fixture-password",
                "--spring.security.oauth2.resourceserver.opaquetoken.introspection-uri=" + iam.origin() + "/introspect",
                "--macula.gateway.jwt.key-store=" + store.toUri(), "--macula.gateway.jwt.key-store-password=fixture-password",
                "--macula.gateway.security.ignore-urls[0]=" + IGNORED,
                "--macula.gateway.bff.enabled=true", "--macula.gateway.protect-urls.force-crypto=true",
                "--macula.gateway.protect-urls.crypto[0]=" + SECURE,
                "--macula.gateway.protect-urls.sign[0]=" + SECURE, "--macula.gateway.force-crypto=true",
                "--spring.cloud.gateway.routes[0].id=fixture", "--spring.cloud.gateway.routes[0].uri=" + iam.origin(),
                "--spring.cloud.gateway.routes[0].predicates[0]=Path=/fixture/**"));
        if (multi) {
            registration(options, iam, ".clients.admin", FIRST, "admin");
            registration(options, iam, ".clients.portal", SECOND, "portal");
        } else {
            registration(options, iam, "", FIRST, "fixture");
        }
        ConfigurableApplicationContext context = new SpringApplicationBuilder(Gateway.class).web(WebApplicationType.REACTIVE)
                .run(options.toArray(new String[0]));
        RedisTemplate<String, Object> redis = (RedisTemplate<String, Object>) context.getBean("sysRedisTemplate");
        for (String path : Arrays.asList(DENIED, IGNORED)) {
            redis.opsForHash().put(CacheConstants.SECURITY_URL_PERM_ROLES_KEY, app + ":GET:" + path,
                    Collections.singletonList("missing-role"));
        }
        return context;
    }

    /** 添加一条 OAuth 客户端登记。 */
    private void registration(List<String> options, Fixture iam, String scope, String host, String client) {
        String prefix = "--macula.gateway.bff" + scope;
        options.addAll(Arrays.asList(prefix + ".origin=https://" + host, prefix + ".oauth.client-id=" + client,
                prefix + ".oauth.client-secret=fixture-password", prefix + ".oauth.authorization-uri=" + iam.origin() + "/authorize",
                prefix + ".oauth.token-uri=" + iam.origin() + "/token"));
    }

    /** 连接隔离 Gateway 的随机本地端口。 */
    private WebTestClient client(ConfigurableApplicationContext context) {
        int port = ((WebServerApplicationContext) context).getWebServer().getPort();
        return WebTestClient.bindToServer().baseUrl("http://127.0.0.1:" + port).responseTimeout(Duration.ofSeconds(15)).build();
    }

    /**
     * 测试应用沿用真实自动配置并提供独立解密服务和系统角色模板。
     * @since 5.0.27
     */
    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    static class Gateway {
        /** 使用测试 Redis 同时承载网关缓存和系统 URL 规则。 */
        @Bean("sysRedisTemplate")
        @Primary
        RedisTemplate<String, Object> systemRedis(RedisTemplate<String, Object> redisTemplate) {
            return redisTemplate;
        }

        /** 提供与示例相同的公钥及 SM4 业务协议。 */
        @Bean
        CryptoService cryptoService() {
            SM2 sm2 = SmUtil.sm2();
            return new CryptoService() {
                /** 返回无压缩 SM2 公钥。 */
                @Override
                public String getSm2PublicKey() {
                    return HexUtil.encodeHexStr(sm2.getQ(false));
                }

                /** 解封请求的 SM4 密钥。 */
                @Override
                public String decryptSm4Key(String key) {
                    return sm2.decryptStr(key, KeyType.PrivateKey);
                }

                /** 生成 Base64 密文。 */
                @Override
                public String encrypt(String plainText, String sm4Key) {
                    return SmUtil.sm4(HexUtil.decodeHex(sm4Key)).encryptBase64(plainText);
                }

                /** 解密示例业务请求。 */
                @Override
                public String decrypt(String secretText, String sm4Key) {
                    return SmUtil.sm4(HexUtil.decodeHex(sm4Key)).decryptStr(secretText);
                }
            };
        }
    }

    /**
     * 本地 OAuth 和下游端点，用真实 HTTP 验证服务端 Token 请求。
     * @since 5.0.27
     */
    private static final class Fixture implements AutoCloseable {
        private final HttpServer server;
        private final AtomicReference<String> challenge = new AtomicReference<>();
        private final AtomicInteger refreshes = new AtomicInteger();

        /** 在随机回环端口启动模拟端点。 */
        Fixture() throws IOException {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/token", this::token);
            server.createContext("/introspect", this::introspect);
            server.createContext("/fixture", this::downstream);
            server.start();
        }

        /** 返回本地测试服务地址。 */
        String origin() {
            return "http://127.0.0.1:" + server.getAddress().getPort();
        }

        /** 验证授权码请求带有与浏览器挑战匹配的 verifier。 */
        private void token(HttpExchange exchange) throws IOException {
            Map<String, String> form = form(exchange);
            if ("authorization_code".equals(form.get("grant_type"))) {
                String verifier = form.getOrDefault("code_verifier", "");
                String derived = Base64.getUrlEncoder().withoutPadding().encodeToString(DigestUtil.sha256(verifier));
                if (!derived.equals(challenge.get()) || !"fixture-code".equals(form.get("code"))) {
                    send(exchange, 400, "{\"error\":\"invalid_grant\"}");
                    return;
                }
                send(exchange, 200, "{\"token_type\":\"Bearer\",\"access_token\":\"short\","
                        + "\"refresh_token\":\"refresh\",\"expires_in\":1}");
            } else if ("refresh_token".equals(form.get("grant_type")) && "refresh".equals(form.get("refresh_token"))) {
                refreshes.incrementAndGet();
                send(exchange, 200, "{\"token_type\":\"Bearer\",\"access_token\":\"access\",\"expires_in\":120}");
            } else {
                send(exchange, 400, "{\"error\":\"invalid_grant\"}");
            }
        }

        /** 提供 5.x 内省所需身份和角色字段。 */
        private void introspect(HttpExchange exchange) throws IOException {
            if (!"access".equals(form(exchange).get("token"))) {
                send(exchange, 200, "{\"active\":false}");
                return;
            }
            send(exchange, 200, "{\"active\":true,\"sub\":\"fixture-user\",\"exp\":"
                    + Instant.now().plusSeconds(120).getEpochSecond()
                    + ",\"" + SecurityConstants.AUTHORITIES_KEY + "\":[\"fixture-role\"]}");
        }

        /** 验证请求收到派生内部 JWT，原始 Token 与 Cookie 都未被传递。 */
        private void downstream(HttpExchange exchange) throws IOException {
            String authorization = exchange.getRequestHeaders().getFirst(HttpHeaders.AUTHORIZATION);
            boolean valid = authorization != null && authorization.startsWith("Bearer ")
                    && authorization.split("\\.").length == 3 && !exchange.getRequestHeaders().containsKey(HttpHeaders.COOKIE);
            String body = "{\"user\":\"fixture-user\"}";
            if (SECURE.equals(exchange.getRequestURI().getPath())) {
                body = "{\"data\":" + body + "}";
            }
            send(exchange, valid ? 200 : 401, valid ? body : "{}");
        }

        /** 读取 OAuth application/x-www-form-urlencoded 正文。 */
        private Map<String, String> form(HttpExchange exchange) throws IOException {
            String body = StreamUtils.copyToString(exchange.getRequestBody(), StandardCharsets.UTF_8);
            Map<String, String> result = new HashMap<>();
            for (String item : body.split("&")) {
                String[] pair = item.split("=", 2);
                if (pair.length == 2) {
                    result.put(pair[0], URLDecoder.decode(pair[1], "UTF-8"));
                }
            }
            return result;
        }

        /** 写出 OAuth 或下游的 JSON 响应。 */
        private void send(HttpExchange exchange, int status, String value) throws IOException {
            byte[] body = value.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, body.length);
            try (OutputStream response = exchange.getResponseBody()) {
                response.write(body);
            }
        }

        /** 停止测试端点。 */
        @Override
        public void close() {
            server.stop(0);
        }
    }
}
