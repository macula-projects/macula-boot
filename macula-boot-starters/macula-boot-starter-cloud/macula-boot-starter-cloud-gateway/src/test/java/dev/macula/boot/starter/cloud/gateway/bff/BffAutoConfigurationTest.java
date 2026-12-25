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

import org.junit.jupiter.api.Test;
import org.redisson.api.RedissonReactiveClient;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.runner.ReactiveWebApplicationContextRunner;
import org.springframework.cloud.gateway.config.GlobalCorsProperties;
import org.springframework.cloud.gateway.handler.FilteringWebHandler;
import org.springframework.cloud.gateway.handler.RoutePredicateHandlerMapping;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.config.annotation.web.reactive.EnableWebFluxSecurity;
import org.springframework.security.oauth2.server.resource.introspection.ReactiveOpaqueTokenIntrospector;
import org.springframework.security.web.server.authorization.ServerAccessDeniedHandler;
import org.springframework.security.web.server.util.matcher.ServerWebExchangeMatcher;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import dev.macula.boot.starter.cloud.gateway.config.GatewayProperties;
import dev.macula.boot.starter.cloud.gateway.security.ResourceServerAuthorizationManager;
import reactor.core.publisher.Flux;

/**
 * 验证 Gateway 默认关闭 BFF 时无需可选的 OAuth2 Client。
 *
 * @author Macula
 * @since 6.1.0
 */
class BffAutoConfigurationTest {

    /** 默认配置可在没有 OAuth2 Client 类库的 WebFlux 应用中加载。 */
    @Test
    void bffDisabledByDefaultWithoutOAuthClientClasses() {
        new ReactiveWebApplicationContextRunner().withConfiguration(AutoConfigurations.of(BffAutoConfiguration.class))
                .withClassLoader(new FilteredClassLoader("org.springframework.security.oauth2.client"))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).doesNotHaveBean(BffRequestBoundaryFilter.class);
                    assertThat(context).doesNotHaveBean(BffOAuth2LoginHandlers.class);
                });
    }

    /** 启用 BFF 时缺少可选 OAuth2 Client 依赖应拒绝启动。 */
    @Test
    void enabledBffRequiresOAuthClientClasses() {
        enabled().withClassLoader(new FilteredClassLoader("org.springframework.security.oauth2.client"))
                .run(context -> assertThat(context).hasFailed()
                        .getFailure().hasRootCauseMessage("Gateway BFF requires spring-security-oauth2-client"));
    }

    /** 原生 WebFlux BFF 装配采用应用提供的 Redis 会话存储。 */
    @Test
    void enabledBffHonorsRepositoryOverride() {
        var repository = mock(RedisBffSessionRepository.class);
        enabled().withBean(RedisBffSessionRepository.class, () -> repository).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(BffRequestBoundaryFilter.class);
            assertThat(context).hasSingleBean(BffOAuth2LoginHandlers.class);
            assertThat(context).getBean(RedisBffSessionRepository.class).isSameAs(repository);
        });
    }

    /** HTTPS 浏览器入口可以装配显式配置的内部 HTTP Token 地址，无需主机白名单。 */
    @Test
    void bindsHttpTokenEndpointWithHttpsBrowserOrigin() {
        enabled().withPropertyValues("macula.gateway.bff.oauth.token-uri=http://macula-cloud-iam:9010/oauth2/token")
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(BffOAuth2LoginHandlers.class);
                    assertThat(context.getBean(BffProperties.class).oauth().tokenUri().toString())
                            .isEqualTo("http://macula-cloud-iam:9010/oauth2/token");
                });
    }

    /** 两条登记从配置属性绑定，保持单一 WebFilter 和安全链。 */
    @Test
    void bindsMultipleRegistrationsWithoutLegacyBeans() {
        base().withPropertyValues(
                "macula.gateway.bff.enabled=true",
                "macula.gateway.bff.clients.admin.origin=https://SPA.EXAMPLE.TEST:5173",
                "macula.gateway.bff.clients.admin.oauth.client-id=admin",
                "macula.gateway.bff.clients.admin.oauth.client-secret=test-only",
                "macula.gateway.bff.clients.admin.oauth.authorization-uri=https://iam.example.test/oauth2/authorize",
                "macula.gateway.bff.clients.admin.oauth.token-uri=https://iam.example.test/oauth2/token",
                "macula.gateway.bff.clients.portal.origin=https://spa.example.test:5174",
                "macula.gateway.bff.clients.portal.oauth.client-id=portal",
                "macula.gateway.bff.clients.portal.oauth.client-secret=test-only",
                "macula.gateway.bff.clients.portal.oauth.authorization-uri=https://iam.example.test/oauth2/authorize",
                "macula.gateway.bff.clients.portal.oauth.token-uri=https://iam.example.test/oauth2/token")
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(BffRequestBoundaryFilter.class)
                            .hasSingleBean(BffClientRegistry.class).doesNotHaveBean(BffSessionService.class);
                    assertThat(context.getBean(BffProperties.class).publicOrigins())
                            .containsExactlyInAnyOrder("https://spa.example.test:5173", "https://spa.example.test:5174");
                });
    }

    /** 显式 HTTP 登记在各 profile 中均可装配，不按环境添加协议特例。 */
    @Test
    void bindsConfiguredHttpInEveryProfile() {
        var local = base().withPropertyValues("macula.gateway.bff.enabled=true",
                "macula.gateway.bff.clients.admin.origin=http://localhost:5900",
                "macula.gateway.bff.clients.admin.oauth.client-id=admin",
                "macula.gateway.bff.clients.admin.oauth.client-secret=test-only",
                "macula.gateway.bff.clients.admin.oauth.authorization-uri=http://localhost:9010/oauth2/authorize",
                "macula.gateway.bff.clients.admin.oauth.token-uri=http://localhost:9010/oauth2/token");
        local.run(context -> assertThat(context).hasNotFailed());
        local.withInitializer(context -> context.getEnvironment().setActiveProfiles("prd"))
                .run(context -> assertThat(context).hasNotFailed());
    }

    /** 退出页为单个可选地址，不需要服务端申请客户端。 */
    @Test
    void bindsOptionalIamLogoutPage() {
        enabled().withPropertyValues("macula.gateway.bff.oauth.logout-uri=http://iam.example.test/logout")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(BffProperties.class).oauth().logoutUri().toString())
                            .isEqualTo("http://iam.example.test/logout");
                });
    }

    /** 提供最小依赖和完整的固定入口配置。 */
    private ReactiveWebApplicationContextRunner enabled() {
        return base().withPropertyValues("macula.gateway.bff.enabled=true", "macula.gateway.bff.origin=https://spa.example.test",
                "macula.gateway.bff.oauth.client-id=fixture",
                "macula.gateway.bff.oauth.client-secret=test-only",
                "macula.gateway.bff.oauth.authorization-uri=https://iam.example.test/oauth2/authorize",
                "macula.gateway.bff.oauth.token-uri=https://iam.example.test/oauth2/token");
    }

    /** 配置 BFF 安全链所需的既有网关依赖。 */
    private ReactiveWebApplicationContextRunner base() {
        return new ReactiveWebApplicationContextRunner().withConfiguration(AutoConfigurations.of(BffAutoConfiguration.class))
                .withUserConfiguration(Security.class)
                .withBean(GatewayProperties.class, GatewayProperties::new)
                .withBean(RedissonReactiveClient.class, () -> mock(RedissonReactiveClient.class))
                .withBean(ReactiveOpaqueTokenIntrospector.class, () -> mock(ReactiveOpaqueTokenIntrospector.class))
                .withBean(ResourceServerAuthorizationManager.class, () -> mock(ResourceServerAuthorizationManager.class))
                .withBean("gatewayIgnoredUrlsMatcher", ServerWebExchangeMatcher.class,
                        () -> exchange -> ServerWebExchangeMatcher.MatchResult.notMatch())
                .withBean("accessDeniedHandler", ServerAccessDeniedHandler.class,
                        () -> (exchange, denied) -> exchange.getResponse().setComplete())
                .withBean(RoutePredicateHandlerMapping.class, () -> new RoutePredicateHandlerMapping(
                        mock(FilteringWebHandler.class), Flux::empty, new GlobalCorsProperties(), new MockEnvironment()));
    }

    /**
     * 提供 BFF 安全链需要的 WebFlux Security 基础装配。
     * @since 6.1.0
     */
    @EnableWebFluxSecurity
    static class Security {
    }
}
