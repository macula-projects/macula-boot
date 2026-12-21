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

import com.alibaba.csp.sentinel.EntryType;
import com.alibaba.csp.sentinel.ResourceTypeConstants;
import com.alibaba.csp.sentinel.annotation.SentinelResource;
import com.alibaba.csp.sentinel.config.SentinelConfig;
import com.alibaba.csp.sentinel.slotchain.ResourceWrapper;
import dev.macula.boot.starter.cloud.alibaba.sentinel.SentinelResourceMetadata.ExternalApi;
import dev.macula.boot.starter.cloud.alibaba.sentinel.SentinelResourceMetadata.Kind;
import dev.macula.boot.starter.feign.config.ExternalFeignConfiguration;
import dev.macula.boot.starter.feign.external.ExternalFeignClient;
import dev.macula.boot.starter.feign.external.ExternalOperation;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.util.ClassUtils;
import org.springframework.util.ReflectionUtils;
import org.springframework.web.bind.annotation.RequestMapping;

import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * 合并静态声明与实际节点。仅已知的逻辑服务及路径模板可以保留 Feign 资源的完整名称。
 *
 * @author Rain
 * @since 6.1.0
 */
final class SentinelResourceIntrospector {
    private static final int LIMIT = 256;
    private static final Pattern ALIAS = Pattern.compile("[a-zA-Z][a-zA-Z0-9_-]{0,95}");
    private static final Pattern METHOD = Pattern.compile("GET|HEAD|POST|PUT|DELETE|PATCH|OPTIONS|TRACE");
    private static final Pattern PATH = Pattern.compile("/(?:[\\w.~/\\-]|\\{[\\w.-]+})*");
    private static final Pattern ID = Pattern.compile("[\\p{L}_][\\p{L}\\d_:.#/$-]{0,191}");
    private static final Pattern DYNAMIC = Pattern.compile("(?i)(?:^|/)(?:\\d+|[a-f0-9-]{24,}|[A-Za-z0-9_-]{40,})(?:/|$)");
    private final Map<String, SentinelResourceMetadata> declarations = new LinkedHashMap<>();
    private final Set<String> verified = new LinkedHashSet<>();
    private final Set<String> declared = new HashSet<>();
    private SentinelResourceProofProvider proof;
    private boolean truncated;
    private boolean dubbo;
    private Adapters adapters;

    /**
     * 显式接入点在创建或首次调用时登记，运行期只读固定名称，冲突永久降为待识别。
     *
     * @since 6.1.0
     */
    static final class Adapters {
        private final Map<String, SentinelResourceMetadata> items = new ConcurrentHashMap<>();
        private volatile boolean truncated;

        /** 普通客户端没有外部目标声明，不能根据操作名推断归属。 */
        void declareHttp(String operation, String adapter) {
            declareHttp(operation, adapter, null);
        }

        /** 仅显式指定的外部客户端提供请求协议与方法，登记不产生 Sentinel 节点。 */
        void declareHttp(String operation, String adapter, ExternalApi api) {
            String name = "http." + operation;
            // 已知客户端的频繁调用只读一次。首次登记和同名冲突仍在同一锁内检查总量和已有记录。
            var existing = items.get(name);
            if (existing != null && (existing.kind() == Kind.UNKNOWN
                || existing.kind() == Kind.OUTBOUND && adapter.equals(existing.adapter())
                    && (api == null ? existing.externalApis().isEmpty() : existing.externalApis().contains(api)))) {
                return;
            }
            if (SentinelOperations.Active.validOperation(operation)) {
                declare(new SentinelResourceMetadata(name, Kind.OUTBOUND, adapter, null, null, null, List.of(),
                    api == null ? List.of() : List.of(api)));
            }
        }

        /** 按应用限量保留元数据，不保留调用方对象。 */
        void declare(String name, Kind kind, String adapter) {
            declare(new SentinelResourceMetadata(name, kind, adapter, null, null, null, List.of()));
        }

        /** 相同外部操作合并有限个接口变体，客户端或方向冲突仍按原约定停止识别。 */
        private synchronized void declare(SentinelResourceMetadata item) {
            String name = item.name();
            var previous = items.get(name);
            if (previous == null && items.size() >= LIMIT) {
                truncated = true;
            } else if (previous == null) {
                items.put(name, item);
            } else if (previous.kind() != item.kind() || !previous.adapter().equals(item.adapter())) {
                items.put(name, unknown(name));
            } else if (!previous.externalApis().isEmpty() || !item.externalApis().isEmpty()) {
                var merged = mergeApis(previous, item);
                truncated |= merged == null;
                items.put(name, merged == null ? previous : merged);
            }
        }

        /** 仅返回已登记的不可变元数据。 */
        SentinelResourceMetadata find(String name) {
            return name == null ? null : items.get(name);
        }
    }

    /** 无 Spring 容器时仍支持读取 Sentinel 自身的资源类型。 */
    SentinelResourceIntrospector() {
    }

    /** 单例就绪后只扫描一次。读取已注册类型和已实例化的单例，绝不创建 Feign 代理。 */
    SentinelResourceIntrospector(ConfigurableListableBeanFactory beans) {
        this(beans, null);
    }

    /** 仅在受保护的管理快照中核对绑定。兼容旧的静态发现入口。 */
    SentinelResourceIntrospector(ConfigurableListableBeanFactory beans, SentinelResourceProofProvider proof) {
        this.proof = proof;
        dubbo = ClassUtils.isPresent("com.alibaba.csp.sentinel.adapter.dubbo3.SentinelDubboConsumerFilter", beans.getBeanClassLoader());
        boolean feign = ClassUtils.isPresent("org.springframework.cloud.openfeign.FeignClient", beans.getBeanClassLoader())
            && ClassUtils.isPresent("org.springframework.web.bind.annotation.RequestMapping", beans.getBeanClassLoader());
        if (feign) {
            for (String name : beans.getBeanDefinitionNames()) {
                var def = beans.getBeanDefinition(name);
                if ("org.springframework.cloud.openfeign.FeignClientFactoryBean".equals(def.getBeanClassName())
                    || def.getAttribute("feignClientsRegistrarFactoryBean") != null) {
                    readType(beans, name, true);
                }
            }
        }
        for (String name : beans.getSingletonNames()) {
            var bean = beans.getSingleton(name);
            if (bean instanceof Adapters registered) {
                adapters = registered;
            }
            if (bean instanceof SentinelResourceMetadataProvider provider) {
                try {
                    for (var item : provider.resources()) {
                        register(item);
                        if (truncated) {
                            break;
                        }
                    }
                } catch (RuntimeException | LinkageError ex) {
                    truncated = true;
                }
            }
            if (bean != null && !bean.getClass().getName().startsWith("org.springframework.")) {
                readType(beans, name, false);
            }
        }
    }

    /** 不读取实参；自定义注解并不保证切面实际传入全部形参，索引必须单独声明。 */
    private void readType(ConfigurableListableBeanFactory beans, String name, boolean feign) {
        try {
            var type = beans.getType(name, false);
            if (type == null) {
                return;
            }
            if (feign) {
                FeignDeclarations.read(type, this);
            } else {
                ReflectionUtils.doWithMethods(ClassUtils.getUserClass(type), method -> {
                    var tag = method.getDeclaredAnnotation(SentinelResource.class);
                    if (tag != null && !tag.value().isBlank()) {
                        var entry = new SentinelResourceMetadata(tag.value(), Kind.CUSTOM, "SentinelResource", null, null, null, List.of());
                        int flags = method.getModifiers();
                        if (Modifier.isPublic(flags) && !Modifier.isStatic(flags) && !Modifier.isFinal(flags)) {
                            registerBound(ClassUtils.getUserClass(type), entry);
                        } else {
                            // 同一类上其他方法存在切面，不能证明这个方法也能被 Spring 代理。
                            register(entry);
                        }
                    }
                }, ReflectionUtils.USER_DECLARED_METHODS);
            }
        } catch (RuntimeException | LinkageError ignored) {
            // 可选类不可解析时不提供声明，运行节点仍可按内置类型显示。
        }
    }

    /** 严格限制可展示名称；无法安全表达的资源既不改名也不作为发布候选。 */
    private static boolean safeName(String name) {
        if (name == null || name.isBlank() || name.length() > LIMIT || name.contains("..") || name.contains("//")
            || DYNAMIC.matcher(name).find()) {
            return false;
        }
        return ID.matcher(name).matches() && !name.contains("/") || safePath(name) || method(name) != null && safePath(path(name));
    }

    /** 只接受静态 MVC 模板，排除可能含动态值的地址。 */
    static boolean safePath(String path) {
        return path != null && path.length() <= LIMIT && !path.contains("//") && !path.contains("..")
            && PATH.matcher(path).matches() && !DYNAMIC.matcher(path).find();
    }

    /** 获取适配器记录的 HTTP 方法，没有方法前缀时不猜测。 */
    private static String method(String name) {
        int index = name.indexOf(":/");
        return index > 0 && METHOD.matcher(name.substring(0, index)).matches() ? name.substring(0, index) : null;
    }

    /** 保留未拼接实际参数的路径模板。 */
    private static String path(String name) {
        return name.substring(name.indexOf(":/") + 1);
    }

    /** 不同方法可以共用一个规则名。没有一致的外部声明时只保留调用方式。 */
    private static SentinelResourceMetadata mergeApis(SentinelResourceMetadata first, SentinelResourceMetadata second) {
        var variants = new ArrayList<ExternalApi>();
        if (!first.externalApis().isEmpty() && !second.externalApis().isEmpty()) {
            variants.addAll(first.externalApis());
            for (var api : second.externalApis()) {
                if (!variants.contains(api)) {
                    variants.add(api);
                }
            }
            if (variants.size() > ExternalApi.LIMIT) {
                return null;
            }
        }
        return new SentinelResourceMetadata(first.name(), first.kind(), first.adapter(), first.service(),
            first.method(), first.path(), first.parameterIndexes(), variants);
    }

    /** 同名多来源有冲突时不选第一条。允许显式提供者为同一个埋点补充参数位置。 */
    void register(SentinelResourceMetadata item) {
        if (item == null || item.kind() == null || item.name() == null || item.name().length() > LIMIT
            || item.adapter() == null || !ALIAS.matcher(item.adapter()).matches()
            || item.service() != null && !ALIAS.matcher(item.service()).matches()
            || item.path() != null && !safePath(item.path())
            || item.method() != null && !METHOD.matcher(item.method()).matches()
            || item.parameterIndexes().size() > 32 || item.parameterIndexes().stream().anyMatch(i -> i < 0 || i >= LIMIT)) {
            return;
        }
        boolean logical = item.kind() == Kind.OUTBOUND && item.service() != null && item.method() != null && item.path() != null
            && item.name().equals(item.method() + ":http://" + item.service() + item.path());
        if (!logical && !safeName(item.name())) {
            return;
        }
        if (declarations.size() >= LIMIT && !declarations.containsKey(item.name())) {
            truncated = true;
            return;
        }
        declarations.merge(item.name(), item, (old, next) -> {
            if (old.equals(next)) {
                return old;
            }
            if (old.kind() == Kind.OUTBOUND && next.kind() == Kind.OUTBOUND && "ExternalFeign".equals(old.adapter())
                && old.adapter().equals(next.adapter()) && old.service() == null && next.service() == null
                && old.path() == null && next.path() == null && old.method() == null && next.method() == null
                && old.parameterIndexes().equals(next.parameterIndexes())) {
                var merged = mergeApis(old, next);
                truncated |= merged == null;
                return merged == null ? old : merged;
            }
            if (old.kind() == Kind.CUSTOM && next.kind() == Kind.CUSTOM) {
                if ("SentinelResource".equals(old.adapter()) && old.parameterIndexes().isEmpty()) {
                    return next;
                }
                if ("SentinelResource".equals(next.adapter()) && next.parameterIndexes().isEmpty()) {
                    return old;
                }
            }
            return unknown(old.name());
        });
    }

    /** 方向与证据不足时仍然允许查看已脱敏的基础监控。 */
    private static SentinelResourceMetadata unknown(String name) {
        return new SentinelResourceMetadata(name, Kind.UNKNOWN, "Unknown", null, null, null, List.of());
    }

    /** 资源分类需与真实 EntryType 一致。普通 OUT 不等于 HTTP 客户端。 */
    SentinelResourceMetadata describe(ResourceWrapper resource, boolean gateway) {
        String name = resource.getName();
        var known = declarations.get(name);
        boolean incoming = resource.getEntryType() == EntryType.IN;
        int type = resource.getResourceType();
        var registered = adapters == null ? null : adapters.find(name);
        if (registered != null) {
            // HTTP 适配层使用 COMMON_WEB。不能把同名的 Feign 声明、其他适配器或反向资源归给它。
            if (registered.kind() == Kind.OUTBOUND && name.startsWith("http.") && safeName(name)) {
                return !incoming && type == ResourceTypeConstants.COMMON_WEB && known == null ? registered : unknown(name);
            }
            if (known != null && !known.equals(registered) || type != ResourceTypeConstants.COMMON
                || registered.kind() == Kind.INBOUND && !incoming || registered.kind() == Kind.OUTBOUND && incoming) {
                return unknown(name);
            }
            return registered;
        }
        if (type == ResourceTypeConstants.COMMON_RPC && dubbo && known == null) {
            // 1.8.9 按名称合并双向节点，缺少官方方向前缀不能仅凭第一个调用判断方向。
            if (Boolean.parseBoolean(SentinelConfig.getConfig("csp.sentinel.dubbo.resource.use.prefix"))
                && SentinelResourceMetadata.dubboResource(name, incoming)) {
                return new SentinelResourceMetadata(name, incoming ? Kind.INBOUND : Kind.OUTBOUND,
                    "Dubbo", null, null, null, List.of());
            }
            return safeName(name) ? unknown(name) : null;
        }
        if (known == null && !safeName(name)) {
            return null;
        }
        if (known != null && "ExternalFeign".equals(known.adapter())) {
            return type == ResourceTypeConstants.COMMON_WEB && !incoming && known.kind() == Kind.OUTBOUND
                ? known : unknown(name);
        }
        if (type == ResourceTypeConstants.COMMON_WEB && !incoming && name.startsWith("http.")) {
            return known == null ? new SentinelResourceMetadata(name, Kind.OUTBOUND, "HTTP", null, null, null, List.of())
                : unknown(name);
        }
        Kind kind = switch (type) {
            case ResourceTypeConstants.COMMON_WEB, ResourceTypeConstants.COMMON_RPC -> incoming ? Kind.INBOUND : Kind.OUTBOUND;
            case ResourceTypeConstants.COMMON_API_GATEWAY -> gateway ? Kind.GATEWAY : Kind.UNKNOWN;
            default -> Kind.UNKNOWN;
        };
        if (known != null) {
            if (kind != Kind.UNKNOWN && kind != known.kind() || incoming && known.kind() == Kind.OUTBOUND
                || !incoming && known.kind() == Kind.INBOUND || !gateway && known.kind() == Kind.GATEWAY) {
                return unknown(name);
            }
            return known;
        }
        if (kind == Kind.UNKNOWN) {
            return unknown(name);
        }
        boolean web = type == ResourceTypeConstants.COMMON_WEB;
        return new SentinelResourceMetadata(name, kind, web ? "Web" : kind == Kind.GATEWAY ? "Gateway" : "RPC",
            null, web ? method(name) : null, web ? path(name) : null, List.of());
    }

    /** 声明身份有歧义时不能用一次成功核实覆盖其他来源。 */
    private void registerBound(Class<?> type, SentinelResourceMetadata entry) {
        register(entry);
        String name = entry.name();
        if (proof == null || !entry.equals(declarations.get(name))) {
            return;
        }
        if (!declared.add(name)) {
            verified.remove(name);
        } else {
            try {
                if (proof.supports(type, name)) {
                    verified.add(name);
                }
            } catch (RuntimeException | LinkageError ignored) {
                // 任一声明核验失败不能影响其他方法的发现。
            }
        }
    }

    /** 核实信息不包含未通过安全过滤的声明名，也不赋予热点或来源控制能力。 */
    List<String> verifiedNames() {
        return verified.stream().filter(name -> declarations.get(name).kind() != Kind.UNKNOWN).toList();
    }

    /** 只输出安全的 MVC 模板。截断标记仅属于当前快照，不影响独立的下游声明。 */
    void appendWebMapping(Map<String, Object> result) {
        if (proof == null) {
            return;
        }
        SentinelResourceProofProvider.Web web;
        try {
            web = proof.web();
        } catch (RuntimeException | LinkageError ignored) {
            // 可选扩展异常只关闭该类预配，仍然提供运行时监控。
            return;
        }
        if (web == null || web.contextPath() == null || !web.contextPath().isEmpty() && !safePath(web.contextPath())) {
            return;
        }
        var endpoints = web.endpoints().stream().filter(name -> name != null && name.matches("[A-Z]{3,7}:/.*")
            && safePath(path(name))).distinct().limit(LIMIT + 1L).toList();
        if (endpoints.size() > LIMIT) {
            result.put("webMappingTruncated", true);
            endpoints = endpoints.subList(0, LIMIT);
        }
        if (!endpoints.isEmpty()) {
            result.put("webMapping", new SentinelResourceProofProvider.Web(endpoints, web.methodPrefix(),
                web.contextPath(), web.forwarded()));
        }
    }

    /** 静态声明供展示，是否可预配另按全部实例的绑定信息决定。 */
    Collection<SentinelResourceMetadata> candidates() {
        return List.copyOf(declarations.values());
    }

    /** 告知调用方声明目录是否不完整。 */
    boolean truncated() {
        return truncated || adapters != null && adapters.truncated;
    }

    /**
     * 将可选类隔离在内部类。仅识别唯一的、基于逻辑服务的静态方法模板。
     *
     * @since 6.1.0
     */
    private static final class FeignDeclarations {
        /** 与 SCA SentinelInvocationHandler 的资源名精确匹配，排除固定 URL 和动态表达式。 */
        static void read(Class<?> type, SentinelResourceIntrospector catalog) {
            FeignClient client = AnnotatedElementUtils.findMergedAnnotation(type, FeignClient.class);
            if (client != null && !client.url().isBlank()
                && ClassUtils.isPresent("dev.macula.boot.starter.feign.external.ExternalOperation", type.getClassLoader())) {
                ExternalDeclarations.read(type, client, catalog);
                return;
            }
            if (client == null || !client.url().isBlank() || !ALIAS.matcher(client.name()).matches()) {
                return;
            }
            for (var method : type.getMethods()) {
                var route = AnnotatedElementUtils.findMergedAnnotation(method, RequestMapping.class);
                if (route == null || route.method().length != 1 || route.path().length != 1) {
                    continue;
                }
                String path = (client.path() + "/" + route.path()[0]).replaceAll("/+", "/");
                String verb = route.method()[0].name();
                String key = verb + ":http://" + client.name() + path;
                catalog.registerBound(type, new SentinelResourceMetadata(key, Kind.OUTBOUND, "OpenFeign", client.name(), verb, path, List.of()));
            }
        }
    }

    /**
     * 只读取已注册的独立外部客户端，保留静态路径模板，丢弃站点地址和参数。
     *
     * @since 6.1.0
     */
    private static final class ExternalDeclarations {
        /** 保留既有规则名，同一操作的多个请求变体共享一个声明。 */
        static void read(Class<?> type, FeignClient client, SentinelResourceIntrospector catalog) {
            if (!java.util.Arrays.asList(client.configuration()).contains(ExternalFeignConfiguration.class)
                || !client.url().matches("https://[a-zA-Z0-9.-]+(?::[0-9]+)?/?")) {
                return;
            }
            for (var method : type.getMethods()) {
                var operation = method.getAnnotation(ExternalOperation.class);
                if (operation == null || method.isDefault() || !ExternalFeignClient.validOperation(operation.value())) {
                    continue;
                }
                var route = AnnotatedElementUtils.findMergedAnnotation(method, RequestMapping.class);
                if (route == null) {
                    continue;
                }
                List<ExternalApi> apis = List.of();
                if (route.method().length == 1 && route.path().length == 1) {
                    String base = client.path();
                    String path = (base.endsWith("/") ? base.substring(0, base.length() - 1) : base);
                    String suffix = route.path()[0];
                    path = (path.isEmpty() || path.startsWith("/") ? path : "/" + path)
                        + (suffix.startsWith("/") ? suffix : "/" + suffix);
                    apis = List.of(new ExternalApi("HTTPS", route.method()[0].name(), path));
                }
                catalog.registerBound(type, new SentinelResourceMetadata("http." + operation.value(), Kind.OUTBOUND,
                    "ExternalFeign", null, null, null, List.of(), apis));
            }
        }
    }
}
