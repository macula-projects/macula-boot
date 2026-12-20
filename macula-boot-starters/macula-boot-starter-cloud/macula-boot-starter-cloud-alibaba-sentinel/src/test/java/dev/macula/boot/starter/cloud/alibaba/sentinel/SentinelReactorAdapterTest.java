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

import com.alibaba.csp.sentinel.slots.block.BlockException;
import com.alibaba.csp.sentinel.slots.block.flow.FlowRule;
import com.alibaba.csp.sentinel.slots.block.flow.FlowRuleManager;
import com.alibaba.csp.sentinel.slots.clusterbuilder.ClusterBuilderSlot;
import org.junit.jupiter.api.Test;
import reactor.core.Exceptions;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 验证显式 Reactor 保护只对订阅生效。
 *
 * @author Rain
 * @since 6.1.0
 */
class SentinelReactorAdapterTest {
    /** 每次订阅独立计数，错误、背压和取消保留原义。 */
    @Test
    void exitsOnCompletionErrorAndCancellation() {
        var adapter = new SentinelReactorAdapter(new SentinelResourceIntrospector.Adapters());
        var calls = new AtomicInteger();
        var guarded = adapter.protect("read", Mono.fromSupplier(calls::incrementAndGet));
        assertThat(calls).hasValue(0);
        assertThat(guarded.block()).isOne();
        assertThat(guarded.block()).isEqualTo(2);
        var failure = new IllegalArgumentException("fixture");
        assertThatThrownBy(() -> adapter.protect("read", Mono.error(failure)).block()).isSameAs(failure);
        assertThat(adapter.protect("read", Flux.range(1, 30)).take(2).collectList().block()).containsExactly(1, 2);
        var pending = adapter.protect("read", Flux.never()).subscribe();
        var node = ClusterBuilderSlot.getClusterNode("reactor.read");
        assertThat(node.curThreadNum()).isOne();
        pending.dispose();
        assertThat(node.curThreadNum()).isZero();
        var saved = FlowRuleManager.getRules();
        try {
            FlowRuleManager.loadRules(List.of(new FlowRule("reactor.read").setCount(0)));
            assertThatThrownBy(guarded::block).satisfies(error ->
                assertThat(Exceptions.unwrap(error)).isInstanceOf(BlockException.class));
            assertThat(calls).hasValue(2);
            assertThat(node.curThreadNum()).isZero();
        } finally {
            FlowRuleManager.loadRules(saved);
        }
    }
}
