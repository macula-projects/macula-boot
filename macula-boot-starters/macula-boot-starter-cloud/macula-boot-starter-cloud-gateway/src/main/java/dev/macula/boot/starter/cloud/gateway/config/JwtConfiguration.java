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

import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.proc.SecurityContext;
import dev.macula.boot.starter.cloud.gateway.security.jwt.KeyStoreSigningKeyProvider;
import dev.macula.boot.starter.cloud.gateway.security.jwt.SigningKeyProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ResourceLoader;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

/**
 * 装配网关下游 JWT 的签名来源与编码器。
 *
 * @author felord.cn
 * @since 1.0.0
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(GatewayProperties.class)
public class JwtConfiguration {

    private final GatewayProperties properties;

    /** 保留手工构造入口，沿用旧默认材料。 */
    public JwtConfiguration() {
        this(new GatewayProperties());
    }

    /** 使用指定网关配置。 */
    @Autowired
    public JwtConfiguration(GatewayProperties properties) {
        this.properties = properties;
    }

    @Bean
    @ConditionalOnMissingBean({SigningKeyProvider.class, JWKSource.class})
    SigningKeyProvider signingKeyProvider(ResourceLoader resources) {
        return new KeyStoreSigningKeyProvider(properties.getJwt(), resources);
    }

    /**
     * 签发器与 JWKS 端点共用启动时加载的密钥。
     *
     * @param provider 签名密钥提供者
     * @return JWK 签名来源
     */
    @Bean
    @ConditionalOnMissingBean(JWKSource.class)
    JWKSource<SecurityContext> jwkSource(SigningKeyProvider provider) {
        RSAKey signingKey = provider.loadSigningKey();
        if (signingKey == null || !signingKey.isPrivate()) {
            throw new IllegalStateException("Gateway SigningKeyProvider 必须返回 RSA 私钥");
        }
        return new ImmutableJWKSet<>(new JWKSet(signingKey));
    }

    /**
     * 编码 Gateway 签发给下游微服务的 JWT。
     *
     * @param jwkSource 已加载的签名来源
     * @return 可覆盖的内部 JWT 编码器
     */
    @Bean
    @ConditionalOnMissingBean(JwtEncoder.class)
    JwtEncoder jwtEncoder(JWKSource<SecurityContext> jwkSource) {
        return new NimbusJwtEncoder(jwkSource);
    }
}
