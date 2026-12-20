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

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * 按客户端别名归集依赖。限制维度和标签长度，禁止用地址或调用参数作为维度。
 *
 * @author Macula
 * @since 6.1.0
 */
public class DependencyRegistry {

    static final int LIMIT = 128;
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_][A-Za-z0-9_.-]{0,95}");
    private static final Pattern NUMERIC = Pattern.compile("[0-9.]+");
    private static final Set<String> KINDS = Set.of("DATABASE", "REDIS", "ROCKETMQ_SEND", "ROCKETMQ_CONSUME",
        "FEIGN", "GATEWAY");
    private static final String CONFIGURED = "CONFIGURED";
    private final String bootId = UUID.randomUUID().toString();
    private final String service;
    private final ConcurrentMap<Key, Meter> rows = new ConcurrentHashMap<>();
    private final List<Runnable> gauges = new CopyOnWriteArrayList<>();
    private final OperationStatistics database = new OperationStatistics();
    private final OperationStatistics redis = new OperationStatistics();
    private volatile boolean truncated;

    /** 允许应用提供自有注册表。 */
    public DependencyRegistry() {
        this("");
    }

    /** 服务标识必须是可公开的逻辑名称。 */
    public DependencyRegistry(String service) {
        this.service = validName(service) ? service : "";
    }

    /** 消除地址、占位符和超长名称，调用方只应传入非敏感的逻辑名。 */
    public static boolean validName(String value) {
        return value != null && NAME.matcher(value).matches() && !NUMERIC.matcher(value).matches();
    }

    /** 标明上游只提供了部分关系，不能将其当成全量拓扑。 */
    void markTruncated() {
        truncated = true;
    }

    /** 添加被动读数回调。禁止在回调里建立连接或触发实际业务调用。 */
    public void refreshOnSnapshot(Runnable refresh) {
        if (gauges.size() < LIMIT) {
            gauges.add(refresh);
        } else {
            truncated = true;
        }
    }

    /** 声明或生效配置不等同于已经发生的请求。 */
    public void declare(String kind, String alias, String target, String source) {
        meter(kind, alias, target, "DECLARED".equals(source) ? "DECLARED" : CONFIGURED);
    }

    /** 每次完成只记录一份终态，采样端利用单调累加值计算窗口指标。 */
    public void record(String kind, String alias, String target, long elapsedNanos, boolean failed) {
        Meter meter = meter(kind, alias, target, CONFIGURED);
        if (meter != null && elapsedNanos >= 0) {
            meter.add(elapsedNanos, failed);
        }
    }

    /** 采集器先记录完整总数，明细独立限量，只接受采集器已处理的语句或键。 */
    void operation(String kind, String alias, String template, long elapsed, boolean failed) {
        if (elapsed >= 0 && validName(alias) && rows.containsKey(new Key(kind, alias, ""))
            && ("DATABASE".equals(kind) || "REDIS".equals(kind)) && OperationStatistics.readable(template)) {
            ("DATABASE".equals(kind) ? database : redis).add(alias, template, elapsed, failed);
        }
    }

    /** 将一次消费回调的终态、重投条数和耗时区间作为同一次计量提交。 */
    void consume(String alias, long elapsedNanos, boolean failed, Integer redeliveries) {
        Meter meter = meter("ROCKETMQ_CONSUME", alias, "", CONFIGURED);
        if (meter != null && elapsedNanos >= 0) {
            meter.consume(elapsedNanos, failed, redeliveries);
        }
    }

    /** 路由刷新后移除失效的关系。 */
    public void remove(String kind, String alias, String target) {
        rows.remove(new Key(kind, alias, target));
    }

    /** 连接池只采集此刻的值，缺少读数时不伪造为 0。 */
    public void pool(String alias, int active, int max, int waiting) {
        pool(alias, active, max, waiting, null);
    }

    /** 同一采样周期一次替换池状态，避免将上一次采集的空闲连接与当前读数混合。 */
    void pool(String alias, int active, int max, int waiting, DependencySnapshot.Pool details) {
        Meter meter = meter("DATABASE", alias, "", CONFIGURED);
        if (meter != null) {
            meter.pool = new Pool(active, max, waiting, details);
        }
    }

    /** 只读取既有 Redisson 的本地计数，不向 Redis 发送命令。 */
    void redis(String alias, DependencySnapshot.Redis details) {
        Meter meter = meter("REDIS", alias, "", CONFIGURED);
        if (meter != null) {
            meter.redis = details;
        }
    }

    /** 仅首次登记需要串行检查容量，正常调用不会竞争全局锁。 */
    private Meter meter(String kind, String alias, String target, String source) {
        boolean remote = "FEIGN".equals(kind) || "GATEWAY".equals(kind);
        if (kind == null || !KINDS.contains(kind) || !validName(alias)
            || !(remote ? validName(target) : "".equals(target))) {
            return null;
        }
        var key = new Key(kind, alias, target);
        Meter existing = rows.get(key);
        if (existing != null) {
            return existing;
        }
        synchronized (rows) {
            if (rows.size() >= LIMIT && !rows.containsKey(key)) {
                truncated = true;
                return null;
            }
            return rows.computeIfAbsent(key, k -> new Meter(source));
        }
    }

    /** 默认快照仅传送摘要，供拓扑与旧调用方使用。 */
    public DependencySnapshot snapshot() {
        return snapshot(false);
    }

    /** 明细先于摘要取样，避免并发完成的明细数超过对应摘要。仪表采样故障不影响其他依赖。 */
    public synchronized DependencySnapshot snapshot(boolean details) {
        if (!gauges.isEmpty()) {
            rows.values().forEach(row -> {
                row.pool = null;
                row.redis = null;
            });
        }
        boolean partial = false;
        for (var refresh : gauges) {
            try {
                refresh.run();
            } catch (RuntimeException ignored) {
                partial = true;
            }
        }
        var databaseDetails = details ? database.snapshot() : null;
        var redisDetails = details ? redis.snapshot() : null;
        var data = new ArrayList<DependencySnapshot.Entry>();
        rows.forEach((key, row) -> data.add(row.entry(key)));
        return new DependencySnapshot(service, bootId, Instant.now(), truncated, partial, List.copyOf(data),
            databaseDetails, redisDetails);
    }

    /**
     * 不按方法、URL 或参数拆分。
     *
     * @since 6.1.0
     */
    private record Key(String kind, String alias, String target) {
    }

    /**
     * 同一次读取的连接数。
     *
     * @since 6.1.0
     */
    private record Pool(int active, int max, int waiting, DependencySnapshot.Pool details) {
    }

    /**
     * 三个累计值在同一临界区更新，保证失败次数与请求数处于同一采样点。
     *
     * @since 6.1.0
     */
    private static final class Meter {
        private static final long TEN_MS = TimeUnit.MILLISECONDS.toNanos(10);
        private static final long HUNDRED_MS = TimeUnit.MILLISECONDS.toNanos(100);
        private static final long ONE_SECOND = TimeUnit.SECONDS.toNanos(1);
        private final String source;
        private volatile Pool pool;
        private volatile DependencySnapshot.Redis redis;
        private long redeliveries;
        private boolean missingDeliveryCount;
        private long upTo10Ms;
        private long upTo100Ms;
        private long upTo1s;
        private long over1s;
        private long calls;
        private long failures;
        private long nanos;

        /** 没有调用时保留配置或声明的来源。 */
        private Meter(String source) {
            this.source = source;
        }

        /** 累加完成量与耗时。 */
        private synchronized void add(long elapsed, boolean failed) {
            calls++;
            if (failed) {
                failures++;
            }
            nanos += elapsed;
        }

        /** 按结束时刻计入一个区间。任一批次缺失重投信息时不输出误导性的累计值。 */
        private synchronized void consume(long elapsed, boolean failed, Integer retried) {
            add(elapsed, failed);
            if (retried == null) {
                missingDeliveryCount = true;
            } else {
                redeliveries += retried;
            }
            if (elapsed <= TEN_MS) {
                upTo10Ms++;
            } else if (elapsed <= HUNDRED_MS) {
                upTo100Ms++;
            } else if (elapsed <= ONE_SECOND) {
                upTo1s++;
            } else {
                over1s++;
            }
        }

        /** 在同一快照中区分瞬时池读数、通道和累计调用。 */
        private synchronized DependencySnapshot.Entry entry(Key key) {
            Pool gauge = pool;
            DependencySnapshot.Consumption consumption = null;
            if ("ROCKETMQ_CONSUME".equals(key.kind()) && upTo10Ms + upTo100Ms + upTo1s + over1s == calls) {
                consumption = new DependencySnapshot.Consumption(missingDeliveryCount ? null : redeliveries,
                    upTo10Ms, upTo100Ms, upTo1s, over1s);
            }
            return new DependencySnapshot.Entry(key.kind(), key.alias(), key.target(), calls > 0 ? "OBSERVED" : source,
                calls, failures, nanos, gauge == null ? null : gauge.active(), gauge == null ? null : gauge.max(),
                gauge == null ? null : gauge.waiting(), gauge == null ? null : gauge.details(), redis, consumption);
        }
    }
}
