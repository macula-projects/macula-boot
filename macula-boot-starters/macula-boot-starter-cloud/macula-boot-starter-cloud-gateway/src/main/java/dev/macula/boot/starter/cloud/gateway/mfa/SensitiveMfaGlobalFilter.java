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

import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.TreeSet;

import dev.macula.boot.result.Result;
import dev.macula.boot.starter.cloud.gateway.config.GatewayProperties;
import dev.macula.boot.starter.cloud.gateway.config.SensitiveUrlMatcher;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.cloud.gateway.route.Route;
import org.springframework.cloud.gateway.support.ServerWebExchangeUtils;
import org.springframework.core.Ordered;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.PathContainer;
import org.springframework.security.oauth2.server.resource.authentication.AbstractOAuth2TokenAuthenticationToken;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;
import tools.jackson.databind.json.JsonMapper;

/**
 * 在转发前拦截已配置的敏感场景，由 IAM 判定补验和窗口准入。
 *
 * @author Rain
 * @since 6.1.0
 */
@Slf4j
public class SensitiveMfaGlobalFilter implements GlobalFilter, Ordered {
    static final String TOKEN_HEADER = "X-Macula-Mfa-Token";
    static final String FACTOR_HEADER = "X-Macula-Mfa-Factor";
    static final String CODE_HEADER = "X-Macula-Mfa-Code";
    private static final List<String> PROOF_HEADERS = List.of(TOKEN_HEADER, FACTOR_HEADER, CODE_HEADER);
    private static final int FILTER_ORDER = -4;
    private static final String HANDLE_PATTERN = "[A-Za-z0-9_-]{43}";
    private static final String HANDOFF_PATH = "/business-mfa/handoff";
    private final SensitiveUrlMatcher matcher;
    private final GatewayProperties properties;
    private final SensitiveMfaIamClient iam;
    private final SensitiveMfaProofCache cache;
    private final JsonMapper json = JsonMapper.builder().build();

    /**
     * 使用 Starter 匹配器与平台 IAM 客户端。
     */
    public SensitiveMfaGlobalFilter(SensitiveUrlMatcher matcher, GatewayProperties properties,
            SensitiveMfaIamClient iam,
            SensitiveMfaProofCache cache) {
        this.matcher = matcher;
        this.properties = properties;
        this.iam = iam;
        this.cache = cache;
    }

    /**
     * 使用已认证的 OAuth 用户凭据。场景与路径来自 Gateway，本地缓存不能独立放行。
     */
    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        var clean = withoutProofHeaders(exchange);
        var rules = properties.getProtectUrls().getSensitive();
        if (rules.isEmpty()) {
            return chain.filter(clean);
        }
        var request = exchange.getRequest();
        String path = canonicalPath(request.getURI().getRawPath());
        if (SensitiveMfaIamClient.CHECK_PATH.equals(path)) {
            return chain.filter(clean);
        }
        var scenes = matcher.match(path, rules);
        if (scenes.isEmpty()) {
            return chain.filter(clean);
        }
        if (scenes.size() != 1) {
            log.warn("多个敏感场景匹配同一请求，拒绝转发，匹配数={}", scenes.size());
            return write(exchange, HttpStatus.SERVICE_UNAVAILABLE, "MFA_SCENE_AMBIGUOUS");
        }
        var entry = scenes.entrySet().iterator().next();
        var headers = request.getHeaders();
        var token = headers.getFirst(TOKEN_HEADER);
        if (headers.containsHeader(FACTOR_HEADER) || headers.containsHeader(CODE_HEADER)
                || (headers.containsHeader(TOKEN_HEADER) && (headers.getOrEmpty(TOKEN_HEADER).size() != 1
                        || token == null || !token.matches(HANDLE_PATTERN)))) {
            return write(exchange, HttpStatus.BAD_REQUEST, "MFA_FAILED");
        }
        var source = source(exchange, rules, entry, path);
        return exchange.getPrincipal()
                .filter(principal -> principal instanceof AbstractOAuth2TokenAuthenticationToken<?> authentication
                        && authentication.isAuthenticated())
                .map(principal -> ((AbstractOAuth2TokenAuthenticationToken<?>) principal).getToken().getTokenValue())
                .flatMap(bearer -> decide(bearer, source, token))
                .map(Optional::of).defaultIfEmpty(Optional.empty())
                .flatMap(result -> result.isEmpty()
                        ? write(exchange, HttpStatus.UNAUTHORIZED, "MFA_USER_REQUIRED")
                        : forward(exchange, chain, clean, result.get()));
    }

    /**
     * 所有下游分支剥离补验头，包括普通路由和规则刚被移除的请求。
     */
    private ServerWebExchange withoutProofHeaders(ServerWebExchange exchange) {
        if (PROOF_HEADERS.stream().noneMatch(exchange.getRequest().getHeaders()::containsHeader)) {
            return exchange;
        }
        var request = exchange.getRequest().mutate().headers(values -> PROOF_HEADERS.forEach(values::remove)).build();
        return exchange.mutate().request(request).build();
    }

    /**
     * 使用 Spring 路由同样的路径分段语义，避免编码及矩阵参数改变场景匹配结果。
     */
    private String canonicalPath(String rawPath) {
        var result = new StringBuilder();
        for (var part : PathContainer.parsePath(rawPath).elements()) {
            result.append(part instanceof PathContainer.PathSegment segment ? segment.valueToMatch() : part.value());
        }
        return result.toString();
    }

    /**
     * 固定入口匹配规则及所选路由，IP 来自传输对端。
     */
    private SensitiveMfaIamClient.Source source(ServerWebExchange exchange, Map<String, List<String>> rules,
            Map.Entry<String, List<String>> scene, String path) {
        var request = exchange.getRequest();
        InetSocketAddress remote = request.getRemoteAddress();
        String ip = remote == null || remote.getAddress() == null ? "" : remote.getAddress().getHostAddress();
        String userAgent = request.getHeaders().getFirst(HttpHeaders.USER_AGENT);
        Route route = exchange.getAttribute(ServerWebExchangeUtils.GATEWAY_ROUTE_ATTR);
        var stable = new TreeMap<String, TreeSet<String>>();
        rules.forEach((key, patterns) -> stable.put(key, new TreeSet<>(patterns)));
        String version = digest(json.writeValueAsString(stable) + "\n" + (route == null ? "" : route.getId())
                + "\n" + request.getHeaders().getFirst(HttpHeaders.HOST));
        return new SensitiveMfaIamClient.Source(scene.getKey(), scene.getValue(), version, request.getMethod().name(),
                path, ip, userAgent == null ? "" : userAgent);
    }

    /**
     * 复用认证链提供的 Token 作为证明归属，缓存命中直接使用已验证的 MFA 结果。
     */
    private Mono<SensitiveMfaIamClient.Decision> decide(String bearer, SensitiveMfaIamClient.Source source,
            String token) {
        String key = digest(json.writeValueAsString(List.of(digest(bearer), source.scene(), source.rulesDigest(),
                source.method(), source.path(), source.ip(), source.userAgent())));
        return Mono.defer(() -> {
            if (token != null) {
                // 重试不走已缓存的证明，必须由 IAM 确认本次挑战已完成。
                return iam.check(bearer, source, token).flatMap(result -> {
                    if ("MFA_NOT_REQUIRED".equals(result.status()) || "MFA_REQUIRED".equals(result.status())) {
                        return Mono.just(status("MFA_FAILED"));
                    }
                    if (!"SATISFIED".equals(result.status())) {
                        return Mono.just(result);
                    }
                    if (result.proofExpiresAt() == null || !result.proofExpiresAt().isAfter(Instant.now())) {
                        return Mono.just(status("MFA_TOKEN_EXPIRED"));
                    }
                    return cache.remember(key, result.proofExpiresAt()).thenReturn(result);
                });
            }
            return cache.deadline(key).filter(deadline -> deadline.isAfter(Instant.now()))
                .map(deadline -> {
                    log.debug("敏感场景证明缓存放行 scene={}", source.scene());
                    return status("SATISFIED");
                }).switchIfEmpty(Mono.defer(() -> iam.check(bearer, source, null)));
        }).onErrorReturn(status("MFA_IAM_UNAVAILABLE")).defaultIfEmpty(status("MFA_IAM_UNAVAILABLE"));
    }

    /**
     * 只在服务端保存固定字符串的准入状态。
     */
    private SensitiveMfaIamClient.Decision status(String status) {
        return new SensitiveMfaIamClient.Decision(status, null, null, null, null, null);
    }

    /**
     * 使用摘要键隔离缓存，不存储原 Token 或完整路径。
     */
    private String digest(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("MFA_DIGEST_UNAVAILABLE", ex);
        }
    }

    /**
     * 仅转发 IAM 准入或有效 MFA 缓存允许的请求，错误分支返回固定的公开状态。
     */
    private Mono<Void> forward(ServerWebExchange exchange, GatewayFilterChain chain, ServerWebExchange clean,
            SensitiveMfaIamClient.Decision decision) {
        String status = decision.status() == null ? "MFA_IAM_UNAVAILABLE" : decision.status();
        return switch (status) {
            case "SATISFIED", "MFA_NOT_REQUIRED" -> chain.filter(clean);
            case "TOKEN_INVALID" -> write(exchange, HttpStatus.UNAUTHORIZED, status);
            case "MFA_REQUIRED" -> validChallenge(decision)
                    ? write(exchange, HttpStatus.FORBIDDEN, status, "需要完成 MFA 验证", challenge(decision))
                    : write(exchange, HttpStatus.SERVICE_UNAVAILABLE, "MFA_IAM_UNAVAILABLE");
            case "MFA_PENDING" -> write(exchange, HttpStatus.FORBIDDEN, status, "请先在 IAM 页面完成验证", null);
            case "MFA_ACCESS_LIMIT_EXCEEDED", "MFA_VERIFY_THROTTLED" ->
                    write(exchange, HttpStatus.TOO_MANY_REQUESTS, status);
            case "MFA_IAM_UNAVAILABLE", "MFA_BUSINESS_COUNTER_UNAVAILABLE" ->
                    write(exchange, HttpStatus.SERVICE_UNAVAILABLE, status);
            default -> write(exchange, HttpStatus.FORBIDDEN, status);
        };
    }

    /** 校验公开托管链接结构。IAM 的公开 Issuer 可与内省地址不同，接入方还须核对登记的 Issuer。 */
    private boolean validChallenge(SensitiveMfaIamClient.Decision decision) {
        if (decision.challengeId() == null || !decision.challengeId().matches(HANDLE_PATTERN)
                || decision.expiresIn() == null || decision.expiresIn() <= 0 || decision.verificationUri() == null) {
            return false;
        }
        try {
            URI page = URI.create(decision.verificationUri());
            return ("https".equalsIgnoreCase(page.getScheme()) || "http".equalsIgnoreCase(page.getScheme()))
                    && page.getHost() != null && page.getUserInfo() == null && page.getRawQuery() == null
                    && page.getRawPath().endsWith(HANDOFF_PATH) && page.normalize().equals(page)
                    && page.getRawFragment() != null && page.getRawFragment().matches(HANDLE_PATTERN)
                    && !page.getRawFragment().equals(decision.challengeId());
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }

    /**
     * 挑战资源和续接凭据由 IAM 签发，避免透传内部字段。
     */
    private Map<String, Object> challenge(SensitiveMfaIamClient.Decision decision) {
        Map<String, Object> result = new TreeMap<>();
        result.put("mfa_token", decision.challengeId());
        result.put("expiresIn", decision.expiresIn());
        result.put("verification_uri", decision.verificationUri());
        result.put("factors", decision.factors());
        return result;
    }

    /**
     * 用稳定业务码返回网关拒绝原因，保留原 HTTP 状态。
     *
     * @param exchange 当前交换
     * @param status HTTP 状态
     * @param code 前端识别的错误码
     * @return 响应写入完成信号
     */
    private Mono<Void> write(ServerWebExchange exchange, HttpStatus status, String code) {
        String message = switch (status) {
            case BAD_REQUEST -> "补验请求无效";
            case UNAUTHORIZED -> "需要有效的用户登录";
            case TOO_MANY_REQUESTS -> "已达到访问或验证次数限制";
            case SERVICE_UNAVAILABLE -> "敏感接口验证暂不可用";
            default -> "敏感接口验证未通过";
        };
        return write(exchange, status, code, message, null);
    }

    /**
     * 输出统一错误响应。挑战资料仅放在 data，并禁止客户端缓存。
     *
     * @param exchange 当前交换
     * @param status HTTP 状态
     * @param code 前端识别的错误码
     * @param message 可公开的错误说明
     * @param data 可选的挑战资料
     * @return 响应写入完成信号
     */
    private Mono<Void> write(ServerWebExchange exchange, HttpStatus status, String code, String message,
            Map<String, Object> data) {
        Result<Map<String, Object>> result = Result.failed(code, message);
        result.setData(data);
        var response = exchange.getResponse();
        response.setStatusCode(status);
        response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
        response.getHeaders().setCacheControl(CacheControl.noStore());
        return response.writeWith(Mono.just(response.bufferFactory().wrap(json.writeValueAsBytes(result))));
    }

    /**
     * 顺序在签名和解密后、路由改写及凭据转发前。
     */
    @Override
    public int getOrder() {
        return FILTER_ORDER;
    }

}
