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

package dev.macula.boot.starter.cloud.gateway.config;

import com.nimbusds.jose.jwk.source.JWKSource;
import dev.macula.boot.starter.cloud.gateway.mfa.SensitiveMfaGlobalFilter;
import dev.macula.boot.starter.cloud.gateway.mfa.SensitiveMfaIamClient;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.security.oauth2.server.resource.autoconfigure.OAuth2ResourceServerProperties;
import org.springframework.boot.test.context.runner.ReactiveWebApplicationContextRunner;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.security.config.web.server.ServerHttpSecurity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * 验证响应式应用引入 Starter 即可装配敏感接口保护和可覆盖的 IAM 客户端。
 *
 * @author Rain
 * @since 6.1.0
 */
class SensitiveMfaAutoConfigurationTest {
    private final ReactiveWebApplicationContextRunner runner = new ReactiveWebApplicationContextRunner()
        .withConfiguration(AutoConfigurations.of(GatewayAutoConfiguration.class))
        .withBean(JWKSource.class, () -> mock(JWKSource.class))
        .withBean("sysRedisTemplate", RedisTemplate.class, () -> mock(RedisTemplate.class))
        .withBean(ServerHttpSecurity.class, ServerHttpSecurity::http)
        .withBean(OAuth2ResourceServerProperties.class, () -> {
            var properties = new OAuth2ResourceServerProperties();
            properties.getOpaquetoken().setIntrospectionUri("https://test.invalid/oauth2/introspect");
            properties.getOpaquetoken().setClientId("test-gateway");
            properties.getOpaquetoken().setClientSecret("test-secret");
            return properties;
        }).withPropertyValues("spring.application.name=sample-gateway");

    /** 业务应用无需组件扫描或额外注册过滤器。 */
    @Test
    void starterConfiguresTheFilterAndClient() {
        runner.withPropertyValues("macula.gateway.protect-urls.sensitive.mobile[0]=/mobile/**")
            .run(context -> {
                assertThat(context).hasSingleBean(SensitiveMfaGlobalFilter.class).hasSingleBean(SensitiveMfaIamClient.class);
                assertThat(context.getBean(SensitiveUrlMatcher.class).match("/mobile/42")).containsOnlyKeys("mobile");
            });
    }

    /** 空规则默认不拦截，平台可以提供兼容的外部客户端。 */
    @Test
    void backsOffWhenPlatformProvidesAnIamClient() {
        var custom = mock(SensitiveMfaIamClient.class);
        runner.withBean("customIamClient", SensitiveMfaIamClient.class, () -> custom).run(context -> {
            assertThat(context).hasSingleBean(SensitiveMfaGlobalFilter.class).hasSingleBean(SensitiveMfaIamClient.class);
            assertThat(context.getBean(SensitiveMfaIamClient.class)).isSameAs(custom);
            assertThat(context.getBean(SensitiveUrlMatcher.class).match("/mobile/42")).isEmpty();
        });
    }
}
