/*
 * Copyright (c) 2026 Macula
 *   macula.dev, China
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
package dev.macula.boot.starter.cloud.gateway.mfa;

import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import dev.macula.boot.starter.cloud.gateway.config.GatewayProperties;
import dev.macula.boot.starter.cloud.gateway.config.SensitiveUrlMatcher;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.http.server.reactive.MockServerHttpResponse;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.DefaultOAuth2AuthenticatedPrincipal;
import org.springframework.security.oauth2.server.resource.authentication.BearerTokenAuthentication;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/**
 * 验证 IAM 拒绝、补验和放行都会经过同一网关边界。
 *
 * @author Rain
 * @since 6.1.0
 */
class SensitiveMfaGlobalFilterTest {
    private final JsonMapper json = JsonMapper.builder().build();
    private final SensitiveMfaIamClient client = mock(SensitiveMfaIamClient.class);
    private final SensitiveMfaProofCache cache = mock(SensitiveMfaProofCache.class);

    /** 冷请求超额时不触发转发。 */
    @Test
    void deniesBeyondIamWindowOnColdRequest() {
        when(cache.deadline(anyString())).thenReturn(Mono.empty());
        when(client.check(eq("token"), any(), isNull())).thenReturn(Mono.just(
                new SensitiveMfaIamClient.Decision("MFA_ACCESS_LIMIT_EXCEEDED", null, null, null, null, null)));
        var exchange = exchange("/customer/m%6fbile/42");
        var chain = mock(GatewayFilterChain.class);
        filter().filter(exchange, chain).block();
        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        var response = (MockServerHttpResponse) exchange.getResponse();
        var body = json.readTree(response.getBodyAsString().block());
        assertThat(body.path("success").asBoolean()).isFalse();
        assertThat(body.path("code").asString()).isEqualTo("MFA_ACCESS_LIMIT_EXCEEDED");
        assertThat(body.path("data").isNull()).isTrue();
        verifyNoInteractions(chain);
    }

    /** 挑战编号和验证方式只通过 Result.data 交给前端，响应禁止缓存。 */
    @Test
    void returnsChallengeInResultData() {
        when(cache.deadline(anyString())).thenReturn(Mono.empty());
        String challenge = "a".repeat(43);
        String uri = "https://iam.example/identity/business-mfa/handoff#" + "b".repeat(43);
        when(client.check(eq("token"), any(), isNull())).thenReturn(Mono.just(
                new SensitiveMfaIamClient.Decision("MFA_REQUIRED", challenge, 240, List.of("EMAIL", "TOTP"), null, uri)));
        var exchange = exchange("/customer/mobile/42");
        var chain = mock(GatewayFilterChain.class);
        filter().filter(exchange, chain).block();

        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(exchange.getResponse().getHeaders().getCacheControl()).isEqualTo("no-store");
        var response = (MockServerHttpResponse) exchange.getResponse();
        var body = json.readTree(response.getBodyAsString().block());
        assertThat(body.path("success").asBoolean()).isFalse();
        assertThat(body.path("code").asString()).isEqualTo("MFA_REQUIRED");
        assertThat(body.path("msg").asString()).isEqualTo("需要完成 MFA 验证");
        assertThat(body.has("status")).isFalse();
        assertThat(body.has("mfa_token")).isFalse();
        var data = body.path("data");
        assertThat(data.path("mfa_token").asString()).isEqualTo(challenge);
        assertThat(data.path("verification_uri").asString()).isEqualTo(uri);
        assertThat(data.path("expiresIn").asInt()).isEqualTo(240);
        assertThat(data.path("factors").valueStream().map(value -> value.asString())).containsExactly("EMAIL", "TOTP");
        verifyNoInteractions(chain);
    }

    /** 已认证请求命中证明缓存时直接转发，IAM 客户端无调用。 */
    @Test
    void cachedProofForwardsWithoutCallingIam() {
        when(cache.deadline(anyString())).thenReturn(Mono.just(Instant.now().plusSeconds(30)));
        var chain = mock(GatewayFilterChain.class);
        var allowed = exchange("/customer/mobile/42");
        when(chain.filter(allowed)).thenReturn(Mono.empty());
        filter().filter(allowed, chain).block();
        verify(chain).filter(allowed);
        verifyNoInteractions(client);
    }

    /** 没有认证链提供的主体时不读取证明，不调用 IAM。 */
    @Test
    void doesNotApplyProofWithoutAuthenticatedPrincipal() {
        var exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/customer/mobile/42"));
        var chain = mock(GatewayFilterChain.class);
        filter().filter(exchange, chain).block();
        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        verifyNoInteractions(client, cache, chain);
    }

    /** 补验重试只提交原挑战号，转发前剥离挑战头。 */
    @Test
    void verifiesChallengeAndStripsProofHeaders() {
        var plain = exchange("/customer/mobile/42");
        String challenge = "a".repeat(43);
        var exchange = plain.mutate().request(plain.getRequest().mutate()
                .header(SensitiveMfaGlobalFilter.TOKEN_HEADER, challenge).build()).build();
        Instant expiresAt = Instant.now().plusSeconds(30);
        when(client.check(eq("token"), any(), eq(challenge))).thenReturn(Mono.just(
                new SensitiveMfaIamClient.Decision("SATISFIED", null, null, null, expiresAt, null)));
        when(cache.remember(anyString(), eq(expiresAt))).thenReturn(Mono.empty());
        var chain = mock(GatewayFilterChain.class);
        when(chain.filter(any())).thenAnswer(invocation -> {
            ServerWebExchange downstream = invocation.getArgument(0);
            assertThat(downstream.getRequest().getHeaders().getFirst(SensitiveMfaGlobalFilter.TOKEN_HEADER)).isNull();
            return Mono.empty();
        });
        filter().filter(exchange, chain).block();
        verify(chain).filter(any());
        verify(cache).remember(anyString(), eq(expiresAt));
        verify(client).check(eq("token"), any(), eq(challenge));
        verifyNoMoreInteractions(client);
    }

    /** 缺失页面、非法来源格式、票据与挑战同值时禁止下发补验入口。 */
    @Test
    void rejectsMalformedHostedChallenges() {
        when(cache.deadline(anyString())).thenReturn(Mono.empty());
        var chain = mock(GatewayFilterChain.class);
        String id = "a".repeat(43);
        for (String uri : new String[] {null, "javascript:invalid", "https://iam.example/business-mfa/handoff#" + id,
                "https://iam.example/business-mfa/handoff#short", "https://invalid host"}) {
            when(client.check(eq("token"), any(), isNull())).thenReturn(Mono.just(
                    new SensitiveMfaIamClient.Decision("MFA_REQUIRED", id, 60, List.of("TOTP"), null, uri)));
            var request = exchange("/customer/mobile/42");
            filter().filter(request, chain).block();
            assertThat(request.getResponse().getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        }
        verifyNoInteractions(chain);
    }

    /** 未完成的重试不能读缓存、重新创建挑战或按首次免验响应放行。 */
    @Test
    void retryRequiresCurrentProof() {
        var chain = mock(GatewayFilterChain.class);
        String challenge = "a".repeat(43);
        for (String status : List.of("MFA_PENDING", "MFA_REQUIRED", "MFA_NOT_REQUIRED", "SATISFIED")) {
            var request = exchange("/customer/mobile/42").mutate().request(builder ->
                    builder.header(SensitiveMfaGlobalFilter.TOKEN_HEADER, challenge)).build();
            when(client.check(eq("token"), any(), eq(challenge))).thenReturn(Mono.just(
                    new SensitiveMfaIamClient.Decision(status, null, null, null, null, null)));
            filter().filter(request, chain).block();
            assertThat(request.getResponse().getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
            if ("MFA_PENDING".equals(status)) {
                var response = (MockServerHttpResponse) request.getResponse();
                assertThat(json.readTree(response.getBodyAsString().block()).path("code").asString()).isEqualTo(status);
            }
        }
        verifyNoInteractions(cache, chain);
    }

    /** 即使挑战头有效，也拒绝重复头与业务端提交的验证码或因素。 */
    @Test
    void rejectsDuplicateAndRetiredHeaders() {
        var chain = mock(GatewayFilterChain.class);
        for (String extra : List.of(SensitiveMfaGlobalFilter.TOKEN_HEADER, SensitiveMfaGlobalFilter.CODE_HEADER,
                SensitiveMfaGlobalFilter.FACTOR_HEADER)) {
            var request = exchange("/customer/mobile/42").mutate().request(builder -> builder.headers(headers -> {
                headers.add(SensitiveMfaGlobalFilter.TOKEN_HEADER, "a".repeat(43));
                headers.add(extra, "b".repeat(43));
            })).build();
            filter().filter(request, chain).block();
            assertThat(request.getResponse().getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        }
        verifyNoInteractions(cache, client, chain);
    }

    /** 普通路径也会去掉保留的补验头。 */
    @Test
    void stripsProofHeadersOnOrdinaryRequests() {
        var plain = exchange("/customer/profile");
        var exchange = plain.mutate().request(plain.getRequest().mutate()
                .header(SensitiveMfaGlobalFilter.CODE_HEADER, "123456").build()).build();
        var chain = mock(GatewayFilterChain.class);
        when(chain.filter(any())).thenAnswer(invocation -> {
            ServerWebExchange downstream = invocation.getArgument(0);
            assertThat(downstream.getRequest().getHeaders().getFirst(SensitiveMfaGlobalFilter.CODE_HEADER)).isNull();
            return Mono.empty();
        });
        filter().filter(exchange, chain).block();
        verify(chain).filter(any());
        verifyNoInteractions(client, cache);
    }

    /** 构造已注册 mobile 场景的过滤器。 */
    private SensitiveMfaGlobalFilter filter() {
        var properties = new GatewayProperties();
        properties.getProtectUrls().setSensitive(Map.of("mobile", List.of("/customer/mobile/**")));
        return new SensitiveMfaGlobalFilter(new SensitiveUrlMatcher(properties), properties, client, cache);
    }

    /** 在响应式请求中设置可信认证主体。 */
    private ServerWebExchange exchange(String path) {
        var principal = new DefaultOAuth2AuthenticatedPrincipal("employee", Map.of("sub", "employee"), List.of());
        var token = new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER, "token", Instant.now(),
                Instant.now().plusSeconds(60));
        var authentication = new BearerTokenAuthentication(principal, token, List.of());
        return MockServerWebExchange.from(MockServerHttpRequest.method(HttpMethod.GET, URI.create(path)).build())
                .mutate().principal(Mono.just(authentication)).build();
    }
}
