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
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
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

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;

import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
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

    // Reactor Netty 在进程内复用 TLS 上下文，多个测试服务应共用同一张临时证书。
    private static Path testStore;
    private static final String STORE_PASSWORD = BffSessionService.secret();

    private final HttpServer server;
    private final HttpsServer tokenServer;
    private final String priorStore = System.getProperty("javax.net.ssl.trustStore");
    private final String priorPassword = System.getProperty("javax.net.ssl.trustStorePassword");
    private final Map<String, Client> clients;
    private final Map<String, Map<String, String>> grants = new ConcurrentHashMap<>();
    private final Map<String, AccessToken> tokens = new ConcurrentHashMap<>();
    private final Map<String, String> refreshTokens = new ConcurrentHashMap<>();
    private final JsonMapper mapper = JsonMapper.builder().build();
    private final Map<String, AtomicInteger> refreshes = new ConcurrentHashMap<>();
    private final AtomicReference<String> latestToken = new AtomicReference<>();

    /** 启动兼容已有单客户端测试的 IAM 及 API 服务。 */
    BffTestAuthorizationServer(int port, String clientSecret) throws Exception {
        this(port, Map.of(CLIENT, new Client(clientSecret, null, USER)));
    }

    /** 在回环地址启动支持独立 OAuth 客户端及精确回调的测试服务。 */
    BffTestAuthorizationServer(int port, Map<String, Client> clients) throws Exception {
        this.clients = Map.copyOf(clients);
        this.server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
        server.createContext("/oauth2/authorize", this::authorize);
        tokenServer = HttpsServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        tokenServer.setHttpsConfigurator(new HttpsConfigurator(tokenContext()));
        tokenServer.createContext("/oauth2/token", this::token);
        tokenServer.start();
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

    /** 模拟代理发布的 HTTPS 授权端点，与监听器共享随机端口。 */
    String authorizationUri() {
        return "https://iam.example.test:" + server.getAddress().getPort() + "/oauth2/authorize";
    }

    /** 仅在集成测试 JVM 中信任临时签发的回环证书，实际请求仍校验证书和主机。 */
    private static synchronized SSLContext tokenContext() throws Exception {
        if (testStore == null) {
            testStore = createStore();
        }
        var keys = KeyStore.getInstance(testStore.toFile(), STORE_PASSWORD.toCharArray());
        var managers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        managers.init(keys, STORE_PASSWORD.toCharArray());
        var context = SSLContext.getInstance("TLS");
        context.init(managers.getKeyManagers(), null, null);
        System.setProperty("javax.net.ssl.trustStore", testStore.toString());
        System.setProperty("javax.net.ssl.trustStorePassword", STORE_PASSWORD);
        return context;
    }

    /** 由当前 JDK 创建一次性测试证书和密钥库，进程退出时删除。 */
    private static Path createStore() throws Exception {
        Path directory = Files.createTempDirectory("bff-tls-");
        Path store = directory.resolve("fixture.p12");
        directory.toFile().deleteOnExit();
        store.toFile().deleteOnExit();
        var tool = Path.of(System.getProperty("java.home"), "bin", "keytool");
        var process = new ProcessBuilder(tool.toString(), "-genkeypair", "-alias", "iam", "-keyalg", "RSA",
                "-keystore", store.toString(), "-storetype", "PKCS12", "-storepass", STORE_PASSWORD,
                "-dname", "CN=localhost", "-ext", "SAN=ip:127.0.0.1").inheritIO().start();
        if (process.waitFor() != 0) {
            throw new IOException("Cannot generate test IAM certificate");
        }
        return store;
    }

    /** 换票和刷新经真实 HTTPS 连接访问测试 IAM。 */
    String tokenUri() {
        return "https://127.0.0.1:" + tokenServer.getAddress().getPort() + "/oauth2/token";
    }

    /** 验证浏览器收到的完整授权入口，再把路径和查询交给隔离的测试服务。 */
    static URI fixtureUri(URI location) {
        if (!"https".equals(location.getScheme()) || !"iam.example.test".equals(location.getHost())
                || !"/oauth2/authorize".equals(location.getRawPath())) {
            throw new AssertionError("Unexpected authorization endpoint");
        }
        return URI.create("http://127.0.0.1:" + location.getPort() + location.getRawPath() + "?" + location.getRawQuery());
    }

    /** 返回处理成功的续期次数。 */
    int refreshCount() {
        return refreshes.values().stream().mapToInt(AtomicInteger::get).sum();
    }

    /** 返回指定客户端处理成功的续期次数。 */
    int refreshCount(String clientId) {
        var count = refreshes.get(clientId);
        return count == null ? 0 : count.get();
    }

    /** 返回最近一次服务端令牌，用于比较两个网关入口。 */
    String latestAccessToken() {
        return latestToken.get();
    }

    /** 检查 PKCE 授权请求并重定向到应用回调。 */
    private void authorize(HttpExchange exchange) throws IOException {
        var query = form(exchange.getRequestURI().getRawQuery());
        var redirect = query.get("redirect_uri");
        var client = clients.get(query.getOrDefault("client_id", ""));
        if (client == null || !"S256".equals(query.get("code_challenge_method"))
                || redirect == null || !BffProperties.CALLBACK.equals(URI.create(redirect).getPath())
                || (client.callback() != null && !client.callback().toString().equals(redirect))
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
        String authorization = exchange.getRequestHeaders().getFirst("Authorization");
        String clientId = clients.entrySet().stream()
                .filter(entry -> basicCredentials(entry.getKey(), entry.getValue().secret()).equals(authorization))
                .map(Map.Entry::getKey).findFirst().orElse(null);
        if (clientId == null) {
            send(exchange, 401, Map.of("error", "invalid_client"));
            return;
        }
        var form = requestForm(exchange);
        if ("authorization_code".equals(form.get("grant_type"))) {
            String code = form.getOrDefault("code", "");
            var grant = grants.get(code);
            if (grant == null || !clientId.equals(grant.get("client_id"))
                    || !grant.get("redirect_uri").equals(form.get("redirect_uri"))
                    || !grant.get("code_challenge").equals(digest(form.get("code_verifier")))
                    || !grants.remove(code, grant)) {
                send(exchange, 400, Map.of("error", "invalid_grant"));
                return;
            }
            issue(exchange, clientId, 4);
        } else if ("refresh_token".equals(form.get("grant_type"))
                && refreshTokens.remove(form.getOrDefault("refresh_token", ""), clientId)) {
            refreshes.computeIfAbsent(clientId, ignored -> new AtomicInteger()).incrementAndGet();
            issue(exchange, clientId, 60);
        } else {
            send(exchange, 400, Map.of("error", "invalid_grant"));
        }
    }



    /** 构造应由对应机密 OAuth 客户端提供的 Basic 凭据。 */
    private String basicCredentials(String clientId, String secret) {
        return "Basic " + Base64.getEncoder().encodeToString((clientId + ":" + secret)
                .getBytes(StandardCharsets.UTF_8));
    }

    /** 发行带短期过期时间的 opaque token 和仅限当前客户端的 refresh token。 */
    private void issue(HttpExchange exchange, String clientId, int seconds) throws IOException {
        String access = BffSessionService.secret();
        String refresh = BffSessionService.secret();
        tokens.put(access, new AccessToken(clients.get(clientId).user(), Instant.now().plusSeconds(seconds)));
        refreshTokens.put(refresh, clientId);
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
        var access = tokens.get(token);
        if (access == null || !access.expiry().isAfter(Instant.now())) {
            send(exchange, 200, Map.of("active", false));
            return;
        }
        send(exchange, 200, Map.of("active", true, "sub", access.user(), "jti", BffSessionService.secret(),
                "tenantId", 73, SecurityConstants.AUTHORITIES_KEY, List.of(ROLE), "exp", access.expiry().getEpochSecond()));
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
                        "proofForwarded", exchange.getRequestHeaders().containsKey("X-Macula-Mfa-Code"),
                        "clientIp", exchange.getRequestHeaders().getOrDefault("X-Forwarded-For", List.of()),
                        "forwardedHost", exchange.getRequestHeaders().getOrDefault("X-Forwarded-Host", List.of()),
                        "forwardedProto", exchange.getRequestHeaders().getOrDefault("X-Forwarded-Proto", List.of()),
                        "forwardedPort", exchange.getRequestHeaders().getOrDefault("X-Forwarded-Port", List.of()),
                        "forwardedPrefix", exchange.getRequestHeaders().getOrDefault("X-Forwarded-Prefix", List.of()),
                        "forwardedPresent", exchange.getRequestHeaders().containsKey("Forwarded")));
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
        if (value == null) {
            return Map.of();
        }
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

    /**
     * 登记 fixture 的客户端秘密、可选精确回调和内省主体。
     * @since 6.1.0
     */
    record Client(String secret, URI callback, String user) {
    }

    /**
     * 保存测试令牌所属的主体和过期时间。
     * @since 6.1.0
     */
    private record AccessToken(String user, Instant expiry) {
    }

    /** 关闭回环测试服务。 */
    @Override
    public void close() {
        server.stop(0);
        tokenServer.stop(0);
        restore("javax.net.ssl.trustStore", priorStore);
        restore("javax.net.ssl.trustStorePassword", priorPassword);
    }

    /** 测试完成后恢复 JVM 原有的证书配置。 */
    private static void restore(String key, String value) {
        if (value == null) {
            System.clearProperty(key);
        } else {
            System.setProperty(key, value);
        }
    }
}
