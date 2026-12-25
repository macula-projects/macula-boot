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

package dev.macula.boot.starter.cloud.gateway.config;

import org.springframework.util.AntPathMatcher;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 匹配网关入口路径上的敏感场景。
 *
 * @author Rain
 * @since 6.1.0
 */
public class SensitiveUrlMatcher {
    private final GatewayProperties properties;
    private final AntPathMatcher matcher = new AntPathMatcher();

    /**
     * 使用网关当前配置匹配请求，保留配置刷新能力。
     *
     * @param properties 网关配置
     */
    public SensitiveUrlMatcher(GatewayProperties properties) {
        this.properties = properties;
    }

    /**
     * 返回命中的所有场景及各自模板。调用方须拒绝多个场景同时命中的请求。
     *
     * @param originalPath 去掉 Query 的原始入口路径
     * @return 命中的场景及模板，按场景键排序
     */
    public Map<String, List<String>> match(String originalPath) {
        return match(originalPath, properties.getProtectUrls().getSensitive());
    }

    /**
     * 用请求持有的同一规则快照完成匹配，便于调用方使用相同内容计算规则版本。
     *
     * @param originalPath 去掉 Query 的原始入口路径
     * @param rules 当前请求持有的规则快照
     * @return 命中的场景及模板
     */
    public Map<String, List<String>> match(String originalPath, Map<String, List<String>> rules) {
        Map<String, List<String>> matches = new TreeMap<>();
        rules.forEach((scene, patterns) -> {
            var matching = patterns.stream().filter(pattern -> matcher.match(pattern, originalPath)).sorted().toList();
            if (!matching.isEmpty()) {
                matches.put(scene, matching);
            }
        });
        return matches;
    }
}
