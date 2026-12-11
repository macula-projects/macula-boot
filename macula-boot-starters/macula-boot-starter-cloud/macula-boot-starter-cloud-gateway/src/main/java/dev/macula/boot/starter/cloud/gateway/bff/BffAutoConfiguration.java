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

import dev.macula.boot.starter.cloud.gateway.config.GatewayAutoConfiguration;
import dev.macula.boot.starter.cloud.gateway.config.GatewayProperties;
import org.redisson.api.RedissonReactiveClient;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ResourceLoader;
import org.springframework.util.ClassUtils;

import java.time.Clock;

/**
 * 按配置启用响应式 Gateway BFF。
 *
 * @author Macula
 * @since 5.0.27
 */
@AutoConfiguration(after = GatewayAutoConfiguration.class)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.REACTIVE)
@ConditionalOnProperty(prefix = "macula.gateway.bff", name = "enabled", havingValue = "true")
@EnableConfigurationProperties(BffProperties.class)
@Import({BffSecurityConfiguration.class, BffAutoConfiguration.LegacyConfiguration.class})
public class BffAutoConfiguration {

    /** 检查业务路径不会被已有前置端点过滤器处理。 */
    @Bean
    @ConditionalOnMissingBean
    BffRequestBoundaryFilter bffRequestBoundaryFilter(BffProperties properties, GatewayProperties gateway) {
        return new BffRequestBoundaryFilter(properties, gateway);
    }

    /** 安装实际路由与出站目的地校验。 */
    @Bean
    @ConditionalOnMissingBean
    BffRouteBoundaryFilter bffRouteBoundaryFilter() {
        return new BffRouteBoundaryFilter();
    }

    /** BFF 启用时装配会话服务并验证可选 OAuth Client 依赖。 */
    @Bean
    @ConditionalOnMissingBean
    BffClientRegistry bffClientRegistry(BffProperties properties, RedissonReactiveClient redis,
            ObjectProvider<BffSessionService> legacyService, ResourceLoader resources) {
        requireOAuthClient(resources);
        return new BffClientRegistry(properties, redis, legacyService);
    }

    /** 启用时要求使用方显式引入可选的 OAuth2 Client 库。 */
    private static void requireOAuthClient(ResourceLoader resources) {
        if (!ClassUtils.isPresent("org.springframework.security.oauth2.client.registration.ClientRegistration",
                resources.getClassLoader())) {
            throw new IllegalStateException("Gateway BFF requires spring-security-oauth2-client");
        }
    }

    /**
     * 旧配置继续以原有 Bean 为扩展点。
     *
     * @since 5.0.27
     */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnProperty(prefix = "macula.gateway.bff", name = "origin")
    static class LegacyConfiguration {

        /** 装配旧配置的共享 Redis 会话存储。 */
        @Bean
        @ConditionalOnMissingBean
        RedisBffSessionRepository redisBffSessionRepository(RedissonReactiveClient redis, BffProperties properties) {
            return new RedisBffSessionRepository(redis, properties);
        }

        /** 装配旧配置的 OAuth 客户端。 */
        @Bean
        @ConditionalOnMissingBean
        BffOAuth2LoginHandlers bffOAuth2LoginHandlers(BffProperties properties, ResourceLoader resources) {
            requireOAuthClient(resources);
            return new BffOAuth2LoginHandlers(properties);
        }

        /** 安装旧配置的会话生命周期管理。 */
        @Bean
        @ConditionalOnMissingBean
        BffSessionService bffSessionService(RedisBffSessionRepository repository, BffOAuth2LoginHandlers oauth,
                BffProperties properties) {
            return new BffSessionService(repository, oauth, properties, Clock.systemUTC());
        }
    }
}
