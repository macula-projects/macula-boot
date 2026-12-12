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


package dev.macula.example.gateway.crypto;

import cn.hutool.core.net.URLDecoder;
import cn.hutool.core.util.HexUtil;
import cn.hutool.crypto.SmUtil;
import cn.hutool.crypto.asymmetric.KeyType;
import cn.hutool.crypto.asymmetric.SM2;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import dev.macula.boot.result.ApiResultCode;
import dev.macula.boot.result.Result;
import dev.macula.boot.starter.cloud.gateway.config.GatewayProperties;
import dev.macula.boot.starter.cloud.gateway.constants.GatewayConstants;
import dev.macula.boot.starter.cloud.gateway.filter.BodyGlobalFilter;
import dev.macula.boot.starter.cloud.gateway.filter.CryptoGlobalFilter;
import dev.macula.boot.starter.cloud.gateway.filter.SignCheckGlobalFilter;
import dev.macula.boot.starter.cloud.gateway.filter.ProtectUrlsEndpointFilter;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import dev.macula.boot.starter.cloud.gateway.security.ResourceServerConfiguration;
import org.springframework.boot.autoconfigure.security.oauth2.resource.OAuth2ResourceServerProperties;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.logging.LogLevel;
import org.springframework.boot.logging.LoggerConfiguration;
import org.springframework.boot.logging.LoggingSystem;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.ClassPathResource;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.cloud.gateway.filter.OrderedGatewayFilter;
import org.springframework.cloud.gateway.filter.factory.StripPrefixGatewayFilterFactory;
import org.springframework.cloud.gateway.handler.FilteringWebHandler;
import org.springframework.cloud.gateway.route.Route;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.data.redis.core.HashOperations;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.reactive.HttpHandler;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.oauth2.core.DefaultOAuth2AuthenticatedPrincipal;
import org.springframework.security.oauth2.server.resource.introspection.BadOpaqueTokenException;
import org.springframework.security.oauth2.server.resource.introspection.ReactiveOpaqueTokenIntrospector;
import org.springframework.security.web.server.WebFilterChainProxy;
import org.springframework.test.web.reactive.server.EntityExchangeResult;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.reactive.function.server.RouterFunctions;
import org.springframework.web.server.WebHandler;
import org.springframework.http.server.PathContainer;
import org.springframework.http.server.reactive.ReactorHttpHandlerAdapter;
import org.springframework.web.server.adapter.WebHttpHandlerBuilder;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.netty.DisposableServer;
import reactor.netty.http.client.HttpClient;
import reactor.netty.http.server.HttpServer;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.springframework.cloud.gateway.support.ServerWebExchangeUtils.GATEWAY_PREDICATE_PATH_CONTAINER_ATTR;
import static org.springframework.cloud.gateway.support.ServerWebExchangeUtils.GATEWAY_ROUTE_ATTR;

/**
 * 使用实际浏览器适配代码、Gateway 过滤链和 HTTP 下游桩验证加密签名及普通请求。
 * 不加载业务应用自动配置，不连接 Nacos、Redis、OAuth 或真实 consumer/provider。
 *
 * @author Codex
 * @since 5.x
 */
class CryptoDemoIT {
    private static final String API = "/consumer/api/v1/consumer";
    private static final String GATEWAY_LOGGER = "dev.macula.boot.starter.cloud.gateway";
    private static final Duration TIMEOUT = Duration.ofSeconds(20);
    private static final CryptoLocaleServiceImpl CRYPTO = new CryptoLocaleServiceImpl();
    private static final AtomicReference<String> DOWNSTREAM_URI = new AtomicReference<>();
    private static final AtomicReference<String> DOWNSTREAM_BODY = new AtomicReference<>();
    private static final AtomicReference<String> DOWNSTREAM_KEY = new AtomicReference<>();
    private static DisposableServer downstream;
    private static DisposableServer gateway;
    private static WebTestClient client;
    private static ProtectUrlsEndpointFilter protectUrls;
    private static LoggingSystem loggingSystem;
    private static LogLevel priorGatewayLogLevel;

    /** 启动真实过滤器和隔离的 HTTP 回声桩；不触发外部自动配置。 */
    @BeforeAll
    static void startServers() throws Exception {
        CRYPTO.afterPropertiesSet();
        downstream = HttpServer.create().host("127.0.0.1").port(0).handle((request, response) -> {
            DOWNSTREAM_URI.set(request.uri());
            DOWNSTREAM_KEY.set(request.requestHeaders().get("sm4-key"));
            return request.receive().aggregate().asString(StandardCharsets.UTF_8).defaultIfEmpty("")
                .flatMap(body -> {
                    DOWNSTREAM_BODY.set(body);
                    Object data;
                    if (request.method().name().equals("GET")) {
                        String query = URI.create(request.uri()).getRawQuery();
                        String value = URLDecoder.decode(query.substring("str=".length()), StandardCharsets.UTF_8, true);
                        data = request.uri().startsWith("/api/v1/consumer/plain?") ? "Plain " + value : "Hello " + value + ",demo";
                    } else {
                        data = JSONUtil.parseObj(body);
                    }
                    return response.header("Content-Type", "application/json")
                        .sendString(Mono.just(JSONUtil.toJsonStr(Result.success(data)))).then();
                });
        }).bindNow(TIMEOUT);
        // 读取实际 local 配置，避免测试重写一份配置而漏掉示例 YAML 错误。
        StandardEnvironment environment = new StandardEnvironment();
        new YamlPropertySourceLoader().load("demo", new ClassPathResource("application.yml"))
            .forEach(source -> environment.getPropertySources().addFirst(source));
        GatewayProperties properties = Binder.get(environment)
            .bind("macula.gateway", Bindable.of(GatewayProperties.class)).get();
        assertThat(properties.isForceCrypto()).isTrue();
        assertThat(properties.getProtectUrls().isForceCrypto()).isTrue();
        assertThat(properties.isCryptoSwitch()).isTrue();
        assertThat(properties.isSignSwitch()).isTrue();
        assertThat(properties.isForceSign()).isTrue();
        assertThat(properties.getProtectUrls().getSign()).containsExactly(API + "/echo/*", API + "/user");
        List<String> ignoreUrls = Binder.get(environment)
            .bind("macula.gateway.security.ignore-urls", Bindable.listOf(String.class)).get();
        assertThat(ignoreUrls).contains("/crypto-demo/**", API + "/plain").doesNotContain(API + "/user");
        String configuredLogLevel = environment.getProperty("logging.level." + GATEWAY_LOGGER);
        assertThat(configuredLogLevel).isEqualTo("info");
        loggingSystem = LoggingSystem.get(CryptoDemoIT.class.getClassLoader());
        LoggerConfiguration priorConfiguration = loggingSystem.getLoggerConfiguration(GATEWAY_LOGGER);
        priorGatewayLogLevel = priorConfiguration == null ? null : priorConfiguration.getConfiguredLevel();
        loggingSystem.setLogLevel(GATEWAY_LOGGER, LogLevel.INFO);
        String signatureLogger = LoggerFactory.getLogger(SignCheckGlobalFilter.class).getName();
        assertThat(loggingSystem.getLoggerConfiguration(signatureLogger).getEffectiveLevel())
            .isEqualTo(LogLevel.INFO);
        RedisTemplate<String, Object> redis = nonceStore();
        GlobalFilter proxy = (exchange, chain) -> HttpClient.create()
            .request(io.netty.handler.codec.http.HttpMethod.valueOf(exchange.getRequest().getMethod().name()))
            .uri("http://127.0.0.1:" + downstream.port() + exchange.getRequest().getURI().getRawPath()
                + (exchange.getRequest().getURI().getRawQuery() == null ? "" : "?" + exchange.getRequest().getURI().getRawQuery()))
            .send((request, outbound) -> outbound.sendByteArray(exchange.getRequest().getBody().map(buffer -> {
                byte[] bytes = new byte[buffer.readableByteCount()];
                buffer.read(bytes);
                DataBufferUtils.release(buffer);
                return bytes;
            })))
            .responseSingle((response, bytes) -> bytes.asByteArray()).flatMap(bytes -> {
                exchange.getResponse().getHeaders().set("Content-Type", "application/json");
                return exchange.getResponse().writeWith(Flux.just(exchange.getResponse().bufferFactory().wrap(bytes)));
            });
        FilteringWebHandler filters = new FilteringWebHandler(
            Arrays.asList(new BodyGlobalFilter(properties.getMaxCachedBodySize()),
                new SignCheckGlobalFilter(CRYPTO, properties, redis), new CryptoGlobalFilter(CRYPTO, properties), proxy));
        Route route = Route.async().id("consumer-test").uri("http://127.0.0.1:" + downstream.port())
            .predicate(exchange -> true)
            .filter(new OrderedGatewayFilter(new StripPrefixGatewayFilterFactory()
                .apply(new StripPrefixGatewayFilterFactory.Config()), 1)).build();
        WebHandler staticResources = RouterFunctions.toWebHandler(RouterFunctions.resources(
            "/crypto-demo/**", new ClassPathResource("static/crypto-demo/")));
        ResourceServerConfiguration security = new ResourceServerConfiguration(new OAuth2ResourceServerProperties(), redis) {
            @Override
            public ReactiveOpaqueTokenIntrospector opaqueTokenIntrospector() {
                return token -> "test-only-token".equals(token)
                    ? Mono.just(new DefaultOAuth2AuthenticatedPrincipal(
                        Collections.singletonMap("sub", "demo"), Collections.emptyList()))
                    : Mono.error(new BadOpaqueTokenException("Unknown test token"));
            }
        };
        security.setIgnoreUrls(new ArrayList<>(ignoreUrls));
        WebFilterChainProxy securityFilter = new WebFilterChainProxy(
            security.securityWebFilterChain(ServerHttpSecurity.http(), security.authorizationManager(redis)));
        protectUrls = new ProtectUrlsEndpointFilter(CRYPTO, properties, null);
        HttpHandler handler = WebHttpHandlerBuilder.webHandler(exchange -> {
            String path = exchange.getRequest().getPath().value();
            if (path.startsWith("/crypto-demo/")) {
                return staticResources.handle(exchange);
            }
            if (!path.startsWith("/consumer/")) {
                exchange.getResponse().setStatusCode(HttpStatus.NOT_FOUND);
                return exchange.getResponse().setComplete();
            }
            exchange.getAttributes().put(GATEWAY_ROUTE_ATTR, route);
            exchange.getAttributes().put(GATEWAY_PREDICATE_PATH_CONTAINER_ATTR,
                PathContainer.parsePath(exchange.getRequest().getURI().getRawPath()));
            return filters.handle(exchange);
        }).filter(protectUrls, securityFilter).build();
        gateway = HttpServer.create().host("127.0.0.1").port(0)
            .handle(new ReactorHttpHandlerAdapter(handler)).bindNow(TIMEOUT);
        client = WebTestClient.bindToServer().baseUrl("http://127.0.0.1:" + gateway.port())
            .responseTimeout(TIMEOUT).build();
    }

    /** 以测试替身模拟顺序 nonce 查重，不证明真实 Redis 连通性、TTL 或并发原子性。 */
    @SuppressWarnings("unchecked")
    private static RedisTemplate<String, Object> nonceStore() {
        Set<String> seen = ConcurrentHashMap.newKeySet();
        RedisTemplate<String, Object> redis = mock(RedisTemplate.class);
        ValueOperations<String, Object> values = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(values);
        when(redis.hasKey(anyString())).thenAnswer(call -> seen.contains(call.getArgument(0)));
        doAnswer(call -> {
            seen.add(call.getArgument(0));
            return null;
        }).when(values).set(anyString(), any(), any(Duration.class));
        HashOperations<String, Object, Object> hashes = mock(HashOperations.class);
        when(redis.opsForHash()).thenReturn(hashes);
        when(hashes.entries(anyString())).thenReturn(Collections.emptyMap());
        return redis;
    }

    /** 释放两个临时 HTTP 监听器。 */
    @AfterAll
    static void stopServers() {
        if (gateway != null) {
            gateway.disposeNow(TIMEOUT);
        }
        if (downstream != null) {
            downstream.disposeNow(TIMEOUT);
        }
        if (protectUrls != null) {
            protectUrls.close();
        }
        if (loggingSystem != null) {
            loggingSystem.setLogLevel(GATEWAY_LOGGER, priorGatewayLogLevel);
        }
    }

    @Test
    void servesDemoAnonymouslyAndRequiresAuthenticationForUser() {
        client.get().uri("/crypto-demo/index.html").exchange().expectStatus().isOk()
            .expectBody(String.class).value(html -> assertThat(html).contains("request.js"));
        client.get().uri("/crypto-demo/request.js").exchange().expectStatus().isOk();
        client.post().uri(API + "/user").exchange().expectStatus().isUnauthorized();
    }

    /** 示例默认拒绝缺少加密头的请求，封装密钥后返回可解密的保护清单。 */
    @Test
    void exposesExistingKeyAndProtectedUrls() throws Exception {
        String publicKey = get(GatewayConstants.PROTECT_KEY_ENDPOINT).getStr("data");
        assertThat(publicKey).isEqualTo(CRYPTO.getSm2PublicKey());
        JSONObject rejected = get(GatewayConstants.PROTECT_URLS_ENDPOINT);
        assertThat(rejected.getStr("code")).isEqualTo(ApiResultCode.API_CRYPTO_KEY_NOT_EXIST.getCode());
        assertThat(rejected.get("data")).isNull();

        String sm4Key = "0123456789abcdef0123456789abcdef";
        String wrapped = SmUtil.sm2(null, HexUtil.decodeHex(publicKey)).encryptHex(sm4Key, KeyType.PublicKey);
        EntityExchangeResult<String> response = client.get().uri(GatewayConstants.PROTECT_URLS_ENDPOINT)
            .header(GatewayConstants.SM4_KEY, wrapped).header(GatewayConstants.SYM_ALG, "SM4")
            .exchange().expectStatus().isOk().expectHeader().valueEquals("Cache-Control", "no-store")
            .expectBody(String.class).returnResult();
        assertThat(response.getResponseBody()).doesNotContain(API);
        String ciphertext = JSONUtil.parseObj(response.getResponseBody()).getStr("data");
        JSONObject decrypted = JSONUtil.parseObj(CRYPTO.decrypt(ciphertext, sm4Key));
        assertThat(decrypted.keySet()).containsExactlyInAnyOrder("crypto", "sign");
        assertThat(decrypted.getJSONArray("crypto").toList(String.class))
            .containsExactly(API + "/echo/*", API + "/user");
        assertThat(decrypted.getJSONArray("sign").toList(String.class))
            .containsExactly(API + "/echo/*", API + "/user");
    }

    /** 重建 Demo 页面请求实例后，实际 HTTP 调用复用标签页的封装值并解密响应。 */
    @Test
    void reusesSessionKeyAcrossRealHttpRequests() throws Exception {
        JSONObject browser = node(arguments("op", "session", "baseUrl", uri("/").toString()));
        assertThat(browser.getBool("sameWrappedKey")).isTrue();
        assertThat(browser.getInt("publicKeyRequests")).isEqualTo(1);
        assertThat(browser.getJSONArray("decoded").toList(String.class))
            .containsExactly("Hello one,demo", "Hello two,demo");
    }

    /** 业务侧 GET 只传普通 Query，实际 Axios 拦截器跨 HTTP 自动加解密。 */
    @Test
    void preservesPathVariableAndDecryptsQueryAndResponse() throws Exception {
        JSONObject browser = node(arguments("op", "request", "kind", "get", "baseUrl", uri("/").toString(),
            "input", arguments("name", "demo", "str", "你好 Macula 100%")));
        assertThat(DOWNSTREAM_URI.get()).startsWith("/api/v1/consumer/echo/demo?str=");
        assertThat(browser.getJSONObject("result").getStr("data")).isEqualTo("Hello 你好 Macula 100%,demo");
        assertThat(browser.getJSONArray("trace").toString()).contains(API + "/echo/demo?data=");
    }

    /** 业务 POST 只传用户 JSON，自动解密的响应 data 已是对象。 */
    @Test
    void decryptsBodyAndEncryptsObjectResponse() throws Exception {
        JSONObject browser = node(arguments("op", "request", "kind", "post", "baseUrl", uri("/").toString(),
            "token", "test-only-token", "input", arguments("userName", "demo-user", "age", 25)));
        assertThat(DOWNSTREAM_URI.get()).isEqualTo("/api/v1/consumer/user");
        assertThat(JSONUtil.parseObj(DOWNSTREAM_BODY.get()).getStr("userName")).isEqualTo("demo-user");
        JSONObject decoded = browser.getJSONObject("result").getJSONObject("data");
        assertThat(decoded.getInt("age")).isEqualTo(25);
        assertThat(decoded.getStr("userName")).isEqualTo("demo-user");
        assertThat(browser.getJSONArray("trace").toString()).doesNotContain("test-only-token");
    }

    /** 缺少密钥头时，即使路径含变量也必须在下游前拒绝。 */
    @Test
    void rejectsMissingCryptoHeaders() throws Exception {
        DOWNSTREAM_URI.set(null);
        assertThat(get(API + "/echo/demo?str=hello").getBool("success")).isFalse();
        assertThat(DOWNSTREAM_URI.get()).isNull();
        JSONObject signed = wire();
        signed.getJSONObject("headers").remove(GatewayConstants.SYM_ALG);
        assertRejected(signed, "缺少KEY");
    }

    /** 普通路径通过同一实例明文访问，下游收到原值且没有密钥头。 */
    @Test
    void preservesOrdinaryRequestWithoutProtection() throws Exception {
        JSONObject browser = node(arguments("op", "request", "kind", "plain", "baseUrl", uri("/").toString(),
            "input", arguments("str", "A&B+中文")));
        assertThat(browser.getJSONObject("result").getStr("data")).isEqualTo("Plain A&B+中文");
        assertThat(DOWNSTREAM_KEY.get()).isNull();
        assertThat(browser.getJSONArray("trace")).isEmpty();
    }

    /** 缺少签名、篡改密文、过期时间与重复 nonce 均须在下游之前拒绝。 */
    @Test
    void rejectsInvalidAndReplayedSignatures() throws Exception {
        JSONObject missing = wire();
        missing.getJSONObject("headers").remove("signature");
        assertRejected(missing, "缺少签名");
        JSONObject tampered = wire();
        tampered.set("url", tampered.getStr("url") + "&extra=tampered");
        assertRejected(tampered, "签名验证不通过");
        JSONObject expired = wire();
        expired.getJSONObject("headers").set("timestamp", "1");
        assertRejected(expired, "时间戳超时");
        JSONObject body = node(arguments("op", "wire", "kind", "post", "baseUrl", uri("/").toString(),
            "token", "test-only-token", "input", arguments("userName", "demo-user")));
        body.set("body", body.getStr("body") + " ");
        assertRejected(body, "签名验证不通过");
        JSONObject replayed = wire();
        assertThat(sendWire(replayed).getBool("success")).isTrue();
        assertRejected(replayed, "禁止重复请求");
    }

    /** 捕获实际 Axios 拦截器生成的完整传输请求，不泄露明文密钥。 */
    private JSONObject wire() throws Exception {
        return node(arguments("op", "wire", "baseUrl", uri("/").toString(), "input", arguments("str", "hello")));
    }

    /** 发送已捕获请求，用于验证服务端负向分支与原样重放。 */
    private JSONObject sendWire(JSONObject wire) throws Exception {
        HttpMethod method = HttpMethod.valueOf(wire.getStr("method"));
        WebTestClient.RequestBodySpec request = client.method(method).uri(URI.create(wire.getStr("url")));
        wire.getJSONObject("headers").forEach((name, value) -> request.header(name, value.toString()));
        if (method == HttpMethod.POST) {
            request.bodyValue(wire.getStr("body"));
        }
        return JSONUtil.parseObj(request.exchange().expectBody(String.class).returnResult().getResponseBody());
    }

    /** 错误必须明确且不触达下游。 */
    private void assertRejected(JSONObject wire, String message) throws Exception {
        DOWNSTREAM_URI.set(null);
        JSONObject result = sendWire(wire);
        assertThat(result.getBool("success")).isFalse();
        assertThat(result.toString()).contains(message);
        assertThat(DOWNSTREAM_URI.get()).isNull();
    }

    /** 浏览器生成 SM2 密文供 Hutool 解密，并反向验证服务端 SM2/SM4 密文。 */
    @Test
    void interoperatesWithActualBrowserAdaptersInBothDirections() throws Exception {
        JSONObject browser = node(arguments("op", "vector", "publicKey", CRYPTO.getSm2PublicKey()));
        assertThat(CRYPTO.decryptSm4Key(browser.getStr("wrapped"))).isEqualTo(browser.getStr("key"));
        assertThat(CRYPTO.decrypt(browser.getStr("cipher"), browser.getStr("key"))).isEqualTo("你好 Macula / % 100");
        String cipher = CRYPTO.encrypt("服务端响应 中文 + &", browser.getStr("key"));
        assertThat(node(arguments("op", "decrypt", "cipher", cipher, "key", browser.getStr("key"))).getStr("plain"))
            .isEqualTo("服务端响应 中文 + &");
        SM2 sm2 = SmUtil.sm2(null, browser.getStr("publicKey"));
        String wrapped = sm2.encryptHex(browser.getStr("key"), KeyType.PublicKey);
        assertThat(node(arguments("op", "unwrap", "wrapped", wrapped, "privateKey", browser.getStr("privateKey")))
            .getStr("key")).isEqualTo(browser.getStr("key"));
    }

    /** 调用内置端点并读取统一 JSON 响应。 */
    private JSONObject get(String path) throws Exception {
        return JSONUtil.parseObj(client.get().uri(uri(path))
            .exchange().expectBody(String.class).returnResult().getResponseBody());
    }

    /** 为隔离测试构造本机临时网关地址。 */
    private URI uri(String path) {
        return URI.create("http://127.0.0.1:" + gateway.port() + path);
    }

    private static Map<String, Object> arguments(Object... entries) {
        Map<String, Object> values = new LinkedHashMap<>();
        for (int i = 0; i < entries.length; i += 2) {
            values.put((String) entries[i], entries[i + 1]);
        }
        return values;
    }

    /** Node 加载实际生产 JS；缺少 Node 或协议失败时显式失败而非跳过。 */
    private JSONObject node(Map<String, Object> input) throws Exception {
        Path output = Files.createTempFile("crypto-demo-node-", ".json");
        Path errors = Files.createTempFile("crypto-demo-node-", ".err");
        try {
            Process process = new ProcessBuilder("node", "src/test/js/crypto-demo-interop.cjs")
                .redirectOutput(output.toFile()).redirectError(errors.toFile()).start();
            process.getOutputStream().write(JSONUtil.toJsonStr(input).getBytes(StandardCharsets.UTF_8));
            process.getOutputStream().close();
            if (!process.waitFor(20, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                throw new IllegalStateException("Node 协议互通验证超时");
            }
            assertThat(process.exitValue()).as("Node 协议适配：%s", new String(Files.readAllBytes(errors), StandardCharsets.UTF_8)).isZero();
            return JSONUtil.parseObj(new String(Files.readAllBytes(output), StandardCharsets.UTF_8));
        } finally {
            Files.deleteIfExists(output);
            Files.deleteIfExists(errors);
        }
    }
}
