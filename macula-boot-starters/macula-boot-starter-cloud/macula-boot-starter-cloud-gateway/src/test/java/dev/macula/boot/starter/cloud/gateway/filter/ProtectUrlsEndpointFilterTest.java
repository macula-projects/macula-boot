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

package dev.macula.boot.starter.cloud.gateway.filter;

import cn.hutool.json.JSONUtil;
import dev.macula.boot.result.ApiResultCode;
import dev.macula.boot.starter.cloud.gateway.config.GatewayProperties;
import dev.macula.boot.starter.cloud.gateway.constants.GatewayConstants;
import dev.macula.boot.starter.cloud.gateway.crypto.CryptoService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.http.server.reactive.MockServerHttpResponse;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.reactive.UrlBasedCorsConfigurationSource;
import org.springframework.web.server.WebFilterChain;
import reactor.core.Disposable;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.anyString;
import static org.mockito.Mockito.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 保护配置端点的跨域拒绝与预检短路边界。
 *
 * @author Rain
 * @since 5.0.27
 */
class ProtectUrlsEndpointFilterTest {
    private static final String SM4_KEY = "0123456789abcdef0123456789abcdef";
    private static final String WRAPPED_KEY = "wrapped";
    private static final String URLS_PATH = GatewayConstants.PROTECT_URLS_ENDPOINT;
    private static final String ORIGIN = "https://frontend.example";
    private final CryptoService crypto = mock(CryptoService.class);
    private final GatewayProperties properties = mock(GatewayProperties.class);
    private final WebFilterChain chain = mock(WebFilterChain.class);

    /** 验证两个端点拒绝跨域时不读取业务配置或返回正文。 */
    @ParameterizedTest
    @ValueSource(strings = {"/gateway/protect/key", "/gateway/protect/urls"})
    void rejectsOriginBeforeReadingConfiguration(String path) {
        MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get("https://gateway.example" + path)
            .header(HttpHeaders.ORIGIN, "https://untrusted.example")
            .header(GatewayConstants.SM4_KEY, WRAPPED_KEY).header(GatewayConstants.SYM_ALG, "SM4"));
        filter(true).filter(exchange, chain).block();
        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(exchange.getResponse().getBodyAsString().block()).isEmpty();
        assertCachePolicy(exchange, path);
        verifyNoInteractions(crypto, properties, chain);
    }

    /** 验证预检在配置允许、拒绝及无配置时均不读取业务配置。 */
    @ParameterizedTest
    @ValueSource(strings = {"/gateway/protect/key", "/gateway/protect/urls"})
    void preflightNeverProducesBusinessBody(String path) {
        for (boolean configured : new boolean[] {true, false}) {
            for (String method : Arrays.asList("GET", "DELETE")) {
                MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.options("https://gateway.example" + path)
                    .header(HttpHeaders.ORIGIN, ORIGIN)
                    .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, method)
                    .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "sm4-key, sym-alg"));
                filter(configured).filter(exchange, chain).block();
                if (configured && method.equals("DELETE")) {
                    assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
                } else {
                    assertThat(exchange.getResponse().getStatusCode()).isNotEqualTo(HttpStatus.FORBIDDEN);
                }
                if (configured && method.equals("GET")) {
                    assertThat(exchange.getResponse().getHeaders().getAccessControlAllowOrigin()).isEqualTo(ORIGIN);
                }
                assertThat(exchange.getResponse().getBodyAsString().block()).isEmpty();
                assertCachePolicy(exchange, path);
            }
        }
        verifyNoInteractions(crypto, properties, chain);
    }

    /** 同源、允许的跨域及无配置源的实际请求保持原返回格式。 */
    @ParameterizedTest
    @ValueSource(strings = {"/gateway/protect/key", "/gateway/protect/urls"})
    void actualRequestsRetainTheirPayload(String path) {
        when(crypto.getSm2PublicKey()).thenReturn("test-public-key");
        GatewayProperties.ProtectUrl urls = new GatewayProperties.ProtectUrl();
        urls.setCrypto(Arrays.asList("/orders"));
        when(properties.getProtectUrls()).thenReturn(urls);
        for (boolean configured : new boolean[] {true, false}) {
            for (boolean crossOrigin : new boolean[] {true, false}) {
                MockServerHttpRequest.BaseBuilder<?> request = MockServerHttpRequest.get("https://gateway.example" + path);
                if (crossOrigin) {
                    request.header(HttpHeaders.ORIGIN, ORIGIN);
                }
                MockServerWebExchange exchange = MockServerWebExchange.from(request);
                filter(configured).filter(exchange, chain).block();
                assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.OK);
                assertCachePolicy(exchange, path);
                assertThat(exchange.getResponse().getBodyAsString().block())
                    .contains(path.endsWith("key") ? "test-public-key" : "/orders")
                    .doesNotContain("sensitive", "/private/mobile");
                if (configured && crossOrigin) {
                    assertThat(exchange.getResponse().getHeaders().get(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN))
                        .containsExactly(ORIGIN);
                }
            }
        }
        verifyNoInteractions(chain);
    }

    /** 有效加密请求在兼容模式和强制模式下都只写密文数据。 */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void encryptsOnlyTheClientProjection(boolean force) {
        configureUrls(force);
        when(crypto.decryptSm4Key(WRAPPED_KEY)).thenReturn(SM4_KEY);
        when(crypto.encrypt("{\"crypto\":[\"/orders\"],\"sign\":[\"/signed\"]}", SM4_KEY)).thenReturn("ciphertext");
        MockServerWebExchange exchange = MockServerWebExchange.from(encryptedRequest());

        filter(true).filter(exchange, chain).block();

        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.OK);
        String body = exchange.getResponse().getBodyAsString().block();
        assertThat(JSONUtil.parseObj(body).getStr("data")).isEqualTo("ciphertext");
        assertThat(body).doesNotContain("/orders", "/signed", "sensitive", "/private/mobile");
        assertCachePolicy(exchange, URLS_PATH);
        verifyNoInteractions(chain);
    }

    /** 清单解封使用独立线程，排队饱和时立即返回错误，兼容明文仍可读取。 */
    @Test
    void isolatesCryptoAndRejectsRequestsWhenItsQueueIsFull() throws Exception {
        configureUrls(false);
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Thread requestThread = Thread.currentThread();
        when(crypto.decryptSm4Key(WRAPPED_KEY)).thenAnswer(invocation -> {
            assertThat(Thread.currentThread()).isNotSameAs(requestThread);
            entered.countDown();
            release.await(5, TimeUnit.SECONDS);
            return SM4_KEY;
        });
        when(crypto.encrypt(anyString(), eq(SM4_KEY))).thenReturn("ciphertext");
        List<Disposable> scheduled = new ArrayList<>();
        try (ProtectUrlsEndpointFilter filter = filter(false)) {
            try {
                scheduled.add(filter.filter(MockServerWebExchange.from(encryptedRequest()), chain).subscribe());
                assertThat(entered.await(2, TimeUnit.SECONDS)).isTrue();
                for (int index = 0; index < 32; index++) {
                    scheduled.add(filter.filter(MockServerWebExchange.from(encryptedRequest()), chain).subscribe());
                }

                MockServerWebExchange rejected = MockServerWebExchange.from(encryptedRequest());
                filter.filter(rejected, chain).block(Duration.ofSeconds(2));
                assertThat(JSONUtil.parseObj(rejected.getResponse().getBodyAsString().block()).getStr("code"))
                    .isEqualTo(ApiResultCode.API_CRYPTO_ERROR.getCode());
                assertCachePolicy(rejected, URLS_PATH);

                MockServerWebExchange legacy = MockServerWebExchange.from(MockServerHttpRequest.get(URLS_PATH));
                filter.filter(legacy, chain).block(Duration.ofSeconds(2));
                assertThat(legacy.getResponse().getBodyAsString().block()).contains("/orders");
            } finally {
                scheduled.forEach(Disposable::dispose);
                release.countDown();
            }
        }
    }

    /** 强制模式覆盖原有后缀匹配路径和方法，缺少头部均无清单。 */
    @Test
    void forceCryptoRejectsMissingHeadersOnEveryMatchedPath() {
        configureUrls(true);
        for (MockServerHttpRequest.BaseBuilder<?> request : Arrays.asList(MockServerHttpRequest.get(URLS_PATH),
            MockServerHttpRequest.get("/prefix" + URLS_PATH), MockServerHttpRequest.post(URLS_PATH))) {
            assertRejected(request, ApiResultCode.API_CRYPTO_KEY_NOT_EXIST);
        }
        verifyNoInteractions(crypto);
    }

    /** 兼容模式只接受完全省略加密头的旧客户端。 */
    @Test
    void malformedHeadersNeverFallBackToPlaintext() {
        configureUrls(false);
        for (MockServerHttpRequest.BaseBuilder<?> request : Arrays.asList(
            MockServerHttpRequest.get(URLS_PATH).header(GatewayConstants.SM4_KEY, WRAPPED_KEY),
            MockServerHttpRequest.get(URLS_PATH).header(GatewayConstants.SYM_ALG, "SM4"),
            MockServerHttpRequest.get(URLS_PATH).header(GatewayConstants.SM4_KEY, "").header(GatewayConstants.SYM_ALG, "SM4"),
            MockServerHttpRequest.get(URLS_PATH).header(GatewayConstants.SM4_KEY, WRAPPED_KEY, WRAPPED_KEY)
                .header(GatewayConstants.SYM_ALG, "SM4"),
            MockServerHttpRequest.get(URLS_PATH).header(GatewayConstants.SM4_KEY, WRAPPED_KEY)
                .header(GatewayConstants.SYM_ALG, "SM4, SM4"),
            MockServerHttpRequest.get(URLS_PATH).header(GatewayConstants.SM4_KEY, WRAPPED_KEY)
                .header(GatewayConstants.SYM_ALG, "unknown"))) {
            assertRejected(request, ApiResultCode.API_CRYPTO_ERROR);
        }
        verifyNoInteractions(crypto);
    }

    /** 密钥或加密服务失败时，错误正文不含异常细节、明文清单或密钥。 */
    @Test
    void cryptoFailuresDoNotRevealDetailsOrFallBack() {
        configureUrls(false);
        when(crypto.decryptSm4Key(WRAPPED_KEY))
            .thenThrow(new IllegalArgumentException("private-detail")).thenReturn("invalid", SM4_KEY, SM4_KEY);
        when(crypto.encrypt(anyString(), eq(SM4_KEY)))
            .thenThrow(new IllegalStateException("private-detail")).thenReturn(null);
        for (int attempt = 0; attempt < 4; attempt++) {
            assertRejected(encryptedRequest(), ApiResultCode.API_CRYPTO_ERROR);
        }
    }

    /** 配置客户端加密和签名规则。 */
    private void configureUrls(boolean force) {
        GatewayProperties.ProtectUrl urls = new GatewayProperties.ProtectUrl();
        urls.setForceCrypto(force);
        urls.setCrypto(Arrays.asList("/orders"));
        urls.setSign(Arrays.asList("/signed"));
        when(properties.getProtectUrls()).thenReturn(urls);
    }

    /** 构造使用业务协议头的清单请求。 */
    private MockServerHttpRequest.BaseBuilder<?> encryptedRequest() {
        return MockServerHttpRequest.get(URLS_PATH)
            .header(GatewayConstants.SM4_KEY, WRAPPED_KEY).header(GatewayConstants.SYM_ALG, "SM4");
    }

    /** 断言失败由当前端点终止，响应不缓存也不包含敏感信息。 */
    private void assertRejected(MockServerHttpRequest.BaseBuilder<?> request, ApiResultCode code) {
        MockServerWebExchange exchange = MockServerWebExchange.from(request);
        filter(true).filter(exchange, chain).block();
        MockServerHttpResponse response = exchange.getResponse();
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        String body = response.getBodyAsString().block();
        assertThat(JSONUtil.parseObj(body).getStr("code")).isEqualTo(code.getCode());
        assertThat(body).doesNotContain("/orders", "/signed", "private-detail", WRAPPED_KEY, SM4_KEY);
        assertCachePolicy(exchange, URLS_PATH);
        verifyNoInteractions(chain);
    }

    /** 清单响应禁止缓存，公钥沿用原缓存头。 */
    private void assertCachePolicy(MockServerWebExchange exchange, String path) {
        assertThat(exchange.getResponse().getHeaders().getCacheControl())
            .isEqualTo(path.endsWith(URLS_PATH) ? "no-store" : null);
    }

    /** 非保护配置路径继续执行后续过滤器。 */
    @Test
    void otherPathsContinueTheChain() {
        MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/orders"));
        when(chain.filter(exchange)).thenReturn(Mono.empty());
        filter(true).filter(exchange, chain).block();
        verify(chain).filter(exchange);
        verifyNoInteractions(crypto, properties);
    }

    /** 创建仅允许指定前端读取配置的过滤器。 */
    private ProtectUrlsEndpointFilter filter(boolean configured) {
        CorsConfiguration cors = new CorsConfiguration();
        cors.setAllowedOrigins(Arrays.asList(ORIGIN));
        cors.setAllowedMethods(Arrays.asList(HttpMethod.GET.name()));
        cors.setAllowedHeaders(Arrays.asList(GatewayConstants.SM4_KEY, GatewayConstants.SYM_ALG));
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", cors);
        return new ProtectUrlsEndpointFilter(crypto, properties, configured ? source : null);
    }
}
