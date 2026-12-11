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

import com.fasterxml.jackson.databind.json.JsonMapper;
import dev.macula.boot.starter.cloud.gateway.bff.BffRequestBoundaryFilter.RequestKind;
import org.springframework.cloud.gateway.handler.FilteringWebHandler;
import org.springframework.cloud.gateway.handler.RoutePredicateHandlerMapping;
import org.springframework.cloud.gateway.route.Route;
import org.springframework.cloud.gateway.support.ServerWebExchangeUtils;
import org.springframework.http.HttpCookie;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseCookie;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebHandler;
import org.springframework.web.util.UriComponentsBuilder;
import reactor.core.publisher.Mono;

import java.net.URI;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 处理同源会话端点，或将已授权的业务请求交给 Gateway。
 *
 * @author Macula
 * @since 5.0.27
 */
final class BffSessionEndpoints implements WebHandler {

    static final String SELECTED_ROUTE = BffSessionEndpoints.class.getName() + ".selectedRoute";

    private final BffClientRegistry registry;
    private final RoutePredicateHandlerMapping routes;
    private final JsonMapper mapper = JsonMapper.builder().build();

    /** 创建仅由 BFF 安全链调用的会话端点。 */
    BffSessionEndpoints(BffClientRegistry registry, RoutePredicateHandlerMapping routes) {
        this.registry = registry;
        this.routes = routes;
    }

    /** 在身份授权处理后执行业务端点或继续 Gateway 路由。 */
    @Override
    public Mono<Void> handle(ServerWebExchange exchange) {
        RequestKind kind = exchange.getRequiredAttribute(BffRequestBoundaryFilter.REQUEST_KIND);
        switch (kind) {
            case LOGIN:
                return login(exchange);
            case CALLBACK:
                return callback(exchange);
            case SESSION:
                return session(exchange);
            case LOGOUT:
                return logout(exchange);
            case METADATA:
                return BffRequestBoundaryFilter.reject(exchange, HttpStatus.NOT_FOUND);
            case API:
                return dispatchApi(exchange);
            default:
                return BffRequestBoundaryFilter.reject(exchange, HttpStatus.NOT_FOUND);
        }
    }

    /** 只派发实际匹配的 Gateway HTTP 路由，本地处理器没有回退入口。 */
    private Mono<Void> dispatchApi(ServerWebExchange exchange) {
        // 入口已校验 Host 和 Origin。TLS 在入口代理终止时，仍用公开 Origin 执行 Gateway 的 CORS 判断。
        URI origin = BffClientRegistry.registration(exchange).properties().origin();
        URI browserUri = UriComponentsBuilder.fromUri(exchange.getRequest().getURI())
                .scheme(origin.getScheme()).host(origin.getHost()).port(origin.getPort()).build(true).toUri();
        ServerWebExchange browserExchange = exchange.mutate().request(request -> request.uri(browserUri)).build();
        return routes.getHandler(browserExchange).ofType(FilteringWebHandler.class)
                .switchIfEmpty(Mono.error(new ResponseStatusException(HttpStatus.NOT_FOUND)))
                .flatMap(handler -> {
                    Route route = browserExchange.getAttribute(ServerWebExchangeUtils.GATEWAY_ROUTE_ATTR);
                    if (route == null || !BffRouteBoundaryFilter.supports(route.getUri())) {
                        return BffRequestBoundaryFilter.reject(browserExchange, HttpStatus.NOT_FOUND);
                    }
                    browserExchange.getAttributes().put(SELECTED_ROUTE, route);
                    ServerWebExchange forward = browserExchange.mutate().request(request -> request.headers(headers -> {
                        headers.remove(HttpHeaders.COOKIE);
                        headers.remove(HttpHeaders.ORIGIN);
                    })).build();
                    return handler.handle(forward);
                });
    }

    /** 创建一次性浏览器绑定并发起 IAM 授权。 */
    private Mono<Void> login(ServerWebExchange exchange) {
        BffClientRegistration registration = BffClientRegistry.registration(exchange);
        return registry.service(exchange).beginLogin().flatMap(login -> {
            setCookie(exchange, registration, registration.loginCookie(), login.cookie(), "Lax", BffProperties.LOGIN_TTL);
            return redirect(exchange, URI.create(login.location()));
        }).onErrorResume(error -> error(exchange, error));
    }

    /** 校验 state 与临时 Cookie 后创建全新会话，立即去除回调参数。 */
    private Mono<Void> callback(ServerWebExchange exchange) {
        BffClientRegistration registration = BffClientRegistry.registration(exchange);
        setCookie(exchange, registration, registration.loginCookie(), "", "Lax", Duration.ZERO);
        List<String> code = exchange.getRequest().getQueryParams().get("code");
        List<String> state = exchange.getRequest().getQueryParams().get("state");
        if (code == null || code.size() != 1 || state == null || state.size() != 1
                || exchange.getRequest().getQueryParams().containsKey("error")) {
            return BffRequestBoundaryFilter.reject(exchange, HttpStatus.UNAUTHORIZED);
        }
        return registry.service(exchange)
                .completeLogin(cookie(exchange, registration.loginCookie()), state.get(0), code.get(0))
                .flatMap(id -> {
                    BffProperties properties = registration.properties();
                    setCookie(exchange, registration, registration.sessionCookie(), id, "Strict", properties.absoluteTimeout());
                    return redirect(exchange, properties.origin().resolve("/"));
                }).onErrorResume(error -> error(exchange, error));
    }

    /** 将可信用户标识和会话级 CSRF 值返回给同源 SPA。 */
    private Mono<Void> session(ServerWebExchange exchange) {
        RedisBffSessionRepository.Session session = exchange.getRequiredAttribute(BffSessionAuthenticationConverter.SESSION);
        return exchange.getPrincipal().flatMap(principal -> {
            ServerHttpResponse response = exchange.getResponse();
            response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
            Map<String, String> data = new LinkedHashMap<>();
            data.put("user", principal.getName());
            data.put("csrf", session.csrf());
            return Mono.fromCallable(() -> mapper.writeValueAsBytes(data))
                    .flatMap(body -> response.writeWith(Mono.just(response.bufferFactory().wrap(body))));
        });
    }

    /** 以当前会话的 CSRF 值授权登出并清除浏览器凭据。 */
    private Mono<Void> logout(ServerWebExchange exchange) {
        BffClientRegistration registration = BffClientRegistry.registration(exchange);
        return registry.service(exchange).logout(cookie(exchange, registration.sessionCookie()), csrf(exchange))
                .then(Mono.defer(() -> {
                    setCookie(exchange, registration, registration.sessionCookie(), "", "Strict", Duration.ZERO);
                    return BffRequestBoundaryFilter.reject(exchange, HttpStatus.NO_CONTENT);
                })).onErrorResume(error -> error(exchange, error));
    }

    /** 仅接受单值 CSRF 头，避免代理和框架在重复值中作出不同选择。 */
    static String csrf(ServerWebExchange exchange) {
        List<String> values = exchange.getRequest().getHeaders().getOrEmpty(BffProperties.CSRF_HEADER);
        return values.size() == 1 ? values.get(0) : null;
    }

    /** 仅接受唯一 Cookie 值。 */
    static String cookie(ServerWebExchange exchange, String name) {
        List<HttpCookie> values = exchange.getRequest().getCookies().get(name);
        return values != null && values.size() == 1 ? values.get(0).getValue() : null;
    }

    /** 设置限于本 Host 的安全 Cookie。 */
    private void setCookie(ServerWebExchange exchange, BffClientRegistration registration, String name, String value,
            String sameSite, Duration age) {
        exchange.getResponse().addCookie(ResponseCookie.from(name, value).httpOnly(true).secure(registration.secureCookie())
                .path("/").sameSite(sameSite).maxAge(age).build());
    }

    /** 返回固定配置产生的浏览器跳转地址。 */
    private Mono<Void> redirect(ServerWebExchange exchange, URI url) {
        exchange.getResponse().setStatusCode(HttpStatus.SEE_OTHER);
        exchange.getResponse().getHeaders().setLocation(url);
        return exchange.getResponse().setComplete();
    }

    /** 将端点错误映射为无内部凭据的公开状态。 */
    private Mono<Void> error(ServerWebExchange exchange, Throwable error) {
        exchange.getResponse().setStatusCode(error instanceof ResponseStatusException
                ? ((ResponseStatusException) error).getStatus() : HttpStatus.SERVICE_UNAVAILABLE);
        return exchange.getResponse().setComplete();
    }
}
