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

import java.net.URI;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 从公开请求入口选择 OAuth 及 Cookie 发送范围。
 *
 * @author Macula
 * @since 5.0.27
 */
final class BffClientRegistration {

    private final BffProperties properties;
    private final String loginCookie;
    private final String sessionCookie;

    /** 绑定一条入口配置和独立 Cookie 名称。 */
    BffClientRegistration(BffProperties properties, String loginCookie, String sessionCookie) {
        this.properties = properties;
        this.loginCookie = loginCookie;
        this.sessionCookie = sessionCookie;
    }

    /** 返回当前登记的 BFF 配置。 */
    BffProperties properties() {
        return properties;
    }

    /** 返回当前登记的登录事务 Cookie 名。 */
    String loginCookie() {
        return loginCookie;
    }

    /** 返回当前登记的会话 Cookie 名。 */
    String sessionCookie() {
        return sessionCookie;
    }


    private static final String DEV_COOKIE_PREFIX = "macula-bff-dev-";

    /** 为每个已验证的入口建立不可变索引，旧 HTTPS 配置保留原 Cookie 名。 */
    static Map<String, BffClientRegistration> registrations(BffProperties settings) {
        Map<String, BffClientRegistration> registrations = new HashMap<String, BffClientRegistration>();
        if (settings.clients().isEmpty()) {
            if ("https".equals(settings.origin().getScheme())) {
                return Collections.singletonMap(settings.origin().getRawAuthority().toLowerCase(Locale.ROOT),
                        new BffClientRegistration(settings, BffProperties.LOGIN_COOKIE, BffProperties.SESSION_COOKIE));
            }
            register(registrations, "default", settings);
        } else {
            settings.clients().forEach((name, client) -> register(registrations, name, settings.scoped(client)));
        }
        return Collections.unmodifiableMap(new LinkedHashMap<>(registrations));
    }

    /** 按 Origin 隔离开发和 HTTPS Cookie，保留默认端口的合法 Host 形式。 */
    private static void register(Map<String, BffClientRegistration> registrations, String name, BffProperties settings) {
        String cookiePrefix = ("https".equals(settings.origin().getScheme())
                ? BffProperties.SESSION_COOKIE + "-" : DEV_COOKIE_PREFIX) + name;
        BffClientRegistration registration = new BffClientRegistration(settings, cookiePrefix + "-login", cookiePrefix + "-session");
        BffProperties.authorityAliases(settings.origin()).forEach(authority -> registrations.put(authority, registration));
    }

    /** 只有 TLS 登记使用 Secure Cookie，HTTP 调试使用独立的 host-only 名称。 */
    boolean secureCookie() {
        return "https".equals(properties.origin().getScheme());
    }

    /** 只接受单一可信入口提供的 Host。多登记以浏览器的规范 authority 查找。 */
    static String authority(String host, boolean normalize) {
        if (host == null || host.trim().isEmpty()) {
            return "";
        }
        if (!normalize) {
            return host.toLowerCase(Locale.ROOT);
        }
        try {
            URI target = URI.create("http://" + host);
            int port = target.getPort();
            if (!BffProperties.isHttp(target) || !host.equals(target.getRawAuthority())
                    || host.endsWith(":") || port == 0 || port > 65535) {
                return "";
            }
            return BffProperties.canonicalHost(target.getHost()) + (port == -1 ? "" : ":" + port);
        } catch (IllegalArgumentException ex) {
            return "";
        }
    }
}
