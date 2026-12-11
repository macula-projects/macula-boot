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

import dev.macula.boot.constants.SecurityConstants;
import dev.macula.boot.starter.cloud.gateway.config.GatewayProperties;
import dev.macula.boot.starter.cloud.gateway.constants.GatewayConstants;
import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.PathContainer;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.util.StringUtils;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 在 Gateway 端点和认证过滤器之前固定 BFF 入口及浏览器信任边界。
 *
 * @author Macula
 * @since 5.0.27
 */
public class BffRequestBoundaryFilter implements WebFilter, Ordered {

    static final String REQUEST_KIND = BffRequestBoundaryFilter.class.getName() + ".requestKind";
    private static final String ACCESS_CONTROL_PREFIX = "access-control-";
    private static final Pattern AMBIGUOUS_ESCAPE = Pattern.compile("%[0-9a-fA-F]{2}");

    private final Map<String, BffClientRegistration> registrations;
    private final boolean normalizeAuthority;
    private final GatewayProperties gateway;

    /** 创建固定 Origin 的 BFF 入口过滤器。 */
    public BffRequestBoundaryFilter(BffProperties properties, GatewayProperties gateway) {
        this.registrations = BffClientRegistration.registrations(properties);
        this.normalizeAuthority = !properties.clients().isEmpty()
                || "http".equals(properties.origin().getScheme());
        this.gateway = gateway;
    }

    /** 校验同源入口，将候选 API 交给现有 Gateway 路由。 */
    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        ServerHttpRequest request = exchange.getRequest();
        HttpHeaders headers = request.getHeaders();
        List<String> hosts = headers.getOrEmpty(HttpHeaders.HOST);
        if (hosts.size() > 1) {
            return reject(exchange, HttpStatus.BAD_REQUEST);
        }
        String host = hosts.size() == 1 ? hosts.get(0) : null;
        BffClientRegistration registration = registrations.get(BffClientRegistration.authority(host, normalizeAuthority));
        String path = request.getURI().getRawPath();
        String decodedPath = request.getURI().getPath();
        if (registration == null) {
            return isSessionPath(decodedPath) ? reject(exchange, HttpStatus.NOT_FOUND)
                    : chain.filter(exchange);
        }
        exchange.getResponse().beforeCommit(() -> {
            HttpHeaders responseHeaders = exchange.getResponse().getHeaders();
            new ArrayList<>(responseHeaders.keySet()).stream()
                    .filter(name -> name.regionMatches(true, 0, ACCESS_CONTROL_PREFIX, 0, ACCESS_CONTROL_PREFIX.length()))
                    .forEach(responseHeaders::remove);
            responseHeaders.setCacheControl("no-store");
            responseHeaders.set("Referrer-Policy", "no-referrer");
            return Mono.empty();
        });
        HttpMethod method = request.getMethod();
        RequestKind kind = requestKind(method, path);
        List<String> origins = headers.getOrEmpty(HttpHeaders.ORIGIN);
        String fetchSite = headers.getFirst("Sec-Fetch-Site");
        if (HttpMethod.OPTIONS.equals(method) || HttpMethod.TRACE.equals(method) || origins.size() > 1
                || (!origins.isEmpty() && !registration.properties().origin().toString().equals(origins.get(0)))
                || (kind != RequestKind.CALLBACK && ("cross-site".equals(fetchSite) || "same-site".equals(fetchSite)))
                || headers.containsKey(HttpHeaders.UPGRADE)) {
            return reject(exchange, HttpStatus.FORBIDDEN);
        }
        if (headers.containsKey(HttpHeaders.AUTHORIZATION)
                || request.getQueryParams().containsKey(SecurityConstants.QUERY_AUTHORIZATION_KEY)) {
            return reject(exchange, HttpStatus.BAD_REQUEST);
        }
        if (kind == RequestKind.API
                && (isSessionPath(decodedPath) || isInfrastructurePath(decodedPath) || !isUnambiguousPath(path))) {
            return reject(exchange, HttpStatus.NOT_FOUND);
        }
        exchange.getAttributes().put(BffClientRegistry.REGISTRATION, registration);
        exchange.getAttributes().put(REQUEST_KIND, kind);
        if (kind == RequestKind.METADATA) {
            // Origin 已在公开入口校验，旧过滤器不再以 TLS 终止后的内部 URL 判断跨域。
            return chain.filter(exchange.mutate().request(current -> current.headers(
                    values -> values.remove(HttpHeaders.ORIGIN))).build());
        }
        return chain.filter(exchange);
    }

    /** 根据原始路径和 HTTP 方法识别端点，保留命名空间的误用由入口拒绝。 */
    private RequestKind requestKind(HttpMethod method, String path) {
        if (HttpMethod.GET.equals(method)) {
            switch (path) {
                case BffProperties.LOGIN:
                    return RequestKind.LOGIN;
                case BffProperties.CALLBACK:
                    return RequestKind.CALLBACK;
                case BffProperties.SESSION:
                    return RequestKind.SESSION;
                case GatewayConstants.PROTECT_KEY_ENDPOINT:
                case GatewayConstants.PROTECT_URLS_ENDPOINT:
                    return RequestKind.METADATA;
                default:
                    return RequestKind.API;
            }
        }
        return HttpMethod.POST.equals(method) && BffProperties.LOGOUT.equals(path) ? RequestKind.LOGOUT : RequestKind.API;
    }

    /**
     * 由同源入口确认的请求类型，供安全链及响应处理器复用。
     * @since 5.0.27
     */
    enum RequestKind {
        LOGIN, CALLBACK, SESSION, LOGOUT, METADATA, API;

        /** 判断是否需要把会话凭据接入资源服务器认证。登出由端点独立校验会话及 CSRF。 */
        boolean requiresResourceAuthentication() {
            return this == SESSION || this == API;
        }
    }

    /** 为 BFF 会话端点保留专用命名空间，包括编码后的同名路径。 */
    private boolean isSessionPath(String path) {
        return path.equals("/bff") || path.startsWith("/bff/");
    }

    /** 在既有前置 WebFilter 有机会处理请求前隔离网关本地端点。 */
    private boolean isInfrastructurePath(String path) {
        String removal = gateway.getRmOpaqueTokenEndpoint();
        return path.equals("/oauth2/jwks") || path.endsWith(GatewayConstants.PROTECT_URLS_ENDPOINT)
                || path.endsWith(GatewayConstants.PROTECT_KEY_ENDPOINT)
                || (StringUtils.hasText(removal) && path.endsWith(removal));
    }

    /** 沿用 Gateway 分段解码，同时保留原始路径供下游路由匹配。 */
    private boolean isUnambiguousPath(String path) {
        if (!path.startsWith("/") || path.contains("//") || path.indexOf(';') >= 0) {
            return false;
        }
        return PathContainer.parsePath(path).elements().stream()
                .filter(PathContainer.PathSegment.class::isInstance).map(PathContainer.PathSegment.class::cast)
                .map(PathContainer.PathSegment::valueToMatch).noneMatch(this::isAmbiguousSegment);
    }

    /** 拒绝解码后改变路径分段、表示跳级或仍能被再次解码的内容。 */
    private boolean isAmbiguousSegment(String value) {
        return value.equals(".") || value.equals("..") || value.indexOf('/') >= 0 || value.indexOf('\\') >= 0
                || value.indexOf(';') >= 0 || value.codePoints().anyMatch(Character::isISOControl)
                || AMBIGUOUS_ESCAPE.matcher(value).find();
    }

    /** 在现有前置端点过滤器之前确定入口。 */
    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE + 10;
    }

    /** 结束入口拒绝且不执行后续认证或代理。 */
    static Mono<Void> reject(ServerWebExchange exchange, HttpStatus status) {
        // Security 5.7 会预先构建认证回退，订阅时才允许修改响应。
        return Mono.defer(() -> {
            exchange.getResponse().setStatusCode(status);
            return exchange.getResponse().setComplete();
        });
    }
}
