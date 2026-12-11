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
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

import java.util.ArrayList;

/**
 * 在资源服务器认证前，把经过浏览器边界校验的会话转换为服务端 Bearer 请求。
 *
 * @author Macula
 * @since 5.0.27
 */
final class BffSessionAuthenticationConverter implements WebFilter {

    static final String SESSION = BffSessionAuthenticationConverter.class.getName() + ".session";

    private final BffClientRegistry registry;

    /** 创建仅适用于 BFF 安全链的会话凭据转换器。 */
    BffSessionAuthenticationConverter(BffClientRegistry registry) {
        this.registry = registry;
    }

    /** 对业务 API 与会话状态投影可信凭据，复用原有内省及安全主体。 */
    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        RequestKind kind = exchange.getRequiredAttribute(BffRequestBoundaryFilter.REQUEST_KIND);
        if (!kind.requiresResourceAuthentication()) {
            return chain.filter(exchange);
        }
        ServerHttpRequest request = exchange.getRequest();
        HttpMethod method = request.getMethod();
        boolean unsafe = !HttpMethod.GET.equals(method) && !HttpMethod.HEAD.equals(method);
        BffClientRegistration registration = BffClientRegistry.registration(exchange);
        return registry.service(exchange).authenticate(BffSessionEndpoints.cookie(exchange, registration.sessionCookie()),
                unsafe, BffSessionEndpoints.csrf(exchange))
                .onErrorMap(error -> error instanceof ResponseStatusException ? error
                        : BffSessionService.failure(HttpStatus.SERVICE_UNAVAILABLE))
                .flatMap(session -> {
                    exchange.getAttributes().put(SESSION, session);
                    ServerHttpRequest projected = request.mutate().headers(headers -> {
                        headers.setBearerAuth(session.access());
                        // 客户端来源和代理身份头不能从会话边界传入后端。
                        new ArrayList<>(headers.keySet()).stream().filter(name -> name.regionMatches(true, 0,
                                "X-Forwarded-", 0, "X-Forwarded-".length())
                                || name.equalsIgnoreCase("Forwarded")).forEach(headers::remove);
                        headers.remove(BffProperties.CSRF_HEADER);
                    }).build();
                    return chain.filter(exchange.mutate().request(projected).build());
                });
    }
}
