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

import dev.macula.boot.constants.CacheConstants;
import io.netty.buffer.Unpooled;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 核对 SQL 和 Redis 操作明细的可见范围、凭据遮盖与聚合上限。
 *
 * @author Macula
 * @since 6.1.0
 */
@ExtendWith(OutputCaptureExtension.class)
class OperationStatisticsTest {

    /** 逐码点保留首尾，重复处理不会增加遮盖宽度。 */
    @Test
    void masksTheMiddleOnly() {
        assertThat(List.of("a", "ab", "abc", "abcd", "abcde", "abcdefgh", "abcdefghi", "中文🔑密码12345"))
            .extracting(OperationCredentialMask::middle)
            .containsExactly("*", "**", "a*c", "a*cd", "a**de", "abc**fgh", "ab****ghi", "中文🔑****345");
        assertThat(OperationCredentialMask.inline("task=hello&password=abcdefghi&stock=10"))
            .isEqualTo("task=hello&password=ab****ghi&stock=10");
        assertThat(OperationCredentialMask.inline("{\"clientSecret\":\"abcdefghij\",\"name\":\"ABC\"}"))
            .isEqualTo("{\"clientSecret\":\"abc****hij\",\"name\":\"ABC\"}");
        assertThat(OperationCredentialMask.inline("Bearer abcdefghij")).isEqualTo("Bearer abc****hij");
        assertThat(OperationCredentialMask.inline("token=Bearer abcdefghij")).isEqualTo("token=Bearer abc****hij");
        assertThat(OperationCredentialMask.redis("sessions:token:{abcdefghij}:meta"))
            .isEqualTo("sessions:token:{abc****hij}:meta");
    }

    /** 无映射、子查询、表别名、字符串与绑定占位符都保留，注释不能带出内容。 */
    @Test
    void keepsFullJdbcStatements() {
        var sql = SqlTemplate.of("/* remove-this */ select a.name, b.id from clients a join logs b on b.uid = a.id "
            + "where a.city = '上海' and b.id in (select id from calls where code = ?) and a.token = 'abcdefghi'");
        assertThat(sql).contains("a.name", "b.id", "JOIN logs", "a.city = '上海'", "FROM calls", "code = ?",
            "a.token = 'ab****ghi'").doesNotContain("remove-this", "abcdefghi");
        assertThat(OperationStatistics.valid("DATABASE", sql)).isTrue();
        assertThat(SqlTemplate.of("select 1")).isEqualTo("SELECT 1");
        assertThat(SqlTemplate.of("select * from x where username = 'alice' and token_type = 'bearer'"))
            .contains("username = 'alice'", "token_type = 'bearer'");
    }

    /** 密码长度判断使用普通数字阈值，不应合并不同查询。 */
    @Test
    void preservesLengthThresholds() {
        for (String function : List.of("length", "CHAR_LENGTH", "CHARACTER_LENGTH", "OCTET_LENGTH", "BIT_LENGTH")) {
            String prefix = "SELECT * FROM users WHERE " + function + "(password) > ";
            assertThat(SqlTemplate.of(prefix + "8")).contains("> 8").isNotEqualTo(SqlTemplate.of(prefix + "9"));
        }
    }

    /** 函数、行值与子查询仍按列定位，采集和治理端复核使用相同的脱敏结果。 */
    @Test
    void masksWrappedAndProjectedCredentials() {
        for (String statement : List.of(
            "SELECT name FROM users WHERE lower(password) = 'abcdefghi' AND name = 'alice'",
            "SELECT name FROM users WHERE 'abcdefghi' = trim(lower(t.token)) AND name = 'alice'",
            "SELECT name FROM users WHERE token IN (SELECT 'abcdefghi' FROM t WHERE name = 'alice')",
            "SELECT name FROM users WHERE (name, token) IN (('alice', 'abcdefghi'), ('bob', '123456789'))",
            "SELECT name FROM users WHERE (name, sk) NOT IN (SELECT 'alice', 'abcdefghi' UNION ALL SELECT 'bob', '123456789')")) {
            assertThat(OperationStatistics.valid("DATABASE", statement)).isFalse();
            String rendered = SqlTemplate.of(statement);
            assertThat(rendered).as(statement).contains("alice", "ab****ghi").doesNotContain("abcdefghi", "123456789");
            assertThat(OperationStatistics.valid("DATABASE", rendered)).as(rendered).isTrue();
        }
        assertThat(SqlTemplate.of("SELECT * FROM users WHERE lower(name) IN ('alice', 'bob')"))
            .contains("'alice'", "'bob'");
    }

    /** 验证多行列序、别名、逆向比较、转义和敏感表达式。 */
    @Test
    void handlesCredentialPositions() {
        for (String statement : List.of(
            "UPDATE account SET name = 'alice', password = 'abcdefghi' WHERE id = 9",
            "SELECT 'abcdefghi' AS apiKey, 'alice' AS username",
            "SELECT * FROM account WHERE 'abcdefghi' = a.refresh_token AND name = 'alice'",
            "DELETE FROM account WHERE ak IN ('abcdefghi', '123456789') AND name = 'alice'",
            "INSERT INTO users (name, sk) VALUES ('alice', 'abcdefghi'), ('bob', '123456789')",
            "INSERT INTO users (name, access_key_id) SELECT 'alice', 'abcdefghi'",
            "REPLACE INTO users (name, secret_key) VALUES ('alice', 'abcdefghi')",
            "UPDATE users SET pwd = 'ab''defghi', name = 'alice'",
            "SELECT * FROM account WHERE jwt BETWEEN 'abcdefghi' AND '123456789' AND name = 'alice'")) {
            String rendered = SqlTemplate.of(statement);
            assertThat(rendered).as(statement).contains("alice", "ab****ghi").doesNotContain("abcdefghi", "123456789");
            assertThat(OperationStatistics.valid("DATABASE", rendered)).as(rendered).isTrue();
        }
        assertThat(SqlTemplate.of("UPDATE t SET password = concat('x', 'secret-value'), age = 3"))
            .contains("password = ?", "age = 3").doesNotContain("secret-value");
        assertThat(SqlTemplate.of("UPDATE t SET password = ?, age = 3")).contains("password = ?");
        assertThat(SqlTemplate.of("SELECT 'token=abcdefghi' AS config")).contains("token=ab****ghi");
    }

    /** 对畸形或超限语句只返回原因，不把异常里的内容带回管理端或日志。 */
    @Test
    void handlesInvalidInput(CapturedOutput output) {
        assertThat(SqlTemplate.of("select 'broken-input")).isEqualTo("SELECT [UNPARSED]");
        assertThat(SqlTemplate.of("select 1; select 'broken-input'")).isEqualTo("SELECT [UNPARSED]");
        assertThat(SqlTemplate.of("select " + "a".repeat(4096))).isEqualTo("SELECT [TOO_LONG]");
        assertThat(output.getAll()).doesNotContain("broken-input");
        assertThat(OperationStatistics.valid("DATABASE", "SELECT * FROM foo WHERE token = 'abcdefghi'")).isFalse();
        assertThat(OperationStatistics.valid("DATABASE", "SELECT … FROM foo WHERE id = ?")).isTrue();
        assertThat(OperationStatistics.valid("DATABASE", "SELECT 1\npassword")).isFalse();
    }

    /** 未登记的 UTF-8 Key 和非零起始位置的缓冲区都能显示，不访问字段和值。 */
    @Test
    void readsUtf8KeysWithoutChangingTheBuffer() {
        String key = "订单:租户2:123";
        var buffer = Unpooled.copiedBuffer("!" + key, StandardCharsets.UTF_8).readerIndex(1);
        try {
            for (var argument : new Object[] {buffer, key, key.getBytes(StandardCharsets.UTF_8)}) {
                String result = RedisKeyPattern.of("HSET", new Object[] {argument, "private-field", "private-value"});
                assertThat(result).isEqualTo("HSET " + key);
                assertThat(OperationStatistics.valid("REDIS", result)).isTrue();
            }
            assertThat(buffer.readerIndex()).isOne();
            assertThat(buffer.refCnt()).isOne();
        } finally {
            buffer.release();
        }
        assertThat(RedisKeyPattern.of("GET", new Object[] {buffer})).isEqualTo("GET [BINARY]");
        assertThat(RedisKeyPattern.of("GET", new Object[] {new byte[] {-1, 0}})).isEqualTo("GET [BINARY]");
        assertThat(RedisKeyPattern.of("KEYS", new Object[] {"private"})).isEqualTo("KEYS [NO_KEY]");
        assertThat(RedisKeyPattern.of("unknown", new Object[] {"private"})).isEqualTo("OTHER [UNSUPPORTED]");
    }

    /** 多键按协议定位，不能把参数、脚本或指纹当成键。 */
    @Test
    void extractsOnlyKeysFromCompoundCommands() {
        for (String name : List.of("EVAL", "EVALSHA")) {
            for (var count : new Object[] {2, 2L, "2", new byte[] {'2'}}) {
                var result = RedisKeyPattern.of(name, new Object[] {"script", count, "orders:1", "token:abcdefghi", "arg"});
                assertThat(result).isEqualTo(name + " orders:1 | token:ab****ghi");
                assertThat(OperationStatistics.valid("REDIS", result)).isTrue();
            }
            assertThat(RedisKeyPattern.of(name, new Object[] {"script", 0, "arg"})).endsWith("[NO_KEY]");
            assertThat(RedisKeyPattern.of(name, new Object[] {"script", 3, "arg"})).endsWith("[UNSUPPORTED]");
        }
        assertThat(RedisKeyPattern.of("MSET", new Object[] {"first", "value", "second", "value"}))
            .isEqualTo("MSET first | second");
        assertThat(RedisKeyPattern.of("DEL", new Object[] {"one", "two"})).isEqualTo("DEL one | two");
        assertThat(RedisKeyPattern.of("GET", new Object[] {"one | two"})).isEqualTo("GET one | two");
        assertThat(OperationStatistics.valid("REDIS", "GET one | two")).isTrue();
        assertThat(RedisKeyPattern.of("GET", new Object[] {"x".repeat(4097)})).isEqualTo("GET [TOO_LONG]");
        assertThat(OperationStatistics.valid("REDIS", "MGET first | token:abcdefghi")).isFalse();
    }

    /** 只遮实际凭据段，不误遮用户名、租户、摘要索引或相似普通字段。 */
    @Test
    void distinguishesKnownCredentialKeysFromOrdinaryKeys() {
        String index = CacheConstants.OAUTH2_TOKEN_KEY + ":resource-v3:";
        for (String prefix : List.of(CacheConstants.GATEWAY_TOKEN_CACHE_KEY, CacheConstants.GATEWAY_JWT_CACHE_KEY + "jwt:",
            CacheConstants.APIKEY_CACHE_PREFIX, index + "access_token:", index + "refresh_token:", index + "id_token:",
            "orders:api_key:", "sk:", "auth:accessToken:", "auth:password:")) {
            String masked = RedisKeyPattern.of("GET", new Object[] {prefix + "abcdefghi"});
            assertThat(masked).isEqualTo("GET " + prefix + "ab****ghi");
            assertThat(OperationStatistics.valid("REDIS", masked)).isTrue();
            assertThat(OperationStatistics.valid("REDIS", "GET " + prefix + "abcdefghi")).isFalse();
        }
        String user = CacheConstants.SECURITY_USER_BTN_PERMS_KEY + "alice:";
        assertThat(OperationCredentialMask.redis(user + "abcdefghi:42")).isEqualTo(user + "ab****ghi:42");
        for (String source : List.of("", "apikey:", "hmac:")) {
            String prefix = CacheConstants.GATEWAY_JWT_CACHE_KEY + source;
            for (String tenant : List.of("", "tn12:")) {
                String principal = prefix + "u:" + tenant + "application";
                assertThat(OperationCredentialMask.redis(principal)).isEqualTo(principal);
                assertThat(OperationCredentialMask.redis(prefix + "id:" + tenant + "abcdefghi"))
                    .isEqualTo(prefix + "id:" + tenant + "ab****ghi");
            }
        }
        for (String key : List.of(index + "{iam-oauth2}:v3:access_token:testinghash",
            CacheConstants.GATEWAY_JWT_CACHE_KEY + "u:alice", "jobs:task:foo", "store:stock:3", "routes:v3:123")) {
            assertThat(OperationCredentialMask.redis(key)).isEqualTo(key);
        }
    }

    /** 多线程更新同一模板与溢出组时，已有组继续累计且排序确定。 */
    @Test
    void boundsGroupsAndRanksTotalLatency() {
        var stats = new OperationStatistics();
        IntStream.range(0, 128).forEach(i -> stats.add("ds" + i, "INSERT", i, false));
        IntStream.range(0, 1000).parallel().forEach(i -> {
            stats.add("ds1", "INSERT", 3, true);
            stats.add("unknown" + i, "SELECT", 10000, false);
        });
        var details = stats.snapshot();
        assertThat(details.truncated()).isTrue();
        assertThat(details.operations()).hasSize(10);
        assertThat(details.operations().get(0)).isEqualTo(new DependencySnapshot.Operation("ds1", "INSERT", 1001,
            1000, 3001, 3));
        assertThat(details.operations().get(1).alias()).isEqualTo("ds127");
    }
}
