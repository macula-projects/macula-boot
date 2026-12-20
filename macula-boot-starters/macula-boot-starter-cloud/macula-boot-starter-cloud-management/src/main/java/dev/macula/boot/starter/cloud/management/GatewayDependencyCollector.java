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

package dev.macula.boot.starter.cloud.management;

import org.springframework.beans.factory.DisposableBean;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.cloud.gateway.event.RefreshRoutesResultEvent;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.cloud.gateway.filter.ReactiveLoadBalancerClientFilter;
import org.springframework.cloud.gateway.route.Route;
import org.springframework.cloud.gateway.route.RouteLocator;
import org.springframework.cloud.gateway.support.ServerWebExchangeUtils;
import org.springframework.context.event.EventListener;
import org.springframework.core.Ordered;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.Disposable;
import reactor.core.Disposables;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.publisher.SignalType;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * 从生效路由中提取负载均衡服务。每次转发只统计一个终态，不持有原始路由、请求或响应。
 *
 * @author Macula
 * @since 6.1.0
 */
final class GatewayDependencyCollector implements GlobalFilter, Ordered, DisposableBean {

    private static final String KIND = "GATEWAY";
    private static final String LB = "lb";
    private static final Set<String> SCHEMES = Set.of("http", "https", "ws", "wss");
    private static final Duration ROUTE_TIMEOUT = Duration.ofSeconds(3);

    private final DependencyRegistry registry;
    private final RouteLocator routes;
    private final ConcurrentMap<Binding, Binding> active = new ConcurrentHashMap<>();
    private final Disposable.Swap refresh = Disposables.swap();
    private long generation;

    /** 注入 Gateway 实际使用的路由目录，不从配置文件或草稿提取目标。 */
    GatewayDependencyCollector(DependencyRegistry registry, RouteLocator routes) {
        this.registry = registry;
        this.routes = routes;
    }

    /** 兼容未发布初始化刷新事件的自定义路由目录。 */
    @EventListener(ApplicationReadyEvent.class)
    synchronized void onReady() {
        if (generation == 0) {
            refresh();
        }
    }

    /** 缓存替换成功后再重新读取，失败时旧路由仍在服务。 */
    @EventListener
    void onRefresh(RefreshRoutesResultEvent event) {
        if (event.isSuccess()) {
            refresh();
        }
    }

    /** 只保留最新一次读取，限制异步等待时间和去重后的数量，不阻塞网关线程。 */
    private synchronized void refresh() {
        long version = ++generation;
        refresh.update(Flux.defer(routes::getRoutes)
            .<Binding>handle((route, sink) -> {
                var binding = binding(route);
                if (binding != null) {
                    sink.next(binding);
                }
            })
            .distinct().take(DependencyRegistry.LIMIT + 1L).collectList().timeout(ROUTE_TIMEOUT)
            .subscribe(items -> replace(version, items), ignored -> {
                // 读取失败时不以空集合替换当前关系，也不记录可能包含 URI 的异常。
            }));
    }

    /** 未变化的目标保留计数和对象身份，移除再添加的同名目标获得新身份。 */
    private synchronized void replace(long version, List<Binding> items) {
        if (generation != version) {
            return;
        }
        if (items.size() > DependencyRegistry.LIMIT) {
            registry.markTruncated();
            items = items.subList(0, DependencyRegistry.LIMIT);
        }
        var next = Set.copyOf(items);
        for (var previous : active.keySet()) {
            if (!next.contains(previous)) {
                active.remove(previous);
                registry.remove(KIND, previous.alias(), previous.service());
            }
        }
        for (var binding : items) {
            registry.declare(KIND, binding.alias(), binding.service(), "CONFIGURED");
            active.putIfAbsent(binding, binding);
        }
    }

    /** 释放仍在读取的订阅，并使已排队的旧回调失效。 */
    @Override
    public synchronized void destroy() {
        generation++;
        refresh.dispose();
    }

    /** 在鉴权和 URI 合并之后、负载均衡改写逻辑主机之前核对目标，避免把本地拒绝归给下游。 */
    @Override
    public int getOrder() {
        return ReactiveLoadBalancerClientFilter.LOAD_BALANCER_CLIENT_FILTER_ORDER - 1;
    }

    /**
     * 每次订阅代表一次转发尝试，保留错误与取消向原链路传播。
     *
     * @param exchange 当前路由交换
     * @param chain 后续过滤器和传输
     * @return 保持原始完成信号的响应
     */
    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        var binding = resolve(exchange);
        if (binding == null) {
            return chain.filter(exchange);
        }
        return Mono.defer(() -> {
            long start = System.nanoTime();
            return Mono.defer(() -> chain.filter(exchange))
                .doFinally(signal -> record(exchange, binding, start, signal));
        });
    }

    /** 只接受与当前生效路由一致的负载均衡请求，不从客户端请求头、路径或参数推断目标。 */
    private Binding resolve(ServerWebExchange exchange) {
        Route route = exchange.getAttribute(ServerWebExchangeUtils.GATEWAY_ROUTE_ATTR);
        URI request = exchange.getAttribute(ServerWebExchangeUtils.GATEWAY_REQUEST_URL_ATTR);
        String prefix = exchange.getAttribute(ServerWebExchangeUtils.GATEWAY_SCHEME_PREFIX_ATTR);
        if (route == null || request == null || ServerWebExchangeUtils.isAlreadyRouted(exchange)
            || !(LB.equals(request.getScheme()) || LB.equals(prefix))) {
            return null;
        }
        var binding = binding(route);
        return binding != null && binding.service().equalsIgnoreCase(request.getHost()) ? active.get(binding) : null;
    }

    /** 同时识别 lb://service 与 lb:ws://service 等写法。直连地址和无法核对的服务一律跳过。 */
    private Binding binding(Route route) {
        var uri = route.getUri();
        if (!LB.equals(uri.getScheme()) || !DependencyRegistry.validName(route.getId()) || uri.getRawFragment() != null) {
            return null;
        }
        if (uri.isOpaque()) {
            try {
                uri = URI.create(uri.getRawSchemeSpecificPart());
            } catch (IllegalArgumentException ignored) {
                return null;
            }
            if (uri.getScheme() == null || !SCHEMES.contains(uri.getScheme())) {
                return null;
            }
        }
        return uri.getRawUserInfo() == null && DependencyRegistry.validName(uri.getHost())
            ? new Binding(route.getId(), uri.getHost()) : null;
    }

    /** 只记一次终态。按关系与移除操作互斥，避免旧响应复活已删除或重新绑定的关系。 */
    private void record(ServerWebExchange exchange, Binding binding, long start, SignalType signal) {
        try {
            if (signal == SignalType.ON_COMPLETE && !ServerWebExchangeUtils.isAlreadyRouted(exchange)) {
                return;
            }
            var status = exchange.getResponse().getStatusCode();
            boolean failed = signal != SignalType.ON_COMPLETE || status != null && status.isError();
            active.computeIfPresent(binding, (key, current) -> {
                if (current == binding) {
                    registry.record(KIND, binding.alias(), binding.service(), System.nanoTime() - start, failed);
                }
                return current;
            });
        } catch (RuntimeException ignored) {
            // 监控失败不能覆盖原始传输结果。
        }
    }

    /**
     * 只保存路由别名和逻辑服务名。
     *
     * @since 6.1.0
     */
    private record Binding(String alias, String service) {
    }
}
