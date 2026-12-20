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

import feign.AsyncClient;
import feign.Capability;
import feign.Client;
import feign.Request;
import feign.Response;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.cloud.openfeign.FeignClientFactoryBean;
import org.springframework.cloud.openfeign.FeignClientProperties;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.http.HttpStatus;
import org.springframework.util.StringUtils;

import java.net.URI;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * 登记经 OpenFeign 注册的逻辑服务，按传输尝试统计结果。保留用户和 Sentinel 原有的调用处理器。
 * Feign 反射调用 Capability 的扩展方法，类型必须公开。
 *
 * @author Macula
 * @since 6.1.0
 */
public final class FeignDependencyCollector implements Capability {

    private static final String KIND = "FEIGN";
    private static final String LAZY_FACTORY = "feignClientsRegistrarFactoryBean";

    private final DependencyRegistry registry;
    private final Map<Class<?>, Binding> clients = new HashMap<>();

    /**
     * 只扫描客户端工厂的类型和声明信息，不触发延迟客户端初始化。
     *
     * @param registry 当前进程的聚合器
     * @param beans 注册客户端的父容器
     */
    public FeignDependencyCollector(DependencyRegistry registry, ConfigurableListableBeanFactory beans) {
        this.registry = registry;
        for (String name : beans.getBeanDefinitionNames()) {
            try {
                register(beans, name);
            } catch (RuntimeException | LinkageError ignored) {
                // 可选客户端的类型或配置无法确认时不猜测目标，也不输出其配置或异常原文。
            }
        }
    }

    /** 使用注册器已经解析的服务名和 contextId，排除注解或属性指定的直连地址。 */
    private void register(ConfigurableListableBeanFactory beans, String name) {
        var definition = beans.getBeanDefinition(name);
        Class<?> type;
        Binding binding;
        if (definition.getAttribute(LAZY_FACTORY) instanceof FeignClientFactoryBean factory) {
            type = factory.getType();
            // 延迟注册器要等代理创建时才会写入 URL，不能只检查 factory.getUrl()。
            var client = AnnotatedElementUtils.findMergedAnnotation(type, FeignClient.class);
            if (client == null || StringUtils.hasText(client.url())) {
                return;
            }
            binding = new Binding(factory.getContextId(), factory.getName());
        } else if (FeignClientFactoryBean.class.getName().equals(definition.getBeanClassName())) {
            var properties = definition.getPropertyValues();
            if (StringUtils.hasText((String) properties.get("url"))) {
                return;
            }
            type = beans.getType(name, false);
            binding = new Binding((String) properties.get("contextId"), (String) properties.get("name"));
        } else {
            return;
        }
        if (type == null || !DependencyRegistry.validName(binding.alias()) || !DependencyRegistry.validName(binding.service())) {
            return;
        }
        var properties = beans.getBeanProvider(FeignClientProperties.class).getIfAvailable();
        var config = properties == null ? null : properties.getConfig().get(binding.alias());
        if (config != null && StringUtils.hasText(config.getUrl())) {
            return;
        }
        if (clients.size() >= DependencyRegistry.LIMIT) {
            registry.markTruncated();
            return;
        }
        clients.put(type, binding);
        registry.declare(KIND, binding.alias(), binding.service(), "DECLARED");
    }

    /**
     * 包装原有同步传输。重试仍由客户端决定，每次执行只在退出时计量，不读取或关闭响应流。
     *
     * @param client 用户原有的传输
     * @return 保留原始响应和异常的传输
     */
    @Override
    public Client enrich(Client client) {
        return (request, options) -> {
            var binding = resolve(request);
            if (binding == null) {
                return client.execute(request, options);
            }
            long start = System.nanoTime();
            Response result = null;
            try {
                result = client.execute(request, options);
                return result;
            } finally {
                record(binding, start, result);
            }
        };
    }

    /**
     * 异步调用只附加终态监听器，返回原 future，确保调用方的取消能传入底层传输。
     *
     * @param client 原异步传输
     * @return 保持原上下文和取消语义的传输
     */
    @Override
    public AsyncClient<Object> enrich(AsyncClient<Object> client) {
        return (request, options, context) -> {
            var binding = resolve(request);
            if (binding == null) {
                return client.execute(request, options, context);
            }
            long start = System.nanoTime();
            CompletableFuture<Response> result;
            try {
                result = client.execute(request, options, context);
            } catch (RuntimeException | Error ex) {
                record(binding, start, null);
                throw ex;
            }
            result.whenComplete((response, error) -> record(binding, start, response));
            return result;
        };
    }

    /** 动态 URI 参数或拦截器可能覆盖目标。仅用最终请求的 authority 核对声明，不把地址作为统计维度。 */
    private Binding resolve(Request request) {
        try {
            var template = request.requestTemplate();
            var target = template == null ? null : template.feignTarget();
            var binding = target == null ? null : clients.get(target.type());
            if (binding == null || !binding.service().equals(target.name())) {
                return null;
            }
            URI uri = URI.create(request.url());
            return binding.service().equalsIgnoreCase(uri.getRawAuthority()) ? binding : null;
        } catch (RuntimeException ignored) {
            // 自定义 Target 或传输允许非标准请求，采集失败不能影响原请求。
            return null;
        }
    }

    /** 无响应表示异常或取消。HTTP 错误按传输层状态计量，不改变后续解码和回退策略。 */
    private void record(Binding binding, long start, Response response) {
        try {
            boolean failed = response == null || response.status() >= HttpStatus.BAD_REQUEST.value();
            registry.record(KIND, binding.alias(), binding.service(), System.nanoTime() - start, failed);
        } catch (RuntimeException ignored) {
            // 自定义聚合器异常不能覆盖调用结果。
        }
    }

    /**
     * 只保留静态逻辑名，不持有客户端配置或请求。
     *
     * @since 6.1.0
     */
    private record Binding(String alias, String service) {
    }
}
