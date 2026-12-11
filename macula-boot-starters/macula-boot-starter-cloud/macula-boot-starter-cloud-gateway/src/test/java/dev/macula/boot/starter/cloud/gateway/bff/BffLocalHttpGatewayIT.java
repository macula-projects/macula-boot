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

import java.io.IOException;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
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
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.util.MultiValueMap;
import org.springframework.web.util.UriComponentsBuilder;

import dev.macula.boot.constants.CacheConstants;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 验证本地 HTTP 调试入口的精确回环回调、会话和既有 HTTPS 入口的隔离。
 *
 * @author Macula
 * @since 6.1.0
 */
@EnabledIfEnvironmentVariable(named = "MACULA_BFF_REDIS_PORT", matches = "[0-9]+")
class BffLocalHttpGatewayIT {

    private static final Spa ADMIN = new Spa("admin", URI.create("http://127.0.0.1:5915"));
    private static final Spa PORTAL = new Spa("portal", URI.create("http://127.0.0.1:5916"));
    private static final Spa SECURE = new Spa("secure", URI.create("https://127.0.0.1:5943"));
    private static final Spa LOCALHOST = new Spa("localhost", URI.create("http://localhost:5902"));
    private static final Spa IPV6 = new Spa("ipv6", URI.create("http://[::1]:5903"));
    private static final List<Spa> CLIENTS = List.of(ADMIN, PORTAL, SECURE, LOCALHOST, IPV6);
    private static final String API = BffTestAuthorizationServer.ORDER_PATH;
    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    /** 本地 HTTP 和同主机 HTTPS 使用各自的登录事务、会话、CSRF 值和刷新。 */
    @Test
    void keepsLoopbackHttpSessionsSeparateFromHttps() throws Exception {
        try (var iam = iam(0);
                var gateway = gateway(iam, 0)) {
            var client = web(gateway);
            var admin = startLogin(client, ADMIN);
            var portal = startLogin(client, PORTAL);
            var secure = startLogin(client, SECURE);

            assertAuthorityBoundary(client, admin);
            assertExactRedirect(client, startLogin(client, LOCALHOST));
            assertExactRedirect(client, startLogin(client, IPV6));

            var adminSession = completeLogin(client, admin, admin, portal, secure);
            var portalSession = completeLogin(client, portal, admin, portal, secure);
            var secureSession = completeLogin(client, secure, admin, portal, secure);
            var sessions = List.of(adminSession, portalSession, secureSession);
            assertThat(sessions).extracting(ResponseCookie::getValue).doesNotHaveDuplicates();
            assertThat(iam.refreshCount()).isZero();

            assertOtherCookieValueRejected(client, ADMIN, secureSession);
            assertOtherCookieValueRejected(client, PORTAL, adminSession);
            assertOtherCookieValueRejected(client, SECURE, adminSession);
            String adminCsrf = currentSession(client, ADMIN, sessions);
            assertThat(iam.refreshCount(ADMIN.clientId())).isOne();
            assertThat(iam.refreshCount(PORTAL.clientId())).isZero();
            assertThat(iam.refreshCount(SECURE.clientId())).isZero();
            String portalCsrf = currentSession(client, PORTAL, sessions);
            String secureCsrf = currentSession(client, SECURE, sessions);
            assertThat(List.of(adminCsrf, portalCsrf, secureCsrf)).doesNotHaveDuplicates();
            assertThat(iam.refreshCount(PORTAL.clientId())).isOne();
            assertThat(iam.refreshCount(SECURE.clientId())).isOne();

            write(client, ADMIN, sessions, secureCsrf).expectStatus().isForbidden();
            write(client, SECURE, sessions, adminCsrf).expectStatus().isForbidden();
            assertWriteAccepted(client, ADMIN, sessions, adminCsrf);
            assertWriteAccepted(client, PORTAL, sessions, portalCsrf);
            assertWriteAccepted(client, SECURE, sessions, secureCsrf);

            logout(client, ADMIN, sessions, portalCsrf).expectStatus().isForbidden();
            logout(client, ADMIN, sessions, adminCsrf).expectStatus().isNoContent()
                    .expectCookie().valueEquals(ADMIN.sessionCookie(), "")
                    .expectCookie().maxAge(ADMIN.sessionCookie(), Duration.ZERO)
                    .expectCookie().secure(ADMIN.sessionCookie(), false)
                    .expectCookie().doesNotExist(PORTAL.sessionCookie())
                    .expectCookie().doesNotExist(SECURE.sessionCookie());
            client.get().uri(BffProperties.SESSION).header(HttpHeaders.HOST, ADMIN.authority())
                    .cookies(cookies -> sendCookies(cookies, sessions)).exchange().expectStatus().isUnauthorized();
            assertThat(currentSession(client, PORTAL, sessions)).isEqualTo(portalCsrf);
            assertThat(currentSession(client, SECURE, sessions)).isEqualTo(secureCsrf);
        }
    }

    /** 未登记端口及不匹配的浏览器协议不能选用补偿性转发头进入已登记会话。 */
    private void assertAuthorityBoundary(WebTestClient client, Login admin) {
        client.get().uri(BffProperties.LOGIN).header(HttpHeaders.HOST, "127.0.0.1:5919")
                .header("Forwarded", "proto=http;host=\"127.0.0.1:5915\"")
                .header("X-Forwarded-Host", ADMIN.authority()).header("X-Forwarded-Proto", "http")
                .exchange().expectStatus().isNotFound();
        client.get().uri(BffProperties.LOGIN).header(HttpHeaders.HOST, ADMIN.authority())
                .header(HttpHeaders.ORIGIN, "https://" + ADMIN.authority()).exchange().expectStatus().isForbidden();
        client.get().uri(BffProperties.LOGIN).header(HttpHeaders.HOST, SECURE.authority())
                .header(HttpHeaders.ORIGIN, "http://" + SECURE.authority()).exchange().expectStatus().isForbidden();
        assertExactRedirect(client, admin);
    }

    /** 测试 IAM 要求请求的协议、主机与端口和登记回调完全相同。 */
    private void assertExactRedirect(WebTestClient client, Login login) {
        URI callback = login.spa().callback();
        URI wrongPort = UriComponentsBuilder.fromUri(callback).port(callback.getPort() + 20).build(true).toUri();
        URI wrongAuthorize = UriComponentsBuilder.fromUri(login.authorize())
                .replaceQueryParam("redirect_uri", URLEncoder.encode(wrongPort.toString(), StandardCharsets.UTF_8))
                .build(true).toUri();
        client.get().uri(wrongAuthorize).exchange().expectStatus().isBadRequest()
                .expectHeader().doesNotExist(HttpHeaders.LOCATION);
        URI accepted = client.get().uri(login.authorize()).exchange().expectStatus().isFound()
                .returnResult(Void.class).getResponseHeaders().getLocation();
        assertThat(accepted.resolve(BffProperties.CALLBACK)).isEqualTo(callback);
    }

    /** 获取 Gateway 发出的固定授权地址及按协议选择的登录 Cookie。 */
    private Login startLogin(WebTestClient client, Spa spa) {
        var response = client.get().uri(BffProperties.LOGIN).header(HttpHeaders.HOST, spa.authority())
                .header(HttpHeaders.ORIGIN, spa.origin().toString()).exchange().expectStatus().isSeeOther()
                .expectCookie().doesNotExist(BffProperties.LOGIN_COOKIE).returnResult(Void.class);
        var cookie = response.getResponseCookies().getFirst(spa.loginCookie());
        assertCookie(cookie, "Lax", spa.secure());
        URI authorize = response.getResponseHeaders().getLocation();
        assertThat(parameter(authorize, "client_id")).isEqualTo(spa.clientId());
        assertThat(parameter(authorize, "redirect_uri")).isEqualTo(spa.callback().toString());
        return new Login(spa, authorize, cookie);
    }

    /** 授权和令牌交换后，回调清除当前登录 Cookie 并签发自己的会话 Cookie。 */
    private ResponseCookie completeLogin(WebTestClient client, Login own, Login... browserLogins) {
        URI callback = client.get().uri(own.authorize()).exchange().expectStatus().isFound()
                .returnResult(Void.class).getResponseHeaders().getLocation();
        assertThat(callback.resolve(BffProperties.CALLBACK)).isEqualTo(own.spa().callback());
        var loginCookies = List.of(browserLogins).stream().map(Login::cookie).toList();
        var response = client.get().uri(callback.getRawPath() + "?" + callback.getRawQuery())
                .header(HttpHeaders.HOST, own.spa().authority()).header("Sec-Fetch-Site", "cross-site")
                .cookies(cookies -> sendCookies(cookies, loginCookies)).exchange().expectStatus().isSeeOther()
                .expectHeader().location(own.spa().origin() + "/").expectCookie().maxAge(own.spa().loginCookie(), Duration.ZERO)
                .expectCookie().secure(own.spa().loginCookie(), own.spa().secure()).returnResult(Void.class);
        assertThat(response.getResponseCookies().keySet()).containsExactlyInAnyOrder(
                own.spa().loginCookie(), own.spa().sessionCookie());
        var session = response.getResponseCookies().getFirst(own.spa().sessionCookie());
        assertCookie(session, "Strict", own.spa().secure());
        return session;
    }

    /** 即使将其他入口的会话 ID 放入当前 Cookie 名，仍无法读取其会话。 */
    private void assertOtherCookieValueRejected(WebTestClient client, Spa target, ResponseCookie other) {
        client.get().uri(BffProperties.SESSION).header(HttpHeaders.HOST, target.authority())
                .cookie(target.sessionCookie(), other.getValue()).exchange().expectStatus().isUnauthorized();
    }

    /** 读取并核对当前入口的主体和 CSRF 值。 */
    private String currentSession(WebTestClient client, Spa spa, List<ResponseCookie> sessions) {
        byte[] body = client.get().uri(BffProperties.SESSION).header(HttpHeaders.HOST, spa.authority())
                .header(HttpHeaders.ORIGIN, spa.origin().toString())
                .cookies(cookies -> sendCookies(cookies, sessions)).exchange().expectStatus().isOk().expectBody()
                .jsonPath("$.user").isEqualTo(spa.user()).returnResult().getResponseBody();
        return MAPPER.readTree(body).path("csrf").asString();
    }

    /** 写请求通过当前 SPA 的 CSRF 检查，代理移除浏览器发送的全部 Cookie。 */
    private void assertWriteAccepted(WebTestClient client, Spa spa, List<ResponseCookie> sessions, String csrf) {
        write(client, spa, sessions, csrf).expectStatus().isOk().expectBody()
                .jsonPath("$.user").isEqualTo(spa.user()).jsonPath("$.cookieForwarded").isEqualTo(false);
    }

    /** 发送包含同一浏览器全部会话 Cookie 的业务写请求。 */
    private WebTestClient.ResponseSpec write(WebTestClient client, Spa spa, List<ResponseCookie> sessions, String csrf) {
        return post(client, spa, sessions, csrf, API);
    }

    /** 发送使用会话 CSRF 值的本地退出请求。 */
    private WebTestClient.ResponseSpec logout(WebTestClient client, Spa spa, List<ResponseCookie> sessions, String csrf) {
        return post(client, spa, sessions, csrf, BffProperties.LOGOUT);
    }

    /** 以固定公开 Host、Origin 及给定 CSRF 值提交写请求。 */
    private WebTestClient.ResponseSpec post(WebTestClient client, Spa spa, List<ResponseCookie> sessions, String csrf,
            String path) {
        return client.post().uri(path).header(HttpHeaders.HOST, spa.authority())
                .header(HttpHeaders.ORIGIN, spa.origin().toString()).header(BffProperties.CSRF_HEADER, csrf)
                .cookies(cookies -> sendCookies(cookies, sessions)).exchange();
    }

    /** 检查主机 Cookie 的安全名称以外的浏览器属性。 */
    private void assertCookie(ResponseCookie cookie, String sameSite, boolean secure) {
        assertThat(cookie).isNotNull();
        assertThat(cookie.isSecure()).isEqualTo(secure);
        assertThat(cookie.isHttpOnly()).isTrue();
        assertThat(cookie.getDomain()).isNull();
        assertThat(cookie.getPath()).isEqualTo("/");
        assertThat(cookie.getSameSite()).isEqualTo(sameSite);
    }

    /** 同一主机不同端口的 Cookie 会一并发送。 */
    private void sendCookies(MultiValueMap<String, String> target, List<ResponseCookie> values) {
        values.forEach(cookie -> target.add(cookie.getName(), cookie.getValue()));
    }

    /** 读取授权重定向的原始查询参数并解码。 */
    private String parameter(URI uri, String name) {
        String value = UriComponentsBuilder.fromUri(uri).build(true).getQueryParams().getFirst(name);
        assertThat(value).isNotNull();
        return URLDecoder.decode(value, StandardCharsets.UTF_8);
    }

    /** 启动支持本地 HTTP 和正常 HTTPS 登记的隔离 IAM fixture。 */
    private static BffTestAuthorizationServer iam(int port) throws IOException {
        var clients = new LinkedHashMap<String, BffTestAuthorizationServer.Client>();
        for (Spa spa : CLIENTS) {
            clients.put(spa.clientId(), new BffTestAuthorizationServer.Client(spa.secret(), spa.callback(), spa.user()));
        }
        return new BffTestAuthorizationServer(port, clients);
    }

    /** 启动真实 Gateway 并为 fixture 业务路径登记既有 URL 权限。 */
    @SuppressWarnings("unchecked")
    private static ConfigurableApplicationContext gateway(BffTestAuthorizationServer iam, int port) {
        String application = "bff-local-http-" + UUID.randomUUID();
        var options = new ArrayList<>(List.of(
                "--spring.profiles.active=local", "--server.port=" + port, "--server.address=127.0.0.1",
                "--server.forward-headers-strategy=none", "--spring.application.name=" + application,
                "--spring.cloud.discovery.enabled=false", "--spring.data.redis.host=127.0.0.1",
                "--spring.data.redis.port=" + System.getenv("MACULA_BFF_REDIS_PORT"),
                "--spring.security.oauth2.resourceserver.opaquetoken.client-id=bff-introspection-fixture",
                "--spring.security.oauth2.resourceserver.opaquetoken.client-secret=fixture-introspection-secret",
                "--spring.security.oauth2.resourceserver.opaquetoken.introspection-uri=" + iam.origin() + "/oauth2/introspect",
                "--spring.cloud.gateway.server.webflux.routes[0].id=local-http-fixture",
                "--spring.cloud.gateway.server.webflux.routes[0].uri=" + iam.origin(),
                "--spring.cloud.gateway.server.webflux.routes[0].predicates[0]=Path=" + API,
                "--spring.cloud.gateway.server.webflux.trusted-proxies=127[.]0[.]0[.]1",
                "--macula.gateway.bff.enabled=true"));
        for (Spa spa : CLIENTS) {
            String prefix = "--macula.gateway.bff.clients." + spa.name() + ".";
            options.add(prefix + "origin=" + spa.origin());
            options.add(prefix + "oauth.client-id=" + spa.clientId());
            options.add(prefix + "oauth.client-secret=" + spa.secret());
            options.add(prefix + "oauth.authorization-uri=" + iam.origin() + "/oauth2/authorize");
            options.add(prefix + "oauth.token-uri=" + iam.origin() + "/oauth2/token");
        }
        var context = new SpringApplicationBuilder(BffGatewayIT.Gateway.class).web(WebApplicationType.REACTIVE)
                .run(options.toArray(String[]::new));
        var redis = (RedisTemplate<String, Object>) context.getBean("sysRedisTemplate");
        String key = CacheConstants.SECURITY_URL_PERM_ROLES_KEY;
        var rules = List.of(application + ":" + HttpMethod.GET + ":" + API, application + ":" + HttpMethod.POST + ":" + API);
        var entries = redis.opsForHash();
        rules.forEach(rule -> entries.put(key, rule, List.of(BffTestAuthorizationServer.ROLE)));
        context.addApplicationListener(event -> {
            if (event instanceof ContextClosedEvent) {
                entries.delete(key, rules.toArray());
            }
        });
        return context;
    }

    /** 使用独立回环监听器访问真实 Gateway。 */
    private WebTestClient web(ConfigurableApplicationContext gateway) {
        int port = ((WebServerApplicationContext) gateway).getWebServer().getPort();
        return WebTestClient.bindToServer().baseUrl("http://127.0.0.1:" + port)
                .responseTimeout(Duration.ofSeconds(20)).build();
    }

    /** 启动供真实浏览器通过本地代理访问的 IAM 和 Gateway。 */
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
     * 描述隔离浏览器测试所需的 SPA 公开入口和 Cookie 名。
     * @since 6.1.0
     */
    private record Spa(String name, URI origin) {
        /** 返回浏览器 Host 对应的已登记 authority。 */
        String authority() {
            return origin.getRawAuthority();
        }

        /** 返回可供 IAM 精确验证的 OAuth 回调。 */
        URI callback() {
            return origin.resolve(BffProperties.CALLBACK);
        }

        /** 为各入口构造独立测试 OAuth 客户端 ID。 */
        String clientId() {
            return "local-http-" + name + "-client";
        }

        /** 返回仅供测试的客户端认证材料。 */
        String secret() {
            return "fixture-" + name + "-secret";
        }

        /** 返回 IAM 为当前登记签发的测试用户。 */
        String user() {
            return name + "-fixture-user";
        }

        /** 判断当前入口使用的浏览器 Cookie 是否要求 HTTPS。 */
        boolean secure() {
            return "https".equals(origin.getScheme());
        }

        /** 返回仅供当前入口使用的登录 Cookie。 */
        String loginCookie() {
            return cookiePrefix() + "-login";
        }

        /** 返回仅供当前入口使用的会话 Cookie。 */
        String sessionCookie() {
            return cookiePrefix() + "-session";
        }

        /** 分别选用测试约定的 HTTPS 和本地 HTTP 命名空间。 */
        private String cookiePrefix() {
            return (secure() ? "__Host-macula-bff-" : "macula-bff-dev-") + name;
        }
    }

    /**
     * 保存一次登录请求对应的入口、授权地址和临时 Cookie。
     * @since 6.1.0
     */
    private record Login(Spa spa, URI authorize, ResponseCookie cookie) {
    }
}
