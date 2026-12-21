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

package dev.macula.boot.starter.cloud.alibaba.sentinel;

import dev.macula.boot.starter.feign.config.ExternalFeignConfiguration;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.util.ClassUtils;

import java.util.List;

/**
 * 仅在业务应用显式启用 Sentinel 时提供适配器。各框架由应用选择接入点。
 *
 * @author Rain
 * @since 6.1.0
 */
@AutoConfiguration
public class SentinelAdapterAutoConfiguration {

    /** 为关闭总开关或排除 Sentinel 的应用提供直通执行入口。 */
    @Bean
    @ConditionalOnMissingBean
    SentinelOperations sentinelOperations(Environment environment, ApplicationContext context) {
        boolean enabled = "true".equalsIgnoreCase(environment.getProperty("spring.cloud.sentinel.enabled"))
            && ClassUtils.isPresent("com.alibaba.csp.sentinel.SphU", context.getClassLoader());
        return enabled ? SentinelOperations.enabled() : SentinelOperations.direct();
    }

    /**
     * 适配器独立于管理端口工作，避免仅因类路径含有某个 SDK 就包装它的连接。
     *
     * @since 6.1.0
     */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnProperty(name = "spring.cloud.sentinel.enabled", havingValue = "true")
    @ConditionalOnClass(name = "com.alibaba.csp.sentinel.SphU")
    static class Adapters {
        /**
         * 不为未选择的应用创建监听器。裁剪 SDK 或使用其他配置中心时保持原始拒绝。
         *
         * @since 6.1.0
         */
        @Configuration(proxyBeanMethods = false)
        @ConditionalOnBean(SentinelMockRegistry.Source.class)
        @ConditionalOnClass(name = {"com.alibaba.nacos.api.config.ConfigService",
            "com.alibaba.csp.sentinel.datasource.nacos.NacosDataSource",
            "com.alibaba.cloud.sentinel.datasource.factorybean.NacosDataSourceFactoryBean"})
        static class MockSupport {
            /** 汇总应用显式声明的只读操作。 */
            @Bean
            @ConditionalOnMissingBean
            SentinelMockRegistry sentinelMockRegistry(List<SentinelMockRegistry.Source> declarations) {
                return new SentinelMockRegistry(declarations);
            }

            /** 业务单例就绪后才核实原生订阅，不修改其配置。 */
            @Bean
            @ConditionalOnMissingBean
            SentinelMockSubscription sentinelMockSubscription(SentinelMockRegistry registry,
                    ConfigurableListableBeanFactory beans, Environment environment) {
                return new SentinelMockSubscription(registry, beans, environment);
            }
        }

        /**
         * 子配置隔离可选的 OpenFeign 依赖，显式关闭时保留第三方凭据隔离。
         *
         * @since 6.1.0
         */
        @Configuration(proxyBeanMethods = false)
        @ConditionalOnClass(name = {"dev.macula.boot.starter.feign.config.ExternalFeignConfiguration", "feign.Feign"})
        @ConditionalOnProperty(name = "feign.sentinel.enabled", havingValue = "true", matchIfMissing = true)
        static class ExternalFeign {
            /** 核实唯一已实例化的保护器，用户替换或存在多个候选时不声明 JSON 能力。 */
            static boolean bound(ConfigurableListableBeanFactory beans, SentinelMockRegistry registry) {
                var names = beans.getBeanNamesForType(ExternalFeignConfiguration.Protection.class, false, false);
                return names.length == 1 && beans.getSingleton(names[0]) instanceof SentinelExternalFeignAdapter adapter
                    && adapter.uses(registry);
            }

            /** 仅在专用 Builder 处保护一次。 */
            @Bean
            @ConditionalOnMissingBean(ExternalFeignConfiguration.Protection.class)
            SentinelExternalFeignAdapter sentinelExternalFeignAdapter(SentinelOperations operations, ObjectProvider<SentinelMockRegistry> mocks) {
                return new SentinelExternalFeignAdapter(operations, mocks.getIfUnique());
            }
        }

        /**
         * 在实际调用时登记最外层客户端，保留应用提供的执行入口及异步生命周期。
         *
         * @since 6.1.0
         */
        private record ClientOperations(SentinelOperations delegate, SentinelResourceIntrospector.Adapters resources,
                                        String adapter) implements SentinelOperations {
            /** 同步请求只进入一次 Sentinel。 */
            @Override
            public Scope http(String operation) {
                resources.declareHttp(operation, adapter);
                return delegate.http(operation);
            }

            /** 异步请求仍由原执行入口在完成回调释放。 */
            @Override
            public Scope asyncHttp(String operation) {
                resources.declareHttp(operation, adapter);
                return delegate.asyncHttp(operation);
            }
        }

        /** JDK 调用只包装指定的客户端。 */
        @Bean
        @ConditionalOnMissingBean
        SentinelJdkHttpClient.Factory sentinelJdkHttpClientFactory(
                SentinelOperations delegate, SentinelResourceIntrospector.Adapters resources) {
            var operations = new ClientOperations(delegate, resources, "JdkHttpClient");
            return (operation, client) -> new SentinelJdkHttpClient(operations, operation, client);
        }

        /** 不向应用共享的 RestClient.Builder 注入拦截器。 */
        @Bean
        @ConditionalOnMissingBean
        @ConditionalOnClass(name = "org.springframework.web.client.RestClient")
        SentinelRestClientInterceptor.Factory sentinelRestClientFactory(SentinelOperations delegate,
                SentinelResourceIntrospector.Adapters resources, ObjectProvider<SentinelMockRegistry> mocks) {
            var operations = new ClientOperations(delegate, resources, "RestClient");
            return new SentinelRestClientInterceptor.Factory() {
                /** 常规客户端只标注适配层。 */
                @Override
                public SentinelRestClientInterceptor create(String operation) {
                    return new SentinelRestClientInterceptor(operations, operation);
                }

                /** 外部客户端自己记录协议和方法，直接复用执行入口以免重复登记。 */
                @Override
                public SentinelRestClientInterceptor external(String operation) {
                    return new SentinelRestClientInterceptor(delegate, operation, resources, mocks.getIfUnique());
                }
            };
        }

        /** 每个应用只维护一份有界的适配器元数据。 */
        @Bean
        @ConditionalOnMissingBean
        SentinelResourceIntrospector.Adapters sentinelAdapterResources() {
            return new SentinelResourceIntrospector.Adapters();
        }

        /** 仅应用持有的 HttpClient 5 同步请求使用。 */
        @Bean
        @ConditionalOnMissingBean
        @ConditionalOnClass(name = "org.apache.hc.client5.http.classic.HttpClient")
        SentinelApacheHttpClientAdapter sentinelApacheHttpClientAdapter(
                SentinelOperations delegate, SentinelResourceIntrospector.Adapters resources) {
            var operations = new ClientOperations(delegate, resources, "ApacheHttpClient");
            return new SentinelApacheHttpClientAdapter(operations);
        }

        /** 只保护显式选择的响应式流。 */
        @Bean
        @ConditionalOnMissingBean
        @ConditionalOnClass(name = {"reactor.core.publisher.Mono", "com.alibaba.csp.sentinel.adapter.reactor.SentinelReactorTransformer"})
        SentinelReactorAdapter sentinelReactorAdapter(SentinelResourceIntrospector.Adapters resources) {
            return new SentinelReactorAdapter(resources);
        }

        /** 在消费监听器内按需接入，交由容器决定重试方式。 */
        @Bean
        @ConditionalOnMissingBean
        @ConditionalOnClass(name = "org.apache.rocketmq.spring.core.RocketMQListener")
        SentinelRocketMqAdapter sentinelRocketMqAdapter(SentinelResourceIntrospector.Adapters resources) {
            return new SentinelRocketMqAdapter(resources);
        }

        /** 仅在业务显式引入 gRPC 及官方拦截器时可用。 */
        @Bean
        @ConditionalOnMissingBean
        @ConditionalOnClass(name = {"io.grpc.Channel", "com.alibaba.csp.sentinel.adapter.grpc.SentinelGrpcClientInterceptor",
            "com.alibaba.csp.sentinel.adapter.grpc.SentinelGrpcServerInterceptor"})
        SentinelGrpcAdapter sentinelGrpcAdapter(SentinelResourceIntrospector.Adapters resources) {
            return new SentinelGrpcAdapter(resources);
        }
    }
}
