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

import com.alibaba.cloud.sentinel.datasource.factorybean.NacosDataSourceFactoryBean;
import com.alibaba.csp.sentinel.annotation.SentinelResource;
import com.alibaba.csp.sentinel.datasource.Converter;
import com.alibaba.csp.sentinel.metric.extension.callback.MetricEntryCallback;
import com.alibaba.csp.sentinel.slots.block.flow.FlowRule;
import com.alibaba.csp.sentinel.slots.block.flow.FlowRuleManager;
import com.alibaba.csp.sentinel.slots.statistic.StatisticSlotCallbackRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.mock.env.MockEnvironment;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 验证独立端口上的条件装配、摘要和只读边界。
 *
 * @author Rain
 * @since 6.1.0
 */
class SentinelSnapshotTest {
    /** 旧端点没有可靠静态依据时不生成任何额外执行证据。 */
    @Test
    void retainsLegacySnapshotWithoutProof() {
        try (var endpoint = new SentinelSnapshotEndpoint(new MockEnvironment(), false, false)) {
            assertThat(endpoint.snapshot()).doesNotContainKeys("webMapping", "verifiedNames");
        }
    }

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
        .withConfiguration(AutoConfigurations.of(SentinelManagementAutoConfiguration.class))
        .withPropertyValues("management.server.port=19091", "macula.security.management.enabled=true");

    /** 核验绑定只读元数据，不调用该方法。 */
    @SentinelResource("fixture.reserve")
    public void reserve() {
        throw new AssertionError("unexpected call");
    }

    /** 同类私有方法不会被 Spring 代理，不能从其他方法借用绑定。 */
    @SentinelResource("fixture.hidden")
    private void hidden() {
        throw new AssertionError("unexpected call");
    }

    /** 在真实管理端点上核对安全模板、可代理声明和没有统计节点这三项独立条件。 */
    @Test
    void separatesStaticBindingsFromMeasurements() {
        var provider = new SentinelResourceProofProvider() {
            /** 模拟当前类接入了切面。 */
            @Override
            public boolean supports(Class<?> type, String name) {
                return type == SentinelSnapshotTest.class;
            }

            /** 模拟一条静态模板和一条不应采集的动态路径。 */
            @Override
            public Web web() {
                return new Web(List.of("GET:/stock/{id}", "GET:/stock/123?unsafe=true"), false, "/shop", false);
            }
        };
        runner.withBean("managementSecurityFilterChain", Object.class, Object::new)
            .withBean(SentinelResourceProofProvider.class, () -> provider)
            .withBean(SentinelSnapshotTest.class, () -> this)
            .run(context -> {
                var snapshot = context.getBean(SentinelSnapshotEndpoint.class).snapshot();
                assertThat(snapshot.get("verifiedNames")).isEqualTo(List.of("fixture.reserve"));
                assertThat(snapshot.get("webMapping")).isEqualTo(
                    new SentinelResourceProofProvider.Web(List.of("GET:/stock/{id}"), false, "/shop", false));
                assertThat(snapshot.get("resources").toString()).doesNotContain("fixture.reserve", "fixture.hidden", "/stock/{id}");
            });
    }

    /** MVC 目录去重后才计算上限，截断不应使完整的下游声明失效。 */
    @Test
    void reportsOnlyOverflowingWebMappings() {
        var paths = new java.util.ArrayList<String>();
        var provider = new SentinelResourceProofProvider() {
            /** 本场景只核对 MVC 映射。 */
            @Override
            public boolean supports(Class<?> type, String name) {
                return false;
            }

            /** 用同一实例连续采样，检查下一次请求不会沿用之前的截断状态。 */
            @Override
            public Web web() {
                return new Web(paths, false, "", false);
            }
        };
        runner.withBean("managementSecurityFilterChain", Object.class, Object::new)
            .withBean(SentinelResourceProofProvider.class, () -> provider)
            .run(context -> {
                var endpoint = context.getBean(SentinelSnapshotEndpoint.class);
                for (int i = 0; i < 256; i++) {
                    paths.add("GET:/p" + i);
                }
                paths.add("GET:/p0");
                assertThat(endpoint.snapshot()).doesNotContainKey("webMappingTruncated");
                paths.add("GET:/overflow");
                var full = endpoint.snapshot();
                assertThat(full).containsEntry("webMappingTruncated", true).containsEntry("catalogTruncated", false);
                assertThat(((SentinelResourceProofProvider.Web) full.get("webMapping")).endpoints()).hasSize(256);
                paths.remove("GET:/overflow");
                assertThat(endpoint.snapshot()).doesNotContainKey("webMappingTruncated");
            });
    }

    /** 无管理链、缺 Actuator 或关闭 Sentinel 都不能装配诊断端点。 */
    @Test
    void requiresManagementChainAndSentinel() {
        runner.run(ctx -> assertThat(ctx).doesNotHaveBean(SentinelSnapshotEndpoint.class));
        var enabled = runner.withBean("managementSecurityFilterChain", Object.class, Object::new);
        enabled.withPropertyValues("spring.cloud.sentinel.enabled=false")
            .run(ctx -> assertThat(ctx).doesNotHaveBean(SentinelSnapshotEndpoint.class));
        enabled.withClassLoader(new FilteredClassLoader("org.springframework.boot.actuate"))
            .run(ctx -> assertThat(ctx).doesNotHaveBean("sentinelSnapshotEndpoint"));
        enabled.withPropertyValues("server.port=19091").run(ctx -> assertThat(ctx).hasFailed());
        enabled.run(ctx -> assertThat(ctx).hasSingleBean(SentinelSnapshotEndpoint.class));
    }

    /** 只有管理端点启用时才注册一个计数回调，关闭时仅移除本端点的回调。 */
    @Test
    void scopesFlowCallbackToManagementEndpoint() {
        String key = SentinelSnapshotTest.class.getName();
        StatisticSlotCallbackRegistry.addEntryCallback(key, new MetricEntryCallback());
        try {
            var callbacks = StatisticSlotCallbackRegistry.getEntryCallbacks();
            var existing = List.copyOf(callbacks);
            var enabled = runner.withBean("managementSecurityFilterChain", Object.class, Object::new);
            enabled.withPropertyValues("spring.cloud.sentinel.enabled=false")
                .run(ctx -> assertThat(callbacks).containsExactlyInAnyOrderElementsOf(existing));
            enabled.withClassLoader(new FilteredClassLoader(StatisticSlotCallbackRegistry.class)).run(ctx -> {
                assertThat(ctx).hasSingleBean(SentinelSnapshotEndpoint.class);
                assertThat(callbacks).containsExactlyInAnyOrderElementsOf(existing);
            });
            enabled.run(ctx -> assertThat(callbacks).containsAll(existing).hasSize(existing.size() + 1));
            assertThat(callbacks).containsExactlyInAnyOrderElementsOf(existing);
        } finally {
            StatisticSlotCallbackRegistry.removeEntryCallback(key);
        }
    }

    /** 系统规则按各指标取最严格值，参数流控和熔断按默认来源比较。 */
    @Test
    void comparesEffectiveThresholds() {
        assertThat(SentinelSnapshotEndpoint.ruleDigest("system", "[{\"qps\":60,\"maxThread\":25},{\"qps\":50}]"))
            .isEqualTo(SentinelSnapshotEndpoint.ruleDigest("system", "[{\"maxThread\":25},{\"qps\":50}]"));
        for (String type : List.of("degrade", "param-flow")) {
            assertThat(SentinelSnapshotEndpoint.ruleDigest(type, "[{\"resource\":\"a\"}]"))
                .isEqualTo(SentinelSnapshotEndpoint.ruleDigest(type, "[{\"resource\":\"a\",\"limitApp\":\"default\"}]"));
        }
    }

    /** 未安装客户端时保留运行采集，并允许应用替换端点。 */
    @Test
    void supportsOptionalClientsAndOverrides() {
        var enabled = runner.withBean("managementSecurityFilterChain", Object.class, Object::new)
            .withClassLoader(new FilteredClassLoader("org.springframework.cloud.openfeign", "org.springframework.web.bind"));
        enabled.run(ctx -> assertThat(ctx.getBean(SentinelSnapshotEndpoint.class).snapshot())
            .containsKeys("resources", "declarations", "system"));
        enabled.withBean(SentinelSnapshotEndpoint.class, () -> new SentinelSnapshotEndpoint(new MockEnvironment(), false, false))
            .run(ctx -> assertThat(ctx).hasSingleBean(SentinelSnapshotEndpoint.class));
    }

    /** 诊断只提供契约与加载证据，不含地址或响应值，失去可信订阅则立即隐藏。 */
    @Test
    void limitsMockEvidence() {
        var registry = new SentinelMockRegistry(List.of(SentinelMockRegistryTest.contract()));
        runner.withBean("managementSecurityFilterChain", Object.class, Object::new)
            .withBean(SentinelMockRegistry.class, () -> registry).run(context -> {
                var endpoint = context.getBean(SentinelSnapshotEndpoint.class);
                assertThat(endpoint.snapshot()).doesNotContainKey("mock");
                registry.install("a".repeat(64), SentinelMockRegistryTest.document("b".repeat(64)));
                assertThat(endpoint.snapshot()).containsKey("mock");
                assertThat(endpoint.snapshot().get("mock").toString()).contains("activeResources", "hits", "http.fixture.stock")
                    .doesNotContain("fixture.invalid", "response=", "available=false");
                registry.invalidate();
                assertThat(endpoint.snapshot()).doesNotContainKey("mock");
            });
    }

    /** 仅采信实际注册的 Nacos 工厂与 JSON 转换器，不回显身份、地址或目标原文。 */
    @Test
    void reportsOnlyUnambiguousSubscriptions() {
        runner.withBean("managementSecurityFilterChain", Object.class, Object::new).run(ctx -> {
            var endpoint = ctx.getBean(SentinelSnapshotEndpoint.class);
            var beans = ctx.getBeanFactory();
            Converter<String, String> converter = value -> value;
            beans.registerSingleton("sentinel-json-flow-converter", converter);
            assertThat(endpoint.snapshot()).containsEntry("bindingDigests", Map.of());
            var factory = new NacosDataSourceFactoryBean();
            factory.setConverter(converter);
            factory.setServerAddr("nacos:8848");
            factory.setNamespace("sample");
            factory.setGroupId("DEFAULT_GROUP");
            factory.setDataId("orders-flow-rules");
            factory.setPassword("fixture-private");
            beans.registerSingleton("orders-sentinel-nacos-datasource", factory);
            var digest = SentinelSnapshotEndpoint.bindingDigest("flow", "nacos:8848", "sample", "DEFAULT_GROUP", "orders-flow-rules");
            var report = endpoint.snapshot();
            assertThat(report).containsEntry("bindingDigests", Map.of("flow", digest));
            assertThat(report.toString()).doesNotContain("fixture-private", "nacos:8848", "orders-flow-rules");
            factory.setContextPath("/other");
            assertThat(endpoint.snapshot()).containsEntry("bindingDigests", Map.of());
            factory.setContextPath(null);
            beans.registerSingleton("extra-sentinel-nacos-datasource", factory);
            assertThat(endpoint.snapshot()).containsEntry("bindingDigests", Map.of());
        });
    }

    /** 无可选 Nacos 依赖时保留现有运行监控。 */
    @Test
    void worksWithoutNacos() {
        runner.withBean("managementSecurityFilterChain", Object.class, Object::new)
            .withClassLoader(new FilteredClassLoader("com.alibaba.csp.sentinel.datasource.nacos"))
            .run(ctx -> assertThat(ctx.getBean(SentinelSnapshotEndpoint.class).snapshot()).containsEntry("bindingDigests", Map.of()));
    }

    /** 校验可选网关和来源控制摘要及规则数组的顺序无关性。 */
    @Test
    void normalizesOptionalAdapters() {
        try (var endpoint = new SentinelSnapshotEndpoint(new MockEnvironment(), true, true)) {
            assertThat(endpoint.snapshot().get("types").toString()).contains("authority", "gw-flow", "gw-api-group");
            String group = "[{\"apiName\":\"orders\",\"predicateItems\":[{\"pattern\":\"/orders\"}]}]";
            assertThat(SentinelSnapshotEndpoint.ruleDigest("gw-api-group", group)).hasSize(64);
            assertThat(SentinelSnapshotEndpoint.ruleDigest("gw-flow", "[{\"resource\":\"orders\",\"count\":3}]")).hasSize(64);
            String first = "{\"resource\":\"a\",\"count\":1}";
            String second = "{\"resource\":\"b\",\"count\":2}";
            assertThat(SentinelSnapshotEndpoint.ruleDigest("flow", "[" + first + "," + second + "]"))
                .isEqualTo(SentinelSnapshotEndpoint.ruleDigest("flow", "[" + second + "," + first + "]"));
        }
    }

    /** 单类规则超过上限时只缺少该类摘要，运行资源的覆盖状态保持独立。 */
    @Test
    void separatesOmittedRuleDigestsFromResourceCoverage() {
        var previous = FlowRuleManager.getRules();
        try (var endpoint = new SentinelSnapshotEndpoint(new MockEnvironment(), false, false)) {
            var before = endpoint.snapshot();
            assertThat(before).containsKey("resourcesTruncated");
            FlowRuleManager.loadRules(java.util.stream.IntStream.range(0, 1025)
                .mapToObj(i -> new FlowRule("fixture." + i).setCount(1)).toList());
            var after = endpoint.snapshot();
            assertThat(after).containsEntry("truncated", true)
                .containsEntry("resourcesTruncated", before.get("resourcesTruncated"));
            var digests = (Map<?, ?>) after.get("ruleDigests");
            assertThat(digests.containsKey("flow")).isFalse();
            assertThat(digests.containsKey("system")).isTrue();
        } finally {
            FlowRuleManager.loadRules(previous);
        }
    }

    /** 规则仅提供摘要，不返回来源凭据、热点参数或原始规则。 */
    @Test
    void comparesRuntimeToConfiguredRules() {
        var previous = FlowRuleManager.getRules();
        var environment = new MockEnvironment().withProperty("spring.application.name", "orders");
        environment.setActiveProfiles("local", "docker");
        try (var endpoint = new SentinelSnapshotEndpoint(environment, false, false)) {
            assertThat(endpoint.snapshot()).containsEntry("applicationName", "orders");
            assertThat((String[]) endpoint.snapshot().get("profiles")).containsExactly("local", "docker");
            assertThat(endpoint.snapshot().get("types").toString()).doesNotContain("authority", "gw-flow", "gw-api-group");
            var rule = new FlowRule("orders");
            rule.setCount(5);
            rule.setLimitApp("fixture-private");
            FlowRuleManager.loadRules(List.of(rule));
            String digest = SentinelSnapshotEndpoint.ruleDigest("flow",
                "[{\"limitApp\":\"fixture-private\",\"resource\":\"orders\",\"count\":5}]");
            assertThat(endpoint.snapshot().toString()).contains(digest).doesNotContain("fixture-private");
            assertThatThrownBy(() -> SentinelSnapshotEndpoint.ruleDigest("flow", "{}"))
                .isInstanceOf(IllegalArgumentException.class);
        } finally {
            FlowRuleManager.loadRules(previous);
        }
    }
}
