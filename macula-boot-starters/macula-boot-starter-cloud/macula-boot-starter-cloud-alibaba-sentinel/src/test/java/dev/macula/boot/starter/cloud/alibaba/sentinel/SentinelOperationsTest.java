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

import com.alibaba.csp.sentinel.slots.block.flow.FlowRule;
import com.alibaba.csp.sentinel.slots.block.flow.FlowRuleManager;
import com.alibaba.csp.sentinel.slots.clusterbuilder.ClusterBuilderSlot;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClientException;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 检查出站保护的准入、脱敏和完成计数。
 *
 * @author Rain
 * @since 6.1.0
 */
class SentinelOperationsTest {
    /** 拒绝发生在请求之前，原样调用不访问规则。 */
    @Test
    void blocksBeforeCallingAndDoesNotExposeValues() {
        var calls = new AtomicInteger();
        var old = FlowRuleManager.getRules();
        try {
            FlowRuleManager.loadRules(List.of(new FlowRule("http.fixture.reject").setCount(0)));
            assertThatThrownBy(() -> SentinelOperations.enabled().rest("fixture.reject", calls::incrementAndGet))
                .isInstanceOf(RestClientException.class);
            assertThatThrownBy(() -> SentinelOperations.enabled().http("fixture.reject"))
                .isInstanceOfSatisfying(SentinelOperations.Rejected.class, error -> {
                    assertThat(error.degraded()).isFalse();
                    assertThat(error).hasNoCause();
                });
            assertThat(calls).hasValue(0);
            assertThat(SentinelOperations.direct().rest("fixture.reject", calls::incrementAndGet)).isEqualTo(1);
            assertThatThrownBy(() -> SentinelOperations.enabled().http("https://host/path?secret=value"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageNotContaining("secret");
        } finally {
            FlowRuleManager.loadRules(old);
        }
    }

    /** 业务将 HTTP 错误转换为返回值后仍要计错，正常未命中不算故障。 */
    @Test
    void countsFailuresOnceAndReleases() {
        var operations = SentinelOperations.enabled();
        try (var scope = operations.http("fixture.status")) {
            scope.response(503);
        }
        try (var scope = operations.http("fixture.status")) {
            scope.response(404);
        }
        assertThatThrownBy(() -> operations.rest("fixture.status", () -> {
            throw new RestClientException("fixture");
        })).isInstanceOf(RestClientException.class);
        var node = ClusterBuilderSlot.getClusterNode("http.fixture.status");
        assertThat(node.curThreadNum()).isZero();
        assertThat(node.totalException()).isEqualTo(2);
    }

    /** 异步请求与同步线程分离，重复完成不会重复累计。 */
    @Test
    void releasesAsyncScopeOnce() throws Exception {
        var operations = SentinelOperations.enabled();
        var scope = operations.asyncHttp("fixture.async");
        var node = ClusterBuilderSlot.getClusterNode("http.fixture.async");
        assertThat(node.curThreadNum()).isOne();
        java.util.concurrent.CompletableFuture.runAsync(scope::close).get();
        scope.close();
        assertThat(node.totalException()).isOne();
        assertThat(node.curThreadNum()).isZero();
    }
}
