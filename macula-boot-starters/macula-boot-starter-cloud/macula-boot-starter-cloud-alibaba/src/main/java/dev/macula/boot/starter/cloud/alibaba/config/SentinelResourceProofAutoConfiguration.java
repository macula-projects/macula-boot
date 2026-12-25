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

import com.alibaba.cloud.sentinel.feign.SentinelContractHolder;
import com.alibaba.cloud.sentinel.feign.SentinelFeign;
import com.alibaba.csp.sentinel.adapter.spring.webmvc_v6x.SentinelWebInterceptor;
import com.alibaba.csp.sentinel.adapter.spring.webmvc_v6x.config.SentinelWebMvcConfig;
import dev.macula.boot.starter.cloud.alibaba.sentinel.SentinelExternalFeignAdapter;
import dev.macula.boot.starter.cloud.alibaba.sentinel.SentinelResourceProofProvider;
import dev.macula.boot.starter.feign.config.ExternalFeignConfiguration;
import feign.Feign;
import org.springframework.aop.framework.Advised;
import org.springframework.aop.aspectj.AbstractAspectJAdvice;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.cloud.openfeign.FeignClientFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.env.Environment;
import org.springframework.util.ClassUtils;
import org.springframework.web.servlet.handler.MappedInterceptor;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.util.Arrays;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 核实业务容器实际接入的 Sentinel 适配器，不因发现一个接口而替应用打开保护。
 *
 * @author Macula
 * @since 6.1.0
 */
@AutoConfiguration
@ConditionalOnClass(SentinelResourceProofProvider.class)
@ConditionalOnProperty(name = "spring.cloud.sentinel.enabled", havingValue = "true")
public class SentinelResourceProofAutoConfiguration {

    /** 只读本地容器，管理应用与业务应用不能互相借用映射。 */
    @Bean
    @ConditionalOnMissingBean
    SentinelResourceProofProvider sentinelResourceProofProvider(ConfigurableListableBeanFactory beans, Environment environment) {
        return new Proof(beans, environment);
    }

    /**
     * 不访问远端。只核对已创建的客户端上下文和当前业务 MVC 映射。
     *
     * @since 6.1.0
     */
    private static final class Proof implements SentinelResourceProofProvider {
        private final ConfigurableListableBeanFactory beans;
        private final Environment environment;
        private final Map<Class<?>, Boolean> builders = new ConcurrentHashMap<>();

        /** 推迟到管理快照时再读取装配完成的业务容器。 */
        Proof(ConfigurableListableBeanFactory beans, Environment environment) {
            this.beans = beans;
            this.environment = environment;
        }

        /** 仅接入了实际保护器的固定操作可在无流量时配置。 */
        @Override
        public boolean supports(Class<?> type, String name) {
            if (!type.isInterface()) {
                return intercepted(type);
            }
            if (!environment.getProperty("feign.sentinel.enabled", Boolean.class, true)
                || !ClassUtils.isPresent("com.alibaba.cloud.sentinel.feign.SentinelFeign", beans.getBeanClassLoader())) {
                return false;
            }
            return Clients.bound(beans, environment, type, name, builders);
        }

        /** 检查已代理的固定注解埋点，只有注解而没有切面时不放开。 */
        private boolean intercepted(Class<?> type) {
            for (var key : beans.getBeanNamesForType(type, false, false)) {
                if (beans.getSingleton(key) instanceof Advised proxy) {
                    for (var advisor : proxy.getAdvisors()) {
                        if (advisor.getAdvice() instanceof AbstractAspectJAdvice advice
                            && "com.alibaba.csp.sentinel.annotation.aspectj.SentinelResourceAspect"
                                .equals(advice.getAspectJAdviceMethod().getDeclaringClass().getName())) {
                            return true;
                        }
                    }
                }
            }
            return false;
        }

        /** 裁剪了 Servlet 或官方适配器的应用保持原行为。 */
        @Override
        public Web web() {
            var loader = beans.getBeanClassLoader();
            if (!ClassUtils.isPresent("org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping", loader)
                || !ClassUtils.isPresent("com.alibaba.csp.sentinel.adapter.spring.webmvc_v6x.SentinelWebInterceptor", loader)) {
                return null;
            }
            return Mvc.mapping(beans, environment);
        }
    }

    /**
     * 仅访问已建立的 Feign 子上下文，不触发客户端代理的创建。
     *
     * @since 6.1.0
     */
    private static final class Clients {
        /** 官方 Feign 的资源名来自实际契约，不把 URL 覆盖后的物理地址用于规则。 */
        static boolean bound(ConfigurableListableBeanFactory beans, Environment env, Class<?> type, String name,
                             Map<Class<?>, Boolean> builders) {
            var client = AnnotatedElementUtils.findMergedAnnotation(type, FeignClient.class);
            if (client == null || !(beans.getSingleton("feignContext") instanceof FeignClientFactory factory)) {
                return false;
            }
            String id = client.contextId().isBlank() ? client.name() : client.contextId();
            if (!factory.getContextNames().contains(id)) {
                return false;
            }
            if (!client.url().isBlank()) {
                return builders.computeIfAbsent(type, ignored -> {
                    var names = beans.getBeanNamesForType(ExternalFeignConfiguration.Protection.class, false, false);
                    return names.length == 1 && beans.getSingleton(names[0]) instanceof SentinelExternalFeignAdapter
                        && factory.getInstance(id, Feign.Builder.class).getClass().getEnclosingClass() == ExternalFeignConfiguration.class;
                });
            }
            if (env.containsProperty("spring.cloud.openfeign.client.config." + id + ".url")
                || !builders.computeIfAbsent(type, ignored -> factory.getInstance(id, Feign.Builder.class) instanceof SentinelFeign.Builder)) {
                return false;
            }
            for (var method : type.getMethods()) {
                var metadata = SentinelContractHolder.METADATA_MAP.get(type.getName() + Feign.configKey(type, method));
                if (metadata != null) {
                    var template = metadata.template();
                    String target = template.method() + ":http://" + client.name() + client.path() + template.path();
                    if (name.equals(target)) {
                        return true;
                    }
                }
            }
            return false;
        }
    }

    /**
     * MVC 类都隔离在可选依赖边界内。只核实当前业务 DispatcherServlet 的实际映射。
     *
     * @since 6.1.0
     */
    private static final class Mvc {
        /** 适配器 1.8.9 的 MVC v6 直接取最佳匹配路径，方法开关不为资源添加前缀。 */
        static SentinelResourceProofProvider.Web mapping(ConfigurableListableBeanFactory beans, Environment env) {
            if (!(beans.getSingleton("requestMappingHandlerMapping") instanceof RequestMappingHandlerMapping mapping)
                || !(beans.getSingleton("sentinelWebMvcConfig") instanceof SentinelWebMvcConfig config)
                || !(beans.getSingleton("sentinelWebInterceptor") instanceof SentinelWebInterceptor interceptor)
                || interceptor.getClass() != SentinelWebInterceptor.class || config.getUrlCleaner() != null
                || !registered(mapping, interceptor)) {
                return null;
            }
            var paths = new TreeMap<String, String>();
            for (var entry : mapping.getHandlerMethods().keySet()) {
                var methods = entry.getMethodsCondition().getMethods();
                String method = methods.size() == 1 ? methods.iterator().next().name() : "";
                for (String path : entry.getPatternValues()) {
                    // 此版本同一路径多个方法共用资源，不能把影响范围标成其中一种方法。
                    paths.merge(path, method, (left, right) -> "");
                }
            }
            boolean context = config.isContextPathSpecify();
            String prefix = context && beans.getSingleton("servletContext") instanceof jakarta.servlet.ServletContext servlet
                ? servlet.getContextPath() : "";
            boolean forwarded = context && !"none".equalsIgnoreCase(env.getProperty("server.forward-headers-strategy", "none"));
            var endpoints = paths.entrySet().stream().filter(entry -> !entry.getValue().isEmpty())
                .map(entry -> entry.getValue() + ":" + entry.getKey()).toList();
            return new SentinelResourceProofProvider.Web(endpoints, false, prefix, forwarded);
        }

        /** 自定义包含或排除范围不能仅按模板推断具体请求，一律保留原有运行时核验。 */
        static boolean registered(RequestMappingHandlerMapping mapping, SentinelWebInterceptor interceptor) {
            for (var entry : mapping.getAdaptedInterceptors()) {
                if (entry == interceptor) {
                    return true;
                }
                if (entry instanceof MappedInterceptor mapped && mapped.getInterceptor() == interceptor) {
                    var includes = mapped.getIncludePathPatterns();
                    var excludes = mapped.getExcludePathPatterns();
                    return (includes == null || includes.length == 0 || Arrays.asList(includes).contains("/**"))
                        && (excludes == null || excludes.length == 0);
                }
            }
            return false;
        }
    }
}
