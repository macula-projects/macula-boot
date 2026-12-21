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

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.ConstructorBinding;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.net.URI;
import java.time.Duration;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 定义 SPA 入口、IAM OAuth 客户端及会话期限。
 *
 * @author Macula
 * @since 5.0.27
 */
@ConfigurationProperties("macula.gateway.bff")
public final class BffProperties {

    private final boolean enabled;
    private final URI origin;
    private final OAuth oauth;
    private final Duration idleTimeout;
    private final Duration absoluteTimeout;
    private final Map<String, Client> clients;
    private final String localHttpTokenHost;

    /** 返回BFF 是否启用。 */
    public boolean enabled() {
        return enabled;
    }

    /** 返回规范化的公开入口。 */
    public URI origin() {
        return origin;
    }

    /** 返回当前入口的 OAuth 客户端配置。 */
    public OAuth oauth() {
        return oauth;
    }

    /** 返回会话空闲期限。 */
    public Duration idleTimeout() {
        return idleTimeout;
    }

    /** 返回会话最大存活期限。 */
    public Duration absoluteTimeout() {
        return absoluteTimeout;
    }

    /** 返回按登记名索引的只读客户端配置。 */
    public Map<String, Client> clients() {
        return clients;
    }

    /** 返回本地调试可用的内部 Token 服务名。 */
    public String localHttpTokenHost() {
        return localHttpTokenHost;
    }


    private static final Pattern LOCAL_SERVICE = Pattern.compile("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?");
    private static final String IPV6_LOOPBACK = "[::1]";
    private static final String EXPANDED_IPV6_LOOPBACK = "[0:0:0:0:0:0:0:1]";
    private static final Set<String> LOOPBACK = new HashSet<>(Arrays.asList("localhost", "127.0.0.1", IPV6_LOOPBACK, EXPANDED_IPV6_LOOPBACK));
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
        this(enabled, origin, oauth, idleTimeout, absoluteTimeout, Collections.emptyMap());
    }

    /** 构造多入口登记，内部 HTTP Token 地址需要单独指定受信服务名。 */
    public BffProperties(boolean enabled, URI origin, OAuth oauth, Duration idleTimeout, Duration absoluteTimeout,
            Map<String, Client> clients) {
        this(enabled, origin, oauth, idleTimeout, absoluteTimeout, clients, null);
    }

    /** 校验已启用的登记，并为新配置固定唯一的浏览器 Origin。 */
    @ConstructorBinding
    public BffProperties(boolean enabled, URI origin, OAuth oauth, Duration idleTimeout, Duration absoluteTimeout, Map<String, Client> clients, String localHttpTokenHost) {
        idleTimeout = idleTimeout == null ? Duration.ofMinutes(30) : idleTimeout;
        absoluteTimeout = absoluteTimeout == null ? Duration.ofHours(8) : absoluteTimeout;
        clients = clients == null ? Collections.emptyMap() : Collections.unmodifiableMap(new LinkedHashMap<>(clients));
        if (enabled) {
            validateSessionLifetime(idleTimeout, absoluteTimeout);
            if (localHttpTokenHost != null && !localHttpTokenHost.trim().isEmpty()
                    && !LOCAL_SERVICE.matcher(localHttpTokenHost).matches()) {
                throw new IllegalArgumentException("Gateway BFF local HTTP token host must be a single service name");
            }
            if (origin != null && "http".equals(origin.getScheme())) {
                origin = canonicalOrigin(origin);
            }
            validateRegistrations(origin, oauth, clients, localHttpTokenHost);
        }
        this.enabled = enabled;
        this.origin = origin;
        this.oauth = oauth;
        this.idleTimeout = idleTimeout;
        this.absoluteTimeout = absoluteTimeout;
        this.clients = clients;
        this.localHttpTokenHost = localHttpTokenHost;
    }

    /** 会话寿命必须为正，且绝对期限不能短于空闲期限。 */
    private static void validateSessionLifetime(Duration idleTimeout, Duration absoluteTimeout) {
        if (idleTimeout.toMillis() < 1 || absoluteTimeout.compareTo(idleTimeout) < 0
                || absoluteTimeout.compareTo(Duration.ofDays(7)) > 0) {
            throw new IllegalArgumentException("Invalid Gateway BFF session lifetime");
        }
    }

    /** 为 OAuth 和会话装配保留当前登记及内部 Token 受信服务。 */
    BffProperties scoped(Client client) {
        return new BffProperties(true, client.origin(), client.oauth(), idleTimeout, absoluteTimeout, Collections.emptyMap(),
                localHttpTokenHost);
    }

    /** 启动时拒绝混配及规范化后重复的入口。 */
    private static void validateRegistrations(URI origin, OAuth oauth, Map<String, Client> clients,
            String tokenHost) {
        if (clients.isEmpty()) {
            validateClient(origin, oauth, tokenHost);
            return;
        }
        if (origin != null || oauth != null) {
            throw new IllegalArgumentException("Gateway BFF single-client and multi-client settings cannot be combined");
        }
        Set<String> authorities = new HashSet<String>();
        clients.forEach((name, client) -> {
            validateClient(client.origin(), client.oauth(), tokenHost);
            if (!CLIENT_NAME.matcher(name).matches()
                    || authorityAliases(client.origin()).stream().anyMatch(alias -> !authorities.add(alias))) {
                throw new IllegalArgumentException("Invalid Gateway BFF client name or duplicate origin");
            }
        });
    }

    /** 回环 HTTP 入口可以使用明确指定的内部 Token 服务；HTTPS 入口不使用该例外。 */
    private static void validateClient(URI origin, OAuth oauth, String tokenHost) {
        if (!isOrigin(origin) || oauth == null) {
            throw new IllegalArgumentException("Invalid Gateway BFF origin or OAuth client");
        }
        URI token = oauth.tokenUri();
        if ("http".equals(token.getScheme()) && !isLoopback(token)
                && (!"http".equals(origin.getScheme()) || !token.getHost().equalsIgnoreCase(tokenHost))) {
            throw new IllegalArgumentException("Invalid Gateway BFF HTTP token endpoint");
        }
    }

    /** 公开入口只包含权威地址，HTTP 结构只接受明确回环主机。 */
    private static boolean isOrigin(URI origin) {
        return isHttp(origin) && ("https".equals(origin.getScheme()) || isLoopback(origin))
                && origin.getRawQuery() == null && origin.getRawPath().isEmpty();
    }

    /** 根据公开协议省略默认端口，保留非默认端口和回环形态。 */
    static URI canonicalOrigin(URI origin) {
        if (!isOrigin(origin) || origin.getRawAuthority().endsWith(":")
                || origin.getPort() == 0 || origin.getPort() > 65535) {
            throw new IllegalArgumentException("Invalid Gateway BFF client origin");
        }
        int port = origin.getPort();
        return URI.create(origin.getScheme() + "://" + canonicalHost(origin.getHost())
                + (port == -1 || port == defaultPort(origin) ? "" : ":" + port));
    }

    /** 将支持的展开 IPv6 回环地址转换为浏览器使用的规范形式。 */
    static String canonicalHost(String host) {
        return EXPANDED_IPV6_LOOPBACK.equals(host) ? IPV6_LOOPBACK : host.toLowerCase(Locale.ROOT);
    }

    /** 显式默认端口和浏览器省略端口的 Host 使用同一登记。 */
    static Set<String> authorityAliases(URI origin) {
        String authority = origin.getRawAuthority().toLowerCase(Locale.ROOT);
        return origin.getPort() == -1 ? new HashSet<>(Arrays.asList(authority, authority + ":" + defaultPort(origin))) : Collections.singleton(authority);
    }

    /** 返回公开协议的默认端口。 */
    private static int defaultPort(URI origin) {
        return "https".equals(origin.getScheme()) ? 443 : 80;
    }

    /** 只按 URI 主机文字判断回环，避免把 DNS 解析结果用作浏览器入口信任。 */
    private static boolean isLoopback(URI uri) {
        return uri.getHost() != null && LOOPBACK.contains(uri.getHost().toLowerCase(Locale.ROOT));
    }

    /**
     * 一个公开入口及其独立的 IAM OAuth 客户端。
     *
     * @since 5.0.27
     */
    public static final class Client {

        private final URI origin;
        private final OAuth oauth;

        /** 返回规范化的公开入口。 */
        public URI origin() {
            return origin;
        }

        /** 返回当前入口的 OAuth 客户端配置。 */
        public OAuth oauth() {
            return oauth;
        }


        /** 固定用于 Origin 检查和回调的入口形态。 */
        public Client(URI origin, OAuth oauth) {
            origin = canonicalOrigin(origin);
            Objects.requireNonNull(oauth, "Gateway BFF client OAuth settings are required");
            this.origin = origin;
            this.oauth = oauth;
        }
    }

    /** 判断 URL 可否作为固定 HTTP 服务地址，拒绝用户信息和片段。 */
    static boolean isHttp(URI uri) {
        return uri != null && uri.getHost() != null && uri.getRawUserInfo() == null && uri.getRawFragment() == null
                && ("http".equals(uri.getScheme()) || "https".equals(uri.getScheme()));
    }

    /**
     * 固定 OAuth 服务端点及机密客户端注册信息。
     * @since 5.0.27
     */
    public static final class OAuth {

        private final String clientId;
        private final String clientSecret;
        private final URI authorizationUri;
        private final URI tokenUri;
        private final Set<String> scopes;
        private final boolean pkceEnabled;

        /** 返回IAM 客户端 ID。 */
        public String clientId() {
            return clientId;
        }

        /** 返回仅供服务端使用的 OAuth 客户端秘密。 */
        public String clientSecret() {
            return clientSecret;
        }

        /** 返回浏览器访问的固定 IAM 授权地址。 */
        public URI authorizationUri() {
            return authorizationUri;
        }

        /** 返回服务端交换 OAuth Token 的固定地址。 */
        public URI tokenUri() {
            return tokenUri;
        }

        /** 返回允许请求的 OAuth Scope 集合。 */
        public Set<String> scopes() {
            return scopes;
        }

        /** 当前登记默认使用 S256，仅旧 OAuth 服务可显式关闭。 */
        public boolean pkceEnabled() {
            return pkceEnabled;
        }

        /** 保留原构造入口，已有调用方继续使用 PKCE。 */
        public OAuth(String clientId, String clientSecret, URI authorizationUri, URI tokenUri, Set<String> scopes) {
            this(clientId, clientSecret, authorizationUri, tokenUri, scopes, true);
        }

        /** 绑定 OAuth 登记，即使关闭 PKCE 也必须提供机密客户端凭据。 */
        @ConstructorBinding
        public OAuth(String clientId, String clientSecret, URI authorizationUri, URI tokenUri, Set<String> scopes,
                @DefaultValue("true") boolean pkceEnabled) {
            scopes = scopes == null ? Collections.emptySet() : Collections.unmodifiableSet(new HashSet<>(scopes));
            if (clientId == null || clientId.trim().isEmpty() || clientSecret == null || clientSecret.trim().isEmpty()
                    || !isOAuthUri(authorizationUri, false) || !isOAuthUri(tokenUri, true) || scopes.contains("openid")) {
                throw new IllegalArgumentException("Invalid Gateway BFF OAuth client registration");
            }
            this.clientId = clientId;
            this.clientSecret = clientSecret;
            this.authorizationUri = authorizationUri;
            this.tokenUri = tokenUri;
            this.scopes = scopes;
            this.pkceEnabled = pkceEnabled;
        }

        /** HTTP 浏览器授权仅接收回环；内部 Token 服务还需由登记校验。 */
        private static boolean isOAuthUri(URI uri, boolean tokenEndpoint) {
            return isHttp(uri) && ("https".equals(uri.getScheme()) || isLoopback(uri)
                    || tokenEndpoint && LOCAL_SERVICE.matcher(uri.getHost()).matches()
                            && uri.getPort() != 0 && uri.getPort() <= 65535 && !uri.getRawAuthority().endsWith(":")
                            && uri.getRawPath().startsWith("/") && uri.getRawPath().length() > 1
                            && uri.getRawQuery() == null);
        }

        /** 避免配置诊断输出客户端秘密。 */
        @Override
        public String toString() {
            return "OAuth[clientId=" + clientId + "]";
        }
    }

}
