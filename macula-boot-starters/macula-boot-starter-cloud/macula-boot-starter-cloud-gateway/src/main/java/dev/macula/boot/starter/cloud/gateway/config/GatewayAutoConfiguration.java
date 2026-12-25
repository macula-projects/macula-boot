/*
 * Copyright (c) 2023 Macula
 *   macula.dev, China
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
import com.nimbusds.jose.proc.SecurityContext;
import dev.macula.boot.starter.cloud.gateway.bff.BffProperties;
import dev.macula.boot.starter.cloud.gateway.crypto.CryptoService;
import dev.macula.boot.starter.cloud.gateway.filter.BodyGlobalFilter;
import dev.macula.boot.starter.cloud.gateway.filter.CryptoGlobalFilter;
import dev.macula.boot.starter.cloud.gateway.filter.ForwardedHeadersWebFilter;
import dev.macula.boot.starter.cloud.gateway.filter.ForwardedRequestHeadersFilter;
import dev.macula.boot.starter.cloud.gateway.filter.GrayscalePublishGlobalFilter;
import dev.macula.boot.starter.cloud.gateway.filter.NimbusJwkSetEndpointFilter;
import dev.macula.boot.starter.cloud.gateway.filter.ProtectUrlsEndpointFilter;
import dev.macula.boot.starter.cloud.gateway.filter.RmOpaqueTokenEndpointFilter;
import dev.macula.boot.starter.cloud.gateway.filter.SignCheckGlobalFilter;
import dev.macula.boot.starter.cloud.gateway.filter.TraceIdGlobalFilter;
import dev.macula.boot.starter.cloud.gateway.mfa.SensitiveMfaGlobalFilter;
import dev.macula.boot.starter.cloud.gateway.mfa.SensitiveMfaIamClient;
import dev.macula.boot.starter.cloud.gateway.mfa.SensitiveMfaProofCache;
import dev.macula.boot.starter.cloud.gateway.security.ResourceServerConfiguration;
import io.micrometer.tracing.Tracer;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.security.oauth2.server.resource.autoconfigure.OAuth2ResourceServerProperties;
import org.springframework.cloud.gateway.filter.headers.TrustedProxies;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.core.env.Environment;
import org.jspecify.annotations.Nullable;
import org.springframework.web.cors.reactive.CorsConfigurationSource;
import org.springframework.web.reactive.function.client.WebClient;

/**
 * <p>
 * <b>ResourceServerConfiguration</b> 作为资源服务的网关配置
 * </p>
 *
 * @author Rain
 * @since 2022-02-19
 */
@AutoConfiguration
@RequiredArgsConstructor
@EnableConfigurationProperties(GatewayProperties.class)
@Import({ResourceServerConfiguration.class, JwtConfiguration.class})
public class GatewayAutoConfiguration {

    /**
     * 启用统一标准转发头时读取真实 TCP 对端和代理元数据。
     *
     * @param properties Gateway 配置
     * @param environment 用于读取服务器和可信代理配置
     * @param bffProperties 已启用的 BFF 登记，可为空
     * @return Gateway 入口过滤器
     */
    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.REACTIVE)
    @ConditionalOnProperty(prefix = "macula.gateway.forwarded-headers", name = "enabled", havingValue = "true")
    public ForwardedHeadersWebFilter forwardedHeadersWebFilter(GatewayProperties properties, Environment environment,
            ObjectProvider<BffProperties> bffProperties) {
        BffProperties bff = bffProperties.getIfAvailable();
        return ForwardedHeadersWebFilter.withBffOrigins(properties.getForwardedHeaders(),
                environment.getProperty(TrustedProxies.PROPERTY),
                environment.getProperty("server.forward-headers-strategy"),
                bff == null ? Set.of() : bff.publicOrigins());
    }

    /**
     * 在常规出站头过滤后覆盖 HTTP 转发元数据。
     *
     * @return Gateway 出站头过滤器
     */
    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.REACTIVE)
    @ConditionalOnProperty(prefix = "macula.gateway.forwarded-headers", name = "enabled", havingValue = "true")
    public ForwardedRequestHeadersFilter forwardedRequestHeadersFilter() {
        return new ForwardedRequestHeadersFilter();
    }

    @Bean
    @ConditionalOnProperty(value = "macula.cloud.gray.enabled", havingValue = "true", matchIfMissing = true)
    public GrayscalePublishGlobalFilter grayscalePublishGlobalFilter(GatewayProperties gatewayProperties) {
        return new GrayscalePublishGlobalFilter(gatewayProperties);
    }

    /**
     * 装配可替换的敏感场景匹配器。配置为空时无匹配结果。
     *
     * @param properties 网关配置
     * @return 敏感场景匹配器
     */
    @Bean
    @ConditionalOnMissingBean
    public SensitiveUrlMatcher sensitiveUrlMatcher(GatewayProperties properties) {
        return new SensitiveUrlMatcher(properties);
    }

    /**
     * 装配默认的受管 IAM 客户端，允许平台提供自己的实现。
     *
     * @param resourceServer OAuth2 资源服务器配置，复用 Token 内省配置
     * @return 敏感业务检查客户端
     */
    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.REACTIVE)
    public SensitiveMfaIamClient sensitiveMfaIamClient(OAuth2ResourceServerProperties resourceServer) {
        var opaque = resourceServer.getOpaquetoken();
        return new SensitiveMfaIamClient(opaque.getIntrospectionUri(), opaque.getClientId(),
            opaque.getClientSecret(), WebClient.builder().build());
    }

    /** 使用 Gateway 共享 Redis 缓存 IAM 已验证通过的证明。 */
    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.REACTIVE)
    public SensitiveMfaProofCache sensitiveMfaProofCache(RedisTemplate<String, Object> redisTemplate) {
        return new SensitiveMfaProofCache(redisTemplate);
    }

    /**
     * 装配 Starter 的敏感接口过滤器。没有配置敏感路径时请求直接进入后续链路。
     *
     * @param matcher 敏感场景匹配器
     * @param properties 请求保护与缓存上限配置
     * @param iam 受管 IAM 客户端
     * @param cache 网关证明缓存
     * @return 敏感接口过滤器
     */
    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.REACTIVE)
    public SensitiveMfaGlobalFilter sensitiveMfaGlobalFilter(SensitiveUrlMatcher matcher, GatewayProperties properties,
            SensitiveMfaIamClient iam, SensitiveMfaProofCache cache) {
        return new SensitiveMfaGlobalFilter(matcher, properties, iam, cache);
    }

    /**
     * 装配带请求体大小限制的缓存过滤器。
     * @param properties 网关配置
     * @return 请求体缓存过滤器
     */
    @Bean
    public BodyGlobalFilter bodyGlobalFilter(GatewayProperties properties) {
        return new BodyGlobalFilter(properties.getMaxCachedBodySize());
    }

    /** 保留已有手工调用入口，使用兼容默认上限。
     * @return 默认请求体缓存过滤器
     */
    public BodyGlobalFilter bodyGlobalFilter() {
        return new BodyGlobalFilter();
    }

    @Bean
    @ConditionalOnBean(CryptoService.class)
    public SignCheckGlobalFilter signCheckGlobalFilter(CryptoService cryptoService, GatewayProperties properties,
                                                       RedisTemplate<String, Object> redisTemplate) {
        return new SignCheckGlobalFilter(cryptoService, properties, redisTemplate);
    }

    @Bean
    @ConditionalOnBean(CryptoService.class)
    public CryptoGlobalFilter cryptoGlobalFilter(CryptoService cryptoService, GatewayProperties properties) {
        return new CryptoGlobalFilter(cryptoService, properties);
    }

    @Bean
    @ConditionalOnBean(CryptoService.class)
    public ProtectUrlsEndpointFilter protectUrlsEndpointFilter(CryptoService cryptoService,
                                                               GatewayProperties properties, @Nullable CorsConfigurationSource corsConfigurationSource) {
        return new ProtectUrlsEndpointFilter(cryptoService, properties, corsConfigurationSource);
    }

    @ConditionalOnBean(JWKSource.class)
    @Bean
    public NimbusJwkSetEndpointFilter nimbusJwkSetEndpointFilter(JWKSource<SecurityContext> jwkSource) {
        return new NimbusJwkSetEndpointFilter(jwkSource);
    }

    /**
     * 装配仅接受资源服务器专用 API Key 的清理入口，直接注入System凭据Redis。
     *
     * @param gatewayProperties 网关配置
     * @param redisTemplate token 缓存
     * @param sysRedisTemplate System发布的回调凭据缓存
     * @return token 清理入口过滤器
     */
    @Bean
    @ConditionalOnProperty(value = "macula.gateway.rm-opaque-token.enabled", havingValue = "true",
            matchIfMissing = true)
    public RmOpaqueTokenEndpointFilter rmOpaqueTokenEndpointFilter(GatewayProperties gatewayProperties,
                                                                   RedisTemplate<String, Object> redisTemplate,
            @Qualifier("sysRedisTemplate") RedisTemplate<String, Object> sysRedisTemplate) {
        return new RmOpaqueTokenEndpointFilter(gatewayProperties, redisTemplate, sysRedisTemplate);
    }

    @Bean
    public TraceIdGlobalFilter traceIdGlobalFilter(ObjectProvider<Tracer> tracerProvider,
                                                   GatewayProperties gatewayProperties) {
        return new TraceIdGlobalFilter(tracerProvider.getIfAvailable(),
            gatewayProperties.isTraceIdResponseHeaderEnabled());
    }
}
