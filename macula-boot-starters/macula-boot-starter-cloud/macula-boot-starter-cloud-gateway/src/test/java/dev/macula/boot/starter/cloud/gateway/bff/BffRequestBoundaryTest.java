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
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.cloud.client.DefaultServiceInstance;
import org.springframework.cloud.client.loadbalancer.DefaultResponse;
import org.springframework.cloud.gateway.route.Route;
import org.springframework.cloud.gateway.support.ServerWebExchangeUtils;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;

import static org.assertj.core.api.Assertions.assertThat;

import dev.macula.boot.starter.cloud.gateway.config.GatewayProperties;
import dev.macula.boot.starter.cloud.gateway.bff.BffRequestBoundaryFilter.RequestKind;
import reactor.core.publisher.Mono;

/**
 * 验证 SPA 的入口、身份来源和出站限制。
 *
 * @author Macula
 * @since 6.1.0
 */
class BffRequestBoundaryTest {

    private static final String HOST = "spa.example.test";
    private static final URI TARGET = URI.create("http://127.0.0.1:8888");

    /** 原 API 入口独立处理，SPA 域名上的业务路径无需逐条登记。 */
    @Test
    void distinguishesLegacyHostFromBrowserHost() {
        var boundary = new BffRequestBoundaryFilter(properties(), new GatewayProperties());
        var old = MockServerWebExchange.from(MockServerHttpRequest.get("/orders")
                .header(HttpHeaders.HOST, "api.example.test").header(HttpHeaders.AUTHORIZATION, "Bearer fixture"));
        boundary.filter(old, exchange -> {
            assertThat(exchange.getAttributes()).doesNotContainKey(BffRequestBoundaryFilter.REQUEST_KIND);
            return Mono.empty();
        }).block();
        var candidate = MockServerWebExchange.from(MockServerHttpRequest.get("/orders").header(HttpHeaders.HOST, HOST));
        boundary.filter(candidate, exchange -> {
            assertThat(exchange.getAttributes()).containsEntry(BffRequestBoundaryFilter.REQUEST_KIND, RequestKind.API);
            return Mono.empty();
        }).block();
    }

    /** 拒绝显式 OAuth 凭据和同站但跨源的凭据请求。 */
    @Test
    void disallowsCredentialsAndSiblingOrigins() {
        var boundary = new BffRequestBoundaryFilter(properties(), new GatewayProperties());
        var bearer = MockServerWebExchange.from(MockServerHttpRequest.get("/orders?access_token=fixture")
                .header(HttpHeaders.HOST, HOST));
        boundary.filter(bearer, ignored -> Mono.error(new AssertionError("explicit credential"))).block();
        assertThat(bearer.getResponse().getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        var sibling = MockServerWebExchange.from(MockServerHttpRequest.get(BffProperties.SESSION)
                .header(HttpHeaders.HOST, HOST).header(HttpHeaders.ORIGIN, "https://sibling.example.test"));
        boundary.filter(sibling, ignored -> Mono.error(new AssertionError("cross origin"))).block();
        assertThat(sibling.getResponse().getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    /** 固定端点方法与统一请求类型，不让错误方法落入普通 API。 */
    @ParameterizedTest
    @CsvSource({"GET, /bff/login, LOGIN", "GET, /bff/oauth2/callback, CALLBACK",
        "GET, /bff/session, SESSION", "POST, /bff/logout, LOGOUT",
        "GET, /gateway/protect/key, METADATA", "GET, /gateway/protect/urls, METADATA",
        "POST, /gateway/protect/key, REJECTED",
        "POST, /bff/session, REJECTED", "GET, /bff/logout, REJECTED", "POST, /bff/login, REJECTED"})
    void classifiesSessionEndpointsOnce(String method, URI path, String expected) {
        var exchange = MockServerWebExchange.from(MockServerHttpRequest.method(HttpMethod.valueOf(method), path)
                .header(HttpHeaders.HOST, HOST));
        boolean rejected = "REJECTED".equals(expected);
        var boundary = new BffRequestBoundaryFilter(properties(), new GatewayProperties());
        boundary.filter(exchange, current -> {
            assertThat(rejected).isFalse();
            assertThat(current.getAttributes()).containsEntry(BffRequestBoundaryFilter.REQUEST_KIND, RequestKind.valueOf(expected));
            return BffRequestBoundaryFilter.reject(current, HttpStatus.OK);
        }).block();
        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(rejected ? HttpStatus.NOT_FOUND : HttpStatus.OK);
    }

    /** 普通编码业务标识保留原路径，歧义分段和本地端点提前拒绝。 */
    @ParameterizedTest
    @CsvSource({"/orders/%E8%AE%A2%E5%8D%95, true", "/orders/%20, true",
        "/orders/a%2Fb, false", "/orders/%2e%2e/x, false", "/orders/a;b=1, false", "/oauth2/%6Awks, false"})
    void limitsAmbiguousPathsAndInfrastructureEndpoints(String path, boolean accepted) {
        var request = MockServerHttpRequest.method(HttpMethod.GET, URI.create(path))
                .header(HttpHeaders.HOST, HOST);
        var exchange = MockServerWebExchange.from(request);
        var boundary = new BffRequestBoundaryFilter(properties(), new GatewayProperties());
        boundary.filter(exchange, current -> {
            assertThat(accepted).isTrue();
            assertThat(current.getRequest().getURI().getRawPath()).isEqualTo(path);
            return BffRequestBoundaryFilter.reject(current, HttpStatus.OK);
        }).block();
        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(accepted ? HttpStatus.OK : HttpStatus.NOT_FOUND);
    }

    /** 校验路由对象与最终实际发送目标，失败时不得进入路由过滤器。 */
    @ParameterizedTest
    @CsvSource({
        "alternate, http://127.0.0.1:8888, http://127.0.0.1:8888/orders",
        "orders, http://127.0.0.1:8889, http://127.0.0.1:8888/orders",
        "orders, http://127.0.0.1:8888, http://127.0.0.1:8889/orders"
    })
    void rejectsUnapprovedDestination(String id, URI routeUri, URI actualUri) {
        var exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/orders"));
        Route selected = Route.async().id("orders").uri(TARGET).predicate(request -> true).build();
        Route observed = "orders".equals(id) && TARGET.equals(routeUri) ? selected
                : Route.async().id(id).uri(routeUri).predicate(request -> true).build();
        exchange.getAttributes().put(BffRequestBoundaryFilter.REQUEST_KIND, RequestKind.API);
        exchange.getAttributes().put(BffSessionEndpoints.SELECTED_ROUTE, selected);
        exchange.getAttributes().put(ServerWebExchangeUtils.GATEWAY_ROUTE_ATTR, observed);
        exchange.getAttributes().put(ServerWebExchangeUtils.GATEWAY_REQUEST_URL_ATTR, actualUri);
        new BffRouteBoundaryFilter().filter(exchange, request -> Mono.error(new AssertionError("unexpected routing"))).block();
        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    /** 只允许指向所选服务实例的最终 HTTP 地址。 */
    @ParameterizedTest
    @CsvSource({"lb://orders, http://127.0.0.1:8888/orders, OK",
        "lb:http://orders, http://127.0.0.1:8888/orders, OK",
        "lb:https://orders, https://127.0.0.1:8888/orders, OK",
        "lb:https://orders, http://127.0.0.1:8888/orders, FORBIDDEN",
        "lb://orders, http://127.0.0.1:8889/orders, FORBIDDEN",
        "lb:ws://orders, http://127.0.0.1:8888/orders, FORBIDDEN"})
    void requiresResolvedLoadBalancerInstance(URI target, URI actual, HttpStatus expected) {
        var exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/orders")
                .header(HttpHeaders.AUTHORIZATION, "Bearer prepared-internal-jwt"));
        Route route = Route.async().id("orders").uri(target).predicate(request -> true).build();
        exchange.getAttributes().put(BffRequestBoundaryFilter.REQUEST_KIND, RequestKind.API);
        exchange.getAttributes().put(BffSessionEndpoints.SELECTED_ROUTE, route);
        exchange.getAttributes().put(ServerWebExchangeUtils.GATEWAY_ROUTE_ATTR, route);
        exchange.getAttributes().put(ServerWebExchangeUtils.GATEWAY_REQUEST_URL_ATTR, actual);
        exchange.getAttributes().put(ServerWebExchangeUtils.GATEWAY_LOADBALANCER_RESPONSE_ATTR,
                new DefaultResponse(new DefaultServiceInstance("one", "orders", "127.0.0.1", 8888, false)));
        exchange.getAttributes().put(BffSessionAuthenticationConverter.SESSION,
                new RedisBffSessionRepository.Session("oauth", "refresh", 0, 0, "csrf"));
        new BffRouteBoundaryFilter().filter(exchange,
                request -> BffRequestBoundaryFilter.reject(request, HttpStatus.OK)).block();
        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(expected);
    }

    /** 保留测试所需的最小固定 Origin 和 OAuth 配置。 */
    static BffProperties properties() {
        URI iam = URI.create("https://iam.example.test");
        return new BffProperties(true, URI.create("https://" + HOST),
                new BffProperties.OAuth("fixture", "fixture-secret", iam.resolve("/oauth2/authorize"),
                        iam.resolve("/oauth2/token"), Set.of()),
                null, null);
    }
}
