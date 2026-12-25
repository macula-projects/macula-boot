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

import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.Yaml;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 实例配置只读视图。构造时过滤值，治理端接收外部实例响应时也执行同一规则。
 *
 * @param profiles 激活环境
 * @param settings 已加载的应用配置
 * @param documents 打包配置的全部 YAML 文档，保留嵌套结构与顺序
 * @author Rain
 * @since 6.1.0
 */
public record ApplicationConfigSnapshot(List<String> profiles, List<Setting> settings, List<Object> documents) {
    static final String MASK = "******";
    private static final int MAX_ITEMS = 4096;
    private static final int MAX_DEPTH = 48;
    private static final Pattern SENSITIVE = Pattern.compile(
        "password|passwd|passphrase|pwd|secret|credential|token|private|apikey|accesskey|signingkey|digestkey|"
            + "encryptionkey|masterkey|keymaterial|keystore|truststore|certificate|authorization|sessionid|cookie|username"
            + "|(?:^|\\.)keys?(?:\\[|\\.|$)");
    private static final Pattern SIMPLE = Pattern.compile("[a-zA-Z0-9_.,* +/:-]{1,256}");
    private static final Pattern PROFILE_EXPRESSION = Pattern.compile("[a-zA-Z0-9_.,()!& |+-]{1,256}");
    private static final Pattern NACOS_IMPORT = Pattern.compile(
        "(?:optional:)?nacos:[A-Za-z0-9_.-]+(?:[?&](?:refreshEnabled=(?:true|false)|group=[A-Za-z0-9_.-]+)){0,2}");
    private static final Pattern ROUTE_FIELD = Pattern.compile(
        "spring\\.cloud\\.gateway\\.server\\.webflux\\.routes(?:\\[\\d+])?\\.(id|uri|predicates|filters|order)(?:\\[\\d+])?");
    static final Pattern REFERENCE = Pattern.compile("\\$\\{([a-zA-Z0-9_.-]+)(?::[a-zA-Z0-9_.,/ :+-]*)?}");
    private static final Set<String> PUBLIC_REFERENCES = Set.of("SERVER_PORT", "MANAGEMENT_PORT", "REDIS_PORT",
        "MANAGEMENT_ENABLED", "MANAGEMENT_ANONYMOUS_HEALTH", "NACOS_SERVER_PORT", "NACOS_SERVER_ADDR", "NACOS_NAMESPACE",
        "GATEWAY_ROUTES_DATA_ID", "ADMIN_BFF_ENABLED", "SYSTEM_FLYWAY_TARGET", "GOVERNANCE_FLYWAY_TARGET",
        "spring.application.name", "spring.profiles.active", "spring.config.nacos.namespace", "spring.config.nacos.server-addr",
        "spring.cloud.nacos.namespace");
    private static final Pattern PROFILE = Pattern.compile("[a-zA-Z0-9_-]{1,64}");
    private static final Set<String> SOURCES = Set.of("systemEnvironment", "systemProperties", "commandLineArgs",
        "application", "nacos", "other");
    private static final Set<String> PUBLIC_FIELDS = Set.of("port", "enabled", "registerenabled", "registerdelayed",
        "active", "onprofile", "type", "mode", "host", "namespace", "group", "serveraddr", "bindaddress", "address",
        "timezone", "format", "forwardheadersstrategy", "basepath", "contextpath", "encoding", "name", "path",
        "driverclassname", "include", "exclude", "level", "strategy", "timeout", "protocol", "target", "version",
        "showvalues", "showdetails", "showcomponents", "anonymoushealth", "database", "baselineonmigrate", "validateonmigrate",
        "cleandisabled", "locations", "maxconnections", "timetolive", "connectiontimeout", "readtimeout", "followredirects",
        "disablesslvalidation", "force", "typehandlerspackage", "logimpl", "longtostring", "nulltoempty", "exceptionadvice",
        "responseadvice", "enable", "algorithm", "encode", "maxfilesize", "maxhistory", "totalsizecap",
        "signswitch", "forcesign", "cryptoswitch", "forcecrypto");

    /**
     * 限定响应规模，重建嵌套文档以避免把原始对象及 YAML 注释直接返回。
     */
    public ApplicationConfigSnapshot {
        if (profiles.size() > 64 || settings.size() > MAX_ITEMS || documents.size() > 128) {
            throw new IllegalArgumentException("Configuration snapshot is too large");
        }
        profiles = profiles.stream().filter(p -> PROFILE.matcher(p).matches()).toList();
        settings = List.copyOf(settings);
        int[] budget = {MAX_ITEMS};
        documents = documents.stream().map(doc -> redact(doc, "", 0, budget)).toList();
    }

    /**
     * 有效配置项及已归类的覆盖来源，不暴露原始文件路径或配置中心连接信息。
     *
     * @param key 属性名
     * @param declared 已激活文档声明的值
     * @param effective 当前 Environment 解析后的值
     * @param source 最终属性来源
     * @since 6.1.0
     */
    public record Setting(String key, String declared, String effective, String source) {
        /** 只对可公开字段展示值，未识别来源不透传其名称。 */
        public Setting {
            if (key == null || key.isBlank() || key.length() > 256 || key.codePoints().anyMatch(Character::isISOControl)) {
                throw new IllegalArgumentException("Invalid configuration key");
            }
            declared = display(key, declared);
            effective = display(key, effective);
            source = SOURCES.contains(source) ? source : "other";
        }
    }

    /** 只将经过过滤的结构渲染为可复制的多文档 YAML。 */
    public String yaml() {
        var options = new DumperOptions();
        options.setDefaultFlowStyle(DumperOptions.FlowStyle.BLOCK);
        options.setSplitLines(false);
        return new Yaml(options).dumpAll(documents.iterator());
    }

    /** 防止嵌套对象、列表与 YAML 别名绕过敏感父键，限制递归深度与展开总量。 */
    private static Object redact(Object value, String path, int depth, int[] budget) {
        if (depth > MAX_DEPTH || --budget[0] < 0) {
            throw new IllegalArgumentException("Configuration snapshot is too complex");
        }
        if (value instanceof Map<?, ?> map) {
            var result = new LinkedHashMap<String, Object>();
            for (var entry : map.entrySet()) {
                if (!(entry.getKey() instanceof String || entry.getKey() instanceof Number || entry.getKey() instanceof Boolean)) {
                    throw new IllegalArgumentException("Invalid configuration key");
                }
                String key = String.valueOf(entry.getKey());
                String child = path.isEmpty() ? key : path + "." + key;
                result.put(key, redact(entry.getValue(), child, depth + 1, budget));
            }
            return result;
        }
        if (value instanceof List<?> items) {
            var result = new ArrayList<>();
            for (var item : items) {
                result.add(redact(item, path, depth + 1, budget));
            }
            return result;
        }
        if (value == null) {
            return null;
        }
        String text = display(path, String.valueOf(value));
        return !MASK.equals(text) && (value instanceof Boolean || value instanceof Number) ? value : text;
    }

    /** 只解析常用非敏感属性。密钥、连接串、未知配置和敏感占位符均不返回原值。 */
    private static boolean visible(String path) {
        String key = normalize(path);
        if (SENSITIVE.matcher(key).find()) {
            return false;
        }
        String field = key.substring(key.lastIndexOf('.') + 1).replaceFirst("\\[\\d+]$", "");
        return PUBLIC_FIELDS.contains(field) || key.startsWith("logging.level.") || key.startsWith("spring.profiles.group.")
            || key.equals("spring.config.import") || key.startsWith("spring.config.import[");
    }

    /** 同时检查字段和值，拒绝凭据 URL、敏感默认值和多行内容。 */
    static String display(String key, String value) {
        if (value == null || value.isEmpty()) {
            return value;
        }
        if (value.length() > 256 || SENSITIVE.matcher(normalize(value)).find() || value.contains("@")) {
            return MASK;
        }
        // 仅允许基础路由所需的简单值。凭据 URL、附带请求头的过滤器和表达式仍然遮蔽。
        var route = ROUTE_FIELD.matcher(key);
        if (route.matches()) {
            boolean allowed = switch (route.group(1)) {
                case "id" -> value.matches("[A-Za-z0-9_.-]{1,128}");
                case "uri" -> value.matches("lb://[A-Za-z0-9_.-]{1,128}");
                case "predicates" -> value.matches("Path=/[A-Za-z0-9_-]+/[*][*]");
                case "filters" -> value.matches("StripPrefix=[0-9]+");
                case "order" -> value.matches("-?[0-9]+");
                default -> false;
            };
            return allowed ? value : MASK;
        }
        if (!visible(key) || value.contains("://")) {
            return MASK;
        }
        // 仅解析明确公开的占位符，防止通过修改普通配置间接读取其它环境变量。
        var references = REFERENCE.matcher(value);
        while (references.find()) {
            if (!PUBLIC_REFERENCES.contains(references.group(1))) {
                return MASK;
            }
        }
        String text = references.replaceAll("value");
        if (normalize(key).equals("spring.config.activate.onprofile")) {
            return PROFILE_EXPRESSION.matcher(text).matches() ? value : MASK;
        }
        if (key.startsWith("spring.config.import") && NACOS_IMPORT.matcher(text).matches()) {
            return value;
        }
        return SIMPLE.matcher(text).matches() ? value : MASK;
    }

    /** 统一 Spring 属性中的短横线和下划线。 */
    private static String normalize(String value) {
        return value.toLowerCase(Locale.ROOT).replace("-", "").replace("_", "");
    }
}
