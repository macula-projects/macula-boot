/*
 * Copyright (c) 2023-2026 Macula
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

import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.proc.SecurityContext;
import com.nimbusds.jwt.SignedJWT;
import dev.macula.boot.starter.cloud.gateway.filter.NimbusJwkSetEndpointFilter;
import dev.macula.boot.starter.cloud.gateway.security.jwt.KeyStoreSigningKeyProvider;
import dev.macula.boot.starter.cloud.gateway.security.jwt.SigningKeyProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.security.oauth2.resource.OAuth2ResourceServerProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ReactiveWebApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.security.config.annotation.web.reactive.EnableWebFluxSecurity;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import reactor.core.publisher.Mono;

import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class JwtConfigurationTest {

    private static final String MISSING_KEY_STORE = "macula.gateway.jwt.key-store=classpath:missing.jks";
    private static final String DEFAULT_PASSWORD_WARNING = "网关 JWT KeyStore 正在使用默认密码";

    private final ReactiveWebApplicationContextRunner gateway = new ReactiveWebApplicationContextRunner()
        .withConfiguration(AutoConfigurations.of(GatewayAutoConfiguration.class))
        .withUserConfiguration(GatewayDependencies.class)
        .withPropertyValues("spring.security.oauth2.resourceserver.opaquetoken.introspection-uri=http://localhost/introspect",
            "spring.security.oauth2.resourceserver.opaquetoken.client-id=test",
            "spring.security.oauth2.resourceserver.opaquetoken.client-secret=test");

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @ExtendWith(OutputCaptureExtension.class)
    void applicationKeyStoreWarnsOnlyForDefaultPassword(boolean defaultPassword, @TempDir Path directory,
                                                        CapturedOutput output) throws Exception {
        GatewayProperties.Jwt jwt = new GatewayProperties().getJwt();
        if (!defaultPassword) {
            jwt.setKeyStorePassword("test-custom-password");
        }
        Path store = directory.resolve("jwk/jose.jks");
        Files.createDirectories(store.getParent());
        Process keytool = new ProcessBuilder(Paths.get(System.getProperty("java.home"), "bin", "keytool").toString(),
            "-genkeypair", "-alias", jwt.getKeyAlias(), "-keyalg", "RSA", "-keysize", "2048", "-dname", "CN=GatewayTest",
            "-validity", "1", "-storetype", jwt.getKeyStoreType(), "-keystore", store.toString(),
            "-storepass", jwt.getKeyStorePassword(), "-keypass", jwt.getKeyStorePassword(), "-noprompt")
            .inheritIO().start();
        assertThat(keytool.waitFor()).isZero();

        ClassLoader previousLoader = Thread.currentThread().getContextClassLoader();
        try (URLClassLoader testLoader = new URLClassLoader(new URL[] {directory.toUri().toURL()}, previousLoader)) {
            Thread.currentThread().setContextClassLoader(testLoader);
            ReactiveWebApplicationContextRunner runner = gateway.withClassLoader(testLoader);
            if (!defaultPassword) {
                runner = runner.withPropertyValues("macula.gateway.jwt.key-store-password=" + jwt.getKeyStorePassword());
            }
            runner.run(context -> {
                assertThat(context).hasNotFailed().hasSingleBean(SigningKeyProvider.class);
                assertThat(context.getBean(SigningKeyProvider.class)).isInstanceOf(KeyStoreSigningKeyProvider.class);
                assertThat(context.getBean("jwkSource", JWKSource.class)).isSameAs(context.getBean(JWKSource.class));
            });
        } finally {
            Thread.currentThread().setContextClassLoader(previousLoader);
        }
        if (defaultPassword) {
            assertThat(output).contains(DEFAULT_PASSWORD_WARNING);
        } else {
            assertThat(output).doesNotContain(DEFAULT_PASSWORD_WARNING);
        }
    }

    @Test
    void customProviderSignsWithTheKeyPublishedByJwks() throws Exception {
        RSAKey signingKey = new RSAKeyGenerator(2048).keyID("test-provider").generate();
        AtomicInteger loads = new AtomicInteger();
        gateway.withPropertyValues(MISSING_KEY_STORE)
            .withBean(SigningKeyProvider.class, () -> () -> {
                loads.incrementAndGet();
                return signingKey;
            }).run(context -> {
                assertThat(context).hasNotFailed().hasSingleBean(SigningKeyProvider.class).hasSingleBean(JWKSource.class);
                assertThat(context.getBean("jwkSource")).isSameAs(context.getBean(JWKSource.class));

                String token = context.getBean(JwtEncoder.class).encode(JwtEncoderParameters.from(
                    JwsHeader.with(SignatureAlgorithm.RS256).build(), JwtClaimsSet.builder().subject("test").build()))
                    .getTokenValue();
                MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/oauth2/jwks"));
                context.getBean(NimbusJwkSetEndpointFilter.class)
                    .filter(exchange, current -> Mono.error(new AssertionError("JWKS request passed through")))
                    .block(Duration.ofSeconds(5));
                JWKSet published = JWKSet.parse(exchange.getResponse().getBodyAsString().block(Duration.ofSeconds(5)));
                assertThat(published.getKeys()).containsExactly(signingKey.toPublicJWK());
                RSAKey publicKey = (RSAKey) published.getKeys().get(0);
                assertThat(SignedJWT.parse(token).verify(new RSASSAVerifier(publicKey))).isTrue();
                assertThat(loads.get()).isEqualTo(1);
            });
    }

    @Test
    void customJwkSourceBypassesDefaultProvider() throws Exception {
        RSAKey signingKey = new RSAKeyGenerator(2048).generate();
        gateway.withPropertyValues(MISSING_KEY_STORE).withUserConfiguration(CustomSource.class)
            .withBean(RSAKey.class, () -> signingKey).run(context -> {
                assertThat(context).hasNotFailed().hasSingleBean(JWKSource.class)
                    .hasSingleBean(JwtEncoder.class).hasSingleBean(NimbusJwkSetEndpointFilter.class)
                    .doesNotHaveBean(SigningKeyProvider.class);
                assertThat(context.getBean(JWKSource.class)).isSameAs(context.getBean("customSource"));
            });
    }

    @Test
    void invalidKeyStoreFailsStartup() {
        gateway.withPropertyValues(MISSING_KEY_STORE).run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).hasRootCauseMessage(
                "JWT KeyStore 加载失败，请检查资源、类型、密码和 RSA 私钥别名");
        });
    }

    @Test
    void publicKeyFromProviderFailsStartup() throws Exception {
        RSAKey publicKey = new RSAKeyGenerator(2048).generate().toPublicJWK();
        gateway.withBean(SigningKeyProvider.class, () -> () -> publicKey).run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).hasRootCauseMessage("Gateway SigningKeyProvider 必须返回 RSA 私钥");
        });
    }

    @Configuration(proxyBeanMethods = false)
    @EnableWebFluxSecurity
    @EnableConfigurationProperties(OAuth2ResourceServerProperties.class)
    static class GatewayDependencies {

        @Bean({"redisTemplate", "sysRedisTemplate"})
        RedisTemplate<String, Object> redisTemplate() {
            return new RedisTemplate<String, Object>() {
                @Override
                public void afterPropertiesSet() {
                    // 此处仅装配 Gateway Bean，无需连接 Redis。
                }
            };
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class CustomSource {

        @Bean
        JWKSource<SecurityContext> customSource(RSAKey signingKey) {
            return new ImmutableJWKSet<>(new JWKSet(signingKey));
        }
    }
}
