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

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.Comparator;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 经应用声明的静态埋点，名称需与 Sentinel 完全一致。不得填写实参、物理地址或认证信息。
 *
 * @param name 原始静态资源名
 * @param kind 资源位置
 * @param adapter 适配器简名
 * @param service 逻辑下游服务名，可空
 * @param method 请求方法，可空
 * @param path 静态路径模板，可空
 * @param parameterIndexes 实际传入 Sentinel 的可治理参数索引
 * @param externalApis 已声明的外部接口变体，仅用于展示，共享同一资源的计数和规则
 * @author Rain
 * @since 6.1.0
 */
public record SentinelResourceMetadata(String name, Kind kind, String adapter, String service, String method,
                                       String path, List<Integer> parameterIndexes,
                                       @JsonInclude(JsonInclude.Include.NON_EMPTY) List<ExternalApi> externalApis) {

    /** 兼容未提供外部接口信息的应用和适配器。 */
    public SentinelResourceMetadata(String name, Kind kind, String adapter, String service, String method,
                                    String path, List<Integer> parameterIndexes) {
        this(name, kind, adapter, service, method, path, parameterIndexes, List.of());
    }

    /**
     * 固定站点只保留声明中的路径模板，动态请求只能提供协议和方法。
     *
     * @since 6.1.0
     */
    public record ExternalApi(String protocol, String method, String path) {
        public static final int LIMIT = 8;
        private static final Comparator<ExternalApi> ORDER = Comparator.comparing(ExternalApi::protocol)
            .thenComparing(ExternalApi::method).thenComparing(ExternalApi::path, Comparator.nullsFirst(String::compareTo));

        /** 采集端和治理端使用同一验证条件。禁止传入域名、查询串和实际参数。 */
        public boolean validFor(String adapter) {
            if (method == null || !method.matches("GET|POST|PUT|PATCH|DELETE|HEAD|OPTIONS|TRACE")) {
                return false;
            }
            if ("RestClient".equals(adapter)) {
                return path == null && ("HTTP".equals(protocol) || "HTTPS".equals(protocol));
            }
            return "ExternalFeign".equals(adapter) && "HTTPS".equals(protocol)
                && SentinelResourceIntrospector.safePath(path);
        }
    }

    private static final String JAVA_NAME = "[a-zA-Z_$][a-zA-Z0-9_$]*";
    private static final Pattern TYPE = Pattern.compile(JAVA_NAME + "(?:\\." + JAVA_NAME + ")*");
    private static final Pattern METHOD = Pattern.compile(JAVA_NAME);
    private static final Pattern GRPC = Pattern.compile("[a-zA-Z_]\\w*(?:\\.[a-zA-Z_]\\w*)*/[a-zA-Z_]\\w*");

    /** 限定 gRPC 完整方法名，不接受 URL、查询参数或任意路径。 */
    public static boolean grpcMethod(String name) {
        return name != null && name.length() <= 256 && GRPC.matcher(name).matches();
    }

    /** 验证官方 Dubbo 3 默认方向前缀和静态 Java 方法签名，拒绝带实参的表达式。 */
    public static boolean dubboResource(String name, boolean inbound) {
        String prefix = inbound ? "dubbo:provider:" : "dubbo:consumer:";
        if (name == null || name.length() > 256 || !name.startsWith(prefix)) {
            return false;
        }
        String signature = name.substring(prefix.length());
        int separator = signature.indexOf(':');
        if (separator < 0) {
            return TYPE.matcher(signature).matches();
        }
        int start = signature.indexOf('(');
        if (start <= separator || !signature.endsWith(")") || !TYPE.matcher(signature.substring(0, separator)).matches()
            || !METHOD.matcher(signature.substring(separator + 1, start)).matches()) {
            return false;
        }
        String parameters = signature.substring(start + 1, signature.length() - 1);
        if (!parameters.isEmpty()) {
            for (String type : parameters.split(",", -1)) {
                if (!TYPE.matcher(type).matches() && !type.matches("\\[+(?:[BCDFIJSZ]|L[a-zA-Z_$][\\w.$]*;)")) {
                    return false;
                }
            }
        }
        return true;
    }

    /** 固定参数位置和展示顺序，拒绝非外部适配器注入的路径或动态值。 */
    public SentinelResourceMetadata {
        parameterIndexes = parameterIndexes == null ? List.of() : List.copyOf(parameterIndexes);
        externalApis = kind == Kind.OUTBOUND && externalApis != null
            ? externalApis.stream().limit(ExternalApi.LIMIT).filter(api -> api != null && api.validFor(adapter))
                .distinct().sorted(ExternalApi.ORDER).toList()
            : List.of();
    }

    /**
     * 面向治理的资源位置，同名冲突不猜测方向。
     *
     * @since 6.1.0
     */
    public enum Kind {
        INBOUND, OUTBOUND, CUSTOM, GATEWAY, UNKNOWN
    }
}
