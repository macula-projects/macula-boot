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

import dev.macula.boot.constants.CacheConstants;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 统一处理 SQL 字段和 Redis 键中的凭据。只遮实际值，不把普通名称、租户 ID 或整个 Key 替换掉。
 *
 * @author Macula
 * @since 6.1.0
 */
final class OperationCredentialMask {

    private static final Set<String> NAMES = Set.of("ak", "sk", "accesskey", "accesskeyid", "accesskeysecret",
        "apikey", "secretkey", "secretaccesskey", "secret", "clientsecret", "appsecret",
        "password", "passwd", "pwd", "passphrase", "token", "tokenid", "jwt");
    private static final Pattern SUFFIX = Pattern.compile("(?i).+[_-](ak|sk|pwd|passwd|password|token|jwt|api[_-]?key"
        + "|secret[_-]?key|access[_-]?key(?:[_-]?(?:id|secret))?)");
    private static final Pattern PAIR = Pattern.compile("(?i)(?<![a-z0-9_-])([a-z][a-z0-9_-]{0,63})"
        + "[\"']?\\s*[=:]\\s*(?:\"((?:[^\"\\\\]|\\\\.)*+)\"|'((?:[^'\\\\]|\\\\.)*+)'|\\{([^{}]+)\\}|([^:;,\\s&\"'{}]+))");
    private static final Pattern BEARER = Pattern.compile("(?i)\\bBearer\\s+([^\\s\"',;&]+)");
    private static final String AUTHORIZATION = CacheConstants.OAUTH2_TOKEN_KEY + ":resource-v3:";
    private static final Pattern LEGACY_TOKEN = Pattern.compile("^(?:access_token|refresh_token|id_token):");
    private static final Pattern JWT_SUBJECT = Pattern.compile("^(?:apikey:|hmac:)?(u|id):(?:tn[0-9]+:)?");

    /** 仅提供无状态的脱敏操作。 */
    private OperationCredentialMask() {
    }

    /** 按完整字段或分隔符判断，避免把 task、stock、token_type 等普通名称当作凭据。 */
    static boolean credential(String name) {
        if (name == null) {
            return false;
        }
        String normalized = name.replace("`", "").replace("\"", "");
        String compact = normalized.toLowerCase(Locale.ROOT).replace("_", "").replace("-", "");
        return NAMES.contains(compact) || compact.endsWith("token") || compact.endsWith("password")
            || compact.endsWith("accesskeyid") || compact.endsWith("accesskeysecret")
            || SUFFIX.matcher(normalized).matches();
    }

    /** 遮盖中间少量字符，按码点计算，确保短值不会完整显示，同一值再次处理结果相同。 */
    static String middle(String value) {
        int length = value.codePointCount(0, value.length());
        if (length <= 2) {
            return "*".repeat(length);
        }
        int width = length >= 9 ? 4 : length >= 5 ? 2 : 1;
        int start = value.offsetByCodePoints(0, (length - width) / 2);
        int end = value.offsetByCodePoints(start, width);
        return value.substring(0, start) + "*".repeat(width) + value.substring(end);
    }

    /** 处理常见 JSON、查询参数及 Bearer 写法，跳过无关名称。 */
    static String inline(String text) {
        text = BEARER.matcher(text).replaceAll(match -> Matcher.quoteReplacement(
            match.group().substring(0, match.start(1) - match.start()) + middle(match.group(1))));
        Matcher matcher = PAIR.matcher(text);
        StringBuilder out = new StringBuilder();
        int offset = 0;
        while (matcher.find()) {
            if (!credential(matcher.group(1))) {
                matcher.region(matcher.end(1), text.length());
                continue;
            }
            int value = 2;
            while (matcher.start(value) < 0) {
                value++;
            }
            if ("Bearer".equalsIgnoreCase(matcher.group(value)) && matcher.end(value) < text.length()
                && Character.isWhitespace(text.charAt(matcher.end(value)))) {
                continue;
            }
            out.append(text, offset, matcher.start(value)).append(middle(matcher.group(value)));
            offset = matcher.end(value);
        }
        return offset == 0 ? text : out.append(text, offset, text.length()).toString();
    }

    /** 按应用的既有结构定位敏感段，前缀之外的普通键不需要登记。 */
    static String redis(String key) {
        for (String prefix : new String[] {CacheConstants.APIKEY_CACHE_PREFIX, CacheConstants.GATEWAY_TOKEN_CACHE_KEY}) {
            if (key.startsWith(prefix)) {
                return prefix + middle(key.substring(prefix.length()));
            }
        }
        if (key.startsWith(AUTHORIZATION)) {
            var matcher = LEGACY_TOKEN.matcher(key.substring(AUTHORIZATION.length()));
            if (matcher.find()) {
                int start = AUTHORIZATION.length() + matcher.end();
                return key.substring(0, start) + middle(key.substring(start));
            }
            // 新版以摘要索引，固定的 oauth2:token:resource-v3 不是凭据。
            if (key.startsWith(AUTHORIZATION + "{iam-oauth2}:v3:")) {
                return key;
            }
        }
        if (key.startsWith(CacheConstants.SECURITY_USER_BTN_PERMS_KEY)) {
            int tenant = key.lastIndexOf(':');
            int start = key.lastIndexOf(':', tenant - 1) + 1;
            if (start > CacheConstants.SECURITY_USER_BTN_PERMS_KEY.length()) {
                return key.substring(0, start) + middle(key.substring(start, tenant)) + key.substring(tenant);
            }
        }
        if (key.startsWith(CacheConstants.GATEWAY_JWT_CACHE_KEY)) {
            String suffix = key.substring(CacheConstants.GATEWAY_JWT_CACHE_KEY.length());
            // 与 AddJwtGlobalFilter.buildKey 保持一致。来源和租户均可选，只有 id 段存放凭据。
            var subject = JWT_SUBJECT.matcher(suffix);
            if (subject.find()) {
                int start = CacheConstants.GATEWAY_JWT_CACHE_KEY.length() + subject.end();
                return "u".equals(subject.group(1)) ? key : key.substring(0, start) + middle(key.substring(start));
            }
            int start = key.lastIndexOf(':') + 1;
            return key.substring(0, start) + middle(key.substring(start));
        }
        return inline(key);
    }
}
