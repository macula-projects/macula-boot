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

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import dev.macula.boot.constants.SecurityConstants;
import tools.jackson.databind.json.JsonMapper;

/**
 * 回环地址上的测试 IAM 和下游 API，供集成测试及浏览器示例共用。
 *
 * @author Macula
 * @since 6.1.0
 */
final class BffTestAuthorizationServer implements AutoCloseable {

    static final String USER_PATH = "/consumer/api/v1/consumer/user";
    static final String ORDER_PATH = "/consumer/api/v1/consumer/orders";
    static final String PLAIN_PATH = "/consumer/api/v1/consumer/plain";
    static final String SECURE_PATH = "/consumer/api/v1/consumer/secure";
    static final String ROLE = "BFF_DEMO";
    static final String CHALLENGE = "c".repeat(43);
    static final String MFA_CODE = "123456";
    static final String CLIENT = "bff-demo";
    static final String USER = "spa-fixture-user";
    static final String UNAVAILABLE_TOKEN = "fixture-introspection-unavailable";

    private final HttpServer server;
    private final String clientSecret;
    private final Map<String, Map<String, String>> grants = new ConcurrentHashMap<>();
    private final Map<String, Instant> tokens = new ConcurrentHashMap<>();
    private final Map<String, String> refreshTokens = new ConcurrentHashMap<>();
    private final JsonMapper mapper = JsonMapper.builder().build();
    private final AtomicInteger refreshes = new AtomicInteger();
    private final AtomicReference<String> latestToken = new AtomicReference<>();

    /** 启动仅监听本机的 IAM 及 API 测试服务。 */
    BffTestAuthorizationServer(int port, String clientSecret) throws IOException {
        this.clientSecret = clientSecret;
        this.server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
        server.createContext("/oauth2/authorize", this::authorize);
        server.createContext("/oauth2/token", this::token);
        server.createContext("/oauth2/introspect", this::introspect);
        server.createContext("/oauth2/mfa/gateway/check", this::challenge);
        server.createContext("/oauth2/mfa/gateway/verify", this::verify);
        server.createContext(USER_PATH, this::user);
        server.createContext(ORDER_PATH, this::user);
        server.createContext(PLAIN_PATH, this::user);
        server.createContext(SECURE_PATH, this::user);
        server.start();
    }

    /** 返回测试服务的固定目标 Origin。 */
    String origin() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    /** 返回处理成功的续期次数。 */
    int refreshCount() {
        return refreshes.get();
    }

    /** 返回最近一次服务端令牌，用于比较两个网关入口。 */
    String latestAccessToken() {
        return latestToken.get();
    }

    /** 检查 PKCE 授权请求并重定向到应用回调。 */
    private void authorize(HttpExchange exchange) throws IOException {
        var query = form(exchange.getRequestURI().getRawQuery());
        var redirect = query.get("redirect_uri");
        if (!CLIENT.equals(query.get("client_id")) || !"S256".equals(query.get("code_challenge_method"))
                || redirect == null || !"/bff/oauth2/callback".equals(URI.create(redirect).getPath())
                || query.get("state") == null || query.get("code_challenge") == null) {
            send(exchange, 400, Map.of("error", "invalid_request"));
            return;
        }
        String code = BffSessionService.secret();
        grants.put(code, query);
        exchange.getResponseHeaders().set("Location", redirect + "?code=" + code + "&state="
                + URLEncoder.encode(query.get("state"), StandardCharsets.UTF_8));
        exchange.sendResponseHeaders(302, -1);
        exchange.close();
    }

    /** 消费授权码或轮换 refresh token，仅向认证的测试客户端发放凭据。 */
    private void token(HttpExchange exchange) throws IOException {
        String expected = "Basic " + Base64.getEncoder().encodeToString((CLIENT + ":" + clientSecret)
                .getBytes(StandardCharsets.UTF_8));
        if (!expected.equals(exchange.getRequestHeaders().getFirst("Authorization"))) {
            send(exchange, 401, Map.of("error", "invalid_client"));
            return;
        }
        var form = requestForm(exchange);
        if ("authorization_code".equals(form.get("grant_type"))) {
            var grant = grants.remove(form.getOrDefault("code", ""));
            if (grant == null || !grant.get("redirect_uri").equals(form.get("redirect_uri"))
                    || !grant.get("code_challenge").equals(digest(form.get("code_verifier")))) {
                send(exchange, 400, Map.of("error", "invalid_grant"));
                return;
            }
            issue(exchange, 4);
        } else if ("refresh_token".equals(form.get("grant_type"))
                && refreshTokens.remove(form.getOrDefault("refresh_token", "")) != null) {
            refreshes.incrementAndGet();
            issue(exchange, 60);
        } else {
            send(exchange, 400, Map.of("error", "invalid_grant"));
        }
    }

    /** 发行带短期过期时间的 opaque token 和一次性 refresh token。 */
    private void issue(HttpExchange exchange, int seconds) throws IOException {
        String access = BffSessionService.secret();
        String refresh = BffSessionService.secret();
        tokens.put(access, Instant.now().plusSeconds(seconds));
        refreshTokens.put(refresh, access);
        latestToken.set(access);
        send(exchange, 200, Map.of("token_type", "Bearer", "access_token", access,
                "refresh_token", refresh, "expires_in", seconds));
    }

    /** 返回业务租户、角色和基于 OAuth token 的可信主体。 */
    private void introspect(HttpExchange exchange) throws IOException {
        String token = requestForm(exchange).getOrDefault("token", "");
        if (UNAVAILABLE_TOKEN.equals(token)) {
            send(exchange, 503, Map.of("error", "temporarily_unavailable"));
            return;
        }
        Instant expiry = tokens.get(token);
        if (expiry == null || !expiry.isAfter(Instant.now())) {
            send(exchange, 200, Map.of("active", false));
            return;
        }
        send(exchange, 200, Map.of("active", true, "sub", USER, "jti", BffSessionService.secret(),
                "tenantId", 73, SecurityConstants.AUTHORITIES_KEY, List.of(ROLE), "exp", expiry.getEpochSecond()));
    }

    /** 发出由当前有效 OAuth 凭据绑定的 MFA 挑战。 */
    private void challenge(HttpExchange exchange) throws IOException {
        var form = requestForm(exchange);
        if (tokens.containsKey(form.getOrDefault("token", ""))) {
            send(exchange, 200, Map.of("status", "MFA_REQUIRED", "challengeId", CHALLENGE,
                    "expiresIn", 60, "factors", List.of("TOTP")));
        } else {
            send(exchange, 200, Map.of("status", "TOKEN_INVALID"));
        }
    }

    /** 验证测试挑战并发布短期证明。 */
    private void verify(HttpExchange exchange) throws IOException {
        var form = requestForm(exchange);
        if (tokens.containsKey(form.getOrDefault("token", "")) && CHALLENGE.equals(form.get("mfa_token"))
                && MFA_CODE.equals(form.get("code")) && "TOTP".equals(form.get("factor"))) {
            send(exchange, 200, Map.of("status", "SATISFIED", "proofExpiresAt", Instant.now().plusSeconds(30).toString()));
        } else {
            send(exchange, 200, Map.of("status", "MFA_FAILED"));
        }
    }

    /** 验收下游只收到内部 JWT 和业务身份。 */
    private void user(HttpExchange exchange) throws IOException {
        String authorization = exchange.getRequestHeaders().getFirst("Authorization");
        if (authorization != null && authorization.startsWith("Bearer ")) {
            try {
                var claims = SignedJWT.parse(authorization.substring(7)).getJWTClaimsSet();
                if (SECURE_PATH.equals(exchange.getRequestURI().getPath())) {
                    send(exchange, 200, Map.of("data", Map.of("user", claims.getSubject())));
                    return;
                }
                send(exchange, 200, Map.of("user", claims.getSubject(), "tenantId", claims.getLongClaim("tenantId"),
                        "cookieForwarded", exchange.getRequestHeaders().containsKey("Cookie"),
                        "proofForwarded", exchange.getRequestHeaders().containsKey("X-Macula-Mfa-Code")));
                return;
            } catch (java.text.ParseException error) {
                send(exchange, 401, Map.of("error", "expected_internal_jwt"));
                return;
            }
        }
        send(exchange, 401, Map.of("error", "expected_internal_jwt"));
    }

    /** 解码标准 form 请求。 */
    private Map<String, String> requestForm(HttpExchange exchange) throws IOException {
        return form(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
    }

    /** 将 fixture 使用的查询或表单参数解码为键值对。 */
    private Map<String, String> form(String value) {
        Map<String, String> result = new HashMap<>();
        for (String field : value.split("&")) {
            var pair = field.split("=", 2);
            if (pair.length == 2) {
                result.put(URLDecoder.decode(pair[0], StandardCharsets.UTF_8),
                        URLDecoder.decode(pair[1], StandardCharsets.UTF_8));
            }
        }
        return result;
    }

    /** 根据 verifier 计算 PKCE S256 challenge。 */
    private String digest(String verifier) {
        try {
            return verifier == null ? "" : Base64.getUrlEncoder().withoutPadding().encodeToString(
                    MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII)));
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException(error);
        }
    }

    /** 将固定测试协议结构写入 HTTP 响应。 */
    private void send(HttpExchange exchange, int status, Map<String, ?> value) throws IOException {
        byte[] bytes = mapper.writeValueAsBytes(value);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (var response = exchange.getResponseBody()) {
            response.write(bytes);
        }
    }

    /** 关闭回环测试服务。 */
    @Override
    public void close() {
        server.stop(0);
    }
}
