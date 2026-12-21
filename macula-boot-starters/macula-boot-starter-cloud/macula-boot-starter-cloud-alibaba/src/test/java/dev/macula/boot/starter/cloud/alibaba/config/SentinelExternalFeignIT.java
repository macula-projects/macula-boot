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


import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.alibaba.csp.sentinel.slots.block.degrade.DegradeRule;
import com.alibaba.csp.sentinel.slots.block.degrade.DegradeRuleManager;
import com.alibaba.csp.sentinel.slots.block.flow.FlowRule;
import com.alibaba.csp.sentinel.slots.block.flow.FlowRuleManager;
import com.alibaba.csp.sentinel.slots.clusterbuilder.ClusterBuilderSlot;
import com.sun.net.httpserver.HttpServer;
import dev.macula.boot.starter.cloud.alibaba.sentinel.SentinelExternalFeignAdapter;
import dev.macula.boot.starter.cloud.alibaba.sentinel.SentinelMockContract;
import dev.macula.boot.starter.cloud.alibaba.sentinel.SentinelMockDocument;
import dev.macula.boot.starter.cloud.alibaba.sentinel.SentinelResourceProofProvider;
import dev.macula.boot.starter.cloud.alibaba.sentinel.SentinelSnapshotEndpoint;
import dev.macula.boot.starter.feign.config.ExternalFeignConfiguration;
import dev.macula.boot.starter.feign.external.ExternalFeignClient;
import dev.macula.boot.starter.feign.external.ExternalFeignException;
import dev.macula.boot.starter.feign.external.ExternalOperation;
import feign.RequestInterceptor;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import okhttp3.OkHttpClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.cloud.openfeign.EnableFeignClients;
import org.springframework.cloud.openfeign.FeignBuilderCustomizer;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.core.env.Environment;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 在同一上下文中对照内部和外部 Feign，真实验证回环传输、头隔离和单次故障计数。
 *
 * @author Rain
 * @since 6.1.0
 */
@ExtendWith(OutputCaptureExtension.class)
class SentinelExternalFeignIT {
    private static final String RESOURCE = "http.fixture.token";

    /** 内部声明、带参数读与敏感写请求都不能仅凭固定资源名领取模拟结果。 */
    @Test
    void rejectsUntrustedOperations() throws Exception {
        var fields = Map.of("available", new SentinelMockDocument.Field("boolean", null, null, null));
        for (var method : List.of(Internal.class.getMethod("call"), Supplier.class.getMethod("get", String.class),
            Supplier.class.getMethod("token", String.class, Map.class))) {
            assertThatThrownBy(() -> SentinelMockContract.feign(method, "v1", fields, node -> "mock"))
                .isInstanceOf(IllegalArgumentException.class);
        }
    }

    /** 真实熔断先交给业务处理，只有未被消费的拒绝才使用静态返回值，半开探测仍访问对端。 */
    @Test
    void letsBusinessHandleDegradeBeforeJson() throws Exception {
        var requests = new AtomicInteger();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var original = DegradeRuleManager.getRules();
        var flow = FlowRuleManager.getRules();
        var posts = new AtomicInteger();
        server.createContext("/orders/search", exchange -> {
            try (exchange) {
                posts.incrementAndGet();
                exchange.sendResponseHeaders(503, -1);
            }
        });
        server.createContext("/users", exchange -> {
            try (exchange) {
                byte[] body = "{\"code\":1}".getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(requests.incrementAndGet() <= 2 ? 503 : 200, body.length);
                exchange.getResponseBody().write(body);
            }
        });
        server.start();
        try (var app = new SpringApplicationBuilder(Application.class).web(WebApplicationType.NONE)
                .properties("spring.application.name=mock-feign-it", "spring.main.banner-mode=off",
                    "spring.cloud.nacos.config.enabled=false", "spring.cloud.nacos.discovery.enabled=false",
                    "fixture.port=" + server.getAddress().getPort(), "spring.cloud.sentinel.enabled=true").run()) {
            var api = app.getBean(QueryClient.class);
            var proof = app.getBean(SentinelResourceProofProvider.class);
            assertThat(proof.supports(QueryClient.class, "http.fixture.users")).isTrue();
            assertThat(requests).hasValue(0);
            // 关闭测试上下文的后台轮询，通过同一个注册表装入隔离文档。
            ((AutoCloseable) app.getBean("sentinelMockSubscription")).close();
            Object registry = app.getBean("sentinelMockRegistry");
            var rules = """
                [{"resource":"http.fixture.users","grade":2,"count":1,"minRequestAmount":1,"statIntervalMs":10000,"timeWindow":1},
                 {"resource":"http.fixture.orders","grade":2,"count":1,"minRequestAmount":1,"statIntervalMs":10000,"timeWindow":5}]
                """;
            var json = new ObjectMapper();
            DegradeRuleManager.loadRules(List.of(json.readValue(rules, DegradeRule[].class)));
            String document = """
                [{"resource":"http.fixture.users","version":"v1","format":"json","degradeDigest":"%s",
                "response":{"code":0,"data":{"items":[{"name":"研发"}]},"auth_org_scopes":{"authed_dept":[42]}}},
                 {"resource":"http.fixture.orders","version":"query-post-v1","format":"json","degradeDigest":"%1$s",
                  "response":{"errcode":0,"result":{"list":[],"has_more":false}}}]
                """.formatted(SentinelSnapshotEndpoint.ruleDigest("degrade", rules));
            ReflectionTestUtils.invokeMethod(registry, "install", "a".repeat(64), document);
            java.util.function.Supplier<JsonNode> invoke = () -> api.users("Bearer fixture", 1);
            java.util.function.Supplier<JsonNode> fallback = () -> SentinelExternalFeignAdapter.withJsonFallback("fixture.users", invoke);
            FlowRuleManager.loadRules(List.of(new FlowRule("http.fixture.users").setCount(0)));
            assertThatThrownBy(fallback::get).isInstanceOf(ExternalFeignException.class).hasMessage("REJECTED");
            assertThat(requests).hasValue(0);
            FlowRuleManager.loadRules(List.of());
            for (int i = 0; i < 2; i++) {
                assertThatThrownBy(fallback::get).isInstanceOf(ExternalFeignException.Status.class);
            }
            assertThatThrownBy(invoke::get).isInstanceOf(ExternalFeignException.class).hasMessage("REJECTED");
            assertThatThrownBy(() -> SentinelExternalFeignAdapter.withJsonFallback("fixture.other", invoke)).hasMessage("REJECTED");
            assertThat(SentinelExternalFeignAdapter.withJsonFallback("fixture.users", () -> {
                try {
                    return invoke.get();
                } catch (ExternalFeignException handled) {
                    return null;
                }
            })).isNull();
            assertThatThrownBy(() -> SentinelExternalFeignAdapter.withJsonFallback("fixture.users", () -> {
                try {
                    return invoke.get();
                } catch (ExternalFeignException handled) {
                    throw new IllegalStateException("business");
                }
            })).isInstanceOf(IllegalStateException.class).hasMessage("business");
            JsonNode own = json.readTree("{\"code\":42}");
            assertThat(SentinelExternalFeignAdapter.withJsonFallback("fixture.users", () -> {
                try {
                    return invoke.get();
                } catch (ExternalFeignException handled) {
                    return own;
                }
            })).isSameAs(own);
            assertThatThrownBy(() -> SentinelExternalFeignAdapter.withJsonFallback("fixture.users", () -> {
                throw new ExternalFeignException(ExternalFeignException.Reason.TIMEOUT);
            })).hasMessage("TIMEOUT");
            var response = fallback.get();
            assertThat(SentinelMockContract.isMock(response)).isTrue();
            assertThat(response).isEqualTo(json.readTree(document).at("/0/response"));
            assertThat(response.at("/auth_org_scopes/authed_dept/0").intValue()).isEqualTo(42);
            Map<?, ?> snapshot = ReflectionTestUtils.invokeMethod(registry, "snapshot");
            assertThat(snapshot.get("hits")).isEqualTo(Map.of("http.fixture.users", "1", "http.fixture.orders", "0"));
            ReflectionTestUtils.invokeMethod(registry, "invalidate");
            assertThatThrownBy(fallback::get).hasMessage("REJECTED");
            assertThat(requests).hasValue(2);
            ReflectionTestUtils.invokeMethod(registry, "install", "a".repeat(64), document);
            Thread.sleep(1150);
            assertThat(fallback.get().path("code").asInt()).isOne();
            assertThat(requests).hasValue(3);
            // GET 沿用 v1。同一文件中的只读 POST 必须保持真实失败，打开后才返回管理员填写的 JSON。
            java.util.function.Supplier<JsonNode> search = () -> SentinelExternalFeignAdapter.withJsonFallback("fixture.orders",
                () -> api.orders(Map.of("cursor", 0)));
            for (int i = 0; i < 2; i++) {
                assertThatThrownBy(search::get).isInstanceOf(ExternalFeignException.Status.class);
            }
            var result = search.get();
            assertThat(SentinelMockContract.isMock(result)).isTrue();
            assertThat(result.at("/result/has_more").asBoolean(true)).isFalse();
            assertThat(posts).hasValue(2);
        } finally {
            DegradeRuleManager.loadRules(original);
            FlowRuleManager.loadRules(flow);
            server.stop(0);
        }
    }

    /** 读取真实快照中该次外部 Feign 调用的计数，不按传输层标签推断调用次数。 */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> outbound(SentinelSnapshotEndpoint endpoint, String name) {
        var rows = (List<Map<String, Object>>) endpoint.snapshot().get("resources");
        return rows.stream().filter(row -> name.equals(row.get("name"))).findFirst().orElseThrow();
    }

    /** 两种开关下都不得泄漏授权码或重发请求，只有启用时采集。QPS 归零后仍可核对累计次数。 */
    @Test
    void isolatesRequestsAndCountsOnlyTheOriginalOperation(CapturedOutput output) throws Exception {
        var requests = new CopyOnWriteArrayList<String>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var saved = FlowRuleManager.getRules();
        server.createContext("/", exchange -> {
            try (exchange) {
                var headers = exchange.getRequestHeaders();
                String path = exchange.getRequestURI().getPath();
                requests.add(path + "|" + headers.getFirst("Authorization") + "|" + headers.getFirst("X-Gray")
                    + "|" + new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                byte[] body = "fixture-response-secret".getBytes(StandardCharsets.UTF_8);
                int status = Integer.parseInt(path.substring(1));
                exchange.getResponseHeaders().add("Content-Type", "text/plain");
                exchange.getResponseHeaders().add("Retry-After", "0");
                exchange.getResponseHeaders().add("Location", "/200");
                exchange.sendResponseHeaders(status, body.length);
                exchange.getResponseBody().write(body);
            }
        });
        server.start();
        try {
            for (boolean enabled : List.of(false, true)) {
                int port = server.getAddress().getPort();
                try (var app = new SpringApplicationBuilder(Application.class).web(WebApplicationType.NONE)
                    .properties("spring.application.name=external-feign-it", "spring.main.banner-mode=off",
                        "spring.cloud.nacos.config.enabled=false", "spring.cloud.nacos.discovery.enabled=false",
                        "spring.cloud.discovery.client.simple.instances.inventory[0].uri=http://127.0.0.1:" + port,
                        "logging.level.org.springframework.cloud.openfeign.support.SpringEncoder=DEBUG",
                        "fixture.port=" + port, "spring.cloud.sentinel.enabled=" + enabled).run();
                     var endpoint = new SentinelSnapshotEndpoint(app.getEnvironment(), false, false)) {
                    requests.clear();
                    assertThat(app.getBean(Internal.class).call()).isEqualTo("fixture-response-secret");
                    var api = app.getBean(Supplier.class);
                    var payload = new Credentials("fixture-dto-secret");
                    assertThat(api.dto(payload)).isEqualTo("fixture-response-secret");
                    assertThat(api.batch(List.of(payload))).isEqualTo("fixture-response-secret");
                    for (var failure : List.of(catchThrowable(() -> api.get("fixture-query-secret")),
                        catchThrowable(() -> api.token("Bearer fixture-token-secret", Map.of("code", "fixture-code-secret"))),
                        catchThrowable(api::redirect), catchThrowable(api::timeout), catchThrowable(api::invalid))) {
                        assertThat(failure).isInstanceOf(ExternalFeignException.Status.class).hasNoCause()
                            .hasMessage("HTTP").hasNoSuppressedExceptions();
                    }
                    assertThat(requests).containsExactly("/200|Bearer internal|gray|",
                        "/200|null|null|{\"password\":\"fixture-dto-secret\"}",
                        "/200|null|null|[{\"password\":\"fixture-dto-secret\"}]", "/503|null|null|",
                        "/503|Bearer fixture-token-secret|null|{\"code\":\"fixture-code-secret\"}", "/302|null|null|",
                        "/408|null|null|", "/400|null|null|");
                    String tags = app.getBean(SimpleMeterRegistry.class).getMeters().stream()
                        .map(meter -> meter.getId().getTags()).toList().toString();
                    assertThat(tags).doesNotContain("supplier.invalid", "fixture-query-secret", "fixture-code-secret",
                        "fixture-token-secret", "fixture-response-secret");
                    var node = ClusterBuilderSlot.getClusterNode(RESOURCE);
                    if (enabled) {
                        assertThat(node.totalException()).isEqualTo(1);
                        assertThat(ClusterBuilderSlot.getClusterNode("http.fixture.read").totalException()).isEqualTo(1);
                        assertThat(ClusterBuilderSlot.getClusterNode("http.fixture.invalid").totalException()).isZero();
                        FlowRuleManager.loadRules(List.of(new FlowRule(RESOURCE).setCount(0)));
                        var failure = catchThrowable(() -> api.token("Bearer fixture-token-secret", Map.of("code", "fixture-code-secret")));
                        assertThat(failure).isInstanceOf(ExternalFeignException.class).hasMessage("REJECTED");
                        assertThat(requests).hasSize(8);
                        // 等上一秒窗口过期后再进入治理页面。一次成功、一次异常和一次拦截都不能重复计数。
                        Thread.sleep(1200);
                        var success = outbound(endpoint, "http.fixture.dto");
                        assertThat(success.get("passQps")).isEqualTo(0.0);
                        var json = new ObjectMapper();
                        var calls = json.valueToTree(success.get("calls"));
                        assertThat(calls.path("successCount").asString()).isEqualTo("1");
                        assertThat(calls.path("exceptionCount").asString()).isEqualTo("0");
                        assertThat(calls.path("lastCompletedAt").asLong()).isPositive();
                        assertThat(calls.path("lastDurationMs").asLong()).isNotNegative();
                        var failed = json.valueToTree(outbound(endpoint, RESOURCE).get("calls"));
                        assertThat(failed.path("exceptionCount").asString()).isEqualTo("1");
                        assertThat(failed.path("successCount").asString()).isEqualTo("0");
                        assertThat(outbound(endpoint, "http.fixture.dto").get("calls")).isEqualTo(success.get("calls"));
                    } else {
                        assertThat(node).isNull();
                    }
                    assertThat(ClusterBuilderSlot.getClusterNodeMap().keySet().toString())
                        .doesNotContain("supplier.invalid", "fixture-query-secret", "fixture-token-secret");
                }
            }
            assertThat(output.getAll()).doesNotContain("fixture-query-secret", "fixture-token-secret",
                "fixture-code-secret", "fixture-response-secret", "fixture-dto-secret");
        } finally {
            FlowRuleManager.loadRules(saved);
            server.stop(0);
        }
    }

    /**
     * 自动生成的 toString 包含字段值，调试日志不应调用它。
     *
     * @since 6.1.0
     */
    record Credentials(String password) {
    }

    /**
     * 模拟父容器的内部身份和灰度定制。
     *
     * @since 6.1.0
     */
    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    @EnableFeignClients(clients = {Internal.class, Supplier.class, QueryClient.class})
    static class Application {
        /** 只声明分页读取，其他方法保持原拒绝语义。 */
        @Bean
        SentinelMockContract.JsonQueries jsonRead() {
            return SentinelMockContract.jsonQueries(QueryClient.class);
        }

        /** 检查同一应用的实际指标标签。 */
        @Bean
        SimpleMeterRegistry registry() {
            return new SimpleMeterRegistry();
        }

        /** 内部认证拦截器只允许发送到内部服务。 */
        @Bean
        RequestInterceptor internal() {
            return template -> template.header("Authorization", "Bearer internal");
        }

        /** 父级定制器不得污染外部调用。 */
        @Bean
        FeignBuilderCustomizer gray() {
            return builder -> builder.requestInterceptor(template -> template.header("X-Gray", "gray"));
        }
    }

    /**
     * 仅在测试专用子上下文中改写传输目的地。
     *
     * @since 6.1.0
     */
    static class Loopback {
        /** 在生产目标校验完成后将 HTTP 请求交给本机。 */
        @Bean
        @Primary
        ExternalFeignClient loopbackClient(Environment environment) {
            int port = environment.getRequiredProperty("fixture.port", Integer.class);
            var client = new OkHttpClient.Builder().addInterceptor(chain -> {
                var target = chain.request().url().newBuilder().scheme("http").host("127.0.0.1").port(port).build();
                return chain.proceed(chain.request().newBuilder().url(target).build());
            }).build();
            return new ExternalFeignClient(client, (operation, body) -> "");
        }
    }

    /**
     * 走服务发现的内部对照组。
     *
     * @since 6.1.0
     */
    @FeignClient(name = "inventory")
    interface Internal {
        /** 内部请求使用原有拦截器。 */
        @GetMapping("/200")
        String call();
    }

    /**
     * 外部测试站点，厂商头必须显式传递。
     *
     * @since 6.1.0
     */
    @FeignClient(name = "fixture-query", url = "https://supplier.invalid",
        configuration = {Loopback.class, ExternalFeignConfiguration.class})
    interface QueryClient {
        /** 外部分页查询，头和参数不进入静态响应。 */
        @GetMapping("/users")
        @ExternalOperation("fixture.users")
        JsonNode users(@RequestHeader("Authorization") String authorization, @RequestParam("size") int size);

        /** 以静态查询路径承载只读 POST。 */
        @PostMapping(value = "/orders/search", consumes = "application/json")
        @ExternalOperation("fixture.orders")
        JsonNode orders(@RequestBody Map<String, ?> filter);
    }

    /**
     * 普通第三方操作不加入查询组。
     *
     * @since 6.1.0
     */
    @FeignClient(name = "fixture-supplier", url = "https://supplier.invalid",
        configuration = {Loopback.class, ExternalFeignConfiguration.class})
    interface Supplier {
        /** 验证 JSON 对象保留实际正文。 */
        @PostMapping(value = "/200", consumes = "application/json")
        @ExternalOperation("fixture.dto")
        String dto(@RequestBody Credentials payload);

        /** 集合不能通过元素的 toString 暴露请求字段。 */
        @PostMapping(value = "/200", consumes = "application/json")
        @ExternalOperation("fixture.batch")
        String batch(@RequestBody List<Credentials> payload);

        /** 5xx 响应正文超限时仍按原状态计数，不重发。 */
        @GetMapping("/503")
        @ExternalOperation(value = "fixture.read", maxBytes = 3)
        String get(@RequestParam("secret") String secret);

        /** 验证授权码 POST 的重试抑制。 */
        @PostMapping(value = "/503", consumes = "application/json")
        @ExternalOperation("fixture.token")
        String token(@RequestHeader("Authorization") String token, @RequestBody Map<String, ?> body);

        /** 禁止重定向。 */
        @GetMapping("/302")
        @ExternalOperation("fixture.redirect")
        String redirect();

        /** 禁止超时重发。 */
        @GetMapping("/408")
        @ExternalOperation("fixture.timeout")
        String timeout();

        /** 合法业务拒绝即使正文超限也不计为供应商故障。 */
        @GetMapping("/400")
        @ExternalOperation(value = "fixture.invalid", maxBytes = 3)
        String invalid();
    }
}
