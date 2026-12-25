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
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.StringUtils;
import org.springframework.web.reactive.function.BodyInserters;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.util.UriComponentsBuilder;
import reactor.core.publisher.Mono;
import tools.jackson.databind.json.JsonMapper;

/**
 * 使用现有网关客户端凭据调用 IAM MFA 检查及受管校验。
 *
 * @author Rain
 * @since 6.1.0
 */
public class SensitiveMfaIamClient {
    static final String CHECK_PATH = "/oauth2/mfa/gateway/check";
    static final String VERIFY_PATH = "/oauth2/mfa/gateway/verify";
    private static final String INTROSPECTION_PATH = "/oauth2/introspect";
    private static final Duration CHECK_TIMEOUT = Duration.ofSeconds(5);
    private final URI introspectionUri;
    private final String clientId;
    private final String secret;
    private final WebClient webClient;
    private final JsonMapper json = JsonMapper.builder().build();

    /** 复用已有内省客户端配置，保留 IAM 的部署路径前缀。 */
    public SensitiveMfaIamClient(String introspectionUri, String clientId, String secret, WebClient webClient) {
        this.introspectionUri = StringUtils.hasText(introspectionUri) ? URI.create(introspectionUri) : null;
        this.clientId = clientId;
        this.secret = secret;
        this.webClient = webClient;
    }

    /** 冷请求使用 Gateway 专用检查入口及服务端生成的操作 ID。 */
    public Mono<Decision> check(String token, Source source) {
        var form = form(token, source);
        form.set("max_age_seconds", "3600");
        form.set("factors", "SMS,EMAIL,TOTP");
        form.set("business_context", json.writeValueAsString(Map.of("operationId", UUID.randomUUID().toString(),
                "metrics", Map.of())));
        return post(endpoint(CHECK_PATH), form).retrieve()
                .bodyToMono(Decision.class).timeout(CHECK_TIMEOUT);
    }

    /** 只向受管 IAM 校验入口转交原挑战、因素及验证码。 */
    public Mono<Decision> verify(String token, Source source, String challenge, String factor, String code) {
        var form = form(token, source);
        form.set("mfa_token", challenge);
        form.set("factor", factor);
        form.set("code", code);
        return post(endpoint(VERIFY_PATH), form).retrieve().bodyToMono(Decision.class).timeout(CHECK_TIMEOUT);
    }

    /** 构造只含可信网关来源和当前用户 Token 的表单。 */
    private LinkedMultiValueMap<String, String> form(String token, Source source) {
        var form = new LinkedMultiValueMap<String, String>();
        form.set("token", token);
        form.set("scene_value", source.scene());
        form.set("source_method", source.method());
        form.set("source_path", source.path());
        form.set("source_patterns", json.writeValueAsString(source.patterns()));
        form.set("rules_digest", source.rulesDigest());
        form.set("client_ip", source.ip());
        form.set("user_agent", source.userAgent());
        return form;
    }

    /** 仅替换标准内省后缀，保留代理部署前缀与同一 IAM 服务。 */
    private URI endpoint(String path) {
        if (introspectionUri == null) {
            return null;
        }
        String original = introspectionUri.getRawPath();
        if (!original.endsWith(INTROSPECTION_PATH)) {
            throw new IllegalStateException("MFA_IAM_ENDPOINT_UNSUPPORTED");
        }
        var prefix = original.substring(0, original.length() - INTROSPECTION_PATH.length());
        return UriComponentsBuilder.fromUri(introspectionUri).replacePath(prefix + path)
                .replaceQuery(null).fragment(null).build(true).toUri();
    }

    /** 用现有网关客户端机密身份发送请求。 */
    private WebClient.RequestHeadersSpec<?> post(URI target, LinkedMultiValueMap<String, String> form) {
        if (target == null || !StringUtils.hasText(clientId) || !StringUtils.hasText(secret)) {
            throw new IllegalStateException("MFA_IAM_NOT_CONFIGURED");
        }
        return webClient.post().uri(target).headers(headers -> headers.setBasicAuth(clientId, secret))
                .body(BodyInserters.fromFormData(form));
    }

    /**
     * Gateway 选中的场景和经服务端确认的原始请求来源。
     *
     * @since 6.1.0
     */
    public record Source(String scene, List<String> patterns, String rulesDigest, String method, String path,
                         String ip, String userAgent) {
        /** 不展开请求环境及可能包含业务标识的路径。 */
        @Override
        public String toString() {
            return "MfaSource[redacted]";
        }
    }

    /**
     * IAM 的业务状态和已验证证明的截止时间。
     *
     * @since 6.1.0
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Decision(String status, String challengeId, Integer expiresIn, List<String> factors,
                           Instant proofExpiresAt) {
        /** 不记录挑战句柄。 */
        @Override
        public String toString() {
            return "MfaDecision[redacted]";
        }
    }

}
