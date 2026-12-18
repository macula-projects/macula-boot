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

package dev.macula.boot.security;

import java.util.Set;
import java.util.regex.Pattern;

/**
 * 统一管理端点和监控客户端的系统环境变量展示规则。
 *
 * @author Rain
 * @since 6.1.0
 */
public final class EnvironmentValueMask {
    private static final Set<String> PUBLIC_KEYS = Set.of("TZ", "LANG", "LANGUAGE", "LC_ALL", "JAVA_HOME",
        "JAVA_VERSION", "HOSTNAME", "SPRING_PROFILES_ACTIVE", "SPRING_APPLICATION_NAME", "NACOS_NAMESPACE",
        "SYSTEM_FORWARD_HEADERS_STRATEGY");
    private static final Pattern SAFE_VALUE = Pattern.compile("[a-zA-Z0-9_./ +:,@-]{1,256}");
    private static final Pattern ADDRESS = Pattern.compile("[a-zA-Z0-9_.:\\[\\]-]{1,255}");
    private static final Pattern ISSUER = Pattern.compile("https?://[a-zA-Z0-9_.:\\[\\]-]+(?:/[a-zA-Z0-9_./-]*)?");
    private static final String MASK = "******";
    private static final int SHORT_VALUE_LIMIT = 8;
    private static final int LONG_VALUE_MIN = 16;
    private static final int SHORT_EDGE = 2;
    private static final int LONG_EDGE = 4;

    private EnvironmentValueMask() {
    }

    /**
     * 保留空值与低风险配置，长值只展示首尾。按 Unicode 码点取字符，重复处理不会多暴露内容。
     *
     * @param key 原始环境变量名
     * @param value 已确认来源的字符串值
     * @return 可向获授权的诊断用户展示的文本
     */
    public static String display(String key, String value) {
        if (value.isEmpty() || isPublicConfiguration(key, value)) {
            return value;
        }
        int length = value.codePointCount(0, value.length());
        if (length <= SHORT_VALUE_LIMIT || value.contains("${") || value.codePoints().anyMatch(Character::isISOControl)) {
            return MASK;
        }
        int edge = length >= LONG_VALUE_MIN ? LONG_EDGE : SHORT_EDGE;
        // 长值输出仍满 16 位，System 二次过滤不会把首尾 4 位再缩为 2 位。
        String middle = length >= LONG_VALUE_MIN ? "********" : MASK;
        return value.substring(0, value.offsetByCodePoints(0, edge)) + middle
            + value.substring(value.offsetByCodePoints(value.length(), -edge));
    }

    /**
     * 仅按确切变量名放行可核对的配置，避免将凭据、带用户信息的地址或 JVM 参数直接展示。
     *
     * @param key 原始环境变量名
     * @param value 待判断的配置值
     * @return 是否允许完整显示
     */
    private static boolean isPublicConfiguration(String key, String value) {
        return switch (key) {
            case "SERVER_PORT", "MANAGEMENT_PORT", "IAM_HOST_PORT" -> value.matches("-1|[0-9]{1,5}");
            case "MANAGEMENT_ENABLED", "MANAGEMENT_ANONYMOUS_HEALTH" ->
                "true".equalsIgnoreCase(value) || "false".equalsIgnoreCase(value);
            case "BIND_ADDRESS", "NACOS_SERVER_ADDR" -> ADDRESS.matcher(value).matches();
            case "IAM_ISSUER_URI" -> value.length() <= 512 && ISSUER.matcher(value).matches();
            default -> PUBLIC_KEYS.contains(key) && SAFE_VALUE.matcher(value).matches();
        };
    }
}
