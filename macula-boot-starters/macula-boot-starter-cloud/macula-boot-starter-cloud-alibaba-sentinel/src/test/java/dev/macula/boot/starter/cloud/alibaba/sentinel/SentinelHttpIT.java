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

package dev.macula.boot.starter.cloud.alibaba.sentinel;

import com.alibaba.cloud.sentinel.annotation.SentinelRestTemplate;
import com.alibaba.cloud.sentinel.custom.SentinelBeanPostProcessor;
import com.alibaba.csp.sentinel.slots.block.RuleConstant;
import com.alibaba.csp.sentinel.slots.block.degrade.DegradeRule;
import com.alibaba.csp.sentinel.slots.block.degrade.DegradeRuleManager;
import com.alibaba.csp.sentinel.slots.block.flow.FlowRule;
import com.alibaba.csp.sentinel.slots.block.flow.FlowRuleManager;
import com.alibaba.csp.sentinel.slots.clusterbuilder.ClusterBuilderSlot;
import com.sun.net.httpserver.HttpServer;
import dev.macula.boot.starter.feign.config.ExternalFeignConfiguration;
import dev.macula.boot.starter.feign.external.ExternalFeignClient;
import dev.macula.boot.starter.feign.external.ExternalFeignException;
import okhttp3.OkHttpClient;
import org.apache.hc.client5.http.classic.methods.HttpGet;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.core5.http.io.entity.EntityUtils;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.cloud.openfeign.support.SpringMvcContract;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 以真实回环服务器验证 Spring 两种请求路径。
 *
 * @author Rain
 * @since 6.1.0
 */
class SentinelHttpIT {
    /**
     * 显式选择官方 RestTemplate 集成，不触发远程配置加载。
     *
     * @since 6.1.0
     */
    @Configuration(proxyBeanMethods = false)
    static class ConfigurationUnderTest {
        /** 使用官方注解处理器。 */
        @Bean
        static SentinelBeanPostProcessor processor(ApplicationContext context) {
            return new SentinelBeanPostProcessor(context);
        }

        /** 仅此客户端启用官方保护。 */
        @Bean
        @SentinelRestTemplate
        RestTemplate template() {
            return new RestTemplate();
        }
    }

    /** RestClient 只记录固定操作，服务错误触发熔断后请求不会到达目标。 */
    @Test
    void testsRestTemplateAndRestClient() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var calls = new AtomicInteger();
        server.createContext("/", exchange -> {
            try (exchange) {
                calls.incrementAndGet();
                exchange.sendResponseHeaders(exchange.getRequestURI().getPath().equals("/ok") ? 200 : 500, 1);
                exchange.getResponseBody().write('x');
            }
        });
        server.start();
        String url = "http://127.0.0.1:" + server.getAddress().getPort();
        var saved = DegradeRuleManager.getRules();
        try (var context = new AnnotationConfigApplicationContext(ConfigurationUnderTest.class)) {
            var template = context.getBean(RestTemplate.class);
            assertThat(template.getInterceptors()).hasSize(1);
            assertThat(template.getForObject(url + "/ok", String.class)).isEqualTo("x");
            // 固定无自动重试的传输，使服务器请求数对应逻辑调用次数。
            var client = RestClient.builder().baseUrl(url)
                .requestInterceptor(new SentinelRestClientInterceptor(SentinelOperations.enabled(), "fixture.failure"))
                .requestFactory(new org.springframework.http.client.SimpleClientHttpRequestFactory()).build();
            var rule = new DegradeRule("http.fixture.failure");
            rule.setGrade(RuleConstant.DEGRADE_GRADE_EXCEPTION_COUNT);
            rule.setCount(1);
            rule.setMinRequestAmount(1);
            rule.setTimeWindow(20);
            rule.setStatIntervalMs(10000);
            DegradeRuleManager.loadRules(List.of(rule));
            for (int i = 0; i < 4; i++) {
                assertThatThrownBy(() -> client.get().uri("/bad?token=private").retrieve().body(String.class))
                    .isInstanceOf(RestClientException.class);
            }
            int before = calls.get();
            assertThat(before).isBetween(2, 3);
            assertThatThrownBy(() -> client.get().uri("/ok").retrieve().body(String.class))
                .hasCauseInstanceOf(java.io.IOException.class);
            assertThat(calls).hasValue(before);
            assertThat(ClusterBuilderSlot.getClusterNode("http.fixture.failure").curThreadNum()).isZero();
            assertThat(ClusterBuilderSlot.getClusterNodeMap().keySet()).noneMatch(k -> k.getName().contains("private"));
        } finally {
            DegradeRuleManager.loadRules(saved);
            server.stop(0);
        }
    }

    /** 两个客户端都必须先真实失败。半开时重新访问对端，不能把模拟值当成探测成功。 */
    @Test
    void mocksOnlyRejectedCircuitEntries() throws Exception {
        var requests = new AtomicInteger();
        var status = new AtomicInteger(429);
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/stock", exchange -> {
            try (exchange) {
                requests.incrementAndGet();
                byte[] body = "real".getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "text/plain");
                exchange.sendResponseHeaders(status.get(), body.length);
                exchange.getResponseBody().write(body);
            }
        });
        server.start();
        int port = server.getAddress().getPort();
        var uri = URI.create("http://127.0.0.1:" + port + "/stock");
        var prior = DegradeRuleManager.getRules();
        var priorFlow = FlowRuleManager.getRules();
        var fields = Map.of("available", new SentinelMockDocument.Field("boolean", null, null, null));
        try {
            for (boolean rest : List.of(true, false)) {
                DegradeRuleManager.loadRules(List.of());
                DegradeRuleManager.loadRules(List.of(SentinelMockRegistryTest.rule()));
                var contract = rest ? SentinelMockContract.restClient("fixture.stock", uri, "v1", fields)
                    : SentinelMockContract.feign(SentinelMockRegistryTest.Api.class.getMethod("read"), "v1", fields,
                        node -> node.get("available").asString());
                var registry = new SentinelMockRegistry(List.of(contract));
                registry.install("a".repeat(64), SentinelMockRegistryTest.document(SentinelSnapshotEndpoint.digest(DegradeRuleManager.getRules())));
                var interceptor = new SentinelRestClientInterceptor(SentinelOperations.enabled(), "fixture.stock",
                    new SentinelResourceIntrospector.Adapters(), registry);
                var client = RestClient.builder().requestFactory(new SimpleClientHttpRequestFactory()).requestInterceptor(interceptor).build();
                Supplier<String> request = rest ? () -> client.get().uri(uri).retrieve().body(String.class) : external(port, registry)::read;
                requests.set(0);
                FlowRuleManager.loadRules(List.of(new FlowRule("http.fixture.stock").setCount(0)));
                assertThatThrownBy(request::get).isInstanceOfAny(RestClientException.class, ExternalFeignException.class);
                assertThat(requests).hasValue(0);
                FlowRuleManager.loadRules(List.of());
                status.set(429);
                assertThatThrownBy(request::get).isInstanceOfAny(RestClientException.class, ExternalFeignException.Status.class);
                assertThat(requests).hasValue(1);
                status.set(503);
                for (int i = 0; i < 2; i++) {
                    assertThatThrownBy(request::get).isInstanceOfAny(RestClientException.class, ExternalFeignException.Status.class);
                }
                assertThat(requests).hasValue(3);
                assertThat(request.get()).isEqualTo(rest ? "{\"available\":false}" : "false");
                assertThat(requests).hasValue(3);
                if (rest) {
                    assertThatThrownBy(() -> client.get().uri(uri + "?id=other").retrieve().body(String.class))
                        .isInstanceOf(RestClientException.class);
                    assertThatThrownBy(() -> client.post().uri(uri).retrieve().body(String.class)).isInstanceOf(RestClientException.class);
                }
                assertThat(registry.snapshot().get("hits")).isEqualTo(Map.of("http.fixture.stock", "1"));
                status.set(200);
                Thread.sleep(1150);
                assertThat(request.get()).isEqualTo("real");
                assertThat(request.get()).isEqualTo("real");
                assertThat(requests).hasValue(5);
                assertThat(ClusterBuilderSlot.getClusterNode("http.fixture.stock").curThreadNum()).isZero();
            }
        } finally {
            DegradeRuleManager.loadRules(prior);
            FlowRuleManager.loadRules(priorFlow);
            server.stop(0);
        }
    }

    /** 先让外部客户端核验固定 HTTPS 站点，再将底层传输指向测试回环服务器。 */
    private SentinelMockRegistryTest.Api external(int port, SentinelMockRegistry registry) {
        var transport = new OkHttpClient.Builder().addInterceptor(chain -> {
            var url = chain.request().url().newBuilder().scheme("http").host("127.0.0.1").port(port).build();
            return chain.proceed(chain.request().newBuilder().url(url).build());
        }).build();
        var beans = new DefaultListableBeanFactory();
        beans.registerSingleton("protection", new SentinelExternalFeignAdapter(SentinelOperations.enabled(), registry));
        var builder = new ExternalFeignConfiguration().externalFeignBuilder(new ExternalFeignClient(transport, (key, response) -> ""),
            beans.getBeanProvider(ExternalFeignConfiguration.Protection.class));
        return builder.contract(new SpringMvcContract()).target(SentinelMockRegistryTest.Api.class, "https://fixture.invalid");
    }

    /** 从同一回环地址发起不同客户端调用，按实际适配层区分资源，不能依赖目标或底层传输。 */
    @Test
    void reportsCallingClientWithoutChangingResourceNames() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try (exchange) {
                exchange.sendResponseHeaders(200, 1);
                exchange.getResponseBody().write('x');
            }
        });
        server.start();
        try {
            var uri = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/private?key=fixture");
            new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(SentinelAdapterAutoConfiguration.class))
                .withPropertyValues("spring.cloud.sentinel.enabled=true").run(context -> {
                    var catalog = new SentinelResourceIntrospector(context.getBeanFactory());
                    var rest = context.getBean(SentinelRestClientInterceptor.Factory.class);
                    var jdk = context.getBean(SentinelJdkHttpClient.Factory.class);
                    var apache = context.getBean(SentinelApacheHttpClientAdapter.class);
                    var transport = HttpClient.newHttpClient();
                    var request = HttpRequest.newBuilder(uri).build();
                    var body = HttpResponse.BodyHandlers.ofString();
                    var client = RestClient.builder().requestInterceptor(rest.create("example.rest")).build();
                    assertThat(client.get().uri(uri).retrieve().body(String.class)).isEqualTo("x");
                    assertThat(jdk.wrap("example.sync", transport).send(request, body).body()).isEqualTo("x");
                    assertThat(jdk.wrap("example.async", transport).sendAsync(request, body).join().body()).isEqualTo("x");
                    try (var classic = apache.customize("example.apache", HttpClients.custom()).build()) {
                        String response = classic.execute(new HttpGet(uri), result -> EntityUtils.toString(result.getEntity()));
                        assertThat(response).isEqualTo("x");
                    }
                    var external = RestClient.builder().requestInterceptor(rest.external("example.dynamic")).build();
                    assertThat(external.post().uri(uri).retrieve().body(String.class)).isEqualTo("x");
                    var dynamic = context.getBean(SentinelResourceIntrospector.Adapters.class).find("http.example.dynamic");
                    assertThat(dynamic.externalApis()).containsExactly(
                        new SentinelResourceMetadata.ExternalApi("HTTP", "POST", null));
                    assertThat(dynamic.toString()).doesNotContain("private", "fixture", "127.0.0.1");
                    assertClient(catalog, "http.example.dynamic", "RestClient");
                    assertClient(catalog, "http.example.rest", "RestClient");
                    assertClient(catalog, "http.example.sync", "JdkHttpClient");
                    assertClient(catalog, "http.example.async", "JdkHttpClient");
                    assertClient(catalog, "http.example.apache", "ApacheHttpClient");
                    assertThat(catalog.candidates()).isEmpty();
                    // 两个适配器共用了同一操作名，不能把后续统计归给其中任意一方。
                    jdk.wrap("example.rest", transport).send(request, body);
                    assertClient(catalog, "http.example.rest", "Unknown");
                });
        } finally {
            server.stop(0);
        }
    }

    /** 按真实运行节点核验快照元数据，确保同名只采集一次且无请求地址、参数。 */
    private void assertClient(SentinelResourceIntrospector catalog, String name, String adapter) {
        var nodes = ClusterBuilderSlot.getClusterNodeMap().keySet();
        assertThat(nodes).filteredOn(node -> name.equals(node.getName())).singleElement().satisfies(node -> {
            var metadata = catalog.describe(node, false);
            assertThat(metadata.adapter()).isEqualTo(adapter);
            assertThat(metadata.name()).isEqualTo(name);
            assertThat(metadata.kind()).isEqualTo("Unknown".equals(adapter)
                ? SentinelResourceMetadata.Kind.UNKNOWN : SentinelResourceMetadata.Kind.OUTBOUND);
            assertThat(metadata.service()).isNull();
            assertThat(metadata.path()).isNull();
        });
    }

    /** 同步客户端的读取失败不能被成功状态覆盖，重复关闭也不能重复计数。 */
    @Test
    void reportsInterruptedBodyOnlyOnce() throws Exception {
        var interceptor = new SentinelRestClientInterceptor(SentinelOperations.enabled(), "fixture.truncated");
        var original = org.mockito.Mockito.mock(org.springframework.http.client.ClientHttpResponse.class);
        org.mockito.Mockito.when(original.getStatusCode()).thenReturn(org.springframework.http.HttpStatus.OK);
        org.mockito.Mockito.when(original.getBody()).thenReturn(new java.io.InputStream() {
            /** 首次读取时模拟连接断开。 */
            @Override
            public int read() throws java.io.IOException {
                throw new java.io.IOException("disconnected");
            }
        });
        var response = interceptor.intercept(org.mockito.Mockito.mock(org.springframework.http.HttpRequest.class),
            new byte[0], (request, body) -> original);
        var node = ClusterBuilderSlot.getClusterNode("http.fixture.truncated");
        try (response) {
            assertThat(node.curThreadNum()).isOne();
            assertThatThrownBy(() -> response.getBody().readAllBytes()).isInstanceOf(java.io.IOException.class);
            assertThat(node.curThreadNum()).isZero();
        }
        assertThat(node.totalException()).isOne();
        org.mockito.Mockito.verify(original).close();
    }
}
