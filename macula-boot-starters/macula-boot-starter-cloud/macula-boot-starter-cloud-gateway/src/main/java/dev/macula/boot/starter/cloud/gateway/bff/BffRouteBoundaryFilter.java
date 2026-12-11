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

import dev.macula.boot.starter.cloud.gateway.bff.BffRequestBoundaryFilter.RequestKind;
import org.springframework.cloud.client.ServiceInstance;
import org.springframework.cloud.client.loadbalancer.Response;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.cloud.gateway.route.Route;
import org.springframework.cloud.gateway.support.ServerWebExchangeUtils;
import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.net.URI;
import java.util.List;

/**
 * 在向后端写出请求前校验实际 route 与 HTTP 目标。
 *
 * @author Macula
 * @since 5.0.27
 */
public class BffRouteBoundaryFilter implements GlobalFilter, Ordered {

    private static final String LOAD_BALANCED_SCHEME = "lb";

    /** 校验实际写出目标由已选 Gateway 路由产生，确保会话 OAuth 凭据已替换。 */
    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        if (exchange.getAttribute(BffRequestBoundaryFilter.REQUEST_KIND) != RequestKind.API) {
            return chain.filter(exchange);
        }
        Route selected = exchange.getAttribute(BffSessionEndpoints.SELECTED_ROUTE);
        Route route = exchange.getAttribute(ServerWebExchangeUtils.GATEWAY_ROUTE_ATTR);
        URI target = exchange.getAttribute(ServerWebExchangeUtils.GATEWAY_REQUEST_URL_ATTR);
        if (selected == null || selected != route || !isAllowedTarget(exchange, selected.getUri(), target)) {
            return BffRequestBoundaryFilter.reject(exchange, HttpStatus.FORBIDDEN);
        }
        RedisBffSessionRepository.Session session = exchange.getAttribute(BffSessionAuthenticationConverter.SESSION);
        List<String> authorization = exchange.getRequest().getHeaders().getOrEmpty(HttpHeaders.AUTHORIZATION);
        if (session == null || authorization.size() != 1 || authorization.get(0).equalsIgnoreCase("Bearer " + session.access())) {
            return BffRequestBoundaryFilter.reject(exchange, HttpStatus.UNAUTHORIZED);
        }
        exchange.getResponse().beforeCommit(() -> {
            exchange.getResponse().getHeaders().remove(HttpHeaders.SET_COOKIE);
            return Mono.empty();
        });
        return chain.filter(exchange);
    }

    /** 在路由 URL 确定之后、Gateway 的代理写出之前执行。 */
    @Override
    public int getOrder() {
        return Ordered.LOWEST_PRECEDENCE - 2;
    }

    /** 允许固定 HTTP 目标和由 Gateway 负载均衡器解析的 HTTP 服务。 */
    static boolean supports(URI configured) {
        return BffProperties.isHttp(configured) || serviceUri(configured) != null;
    }

    /** 校验固定目标或服务发现返回的实际实例、协议和端口。 */
    private boolean isAllowedTarget(ServerWebExchange exchange, URI configured, URI actual) {
        if (BffProperties.isHttp(configured)) {
            return sameOrigin(configured, actual);
        }
        URI service = serviceUri(configured);
        Response<ServiceInstance> response = exchange.getAttribute(ServerWebExchangeUtils.GATEWAY_LOADBALANCER_RESPONSE_ATTR);
        if (service == null || response == null || !response.hasServer() || !BffProperties.isHttp(actual)) {
            return false;
        }
        ServiceInstance instance = response.getServer();
        String scheme = configured.isOpaque() ? service.getScheme() : (instance.isSecure() ? "https" : "http");
        return service.getHost().equalsIgnoreCase(instance.getServiceId())
                && actual.getHost().equalsIgnoreCase(instance.getHost()) && port(actual) == instance.getPort()
                && actual.getScheme().equals(scheme);
    }

    /** 与 Gateway 一样解析 lb://service 和 lb:http(s)://service。 */
    private static URI serviceUri(URI configured) {
        if (!LOAD_BALANCED_SCHEME.equals(configured.getScheme())) {
            return null;
        }
        URI service = configured.isOpaque() ? URI.create(configured.getSchemeSpecificPart()) : configured;
        if (service.getHost() == null || service.getRawUserInfo() != null || service.getRawFragment() != null
                || (configured.isOpaque() && !BffProperties.isHttp(service))) {
            return null;
        }
        return service;
    }

    /** 比较最终 HTTP scheme、host 和有效端口，拒绝其他传输协议。 */
    private boolean sameOrigin(URI expected, URI actual) {
        return BffProperties.isHttp(actual) && expected.getScheme().equals(actual.getScheme())
                && expected.getHost().equalsIgnoreCase(actual.getHost()) && port(expected) == port(actual);
    }

    /** 把省略的端口映射到 HTTP 协议默认值。 */
    private int port(URI uri) {
        return uri.getPort() >= 0 ? uri.getPort() : ("https".equals(uri.getScheme()) ? 443 : 80);
    }
}
