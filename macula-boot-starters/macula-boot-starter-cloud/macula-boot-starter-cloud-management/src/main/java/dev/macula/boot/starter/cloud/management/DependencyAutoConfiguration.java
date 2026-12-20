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

package dev.macula.boot.starter.cloud.management;

import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.boot.actuate.endpoint.web.annotation.WebEndpoint;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.cloud.gateway.route.RouteLocator;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;
import org.springframework.core.type.AnnotatedTypeMetadata;

import java.util.List;

/**
 * 仅为显式暴露只读依赖快照并已装配管理安全链的应用挂接计量器。
 *
 * @author Macula
 * @since 6.1.0
 */
@AutoConfiguration(afterName = {
    "dev.macula.boot.starter.security.config.ManagementSecurityAutoConfiguration",
    "org.springframework.cloud.gateway.config.GatewayAutoConfiguration",
    "org.springframework.cloud.openfeign.FeignAutoConfiguration"
})
@ConditionalOnClass(WebEndpoint.class)
@ConditionalOnBean(name = "managementSecurityFilterChain")
@ConditionalOnProperty(name = "macula.security.management.enabled", havingValue = "true")
@Conditional(DependencyAutoConfiguration.Exposed.class)
@Import({DruidDependencyCollector.Registration.class, RedisDependencyCollector.Registration.class,
    RocketMqDependencyCollector.Registration.class})
public class DependencyAutoConfiguration {

    /** 使用应用逻辑名区分进程，绝不向采集器传入完整配置。 */
    @Bean
    @ConditionalOnMissingBean
    DependencyRegistry dependencyRegistry(Environment environment) {
        return new DependencyRegistry(environment.getProperty("spring.application.name"));
    }

    /** 暴露受保护的无参读取操作。 */
    @Bean
    @ConditionalOnMissingBean
    DependencyEndpoint dependencyEndpoint(DependencyRegistry registry) {
        return new DependencyEndpoint(registry);
    }

    /**
     * 仅在独立端口显式列出依赖端点时启用，兼容按索引绑定的配置。
     *
     * @since 6.1.0
     */
    static final class Exposed implements Condition {
        /** 排除项优先，避免宽泛的通配配置意外打开新采集。 */
        @Override
        public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
            Environment env = context.getEnvironment();
            int port = env.getProperty("management.server.port", Integer.class, -1);
            Binder binder = Binder.get(env);
            String prefix = "management.endpoints.web.exposure.";
            List<String> exclude = binder.bind(prefix + "exclude", Bindable.listOf(String.class)).orElse(List.of());
            return port > 0 && port != env.getProperty("server.port", Integer.class, 8080)
                && !exclude.contains("*") && !exclude.contains("dependencies")
                && !"none".equalsIgnoreCase(env.getProperty("management.endpoint.dependencies.access"))
                && binder.bind(prefix + "include", Bindable.listOf(String.class)).orElse(List.of()).contains("dependencies");
        }
    }

    /**
     * 避免在没有 Spring Cloud OpenFeign 的应用加载其类型。
     *
     * @since 6.1.0
     */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(name = {"feign.Capability", "org.springframework.cloud.openfeign.FeignClientFactoryBean"})
    static class FeignConfiguration {
        /** 在已有 Feign 客户端传输层采样。 */
        @Bean
        @ConditionalOnMissingBean
        FeignDependencyCollector feignDependencyCollector(DependencyRegistry registry,
                                                         ConfigurableListableBeanFactory factory) {
            return new FeignDependencyCollector(registry, factory);
        }
    }

    /**
     * 只在使用响应式网关并提供路由目录时安装过滤器。
     *
     * @since 6.1.0
     */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(name = {"org.springframework.cloud.gateway.filter.GlobalFilter",
        "org.springframework.cloud.gateway.route.RouteLocator", "org.springframework.web.reactive.DispatcherHandler"})
    @ConditionalOnBean(type = "org.springframework.cloud.gateway.route.RouteLocator")
    static class GatewayConfiguration {
        /** 读取实际路由，保留调用方自定义的过滤器。 */
        @Bean
        @ConditionalOnMissingBean
        GatewayDependencyCollector gatewayDependencyCollector(DependencyRegistry registry, RouteLocator routes) {
            return new GatewayDependencyCollector(registry, routes);
        }
    }
}
