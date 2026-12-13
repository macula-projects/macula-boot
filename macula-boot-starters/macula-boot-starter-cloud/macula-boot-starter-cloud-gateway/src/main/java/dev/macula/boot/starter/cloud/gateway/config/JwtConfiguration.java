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

    /**
     * 在应用未提供密钥加载器或完整 JWK 来源时注册 KeyStore 加载器。
     *
     * @param properties 网关配置
     * @param resources 应用资源加载器
     * @return 默认签名密钥加载器
     */
    @Bean
    @ConditionalOnMissingBean({SigningKeyProvider.class, JWKSource.class})
    SigningKeyProvider signingKeyProvider(GatewayProperties properties, ResourceLoader resources) {
        return new KeyStoreSigningKeyProvider(properties.getJwt(), resources);
    }

    /**
     * 签名和 JWKS 端点共用启动时加载的密钥，避免每次请求重读 KeyStore。
     *
     * @param keys 签名密钥加载器
     * @return 不可变 JWK 来源
     */
    @Bean
    @ConditionalOnMissingBean(JWKSource.class)
    JWKSource<SecurityContext> jwkSource(SigningKeyProvider keys) {
        RSAKey signingKey = keys.loadSigningKey();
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
