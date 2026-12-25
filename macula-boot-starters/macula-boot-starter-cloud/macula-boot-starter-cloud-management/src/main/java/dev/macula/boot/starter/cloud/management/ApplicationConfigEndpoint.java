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

import dev.macula.boot.starter.cloud.management.ApplicationConfigSnapshot.Setting;
import org.springframework.boot.actuate.endpoint.annotation.ReadOperation;
import org.springframework.boot.actuate.endpoint.web.annotation.WebEndpoint;
import org.springframework.boot.origin.OriginTrackedValue;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.EnumerablePropertySource;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.Resource;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 在受保护的管理端口展示应用配置，不提供任意文件读取或任意环境变量查询。
 *
 * @author Rain
 * @since 6.1.0
 */
@WebEndpoint(id = "applicationconfig")
public class ApplicationConfigEndpoint {
    private static final Pattern FILE = Pattern.compile("(?:^|[ /\\[])application(?:-[A-Za-z0-9_-]+)?\\.(?:ya?ml|properties)(?:$|[\\] '])");
    private static final int MAX_BYTES = 256 * 1024;
    private final ConfigurableEnvironment environment;
    private final Resource packaged;

    /**
     * 使用当前实例的 Spring 环境和启动时固定的资源。
     *
     * @param environment 应用环境
     * @param packaged classpath 下的 application.yml
     */
    public ApplicationConfigEndpoint(ConfigurableEnvironment environment, Resource packaged) {
        this.environment = environment;
        this.packaged = packaged;
    }

    /**
     * 只枚举应用文件及 Nacos 声明的键，按 Spring 优先级确定有效值，避免导出进程环境。
     *
     * @return 所有已加载应用项和打包文档的脱敏视图
     */
    @ReadOperation
    public ApplicationConfigSnapshot snapshot() {
        try {
            Map<String, Object> declared = new LinkedHashMap<>();
            for (var source : environment.getPropertySources()) {
                if (source instanceof EnumerablePropertySource<?> properties && "application".equals(origin(source))) {
                    collect(declared, properties);
                }
            }
            for (var source : environment.getPropertySources()) {
                if (source instanceof EnumerablePropertySource<?> properties && "nacos".equals(origin(source))) {
                    collect(declared, properties);
                }
            }
            List<Setting> settings = declared.entrySet().stream().map(entry -> setting(entry.getKey(), entry.getValue())).toList();
            return new ApplicationConfigSnapshot(Arrays.asList(environment.getActiveProfiles()), settings, documents());
        } catch (IOException | RuntimeException failure) {
            // 解析异常可能携带原始行、配置中心 URL 或凭据，不传递底层异常。
            throw new IllegalStateException("Application configuration is unavailable");
        }
    }

    /** 保留优先级最高的文件声明，并限制非预期的大型属性源。 */
    private void collect(Map<String, Object> items, EnumerablePropertySource<?> source) {
        for (String key : source.getPropertyNames()) {
            if (key.length() <= 256 && key.codePoints().noneMatch(Character::isISOControl)) {
                items.putIfAbsent(key, source.getProperty(key));
            }
            if (items.size() > 4096) {
                throw new IllegalStateException("Too many settings");
            }
        }
    }

    /** 查找实际覆盖层，跳过 Spring 对全部属性源的聚合视图。 */
    private Setting setting(String key, Object declared) {
        for (var source : environment.getPropertySources()) {
            if ("configurationProperties".equals(source.getName())) {
                continue;
            }
            Object raw = source.getProperty(key);
            if (raw != null) {
                var safe = new Setting(key, scalar(declared), scalar(raw), origin(source));
                if (ApplicationConfigSnapshot.MASK.equals(safe.effective())) {
                    return safe;
                }
                try {
                    String resolved = referenceSource(key, safe.effective(), safe.source(), new int[]{16});
                    if (resolved != null) {
                        String effective = environment.resolveRequiredPlaceholders(safe.effective());
                        return new Setting(key, safe.declared(), effective, resolved);
                    }
                    return new Setting(key, safe.declared(), ApplicationConfigSnapshot.MASK, safe.source());
                } catch (IllegalArgumentException failure) {
                    return new Setting(key, safe.declared(), ApplicationConfigSnapshot.MASK, safe.source());
                }
            }
        }
        return new Setting(key, scalar(declared), null, "other");
    }

    /**
     * 逐层校验允许的引用，再交给 Spring 求值。单个占位符追溯到提供值的来源，
     * 多段拼接仍显示所属配置源。无法确认安全或出现循环时停止解析。
     */
    private String referenceSource(String key, String value, String origin, int[] budget) {
        if (--budget[0] < 0 || ApplicationConfigSnapshot.MASK.equals(value)) {
            return null;
        }
        var references = ApplicationConfigSnapshot.REFERENCE.matcher(value);
        while (references.find()) {
            for (var source : environment.getPropertySources()) {
                if ("configurationProperties".equals(source.getName())) {
                    continue;
                }
                Object raw = source.getProperty(references.group(1));
                if (raw != null) {
                    String text = ApplicationConfigSnapshot.display(key, scalar(raw));
                    String actual = referenceSource(key, text, origin(source), budget);
                    if (actual == null || references.group().equals(value)) {
                        return actual;
                    }
                    break;
                }
            }
        }
        return origin;
    }

    /** 拒绝对象的自定义字符串形式，避免泄露整组属性。 */
    private String scalar(Object value) {
        // Nacos 复制 YAML 属性源时可能保留 Spring 的来源包装，仅解包其标量值。
        if (value instanceof OriginTrackedValue tracked) {
            value = tracked.getValue();
        }
        if (value instanceof String || value instanceof Number || value instanceof Boolean) {
            return value.toString();
        }
        return ApplicationConfigSnapshot.MASK;
    }

    /** 对来源分类，不将绝对路径、URL 或配置中心连接参数放入响应。 */
    private String origin(PropertySource<?> source) {
        String name = source.getName();
        // Config Data 模式默认使用 Data ID,Group 命名，不依赖可选的 Nacos 客户端也能识别其来源。
        if ("NacosPropertySource".equals(source.getClass().getSimpleName())
            || "NACOS".equalsIgnoreCase(name) || name.startsWith("NACOS[")) {
            return "nacos";
        }
        if (FILE.matcher(name).find()) {
            return "application";
        }
        return switch (name) {
            case "commandLineArgs", "systemProperties", "systemEnvironment" -> name;
            default -> "other";
        };
    }

    /** 独立读取完整多文档，不解析未激活环境的占位符，也不加载文件中引用的其它资源。 */
    private List<Object> documents() throws IOException {
        if (!packaged.exists()) {
            return List.of();
        }
        var options = new LoaderOptions();
        options.setAllowDuplicateKeys(false);
        options.setMaxAliasesForCollections(16);
        options.setNestingDepthLimit(48);
        var result = new ArrayList<>();
        try (var stream = packaged.getInputStream()) {
            byte[] bytes = stream.readNBytes(MAX_BYTES + 1);
            if (bytes.length > MAX_BYTES) {
                throw new IOException("Application file too large");
            }
            var yaml = new Yaml(new SafeConstructor(options));
            for (Object document : yaml.loadAll(new ByteArrayInputStream(bytes))) {
                result.add(document);
            }
        }
        return result;
    }
}
