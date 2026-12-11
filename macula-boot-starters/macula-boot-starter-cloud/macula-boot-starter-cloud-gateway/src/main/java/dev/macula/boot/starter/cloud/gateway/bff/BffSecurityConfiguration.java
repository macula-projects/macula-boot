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

import dev.macula.boot.constants.SecurityConstants;
import dev.macula.boot.starter.cloud.gateway.bff.BffRequestBoundaryFilter.RequestKind;
import dev.macula.boot.starter.cloud.gateway.security.ResourceServerAuthorizationManager;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.cloud.gateway.handler.RoutePredicateHandlerMapping;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.config.web.server.SecurityWebFiltersOrder;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.oauth2.server.resource.authentication.OpaqueTokenReactiveAuthenticationManager;
import org.springframework.security.oauth2.server.resource.introspection.ReactiveOpaqueTokenIntrospector;
import org.springframework.security.oauth2.server.resource.web.server.ServerBearerTokenAuthenticationConverter;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.security.web.server.authentication.AuthenticationWebFilter;
import org.springframework.security.web.server.authorization.ServerAccessDeniedHandler;
import org.springframework.security.web.server.context.NoOpServerSecurityContextRepository;
import org.springframework.security.web.server.savedrequest.NoOpServerRequestCache;
import org.springframework.security.web.server.util.matcher.ServerWebExchangeMatcher;
import org.springframework.security.web.server.util.matcher.ServerWebExchangeMatchers;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 针对已通过同源入口检查的请求启用独立 BFF 安全链。
 *
 * @author Macula
 * @since 5.0.27
 */
@Configuration(proxyBeanMethods = false)
class BffSecurityConfiguration {

    /** 在旧资源服务链之前匹配 BFF，复用原内省和业务 URL 授权。 */
    @Bean
    @Order(-10)
    SecurityWebFilterChain bffSecurityWebFilterChain(ServerHttpSecurity http, BffClientRegistry registry,
            ReactiveOpaqueTokenIntrospector introspector,
            ResourceServerAuthorizationManager authorizationManager, RoutePredicateHandlerMapping routes,
            Environment environment,
            @Qualifier("accessDeniedHandler") ServerAccessDeniedHandler accessDeniedHandler) {
        BffSessionEndpoints handler = new BffSessionEndpoints(registry, routes);
        ServerWebExchangeMatcher ignoredUrls = ignoredUrls(environment);
        // Security 5.7 的资源服务 DSL 不支持自定义认证失败处理，显式装配同一个 Opaque Token 管理器。
        AuthenticationWebFilter authentication = new AuthenticationWebFilter(
                new OpaqueTokenReactiveAuthenticationManager(introspector));
        authentication.setServerAuthenticationConverter(new ServerBearerTokenAuthenticationConverter());
        authentication.setAuthenticationFailureHandler((exchange, failure) -> BffRequestBoundaryFilter.reject(
                exchange.getExchange(), failure instanceof AuthenticationServiceException
                        ? HttpStatus.SERVICE_UNAVAILABLE : HttpStatus.UNAUTHORIZED));
        return http.securityMatcher(exchange -> exchange.getAttributes().containsKey(BffRequestBoundaryFilter.REQUEST_KIND)
                        ? ServerWebExchangeMatcher.MatchResult.match() : ServerWebExchangeMatcher.MatchResult.notMatch())
                .securityContextRepository(NoOpServerSecurityContextRepository.getInstance())
                .requestCache(cache -> cache.requestCache(NoOpServerRequestCache.getInstance()))
                .cors(ServerHttpSecurity.CorsSpec::disable)
                // CSRF 在会话凭据投影之前校验，登出端点单独校验后才删除会话。
                .csrf(ServerHttpSecurity.CsrfSpec::disable)
                .logout(ServerHttpSecurity.LogoutSpec::disable)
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
                .addFilterBefore(new BffSessionAuthenticationConverter(registry), SecurityWebFiltersOrder.AUTHENTICATION)
                .addFilterAt(authentication, SecurityWebFiltersOrder.AUTHENTICATION)
                .addFilterAt((exchange, chain) -> handler.handle(exchange), SecurityWebFiltersOrder.LAST)
                .build();
    }

    /**
     * 只在 BFF 安全链内读取原资源服务的 URL 豁免配置。
     * 会话认证和 CSRF 完成后才允许跳过 URL 角色校验。
     *
     * @param environment Gateway 配置环境
     * @return 当前 BFF 安全链使用的角色豁免匹配器
     */
    private ServerWebExchangeMatcher ignoredUrls(Environment environment) {
        List<String> configured = Binder.get(environment)
                .bind("macula.gateway.security.ignore-urls", Bindable.listOf(String.class))
                .orElse(Collections.emptyList());
        List<String> paths = new ArrayList<>(configured);
        paths.addAll(SecurityConstants.DEFAULT_IGNORE_URLS);
        return ServerWebExchangeMatchers.pathMatchers(paths.toArray(new String[0]));
    }
}
