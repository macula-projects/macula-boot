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
import static org.assertj.core.api.Assertions.catchThrowable;

import com.alibaba.csp.sentinel.slots.block.flow.FlowRule;
import com.alibaba.csp.sentinel.slots.block.flow.FlowRuleManager;
import com.alibaba.csp.sentinel.slots.clusterbuilder.ClusterBuilderSlot;
import com.sun.net.httpserver.HttpServer;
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
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 在同一上下文中对照内部和外部 Feign，真实验证回环传输、头隔离和单次故障计数。
 *
 * @author Rain
 * @since 6.1.0
 */
@ExtendWith(OutputCaptureExtension.class)
class SentinelExternalFeignIT {
    private static final String RESOURCE = "http.fixture.token";

    /** 两种开关下都不得泄漏授权码或重发请求，只有启用时采集。 */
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
                        "fixture.port=" + port, "spring.cloud.sentinel.enabled=" + enabled).run()) {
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
    @EnableFeignClients(clients = {Internal.class, Supplier.class})
    static class Application {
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
