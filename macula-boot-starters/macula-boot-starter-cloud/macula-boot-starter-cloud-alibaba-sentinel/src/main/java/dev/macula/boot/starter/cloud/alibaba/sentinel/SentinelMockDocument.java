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
import tools.jackson.core.StreamReadConstraints;
import tools.jackson.core.json.JsonFactory;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 治理端和调用端共用的静态响应协议。区分字段表单和显式登记的静态 JSON，禁止跨模式套用。
 *
 * @author Rain
 * @since 6.1.0
 */
public final class SentinelMockDocument {
    public static final String GROUP = "SENTINEL_GROUP";
    public static final String SUFFIX = "-degrade-mocks";
    public static final String TYPE = "mock";
    public static final String FEIGN = "ExternalFeign";
    public static final String REST = "RestClient";
    public static final String JSON_FORMAT = "json";
    /** 标记客户端能解析含普通业务关键词的 JSON，与单个查询的契约版本独立。 */
    public static final int JSON_FORMAT_VERSION = 2;
    /** 仅限已划分到查询客户端的只读 POST，不能凭普通 JSON 类型放行写操作。 */
    public static final String QUERY_POST_VERSION = "query-post-v1";
    static final int LIMIT = 64;
    private static final int MAX_DEPTH = 4;
    private static final Pattern UNSAFE_NAME = Pattern.compile("class|script|expression|constructor|prototype", Pattern.CASE_INSENSITIVE);
    private static final Pattern TEXT = Pattern.compile("[\\p{L}\\p{N} _.,:!?'()，。！？、（）/\\-]{0,256}");
    private static final Pattern CREDENTIAL_NAME = Pattern.compile(
        "pwd|ak|sk|key|keys|auth|token|.*(?:password|passwd|secret|credential|passphrase|authorization|cookie|signature"
        + "|session[_.-]?id|keystore|cipher|(?:access|refresh|id|api|app|user|tenant|bearer|auth|session)[_.-]?token"
        + "|(?:access|private|api|secret|digest|signing|index|encryption|master)[_.-]?key)", Pattern.CASE_INSENSITIVE);
    private static final Pattern UNSAFE_TEXT = Pattern.compile(
        "-----BEGIN|ENC\\(|://[^/\\s]+@|(?:bearer|basic)\\s+\\S+|(?:password|secret|token|api[_-]?key)\\s*[:=]\\s*\\S"
        + "|[#$]\\{|<script\\b", Pattern.CASE_INSENSITIVE);
    private static final long SAFE_INTEGER = 9007199254740991L;
    private static final int MAX_BYTES = 65536;
    private static final int MAX_ENTRY = 8192;
    private static final Pattern RESOURCE = Pattern.compile("http\\.[a-zA-Z][\\w-]{0,47}(?:\\.[a-zA-Z][\\w-]{0,47}){1,3}");
    private static final Pattern RESERVED = Pattern.compile(
        "password|passwd|secret|token|key|credential|auth|cookie|session|signature|header|url|uri|phone|email|address|"
        + "captcha|sms|verify|verification|payment|payee|login|risk|otp|mfa|passkey|identity|device|"
        + "directory|integrity|revocation|currentuser|prototype|constructor|sync|transfer|transaction|checkout|"
        + "credit|balance|withdraw|refund|trade|^ak$|^sk$", Pattern.CASE_INSENSITIVE);
    private static final Pattern VERSION = Pattern.compile("[a-zA-Z0-9_-]{1,32}");
    private static final JsonMapper JSON = JsonMapper.builder(JsonFactory.builder()
            .streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(MAX_DEPTH + 2).build()).build())
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS, DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
        .build();

    /** 仅提供静态方法。 */
    private SentinelMockDocument() {
    }

    /** 只从已核实的服务名派生目标，不接受调用者传入的任意文件名。 */
    public static String dataId(String service) {
        require(service != null && service.matches("[a-zA-Z0-9_-]+") && service.length() + SUFFIX.length() <= 128);
        return service + SUFFIX;
    }

    /** 普通配置与原生规则都不能占用专用目标。 */
    public static boolean reserved(String dataId) {
        return dataId != null && dataId.toLowerCase(Locale.ROOT).endsWith(SUFFIX);
    }

    /**
     * 数字只支持有界安全整数，字符串只能从明确列出的常量选取。
     *
     * @since 6.1.0
     */
    public record Field(String type, Long min, Long max, List<String> choices) {
        /** 限定采集端可公开的枚举文本，拒绝表达式和任意地址。 */
        public Field {
            choices = choices == null ? List.of() : List.copyOf(choices);
            require(type != null);
            switch (type) {
                case "boolean" -> require(min == null && max == null && choices.isEmpty());
                case "integer" -> require(min != null && max != null && min <= max
                    && min >= -SAFE_INTEGER && max <= SAFE_INTEGER && choices.isEmpty());
                case "string" -> require(min == null && max == null && !choices.isEmpty() && choices.size() <= 32
                    && choices.stream().distinct().count() == choices.size()
                    && choices.stream().allMatch(SentinelMockDocument::constant));
                default -> throw invalid();
            }
        }

        /** 禁止将字符串、浮点数或 null 隐式转换为应用声明的类型。 */
        private boolean accepts(JsonNode value) {
            return switch (type) {
                case "boolean" -> value.isBoolean();
                case "integer" -> value.isIntegralNumber() && value.canConvertToLong()
                    && value.longValue() >= min && value.longValue() <= max;
                case "string" -> value.isString() && choices.contains(value.asString());
                default -> false;
            };
        }
    }

    /**
     * 公开字段约束，不含客户端地址、响应样本、方法参数及业务类型名。
     *
     * @since 6.1.0
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Schema(String resource, String version, String adapter, Map<String, Field> fields, String format) {
        /** 兼容原有固定字段约束，旧应用不会默认获得自由 JSON 的权限。 */
        public Schema(String resource, String version, String adapter, Map<String, Field> fields) {
            this(resource, version, adapter, fields, null);
        }

        /** 同名字段不能依赖大小写或拼写归一化映射。 */
        public Schema {
            resourceName(resource, format);
            require(version != null && VERSION.matcher(version).matches() && (FEIGN.equals(adapter) || REST.equals(adapter)));
            require(fields != null && fields.size() <= 16);
            require(format == null ? !fields.isEmpty() : JSON_FORMAT.equals(format) && FEIGN.equals(adapter) && fields.isEmpty());
            require(!QUERY_POST_VERSION.equals(version) || JSON_FORMAT.equals(format));
            fields = Map.copyOf(fields);
            fields.keySet().forEach(SentinelMockDocument::fieldName);
        }
    }

    /**
     * 仅保留类型已经核实的静态响应对象。绑定整份熔断规则摘要。
     *
     * @since 6.1.0
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Item(String resource, String version, String degradeDigest, JsonNode response, String format) {
        /** 原有条目只接受固定字段，不能借嵌套 JSON 绕过约束。 */
        public Item(String resource, String version, String degradeDigest, JsonNode response) {
            this(resource, version, degradeDigest, response, null);
        }

        /** 仅带显式格式的静态对象允许嵌套。字段表单保持原有标量限制。 */
        public Item {
            resourceName(resource, format);
            require(version != null && VERSION.matcher(version).matches());
            require(degradeDigest != null && degradeDigest.matches("[a-f0-9]{64}"));
            require(response != null && response.isObject());
            if (JSON_FORMAT.equals(format)) {
                validateJson(response, 1);
            } else {
                require(format == null && !response.isEmpty() && response.size() <= 16);
                for (String name : response.propertyNames()) {
                    fieldName(name);
                    var value = response.get(name);
                    require(value.isBoolean() || safeInteger(value) || value.isString() && constant(value.asString()));
                }
            }
            response = response.deepCopy();
        }

        /** 防止业务转换器修改共享快照。 */
        @Override
        public JsonNode response() {
            return response.deepCopy();
        }

        /** 对象被意外记录时也不包含正文。 */
        @Override
        public String toString() {
            return "Item[redacted]";
        }
    }

    /** 只校验静态数据本身。授权范围等普通业务字段不能因包含 auth 就被当作凭据。 */
    private static void validateJson(JsonNode value, int depth) {
        if (value.isContainer()) {
            require(depth <= MAX_DEPTH && value.size() <= (value.isArray() ? LIMIT : 32));
            for (String name : value.propertyNames()) {
                require(name.matches("[a-zA-Z][a-zA-Z0-9_.-]{0,47}") && !CREDENTIAL_NAME.matcher(name).matches()
                    && !UNSAFE_NAME.matcher(name).matches());
            }
            value.forEach(child -> validateJson(child, depth + 1));
        } else if (value.isString()) {
            var text = value.asString();
            require(text.codePointCount(0, text.length()) <= 256 && !UNSAFE_TEXT.matcher(text).find());
        } else {
            require(value.isNull() || value.isBoolean() || safeInteger(value));
        }
    }

    /**
     * 判断已解析的一项能否被旧实例无损读取。旧实例拒收整份文件，混部时也须检查未改动的条目。
     *
     * @param item 已校验的响应条目
     * @return 原字段模式或旧版 JSON 解析器支持的内容
     */
    public static boolean legacyCompatible(Item item) {
        return item.format == null || !RESERVED.matcher(item.resource).find() && legacyValue(item.response);
    }

    /** 只复核新旧解析器之间的差异，不用旧版关键词约束新版的正常返回。 */
    private static boolean legacyValue(JsonNode value) {
        if (value.isString()) {
            var text = value.asString();
            return TEXT.matcher(text).matches() && !text.contains("://") && !RESERVED.matcher(text).find();
        }
        if (value.isContainer()) {
            for (String name : value.propertyNames()) {
                if (!name.matches("[a-zA-Z][a-zA-Z0-9_]{0,47}") || RESERVED.matcher(name).find()) {
                    return false;
                }
            }
            for (var child : value) {
                if (!legacyValue(child)) {
                    return false;
                }
            }
        }
        return true;
    }

    /** 与浏览器无损表示的整数范围保持一致。 */
    private static boolean safeInteger(JsonNode value) {
        return value.isIntegralNumber() && value.canConvertToLong()
            && value.longValue() >= -SAFE_INTEGER && value.longValue() <= SAFE_INTEGER;
    }

    /** 校验整个文档，任何一项不合法都不能局部生效。 */
    public static List<Item> parse(String json) {
        require(json != null && json.length() <= MAX_BYTES && json.getBytes(StandardCharsets.UTF_8).length <= MAX_BYTES);
        try {
            var array = JSON.readTree(json);
            require(array.isArray() && array.size() <= LIMIT);
            Set<String> resources = new HashSet<>();
            List<Item> items = new ArrayList<>();
            for (var node : array) {
                String format = node.has("format") ? text(node, "format") : null;
                require(node.isObject() && node.size() == (format == null ? 4 : 5) && JSON.writeValueAsBytes(node).length <= MAX_ENTRY);
                String resource = text(node, "resource");
                require(resources.add(resource));
                items.add(new Item(resource, text(node, "version"), text(node, "degradeDigest"), node.get("response"), format));
            }
            return List.copyOf(items);
        } catch (RuntimeException failure) {
            // 解析错误可能包含正文或字段值，调用方只需要知道该文件不可用。
            throw invalid();
        }
    }

    /** 确认响应与声明精确匹配，缺失和多余字段均不可接受。 */
    public static void validate(Item item, Schema schema) {
        require(item != null && schema != null && item.resource.equals(schema.resource)
            && item.version.equals(schema.version) && Objects.equals(item.format, schema.format));
        if (item.format == null) {
            require(item.response.propertyNames().equals(schema.fields.keySet()));
            schema.fields.forEach((name, field) -> require(field.accepts(item.response.get(name))));
        }
    }

    /** 计算专用文件原文的 UTF-8 摘要，和原生规则规范化摘要独立。 */
    public static String digest(String document) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(document.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException failure) {
            throw new IllegalStateException(failure);
        }
    }

    /** 仅允许常量文本，不接受可执行内容或自由输入。 */
    private static boolean constant(String value) {
        return value != null && value.matches("[\\p{L}\\p{N} _-]{1,64}") && !value.isBlank() && !RESERVED.matcher(value).find();
    }

    /** 资源名是固定调用标识，旧字段模式沿用原限制。JSON 模式由调用端的实际方法决定能否生效。 */
    private static void resourceName(String name, String format) {
        require(name != null && name.length() <= 165 && RESOURCE.matcher(name).matches()
            && (JSON_FORMAT.equals(format) || !RESERVED.matcher(name).find()));
    }

    /** 约束字段名，不允许敏感标识及原型属性。 */
    private static void fieldName(String name) {
        require(name != null && name.matches("[a-z][A-Za-z0-9]{0,39}") && !RESERVED.matcher(name).find());
    }

    /** 版本、资源与摘要均不允许自动类型转换。 */
    private static String text(JsonNode node, String name) {
        var value = node.path(name);
        require(value.isString());
        return value.asString();
    }

    /** 统一失败语义。 */
    private static void require(boolean valid) {
        if (!valid) {
            throw invalid();
        }
    }

    /** 返回不含原始内容的校验异常。 */
    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("Invalid circuit breaker response");
    }
}
