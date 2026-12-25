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

import com.alibaba.cloud.sentinel.datasource.factorybean.NacosDataSourceFactoryBean;
import com.alibaba.csp.sentinel.datasource.nacos.NacosDataSource;
import com.alibaba.csp.sentinel.slots.clusterbuilder.ClusterBuilderSlot;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.boot.actuate.endpoint.web.annotation.WebEndpoint;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;
import org.springframework.util.Assert;
import org.springframework.util.ClassUtils;
import org.springframework.util.function.SingletonSupplier;
import org.springframework.util.StringUtils;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * 仅为已隔离且具备专用安全链的管理端口提供 Sentinel 运行证据。
 *
 * @author Rain
 * @since 6.1.0
 */
@AutoConfiguration(afterName = "dev.macula.boot.starter.security.config.ManagementSecurityAutoConfiguration")
@ConditionalOnClass({WebEndpoint.class, ClusterBuilderSlot.class})
@ConditionalOnBean(name = "managementSecurityFilterChain")
@ConditionalOnProperty(name = "macula.security.management.enabled", havingValue = "true")
@ConditionalOnProperty(name = "spring.cloud.sentinel.enabled", havingValue = "true", matchIfMissing = true)
public class SentinelManagementAutoConfiguration {

    /**
     * 管理链需独立监听。按当前应用的类加载器检测可选的限流回调，端点本身没有写入规则的操作。
     *
     * @param environment 运行环境
     * @param context 用于判断当前服务实际装配的适配器
     * @param beans 提供应用启动后注册的规则数据源
     * @param mocks 当前业务上下文的独立兜底订阅
     * @param proofs 可选的适配器核验信息，不改变原始运行统计
     * @return 当前进程的只读快照
     */
    @Bean
    @ConditionalOnMissingBean
    SentinelSnapshotEndpoint sentinelSnapshotEndpoint(Environment environment, ApplicationContext context,
                                                      ConfigurableListableBeanFactory beans, ObjectProvider<SentinelMockRegistry> mocks,
                                                      ObjectProvider<SentinelResourceProofProvider> proofs) {
        int port = environment.getProperty("management.server.port", Integer.class, -1);
        Assert.state(port > 0 && port != environment.getProperty("server.port", Integer.class, 8080),
            "Sentinel diagnostics require a dedicated management port");
        String adapter = "com.alibaba.csp.sentinel.adapter.";
        boolean parser = hasBean(context, adapter + "spring.webmvc_v6x.callback.RequestOriginParser")
            || hasBean(context, adapter + "spring.webmvc.callback.RequestOriginParser")
            || hasBean(context, adapter + "servlet.callback.RequestOriginParser");
        boolean nacos = ClassUtils.isPresent("com.alibaba.csp.sentinel.datasource.nacos.NacosDataSource", context.getClassLoader())
            && ClassUtils.isPresent("com.alibaba.cloud.sentinel.datasource.factorybean.NacosDataSourceFactoryBean", context.getClassLoader());
        // SCA 在所有单例创建后才注册数据源，读取快照时再查，避免把配置声明当作实际订阅。
        return new SentinelSnapshotEndpoint(environment, parser, hasBean(context, adapter + "gateway.sc.SentinelGatewayFilter"),
            types -> nacos ? bindings(beans, types) : Map.of(),
            SingletonSupplier.of(() -> new SentinelResourceIntrospector(beans, proofs.getIfUnique())),
            context.getClassLoader(), () -> {
                var registry = mocks.getIfUnique();
                if (registry == null || registry.hasJsonContracts() && !jsonEnabled(environment, context, beans, registry)) {
                    return Map.of();
                }
                return registry.snapshot();
            });
    }

    /** 避免仅因静态声明存在就开放返回值配置。缺少可选 SDK 时不加载引用它的配置类。 */
    private static boolean jsonEnabled(Environment environment, ApplicationContext context, ConfigurableListableBeanFactory beans,
                                       SentinelMockRegistry registry) {
        return "true".equalsIgnoreCase(environment.getProperty("spring.cloud.sentinel.enabled"))
            && "true".equalsIgnoreCase(environment.getProperty("feign.sentinel.enabled", "true"))
            && ClassUtils.isPresent("feign.Feign", context.getClassLoader())
            && ClassUtils.isPresent("dev.macula.boot.starter.feign.config.ExternalFeignConfiguration$Protection", context.getClassLoader())
            && SentinelAdapterAutoConfiguration.Adapters.ExternalFeign.bound(beans, registry);
    }

    /** 只读已注册的工厂，不触发新连接。通过 SCA 的标准 JSON 转换器识别规则类型，重复绑定不能作为发布依据。 */
    private static Map<String, String> bindings(ConfigurableListableBeanFactory beans, Set<String> types) {
        var result = new LinkedHashMap<String, String>();
        for (String name : beans.getBeanNamesForType(NacosDataSource.class, false, false)) {
            if (!(beans.getSingleton(name) instanceof NacosDataSourceFactoryBean source) || source.getConverter() == null
                || !StringUtils.hasText(source.getServerAddr()) || !StringUtils.hasText(source.getGroupId())
                || !StringUtils.hasText(source.getDataId()) || StringUtils.hasLength(source.getContextPath())
                || StringUtils.hasLength(source.getEndpoint())) {
                return Map.of();
            }
            for (String type : types) {
                if (beans.getSingleton("sentinel-json-" + type + "-converter") == source.getConverter()) {
                    String namespace = StringUtils.hasLength(source.getNamespace()) ? source.getNamespace() : "public";
                    String digest = SentinelSnapshotEndpoint.bindingDigest(type, source.getServerAddr(), namespace, source.getGroupId(), source.getDataId());
                    if (result.putIfAbsent(type, digest) != null) {
                        return Map.of();
                    }
                }
            }
        }
        return result;
    }

    /** 避免仅凭依赖存在就判定来源控制或网关流控可用，不提前初始化可选 Bean。 */
    private static boolean hasBean(ApplicationContext context, String name) {
        var loader = context.getClassLoader();
        return ClassUtils.isPresent(name, loader)
            && context.getBeanNamesForType(ClassUtils.resolveClassName(name, loader), false, false).length > 0;
    }
}
