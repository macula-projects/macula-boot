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

import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.bind.PropertySourcesPlaceholdersResolver;
import org.springframework.boot.context.properties.source.ConfigurationPropertyName;
import org.springframework.boot.context.properties.source.ConfigurationPropertyName.Form;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.context.properties.source.IterableConfigurationPropertySource;
import org.springframework.boot.origin.OriginTrackedValue;
import org.springframework.core.env.ConfigurableEnvironment;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/**
 * 仅按固定连接字段向 Spring Binder 取当前值。枚举激活的属性名用于发现别名与不支持的选项，
 * 不绑定整组属性、不读取打包文件、不查询连接池或回退到客户端默认主机。
 *
 * @author Macula
 * @since 6.1.0
 */
final class EffectiveConnections {
    private static final String DB = "spring.datasource.";
    private static final String DRUID = DB + "druid.";
    private static final String DYNAMIC = DB + "dynamic.datasource.";
    private static final String FLYWAY = "spring.flyway.";
    private static final String REDIS = "spring.data.redis.";
    private static final String GATEWAY_REDIS = "spring.redis.";
    private static final String SYSTEM_REDIS = "spring.redis.system.";
    private static final String MQ = "rocketmq.";
    private static final String MQ_SCOPE = "macula.middleware.rocketmq.";
    private static final String UNSUPPORTED = "unsupported";
    private static final List<String> DOMAINS = List.of(DB, FLYWAY, REDIS, SYSTEM_REDIS, GATEWAY_REDIS, MQ);
    private static final Set<String> CONNECTION = Set.of("url", "username", "password");
    private static final Set<String> POOLS = Set.of("com.alibaba.druid.pool.DruidDataSource", "com.zaxxer.hikari.HikariDataSource");
    private static final Set<String> DRIVERS = Set.of("com.mysql.cj.jdbc.Driver", "com.mysql.jdbc.Driver");
    private static final Set<String> CUSTOM_CONNECTION = Set.of("jndiname", "jdbcurl", "connectionproperties",
        "passwordcallback", "datasourceproperties", "datasourceclassname", "datasourcejndi");
    private static final Set<String> REDIS_FIELDS = Set.of("host", "port", "username", "password", "database", "ssl.enabled");
    private static final Set<String> MQ_FIELDS = Set.of("namespace", "access-key", "secret-key", "tls-enable");
    private static final Set<String> MQ_LISTS = Set.of("topics", "groups", "broker-ports");
    private static final Set<String> FLYWAY_FIELDS = Set.of("enabled", "target", "table", "encoding", "locations",
        "baseline-on-migrate", "baseline-version", "validate-on-migrate", "clean-disabled", "out-of-order",
        "placeholder-replacement");
    private static final Pattern ALIAS = Pattern.compile("[A-Za-z0-9_-]{1,128}");
    private static final Pattern DATABASE_KEY = Pattern.compile(
        "spring\\.datasource\\.(?:(?:druid|dynamic\\.datasource)\\.[A-Za-z0-9_-]{1,128}\\.|druid\\.)?(?:url|username|password)");
    private static final int MAX_VALUE_LENGTH = 8192;
    private static final int MAX_DATABASES = 32;
    private static final int MAX_NAMES = 4096;
    private final Binder binder;
    private final Map<String, List<ConfigurationPropertyName>> names = new LinkedHashMap<>();
    private final boolean gateway;

    /** 只保留本次请求所需的名称。通过 Boot 适配不同来源的环境变量、驼峰名及索引。 */
    private EffectiveConnections(ConfigurableEnvironment environment) {
        gateway = "macula-cloud-gateway".equals(environment.getProperty("spring.application.name"));
        var sources = ConfigurationPropertySources.get(environment);
        var resolver = new PropertySourcesPlaceholdersResolver(environment);
        // Nacos 复制 YAML 源时可能保留来源包装；先还原标量再由 Spring 解析占位符。
        binder = new Binder(sources, value -> {
            Object raw = value instanceof OriginTrackedValue tracked ? tracked.getValue() : value;
            // 列表绑定时，Spring 会把逗号分隔的文本转换为集合再做一次元素类型转换。
            if (raw instanceof List<?> list && list.size() <= MAX_NAMES && list.stream().allMatch(EffectiveConnections::scalar)) {
                return list;
            }
            if (!scalar(raw)) {
                throw invalid();
            }
            return resolver.resolvePlaceholders(raw);
        });
        for (var source : sources) {
            if (source instanceof IterableConfigurationPropertySource iterable) {
                for (var name : iterable) {
                    index(name);
                }
            }
        }
    }

    /** 先匹配网关系统客户端的长前缀。普通 Redis 的自定义 Redisson 设置仍位于旧前缀下。 */
    private void index(ConfigurationPropertyName name) {
        String key = name.toString();
        for (String prefix : DOMAINS) {
            if (key.startsWith(prefix)) {
                String group = !gateway && key.startsWith(GATEWAY_REDIS + "redisson.") ? REDIS : prefix;
                var entries = names.computeIfAbsent(group, ignored -> new ArrayList<>());
                // 每类只多保留一项作为超限证据，避免某一类数量过多导致其他连接失效。
                if (entries.size() <= MAX_NAMES) {
                    entries.add(name);
                }
                return;
            }
        }
    }

    /** 各中间件分别绑定、限量和拒绝异常配置。网关的两套手工客户端不继承普通 Redis 或彼此的设置。 */
    static Map<String, String> read(ConfigurableEnvironment environment) {
        var reader = new EffectiveConnections(environment);
        var result = new LinkedHashMap<String, String>();
        reader.collect(result, DB, 32, reader::databases);
        reader.collect(result, FLYWAY, 4, reader::flyway);
        if (reader.gateway) {
            reader.collect(result, GATEWAY_REDIS, 6, values -> reader.redis(values, GATEWAY_REDIS));
            reader.collect(result, SYSTEM_REDIS, 6, values -> reader.redis(values, SYSTEM_REDIS));
        } else {
            reader.collect(result, REDIS, 6, values -> reader.redis(values, REDIS));
        }
        reader.collect(result, MQ, 12, reader::rocket);
        return result;
    }

    /** 每个域的 JSON 字节预算之和为 60 KiB，剩余容量用于协议。拒绝半套凭据或裁剪后的范围。 */
    private void collect(Map<String, String> result, String prefix, int budgetKiB,
                         Consumer<Map<String, String>> collect) {
        try {
            if (names.getOrDefault(prefix, List.of()).size() > MAX_NAMES) {
                throw invalid();
            }
            var values = new LinkedHashMap<String, String>();
            collect.accept(values);
            values.forEach(EffectiveConnections::validate);
            if (size(values) > budgetKiB * 1024) {
                throw invalid();
            }
            result.putAll(values);
        } catch (RuntimeException failure) {
            result.put(prefix + UNSUPPORTED, "true");
        }
    }

    /** 白名单字段名均为 ASCII，控制符已被拒绝，需要额外计算 JSON 中双引号和反斜线的转义开销。 */
    static long size(Map<String, String> values) {
        long bytes = 2;
        for (var entry : values.entrySet()) {
            String value = entry.getValue();
            bytes += entry.getKey().length() + value.getBytes(StandardCharsets.UTF_8).length + 6;
            bytes += value.chars().filter(c -> c == '"' || c == '\\').count();
        }
        return bytes;
    }

    /** 发送和接收两端只接受契约字段，禁止将原文、未知选项与未解析表达式带入下游。 */
    static void validate(String key, String value) {
        if (key == null || key.length() > 192 || value == null || value.length() > MAX_VALUE_LENGTH
            || value.contains("${") || value.startsWith("ENC(") || value.startsWith("mpw:")
            || value.codePoints().anyMatch(Character::isISOControl)) {
            throw invalid();
        }
        if (DATABASE_KEY.matcher(key).matches() || field(key, FLYWAY, FLYWAY_FIELDS) || key.equals(FLYWAY + "locations[0]")
            || field(key, REDIS, REDIS_FIELDS) || field(key, GATEWAY_REDIS, REDIS_FIELDS) || field(key, SYSTEM_REDIS, REDIS_FIELDS)
            || field(key, MQ, MQ_FIELDS) || field(key, MQ + "producer.", MQ_FIELDS) || field(key, MQ + "consumer.", MQ_FIELDS)
            || key.equals(MQ + "name-server") || key.equals(MQ + "producer.customized-trace-topic")
            || field(key, MQ_SCOPE, MQ_LISTS) || key.equals(MQ_SCOPE + "dedicated")) {
            return;
        }
        if (!"true".equals(value) || !DOMAINS.stream().anyMatch(prefix -> key.equals(prefix + UNSUPPORTED))) {
            throw invalid();
        }
    }

    /** 匹配完整字段，子客户端的键不属于主客户端。 */
    private static boolean field(String key, String prefix, Set<String> fields) {
        return key.startsWith(prefix) && fields.contains(key.substring(prefix.length()));
    }

    /** 默认库、Druid 和 dynamic 使用各自的 Spring 属性路径。冲突别名及非标准连接方式均不可推测。 */
    private void databases(Map<String, String> values) {
        fields(values, DB, CONNECTION);
        fields(values, DRUID, CONNECTION);
        var aliases = new LinkedHashMap<String, String>();
        if (values.containsKey(DB + "url") || values.containsKey(DRUID + "url")) {
            if (values.containsKey(DB + "url") && values.containsKey(DRUID + "url")
                && !values.get(DB + "url").equals(values.get(DRUID + "url"))) {
                throw invalid();
            }
            aliases.put("default", DB);
        }
        for (var name : names.getOrDefault(DB, List.of())) {
            String key = name.toString();
            String leaf = name.getLastElement(Form.UNIFORM);
            if (CUSTOM_CONNECTION.contains(leaf) || CUSTOM_CONNECTION.contains(name.getParent().getLastElement(Form.UNIFORM))
                || "type".equals(leaf) && !POOLS.contains(binder.bind(name, Bindable.of(String.class)).orElse(""))
                || "driverclassname".equals(leaf) && !DRIVERS.contains(binder.bind(name, Bindable.of(String.class)).orElse(""))) {
                throw invalid();
            }
            if (!CONNECTION.contains(leaf) || field(key, DB, CONNECTION) || field(key, DRUID, CONNECTION)) {
                continue;
            }
            int depth = name.getNumberOfElements();
            String base = key.startsWith(DRUID) && depth == 5 ? DRUID : key.startsWith(DYNAMIC) && depth == 6 ? DYNAMIC : null;
            String alias = name.getElement(depth - 2, Form.ORIGINAL);
            if (base == null || !ALIAS.matcher(alias).matches()) {
                throw invalid();
            }
            String prefix = base + alias + ".";
            String previous = aliases.putIfAbsent(name.getElement(depth - 2, Form.UNIFORM), prefix);
            if (aliases.size() > MAX_DATABASES || previous != null && !previous.equals(prefix)) {
                throw invalid();
            }
            bind(values, prefix + leaf, name);
        }
        if ((!values.isEmpty() && aliases.isEmpty()) || aliases.values().stream().anyMatch(prefix ->
            !prefix.equals(DB) && !values.containsKey(prefix + "url"))) {
            throw invalid();
        }
    }

    /** 仅保留人工迁移执行器认识的选项。其他键只产生标记，不传出脚本、账户、自定义参数或原始路径。 */
    private void flyway(Map<String, String> values) {
        for (var name : names.getOrDefault(FLYWAY, List.of())) {
            if (!name.toString().equals(FLYWAY + "locations[0]")
                && FLYWAY_FIELDS.stream().noneMatch(key -> name.equals(ConfigurationPropertyName.of(FLYWAY + key)))) {
                throw invalid();
            }
        }
        for (String field : FLYWAY_FIELDS) {
            String key = FLYWAY + field;
            if ("locations".equals(field)) {
                binder.bind(key, Bindable.listOf(String.class)).ifBound(locations -> {
                    if (locations.size() != 1) {
                        throw invalid();
                    }
                    values.put(key, locations.get(0));
                });
            } else {
                bind(values, key, ConfigurationPropertyName.of(key));
            }
        }
    }

    /** 仅支持显式单机地址，禁止把集群、Sentinel、URL 或 Redisson 自定义配置错误地还原成单机。 */
    private void redis(Map<String, String> values, String prefix) {
        for (var name : names.getOrDefault(prefix, List.of())) {
            String key = name.toString();
            if (key.startsWith(prefix + "cluster.") || key.startsWith(prefix + "sentinel.")
                || key.equals(prefix + "ssl") || key.equals(prefix + "cluster") || key.equals(prefix + "sentinel")
                || key.startsWith(prefix + "redisson.") || key.equals(prefix + "url") || key.equals(prefix + "ssl.bundle")
                || REDIS.equals(prefix) && key.startsWith(GATEWAY_REDIS + "redisson.")) {
                throw invalid();
            }
        }
        fields(values, prefix, REDIS_FIELDS);
        if (!values.isEmpty() && !values.containsKey(prefix + "host")) {
            throw invalid();
        }
    }

    /** 保留生产和消费两侧的参数供治理端核对；不支持多套 NameServer 或新版独立命名空间。 */
    private void rocket(Map<String, String> values) {
        for (var name : names.getOrDefault(MQ, List.of())) {
            String leaf = name.getLastElement(Form.UNIFORM);
            if (leaf.equals("namespacev2") || leaf.equals("nameserver") && name.getNumberOfElements() != 2) {
                throw invalid();
            }
        }
        fields(values, MQ, Set.of("name-server", "producer.customized-trace-topic"));
        for (String prefix : List.of(MQ, MQ + "producer.", MQ + "consumer.")) {
            fields(values, prefix, MQ_FIELDS);
        }
        if (!values.isEmpty()) {
            if (!values.containsKey(MQ + "name-server")) {
                throw invalid();
            }
            fields(values, MQ_SCOPE, Set.of("dedicated"));
            for (String field : MQ_LISTS) {
                String key = MQ_SCOPE + field;
                binder.bind(key, Bindable.listOf(String.class)).ifBound(list -> values.put(key, String.join(",", list)));
            }
        }
    }

    /** 逐项走 Spring 生效值绑定，避免读取相邻未授权的配置。 */
    private void fields(Map<String, String> values, String prefix, Set<String> fields) {
        for (String field : fields) {
            String key = prefix + field;
            bind(values, key, ConfigurationPropertyName.of(key));
        }
    }

    /** 使用原始属性名绑定别名配置，避免将下划线或混合大小写写入要求规范小写的 Binder 字符串接口。 */
    private void bind(Map<String, String> values, String key, ConfigurationPropertyName name) {
        binder.bind(name, Bindable.of(Object.class)).ifBound(value -> {
            if (!scalar(value)) {
                throw invalid();
            }
            values.put(key, value.toString());
        });
    }

    /** 不调用容器或自定义对象的字符串转换，避免输出相邻配置。 */
    private static boolean scalar(Object value) {
        return value instanceof String || value instanceof Number || value instanceof Boolean;
    }

    /** 只生成分类标记，禁止原始属性、绑定错误或凭据进入异常文本。 */
    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("Unsupported middleware settings");
    }
}
