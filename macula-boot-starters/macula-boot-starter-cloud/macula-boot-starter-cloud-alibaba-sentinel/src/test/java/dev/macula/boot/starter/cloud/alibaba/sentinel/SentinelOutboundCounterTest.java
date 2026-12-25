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

import com.alibaba.csp.sentinel.Entry;
import com.alibaba.csp.sentinel.EntryType;
import com.alibaba.csp.sentinel.ResourceTypeConstants;
import com.alibaba.csp.sentinel.context.Context;
import com.alibaba.csp.sentinel.node.ClusterNode;
import com.alibaba.csp.sentinel.node.DefaultNode;
import com.alibaba.csp.sentinel.slotchain.StringResourceWrapper;
import com.alibaba.csp.sentinel.slots.statistic.StatisticSlotCallbackRegistry;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 验证下游累计值在并发、回调乱序、资源上限和端点关闭时的边界。
 *
 * @author Macula
 * @since 6.1.0
 */
class SentinelOutboundCounterTest {
    private static final String KEY = "test-outbound";
    private static final String NAME = "http.fixture.departments";
    private final StringResourceWrapper resource = new StringResourceWrapper(NAME, EntryType.OUT, ResourceTypeConstants.COMMON_WEB);
    private final ClusterNode cluster = new ClusterNode(NAME, resource.getResourceType());

    /** 构造只含 Sentinel 退出证据的上下文，不依赖真实时间或业务请求。 */
    private Context completed(ClusterNode node, long at, long duration, boolean failed) {
        var current = new DefaultNode(resource, node);
        var entry = mock(Entry.class);
        when(entry.getCurNode()).thenReturn(current);
        when(entry.getCompleteTimestamp()).thenReturn(at);
        when(entry.getCreateTimestamp()).thenReturn(at - duration);
        when(entry.getError()).thenReturn(failed ? new IllegalStateException("private-error") : null);
        return new Context(current, NAME).setCurEntry(entry);
    }

    /** 统计读取失败不能阻断 Sentinel 退出链，也不能把失败的采样记作业务异常。 */
    @Test
    void ignoresObserverFailuresWithoutAffectingTheNextCall() {
        var broken = completed(cluster, 800, 66, false);
        when(broken.getCurEntry().getError()).thenThrow(new IllegalStateException("observation failed"));
        try (var counter = new SentinelOutboundCounter(KEY, 1)) {
            counter.onExit(broken, resource, 1);
            assertThat(counter.snapshot(cluster)).isEmpty();
            counter.onExit(completed(cluster, 900, 2, false), resource, 1);
            assertThat(counter.snapshot(cluster)).containsEntry("successCount", "1").containsEntry("exceptionCount", "0");
        }
    }

    /** 同一节点的并发回调各计一次，批量许可只代表一个执行，晚到事件不能替换更晚完成的耗时。 */
    @Test
    void pairsLatestDurationAndTimeAcrossConcurrentExits() {
        var success = completed(cluster, 2500, 0, false);
        var failed = completed(cluster, 2000, 20, true);
        try (var counter = new SentinelOutboundCounter(KEY, 1)) {
            IntStream.range(0, 200).parallel().forEach(i ->
                counter.onExit(i % 2 == 0 ? success : failed, resource, 3, "private-arg"));
            counter.onExit(failed, resource, 1);
            assertThat(counter.snapshot(cluster)).isEqualTo(Map.of(
                "successCount", "100", "exceptionCount", "101", "lastCompletedAt", 2500L, "lastDurationMs", 0L));
            counter.onExit(completed(cluster, 2800, 55, true), resource, 1);
            assertThat(counter.snapshot(cluster)).containsEntry("lastCompletedAt", 2800L).containsEntry("lastDurationMs", 55L);
        }
    }

    /** 不按名称混算不同节点，超限或回调已移除时不返回伪零，关闭不影响其他端点。 */
    @Test
    void boundsNodesAndIsolatesEndpointLifecycles() {
        var other = new ClusterNode(NAME, resource.getResourceType());
        try (var first = new SentinelOutboundCounter(KEY, 1);
             var second = new SentinelOutboundCounter(KEY + "-second", 1)) {
            var call = completed(cluster, 500, 60, false);
            first.onExit(call, resource, 1);
            first.onExit(completed(other, 600, 80, false), resource, 1);
            assertThat(first.snapshot(other)).isEmpty();
            assertThat(first.snapshot(cluster)).containsEntry("successCount", "1");
            assertThat(second.snapshot(cluster)).isEmpty();
            StatisticSlotCallbackRegistry.removeExitCallback(KEY);
            assertThat(first.snapshot(cluster)).isEmpty();
            second.onExit(call, resource, 1);
            assertThat(second.snapshot(cluster)).containsEntry("successCount", "1");
        }
        assertThat(StatisticSlotCallbackRegistry.removeExitCallback(KEY + "-second")).isNull();
    }
}
