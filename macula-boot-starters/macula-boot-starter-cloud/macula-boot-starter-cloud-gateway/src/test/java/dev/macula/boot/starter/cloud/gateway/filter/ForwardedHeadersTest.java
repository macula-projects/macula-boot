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

package dev.macula.boot.starter.cloud.gateway.filter;

import java.net.InetSocketAddress;
import java.net.URI;
import java.util.List;

import dev.macula.boot.starter.cloud.gateway.config.GatewayProperties;
import dev.macula.boot.starter.cloud.gateway.filter.ForwardedHeadersWebFilter.ConnectionPeer;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.gateway.filter.headers.HttpHeadersFilter;
import org.springframework.cloud.gateway.route.Route;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import reactor.core.publisher.Mono;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.springframework.cloud.gateway.support.ServerWebExchangeUtils.GATEWAY_REQUEST_URL_ATTR;
import static org.springframework.cloud.gateway.support.ServerWebExchangeUtils.GATEWAY_ROUTE_ATTR;
import static org.springframework.cloud.gateway.support.ServerWebExchangeUtils.PRESERVE_HOST_HEADER_ATTRIBUTE;

/**
 * 验证网关只从底层连接和可信入口生成 HTTP 标准转发头。
 *
 * @author Rain
 * @since 6.1.0
 */
class ForwardedHeadersTest {

    private static final String PEER = "10.0.0.2";
    private static final String CLIENT = "203.0.113.22";
    private static final String HOST = "admin.example.test:8443";

    private final ForwardedRequestHeadersFilter outbound = new ForwardedRequestHeadersFilter();

    /** 由入口重建的客户端地址和公开域名无需再次登记，保留非默认端口与实际路由裁剪。 */
    @Test
    void usesIngressMetadataWithoutPerServiceLists() {
        var entry = new ForwardedHeadersWebFilter("none",
            ignored -> new ConnectionPeer(new InetSocketAddress(PEER, 80), "http"));
        var request = request("/system/health").header(HttpHeaders.HOST, "internal.test")
            .header("X-Forwarded-For", CLIENT + ", 192.0.2.10").header("X-Forwarded-Host", HOST)
            .header("X-Forwarded-Proto", "https").header("X-Forwarded-Prefix", "/api");
        var result = forward(entry, request, "http://system.example/health");
        assertThat(result.headers().get("X-Forwarded-For")).containsExactly(CLIENT);
        assertThat(result.headers().get("X-Forwarded-Host")).containsExactly(HOST);
        assertThat(result.headers().get("X-Forwarded-Proto")).containsExactly("https");
        assertThat(result.headers().get("X-Forwarded-Port")).containsExactly("8443");
        assertThat(result.headers().get("X-Forwarded-Prefix")).containsExactly("/api/system");
        assertThat(result.headers().headerNames()).doesNotContain("Forwarded", "X-Forwarded-Anything");
        assertThat(result.preserveHost()).isFalse();
    }

    /** 入口保留原始 Host 时仍能还原域名，非法 IP 与多值 Host 不参与还原。 */
    @Test
    void fallsBackOnlyForMissingIngressFields() {
        var entry = new ForwardedHeadersWebFilter("none",
            ignored -> new ConnectionPeer(new InetSocketAddress(PEER, 80), "http"));
        var preserved = request("/health").header(HttpHeaders.HOST, HOST)
            .header("X-Forwarded-For", "2001:db8::7").header("X-Forwarded-Proto", "https");
        var headers = forward(entry, preserved, "http://system.example/health").headers();
        assertThat(headers.get("X-Forwarded-For")).containsExactly("2001:db8::7");
        assertThat(headers.get("X-Forwarded-Host")).containsExactly(HOST);
        var invalid = request("/health").header(HttpHeaders.HOST, HOST)
            .header("X-Forwarded-For", CLIENT + ", invalid").header("X-Forwarded-Host", HOST, HOST);
        var rejected = forward(entry, invalid, "http://system.example/health").headers();
        assertThat(rejected.get("X-Forwarded-For")).containsExactly(PEER);
        assertThat(rejected.getFirst("X-Forwarded-Host")).isNull();
        assertThatIllegalStateException().isThrownBy(() -> new ForwardedHeadersWebFilter("framework"));
    }

    /** 不可信的直连请求不能借转发字段改变实际来源。 */
    @Test
    void usesPhysicalPeerAndDropsUntrustedForwardedAuthority() {
        var request = request("/system/health").header(HttpHeaders.HOST, "untrusted.example")
            .header("X-Forwarded-For", CLIENT).header("X-Forwarded-Host", HOST)
            .header("X-Forwarded-Proto", "https").header("X-Forwarded-Prefix", "/api");
        var result = forward("198.51.100.20", request, "http://system.example/health");
        assertThat(result.headers().get("X-Forwarded-For")).containsExactly("198.51.100.20");
        assertThat(result.headers().get("X-Forwarded-Prefix")).containsExactly("/system");
        assertThat(result.headers().getFirst("X-Forwarded-Host")).isNull();
        assertThat(result.headers().getFirst("X-Forwarded-Proto")).isNull();
        assertThat(result.preserveHost()).isFalse();
    }

    /** 直连 HTTPS 仅允许真实连接协议与公开 Host 组合。 */
    @Test
    void permitsConfiguredDirectTlsOriginButIgnoresClaimedProtocol() {
        var properties = new GatewayProperties.ForwardedHeaders();
        properties.setPublicOrigins(List.of("https://" + HOST));
        var directTls = new ForwardedHeadersWebFilter(properties, null, "none", null,
            ignored -> new ConnectionPeer(new InetSocketAddress("198.51.100.20", 443), "https"));
        var request = request("/health").header(HttpHeaders.HOST, HOST)
            .header("X-Forwarded-For", CLIENT).header("X-Forwarded-Host", "evil.example")
            .header("X-Forwarded-Proto", "http");
        var result = forward(directTls, request, "http://system.example/health");
        assertThat(result.headers().get("X-Forwarded-For")).containsExactly("198.51.100.20");
        assertThat(result.headers().get("X-Forwarded-Host")).containsExactly(HOST);
        assertThat(result.headers().get("X-Forwarded-Proto")).containsExactly("https");
        assertThat(result.preserveHost()).isTrue();

        var directPlain = new ForwardedHeadersWebFilter(properties, null, "none", null,
            ignored -> new ConnectionPeer(new InetSocketAddress("198.51.100.20", 80), "http"));
        var forged = request("/health").header(HttpHeaders.HOST, HOST).header("X-Forwarded-Proto", "https");
        assertThat(forward(directPlain, forged, "http://system.example/health").headers()
            .getFirst("X-Forwarded-Host")).isNull();
    }

    /** 只发布一组标准头，可信路径裁剪参与前缀，非默认端口保留。 */
    @Test
    void regeneratesOneTrustedGroupAfterStockWriters() {
        var request = request("/system/health").header(HttpHeaders.HOST, HOST)
            .header("X-Forwarded-For", "192.0.2.9, " + CLIENT + ", 10.0.0.3")
            .header("X-Forwarded-Host", HOST).header("X-Forwarded-Proto", "https")
            .header("X-Forwarded-Port", "8443").header("X-Forwarded-Prefix", "/api");
        var result = forward(PEER, request, "https://system.example/health");
        assertThat(result.headers().get("X-Forwarded-For")).containsExactly(CLIENT);
        assertThat(result.headers().get("X-Forwarded-Host")).containsExactly(HOST);
        assertThat(result.headers().get("X-Forwarded-Proto")).containsExactly("https");
        assertThat(result.headers().get("X-Forwarded-Port")).containsExactly("8443");
        assertThat(result.headers().get("X-Forwarded-Prefix")).containsExactly("/api/system");
        assertThat(result.headers().headerNames()).doesNotContain("Forwarded", "X-Forwarded-Anything", "X-Forwarded-Ssl");
        assertThat(result.preserveHost()).isTrue();
    }

    /** 重复、超长、非法或全为代理的链不能覆盖物理地址，IPv6 可作为数字客户端地址。 */
    @Test
    void fallsBackForAmbiguousChainsAndSupportsIpv6() {
        for (List<String> chain : List.of(List.<String>of(), List.of(CLIENT, "203.0.113.9"), List.of("invalid"),
                List.of(CLIENT + ","), List.of(CLIENT.repeat(200)), List.of("10.0.0.3, 10.0.0.4"))) {
            var request = request("/health").header("X-Forwarded-For", chain.toArray(String[]::new));
            assertThat(forward(PEER, request, "http://system.example/health").headers().get("X-Forwarded-For"))
                .containsExactly(PEER);
        }
        var request = request("/health").header("X-Forwarded-For", "2001:db8::7");
        assertThat(forward(PEER, request, "http://system.example/health").headers().get("X-Forwarded-For"))
            .containsExactly("2001:db8::7");
    }

    /** authority 白名单、字段单值及显式端口共同约束下游重定向。 */
    @Test
    void discardsUnknownConflictingAndDuplicatedOrigin() {
        for (var values : List.of(List.of("evil.example", "https", "8443"),
                List.of(HOST, "ftp", "8443"), List.of(HOST, "https", "443"),
                List.of(HOST, "https", "08443"), List.of("a@" + HOST, "https", "8443"))) {
            var request = request("/health").header(HttpHeaders.HOST, HOST).header("X-Forwarded-For", CLIENT)
                .header("X-Forwarded-Host", values.get(0)).header("X-Forwarded-Proto", values.get(1))
                .header("X-Forwarded-Port", values.get(2));
            var result = forward(PEER, request, "https://system.example/health");
            assertThat(result.headers().getFirst("X-Forwarded-Host")).isNull();
            assertThat(result.headers().getFirst("X-Forwarded-Proto")).isNull();
            assertThat(result.headers().getFirst("X-Forwarded-Port")).isNull();
            assertThat(result.preserveHost()).isFalse();
        }
        var duplicate = request("/health").header(HttpHeaders.HOST, HOST)
            .header("X-Forwarded-Host", HOST, HOST).header("X-Forwarded-Proto", "https");
        assertThat(forward(PEER, duplicate, "http://system.example/health").preserveHost()).isFalse();
        var rawHost = request("/health").header(HttpHeaders.HOST, "forged.example")
            .header("X-Forwarded-Host", HOST).header("X-Forwarded-Proto", "https");
        var result = forward(PEER, rawHost, "http://system.example/health");
        assertThat(result.headers().get("X-Forwarded-Host")).containsExactly(HOST);
        assertThat(result.preserveHost()).isFalse();
    }

    /** 前缀只信任普通路径段，只有完整的后缀匹配才能确定路由裁剪。 */
    @Test
    void discardsInvalidPrefixesAndOnlyInfersWholePathSegments() {
        for (String invalid : List.of("/api//x", "/api/../x", "/api/%2e", "/api%2fadmin",
                "/api%5cadmin", "/api?x", "/api#x", "/api/")) {
            var request = request("/system/health").header("X-Forwarded-Prefix", invalid);
            assertThat(forward(PEER, request, "http://system.example/health").headers().get("X-Forwarded-Prefix"))
                .containsExactly("/system");
        }
        var root = request("/system").header("X-Forwarded-Prefix", "/api");
        assertThat(forward(PEER, root, "http://system.example/").headers().get("X-Forwarded-Prefix"))
            .containsExactly("/api/system");
        var unrelated = request("/system/wealth").header("X-Forwarded-Prefix", "/api");
        assertThat(forward(PEER, unrelated, "http://system.example/health").headers().get("X-Forwarded-Prefix"))
            .containsExactly("/api");
    }

    /** 配置缺失不是隐式信任；未获知实际 TCP 对端时移除所有意外投影。 */
    @Test
    void usesNoImplicitTrustAndOnlyPublishesForHttp() {
        var properties = new GatewayProperties.ForwardedHeaders();
        var entry = new ForwardedHeadersWebFilter(properties, null, "none", null,
            request -> new ConnectionPeer(new InetSocketAddress(PEER, 443), "http"));
        var request = request("/health").header("X-Forwarded-For", CLIENT);
        assertThat(forward(entry, request, "http://system.example/health").headers().get("X-Forwarded-For"))
            .containsExactly(PEER);
        var http = forward((String) null, request, "http://system.example/health");
        assertThat(http.headers().getFirst("X-Forwarded-For")).isNull();
        assertThat(http.preserveHost()).isFalse();
        var websocket = forward(PEER, request, "wss://system.example/health");
        assertThat(websocket.headers().getFirst("Forwarded")).isNotNull();
        assertThat(websocket.preserveHost()).isTrue();
        assertThat(outbound.supports(HttpHeadersFilter.Type.RESPONSE)).isFalse();
    }

    /** 新行为显式启用，错误的入口策略、代理正则和公开 Origin 启动即失败。 */
    @Test
    void validatesExplicitTransportStrategyAndConfig() {
        var properties = new GatewayProperties.ForwardedHeaders();
        assertThat(properties.isEnabled()).isFalse();
        assertThatIllegalStateException().isThrownBy(() -> new ForwardedHeadersWebFilter(properties, null, "", null));
        assertThatIllegalArgumentException().isThrownBy(() ->
            new ForwardedHeadersWebFilter(properties, "[", "none", null));
        properties.setPublicOrigins(List.of("https://admin.example.test/api"));
        assertThatIllegalArgumentException().isThrownBy(() -> new ForwardedHeadersWebFilter(properties, null, "none", null));
    }

    /** 包装地址与实际连接不同，用来检测过滤器是否改变了认证使用的连接语义。 */
    private static MockServerHttpRequest.BaseBuilder<?> request(String path) {
        return MockServerHttpRequest.get(path).remoteAddress(new InetSocketAddress("10.0.0.99", 443));
    }

    /** 构建显式配置了可信网络与 BFF 公开 Origin 的入口。 */
    private Result forward(String peer, MockServerHttpRequest.BaseBuilder<?> request, String target) {
        var properties = new GatewayProperties.ForwardedHeaders();
        var entry = new ForwardedHeadersWebFilter(properties, "10[.]0[.]0[.][0-9]{1,3}", "none", "https://" + HOST,
            ignored -> peer == null ? null : new ConnectionPeer(new InetSocketAddress(peer, 443), "http"));
        return forward(entry, request, target);
    }

    /** 多个公开登记共享代理规则，各自的非默认端口可以正确转发。 */
    @Test
    void preservesTheSecondRegisteredBffOriginOnlyFromTrustedPeer() {
        var properties = new GatewayProperties.ForwardedHeaders();
        String portalHost = "portal.example.test:9443";
        var origins = List.of("https://" + HOST, "https://" + portalHost);
        String trusted = "10[.]0[.]0[.][0-9]{1,3}";
        var entry = new ForwardedHeadersWebFilter(properties, trusted, "none",
                ignored -> new ConnectionPeer(new InetSocketAddress(PEER, 443), "http"), origins);
        var request = request("/system/health").header(HttpHeaders.HOST, portalHost)
                .header("X-Forwarded-Host", portalHost).header("X-Forwarded-Proto", "https")
                .header("X-Forwarded-Port", "9443").header("X-Forwarded-Prefix", "/api");
        var result = forward(entry, request, "http://system.example/health");
        assertThat(result.headers().get("X-Forwarded-Host")).containsExactly(portalHost);
        assertThat(result.headers().get("X-Forwarded-Proto")).containsExactly("https");
        assertThat(result.headers().get("X-Forwarded-Port")).containsExactly("9443");
        assertThat(result.headers().get("X-Forwarded-Prefix")).containsExactly("/api/system");

        var direct = new ForwardedHeadersWebFilter(properties, trusted, "none",
                ignored -> new ConnectionPeer(new InetSocketAddress("198.51.100.20", 443), "http"), origins);
        var untrusted = forward(direct, request, "http://system.example/health").headers();
        assertThat(untrusted.getFirst("X-Forwarded-Host")).isNull();
        assertThat(untrusted.getFirst("X-Forwarded-Proto")).isNull();
        assertThat(untrusted.getFirst("X-Forwarded-Port")).isNull();
    }

    /** 在出站阶段模拟 SCG 和其他过滤器已经追加标准头。 */
    private Result forward(ForwardedHeadersWebFilter entry, MockServerHttpRequest.BaseBuilder<?> request, String destination) {
        var exchange = MockServerWebExchange.from(request);
        var target = URI.create(destination);
        exchange.getAttributes().put(GATEWAY_ROUTE_ATTR,
            Route.async().id("system").uri(target).predicate(ignored -> true).build());
        exchange.getAttributes().put(GATEWAY_REQUEST_URL_ATTR, target);
        exchange.getAttributes().put(PRESERVE_HOST_HEADER_ATTRIBUTE, true);
        entry.filter(exchange, filtered -> {
            assertThat(filtered.getRequest().getRemoteAddress().getHostString()).isEqualTo("10.0.0.99");
            return Mono.empty();
        }).block();
        var injected = new HttpHeaders();
        injected.add("Forwarded", "for=192.0.2.10;host=spoof.example;proto=ftp");
        injected.add("X-Forwarded-For", "192.0.2.10");
        injected.add("X-Forwarded-Ssl", "on");
        injected.add("X-Forwarded-Anything", "spoofed");
        injected.add("X-Forwarded-Prefix", "/bad");
        var headers = outbound.filter(injected, exchange);
        return new Result(headers, exchange.getAttributeOrDefault(PRESERVE_HOST_HEADER_ATTRIBUTE, false));
    }

    /**
     * 最终出站头以及 Netty 转发原始 Host 的标记。
     *
     * @since 6.1.0
     */
    private record Result(HttpHeaders headers, boolean preserveHost) {
    }
}
