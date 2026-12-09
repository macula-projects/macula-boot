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
import java.util.Set;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 定义 SPA 入口、IAM OAuth 客户端及会话期限。
 *
 * @author Macula
 * @since 6.1.0
 */
@ConfigurationProperties("macula.gateway.bff")
public record BffProperties(boolean enabled, URI origin, OAuth oauth, Duration idleTimeout, Duration absoluteTimeout) {

    static final String LOGIN = "/bff/login";
    static final String CALLBACK = "/bff/oauth2/callback";
    static final String SESSION = "/bff/session";
    static final String LOGOUT = "/bff/logout";
    static final String SESSION_COOKIE = "__Host-macula-bff";
    static final String LOGIN_COOKIE = "__Host-macula-bff-login";
    static final String CSRF_HEADER = "X-BFF-CSRF";
    static final Duration LOGIN_TTL = Duration.ofMinutes(5);

    /**
     * 检查启用配置并为会话设置有界默认值。
     */
    public BffProperties {
        idleTimeout = idleTimeout == null ? Duration.ofMinutes(30) : idleTimeout;
        absoluteTimeout = absoluteTimeout == null ? Duration.ofHours(8) : absoluteTimeout;
        if (enabled && (!isHttp(origin) || !"https".equals(origin.getScheme()) || origin.getRawQuery() != null
                || !origin.getRawPath().isEmpty() || oauth == null || idleTimeout.toMillis() < 1
                || absoluteTimeout.compareTo(idleTimeout) < 0 || absoluteTimeout.compareTo(Duration.ofDays(7)) > 0)) {
            throw new IllegalArgumentException("Invalid Gateway BFF origin, OAuth client or session lifetime");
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
    public record OAuth(String clientId, String clientSecret, URI authorizationUri, URI tokenUri, Set<String> scopes) {

        /** 校验客户端支持后端授权码交换。 */
        public OAuth {
            scopes = scopes == null ? Set.of() : Set.copyOf(scopes);
            if (clientId == null || clientId.isBlank() || clientSecret == null || clientSecret.isBlank()
                    || !isOAuthUri(authorizationUri) || !isOAuthUri(tokenUri) || scopes.contains("openid")) {
                throw new IllegalArgumentException("Invalid Gateway BFF OAuth client registration");
            }
        }

        /** OAuth 机密客户端远程通信使用 TLS，本机测试服务允许 HTTP。 */
        private static boolean isOAuthUri(URI uri) {
            return isHttp(uri) && ("https".equals(uri.getScheme())
                    || "127.0.0.1".equals(uri.getHost()) || "localhost".equalsIgnoreCase(uri.getHost()));
        }

        /** 避免配置诊断输出客户端秘密。 */
        @Override
        public String toString() {
            return "OAuth[clientId=" + clientId + "]";
        }
    }

}
