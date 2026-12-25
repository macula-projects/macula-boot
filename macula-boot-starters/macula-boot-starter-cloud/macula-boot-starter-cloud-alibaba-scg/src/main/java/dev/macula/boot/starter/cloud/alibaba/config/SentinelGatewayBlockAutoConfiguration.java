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

package dev.macula.boot.starter.cloud.alibaba.config;

import com.alibaba.cloud.sentinel.gateway.ConfigConstants;
import com.alibaba.cloud.sentinel.gateway.scg.SentinelSCGAutoConfiguration;
import com.alibaba.csp.sentinel.adapter.gateway.sc.SentinelGatewayFilter;
import com.alibaba.csp.sentinel.adapter.gateway.sc.callback.BlockRequestHandler;
import com.alibaba.csp.sentinel.adapter.gateway.sc.callback.DefaultBlockRequestHandler;
import com.alibaba.csp.sentinel.adapter.gateway.sc.callback.GatewayCallbackManager;
import com.alibaba.csp.sentinel.slots.block.BlockException;
import dev.macula.boot.starter.cloud.alibaba.sentinel.SentinelBlockResponse;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.autoconfigure.condition.SearchStrategy;
import org.springframework.cloud.gateway.config.GatewayAutoConfiguration;
import org.springframework.cloud.gateway.handler.RoutePredicateHandlerMapping;
import org.springframework.cloud.gateway.support.ServerWebExchangeUtils;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.context.annotation.Conditional;
import org.springframework.core.type.AnnotatedTypeMetadata;
import org.springframework.util.StringUtils;
import org.springframework.web.reactive.function.server.ServerResponse;
import reactor.core.publisher.Mono;

/**
 * 复用 SCG 的原生 Sentinel 拒绝回调，保留网关过滤器顺序和下游响应。
 *
 * @author Macula
 * @since 6.1.0
 */
@AutoConfiguration(after = {SentinelSCGAutoConfiguration.class, GatewayAutoConfiguration.class})
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.REACTIVE)
@ConditionalOnClass({SentinelGatewayFilter.class, BlockRequestHandler.class, RoutePredicateHandlerMapping.class})
@ConditionalOnProperty(name = "spring.cloud.sentinel.enabled", havingValue = "true", matchIfMissing = true)
@ConditionalOnBean(value = {SentinelGatewayFilter.class, RoutePredicateHandlerMapping.class}, search = SearchStrategy.CURRENT)
public class SentinelGatewayBlockAutoConfiguration {

    /** 由原生异常处理器写出响应。包装在业务异常内的出站拒绝、未命中路由的请求仍交给原异常链。 */
    @Bean
    @ConditionalOnMissingBean
    @Conditional(DefaultGatewayFallback.class)
    BlockRequestHandler sentinelGatewayBlockHandler() {
        return (exchange, failure) -> {
            if (!(failure instanceof BlockException rejection) || exchange.getResponse().isCommitted()
                || exchange.getAttribute(ServerWebExchangeUtils.GATEWAY_ROUTE_ATTR) == null) {
                return Mono.error(failure);
            }
            var result = SentinelBlockResponse.from(rejection);
            return ServerResponse.status(result.status()).contentType(SentinelBlockResponse.CONTENT_TYPE)
                .bodyValue(result.body());
        };
    }

    /**
     * 显式响应或重定向由 Alibaba 装配，保留应用已登记的静态回调。
     *
     * @since 6.1.0
     */
    static class DefaultGatewayFallback implements Condition {

        /** 仅在当前仍为原生默认回调且未配置 fallback 模式时接入。 */
        @Override
        public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
            return GatewayCallbackManager.getBlockHandler().getClass() == DefaultBlockRequestHandler.class
                && !StringUtils.hasText(context.getEnvironment().getProperty(ConfigConstants.GATEWAY_PREFIX + ".fallback.mode"));
        }
    }
}
