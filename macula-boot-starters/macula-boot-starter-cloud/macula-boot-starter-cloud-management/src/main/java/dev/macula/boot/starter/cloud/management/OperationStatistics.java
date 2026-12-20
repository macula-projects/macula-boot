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

import dev.macula.boot.starter.cloud.management.DependencySnapshot.Details;
import dev.macula.boot.starter.cloud.management.DependencySnapshot.Operation;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 每进程每类单独限制模板数量。明细丢弃不影响依赖总计，取样时才排序。
 *
 * @author Macula
 * @since 6.1.0
 */
final class OperationStatistics {

    static final int MAX_LENGTH = 4096;
    private static final int TOP = 10;
    private static final int BYTE_BUDGET = 14 * 1024;
    private static final int ROW_OVERHEAD = 320;
    private static final Pattern REASON = Pattern.compile("(?:SELECT|UPDATE|INSERT|DELETE|REPLACE|SET|WITH|OTHER)"
        + " \\[(?:UNPARSED|UNSUPPORTED|TOO_LONG)\\]");
    private static final String IDENTIFIER = "[a-z_][a-z0-9_]{0,63}";
    private static final Pattern LEGACY_SQL = Pattern.compile("SELECT|UPDATE|INSERT|DELETE|OTHER|BATCH|INSERT INTO "
        + IDENTIFIER + " …|(?:SELECT … FROM " + IDENTIFIER + "|UPDATE " + IDENTIFIER + " SET …|DELETE FROM "
        + IDENTIFIER + ")(?: WHERE (?:…|" + IDENTIFIER + "(?: = \\?| IN \\(\\?\\))(?: AND …)?))?");
    private static final Comparator<Operation> ORDER = Comparator.comparingLong(Operation::totalNanos).reversed()
        .thenComparing(Operation::alias).thenComparing(Operation::template);
    private final Map<Key, Counter> rows = new HashMap<>();
    private boolean truncated;

    /** 只允许有界、无控制字符的文本，不在每次业务调用中重复解析 SQL。 */
    static boolean readable(String text) {
        return text != null && !text.isEmpty() && text.length() <= MAX_LENGTH
            && text.codePoints().noneMatch(c -> Character.isISOControl(c) || Character.getType(c) == Character.SURROGATE);
    }

    /** 读端按类型重新处理并比对，旧版汇总只接受原固定语法。 */
    static boolean valid(String kind, String template) {
        if (!readable(template)) {
            return false;
        }
        if ("DATABASE".equals(kind)) {
            return LEGACY_SQL.matcher(template).matches() || REASON.matcher(template).matches()
                || template.equals(SqlTemplate.of(template));
        }
        return "REDIS".equals(kind) && RedisKeyPattern.valid(template);
    }

    /** 输入已由采集点归一化。满额后继续维护已登记的组。 */
    synchronized void add(String alias, String template, long elapsed, boolean failed) {
        Key key = new Key(alias, template);
        Counter counter = rows.get(key);
        if (counter == null) {
            if (rows.size() >= DependencyRegistry.LIMIT) {
                truncated = true;
                return;
            }
            counter = new Counter();
            rows.put(key, counter);
        }
        counter.calls++;
        if (failed) {
            counter.failures++;
        }
        counter.total += elapsed;
        counter.max = Math.max(counter.max, elapsed);
    }

    /** 每类取耗时前十，按实际 UTF-8 和 JSON 转义预留独立预算。达到上限时不切断语句或凭据。 */
    Details snapshot() {
        List<Operation> operations = new ArrayList<>();
        boolean partial;
        synchronized (this) {
            rows.forEach((key, c) -> operations.add(new Operation(key.alias(), key.template(), c.calls,
                c.failures, c.total, c.max)));
            partial = truncated || rows.size() > TOP;
        }
        operations.sort(ORDER);
        int remaining = BYTE_BUDGET;
        int size = 0;
        for (Operation row : operations) {
            String text = row.template();
            remaining -= ROW_OVERHEAD + text.getBytes(StandardCharsets.UTF_8).length;
            remaining -= (int) text.chars().filter(c -> c == '"' || c == '\\').count();
            if (remaining < 0 || size == TOP) {
                partial = true;
                break;
            }
            size++;
            partial |= text.endsWith(" [TOO_LONG]");
        }
        return new Details(List.copyOf(operations.subList(0, size)), partial);
    }

    /**
     * 不同客户端即使执行相同模板也分开统计。
     *
     * @since 6.1.0
     */
    private record Key(String alias, String template) {
    }

    /**
     * 在所属统计器锁内更新，保证同一行取样的一致性。
     *
     * @since 6.1.0
     */
    private static final class Counter {
        private long calls;
        private long failures;
        private long total;
        private long max;
    }
}
