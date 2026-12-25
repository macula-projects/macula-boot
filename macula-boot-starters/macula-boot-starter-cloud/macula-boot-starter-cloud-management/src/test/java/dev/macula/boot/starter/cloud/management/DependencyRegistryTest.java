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

import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 验证有限维度、来源切换和同一池的实时读数。
 *
 * @author Macula
 * @since 6.1.0
 */
class DependencyRegistryTest {
    /** 两种明细独立限量，默认快照不携带明细，最大规模仍在管理 HTTP 限制内。 */
    @Test
    void keepsSummaryCompactAndDetailsBounded() {
        var registry = new DependencyRegistry("service");
        for (int i = 0; i < DependencyRegistry.LIMIT; i++) {
            String kind = i % 2 == 0 ? "DATABASE" : "REDIS";
            String alias = "instance" + "a".repeat(84) + i;
            registry.record(kind, alias, "", i, false);
            registry.operation(kind, alias, i % 2 == 0 ? "SELECT name FROM users WHERE id = ?"
                : "GET macula:cloud:system:apps:" + i, i, false);
        }
        var json = new ObjectMapper();
        assertThat(json.writeValueAsString(registry.snapshot())).doesNotContain("Operations", "template");
        var details = registry.snapshot(true);
        assertThat(details.databaseOperations().operations()).hasSize(10);
        assertThat(details.redisOperations().operations()).hasSize(10);
        assertThat(details.databaseOperations().truncated()).isTrue();
        assertThat(details.truncated()).isFalse();
        assertThat(json.writeValueAsBytes(details)).hasSizeLessThan(128 * 1024);
    }

    /** 多字节长行超出响应预算时，保留完整的高耗时行且不影响摘要。 */
    @Test
    void truncatesOnlyDetailsWhenTextExceedsBudget() {
        var registry = new DependencyRegistry("service");
        for (int i = 0; i < 10; i++) {
            registry.record("REDIS", "cache", "", i, false);
            registry.operation("REDIS", "cache", "GET " + "键".repeat(4050) + i, i, false);
        }
        var details = registry.snapshot(true);
        assertThat(details.redisOperations().operations()).singleElement()
            .satisfies(row -> assertThat(row.template()).endsWith("9"));
        assertThat(details.redisOperations().truncated()).isTrue();
        assertThat(details.entries().get(0).calls()).isEqualTo(10);
        assertThat(new ObjectMapper().writeValueAsBytes(details)).hasSizeLessThan(128 * 1024);
    }

    /** 声明本身不能当作调用，观测后不能退回声明。 */
    @Test
    void aggregatesWithoutRepeatingDeclarations() {
        var registry = new DependencyRegistry();
        registry.declare("FEIGN", "accounts", "system", "DECLARED");
        assertThat(registry.snapshot().entries().get(0).source()).isEqualTo("DECLARED");
        registry.record("FEIGN", "accounts", "system", 40, true);
        registry.record("FEIGN", "accounts", "system", 10, false);
        registry.declare("FEIGN", "accounts", "system", "DECLARED");
        var entry = registry.snapshot().entries().get(0);
        assertThat(entry.source()).isEqualTo("OBSERVED");
        assertThat(entry.calls()).isEqualTo(2);
        assertThat(entry.totalNanos()).isEqualTo(50);
        assertThat(entry.failures()).isOne();
        registry.remove("FEIGN", "accounts", "system");
        assertThat(registry.snapshot().entries()).isEmpty();
    }

    /** 非法维度不能占用容量，超额信息可见且不会无限保留。 */
    @Test
    void rejectsInvalidDimensionsAndLimitsCardinality() {
        var registry = new DependencyRegistry();
        for (String key : new String[] {"a:b", "a@b", "GET /a", "10.0.0.1", "https://a", "42"}) {
            registry.record("FEIGN", "client", key, 0, false);
        }
        assertThat(registry.snapshot().entries()).isEmpty();
        for (int n = 0; n < 300; n++) {
            registry.record("REDIS", "client" + n, "", 1, false);
        }
        assertThat(registry.snapshot().entries()).hasSize(128);
        assertThat(registry.snapshot().truncated()).isTrue();
    }

    /** 池采样异常后避免复用旧的活跃连接数。 */
    @Test
    void keepsStableBootIdAndRefreshesGauges() {
        var registry = new DependencyRegistry();
        var up = new java.util.concurrent.atomic.AtomicBoolean(true);
        registry.refreshOnSnapshot(() -> {
            if (!up.getAndSet(false)) {
                throw new IllegalStateException();
            }
            registry.pool("main", 3, 8, 1);
        });
        var first = registry.snapshot();
        assertThat(first.entries().get(0).active()).isEqualTo(3);
        var next = registry.snapshot();
        assertThat(next.bootId()).isEqualTo(first.bootId());
        assertThat(next.partial()).isTrue();
        assertThat(next.entries().get(0).active()).isNull();
    }

    /** 消费耗时区间按纳秒精确划分，每次重投消息按实际条数统计。 */
    @Test
    void countsEachConsumptionInOneBucket() {
        var registry = new DependencyRegistry();
        for (long elapsed : new long[] {0, 10_000_000, 10_000_001, 100_000_000, 100_000_001, 1_000_000_000, 1_000_000_001}) {
            registry.consume("listener", elapsed, false, 1);
        }
        var row = registry.snapshot().entries().get(0);
        assertThat(row.calls()).isEqualTo(7);
        assertThat(row.consumption()).isEqualTo(new DependencySnapshot.Consumption(7L, 2L, 2L, 2L, 1L));
        assertThat(row.pool()).isNull();
        assertThat(row.redis()).isNull();
        registry.consume("listener", 1, true, null);
        var partial = registry.snapshot().entries().get(0);
        assertThat(partial.consumption().redeliveries()).isNull();
        assertThat(partial.consumption().upTo10Ms()).isEqualTo(3);
    }
}
