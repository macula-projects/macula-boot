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
import com.alibaba.csp.sentinel.context.Context;
import com.alibaba.csp.sentinel.node.ClusterNode;
import com.alibaba.csp.sentinel.node.DefaultNode;
import com.alibaba.csp.sentinel.slotchain.ProcessorSlotExitCallback;
import com.alibaba.csp.sentinel.slotchain.ResourceWrapper;
import com.alibaba.csp.sentinel.slots.statistic.StatisticSlotCallbackRegistry;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 记录管理端点存活期间完成的出站调用，不依赖页面轮询或 Sentinel 的滚动统计窗口。
 *
 * @author Macula
 * @since 6.1.0
 */
final class SentinelOutboundCounter implements ProcessorSlotExitCallback, AutoCloseable {
    private final Map<ClusterNode, Totals> nodes = new ConcurrentHashMap<>();
    private final String key;
    private final int limit;

    /** 随快照端点注册。限制保留的资源节点数，不按请求参数或上下文建表。 */
    SentinelOutboundCounter(String key, int limit) {
        this.key = key;
        this.limit = limit;
        StatisticSlotCallbackRegistry.addExitCallback(key, this);
    }

    /**
     * 同一节点的成功数、异常数和最后一次耗时必须来自同一快照。
     *
     * @since 6.1.0
     */
    private static final class Totals {
        private long success;
        private long errors;
        private long completedAt;
        private long duration;

        /** 以完成时间决定先后，避免较早完成的回调晚到时覆盖最新耗时。 */
        synchronized void complete(boolean failed, long at, long elapsed) {
            if (failed) {
                errors++;
            } else {
                success++;
            }
            if (at >= completedAt) {
                completedAt = at;
                duration = elapsed;
            }
        }

        /** 长整型次数按十进制文本传输，浏览器据此无损计算总数。 */
        synchronized Map<String, Object> snapshot() {
            if (completedAt == 0) {
                return Map.of();
            }
            return Map.of("successCount", Long.toString(success), "exceptionCount", Long.toString(errors),
                "lastCompletedAt", completedAt, "lastDurationMs", duration);
        }
    }

    /**
     * 退出回调也会收到被阻断的请求。仅在 Sentinel 已记录完成时间后计一次调用，
     * 不把申请的令牌数当成执行次数，不持有异常或请求参数。
     */
    @Override
    public void onExit(Context context, ResourceWrapper resource, int count, Object... args) {
        try {
            if (resource.getEntryType() == EntryType.OUT) {
                recordCompletion(context, resource);
            }
        } catch (RuntimeException ignored) {
            // StatisticSlot 不隔离观察器异常。丢弃本次样本，不中断其余退出逻辑，也不记录请求上下文。
        }
    }

    /** 仅使用原调用节点已完成的执行信息，异步退出与同步退出采用相同口径。 */
    private void recordCompletion(Context context, ResourceWrapper resource) {
        var entry = context.getCurEntry();
        if (entry == null || entry.getBlockError() != null || !(entry.getCurNode() instanceof DefaultNode node)) {
            return;
        }
        var cluster = node.getClusterNode();
        long at = entry.getCompleteTimestamp();
        long start = entry.getCreateTimestamp();
        if (cluster == null || cluster.getResourceType() != resource.getResourceType() || start <= 0 || at < start) {
            return;
        }
        var totals = nodes.get(cluster);
        if (totals == null) {
            totals = register(cluster);
        }
        if (totals != null) {
            totals.complete(entry.getError() != null, at, at - start);
        }
    }

    /** 仅首次观测时锁定配额，超限后保留已有累计值，不挤掉旧节点或伪造零值。 */
    private synchronized Totals register(ClusterNode node) {
        if (nodes.size() >= limit) {
            return nodes.get(node);
        }
        return nodes.computeIfAbsent(node, ignored -> new Totals());
    }

    /** 不对未观测、被截断或已失去回调的资源提供累计数据。 */
    Map<String, Object> snapshot(ClusterNode node) {
        var totals = nodes.get(node);
        return totals != null && StatisticSlotCallbackRegistry.getExitCallbacks().contains(this)
            ? totals.snapshot() : Map.of();
    }

    /** 只撤销本端点注册的观察器。 */
    @Override
    public void close() {
        StatisticSlotCallbackRegistry.removeExitCallback(key);
        nodes.clear();
    }
}
