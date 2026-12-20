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

import com.alibaba.csp.sentinel.context.Context;
import com.alibaba.csp.sentinel.node.ClusterNode;
import com.alibaba.csp.sentinel.node.DefaultNode;
import com.alibaba.csp.sentinel.slotchain.ProcessorSlotEntryCallback;
import com.alibaba.csp.sentinel.slotchain.ResourceWrapper;
import com.alibaba.csp.sentinel.slots.block.BlockException;
import com.alibaba.csp.sentinel.slots.block.flow.FlowException;
import com.alibaba.csp.sentinel.slots.block.flow.param.ParamFlowException;
import com.alibaba.csp.sentinel.slots.statistic.StatisticSlotCallbackRegistry;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;

/**
 * 按 Sentinel 的资源节点累计快照端点存活期间观测到的限流请求数。
 *
 * @author Macula
 * @since 6.1.0
 */
final class SentinelFlowCounter implements ProcessorSlotEntryCallback<DefaultNode>, AutoCloseable {
    private final String key;
    private final boolean paramFlow;
    private final Map<ClusterNode, LongAdder> counts = new ConcurrentHashMap<>();

    /**
     * 使用端点专属标识注册，允许同一进程内的多个上下文独立关闭。
     *
     * @param key 本端点的唯一标识
     * @param paramFlow 是否安装了可选的热点参数流控模块
     */
    SentinelFlowCounter(String key, boolean paramFlow) {
        this.key = key;
        this.paramFlow = paramFlow;
        StatisticSlotCallbackRegistry.addEntryCallback(key, this);
    }

    /** 放行事件无需计数，也不为其分配计数器。 */
    @Override
    public void onPass(Context context, ResourceWrapper resource, DefaultNode node, int count, Object... args) {
    }

    /**
     * 仅累计普通流控、热点参数和网关流控拒绝的请求。熔断、来源控制和系统保护均排除。
     *
     * @param ex Sentinel 判定的阻断原因
     * @param count 本次受限的请求数，批量申请时可能大于一
     */
    @Override
    public void onBlocked(BlockException ex, Context context, ResourceWrapper resource, DefaultNode node, int count, Object... args) {
        // 网关规则也通过 ParamFlowException 拒绝请求。无热点模块时不能解析该可选类型。
        if (count > 0 && (ex instanceof FlowException || paramFlow && ex instanceof ParamFlowException)) {
            // 复用 Sentinel 有上限的资源节点，跨调用上下文只记一次，不保留异常、参数或来源。
            var cluster = node.getClusterNode();
            if (cluster != null) {
                counts.computeIfAbsent(cluster, ignored -> new LongAdder()).add(count);
            }
        }
    }

    /** 回调若被外部移除，快照不再返回陈旧计数或伪零值。 */
    boolean registered() {
        return StatisticSlotCallbackRegistry.getEntryCallbacks().contains(this);
    }

    /** 返回当前节点自注册以来累计的受限请求数，读取不重置。 */
    long count(ClusterNode node) {
        var total = counts.get(node);
        return total == null ? 0L : total.sum();
    }

    /** 只注销本端点自己的回调，其他监控扩展继续接收事件。 */
    @Override
    public void close() {
        StatisticSlotCallbackRegistry.removeEntryCallback(key);
    }
}
