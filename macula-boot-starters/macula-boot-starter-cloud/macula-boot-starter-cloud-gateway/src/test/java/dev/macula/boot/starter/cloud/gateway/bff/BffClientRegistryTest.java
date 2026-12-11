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
        var settings = multiple(Map.of("admin", client("https://localhost:5173"),
                "admin-login", client("https://localhost:5174")));
        var entries = BffClientRegistration.registrations(settings);
        var admin = entries.get("localhost:5173");
        var portal = entries.get("localhost:5174");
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
                "portal", client("https://localhost:5174")));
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
                .header("X-Forwarded-Host", "localhost:5174"));
        observed.filter(spoofed, exchange -> Mono.error(new AssertionError("Unexpected BFF entry"))).block();
        assertThat(spoofed.getResponse().getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        var crossOrigin = request("localhost:5174", "https://localhost:5173");
        observed.filter(crossOrigin, exchange -> Mono.error(new AssertionError("Unexpected cross-origin entry"))).block();
        assertThat(crossOrigin.getResponse().getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    /** 拒绝混配、重复入口及不安全的入口或登记名。 */
    @Test
    void rejectsAmbiguousRegistrations() {
        assertThatIllegalArgumentException().isThrownBy(() -> multiple(Map.of()));
        assertThatIllegalArgumentException().isThrownBy(() -> multiple(Map.of("left", client("https://EXAMPLE.test"),
                "right", client("https://example.test:443"))));
        assertThatIllegalArgumentException().isThrownBy(() -> multiple(Map.of("bad_name", client("https://localhost"))));
        assertThatIllegalArgumentException().isThrownBy(() -> new BffProperties(true, URI.create("https://example.test"),
                OAUTH, null, null, Map.of("next", client("https://localhost"))));
        for (String invalid : Set.of("https://localhost:0", "https://localhost:65536",
                "https://localhost:", "https://localhost/?scope=profile", "https://user@localhost", "https://localhost/path")) {
            assertThatIllegalArgumentException().isThrownBy(() -> client(invalid));
        }
    }

    /** 默认接受回环 Origin，并按公开默认端口识别。 */
    @Test
    void allowsLoopbackHttpOriginsAndKeepsCookieTypesSeparate() {
        for (String host : Set.of("localhost", "127.0.0.1", "[::1]")) {
            var selected = client("http://" + host + ":80");
            assertThat(selected.origin().toString()).isEqualTo("http://" + host);
            var configured = new BffProperties(true, null, null, null, null, Map.of("local", selected,
                    "secure", client("https://" + host + ":8443")), null);
            var entries = BffClientRegistration.registrations(configured);
            assertThat(entries.get(host + ":80")).isSameAs(entries.get(host));
            assertThat(entries.get(host).sessionCookie()).isEqualTo("macula-bff-dev-local-session");
            assertThat(entries.get(host).secureCookie()).isFalse();
            assertThat(entries.get(host + ":8443").secureCookie()).isTrue();
            assertThat(entries).doesNotContainKey(host + ":5801");
        }
        assertThatIllegalArgumentException().isThrownBy(() -> client("http://example.test"));
        assertThatIllegalArgumentException().isThrownBy(() -> new BffProperties(true, null, null, null, null,
                Map.of("local", client("http://localhost"), "collision", client("https://localhost:80")), null));
    }

    /** 浏览器可使用规范 IPv6 Host 匹配登记，并以同一个规范地址生成回调。 */
    @Test
    void matchesBrowserOriginForExpandedIpv6Loopback() {
        var settings = multiple(Map.of("admin", client("http://[0:0:0:0:0:0:0:1]:5900")));
        var legitimate = request("[::1]:5900", "http://[::1]:5900");
        var boundary = new BffRequestBoundaryFilter(settings, new GatewayProperties());
        boundary.filter(legitimate, exchange -> {
            var selected = BffClientRegistry.registration(exchange);
            assertThat(selected.properties().origin().resolve(BffProperties.CALLBACK))
                    .isEqualTo(URI.create("http://[::1]:5900/bff/oauth2/callback"));
            exchange.getResponse().setStatusCode(HttpStatus.OK);
            return exchange.getResponse().setComplete();
        }).block();
        assertThat(legitimate.getResponse().getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThatIllegalArgumentException().isThrownBy(() -> multiple(Map.of(
                "expanded", client("http://[0:0:0:0:0:0:0:1]:5900"),
                "compressed", client("http://[::1]:5900"))));
    }

    /** 回环 HTTP 入口只向明确指定的内部 IAM 服务发送 OAuth 凭据。 */
    @Test
    void requiresTheExactConfiguredHttpTokenService() {
        var localOAuth = new BffProperties.OAuth("fixture", "fixture-only",
                URI.create("http://127.0.0.1:9010/oauth2/authorize"),
                URI.create("http://macula-cloud-iam:9010/oauth2/token"), Set.of("profile"));
        var local = new BffProperties.Client(URI.create("http://127.0.0.1:5900"), localOAuth);
        var clients = Map.of("dev", local);
        assertThatIllegalArgumentException().isThrownBy(() -> new BffProperties(true, null, null, null, null, clients,
                "other-service"));
        assertThatIllegalArgumentException().isThrownBy(() -> new BffProperties(true, null, null, null, null, clients,
                "iam.example.test"));
        assertThat(new BffProperties(true, null, null, null, null, clients, "macula-cloud-iam").publicOrigins())
                .containsExactly("http://127.0.0.1:5900");
        var secure = new BffProperties.Client(URI.create("https://localhost:5900"), localOAuth);
        assertThatIllegalArgumentException().isThrownBy(() -> new BffProperties(true, null, null, null, null,
                Map.of("secure", secure), "macula-cloud-iam"));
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
