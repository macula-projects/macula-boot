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

import org.springframework.cloud.gateway.handler.RoutePredicateHandlerMapping;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.config.web.server.SecurityWebFiltersOrder;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.oauth2.server.resource.introspection.ReactiveOpaqueTokenIntrospector;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.security.web.server.context.NoOpServerSecurityContextRepository;
import org.springframework.security.web.server.savedrequest.NoOpServerRequestCache;
import org.springframework.security.web.server.authorization.ServerAccessDeniedHandler;
import org.springframework.security.web.server.util.matcher.ServerWebExchangeMatcher;

import dev.macula.boot.starter.cloud.gateway.security.ResourceServerAuthorizationManager;
import dev.macula.boot.starter.cloud.gateway.bff.BffRequestBoundaryFilter.RequestKind;

/**
 * 针对已通过同源入口检查的请求启用独立 BFF 安全链。
 *
 * @author Macula
 * @since 6.1.0
 */
@Configuration(proxyBeanMethods = false)
class BffSecurityConfiguration {

    /** 在旧资源服务链之前匹配 BFF，复用原内省和业务 URL 授权。 */
    @Bean
    @Order(-10)
    SecurityWebFilterChain bffSecurityWebFilterChain(ServerHttpSecurity http, BffSessionService service,
            BffProperties properties, ReactiveOpaqueTokenIntrospector introspector,
            ResourceServerAuthorizationManager authorizationManager, RoutePredicateHandlerMapping routes,
            @Qualifier("gatewayIgnoredUrlsMatcher") ServerWebExchangeMatcher ignoredUrls,
            @Qualifier("accessDeniedHandler") ServerAccessDeniedHandler accessDeniedHandler) {
        var handler = new BffSessionEndpoints(service, properties, routes);
        return http.securityMatcher(exchange -> exchange.getAttributes().containsKey(BffRequestBoundaryFilter.REQUEST_KIND)
                        ? ServerWebExchangeMatcher.MatchResult.match() : ServerWebExchangeMatcher.MatchResult.notMatch())
                .securityContextRepository(NoOpServerSecurityContextRepository.getInstance())
                .requestCache(cache -> cache.requestCache(NoOpServerRequestCache.getInstance()))
                .cors(ServerHttpSecurity.CorsSpec::disable)
                // CSRF 在会话凭据投影之前校验，登出端点单独校验后才删除会话。
                .csrf(ServerHttpSecurity.CsrfSpec::disable)
                .logout(ServerHttpSecurity.LogoutSpec::disable)
                .oauth2ResourceServer(oauth -> oauth
                        .authenticationFailureHandler((exchange, failure) -> BffRequestBoundaryFilter.reject(
                                exchange.getExchange(),
                                failure instanceof AuthenticationServiceException
                                        ? HttpStatus.SERVICE_UNAVAILABLE : HttpStatus.UNAUTHORIZED))
                        .opaqueToken(opaque -> opaque.introspector(introspector)))
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint((exchange, failure) ->
                                BffRequestBoundaryFilter.reject(exchange, HttpStatus.UNAUTHORIZED))
                        .accessDeniedHandler(accessDeniedHandler))
                .authorizeExchange(exchanges -> exchanges
                        .matchers(exchange -> !exchange.<RequestKind>getRequiredAttribute(BffRequestBoundaryFilter.REQUEST_KIND)
                                .requiresResourceAuthentication() ? ServerWebExchangeMatcher.MatchResult.match()
                                        : ServerWebExchangeMatcher.MatchResult.notMatch()).permitAll()
                        .matchers(exchange -> exchange.getAttribute(BffRequestBoundaryFilter.REQUEST_KIND) == RequestKind.SESSION
                                ? ServerWebExchangeMatcher.MatchResult.match()
                                : ServerWebExchangeMatcher.MatchResult.notMatch()).authenticated()
                        // 豁免的是 URL 角色规则。BFF 请求仍须完成前面的会话认证与 CSRF 校验。
                        .matchers(ignoredUrls).authenticated()
                        .anyExchange().access(authorizationManager))
                .addFilterBefore(new BffSessionAuthenticationConverter(service), SecurityWebFiltersOrder.AUTHENTICATION)
                .addFilterAt((exchange, chain) -> handler.handle(exchange), SecurityWebFiltersOrder.LAST)
                .build();
    }
}
