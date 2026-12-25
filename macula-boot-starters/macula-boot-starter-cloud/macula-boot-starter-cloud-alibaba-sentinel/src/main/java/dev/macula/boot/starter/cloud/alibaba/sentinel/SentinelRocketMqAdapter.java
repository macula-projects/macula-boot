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
import com.alibaba.csp.sentinel.SphU;
import com.alibaba.csp.sentinel.Tracer;
import com.alibaba.csp.sentinel.slots.block.BlockException;

import java.util.regex.Pattern;

/**
 * 在监听器内部对一次消息消费进行准入，不修改容器提交、灰度和重试逻辑。
 *
 * @author Rain
 * @since 6.1.0
 */
public final class SentinelRocketMqAdapter {
    private static final Pattern COMPONENT = Pattern.compile("[a-zA-Z_][a-zA-Z0-9_-]{0,94}");
    private final SentinelResourceIntrospector.Adapters resources;

    /** 使用应用级的静态资源目录，不持有消息。 */
    SentinelRocketMqAdapter(SentinelResourceIntrospector.Adapters resources) {
        this.resources = resources;
    }

    /**
     * 在 onMessage 中调用。使用配置中的消费组和主题，禁止使用消息 ID、重试主题或消息体。
     *
     * @param group 固定消费组
     * @param topic 固定主题
     * @param listener 实际消费逻辑
     * @throws SentinelOperations.Rejected 被拒绝时向容器传播失败，不能确认消费成功
     */
    public void consume(String group, String topic, Runnable listener) {
        if (!COMPONENT.matcher(group).matches() || !COMPONENT.matcher(topic).matches()) {
            throw new IllegalArgumentException("Invalid RocketMQ resource");
        }
        String name = group + ":" + topic;
        resources.declare(name, SentinelResourceMetadata.Kind.CUSTOM, "RocketMQ");
        try (var entry = SphU.entry(name, EntryType.IN)) {
            try {
                listener.run();
            } catch (RuntimeException | Error failure) {
                Tracer.traceEntry(new IllegalStateException("Consumer failed"), entry);
                throw failure;
            }
        } catch (BlockException blocked) {
            throw new SentinelOperations.Rejected();
        }
    }
}
