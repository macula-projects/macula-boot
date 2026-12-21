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

import dev.macula.boot.starter.cloud.gateway.config.GatewayProperties;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.runner.ReactiveWebApplicationContextRunner;

import java.net.URI;
import java.util.Arrays;
import java.util.HashSet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 验证默认装配和 5.x 兼容的 SPA 登记校验。
 *
 * @author Macula
 * @since 5.0.27
 */
class BffAutoConfigurationTest {

    /** 传统 Gateway 在没有可选 OAuth2 Client 时仍可保持 BFF 关闭。 */
    @Test
    void defaultsToDisabledWithoutOAuthClient() {
        new ReactiveWebApplicationContextRunner()
                .withClassLoader(new FilteredClassLoader("org.springframework.security.oauth2.client"))
                .withConfiguration(AutoConfigurations.of(BffAutoConfiguration.class))
                .run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(BffProperties.class));
    }

    /** 单入口省略开关时保留 S256，显式关闭也必须提供客户端密钥。 */
    @Test
    void bindsPkceOnlyForConfidentialClients() {
        ReactiveWebApplicationContextRunner runner = new ReactiveWebApplicationContextRunner()
                .withUserConfiguration(RegistrationConfiguration.class)
                .withPropertyValues("macula.gateway.bff.enabled=true",
                        "macula.gateway.bff.origin=https://app.example.test",
                        "macula.gateway.bff.oauth.client-id=fixture",
                        "macula.gateway.bff.oauth.authorization-uri=https://iam.example.test/authorize",
                        "macula.gateway.bff.oauth.token-uri=https://iam.example.test/token");
        ReactiveWebApplicationContextRunner confidential = runner
                .withPropertyValues("macula.gateway.bff.oauth.client-secret=fixture-password");
        confidential.run(context -> assertThat(context.getBean(BffProperties.class).oauth().pkceEnabled()).isTrue());
        confidential.withPropertyValues("macula.gateway.bff.oauth.pkce-enabled=true")
                .run(context -> assertThat(context.getBean(BffProperties.class).oauth().pkceEnabled()).isTrue());
        confidential.withPropertyValues("macula.gateway.bff.oauth.pkce-enabled=false")
                .run(context -> assertThat(context.getBean(BffProperties.class).oauth().pkceEnabled()).isFalse());
        runner.withPropertyValues("macula.gateway.bff.oauth.pkce-enabled=false")
                .run(context -> assertThat(context).hasFailed().getFailure()
                        .hasRootCauseMessage("Invalid Gateway BFF OAuth client registration"));
    }

    /**
     * 单独验证 Boot 2.7 构造绑定，不依赖 Redis 或完整安全链。
     * @since 5.0.28
     */
    @EnableConfigurationProperties(BffProperties.class)
    static class RegistrationConfiguration {
    }

    /** 公网 HTTP 和 HTTPS SPA 的内部 HTTP Token 服务不能通过启动校验。 */
    @Test
    void restrictsLocalHttpException() {
        BffProperties.OAuth oauth = new BffProperties.OAuth("fixture", "fixture-password",
                URI.create("http://127.0.0.1:9010/oauth2/authorize"), URI.create("http://iam-local:9000/oauth2/token"),
                new HashSet<>(Arrays.asList("profile")));
        assertThat(oauth.pkceEnabled()).isTrue();
        BffProperties local = new BffProperties(true, URI.create("http://127.0.0.1:5900"), oauth, null, null,
                null, "iam-local");
        assertThat(local.origin()).isEqualTo(URI.create("http://127.0.0.1:5900"));
        assertThatThrownBy(() -> new BffProperties(true, URI.create("https://public.example.test"), oauth,
                null, null, null, "iam-local")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new BffProperties(true, URI.create("http://public.example.test"), oauth,
                null, null, null, "iam-local")).isInstanceOf(IllegalArgumentException.class);
    }

    /** 保护清单加密和业务强制加密分别开启。 */
    @Test
    void metadataPolicyDoesNotEnableBusinessCrypto() {
        GatewayProperties gateway = new GatewayProperties();
        assertThat(gateway.getProtectUrls().isForceCrypto()).isFalse();
        gateway.getProtectUrls().setForceCrypto(true);
        assertThat(gateway.isForceCrypto()).isFalse();
    }
}
