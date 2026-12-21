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

import com.alibaba.cloud.sentinel.SentinelWebAutoConfiguration;
import com.alibaba.csp.sentinel.Tracer;
import com.alibaba.csp.sentinel.adapter.spring.webmvc_v6x.SentinelWebInterceptor;
import com.alibaba.csp.sentinel.adapter.spring.webmvc_v6x.callback.BlockExceptionHandler;
import com.alibaba.csp.sentinel.adapter.spring.webmvc_v6x.callback.RequestOriginParser;
import com.alibaba.csp.sentinel.adapter.spring.webmvc_v6x.config.SentinelWebMvcConfig;
import com.alibaba.csp.sentinel.slots.block.RuleConstant;
import com.alibaba.csp.sentinel.slots.block.authority.AuthorityRule;
import com.alibaba.csp.sentinel.slots.block.authority.AuthorityRuleManager;
import com.alibaba.csp.sentinel.slots.block.degrade.DegradeRule;
import com.alibaba.csp.sentinel.slots.block.degrade.DegradeRuleManager;
import com.alibaba.csp.sentinel.slots.block.flow.FlowRule;
import com.alibaba.csp.sentinel.slots.block.flow.FlowRuleManager;
import com.alibaba.csp.sentinel.slots.system.SystemRule;
import com.alibaba.csp.sentinel.slots.system.SystemRuleManager;
import dev.macula.boot.starter.cloud.alibaba.sentinel.SentinelResourceProofProvider;
import dev.macula.boot.result.ApiResultCode;
import dev.macula.boot.result.Result;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 通过 Alibaba 原生拦截器和回环 HTTP 验证 Servlet 的 Sentinel 拒绝边界。
 *
 * @author Macula
 * @since 6.1.0
 */
class SentinelMvcBlockIT {
    private static final String API = "/private-mvc-resource";
    private static final String ORIGIN = "private-source";
    private final HttpClient client = HttpClient.newHttpClient();

    /** 显式关闭、裁剪适配器或已有页面与处理器时不改变原配置。 */
    @Test
    void respectsFrameworkAndApplicationOverrides() {
        var runner = new WebApplicationContextRunner().withConfiguration(AutoConfigurations.of(
            SentinelWebAutoConfiguration.class, SentinelMvcBlockAutoConfiguration.class));
        runner.run(ctx -> assertThat(ctx.getBean(SentinelWebMvcConfig.class).getBlockExceptionHandler())
            .isSameAs(ctx.getBean(BlockExceptionHandler.class)));
        for (var test : List.of(runner.withPropertyValues("spring.cloud.sentinel.enabled=false"),
            runner.withPropertyValues("spring.cloud.sentinel.filter.enabled=false"),
            runner.withPropertyValues("spring.cloud.sentinel.block-page=/blocked"),
            runner.withPropertyValues("spring.cloud.sentinel.servlet.block-page=/legacy"),
            runner.withClassLoader(new FilteredClassLoader(SentinelWebInterceptor.class)))) {
            test.run(ctx -> assertThat(ctx).hasNotFailed().doesNotHaveBean(BlockExceptionHandler.class));
        }
        BlockExceptionHandler custom = (request, response, resource, rejection) -> response.setStatus(418);
        runner.withBean(BlockExceptionHandler.class, () -> custom)
            .run(ctx -> assertThat(ctx.getBean(SentinelWebMvcConfig.class).getBlockExceptionHandler()).isSameAs(custom));
    }

    /** 仅替换实际的入口拒绝，保留控制器自定义失败以及独立管理端口。 */
    @Test
    void rejectsBeforeControllerAndKeepsManagementSeparate() throws Exception {
        var beforeFlow = FlowRuleManager.getRules();
        var beforeAuthority = AuthorityRuleManager.getRules();
        var beforeSystem = SystemRuleManager.getRules();
        var beforeDegrade = DegradeRuleManager.getRules();
        try (var app = new SpringApplicationBuilder(Probe.class).run(
            "--spring.application.name=sentinel-mvc-it", "--spring.cloud.sentinel.enabled=true", "--spring.main.banner-mode=off",
            "--spring.cloud.nacos.config.enabled=false", "--spring.cloud.nacos.discovery.enabled=false",
            "--server.address=127.0.0.1", "--server.port=0",
            "--management.server.address=127.0.0.1", "--management.server.port=0")) {
            int port = app.getEnvironment().getRequiredProperty("local.server.port", Integer.class);
            int management = app.getEnvironment().getRequiredProperty("local.management.port", Integer.class);
            assertThat(management).isNotEqualTo(port);
            var calls = app.getBean(Probe.class).calls;
            var web = app.getBean(SentinelResourceProofProvider.class).web();
            assertThat(web.endpoints()).contains("GET:" + API);
            assertThat(web.methodPrefix()).isFalse();
            assertThat(web.contextPath()).isEmpty();
            // 规则先装入，首次请求已按真实模板进入 Sentinel。
            FlowRuleManager.loadRules(List.of(new FlowRule(API).setCount(0)));
            assertBlock(port, 429, ApiResultCode.FLOW_LIMITING);
            assertThat(calls).hasValue(0);
            FlowRuleManager.loadRules(List.of());
            assertThat(get(port, API + "?status=429").body()).isEqualTo("business-429");
            for (var grade : List.of(RuleConstant.FLOW_GRADE_QPS, RuleConstant.FLOW_GRADE_THREAD)) {
                FlowRuleManager.loadRules(List.of(new FlowRule(API).setGrade(grade).setCount(0)));
                assertBlock(port, 429, ApiResultCode.FLOW_LIMITING);
            }
            FlowRuleManager.loadRules(List.of());

            var authority = new AuthorityRule().setStrategy(RuleConstant.AUTHORITY_BLACK);
            authority.setResource(API);
            authority.setLimitApp(ORIGIN);
            AuthorityRuleManager.loadRules(List.of(authority));
            assertBlock(port, 403, ApiResultCode.ACCESS_UNAUTHORIZED);
            AuthorityRuleManager.loadRules(List.of());

            var system = new SystemRule();
            system.setQps(0);
            SystemRuleManager.loadRules(List.of(system));
            assertBlock(port, 503, ApiResultCode.DEGRADATION);
            assertThat(get(management, "/actuator/health").statusCode()).isEqualTo(200);
            SystemRuleManager.loadRules(List.of());
            assertThat(calls.get()).isOne();

            DegradeRuleManager.loadRules(List.of(new DegradeRule(API)
                .setGrade(RuleConstant.DEGRADE_GRADE_EXCEPTION_RATIO).setCount(0.5).setMinRequestAmount(1).setTimeWindow(60)));
            var first = get(port, API + "?status=503");
            assertThat(first.statusCode()).isEqualTo(503);
            assertThat(first.body()).isEqualTo("business-503");
            assertBlock(port, 503, ApiResultCode.DEGRADATION);
            assertThat(calls.get()).isEqualTo(2);
            DegradeRuleManager.loadRules(List.of());
            assertThat(get(port, API).statusCode()).isEqualTo(200);
            assertThat(calls.get()).isEqualTo(3);
        } finally {
            FlowRuleManager.loadRules(beforeFlow);
            AuthorityRuleManager.loadRules(beforeAuthority);
            SystemRuleManager.loadRules(beforeSystem);
            DegradeRuleManager.loadRules(beforeDegrade);
        }
    }

    /** 即使配置声明区分方法，v6 适配器实际仍以转发上下文加模板为准。 */
    @Test
    void protectsForwardedPathOnFirstRequest() throws Exception {
        var before = FlowRuleManager.getRules();
        try (var app = new SpringApplicationBuilder(Probe.class).run(
            "--spring.application.name=forwarded-mvc-it", "--spring.main.banner-mode=off",
            "--spring.cloud.nacos.config.enabled=false", "--spring.cloud.nacos.discovery.enabled=false",
            "--server.address=127.0.0.1", "--server.port=0", "--server.forward-headers-strategy=framework",
            "--spring.cloud.sentinel.enabled=true", "--spring.cloud.sentinel.http-method-specify=true")) {
            var web = app.getBean(SentinelResourceProofProvider.class).web();
            assertThat(web.forwarded()).isTrue();
            assertThat(web.methodPrefix()).isFalse();
            String path = web.endpoints().stream().filter(value -> value.equals("GET:" + API)).findFirst().orElseThrow();
            FlowRuleManager.loadRules(List.of(new FlowRule("/api/system" + path.substring(path.indexOf(':') + 1)).setCount(0)));
            int port = app.getEnvironment().getRequiredProperty("local.server.port", Integer.class);
            var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + API))
                .header("X-Forwarded-Prefix", "/api/system").timeout(Duration.ofSeconds(10)).build();
            assertThat(client.send(request, HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(429);
            assertThat(app.getBean(Probe.class).calls).hasValue(0);
            // 自定义名称清洗会改变资源键。不得继续使用原路径预配。
            app.getBean(SentinelWebMvcConfig.class).setUrlCleaner(pathValue -> "/custom");
            assertThat(app.getBean(SentinelResourceProofProvider.class).web()).isNull();
        } finally {
            FlowRuleManager.loadRules(before);
        }
    }

    /** 比较完整响应，防止重复写入或带出受保护的资源名、来源和参数。 */
    private void assertBlock(int port, int status, ApiResultCode code) throws Exception {
        var response = get(port, API + "?value=private-input");
        assertThat(response.statusCode()).isEqualTo(status);
        var type = MediaType.parseMediaType(response.headers().firstValue("Content-Type").orElseThrow());
        assertThat(type).isEqualTo(new MediaType(MediaType.APPLICATION_JSON, StandardCharsets.UTF_8));
        assertThat(response.body()).isEqualTo(JsonMapper.shared().writeValueAsString(Result.failed(code)));
    }

    /** 限定回环地址并设定超时，使用真实 HTTP 响应字节验证 UTF-8。 */
    private HttpResponse<String> get(int port, String path) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
            .timeout(Duration.ofSeconds(10)).build();
        return client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    /**
     * 通过默认自动配置发现 Starter，不在测试中显式导入处理器。
     *
     * @since 6.1.0
     */
    @RestController
    @EnableAutoConfiguration
    static class Probe {
        private final AtomicInteger calls = new AtomicInteger();

        /** 由测试应用声明固定来源，不从不可信请求头读取。 */
        @Bean
        RequestOriginParser origin() {
            return request -> ORIGIN;
        }

        /** 只在业务调用进入控制器后记一次，演示已记录的真实业务失败。 */
        @GetMapping(API)
        ResponseEntity<String> get(@RequestParam(defaultValue = "200") int status) {
            calls.incrementAndGet();
            if (status == 503) {
                Tracer.trace(new IllegalStateException("private-failure"));
            }
            return ResponseEntity.status(status).body("business-" + status);
        }
    }
}
