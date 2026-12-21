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
import dev.macula.boot.starter.feign.external.ExternalOperation;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RequestParam;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

import java.lang.reflect.Method;
import java.net.URI;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * 由应用显式登记的弱依赖只读契约。业务方必须确认模拟值不会成为授权、交易或数据写入依据。
 * 地址、方法与结果构造器只保存在本机，不允许通过配置指定类型或扩展执行逻辑。
 *
 * @author Rain
 * @since 6.1.0
 */
public final class SentinelMockContract implements SentinelMockRegistry.Source {
    private final SentinelMockDocument.Schema schema;
    private final URI target;
    private final Method method;
    private final Function<JsonNode, ?> factory;

    /** 两个入口各自限定目标身份，禁止仅凭资源名执行。 */
    private SentinelMockContract(SentinelMockDocument.Schema schema, URI target, Method method, Function<JsonNode, ?> factory) {
        this.schema = schema;
        this.target = target;
        this.method = method;
        this.factory = factory;
    }

    /**
     * 声明一个无参数的固定外部 GET。构造器只接收已验证的拷贝，须无副作用且不访问网络。
     *
     * @param method 独立第三方 Feign 客户端的接口方法
     * @param version 响应契约版本，字段或语义变化时应升级
     * @param fields 完整的响应字段集合
     * @param factory 返回与方法声明一致的新对象
     * @return 当前应用的只读操作声明
     */
    public static SentinelMockContract feign(Method method, String version, Map<String, SentinelMockDocument.Field> fields,
                                              Function<JsonNode, ?> factory) {
        String operation = Feign.operation(method, false, false);
        var schema = new SentinelMockDocument.Schema("http." + operation, version, SentinelMockDocument.FEIGN, fields);
        return new SentinelMockContract(schema, null, method, Objects.requireNonNull(factory));
    }

    /**
     * 声明一个返回 JSON 对象的外部 GET。响应仅在调用方显式设置的最后兜底位置构造。
     *
     * @param method 唯一的外部只读 Feign 方法
     * @param version 响应协议版本
     * @return 不包含请求值的公开契约
     */
    public static SentinelMockContract feignJson(Method method, String version) {
        if (SentinelMockDocument.QUERY_POST_VERSION.equals(version)) {
            throw new IllegalArgumentException("Reserved query version");
        }
        return json(method, version, false);
    }

    /** 单方法入口和批量查询入口共用严格的方法校验与独立的响应构造器。 */
    private static SentinelMockContract json(Method method, String version, boolean post) {
        var schema = new SentinelMockDocument.Schema("http." + Feign.operation(method, true, post), version,
            SentinelMockDocument.FEIGN, Map.of(), SentinelMockDocument.JSON_FORMAT);
        return new SentinelMockContract(schema, null, method, MockObject::new);
    }

    /**
     * 声明一个或多个查询客户端，按实际方法签名匹配，不通过操作名推断业务语义。
     *
     * @param clients 只执行查询并使用调用方兜底入口的第三方 Feign 接口
     * @return 按客户端归集的契约，可直接作为一个 Bean 提供
     */
    public static JsonQueries jsonQueries(Class<?>... clients) {
        return new JsonQueries(Arrays.stream(clients).flatMap(client -> Arrays.stream(client.getMethods()))
            .map(Feign::query).toList());
    }

    /** 单方法契约继续参与统一的冲突检查。 */
    @Override
    public List<SentinelMockContract> contracts() {
        return List.of(this);
    }

    /**
     * 只保留经核实的客户端方法，不保存代理或请求参数。
     *
     * @since 6.1.0
     */
    public static final class JsonQueries implements SentinelMockRegistry.Source {
        private final List<SentinelMockContract> declarations;

        /** 仅由查询客户端工厂创建，不能用任意契约冒充只读 POST。 */
        private JsonQueries(List<SentinelMockContract> declarations) {
            if (declarations.isEmpty()) {
                throw new IllegalArgumentException("Expected a query client");
            }
            this.declarations = declarations;
        }

        /** 输出不可变的契约列表。 */
        @Override
        public List<SentinelMockContract> contracts() {
            return declarations;
        }
    }

    /** 仅识别本进程创建的对象。业务方必须在转换或合并每一页前核对，不能用 JSON 字段作为来源证据。 */
    public static boolean isMock(JsonNode response) {
        return response instanceof MockObject;
    }

    /**
     * 本地来源标记不出现在 JSON 中，也不与其他请求共享状态。入参已经是按次复制的独立对象。
     *
     * @since 6.1.0
     */
    private static final class MockObject extends ObjectNode {
        /** 使用默认节点工厂保留 JSON 对象原有的读取行为。 */
        private MockObject(JsonNode value) {
            super(JsonNodeFactory.instance);
            setAll((ObjectNode) value);
        }
    }

    /**
     * 声明外部专用 RestClient 的固定 GET。仅接受无查询参数、凭据和片段的完整 URI。
     *
     * @param operation 与 Factory.external 一致的操作名，不包括 http. 前缀
     * @param target 固定的外部地址，不参与诊断上报
     * @param version 响应契约版本
     * @param fields 完整的响应字段集合
     * @return 当前应用的只读操作声明
     */
    public static SentinelMockContract restClient(String operation, URI target, String version, Map<String, SentinelMockDocument.Field> fields) {
        if (target == null || target.getHost() == null || target.getRawUserInfo() != null || target.getRawQuery() != null
            || target.getRawFragment() != null || !target.equals(target.normalize())
            || !"https".equals(target.getScheme()) && !"http".equals(target.getScheme())) {
            throw new IllegalArgumentException("Expected a fixed HTTP endpoint");
        }
        var schema = new SentinelMockDocument.Schema("http." + operation, version, SentinelMockDocument.REST, fields);
        return new SentinelMockContract(schema, target, null, null);
    }

    /** 仅返回可以在管理端口公开的字段约束。 */
    SentinelMockDocument.Schema schema() {
        return schema;
    }

    /** 只为同一方法构造预期类型，错误类型仍走拒绝路径。 */
    Object create(Method actual, JsonNode response) {
        if (method == null || !method.equals(actual)) {
            return null;
        }
        Object result = factory.apply(response);
        return method.getReturnType().isInstance(result) ? result : null;
    }

    /** 专用客户端复用同名操作时也必须精确匹配登记的地址。 */
    boolean matches(URI actual) {
        return target != null && target.equals(actual);
    }

    /**
     * 隔离可选的 OpenFeign 依赖。按方法签名核实唯一的外部查询。
     *
     * @since 6.1.0
     */
    private static final class Feign {
        private static final Pattern VARIABLE = Pattern.compile("\\{([A-Za-z][A-Za-z0-9_]*)}");

        /** POST 只接受应用归入纯查询客户端的方法，绝不依据请求参数或路径猜测用途。 */
        private static SentinelMockContract query(Method method) {
            var operation = method.getAnnotation(ExternalOperation.class);
            if (operation == null) {
                throw new IllegalArgumentException("Expected a query operation");
            }
            var route = AnnotatedElementUtils.findMergedAnnotation(method, RequestMapping.class);
            boolean post = route != null && route.method().length == 1 && route.method()[0] == RequestMethod.POST;
            return json(method, post ? SentinelMockDocument.QUERY_POST_VERSION : "v1", post);
        }

        /** 允许固定主机下的静态模板，只核对显式形参，不读取实际查询条件、路径或授权头。 */
        private static boolean jsonRead(Method method, String path, boolean post) {
            if (method.getReturnType() != JsonNode.class || path.contains("..") || path.contains("//")) {
                return false;
            }
            var variables = new HashSet<String>();
            var matcher = VARIABLE.matcher(path);
            while (matcher.find()) {
                if (!variables.add(matcher.group(1))) {
                    return false;
                }
            }
            if (!matcher.replaceAll("x").matches("/[a-zA-Z0-9_./-]*")) {
                return false;
            }
            boolean hasBody = false;
            for (var parameter : method.getParameters()) {
                var variable = AnnotatedElementUtils.findMergedAnnotation(parameter, PathVariable.class);
                var header = AnnotatedElementUtils.findMergedAnnotation(parameter, RequestHeader.class);
                var query = AnnotatedElementUtils.findMergedAnnotation(parameter, RequestParam.class);
                var type = parameter.getType();
                if (parameter.isAnnotationPresent(RequestBody.class)) {
                    if (!post || hasBody || type != Map.class || variable != null || header != null || query != null) {
                        return false;
                    }
                    hasBody = true;
                    continue;
                }
                if (type != String.class && type != int.class && type != long.class && type != boolean.class) {
                    return false;
                }
                if (variable != null && header == null && query == null && variables.remove(variable.name())) {
                    continue;
                }
                if (variable == null && header != null && query == null && "Authorization".equalsIgnoreCase(header.name())) {
                    continue;
                }
                if (variable != null || header != null || query == null || query.name().isBlank()) {
                    return false;
                }
            }
            return variables.isEmpty() && post == hasBody;
        }

        /** 固定操作名必须来自目标方法本身，不通过请求或配置推断。 */
        private static String operation(Method method, boolean json, boolean post) {
            var type = method.getDeclaringClass();
            var client = type.getAnnotation(FeignClient.class);
            var operation = method.getAnnotation(ExternalOperation.class);
            var mapping = AnnotatedElementUtils.findMergedAnnotation(method, RequestMapping.class);
            if (client == null || !Arrays.asList(client.configuration()).contains(ExternalFeignConfiguration.class)
                || !client.url().matches("https://[a-zA-Z0-9.-]+(?::[0-9]+)?/?") || !client.path().isEmpty()
                || operation == null || method.isDefault() || !type.isInterface()
                || method.getReturnType().isPrimitive() || method.getReturnType() == Object.class
                || method.getGenericReturnType() != method.getReturnType() || method.getReturnType().getTypeParameters().length > 0
                || mapping == null || mapping.method().length != 1 || mapping.method()[0] != (post ? RequestMethod.POST : RequestMethod.GET)
                || mapping.path().length != 1
                || (json ? client.fallback() != void.class || client.fallbackFactory() != void.class || !jsonRead(method, mapping.path()[0], post)
                    : method.getParameterCount() != 0 || !mapping.path()[0].matches("/[a-zA-Z0-9_./-]*"))
                || mapping.params().length != 0 || mapping.headers().length != 0
                || Arrays.stream(type.getMethods()).map(candidate -> candidate.getAnnotation(ExternalOperation.class))
                    .filter(other -> other != null && other.value().equals(operation.value())).count() != 1) {
                throw new IllegalArgumentException("Expected a fixed external read operation");
            }
            return operation.value();
        }
    }
}
