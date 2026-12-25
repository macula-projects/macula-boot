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

import java.net.URI;

import dev.macula.boot.starter.cloud.gateway.filter.ForwardedHeadersWebFilter.Metadata;
import org.springframework.cloud.gateway.filter.headers.HttpHeadersFilter;
import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.web.server.ServerWebExchange;

import static org.springframework.cloud.gateway.support.ServerWebExchangeUtils.GATEWAY_REQUEST_URL_ATTR;
import static org.springframework.cloud.gateway.support.ServerWebExchangeUtils.GATEWAY_ROUTE_ATTR;
import static org.springframework.cloud.gateway.support.ServerWebExchangeUtils.PRESERVE_HOST_HEADER_ATTRIBUTE;

/**
 * 在最终 HTTP 路由写一组标准转发头，覆盖 Spring Cloud Gateway 与自定义前置过滤器的值。
 *
 * @author Rain
 * @since 6.1.0
 */
public class ForwardedRequestHeadersFilter implements HttpHeadersFilter, Ordered {

    /**
     * 只处理已选定的实际 HTTP(S) 路由。本地响应和 WebSocket 由原处理链负责。
     *
     * @param input 常规出站头过滤后的请求头
     * @param exchange 当前请求交换
     * @return 即将发给 HTTP 下游的请求头
     */
    @Override
    public HttpHeaders filter(HttpHeaders input, ServerWebExchange exchange) {
        URI target = exchange.getAttribute(GATEWAY_REQUEST_URL_ATTR);
        if (exchange.getAttribute(GATEWAY_ROUTE_ATTR) == null || target == null
                || !("http".equalsIgnoreCase(target.getScheme()) || "https".equalsIgnoreCase(target.getScheme()))) {
            return input;
        }
        Metadata metadata = exchange.getAttribute(ForwardedHeadersWebFilter.METADATA_ATTRIBUTE);
        var result = new HttpHeaders();
        result.addAll(input);
        ForwardedHeadersWebFilter.removeForwardingHeaders(result);

        var origin = metadata == null ? null : metadata.origin();
        if (origin == null || !origin.authority().equalsIgnoreCase(
                ForwardedHeadersWebFilter.single(exchange.getRequest().getHeaders(), HttpHeaders.HOST))) {
            // Netty 在 HttpHeadersFilter 之后读取该标记，不能仅替换过滤器输出中的 Host。
            exchange.getAttributes().remove(PRESERVE_HOST_HEADER_ATTRIBUTE);
        }
        if (metadata == null) {
            return result;
        }
        if (metadata.client() != null) {
            result.set(ForwardedHeadersWebFilter.FOR, metadata.client());
        }
        if (origin != null) {
            result.set(ForwardedHeadersWebFilter.HOST, origin.authority());
            result.set(ForwardedHeadersWebFilter.PORT, Integer.toString(origin.port()));
            result.set(ForwardedHeadersWebFilter.PROTO, origin.scheme());
        }
        String prefix = prefix(metadata, target.getRawPath());
        if (!prefix.isEmpty()) {
            result.set(ForwardedHeadersWebFilter.PREFIX, prefix);
        }
        return result;
    }

    /** 只从原路径到最终 HTTP 路径的完整段裁剪推导路由前缀。 */
    private static String prefix(Metadata metadata, String routed) {
        String outer = metadata.outerPrefix() == null ? "" : metadata.outerPrefix();
        String original = metadata.originalPath();
        if (!ForwardedHeadersWebFilter.safePath(original) || !ForwardedHeadersWebFilter.safePath(routed)) {
            return outer;
        }
        String trimmed;
        if ("/".equals(routed) && !original.endsWith("/")) {
            // 去掉所有入口路径段后，SCG 将目标路径保留为根路径。
            trimmed = original;
        } else if (original.endsWith(routed)) {
            trimmed = original.substring(0, original.length() - routed.length());
        } else {
            return outer;
        }
        String prefix = outer + trimmed;
        return !trimmed.endsWith("/") && ForwardedHeadersWebFilter.safePath(prefix) ? prefix : outer;
    }

    /**
     * 在 Spring Cloud Gateway 的内置 Forwarded 和 X-Forwarded 写入之后执行。
     *
     * @return 出站头过滤顺序
     */
    @Override
    public int getOrder() {
        return Ordered.LOWEST_PRECEDENCE;
    }
}
