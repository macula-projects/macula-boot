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

import com.alibaba.csp.sentinel.EntryType;
import com.alibaba.csp.sentinel.ResourceTypeConstants;
import com.alibaba.csp.sentinel.SphU;
import com.alibaba.csp.sentinel.Tracer;
import com.alibaba.csp.sentinel.context.ContextUtil;
import com.alibaba.csp.sentinel.slots.block.BlockException;
import com.alibaba.csp.sentinel.slots.block.RuleConstant;
import com.alibaba.csp.sentinel.slots.block.authority.AuthorityException;
import com.alibaba.csp.sentinel.slots.block.authority.AuthorityRule;
import com.alibaba.csp.sentinel.slots.block.authority.AuthorityRuleManager;
import com.alibaba.csp.sentinel.slots.block.degrade.DegradeException;
import com.alibaba.csp.sentinel.slots.block.degrade.DegradeRule;
import com.alibaba.csp.sentinel.slots.block.degrade.DegradeRuleManager;
import com.alibaba.csp.sentinel.slots.block.flow.FlowException;
import com.alibaba.csp.sentinel.slots.block.flow.FlowRule;
import com.alibaba.csp.sentinel.slots.block.flow.FlowRuleManager;
import com.alibaba.csp.sentinel.slots.block.flow.param.ParamFlowException;
import com.alibaba.csp.sentinel.slots.block.flow.param.ParamFlowRule;
import com.alibaba.csp.sentinel.slots.block.flow.param.ParamFlowRuleManager;
import com.alibaba.csp.sentinel.slots.statistic.StatisticSlotCallbackRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.mock.env.MockEnvironment;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 使用 Sentinel 真实调用链验证运行时分类及指标。
 *
 * @author Rain
 * @since 6.1.0
 */
class SentinelSnapshotIT {
    /** 同名入站、受限调用和自定义埋点不能混入下游完成数，异步调用在退出时只记录一次。 */
    @Test
    void reportsOnlyCompletedOutboundCalls() throws Exception {
        String name = "http.snapshot.departments";
        var saved = FlowRuleManager.getRules();
        try (var endpoint = new SentinelSnapshotEndpoint(new MockEnvironment(), false, false)) {
            SphU.entry(name, ResourceTypeConstants.COMMON_WEB, EntryType.OUT).exit();
            SphU.entry(name, ResourceTypeConstants.COMMON_WEB, EntryType.IN).exit();
            var async = SphU.asyncEntry(name, ResourceTypeConstants.COMMON_WEB, EntryType.OUT, 1, new Object[0]);
            assertThat(calls(endpoint, name)).containsEntry("successCount", "1").containsEntry("exceptionCount", "0");
            Tracer.traceEntry(new IllegalArgumentException("private-error"), async);
            CompletableFuture.runAsync(() -> async.exit()).join();
            var totals = calls(endpoint, name);
            assertThat(totals).containsEntry("successCount", "1").containsEntry("exceptionCount", "1")
                .containsOnlyKeys("successCount", "exceptionCount", "lastCompletedAt", "lastDurationMs");
            assertThat((long) totals.get("lastCompletedAt")).isPositive();
            assertThat((long) totals.get("lastDurationMs")).isNotNegative();
            FlowRuleManager.loadRules(List.of(new FlowRule(name).setCount(0)));
            assertThatThrownBy(() -> SphU.entry(name, ResourceTypeConstants.COMMON_WEB, EntryType.OUT).exit())
                .isInstanceOf(FlowException.class);
            assertThat(calls(endpoint, name)).isEqualTo(totals);
            SphU.entry("snapshot.custom").exit();
            assertThat(resource(endpoint, "snapshot.custom")).doesNotContainKey("calls");
            assertThat(endpoint.snapshot().toString()).doesNotContain("private-error");
        } finally {
            FlowRuleManager.loadRules(saved);
        }
        try (var endpoint = new SentinelSnapshotEndpoint(new MockEnvironment(), false, false)) {
            assertThat(resource(endpoint, name)).doesNotContainKey("calls");
            SphU.entry(name, ResourceTypeConstants.COMMON_WEB, EntryType.OUT).exit();
            assertThat(calls(endpoint, name)).containsEntry("successCount", "1").containsEntry("exceptionCount", "0");
        }
    }

    /** 读取单个资源的下游统计，避免数值被 JSON 序列化测试提前转换。 */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> calls(SentinelSnapshotEndpoint endpoint, String name) {
        return (Map<String, Object>) resource(endpoint, name).get("calls");
    }

    /** 普通与热点流控按受限请求数分资源累计，读取快照和规则撤回都不重置计数。 */
    @Test
    void countsFlowBlocksByResource() throws BlockException {
        var previousFlow = FlowRuleManager.getRules();
        var previousParam = ParamFlowRuleManager.getRules();
        String flow = "snapshot.flow";
        String hot = "snapshot.param";
        try (var endpoint = new SentinelSnapshotEndpoint(new MockEnvironment(), false, false)) {
            SphU.entry(flow).exit();
            assertThat(resource(endpoint, flow)).containsEntry("flowBlocked", 0L);
            FlowRuleManager.loadRules(List.of(new FlowRule(flow).setCount(0)));
            assertThatThrownBy(() -> SphU.entry(flow).exit()).isInstanceOf(FlowException.class);
            assertThat(resource(endpoint, flow)).containsEntry("flowBlocked", 1L);
            assertThatThrownBy(() -> SphU.entry(flow, EntryType.OUT, 3).exit(3)).isInstanceOf(FlowException.class);
            FlowRuleManager.loadRules(List.of());
            ParamFlowRuleManager.loadRules(List.of(new ParamFlowRule(hot).setParamIdx(0).setCount(0)));
            assertThatThrownBy(() -> SphU.entry(hot, EntryType.OUT, 1, "never-expose").exit(1, "never-expose"))
                .isInstanceOf(ParamFlowException.class);
            assertThat(resource(endpoint, hot)).containsEntry("flowBlocked", 1L);
            assertThat(resource(endpoint, flow)).containsEntry("flowBlocked", 4L);
            assertThat(endpoint.snapshot().toString()).doesNotContain("never-expose");
        } finally {
            FlowRuleManager.loadRules(previousFlow);
            ParamFlowRuleManager.loadRules(previousParam);
        }
    }

    /** 缺少统计回调时即使存在真实阻断也保留原有指标，不能推算次数或补零。 */
    @Test
    void omitsUnavailableFlowCounts() throws Exception {
        var previous = FlowRuleManager.getRules();
        String name = "snapshot.noCallback";
        try (var loader = new FilteredClassLoader(StatisticSlotCallbackRegistry.class);
             var endpoint = new SentinelSnapshotEndpoint(new MockEnvironment(), false, false,
                 ignored -> Map.of(), SentinelResourceIntrospector::new, loader)) {
            FlowRuleManager.loadRules(List.of(new FlowRule(name).setCount(0)));
            assertThatThrownBy(() -> SphU.entry(name).exit()).isInstanceOf(FlowException.class);
            assertThat(resource(endpoint, name)).containsKey("blockQps").doesNotContainKey("flowBlocked");
            SphU.entry("http.snapshot.noObserver", ResourceTypeConstants.COMMON_WEB, EntryType.OUT).exit();
            assertThat(resource(endpoint, "http.snapshot.noObserver")).doesNotContainKey("calls");
        } finally {
            FlowRuleManager.loadRules(previous);
        }
    }

    /** 熔断与来源控制同样会产生阻断，不能归入限流。 */
    @Test
    void excludesCircuitBreakingAndAuthorityBlocks() throws BlockException {
        var previousDegrade = DegradeRuleManager.getRules();
        var previousAuthority = AuthorityRuleManager.getRules();
        String breaker = "snapshot.degrade";
        String restricted = "snapshot.authority";
        try (var endpoint = new SentinelSnapshotEndpoint(new MockEnvironment(), true, false)) {
            DegradeRuleManager.loadRules(List.of(new DegradeRule(breaker).setGrade(RuleConstant.DEGRADE_GRADE_EXCEPTION_RATIO)
                .setCount(0.5).setMinRequestAmount(1).setTimeWindow(60)));
            try (var entry = SphU.entry(breaker)) {
                Tracer.traceEntry(new IllegalStateException("fixture"), entry);
            }
            assertThatThrownBy(() -> SphU.entry(breaker).exit()).isInstanceOf(DegradeException.class);
            var rule = new AuthorityRule().setStrategy(RuleConstant.AUTHORITY_BLACK);
            rule.setResource(restricted);
            rule.setLimitApp("fixture");
            AuthorityRuleManager.loadRules(List.of(rule));
            ContextUtil.enter("snapshot", "fixture");
            try {
                assertThatThrownBy(() -> SphU.entry(restricted).exit()).isInstanceOf(AuthorityException.class);
            } finally {
                ContextUtil.exit();
            }
            assertThat(resource(endpoint, breaker)).containsEntry("flowBlocked", 0L);
            assertThat(resource(endpoint, restricted)).containsEntry("flowBlocked", 0L);
        } finally {
            DegradeRuleManager.loadRules(previousDegrade);
            AuthorityRuleManager.loadRules(previousAuthority);
        }
    }

    /** 保留快照中的原始数值类型，确保缺少字段时不会误判为零。 */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> resource(SentinelSnapshotEndpoint endpoint, String name) {
        var rows = (List<Map<String, Object>>) endpoint.snapshot().get("resources");
        return rows.stream().filter(row -> name.equals(row.get("name"))).findFirst().orElseThrow();
    }

    /** 普通 OUT 未必是客户端，运行参数绝不写入目录。 */
    @Test
    void collectsRuntimeNodes() throws BlockException {
        var metadata = new SentinelResourceIntrospector();
        metadata.register(new SentinelResourceMetadata("reserve", SentinelResourceMetadata.Kind.CUSTOM,
            "SphU", null, null, null, List.of(0)));
        try (var endpoint = new SentinelSnapshotEndpoint(new MockEnvironment(), false, false, ignored -> Map.of(), () -> metadata)) {
            SphU.entry("GET:/stock/{sku}", ResourceTypeConstants.COMMON_WEB, EntryType.IN).exit();
            SphU.entry("inventory.fetch", ResourceTypeConstants.COMMON_RPC, EntryType.OUT).exit();
            SphU.entry("other").exit();
            SphU.entry("reserve", EntryType.OUT, 1, "never-expose").exit(1, "never-expose");
            SphU.entry("GET:/stock/234").exit();
            var result = new JsonMapper().valueToTree(endpoint.snapshot());
            assertThat(result.toString()).doesNotContain("never-expose", "/stock/234");
            assertThat(result.path("system").has("inboundQps")).isTrue();
            assertThat(result.path("truncated").asBoolean()).isTrue();
            assertThat(result.path("resourcesTruncated").asBoolean()).isTrue();
            assertThat(result.path("ruleDigests").size()).isEqualTo(result.path("types").size());
            var kinds = new java.util.HashMap<String, String>();
            for (var row : result.path("resources")) {
                kinds.put(row.path("name").asString(), row.path("metadata").path("kind").asString());
            }
            assertThat(kinds).containsAllEntriesOf(Map.of("GET:/stock/{sku}", "INBOUND", "inventory.fetch", "OUTBOUND",
                "other", "UNKNOWN", "reserve", "CUSTOM"));
        }
    }
}
