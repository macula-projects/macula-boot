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
import java.time.Duration;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;

/**
 * 定义 SPA 入口、IAM OAuth 客户端及会话期限。
 *
 * @author Macula
 * @since 6.1.0
 */
@ConfigurationProperties("macula.gateway.bff")
public record BffProperties(boolean enabled, URI origin, OAuth oauth, Duration idleTimeout, Duration absoluteTimeout,
        Map<String, Client> clients) {

    private static final int HTTPS_PORT = 443;
    private static final int HTTP_PORT = 80;
    private static final Pattern CLIENT_NAME = Pattern.compile("[a-z0-9][a-z0-9-]{0,39}");

    static final String LOGIN = "/bff/login";
    static final String CALLBACK = "/bff/oauth2/callback";
    static final String SESSION = "/bff/session";
    static final String LOGOUT = "/bff/logout";
    static final String SESSION_COOKIE = "__Host-macula-bff";
    static final String LOGIN_COOKIE = "__Host-macula-bff-login";
    static final String CSRF_HEADER = "X-BFF-CSRF";
    static final Duration LOGIN_TTL = Duration.ofMinutes(5);

    /** 保留已有单客户端构造入口及默认会话期限。 */
    public BffProperties(boolean enabled, URI origin, OAuth oauth, Duration idleTimeout, Duration absoluteTimeout) {
        this(enabled, origin, oauth, idleTimeout, absoluteTimeout, Map.of());
    }

    /** 校验已启用的登记，并为新配置固定唯一的浏览器 Origin。 */
    @ConstructorBinding
    public BffProperties {
        idleTimeout = idleTimeout == null ? Duration.ofMinutes(30) : idleTimeout;
        absoluteTimeout = absoluteTimeout == null ? Duration.ofHours(8) : absoluteTimeout;
        clients = clients == null ? Map.of() : Map.copyOf(clients);
        if (enabled) {
            validateSessionLifetime(idleTimeout, absoluteTimeout);
            if (origin != null) {
                origin = canonicalOrigin(origin);
            }
            validateRegistrations(origin, oauth, clients);
        }
    }

    /** 返回已启用的公开入口，供可信代理与 BFF 入口使用同一套配置。 */
    public Set<String> publicOrigins() {
        if (!enabled) {
            return Set.of();
        }
        if (clients.isEmpty()) {
            return Set.of(origin.toASCIIString());
        }
        return clients.values().stream().map(Client::origin).map(URI::toASCIIString)
                .collect(Collectors.toUnmodifiableSet());
    }

    /** 会话寿命必须为正，且绝对期限不能短于空闲期限。 */
    private static void validateSessionLifetime(Duration idleTimeout, Duration absoluteTimeout) {
        if (idleTimeout.toMillis() < 1 || absoluteTimeout.compareTo(idleTimeout) < 0
                || absoluteTimeout.compareTo(Duration.ofDays(7)) > 0) {
            throw new IllegalArgumentException("Invalid Gateway BFF session lifetime");
        }
    }

    /** 为 OAuth 和会话装配保留当前登记。 */
    BffProperties scoped(Client client) {
        return new BffProperties(true, client.origin(), client.oauth(), idleTimeout, absoluteTimeout);
    }

    /** 启动时拒绝混配及规范化后重复的入口。 */
    private static void validateRegistrations(URI origin, OAuth oauth, Map<String, Client> clients) {
        if (clients.isEmpty()) {
            validateClient(origin, oauth);
            return;
        }
        if (origin != null || oauth != null) {
            throw new IllegalArgumentException("Gateway BFF single-client and multi-client settings cannot be combined");
        }
        var authorities = new HashSet<String>();
        clients.forEach((name, client) -> {
            validateClient(client.origin(), client.oauth());
            if (!CLIENT_NAME.matcher(name).matches()
                    || authorityAliases(client.origin()).stream().anyMatch(alias -> !authorities.add(alias))) {
                throw new IllegalArgumentException("Invalid Gateway BFF client name or duplicate origin");
            }
        });
    }

    /** 验证浏览器 Origin 及关联的 OAuth 登记。 */
    private static void validateClient(URI origin, OAuth oauth) {
        if (!isOrigin(origin) || oauth == null) {
            throw new IllegalArgumentException("Invalid Gateway BFF origin or OAuth client");
        }
    }

    /** 公开入口只包含主机与可选端口，回调路径由 Gateway 统一追加。 */
    private static boolean isOrigin(URI origin) {
        return isPublicEndpoint(origin) && origin.getRawQuery() == null && origin.getRawPath().isEmpty();
    }

    /** 只约束公开端点的传输协议与 URI 结构，不对主机类型作额外限制。 */
    private static boolean isPublicEndpoint(URI uri) {
        return isHttp(uri) && validPort(uri);
    }

    /** 拒绝空端口和超出 TCP 范围的显式端口。 */
    private static boolean validPort(URI uri) {
        return !uri.getRawAuthority().endsWith(":") && uri.getPort() != 0 && uri.getPort() <= 65535;
    }

    /** 将多入口登记转换为浏览器使用的小写主机名并省略默认端口。 */
    static URI canonicalOrigin(URI origin) {
        if (!isOrigin(origin)) {
            throw new IllegalArgumentException("Invalid Gateway BFF client origin");
        }
        int port = origin.getPort();
        return URI.create(origin.getScheme().toLowerCase(Locale.ROOT) + "://" + origin.getHost().toLowerCase(Locale.ROOT)
                + (port == -1 || port == defaultPort(origin) ? "" : ":" + port));
    }

    /** 显式默认端口和浏览器省略端口的 Host 使用同一登记。 */
    static Set<String> authorityAliases(URI origin) {
        URI canonical = canonicalOrigin(origin);
        String authority = canonical.getRawAuthority().toLowerCase(Locale.ROOT);
        return canonical.getPort() == -1 ? Set.of(authority, authority + ":" + defaultPort(canonical)) : Set.of(authority);
    }

    /** 按配置协议解析浏览器默认端口。 */
    private static int defaultPort(URI origin) {
        return "https".equals(origin.getScheme()) ? HTTPS_PORT : HTTP_PORT;
    }

    /**
     * 一个公开入口及其独立的 IAM OAuth 客户端。
     *
     * @since 6.1.0
     */
    public record Client(URI origin, OAuth oauth) {

        /** 固定用于 Origin 检查和回调的入口形态。 */
        public Client {
            origin = canonicalOrigin(origin);
            Objects.requireNonNull(oauth, "Gateway BFF client OAuth settings are required");
        }
    }

    /** 判断 URL 可否作为固定 HTTP 服务地址，拒绝用户信息和片段。 */
    static boolean isHttp(URI uri) {
        return uri != null && uri.getHost() != null && uri.getRawUserInfo() == null && uri.getRawFragment() == null
                && ("http".equals(uri.getScheme()) || "https".equals(uri.getScheme()));
    }

    /**
     * 固定 OAuth 服务端点及机密客户端注册信息。
     * @since 6.1.0
     */
    public record OAuth(String clientId, String clientSecret, URI authorizationUri, URI tokenUri, Set<String> scopes,
            URI logoutUri) {

        /** 保留原客户端构造入口，默认仅执行 BFF 本地退出。 */
        public OAuth(String clientId, String clientSecret, URI authorizationUri, URI tokenUri, Set<String> scopes) {
            this(clientId, clientSecret, authorizationUri, tokenUri, scopes, null);
        }

        /** 授权和换票按显式 HTTP/HTTPS 地址通信，拒绝嵌入凭据与片段。 */
        @ConstructorBinding
        public OAuth {
            scopes = scopes == null ? Set.of() : Set.copyOf(scopes);
            if (clientId == null || clientId.isBlank() || clientSecret == null || clientSecret.isBlank()
                    || !isPublicEndpoint(authorizationUri) || !isHttp(tokenUri) || !validPort(tokenUri)
                    || scopes.contains("openid")
                    || logoutUri != null && (!isPublicEndpoint(logoutUri) || logoutUri.getRawQuery() != null)) {
                throw new IllegalArgumentException("Invalid Gateway BFF OAuth client registration");
            }
        }

        /** 避免配置诊断输出客户端秘密。 */
        @Override
        public String toString() {
            return "OAuth[clientId=" + clientId + "]";
        }
    }

}
