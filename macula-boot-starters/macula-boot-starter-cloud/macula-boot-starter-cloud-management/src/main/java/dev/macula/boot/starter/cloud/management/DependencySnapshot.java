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

package dev.macula.boot.starter.cloud.management;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;
import java.util.List;

/**
 * 只读依赖快照。摘要按逻辑依赖分组，显式请求的操作明细可包含普通业务标识。
 *
 * @author Macula
 * @since 6.1.0
 */
public record DependencySnapshot(String service, String bootId, Instant sampledAt, boolean truncated, boolean partial,
                                 List<Entry> entries, @JsonInclude(JsonInclude.Include.NON_NULL) Details databaseOperations,
                                 @JsonInclude(JsonInclude.Include.NON_NULL) Details redisOperations) {

    /** 不要求旧采集端或摘要探针构造操作明细。 */
    public DependencySnapshot(String service, String bootId, Instant sampledAt, boolean truncated, boolean partial,
                              List<Entry> entries) {
        this(service, bootId, sampledAt, truncated, partial, entries, null, null);
    }

    /**
     * 按总耗时降序排列，字段缺省表示不提供明细，空列表表示尚无调用。
     *
     * @since 6.1.0
     */
    public record Details(List<Operation> operations, boolean truncated) {
    }

    /**
     * 从当前进程启动累计的操作统计，只携带已处理的 SQL 或 Redis Key，不携带绑定参数、Value 或返回结果。
     *
     * @since 6.1.0
     */
    public record Operation(String alias, String template, long calls, long failures, long totalNanos, long maxNanos) {

        /** 反序列化后重新核验固定类型、语句和键的凭据处理及累计量，禁止把未验证文本交给客户端。 */
        public boolean validFor(String kind) {
            return DependencyRegistry.validName(alias) && OperationStatistics.valid(kind, template)
                && calls > 0 && failures >= 0 && failures <= calls && totalNanos >= 0 && maxNanos >= 0
                && maxNanos <= totalNanos && maxNanos >= totalNanos / calls;
        }
    }

    /**
     * 进程内累计次数、耗时（纳秒）及当前连接数。池指标缺失时为 null。
     *
     * @since 6.1.0
     */
    public record Entry(String kind, String alias, String target, String source, long calls, long failures,
                        long totalNanos, Integer active, Integer max, Integer waiting,
                        Pool pool, Redis redis, Consumption consumption) {

        /** 原有采集端可以继续只提交基础统计，缺失的扩展读数不补零。 */
        public Entry(String kind, String alias, String target, String source, long calls, long failures,
                     long totalNanos, Integer active, Integer max, Integer waiting) {
            this(kind, alias, target, source, calls, failures, totalNanos, active, max, waiting, null, null, null);
        }
    }

    /**
     * Druid 已建立的空闲连接、活跃峰值和累计等待毫秒数。
     *
     * @since 6.1.0
     */
    public record Pool(Integer idle, Integer activePeak, Long waitMillis) {
    }

    /**
     * Redisson 未完成命令、当前通道和已恢复的节点连接次数。
     *
     * @since 6.1.0
     */
    public record Redis(Integer inFlight, Integer connections, Long reconnects) {
    }

    /**
     * 重投按消息条数计量，互斥的耗时区间按消费回调次数计量。
     *
     * @since 6.1.0
     */
    public record Consumption(Long redeliveries, Long upTo10Ms, Long upTo100Ms, Long upTo1s, Long over1s) {
    }
}
