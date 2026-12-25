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

package dev.macula.boot.starter.cloud.gateway.bff;

import java.util.HashMap;
import java.util.Map;

/**
 * 从公开请求入口选择 OAuth 及 Cookie 发送范围。
 *
 * @author Macula
 * @since 6.1.0
 */
record BffClientRegistration(BffProperties properties, String loginCookie, String sessionCookie) {

    /** 按已校验的 authority 精确索引，保留单入口已有的 Cookie 名及 Host 契约。 */
    static Map<String, BffClientRegistration> registrations(BffProperties settings) {
        if (settings.clients().isEmpty()) {
            var registration = new BffClientRegistration(settings, cookieName(settings, BffProperties.LOGIN_COOKIE),
                    cookieName(settings, BffProperties.SESSION_COOKIE));
            var entries = new HashMap<String, BffClientRegistration>();
            BffProperties.authorityAliases(settings.origin()).forEach(host -> entries.put(host, registration));
            return Map.copyOf(entries);
        }
        var registrations = new HashMap<String, BffClientRegistration>();
        settings.clients().forEach((name, client) -> {
            String prefix = cookieName(settings.scoped(client), BffProperties.SESSION_COOKIE) + "-" + name;
            var registration = new BffClientRegistration(settings.scoped(client), prefix + "-login", prefix + "-session");
            BffProperties.authorityAliases(client.origin()).forEach(host -> registrations.put(host, registration));
        });
        return Map.copyOf(registrations);
    }

    /** Cookie 的 Secure 属性由配置 Origin 决定，代理内部协议不会改变浏览器策略。 */
    boolean secure() {
        return "https".equals(properties.origin().getScheme());
    }

    /** HTTPS 使用浏览器强制校验的 Host 前缀，HTTP 使用普通 Cookie 名。 */
    private static String cookieName(BffProperties settings, String secureName) {
        return "https".equals(settings.origin().getScheme()) ? secureName : secureName.substring("__Host-".length());
    }
}
