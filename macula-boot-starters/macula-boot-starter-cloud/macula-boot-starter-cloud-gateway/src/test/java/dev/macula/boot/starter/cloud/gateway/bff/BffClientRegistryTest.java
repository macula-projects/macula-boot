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
import java.util.Map;
import java.util.Set;

import dev.macula.boot.starter.cloud.gateway.config.GatewayProperties;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import reactor.core.publisher.Mono;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

/**
 * 验证公开入口匹配及新旧 BFF 登记的边界。
 *
 * @author Macula
 * @since 6.1.0
 */
class BffClientRegistryTest {

    private static final BffProperties.OAuth OAUTH = new BffProperties.OAuth("fixture", "fixture-only",
            URI.create("https://iam.example.test/oauth2/authorize"), URI.create("https://iam.example.test/oauth2/token"),
            Set.of("profile"));

    /** 登录和会话 Cookie 名不会跨登记或跨用途碰撞。 */
    @Test
    void derivesDistinctCookiesAndKeepsLegacyNames() {
        var settings = multiple(Map.of("admin", client("https://spa.example.test:5173"),
                "admin-login", client("https://spa.example.test:5174")));
        var entries = BffClientRegistration.registrations(settings);
        var admin = entries.get("spa.example.test:5173");
        var portal = entries.get("spa.example.test:5174");
        assertThat(Set.of(admin.loginCookie(), admin.sessionCookie(), portal.loginCookie(), portal.sessionCookie()))
                .hasSize(4).contains("__Host-macula-bff-admin-login", "__Host-macula-bff-admin-session");
        var old = new BffProperties(true, URI.create("https://SPA.example.test:443"), OAUTH, null, null);
        var legacy = BffClientRegistration.registrations(old).get("spa.example.test:443");
        assertThat(legacy.loginCookie()).isEqualTo("__Host-macula-bff-login");
        assertThat(legacy.sessionCookie()).isEqualTo("__Host-macula-bff");
        assertThat(legacy.properties()).isSameAs(old);
    }

    /** 归一化后的 Origin 与浏览器 Origin 相同，并保留另一入口的非默认端口。 */
    @Test
    void usesCanonicalPublicOriginForBothHostSelectionAndOriginCheck() {
        var settings = multiple(Map.of("admin", client("https://ADMIN.example.test:443"),
                "portal", client("https://spa.example.test:5174")));
        var legitimate = request("ADMIN.example.test:443", "https://admin.example.test");
        var observed = new BffRequestBoundaryFilter(settings, new GatewayProperties());
        observed.filter(legitimate, exchange -> {
            var selected = BffClientRegistry.registration(exchange);
            assertThat(selected.properties().origin()).isEqualTo(URI.create("https://admin.example.test"));
            assertThat(selected.properties().origin().resolve(BffProperties.CALLBACK))
                    .isEqualTo(URI.create("https://admin.example.test/bff/oauth2/callback"));
            exchange.getResponse().setStatusCode(HttpStatus.OK);
            return exchange.getResponse().setComplete();
        }).block();
        assertThat(legitimate.getResponse().getStatusCode()).isEqualTo(HttpStatus.OK);
        var spoofed = MockServerWebExchange.from(MockServerHttpRequest.get(BffProperties.LOGIN)
                .header(HttpHeaders.HOST, "unregistered.example.test")
                .header("X-Forwarded-Host", "spa.example.test:5174"));
        observed.filter(spoofed, exchange -> Mono.error(new AssertionError("Unexpected BFF entry"))).block();
        assertThat(spoofed.getResponse().getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        var crossOrigin = request("spa.example.test:5174", "https://spa.example.test:5173");
        observed.filter(crossOrigin, exchange -> Mono.error(new AssertionError("Unexpected cross-origin entry"))).block();
        assertThat(crossOrigin.getResponse().getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    /** 拒绝混配、重复入口及不安全的入口或登记名。 */
    @Test
    void rejectsAmbiguousRegistrations() {
        assertThatIllegalArgumentException().isThrownBy(() -> multiple(Map.of()));
        assertThatIllegalArgumentException().isThrownBy(() -> multiple(Map.of("left", client("https://EXAMPLE.test"),
                "right", client("https://example.test:443"))));
        assertThatIllegalArgumentException().isThrownBy(() -> multiple(Map.of("bad_name", client("https://spa.example.test"))));
        assertThatIllegalArgumentException().isThrownBy(() -> new BffProperties(true, URI.create("https://example.test"),
                OAUTH, null, null, Map.of("next", client("https://spa.example.test"))));
        for (String invalid : Set.of("https://spa.example.test:0", "https://spa.example.test:65536",
                "https://spa.example.test:", "https://spa.example.test/?scope=profile", "https://user@localhost", "https://spa.example.test/path")) {
            assertThatIllegalArgumentException().isThrownBy(() -> client(invalid));
        }
    }

    /** HTTP/HTTPS 地址按配置使用，默认端口与回调保持一致。 */
    @Test
    void acceptsConfiguredHttpWithoutHostExceptions() {
        for (String value : Set.of("http://localhost", "http://127.0.0.1:5900", "http://[::1]",
                "http://admin.example.test")) {
            URI uri = URI.create(value);
            assertThat(client(value).origin()).isEqualTo(uri);
            assertThat(new BffProperties(true, uri, OAUTH, null, null).origin()).isEqualTo(uri);
            assertThat(new BffProperties.OAuth("fixture", "fixture-only", uri.resolve("/oauth2/authorize"),
                    uri.resolve("/oauth2/token"), Set.of()).authorizationUri()).isEqualTo(uri.resolve("/oauth2/authorize"));
        }
        var settings = multiple(Map.of("admin", client("http://ADMIN.example.test:80")));
        var registrations = BffClientRegistration.registrations(settings);
        var registration = registrations.get("admin.example.test");
        assertThat(registration.properties().origin()).isEqualTo(URI.create("http://admin.example.test"));
        assertThat(registration.secure()).isFalse();
        assertThat(registration.sessionCookie()).isEqualTo("macula-bff-admin-session");
        assertThat(registrations.get("admin.example.test:80")).isSameAs(registration);
    }

    /** HTTPS 入口按 URI 结构校验，证书信任由连接双方负责。 */
    @Test
    void acceptsHttpsWithoutDnsRestrictions() {
        for (String value : Set.of("https://localhost", "https://127.0.0.1", "https://[::1]", "https://admin")) {
            assertThat(client(value).origin()).isEqualTo(URI.create(value));
        }
    }

    /** 服务端固定 Token 地址接受普通 HTTP/HTTPS，浏览器入口的传输约束独立验证。 */
    @Test
    void validatesExplicitTokenEndpoint() {
        for (String value : Set.of("http://macula-cloud-iam:9010/oauth2/token", "http://127.0.0.1/token",
                "http://[::1]/token", "http://iam.example.test/token?version=1", "https://iam.example.test/token")) {
            var oauth = new BffProperties.OAuth("fixture", "fixture-only", OAUTH.authorizationUri(),
                    URI.create(value), Set.of("profile"));
            assertThat(new BffProperties(true, URI.create("https://admin.example.test"), oauth, null, null).oauth())
                    .isEqualTo(oauth);
        }
        for (String value : Set.of("ftp://iam/token", "/oauth2/token", "https://iam:0/token",
                "https://iam:65536/token", "http://user@iam/token", "http://iam/token#fragment")) {
            assertThatIllegalArgumentException().isThrownBy(() -> new BffProperties.OAuth("fixture", "fixture-only",
                    OAUTH.authorizationUri(), URI.create(value), Set.of()));
        }
    }

    /** 创建共用会话策略的已启用多登记。 */
    private BffProperties multiple(Map<String, BffProperties.Client> clients) {
        return new BffProperties(true, null, null, null, null, clients);
    }

    /** 配置可独立选取的浏览器入口。 */
    private BffProperties.Client client(String value) {
        return new BffProperties.Client(URI.create(value), OAUTH);
    }

    /** 构造携带浏览器 Origin 的登录请求。 */
    private MockServerWebExchange request(String host, String origin) {
        return MockServerWebExchange.from(MockServerHttpRequest.get(BffProperties.LOGIN)
                .header(HttpHeaders.HOST, host).header(HttpHeaders.ORIGIN, origin));
    }
}
