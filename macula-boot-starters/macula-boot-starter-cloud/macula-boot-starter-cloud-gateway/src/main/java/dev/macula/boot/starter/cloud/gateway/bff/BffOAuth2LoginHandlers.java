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

import org.springframework.security.oauth2.client.endpoint.OAuth2AuthorizationCodeGrantRequest;
import org.springframework.security.oauth2.client.endpoint.OAuth2RefreshTokenGrantRequest;
import org.springframework.security.oauth2.client.endpoint.WebClientReactiveAuthorizationCodeTokenResponseClient;
import org.springframework.security.oauth2.client.endpoint.WebClientReactiveRefreshTokenTokenResponseClient;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.OAuth2RefreshToken;
import org.springframework.security.oauth2.core.endpoint.OAuth2AccessTokenResponse;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationExchange;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationResponse;
import org.springframework.security.oauth2.core.endpoint.PkceParameterNames;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;

/**
 * 使用固定注册信息发送 OAuth 授权码与续期请求。
 *
 * @author Macula
 * @since 5.0.27
 */
public class BffOAuth2LoginHandlers {

    private final ClientRegistration registration;
    private final WebClientReactiveAuthorizationCodeTokenResponseClient codeClient =
            new WebClientReactiveAuthorizationCodeTokenResponseClient();
    private final WebClientReactiveRefreshTokenTokenResponseClient refreshClient =
            new WebClientReactiveRefreshTokenTokenResponseClient();

    /** 建立仅在网关使用的 OAuth confidential client。 */
    public BffOAuth2LoginHandlers(BffProperties properties) {
        BffProperties.OAuth oauth = properties.oauth();
        this.registration = ClientRegistration.withRegistrationId(oauth.clientId())
                .clientId(oauth.clientId()).clientSecret(oauth.clientSecret())
                .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .redirectUri(properties.origin().resolve(BffProperties.CALLBACK).toString())
                .authorizationUri(oauth.authorizationUri().toString())
                .tokenUri(oauth.tokenUri().toString()).scope(oauth.scopes()).build();
    }

    /** 基于已持久化的授权事务生成浏览器重定向所需的 OAuth URL。 */
    String loginUri(RedisBffSessionRepository.Login login) {
        return authorizationRequest(login).getAuthorizationRequestUri();
    }

    /** 使用服务器持有的 verifier 和固定回调地址交换授权码。 */
    Mono<OAuth2AccessTokenResponse> exchange(RedisBffSessionRepository.Login login, String code) {
        OAuth2AuthorizationResponse response = OAuth2AuthorizationResponse.success(code).state(login.state())
                .redirectUri(registration.getRedirectUri()).build();
        OAuth2AuthorizationExchange exchange = new OAuth2AuthorizationExchange(authorizationRequest(login), response);
        return codeClient.getTokenResponse(new OAuth2AuthorizationCodeGrantRequest(registration, exchange))
                .timeout(Duration.ofSeconds(8));
    }

    /** 通过同一个客户端刷新会话内的 OAuth 凭据。 */
    Mono<OAuth2AccessTokenResponse> refresh(RedisBffSessionRepository.Session session) {
        OAuth2AccessToken access = new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER, session.access(), null,
                Instant.ofEpochMilli(session.accessExpiry()));
        OAuth2RefreshToken refresh = new OAuth2RefreshToken(session.refresh(), null);
        return refreshClient.getTokenResponse(new OAuth2RefreshTokenGrantRequest(registration, access, refresh))
                .timeout(Duration.ofSeconds(8));
    }

    /** 组装统一的授权请求，将 verifier 仅存于请求属性和服务器事务中。 */
    private OAuth2AuthorizationRequest authorizationRequest(RedisBffSessionRepository.Login login) {
        return OAuth2AuthorizationRequest.authorizationCode().clientId(registration.getClientId())
                .authorizationUri(registration.getProviderDetails().getAuthorizationUri())
                .redirectUri(registration.getRedirectUri()).scopes(registration.getScopes()).state(login.state())
                .attributes(attributes -> attributes.put(PkceParameterNames.CODE_VERIFIER, login.verifier()))
                .additionalParameters(parameters -> {
                    parameters.put(PkceParameterNames.CODE_CHALLENGE, challenge(login.verifier()));
                    parameters.put(PkceParameterNames.CODE_CHALLENGE_METHOD, "S256");
                }).build();
    }

    /** 生成不带填充的 SHA-256 PKCE challenge。 */
    private String challenge(String verifier) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 unavailable", exception);
        }
    }
}
