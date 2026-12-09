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

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.endpoint.OAuth2AccessTokenResponse;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import reactor.core.publisher.Mono;

/**
 * 验证 CSRF 校验与刷新条件写入的安全行为。
 *
 * @author Macula
 * @since 6.1.0
 */
class BffSessionServiceTest {

    private final String sessionId = BffSessionService.secret();
    private final String csrf = BffSessionService.secret();
    private final Instant time = Instant.now();
    private final Clock clock = Clock.fixed(time, ZoneOffset.UTC);
    private final RedisBffSessionRepository repository = mock(RedisBffSessionRepository.class);
    private final BffOAuth2LoginHandlers oauth = mock(BffOAuth2LoginHandlers.class);
    private final BffSessionService service = new BffSessionService(repository, oauth,
            BffRequestBoundaryTest.properties(), clock);

    /** 缺少 CSRF 头的写请求在 OAuth 续期之前拒绝。 */
    @Test
    void rejectsWriteBeforeRefreshingWhenCsrfDoesNotMatch() {
        when(repository.read(sessionId)).thenReturn(Mono.just(snapshot()));
        assertThatThrownBy(() -> service.authenticate(sessionId, true, null).block())
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        failure -> assertThat(failure.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
        verifyNoInteractions(oauth);
    }

    /** 并发登出使条件写入失效时，旧刷新结果无法通过身份验证。 */
    @Test
    void refusesRefreshResultWhenSessionWasDeleted() {
        var snapshot = snapshot();
        when(repository.read(sessionId)).thenReturn(Mono.just(snapshot));
        when(repository.claim(eq(sessionId), eq(snapshot), any(String.class), any(Duration.class)))
                .thenReturn(Mono.just(true));
        when(oauth.refresh(snapshot.session())).thenReturn(Mono.just(OAuth2AccessTokenResponse.withToken("next")
                .tokenType(OAuth2AccessToken.TokenType.BEARER).expiresIn(60).build()));
        when(repository.finish(eq(sessionId), eq(snapshot), any(String.class),
                any(RedisBffSessionRepository.Session.class), any(Duration.class))).thenReturn(Mono.just(false));
        when(repository.release(eq(sessionId), any(String.class))).thenReturn(Mono.just(false));
        assertThatThrownBy(() -> service.authenticate(sessionId, false, null).block())
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        failure -> assertThat(failure.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED));
    }

    /** 创建需要立即刷新的一次会话快照。 */
    private RedisBffSessionRepository.Snapshot snapshot() {
        var session = new RedisBffSessionRepository.Session("access", "refresh", time.toEpochMilli(),
                time.plusSeconds(60).toEpochMilli(), csrf);
        return new RedisBffSessionRepository.Snapshot("version", session);
    }
}
