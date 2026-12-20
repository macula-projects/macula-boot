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
import org.apache.rocketmq.spring.core.RocketMQListener;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 以真实监听器接口核对消费结果，无需连接消息服务器。
 *
 * @author Rain
 * @since 6.1.0
 */
class SentinelRocketMqAdapterTest {
    /** 拒绝和业务失败都交回监听容器，不确认消费。 */
    @Test
    void propagatesFailureAndBlocksBeforeDelivery() {
        var resources = new SentinelResourceIntrospector.Adapters();
        var adapter = new SentinelRocketMqAdapter(resources);
        var calls = new AtomicInteger();
        var failure = new IllegalStateException("fixture");
        RocketMQListener<String> listener = message -> adapter.consume("stock", "events", () -> {
            if (calls.incrementAndGet() == 2) {
                throw failure;
            }
        });
        var saved = FlowRuleManager.getRules();
        try {
            listener.onMessage("one");
            assertThatThrownBy(() -> listener.onMessage("two")).isSameAs(failure);
            assertThat(resources.find("stock:events").kind()).isEqualTo(SentinelResourceMetadata.Kind.CUSTOM);
            FlowRuleManager.loadRules(List.of(new FlowRule("stock:events").setCount(0)));
            assertThatThrownBy(() -> listener.onMessage("three")).isInstanceOf(SentinelOperations.Rejected.class);
            assertThat(calls).hasValue(2);
            assertThat(ClusterBuilderSlot.getClusterNode("stock:events").curThreadNum()).isZero();
            assertThatThrownBy(() -> adapter.consume("stock", "events:message", () -> { }))
                .isInstanceOf(IllegalArgumentException.class);
        } finally {
            FlowRuleManager.loadRules(saved);
        }
    }
}
