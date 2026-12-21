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

import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.OAuth2AuthorizationException;
import org.springframework.security.oauth2.core.OAuth2RefreshToken;
import org.springframework.security.oauth2.core.endpoint.OAuth2AccessTokenResponse;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;

/**
 * 管理登录事务、会话寿命和跨实例 OAuth 刷新。
 *
 * @author Macula
 * @since 5.0.27
 */
public class BffSessionService {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Duration REFRESH_LEASE = Duration.ofSeconds(25);
    private static final Duration REFRESH_WAIT = Duration.ofSeconds(10);
    private static final Duration POLL_INTERVAL = Duration.ofMillis(125);
    private static final Duration REFRESH_AHEAD = Duration.ofSeconds(5);

    private final RedisBffSessionRepository repository;
    private final BffOAuth2LoginHandlers oauth;
    private final BffProperties properties;
    private final Clock clock;

    /** 使用应用会话策略以及可注入的时钟创建服务。 */
    BffSessionService(RedisBffSessionRepository repository, BffOAuth2LoginHandlers oauth,
            BffProperties properties, Clock clock) {
        this.repository = repository;
        this.oauth = oauth;
        this.properties = properties;
        this.clock = clock;
    }

    /** 每次生成独立的登录 Cookie 和 state，仅为启用 PKCE 的登记生成 verifier。 */
    Mono<LoginRedirect> beginLogin() {
        return Mono.defer(() -> {
            String id = secret();
            String verifier = properties.oauth().pkceEnabled() ? secret() : null;
            RedisBffSessionRepository.Login login = new RedisBffSessionRepository.Login(secret(), verifier);
            return repository.createLogin(id, login).flatMap(saved -> saved
                    ? Mono.just(new LoginRedirect(id, oauth.loginUri(login)))
                    : Mono.error(failure(HttpStatus.SERVICE_UNAVAILABLE)));
        });
    }

    /** 一次性核对浏览器事务与当前登记的 PKCE 模式，再换码建立新会话。 */
    Mono<String> completeLogin(String id, String state, String code) {
        if (!isSecret(id) || !isSecret(state) || code == null || code.trim().isEmpty()) {
            return Mono.error(failure(HttpStatus.UNAUTHORIZED));
        }
        return repository.consumeLogin(id).filter(login -> equal(login.state(), state))
                // 跨副本配置不一致时拒绝换码，不能把缺失的 verifier 当作降级许可。
                .filter(login -> properties.oauth().pkceEnabled() ? isSecret(login.verifier()) : login.verifier() == null)
                .switchIfEmpty(Mono.error(failure(HttpStatus.UNAUTHORIZED)))
                .flatMap(login -> oauth.exchange(login, code)
                        .onErrorMap(OAuth2AuthorizationException.class, BffSessionService::oauthFailure))
                .flatMap(response -> {
                    String sessionId = secret();
                    long absolute = clock.millis() + properties.absoluteTimeout().toMillis();
                    RedisBffSessionRepository.Session session = session(response, null, absolute, secret());
                    return repository.create(sessionId, session, ttl(absolute)).flatMap(saved -> saved
                            ? Mono.just(sessionId) : Mono.error(failure(HttpStatus.SERVICE_UNAVAILABLE)));
                });
    }

    /** 校验 CSRF 再加载有效凭据，按需刷新即将过期的 Access Token。 */
    Mono<RedisBffSessionRepository.Session> authenticate(String id, boolean checkCsrf, String csrf) {
        if (!isSecret(id)) {
            return Mono.error(failure(HttpStatus.UNAUTHORIZED));
        }
        return load(id, checkCsrf, csrf).timeout(REFRESH_WAIT);
    }

    /** 对当前会话验证 CSRF 后本地登出，无需调用 IAM。 */
    Mono<Void> logout(String id, String csrf) {
        if (!isSecret(id)) {
            return Mono.error(failure(HttpStatus.UNAUTHORIZED));
        }
        return read(id, true, csrf).flatMap(snapshot -> repository.logout(id)).then();
    }

    /** 读取当前版本，必要时等待另一个实例的续期结果。 */
    private Mono<RedisBffSessionRepository.Session> load(String id, boolean checkCsrf, String csrf) {
        return read(id, checkCsrf, csrf).flatMap(snapshot -> {
            RedisBffSessionRepository.Session current = snapshot.session();
            if (current.accessExpiry() > clock.millis() + REFRESH_AHEAD.toMillis()) {
                return repository.touch(id, snapshot, ttl(current.absoluteExpiry())).flatMap(touched -> touched
                        ? Mono.just(current) : again(id, checkCsrf, csrf));
            }
            if (current.refresh() == null) {
                return Mono.error(failure(HttpStatus.UNAUTHORIZED));
            }
            String owner = secret();
            return repository.claim(id, snapshot, owner, REFRESH_LEASE).flatMap(claimed -> claimed
                    ? refresh(id, snapshot, owner).cache() : again(id, checkCsrf, csrf));
        });
    }

    /** 用租约持有人的结果完成条件写入。请求取消不打断已经开始的 IAM 交换。 */
    private Mono<RedisBffSessionRepository.Session> refresh(String id, RedisBffSessionRepository.Snapshot snapshot,
            String owner) {
        RedisBffSessionRepository.Session previous = snapshot.session();
        return oauth.refresh(previous)
                .map(response -> session(response, previous.refresh(), previous.absoluteExpiry(), previous.csrf()))
                .flatMap(next -> expires(next) ? invalidate(id, snapshot, owner)
                        : repository.finish(id, snapshot, owner, next, ttl(next.absoluteExpiry()))
                                .flatMap(saved -> saved ? Mono.just(next)
                                        : Mono.error(failure(HttpStatus.UNAUTHORIZED))))
                .onErrorResume(OAuth2AuthorizationException.class, error -> {
                    if ("invalid_grant".equals(error.getError().getErrorCode())) {
                        return invalidate(id, snapshot, owner);
                    }
                    return Mono.error(failure(HttpStatus.SERVICE_UNAVAILABLE));
                })
                .onErrorResume(error -> repository.release(id, owner)
                        .onErrorReturn(false).then(Mono.error(error)));
    }

    /** 原子清理当前版本，保留其他请求已完成的变更。 */
    private Mono<RedisBffSessionRepository.Session> invalidate(String id,
            RedisBffSessionRepository.Snapshot snapshot, String owner) {
        return repository.finish(id, snapshot, owner, null, Duration.ZERO)
                .then(Mono.error(failure(HttpStatus.UNAUTHORIZED)));
    }

    /** 读取并验证绝对期限和会话级 CSRF 值。 */
    private Mono<RedisBffSessionRepository.Snapshot> read(String id, boolean checkCsrf, String csrf) {
        return repository.read(id).filter(snapshot -> !expires(snapshot.session()))
                .switchIfEmpty(Mono.error(failure(HttpStatus.UNAUTHORIZED)))
                .flatMap(snapshot -> checkCsrf && !equal(snapshot.session().csrf(), csrf)
                        ? Mono.error(failure(HttpStatus.FORBIDDEN)) : Mono.just(snapshot));
    }

    /** 退避后重新读取会话，外层限制总等待时间。 */
    private Mono<RedisBffSessionRepository.Session> again(String id, boolean checkCsrf, String csrf) {
        return Mono.delay(POLL_INTERVAL).then(Mono.defer(() -> load(id, checkCsrf, csrf)));
    }

    /** 将授权结果绑定到当前会话寿命，续期响应可以沿用 refresh token。 */
    private RedisBffSessionRepository.Session session(OAuth2AccessTokenResponse response, String priorRefresh,
            long absolute, String csrf) {
        OAuth2AccessToken access = response.getAccessToken();
        if (access.getExpiresAt() == null || !access.getExpiresAt().isAfter(clock.instant())) {
            throw failure(HttpStatus.SERVICE_UNAVAILABLE);
        }
        OAuth2RefreshToken refresh = response.getRefreshToken();
        return new RedisBffSessionRepository.Session(access.getTokenValue(),
                refresh == null ? priorRefresh : refresh.getTokenValue(), access.getExpiresAt().toEpochMilli(),
                absolute, csrf);
    }

    /** 返回同时满足当前空闲期限和绝对期限的 Redis TTL。 */
    private Duration ttl(long absoluteExpiry) {
        return Duration.ofMillis(Math.max(1, Math.min(properties.idleTimeout().toMillis(),
                absoluteExpiry - clock.millis())));
    }

    /** 判断一条会话是否已超过绝对期限。 */
    private boolean expires(RedisBffSessionRepository.Session session) {
        return session.absoluteExpiry() <= clock.millis();
    }

    /** 生成 URL 与 Cookie 可安全承载的 256 位随机值。 */
    static String secret() {
        byte[] value = new byte[32];
        RANDOM.nextBytes(value);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(value);
    }

    /** 检查输入形状，防止浏览器值控制 Redis key 或刷入异常长内容。 */
    static boolean isSecret(String value) {
        return value != null && value.matches("[A-Za-z0-9_-]{43}");
    }

    /** 固定长度比较 state/CSRF 值。 */
    private static boolean equal(String expected, String supplied) {
        return isSecret(supplied) && MessageDigest.isEqual(expected.getBytes(StandardCharsets.US_ASCII),
                supplied.getBytes(StandardCharsets.US_ASCII));
    }

    /** 不在公开响应中透出 IAM 返回的错误描述。 */
    private static ResponseStatusException oauthFailure(OAuth2AuthorizationException error) {
        return failure("invalid_grant".equals(error.getError().getErrorCode()) ? HttpStatus.UNAUTHORIZED
                : HttpStatus.SERVICE_UNAVAILABLE);
    }

    /** 产生可安全公开的 BFF 状态。 */
    static ResponseStatusException failure(HttpStatus status) {
        return new ResponseStatusException(status);
    }

    /**
     * 服务端发起授权时生成的一次性 Cookie 和跳转地址。
     * @since 5.0.27
     */
    static final class LoginRedirect {

        private final String cookie;
        private final String location;

        /** 将浏览器绑定的登录 Cookie 和授权跳转地址关联。 */
        LoginRedirect(String cookie, String location) {
            this.cookie = cookie;
            this.location = location;
        }

        /** 返回绑定授权事务的浏览器 Cookie 值。 */
        String cookie() {
            return cookie;
        }

        /** 返回发送给浏览器的授权跳转地址。 */
        String location() {
            return location;
        }

        /** 避免输出登录事务标识和 state。 */
        @Override
        public String toString() {
            return "BffLoginRedirect";
        }
    }
}
