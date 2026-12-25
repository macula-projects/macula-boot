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

package dev.macula.boot.starter.cloud.alibaba.config;

import com.alibaba.cloud.sentinel.gateway.scg.SentinelSCGAutoConfiguration;
import com.alibaba.csp.sentinel.adapter.gateway.common.SentinelGatewayConstants;
import com.alibaba.csp.sentinel.adapter.gateway.common.rule.GatewayFlowRule;
import com.alibaba.csp.sentinel.adapter.gateway.common.rule.GatewayParamFlowItem;
import com.alibaba.csp.sentinel.adapter.gateway.common.rule.GatewayRuleManager;
import com.alibaba.csp.sentinel.adapter.gateway.sc.SentinelGatewayFilter;
import com.alibaba.csp.sentinel.adapter.gateway.sc.callback.BlockRequestHandler;
import com.alibaba.csp.sentinel.adapter.gateway.sc.callback.GatewayCallbackManager;
import com.alibaba.csp.sentinel.adapter.gateway.sc.callback.RedirectBlockRequestHandler;
import com.alibaba.csp.sentinel.slots.block.flow.FlowException;
import com.sun.net.httpserver.HttpServer;
import dev.macula.boot.result.ApiResultCode;
import dev.macula.boot.result.Result;
import dev.macula.boot.starter.cloud.gateway.config.GatewayAutoConfiguration;
import dev.macula.boot.starter.redis.config.RedissonAutoConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.data.redis.autoconfigure.DataRedisAutoConfiguration;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.runner.ReactiveWebApplicationContextRunner;
import org.springframework.cloud.gateway.config.GlobalCorsProperties;
import org.springframework.cloud.gateway.handler.FilteringWebHandler;
import org.springframework.cloud.gateway.handler.RoutePredicateHandlerMapping;
import org.springframework.cloud.gateway.support.ServerWebExchangeUtils;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerCodecConfigurer;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.web.reactive.function.server.ServerResponse;
import reactor.core.publisher.Flux;
import tools.jackson.databind.json.JsonMapper;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 使用真实 SCG 过滤器和回环下游区分入口流控、应用拒绝和下游状态。
 *
 * @author Macula
 * @since 6.1.0
 */
class SentinelGatewayBlockIT {
    private static final String ROUTE = "private-route";
    private static final String APP_TYPE = "csp.sentinel.app.type";
    private final String appType = System.getProperty(APP_TYPE);
    private final BlockRequestHandler previous = GatewayCallbackManager.getBlockHandler();
    private final Set<GatewayFlowRule> rules = GatewayRuleManager.getRules();
    private final HttpClient client = HttpClient.newHttpClient();

    /** 原生回调、规则和应用类型按进程共享，每次验证都恢复先前值。 */
    @AfterEach
    void restoreGateway() {
        GatewayCallbackManager.setBlockHandler(previous);
        GatewayRuleManager.loadRules(rules);
        if (appType == null) {
            System.clearProperty(APP_TYPE);
        } else {
            System.setProperty(APP_TYPE, appType);
        }
    }

    /** 在不依赖 Redis 的上下文中验证原生 SCG 注册及 Bean 回退。 */
    private static ReactiveWebApplicationContextRunner gateway() {
        return new ReactiveWebApplicationContextRunner().withConfiguration(AutoConfigurations.of(
                SentinelSCGAutoConfiguration.class, SentinelGatewayBlockAutoConfiguration.class))
            .withBean(ServerCodecConfigurer.class, ServerCodecConfigurer::create)
            .withBean(RoutePredicateHandlerMapping.class, () -> new RoutePredicateHandlerMapping(
                new FilteringWebHandler(List.of(), false), Flux::empty, new GlobalCorsProperties(), new MockEnvironment()));
    }

    /** 裁剪依赖、禁用 Sentinel 和显式配置 fallback 时不登记默认回调。 */
    @Test
    void backsOffForDisabledOrCustomGateway() {
        var runner = gateway();
        runner.withPropertyValues("spring.cloud.sentinel.enabled=false").run(ctx ->
            assertThat(ctx).hasNotFailed().doesNotHaveBean(BlockRequestHandler.class));
        runner.withPropertyValues("spring.cloud.sentinel.scg.enabled=false").run(ctx ->
            assertThat(ctx).hasNotFailed().doesNotHaveBean(BlockRequestHandler.class));
        new ReactiveWebApplicationContextRunner().withConfiguration(AutoConfigurations.of(
                SentinelGatewayBlockAutoConfiguration.class))
            .withClassLoader(new FilteredClassLoader(SentinelGatewayFilter.class)).run(ctx ->
                assertThat(ctx).hasNotFailed().doesNotHaveBean(BlockRequestHandler.class));
        runner.withPropertyValues("spring.cloud.sentinel.scg.fallback.mode=redirect",
            "spring.cloud.sentinel.scg.fallback.redirect=/busy").run(ctx -> {
                assertThat(ctx).doesNotHaveBean(BlockRequestHandler.class);
                assertThat(GatewayCallbackManager.getBlockHandler()).isInstanceOf(RedirectBlockRequestHandler.class);
            });
        GatewayCallbackManager.setBlockHandler(previous);
        BlockRequestHandler custom = (exchange, failure) -> ServerResponse.status(418).build();
        runner.withBean(BlockRequestHandler.class, () -> custom).run(ctx -> {
            assertThat(ctx).hasSingleBean(BlockRequestHandler.class);
            assertThat(GatewayCallbackManager.getBlockHandler()).isSameAs(custom);
        });
    }

    /** 使用真实原生回调验证非路由异常与业务包装的出站异常不会转成入口限流。 */
    @Test
    void doesNotMaskOtherFailures() {
        gateway().run(ctx -> {
            var handler = ctx.getBean(BlockRequestHandler.class);
            assertThat(GatewayCallbackManager.getBlockHandler()).isSameAs(handler);
            var exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/other"));
            var rejection = new FlowException("private-origin");
            assertThatThrownBy(() -> handler.handleRequest(exchange, rejection).block()).hasCause(rejection);
            exchange.getAttributes().put(ServerWebExchangeUtils.GATEWAY_ROUTE_ATTR, ROUTE);
            var business = new IllegalStateException(rejection);
            assertThatThrownBy(() -> handler.handleRequest(exchange, business).block()).isSameAs(business);
            assertThat(exchange.getResponse().isCommitted()).isFalse();
        });
    }

    /** 按路由和请求参数触发原生网关流控，拒绝请求不能到达下游或改变管理端口响应。 */
    @Test
    void returnsOneResultOnlyForGatewayRejections() throws Exception {
        var calls = new AtomicInteger();
        var downstream = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        downstream.createContext("/items/", exchange -> {
            try (exchange) {
                calls.incrementAndGet();
                int status = Integer.parseInt(exchange.getRequestURI().getPath().substring("/items/".length()));
                byte[] body = ("downstream-" + status).getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(status, body.length);
                exchange.getResponseBody().write(body);
            }
        });
        downstream.start();
        try (var app = new SpringApplicationBuilder(Probe.class).web(WebApplicationType.REACTIVE).run(
            "--spring.application.name=sentinel-scg-it", "--spring.main.banner-mode=off",
            "--spring.cloud.nacos.config.enabled=false", "--spring.cloud.nacos.discovery.enabled=false",
            "--server.address=127.0.0.1", "--server.port=0",
            "--management.server.address=127.0.0.1", "--management.server.port=0",
            "--spring.cloud.gateway.server.webflux.routes[0].id=" + ROUTE,
            "--spring.cloud.gateway.server.webflux.routes[0].uri=http://127.0.0.1:" + downstream.getAddress().getPort(),
            "--spring.cloud.gateway.server.webflux.routes[0].predicates[0]=Path=/items/**")) {
            int port = app.getEnvironment().getRequiredProperty("local.server.port", Integer.class);
            int management = app.getEnvironment().getRequiredProperty("local.management.port", Integer.class);
            assertThat(management).isNotEqualTo(port);
            assertThat(GatewayCallbackManager.getBlockHandler()).isSameAs(app.getBean(BlockRequestHandler.class));
            for (int status : List.of(200, 403, 429, 503)) {
                var response = get(port, "/items/" + status);
                assertThat(response.statusCode()).isEqualTo(status);
                assertThat(response.body()).isEqualTo("downstream-" + status);
            }
            var parameter = new GatewayParamFlowItem()
                .setParseStrategy(SentinelGatewayConstants.PARAM_PARSE_STRATEGY_URL_PARAM).setFieldName("sku");
            for (var rule : List.of(new GatewayFlowRule(ROUTE).setCount(0),
                new GatewayFlowRule(ROUTE).setCount(0).setParamItem(parameter))) {
                GatewayRuleManager.loadRules(Set.of(rule));
                var response = get(port, "/items/200?sku=private-argument");
                assertThat(response.statusCode()).isEqualTo(429);
                var type = MediaType.parseMediaType(response.headers().firstValue("Content-Type").orElseThrow());
                assertThat(type).isEqualTo(new MediaType(MediaType.APPLICATION_JSON, StandardCharsets.UTF_8));
                assertThat(response.body()).isEqualTo(JsonMapper.shared().writeValueAsString(Result.failed(ApiResultCode.FLOW_LIMITING)));
                assertThat(calls.get()).isEqualTo(4);
            }
            assertThat(get(management, "/actuator/health").statusCode()).isEqualTo(200);
            GatewayRuleManager.loadRules(Set.of());
            assertThat(get(port, "/items/200").statusCode()).isEqualTo(200);
            assertThat(calls.get()).isEqualTo(5);
        } finally {
            downstream.stop(0);
        }
    }

    /** 即使请求接受 HTML，API 入口回调也只返回统一 JSON。 */
    private HttpResponse<String> get(int port, String path) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
            .header("Accept", "text/html, */*").timeout(Duration.ofSeconds(10)).build();
        return client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    /**
     * 在隔离应用中只启动网关路由与原生 Sentinel，业务身份链由独立的 BFF 和 Cloud 测试验证。
     *
     * @since 6.1.0
     */
    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration(exclude = {GatewayAutoConfiguration.class, RedissonAutoConfiguration.class, DataRedisAutoConfiguration.class})
    static class Probe {

        /** 限定可匿名访问的回环验证路径。 */
        @Bean
        SecurityWebFilterChain testChain(ServerHttpSecurity http) {
            return http.authorizeExchange(auth -> auth.pathMatchers("/items/**", "/actuator/health").permitAll()
                .anyExchange().denyAll()).build();
        }
    }
}
