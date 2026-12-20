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

import com.sun.net.httpserver.HttpServer;
import feign.AsyncClient;
import feign.Client;
import feign.FeignException;
import feign.Request;
import feign.RequestTemplate;
import feign.Response;
import feign.Retryer;
import feign.Target;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.runner.ReactiveWebApplicationContextRunner;
import org.springframework.cloud.gateway.event.RefreshRoutesEvent;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.RouteToRequestUrlFilter;
import org.springframework.cloud.gateway.route.CachingRouteLocator;
import org.springframework.cloud.gateway.route.Route;
import org.springframework.cloud.gateway.route.RouteLocator;
import org.springframework.cloud.gateway.support.ServerWebExchangeUtils;
import org.springframework.cloud.openfeign.EnableFeignClients;
import org.springframework.cloud.openfeign.FeignAutoConfiguration;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 通过真实 Feign 代理、回环 HTTP 和 Gateway 的生效路由缓存验证依赖声明及调用计量。
 *
 * @author Macula
 * @since 6.1.0
 */
class HttpDependencyIT {

    private static final String[] MANAGEMENT = {
        "macula.security.management.enabled=true", "management.server.port=9100",
        "management.endpoints.web.exposure.include=dependencies"
    };

    /**
     * 由本地传输替代注册中心。保留客户端重试、异常译码和响应读取，按传输尝试计数。
     *
     * @throws IOException 回环服务无法启动
     */
    @Test
    void observesOnlyDeclaredLogicalFeignTargetsAndKeepsRetryPolicy() throws IOException {
        var received = new AtomicInteger();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/stock/", exchange -> {
            try (exchange) {
                received.incrementAndGet();
                byte[] body = "ok".getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "text/plain");
                exchange.sendResponseHeaders(exchange.getRequestURI().getPath().endsWith("/bad") ? 500 : 200, body.length);
                exchange.getResponseBody().write(body);
            }
        });
        server.start();
        try {
            var retry = new AtomicBoolean(true);
            var transport = new Client.Default(null, null);
            feignContext().withBean(Retryer.class, () -> new Retryer.Default(1, 1, 2))
                .withBean(Client.class, () -> (request, options) -> {
                    if (retry.getAndSet(false)) {
                        throw new IOException("transient");
                    }
                    String url = "http://127.0.0.1:" + server.getAddress().getPort() + URI.create(request.url()).getRawPath();
                    return transport.execute(Request.create(request.httpMethod(), url, request.headers(),
                        request.body(), request.charset(), request.requestTemplate()), options);
                }).run(context -> {
                    var registry = context.getBean(DependencyRegistry.class);
                    assertThat(registry.snapshot().entries()).singleElement().satisfies(entry -> {
                        assertThat(entry.kind()).isEqualTo("FEIGN");
                        assertThat(entry.alias()).isEqualTo("stockReader");
                        assertThat(entry.target()).isEqualTo("inventory");
                        assertThat(entry.source()).isEqualTo("DECLARED");
                        assertThat(entry.calls()).isZero();
                    });
                    var client = context.getBean(StockClient.class);
                    assertThat(client.lookup("private-sku")).isEqualTo("ok");
                    assertThatThrownBy(() -> client.lookup("bad")).isInstanceOf(FeignException.InternalServerError.class);
                    // 同一接口允许动态替换主机，不能给原声明的服务虚增调用。
                    assertThat(client.redirect(URI.create("http://unrelated"), "private-sku")).isEqualTo("ok");
                    assertThat(received).hasValue(3);
                    assertThat(registry.snapshot().entries()).singleElement().satisfies(entry -> {
                        assertThat(entry.source()).isEqualTo("OBSERVED");
                        assertThat(entry.calls()).isEqualTo(3);
                        assertThat(entry.failures()).isEqualTo(2);
                        assertThat(entry.totalNanos()).isPositive();
                        assertThat(entry.toString()).doesNotContain("lookup", "private-sku", "stock/", "http", "127.0.0.1");
                    });
                });
        } finally {
            server.stop(0);
        }
    }

    /** 延迟声明不应主动创建代理。异步取消必须作用于原 future，且只计一次失败。 */
    @Test
    void preservesLazyClientsAndAsyncCancellation() {
        feignContext().withPropertyValues("spring.cloud.openfeign.lazy-attributes-resolution=true").run(context -> {
            assertThat(context.getBeanFactory().containsSingleton(StockClient.class.getName())).isFalse();
            var registry = context.getBean(DependencyRegistry.class);
            var collector = context.getBean(FeignDependencyCollector.class);
            var pending = new CompletableFuture<Response>();
            AsyncClient<Object> transport = (request, options, requestContext) -> pending;
            var template = new RequestTemplate().feignTarget(new Target.HardCodedTarget<>(
                StockClient.class, "inventory", "http://inventory"));
            var request = Request.create(Request.HttpMethod.GET, "http://inventory/stock/42?token=private",
                Map.of(), null, null, template);
            var result = collector.enrich(transport).execute(request, new Request.Options(), Optional.empty());
            assertThat(result).isSameAs(pending);
            assertThat(registry.snapshot().entries()).singleElement().satisfies(entry -> assertThat(entry.calls()).isZero());
            assertThat(result.cancel(true)).isTrue();
            assertThat(registry.snapshot().entries()).singleElement().satisfies(entry -> {
                assertThat(entry.calls()).isOne();
                assertThat(entry.failures()).isOne();
                assertThat(entry.toString()).doesNotContain("private", "token");
            });
        });
    }

    /** 注册三类客户端。固定 URL 和配置覆盖的地址都不能按客户端名称推断服务关系。 */
    private ApplicationContextRunner feignContext() {
        return new ApplicationContextRunner().withConfiguration(
                AutoConfigurations.of(FeignAutoConfiguration.class, DependencyAutoConfiguration.class))
            .withPropertyValues(MANAGEMENT)
            .withPropertyValues("inventory.name=inventory", "spring.cloud.openfeign.client.config.payment.url=https://external.test")
            .withBean("managementSecurityFilterChain", Object.class, Object::new)
            .withUserConfiguration(Clients.class);
    }

    /** 只读取生效的负载均衡路由。成功、HTTP 失败、异常和取消各算一次，刷新后迟到的响应不能复活旧关系。 */
    @Test
    void followsAppliedGatewayRoutesAndCountsEachTerminalSignalOnce() {
        var route = route("stock", "lb://inventory");
        var routes = new AtomicReference<>(Flux.just(route, route("external", "https://sensitive.test/stock?token=secret"),
            route("unsafe/id", "lb://ignored"), route("credentials", "lb://user:private@ignored")));
        var locator = new CachingRouteLocator(routes::get);
        new ReactiveWebApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(DependencyAutoConfiguration.class))
            .withPropertyValues(MANAGEMENT)
            .withBean("managementSecurityFilterChain", Object.class, Object::new)
            .withBean(RouteLocator.class, () -> locator)
            .run(context -> {
                context.publishEvent(new RefreshRoutesEvent(locator));
                var registry = context.getBean(DependencyRegistry.class);
                var collector = context.getBean(GatewayDependencyCollector.class);
                assertThat(registry.snapshot().entries()).singleElement().satisfies(entry -> {
                    assertThat(entry.kind()).isEqualTo("GATEWAY");
                    assertThat(entry.alias()).isEqualTo("stock");
                    assertThat(entry.target()).isEqualTo("inventory");
                    assertThat(entry.source()).isEqualTo("CONFIGURED");
                    assertThat(entry.calls()).isZero();
                });
                forward(collector, route, exchange -> Mono.empty()).block();
                forward(collector, route, exchange -> {
                    exchange.getResponse().setStatusCode(HttpStatus.SERVICE_UNAVAILABLE);
                    return Mono.empty();
                }).block();
                var failure = new IllegalStateException("transport");
                assertThatThrownBy(() -> forward(collector, route, exchange -> Mono.error(failure)).block()).isSameAs(failure);
                var cancelled = new AtomicBoolean();
                forward(collector, route, exchange -> Mono.<Void>never().doOnCancel(() -> cancelled.set(true))).subscribe().dispose();
                assertThat(cancelled).isTrue();
                var pending = forward(collector, route, exchange -> Mono.never()).subscribe();
                routes.set(Flux.just(route("stock", "lb://warehouse")));
                assertThat(registry.snapshot().entries()).singleElement().satisfies(entry -> {
                    assertThat(entry.source()).isEqualTo("OBSERVED");
                    assertThat(entry.calls()).isEqualTo(4);
                    assertThat(entry.failures()).isEqualTo(3);
                    assertThat(entry.totalNanos()).isPositive();
                    assertThat(entry.toString()).doesNotContain("token", "private", "sku", "http");
                });
                context.publishEvent(new RefreshRoutesEvent(locator));
                pending.dispose();
                assertThat(registry.snapshot().entries()).singleElement().satisfies(entry -> {
                    assertThat(entry.target()).isEqualTo("warehouse");
                    assertThat(entry.calls()).isZero();
                });
                routes.set(Flux.empty());
                context.publishEvent(new RefreshRoutesEvent(locator));
                assertThat(registry.snapshot().entries()).isEmpty();
            });
    }

    /** 使用 Gateway 的标准 URI 合并逻辑，并在模拟转发时设置已转发标记。 */
    private Mono<Void> forward(GatewayDependencyCollector collector, Route route, GatewayFilterChain transport) {
        var exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/stock/sku?token=private"));
        exchange.getAttributes().put(ServerWebExchangeUtils.GATEWAY_ROUTE_ATTR, route);
        return new RouteToRequestUrlFilter().filter(exchange, resolved -> collector.filter(resolved, request -> {
            ServerWebExchangeUtils.setAlreadyRouted(request);
            return transport.filter(request);
        }));
    }

    /** 构造已经编译的路由，避免把草稿中的 URL 当成真实的服务调用。 */
    private Route route(String id, String uri) {
        return Route.async().id(id).uri(uri).predicate(exchange -> true).build();
    }

    /**
     * 通过注册器生成真实的 Feign 工厂定义。
     *
     * @since 6.1.0
     */
    @Configuration(proxyBeanMethods = false)
    @EnableFeignClients(clients = {StockClient.class, ExternalClient.class, PaymentClient.class})
    static class Clients {
    }

    /**
     * 使用独立别名的内部库存客户端。
     *
     * @since 6.1.0
     */
    @FeignClient(name = "${inventory.name}", contextId = "stockReader")
    interface StockClient {
        /** 以固定逻辑目标查询库存。 */
        @GetMapping("/stock/{sku}")
        String lookup(@PathVariable("sku") String sku);

        /** 验证 URI 参数可以使单次调用改变目标。 */
        @GetMapping("/stock/{sku}")
        String redirect(URI destination, @PathVariable("sku") String sku);
    }

    /**
     * 注解直接指定外部地址的客户端。
     *
     * @since 6.1.0
     */
    @FeignClient(name = "external", url = "https://external.test")
    interface ExternalClient {
    }

    /**
     * 通过配置改为直连的客户端。
     *
     * @since 6.1.0
     */
    @FeignClient(name = "payment")
    interface PaymentClient {
    }
}
