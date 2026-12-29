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

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.ExchangeStrategies;
import org.springframework.mock.http.client.reactive.MockClientHttpRequest;
import reactor.core.publisher.Mono;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 验证受管 IAM 检查协议和证明复用。
 *
 * @author Rain
 * @since 6.1.0
 */
class SensitiveMfaIamClientTest {
    /** 检查和校验都使用部署前缀以及原有受管凭据。 */
    @Test
    void checksInitialAndHostedRequestsAtTheSamePrefixedEndpoint() {
        List<ClientRequest> requests = new ArrayList<>();
        var web = WebClient.builder().exchangeFunction(request -> {
            requests.add(request);
            String reply = requests.size() == 1
                    ? "{\"status\":\"MFA_REQUIRED\",\"challengeId\":\"challenge\",\"verification_uri\":\"page\"}"
                    : "{\"status\":\"SATISFIED\",\"proofExpiresAt\":\"%s\"}".formatted(Instant.now().plusSeconds(60));
            return Mono.just(ClientResponse.create(HttpStatus.OK).header(HttpHeaders.CONTENT_TYPE, "application/json")
                    .body(reply).build());
        }).build();
        var client = new SensitiveMfaIamClient("https://iam.example/identity/oauth2/introspect", "client", "secret", web);
        var source = new SensitiveMfaIamClient.Source("mobile", List.of("/customer/mobile/**"), "rules",
                "GET", "/customer/mobile/42", "127.0.0.1", "");
        assertThat(client.check("user-token", source, null).block().verificationUri()).isEqualTo("page");
        assertThat(client.check("user-token", source, "challenge").block().proofExpiresAt()).isNotNull();
        assertThat(requests).extracting(request -> request.url().getPath()).containsExactly(
                "/identity/oauth2/mfa/gateway/check", "/identity/oauth2/mfa/gateway/check");
        assertThat(requests).allSatisfy(request -> {
            assertThat(request.headers().getFirst("X-Macula-Mfa-Mode")).isNull();
            assertThat(request.headers().getFirst(HttpHeaders.AUTHORIZATION)).startsWith("Basic ");
        });
        assertThat(form(requests.get(0))).contains("token=user-token", "business_context=", "scene_value=mobile");
        assertThat(form(requests.get(1))).contains("mfa_token=challenge", "token=user-token", "scene_value=mobile")
                .doesNotContain("business_context=", "factor=", "code=", "factors=", "max_age_seconds=");
    }

    /** 展开实际 WebClient 表单。 */
    private String form(ClientRequest request) {
        var output = new MockClientHttpRequest(request.method(), request.url());
        request.writeTo(output, ExchangeStrategies.withDefaults()).block();
        return output.getBodyAsString().block();
    }
}
