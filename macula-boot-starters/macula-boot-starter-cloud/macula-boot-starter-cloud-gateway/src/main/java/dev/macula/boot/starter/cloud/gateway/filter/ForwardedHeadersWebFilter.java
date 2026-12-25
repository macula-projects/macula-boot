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

import java.net.InetSocketAddress;
import java.net.URI;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.regex.Pattern;

import dev.macula.boot.security.AccessRuleUtils;
import dev.macula.boot.starter.cloud.gateway.config.GatewayProperties;
import io.netty.channel.Channel;
import io.netty.handler.ssl.SslHandler;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.gateway.filter.headers.TrustedProxies;
import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.http.server.reactive.ServerHttpRequestDecorator;
import org.springframework.util.StringUtils;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;
import reactor.netty.http.server.HttpServerRequest;

/**
 * 在 BFF 前根据实际连接解析标准代理元数据。入口值只保存到请求属性，业务收到重新生成的标准头。
 *
 * @author Rain
 * @since 6.1.0
 */
public class ForwardedHeadersWebFilter implements WebFilter, Ordered {

    static final String METADATA_ATTRIBUTE = ForwardedHeadersWebFilter.class.getName() + ".metadata";
    static final String FOR = "X-Forwarded-For";
    static final String HOST = "X-Forwarded-Host";
    static final String PORT = "X-Forwarded-Port";
    static final String PROTO = "X-Forwarded-Proto";
    static final String PREFIX = "X-Forwarded-Prefix";
    private static final int FILTER_ORDER = Ordered.HIGHEST_PRECEDENCE + 5;
    private static final int MAX_CHAIN_LENGTH = 2048;
    private static final int MAX_HOPS = 20;
    private static final Pattern PATH_SEGMENT = Pattern.compile("[A-Za-z0-9._~-]+");

    private final boolean ingress;
    private final TrustedProxies trustedProxies;
    private final Set<Origin> publicOrigins;
    private final Function<ServerHttpRequest, ConnectionPeer> connectionPeer;

    /**
     * 由应用显式导入，约定 CLB/Nginx 已清理外部转发头且不存在绕过入口的访问路径。
     * 自动配置路径继续遵守原有代理名单，不能由空名单推断入口已经隔离。
     *
     * @param strategy 保留底层连接语义的服务器转发策略
     */
    @Autowired
    public ForwardedHeadersWebFilter(@Value("${server.forward-headers-strategy:}") String strategy) {
        this(strategy, ForwardedHeadersWebFilter::nativePeer);
    }

    /** 已清理的入口只传递客户端信息，测试可提供实际连接以验证回退。 */
    ForwardedHeadersWebFilter(String strategy, Function<ServerHttpRequest, ConnectionPeer> connectionPeer) {
        requireRawConnection(strategy);
        this.ingress = true;
        this.trustedProxies = address -> false;
        this.publicOrigins = Set.of();
        this.connectionPeer = connectionPeer;
    }

    /** 两种装配方式均保留 Gateway 的原始连接，认证白名单不能受代理头影响。 */
    private static void requireRawConnection(String strategy) {
        if (!"none".equalsIgnoreCase(strategy)) {
            throw new IllegalStateException("启用 Gateway 标准转发头时须显式设置 server.forward-headers-strategy=none");
        }
    }

    /**
     * 校验代理范围和公开 Origin。启用时服务器必须保留实际连接对端。
     *
     * @param properties 标准转发头配置
     * @param trustedProxyPattern Spring Cloud Gateway 的可信代理正则，可为空
     * @param strategy 服务器转发地址策略
     * @param bffOrigin 已启用 BFF 的公开 Origin，可为空
     */
    public ForwardedHeadersWebFilter(GatewayProperties.ForwardedHeaders properties, String trustedProxyPattern,
            String strategy, String bffOrigin) {
        this(properties, trustedProxyPattern, strategy, bffOrigin, ForwardedHeadersWebFilter::nativePeer);
    }

    /**
     * 注入底层地址读取器以独立验证入口规则。
     *
     * @param properties 标准转发头配置
     * @param trustedProxyPattern Spring Cloud Gateway 的可信代理正则，可为空
     * @param strategy 服务器转发地址策略
     * @param bffOrigin 已启用 BFF 的公开 Origin
     * @param connectionPeer 底层连接读取器
     */
    ForwardedHeadersWebFilter(GatewayProperties.ForwardedHeaders properties, String trustedProxyPattern,
            String strategy, String bffOrigin, Function<ServerHttpRequest, ConnectionPeer> connectionPeer) {
        this(properties, trustedProxyPattern, strategy, connectionPeer,
                StringUtils.hasText(bffOrigin) ? List.of(bffOrigin) : List.of());
    }

    /** 用已校验的 BFF 公开入口补充代理允许的 Origin。 */
    public static ForwardedHeadersWebFilter withBffOrigins(GatewayProperties.ForwardedHeaders properties,
            String trustedProxyPattern, String strategy, Collection<String> bffOrigins) {
        return new ForwardedHeadersWebFilter(properties, trustedProxyPattern, strategy,
                ForwardedHeadersWebFilter::nativePeer, bffOrigins);
    }

    /** 测试可提供独立的连接读取器以验证代理信任边界。 */
    ForwardedHeadersWebFilter(GatewayProperties.ForwardedHeaders properties, String trustedProxyPattern,
            String strategy, Function<ServerHttpRequest, ConnectionPeer> connectionPeer, Collection<String> bffOrigins) {
        requireRawConnection(strategy);
        this.ingress = false;
        trustedProxies = StringUtils.hasText(trustedProxyPattern)
            ? TrustedProxies.from(trustedProxyPattern) : address -> false;
        var origins = new HashSet<Origin>();
        properties.getPublicOrigins().forEach(value -> origins.add(configuredOrigin(value)));
        bffOrigins.forEach(value -> origins.add(configuredOrigin(value)));
        publicOrigins = Set.copyOf(origins);
        this.connectionPeer = connectionPeer;
    }

    /**
     * 捕获路由前的可信字段，保持本地处理和 WebSocket 的原有请求头。
     *
     * @param exchange 请求交换
     * @param chain 入口过滤链
     * @return 保持原请求，继续处理
     */
    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        var request = exchange.getRequest();
        var headers = request.getHeaders();
        var connection = connectionPeer.apply(request);
        var peer = connection == null ? null : connection.address().getAddress();
        String peerAddress = peer == null ? null : peer.getHostAddress().split("%", 2)[0];
        boolean trusted = peerAddress != null && (ingress || trustedProxies.isTrusted(peerAddress));
        String client = trusted ? clientAddress(headers, peerAddress) : peerAddress;
        String outer = trusted ? single(headers, PREFIX) : null;
        var origin = trusted ? forwardedOrigin(headers, connection.scheme()) : directOrigin(connection, headers);
        var metadata = new Metadata(client, origin,
            safePath(outer) && !outer.endsWith("/") ? outer : null, request.getURI().getRawPath());
        exchange.getAttributes().put(METADATA_ATTRIBUTE, metadata);
        return chain.filter(exchange);
    }

    /** 隔离入口使用重建后的首个客户端地址。配置了代理链的应用仍从右向左逐跳验证。 */
    private String clientAddress(HttpHeaders headers, String peer) {
        String forwarded = single(headers, FOR);
        if (forwarded == null || forwarded.length() > MAX_CHAIN_LENGTH) {
            return peer;
        }
        String[] hops = forwarded.split(",", -1);
        if (hops.length > MAX_HOPS) {
            return peer;
        }
        try {
            if (ingress) {
                // 入口必须覆盖外部 XFF。仅在入口已确认客户端地址后才允许其他受控代理追加节点。
                for (String hop : hops) {
                    AccessRuleUtils.parseIpLiteral(hop.trim());
                }
                return hops[0].trim();
            }
            for (int index = hops.length - 1; index >= 0; index--) {
                String candidate = hops[index].trim();
                // 正则只用于匹配已通过严格数字地址校验的代理节点。
                AccessRuleUtils.parseIpLiteral(candidate);
                if (!trustedProxies.isTrusted(candidate)) {
                    return candidate;
                }
            }
        } catch (IllegalArgumentException ignored) {
            return peer;
        }
        return peer;
    }

    /** 入口可直接保留公开 Host。重复或冲突的字段不能按缺省字段处理。 */
    private Origin forwardedOrigin(HttpHeaders headers, String directScheme) {
        String scheme = ingress && !headers.containsHeader(PROTO) ? directScheme : single(headers, PROTO);
        String authority = single(headers, ingress && !headers.containsHeader(HOST) ? HttpHeaders.HOST : HOST);
        String port = single(headers, PORT);
        if (scheme == null || authority == null || headers.containsHeader(PORT) && port == null) {
            return null;
        }
        return allowedOrigin(scheme, authority, port);
    }

    /** 直连请求只允许使用真实传输协议和单个公开 Host。 */
    private Origin directOrigin(ConnectionPeer connection, HttpHeaders headers) {
        return connection == null ? null : allowedOrigin(connection.scheme(), single(headers, HttpHeaders.HOST), null);
    }

    /** 验证 HTTP(S) 地址格式，名单模式下还须匹配登记的公开 Origin。 */
    private Origin allowedOrigin(String scheme, String authority, String port) {
        try {
            var origin = parseOrigin(scheme, authority, port);
            return ingress || publicOrigins.contains(origin) ? origin : null;
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    /** 配置失败及时报错，配置项只能是完整 HTTP(S) Origin。 */
    private static Origin configuredOrigin(String value) {
        try {
            URI uri = URI.create(value);
            if (uri.getRawPath() == null || !uri.getRawPath().isEmpty()
                    || uri.getRawQuery() != null || uri.getRawFragment() != null) {
                throw new IllegalArgumentException();
            }
            return parseOrigin(uri.getScheme(), uri.getRawAuthority(), null);
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("macula.gateway.forwarded-headers.public-origins 须使用 HTTP(S) Origin", ex);
        }
    }

    /** 解析明确的 scheme、authority 与显式端口，拒绝缺失值、歧义及控制字符。 */
    private static Origin parseOrigin(String scheme, String authority, String portValue) {
        if (!("http".equals(scheme) || "https".equals(scheme)) || authority == null || authority.length() > 271) {
            throw new IllegalArgumentException();
        }
        URI uri = URI.create(scheme + "://" + authority);
        int port = uri.getPort();
        if (!authority.equals(uri.getRawAuthority()) || uri.getHost() == null || uri.getRawUserInfo() != null
                || port == 0 || port > 65535 || !authority.equalsIgnoreCase(
                    port == -1 ? uri.getHost() : uri.getHost() + ":" + port)) {
            throw new IllegalArgumentException();
        }
        if (uri.getHost().startsWith("[")) {
            AccessRuleUtils.parseIpLiteral(uri.getHost().substring(1, uri.getHost().length() - 1));
        }
        if (portValue != null) {
            if (!portValue.matches("[1-9][0-9]{0,4}")) {
                throw new IllegalArgumentException();
            }
            int explicit = Integer.parseInt(portValue);
            if (explicit > 65535 || port != -1 && explicit != port) {
                throw new IllegalArgumentException();
            }
            port = explicit;
        }
        int defaultPort = "https".equals(scheme) ? 443 : 80;
        return new Origin(scheme, uri.getHost().toLowerCase(Locale.ROOT), port == -1 ? defaultPort : port);
    }

    /** 一个字段必须仅有一个头行，空值不视为可信元数据。 */
    static String single(HttpHeaders headers, String name) {
        List<String> values = headers.getOrEmpty(name);
        return values.size() == 1 && !values.get(0).isBlank() ? values.get(0) : null;
    }

    /** 同时清理标准转发头和未约定的 X-Forwarded 扩展。 */
    static void removeForwardingHeaders(HttpHeaders headers) {
        List.copyOf(headers.headerNames()).stream().filter(ForwardedHeadersWebFilter::forwardingHeader)
            .forEach(headers::remove);
    }

    /** HTTP 字段名称不区分大小写。 */
    private static boolean forwardingHeader(String name) {
        return "Forwarded".equalsIgnoreCase(name) || name.regionMatches(true, 0, "X-Forwarded-", 0, 12);
    }

    /** 仅通过安全路径段推导代理前缀。根路径及末尾斜线可参与路由比较。 */
    static boolean safePath(String path) {
        if (path == null || !path.startsWith("/") || path.length() > 2048) {
            return false;
        }
        if ("/".equals(path)) {
            return true;
        }
        int end = path.endsWith("/") ? path.length() - 1 : path.length();
        return Arrays.stream(path.substring(1, end).split("/", -1))
            .allMatch(segment -> PATH_SEGMENT.matcher(segment).matches() && !".".equals(segment) && !"..".equals(segment));
    }

    /**
     * 从 Reactor Netty channel 读取连接，避开 Spring 或原生请求对象上的转发地址覆盖。
     *
     * @param request Spring HTTP 请求
     * @return 实际连接对端，无原生连接时为空
     */
    private static ConnectionPeer nativePeer(ServerHttpRequest request) {
        Object nativeRequest;
        try {
            nativeRequest = ServerHttpRequestDecorator.getNativeRequest(request);
        } catch (IllegalArgumentException | IllegalStateException ignored) {
            return null;
        }
        if (!(nativeRequest instanceof HttpServerRequest reactorRequest)) {
            return null;
        }
        var peer = new AtomicReference<ConnectionPeer>();
        reactorRequest.withConnection(connection -> {
            var channel = connection.channel();
            if (channel.remoteAddress() instanceof InetSocketAddress address && address.getAddress() != null) {
                peer.set(new ConnectionPeer(address, hasTls(channel) ? "https" : "http"));
            }
        });
        return peer.get();
    }

    /** HTTP/2 流可使用上层 TCP channel 上的 TLS。 */
    private static boolean hasTls(Channel channel) {
        for (Channel current = channel; current != null; current = current.parent()) {
            if (current.pipeline().get(SslHandler.class) != null) {
                return true;
            }
        }
        return false;
    }

    /** 在入口路径捕获之后、BFF 之前运行。 */
    @Override
    public int getOrder() {
        return FILTER_ORDER;
    }

    /**
     * Reactor Netty 观察到的 TCP 对端和当前连接协议。
     *
     * @since 6.1.0
     */
    record ConnectionPeer(InetSocketAddress address, String scheme) {
    }

    /**
     * 由连接或可信链输入匹配到的公开 Origin。
     *
     * @since 6.1.0
     */
    record Origin(String scheme, String host, int port) {

        /** 标准 authority 省略默认端口，IPv6 字面量保留方括号。 */
        String authority() {
            return port == ("https".equals(scheme) ? 443 : 80) ? host : host + ":" + port;
        }
    }

    /**
     * 同一个请求的已验证代理元数据和路由前路径。
     *
     * @since 6.1.0
     */
    record Metadata(String client, Origin origin, String outerPrefix, String originalPath) {
    }
}
