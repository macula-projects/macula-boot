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

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseCookie;
import org.springframework.test.web.reactive.server.EntityExchangeResult;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.util.MultiValueMap;
import org.springframework.web.util.UriComponentsBuilder;

import dev.macula.boot.constants.CacheConstants;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 通过真实 Gateway HTTP 入口、独立 Redis 和测试 IAM 验证多个 SPA 的会话边界。
 *
 * @author Macula
 * @since 6.1.0
 */
@EnabledIfEnvironmentVariable(named = "MACULA_BFF_REDIS_PORT", matches = "[0-9]+")
class BffMultiSpaGatewayIT {

    private static final Spa ADMIN = new Spa("admin", "https://spa.example.test:5173", "https://spa.example.test:5173");
    private static final Spa PORTAL = new Spa("portal", "https://spa.example.test:5174", "https://spa.example.test:5174");
    private static final Spa NORMALIZED = new Spa("normalized", "https://NORMALIZED.example.test:443",
            "https://normalized.example.test");
    private static final List<Spa> CLIENTS = List.of(ADMIN, PORTAL, NORMALIZED);
    private static final String API = BffTestAuthorizationServer.ORDER_PATH;
    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    /** 不同端口在同一浏览器内完成独立授权、续期、请求和退出。 */
    @Test
    void isolatesTwoSpasThroughTheSameGateway() throws Exception {
        try (var iam = iam(0);
                var gateway = gateway(iam, 0)) {
            var client = web(gateway);
            for (Spa spa : List.of(ADMIN, PORTAL)) {
                client.get().uri(BffProperties.SESSION).header(HttpHeaders.HOST, spa.host())
                        .exchange().expectStatus().isUnauthorized();
            }
            assertHostBoundary(client);

            var admin = CompletableFuture.supplyAsync(() -> startLogin(client, ADMIN));
            var portal = CompletableFuture.supplyAsync(() -> startLogin(client, PORTAL));
            var adminLogin = admin.join();
            var portalLogin = portal.join();
            assertThat(adminLogin.cookie().getValue()).isNotEqualTo(portalLogin.cookie().getValue());

            // Cookie 会跨同主机端口一起发送。使用另一登记的值也不能查到事务。
            client.get().uri(callbackTarget(adminLogin.redirect())).header(HttpHeaders.HOST, ADMIN.host())
                    .cookie(ADMIN.loginCookie(), portalLogin.cookie().getValue())
                    .cookie(PORTAL.loginCookie(), portalLogin.cookie().getValue())
                    .exchange().expectStatus().isUnauthorized()
                    .expectCookie().doesNotExist(ADMIN.sessionCookie())
                    .expectCookie().doesNotExist(PORTAL.loginCookie());

            // 另一登记的 state 不能完成当前登记下新建的一次性事务。
            var extraAdminLogin = startLogin(client, ADMIN);
            client.get().uri(BffProperties.CALLBACK + "?code=" + parameter(portalLogin.redirect(), "code")
                            + "&state=" + parameter(portalLogin.redirect(), "state"))
                    .header(HttpHeaders.HOST, ADMIN.host())
                    .cookie(extraAdminLogin.cookie().getName(), extraAdminLogin.cookie().getValue())
                    .exchange().expectStatus().isUnauthorized().expectCookie().doesNotExist(ADMIN.sessionCookie());

            var adminSession = completeLogin(client, ADMIN, adminLogin, portalLogin);
            var portalSession = completeLogin(client, PORTAL, portalLogin, adminLogin);
            assertThat(adminSession.getValue()).isNotEqualTo(portalSession.getValue());

            client.get().uri(BffProperties.SESSION).header(HttpHeaders.HOST, PORTAL.host())
                    .cookie(ADMIN.sessionCookie(), adminSession.getValue())
                    .cookie(PORTAL.sessionCookie(), adminSession.getValue())
                    .exchange().expectStatus().isUnauthorized();

            String adminCsrf = readSession(client, ADMIN, adminSession, portalSession);
            assertThat(iam.refreshCount(ADMIN.clientId())).isOne();
            assertThat(iam.refreshCount(PORTAL.clientId())).isZero();
            String portalCsrf = readSession(client, PORTAL, adminSession, portalSession);
            assertThat(adminCsrf).isNotEqualTo(portalCsrf);
            assertThat(iam.refreshCount(PORTAL.clientId())).isOne();

            assertApiWrites(client, adminSession, portalSession, adminCsrf, portalCsrf);
            assertProxyHeaders(client, adminSession, portalSession);

            client.post().uri(BffProperties.LOGOUT).header(HttpHeaders.HOST, ADMIN.host())
                    .header(HttpHeaders.ORIGIN, ADMIN.origin()).header(BffProperties.CSRF_HEADER, portalCsrf)
                    .cookies(cookies -> sendCookies(cookies, adminSession, portalSession))
                    .exchange().expectStatus().isForbidden();
            client.post().uri(BffProperties.LOGOUT).header(HttpHeaders.HOST, ADMIN.host())
                    .header(HttpHeaders.ORIGIN, ADMIN.origin()).header(BffProperties.CSRF_HEADER, adminCsrf)
                    .cookies(cookies -> sendCookies(cookies, adminSession, portalSession))
                    .exchange().expectStatus().isNoContent()
                    .expectHeader().value("X-BFF-Logout-Url", value -> assertThat(value).contains("/logout?client_id="))
                    .expectCookie().valueEquals(adminSession.getName(), "")
                    .expectCookie().maxAge(adminSession.getName(), Duration.ZERO)
                    .expectCookie().doesNotExist(PORTAL.sessionCookie());
            client.get().uri(BffProperties.SESSION).header(HttpHeaders.HOST, ADMIN.host())
                    .cookies(cookies -> sendCookies(cookies, adminSession, portalSession))
                    .exchange().expectStatus().isUnauthorized();
            assertThat(readSession(client, PORTAL, adminSession, portalSession)).isEqualTo(portalCsrf);
            client.post().uri(BffProperties.LOGOUT + "?scope=local").header(HttpHeaders.HOST, PORTAL.host())
                    .header(HttpHeaders.ORIGIN, PORTAL.origin()).header(BffProperties.CSRF_HEADER, portalCsrf)
                    .cookies(cookies -> sendCookies(cookies, adminSession, portalSession))
                    .exchange().expectStatus().isNoContent().expectHeader().doesNotExist("X-BFF-Logout-Url");
            client.get().uri(API).header(HttpHeaders.HOST, "spa.example.test:5199")
                    .headers(headers -> headers.setBearerAuth(iam.latestAccessToken()))
                    .exchange().expectStatus().isOk().expectBody().jsonPath("$.user").isEqualTo(PORTAL.user());
        }
    }

    /** 证明 Host 选择不受转发头影响，默认 HTTPS 端口使用浏览器公开 Origin。 */
    private void assertHostBoundary(WebTestClient client) {
        client.get().uri(BffProperties.LOGIN).header(HttpHeaders.HOST, "spa.example.test:5199")
                .header("Forwarded", "proto=https;host=\"spa.example.test:5173\"")
                .header("X-Forwarded-Host", ADMIN.host()).header("X-Forwarded-Port", "5173")
                .header("X-Forwarded-Proto", "https").exchange().expectStatus().isNotFound();
        client.get().uri(BffProperties.LOGIN).header(HttpHeaders.HOST, ADMIN.host())
                .header(HttpHeaders.ORIGIN, PORTAL.origin()).exchange().expectStatus().isForbidden();
        var normalized = startLogin(client, NORMALIZED);
        assertThat(normalized.redirect().getPort()).isEqualTo(-1);
        assertThat(normalized.redirect().getHost()).isEqualTo("normalized.example.test");
    }

    /** 由 Gateway 获得事务 Cookie，然后由测试 IAM 验证客户端和精确回调。 */
    private Login startLogin(WebTestClient client, Spa spa) {
        var login = client.get().uri(BffProperties.LOGIN).header(HttpHeaders.HOST, spa.host())
                .header(HttpHeaders.ORIGIN, spa.origin())
                .exchange().expectStatus().isSeeOther()
                .expectCookie().exists(spa.loginCookie())
                .expectCookie().doesNotExist(BffProperties.LOGIN_COOKIE)
                .returnResult(Void.class);
        var cookie = login.getResponseCookies().getFirst(spa.loginCookie());
        assertSecureCookie(cookie, "Lax");
        URI location = login.getResponseHeaders().getLocation();
        assertThat(parameter(location, "client_id")).isEqualTo(spa.clientId());
        assertThat(parameter(location, "redirect_uri")).isEqualTo(spa.callback().toString());
        URI callback = WebTestClient.bindToServer().build().get().uri(BffTestAuthorizationServer.fixtureUri(location))
                .exchange().expectStatus().isFound().returnResult(Void.class).getResponseHeaders().getLocation();
        assertThat(callback.resolve(BffProperties.CALLBACK)).isEqualTo(spa.callback());
        return new Login(cookie, callback);
    }

    /** 以同时携带两个登录 Cookie 的请求完成当前登记回调。 */
    private ResponseCookie completeLogin(WebTestClient client, Spa spa, Login own, Login other) {
        var result = client.get().uri(callbackTarget(own.redirect())).header(HttpHeaders.HOST, spa.host())
                .header("Sec-Fetch-Site", "cross-site")
                .cookies(cookies -> sendCookies(cookies, own.cookie(), other.cookie()))
                .exchange().expectStatus().isSeeOther().expectHeader().location(spa.origin() + "/")
                .expectCookie().valueEquals(spa.loginCookie(), "")
                .expectCookie().maxAge(spa.loginCookie(), Duration.ZERO)
                .expectCookie().doesNotExist(other.cookie().getName())
                .expectCookie().exists(spa.sessionCookie()).returnResult(Void.class);
        var session = result.getResponseCookies().getFirst(spa.sessionCookie());
        assertSecureCookie(session, "Strict");
        return session;
    }

    /** 读取当前登记主体和 CSRF，确保另一登记的 Cookie 同时存在也不会串用。 */
    private String readSession(WebTestClient client, Spa spa, ResponseCookie admin, ResponseCookie portal) {
        EntityExchangeResult<byte[]> result = client.get().uri(BffProperties.SESSION)
                .header(HttpHeaders.HOST, spa.host()).header(HttpHeaders.ORIGIN, spa.origin())
                .cookies(cookies -> sendCookies(cookies, admin, portal)).exchange().expectStatus().isOk().expectBody()
                .jsonPath("$.user").isEqualTo(spa.user()).returnResult();
        return MAPPER.readTree(result.getResponseBody()).path("csrf").asString();
    }

    /** 各入口只接受自己的 CSRF，代理请求不会携带任何一组浏览器 Cookie。 */
    private void assertApiWrites(WebTestClient client, ResponseCookie admin, ResponseCookie portal,
            String adminCsrf, String portalCsrf) {
        client.post().uri(API).header(HttpHeaders.HOST, ADMIN.host()).header(HttpHeaders.ORIGIN, ADMIN.origin())
                .header(BffProperties.CSRF_HEADER, portalCsrf)
                .cookies(cookies -> sendCookies(cookies, admin, portal)).exchange().expectStatus().isForbidden();
        for (var entry : Map.of(ADMIN, adminCsrf, PORTAL, portalCsrf).entrySet()) {
            var spa = entry.getKey();
            client.post().uri(API).header(HttpHeaders.HOST, spa.host()).header(HttpHeaders.ORIGIN, spa.origin())
                    .header(BffProperties.CSRF_HEADER, entry.getValue())
                    .cookies(cookies -> sendCookies(cookies, admin, portal))
                    .exchange().expectStatus().isOk().expectBody()
                    .jsonPath("$.user").isEqualTo(spa.user()).jsonPath("$.cookieForwarded").isEqualTo(false);
        }
    }

    /** 通过可信入口转发第二登记的 Host、协议和端口，验证下游不会泄露其他 SPA Cookie。 */
    private void assertProxyHeaders(WebTestClient client, ResponseCookie admin, ResponseCookie portal) {
        client.get().uri(API).header(HttpHeaders.HOST, PORTAL.host()).header(HttpHeaders.ORIGIN, PORTAL.origin())
                .header("X-Forwarded-For", "203.0.113.5").header("X-Forwarded-Host", PORTAL.host())
                .header("X-Forwarded-Proto", "https").header("X-Forwarded-Port", "5174")
                .header("X-Forwarded-Prefix", "/spa").cookies(cookies -> sendCookies(cookies, admin, portal))
                .exchange().expectStatus().isOk().expectBody()
                .jsonPath("$.user").isEqualTo(PORTAL.user()).jsonPath("$.forwardedHost[0]").isEqualTo(PORTAL.host())
                .jsonPath("$.forwardedProto[0]").isEqualTo("https").jsonPath("$.forwardedPort[0]").isEqualTo("5174")
                .jsonPath("$.forwardedPrefix[0]").isEqualTo("/spa").jsonPath("$.cookieForwarded").isEqualTo(false);
    }

    /** 断言不同登录阶段 Cookie 使用稳定的主机级安全属性。 */
    private void assertSecureCookie(ResponseCookie cookie, String sameSite) {
        assertThat(cookie).isNotNull();
        assertThat(cookie.isSecure()).isTrue();
        assertThat(cookie.isHttpOnly()).isTrue();
        assertThat(cookie.getDomain()).isNull();
        assertThat(cookie.getPath()).isEqualTo("/");
        assertThat(cookie.getSameSite()).isEqualTo(sameSite);
    }

    /** 将同一浏览器中存在的两个不同名称的 Cookie 写入请求。 */
    private void sendCookies(MultiValueMap<String, String> target, ResponseCookie first, ResponseCookie second) {
        target.add(first.getName(), first.getValue());
        target.add(second.getName(), second.getValue());
    }

    /** 解码授权重定向中的独立标准参数。 */
    private String parameter(URI uri, String name) {
        var value = UriComponentsBuilder.fromUri(uri).build(true).getQueryParams().getFirst(name);
        assertThat(value).isNotNull();
        return URLDecoder.decode(value, StandardCharsets.UTF_8);
    }

    /** 保留 IAM 回调查询，与用于本地测试的公开 Host 头配套。 */
    private String callbackTarget(URI uri) {
        return uri.getRawPath() + "?" + uri.getRawQuery();
    }

    /** 为每条真实登记提供独立的 IAM 客户端及精确回调。 */
    private static BffTestAuthorizationServer iam(int port) throws Exception {
        var registrations = new LinkedHashMap<String, BffTestAuthorizationServer.Client>();
        for (Spa spa : CLIENTS) {
            registrations.put(spa.clientId(), new BffTestAuthorizationServer.Client(spa.secret(), spa.callback(), spa.user()));
        }
        return new BffTestAuthorizationServer(port, registrations);
    }

    /** 启动真实 Gateway，通过独立 Redis 为测试 API 写入既有 URL 角色。 */
    @SuppressWarnings("unchecked")
    private static ConfigurableApplicationContext gateway(BffTestAuthorizationServer iam, int port) {
        String application = "bff-multi-spa-" + UUID.randomUUID();
        var options = new ArrayList<>(List.of(
                "--server.port=" + port, "--server.address=127.0.0.1", "--server.forward-headers-strategy=none",
                "--spring.application.name=" + application, "--spring.cloud.discovery.enabled=false",
                "--spring.data.redis.port=" + System.getenv("MACULA_BFF_REDIS_PORT"), "--spring.data.redis.host=127.0.0.1",
                "--spring.security.oauth2.resourceserver.opaquetoken.client-id=bff-introspection-fixture",
                "--spring.security.oauth2.resourceserver.opaquetoken.client-secret=fixture-introspection-secret",
                "--spring.security.oauth2.resourceserver.opaquetoken.introspection-uri=" + iam.origin() + "/oauth2/introspect",
                "--spring.cloud.gateway.server.webflux.routes[0].id=multi-spa-fixture",
                "--spring.cloud.gateway.server.webflux.routes[0].uri=" + iam.origin(),
                "--spring.cloud.gateway.server.webflux.routes[0].predicates[0]=Path=" + API,
                "--spring.cloud.gateway.server.webflux.trusted-proxies=127[.]0[.]0[.]1",
                "--macula.gateway.forwarded-headers.enabled=true", "--macula.gateway.bff.enabled=true"));
        for (Spa spa : CLIENTS) {
            String prefix = "--macula.gateway.bff.clients." + spa.name() + ".";
            options.add(prefix + "origin=" + spa.configuredOrigin());
            options.add(prefix + "oauth.client-id=" + spa.clientId());
            options.add(prefix + "oauth.client-secret=" + spa.secret());
            options.add(prefix + "oauth.authorization-uri=" + iam.authorizationUri());
            options.add(prefix + "oauth.token-uri=" + iam.tokenUri());
            options.add(prefix + "oauth.logout-uri=" + URI.create(iam.authorizationUri()).resolve("/logout"));
        }
        var context = new SpringApplicationBuilder(BffGatewayIT.Gateway.class).web(WebApplicationType.REACTIVE)
                .run(options.toArray(String[]::new));
        var redis = (RedisTemplate<String, Object>) context.getBean("sysRedisTemplate");
        var key = CacheConstants.SECURITY_URL_PERM_ROLES_KEY;
        var rules = List.of(application + ":" + HttpMethod.GET + ":" + API,
                application + ":" + HttpMethod.POST + ":" + API);
        var entries = redis.opsForHash();
        rules.forEach(rule -> entries.put(key, rule, List.of(BffTestAuthorizationServer.ROLE)));
        context.addApplicationListener(event -> {
            if (event instanceof ContextClosedEvent) {
                entries.delete(key, rules.toArray());
            }
        });
        return context;
    }

    /** 连接测试 Gateway 的真实回环监听器。 */
    private WebTestClient web(ConfigurableApplicationContext gateway) {
        int port = ((WebServerApplicationContext) gateway).getWebServer().getPort();
        return WebTestClient.bindToServer().baseUrl("http://127.0.0.1:" + port)
                .responseTimeout(Duration.ofSeconds(20)).build();
    }

    /** 启动独立浏览器验证引用的固定回环端口。 */
    public static void main(String[] args) throws Exception {
        if (System.getenv("MACULA_BFF_REDIS_PORT") == null) {
            throw new IllegalArgumentException("Set MACULA_BFF_REDIS_PORT to a dedicated fixture instance");
        }
        try (var iam = iam(5491);
                var gateway = gateway(iam, 5492)) {
            new CountDownLatch(1).await();
        }
    }

    /**
     * 测试登记同时保存原始配置和浏览器规范化地址。
     * @since 6.1.0
     */
    private record Spa(String name, String configuredOrigin, String origin) {
        /** 返回按登记区分的 OAuth 客户端 ID。 */
        String clientId() {
            return name + "-client";
        }

        /** 返回仅用于本机 IAM fixture 的秘密。 */
        String secret() {
            return "fixture-" + name + "-secret";
        }

        /** 返回各登记令牌带入的不同测试主体。 */
        String user() {
            return name + "-fixture-user";
        }

        /** 返回浏览器传输给同源入口或代理的 Host。 */
        String host() {
            return URI.create(origin).getRawAuthority();
        }

        /** 返回 IAM 必须精确匹配的公开回调。 */
        URI callback() {
            return URI.create(origin + BffProperties.CALLBACK);
        }

        /** 返回登记隔离的 OAuth 事务 Cookie 名。 */
        String loginCookie() {
            return "__Host-macula-bff-" + name + "-login";
        }

        /** 返回登记隔离的浏览器会话 Cookie 名。 */
        String sessionCookie() {
            return "__Host-macula-bff-" + name + "-session";
        }
    }

    /**
     * 测试浏览器开始登录后持有的 Cookie 和 IAM 回调。
     * @since 6.1.0
     */
    private record Login(ResponseCookie cookie, URI redirect) {
    }
}
