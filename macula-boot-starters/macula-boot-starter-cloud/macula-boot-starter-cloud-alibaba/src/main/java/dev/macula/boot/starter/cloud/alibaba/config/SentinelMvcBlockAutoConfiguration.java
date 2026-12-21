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

import com.alibaba.cloud.sentinel.SentinelWebAutoConfiguration;
import com.alibaba.csp.sentinel.adapter.spring.webmvc_v6x.SentinelWebInterceptor;
import com.alibaba.csp.sentinel.adapter.spring.webmvc_v6x.callback.BlockExceptionHandler;
import dev.macula.boot.starter.cloud.alibaba.sentinel.SentinelBlockResponse;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.autoconfigure.condition.SearchStrategy;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.context.annotation.Conditional;
import org.springframework.core.type.AnnotatedTypeMetadata;
import org.springframework.util.StringUtils;

/**
 * 仅为当前 Servlet 业务上下文实际注册的 Sentinel MVC 拦截器提供默认响应。
 *
 * @author Macula
 * @since 6.1.0
 */
@AutoConfiguration(after = SentinelWebAutoConfiguration.class)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnClass({HttpServletResponse.class, SentinelWebInterceptor.class, BlockExceptionHandler.class})
@ConditionalOnBean(value = SentinelWebInterceptor.class, search = SearchStrategy.CURRENT)
public class SentinelMvcBlockAutoConfiguration {

    /** 仅在 Sentinel 拦截器拒绝入口时写一次响应，不接管 Controller、认证链或下游异常。 */
    @Bean
    @ConditionalOnMissingBean
    @Conditional(NoBlockPage.class)
    BlockExceptionHandler sentinelMvcBlockHandler() {
        return (request, response, resource, rejection) -> {
            if (response.isCommitted()) {
                return;
            }
            var result = SentinelBlockResponse.from(rejection);
            response.setStatus(result.status().value());
            response.setContentType(SentinelBlockResponse.CONTENT_TYPE.toString());
            response.getOutputStream().write(result.body());
        };
    }

    /**
     * Spring Cloud Alibaba 在处理器 Bean 缺省时才使用显式配置的跳转页。
     *
     * @since 6.1.0
     */
    static class NoBlockPage implements Condition {

        /** 同时检查 SentinelProperties.getBlockPage() 兼容的旧配置名。 */
        @Override
        public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
            var binder = Binder.get(context.getEnvironment());
            return !StringUtils.hasText(binder.bind("spring.cloud.sentinel.block-page", String.class).orElse(null))
                && !StringUtils.hasText(binder.bind("spring.cloud.sentinel.servlet.block-page", String.class).orElse(null));
        }
    }
}
