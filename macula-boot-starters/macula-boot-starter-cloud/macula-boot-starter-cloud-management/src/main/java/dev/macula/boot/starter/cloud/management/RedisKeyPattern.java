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

import io.netty.buffer.ByteBuf;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.Set;

/**
 * 在 Redisson 编码前按命令协议提取键，不读取值、Hash 字段、脚本内容或 ARGV。
 *
 * @author Macula
 * @since 6.1.0
 */
final class RedisKeyPattern {

    private static final Set<String> SINGLE = Set.of("GET", "SET", "SETEX", "PSETEX", "SETNX", "GETSET",
        "GETDEL", "GETEX", "INCR", "DECR", "INCRBY", "DECRBY", "INCRBYFLOAT", "EXPIRE", "PEXPIRE", "TTL",
        "PTTL", "EXPIREAT", "PEXPIREAT", "PERSIST", "STRLEN", "APPEND", "GETRANGE", "SETRANGE", "GETBIT",
        "SETBIT", "BITCOUNT", "HGET", "HSET", "HMGET", "HMSET", "HGETALL", "HDEL", "HEXISTS", "HLEN", "HKEYS",
        "HINCRBY", "HSETNX", "HINCRBYFLOAT", "HVALS", "HSCAN", "SADD", "SREM", "SISMEMBER", "SMEMBERS",
        "SCARD", "SSCAN", "SPOP", "SRANDMEMBER", "ZADD", "ZREM", "ZRANGE", "ZSCORE", "ZCARD", "ZSCAN",
        "ZCOUNT", "ZRANK", "ZREVRANK", "ZREVRANGE", "ZRANGEBYSCORE", "ZINCRBY", "ZREMRANGEBYSCORE", "LPUSH",
        "RPUSH", "LPOP", "RPOP", "LRANGE", "LLEN", "LTRIM", "LREM", "LINDEX", "LSET", "TYPE", "XLEN", "XADD",
        "XDEL", "XRANGE", "XREVRANGE", "XACK", "DUMP", "RESTORE", "PFADD", "GEOADD", "GEOPOS");
    private static final Set<String> ALL = Set.of("DEL", "EXISTS", "UNLINK", "TOUCH", "MGET", "SDIFF", "SINTER",
        "SUNION", "PFCOUNT", "PFMERGE", "SDIFFSTORE", "SINTERSTORE", "SUNIONSTORE");
    private static final Set<String> PAIRS = Set.of("MSET", "MSETNX");
    private static final Set<String> FIRST_TWO = Set.of("RENAME", "RENAMENX", "SMOVE", "RPOPLPUSH", "COPY", "LMOVE");
    private static final Set<String> SCRIPTS = Set.of("EVAL", "EVALSHA", "EVAL_RO", "EVALSHA_RO", "FCALL", "FCALL_RO");
    private static final Set<String> NO_KEY = Set.of("SCAN", "KEYS", "PUBLISH", "SCRIPT", "SUBSCRIBE", "PING", "INFO");
    private static final Set<String> SUMMARIES = Set.of("[NO_KEY]", "[BINARY]", "[UNSUPPORTED]", "[TOO_LONG]");
    private static final String SEPARATOR = " | ";
    private static final int MAX_KEYS = 64;

    /** 无状态的命令解析器。 */
    private RedisKeyPattern() {
    }

    /** 在有明确键位置时才取值。脚本的键数非法时不能把后面的 ARGV 当作键。 */
    static String of(String name, Object[] params) {
        if (!known(name)) {
            return "OTHER [UNSUPPORTED]";
        }
        if (NO_KEY.contains(name)) {
            return name + " [NO_KEY]";
        }
        int size = params == null ? 0 : params.length;
        int start = 0;
        int count = 1;
        int step = 1;
        try {
            if (SCRIPTS.contains(name) && size >= 2) {
                start = 2;
                count = keyCount(params[1]);
            } else if (ALL.contains(name)) {
                count = size;
            } else if (PAIRS.contains(name) && size % 2 == 0) {
                count = size / 2;
                step = 2;
            } else if (FIRST_TWO.contains(name)) {
                count = 2;
            } else if (!SINGLE.contains(name)) {
                return name + " [UNSUPPORTED]";
            }
            if (count < 0 || count > size - start) {
                return name + " [UNSUPPORTED]";
            }
            if (count == 0) {
                return name + " [NO_KEY]";
            }
            if (count > MAX_KEYS) {
                return name + " [TOO_LONG]";
            }
            StringBuilder result = new StringBuilder(name);
            for (int i = 0; i < count; i++) {
                Object arg = params[start + i * step];
                if (arg instanceof String text && text.length() > OperationStatistics.MAX_LENGTH
                    || arg instanceof byte[] bytes && bytes.length > OperationStatistics.MAX_LENGTH
                    || arg instanceof ByteBuf buffer && buffer.readableBytes() > OperationStatistics.MAX_LENGTH) {
                    return name + " [TOO_LONG]";
                }
                String key = decode(arg);
                if (key == null || key.isEmpty() || !OperationStatistics.readable(key)) {
                    return name + " [BINARY]";
                }
                if (!SINGLE.contains(name) && key.contains(SEPARATOR)) {
                    return name + " [UNSUPPORTED]";
                }
                result.append(i == 0 ? " " : SEPARATOR).append(OperationCredentialMask.redis(key));
                if (result.length() > OperationStatistics.MAX_LENGTH) {
                    return name + " [TOO_LONG]";
                }
            }
            return result.toString();
        } catch (CharacterCodingException | RuntimeException ignored) {
            // 已释放的缓冲区、无效 UTF-8 或畸形参数都不能干扰命令和回调。
            return name + " [BINARY]";
        }
    }

    /** 验证每个独立键已处理凭据，兼容旧版只返回命令的快照。 */
    static boolean valid(String value) {
        int split = value.indexOf(' ');
        String command = split < 0 ? value : value.substring(0, split);
        if (!known(command)) {
            return false;
        }
        if (split < 0 || SUMMARIES.contains(value.substring(split + 1))) {
            return true;
        }
        if (NO_KEY.contains(command) || "OTHER".equals(command) || "XREAD".equals(command)) {
            return false;
        }
        String body = value.substring(split + 1);
        String[] keys = SINGLE.contains(command) ? new String[] {body} : body.split(" \\| ", -1);
        if (keys.length > MAX_KEYS
            || FIRST_TWO.contains(command) && keys.length != 2) {
            return false;
        }
        for (String key : keys) {
            if (key.isEmpty() || !key.equals(OperationCredentialMask.redis(key))) {
                return false;
            }
        }
        return true;
    }

    /** 命令名只能来自有协议定义的集合或历史汇总。 */
    private static boolean known(String name) {
        return name != null && (SINGLE.contains(name) || ALL.contains(name) || PAIRS.contains(name)
            || FIRST_TWO.contains(name) || SCRIPTS.contains(name) || NO_KEY.contains(name)
            || "OTHER".equals(name) || "XREAD".equals(name));
    }

    /** 只接受十进制显式键数，不对任意业务对象执行字符串转换。 */
    private static int keyCount(Object value) throws CharacterCodingException {
        if (value instanceof Integer count) {
            return count;
        }
        if (value instanceof Long count) {
            return count >= 0 && count <= Integer.MAX_VALUE ? count.intValue() : -1;
        }
        String text = decode(value);
        return text != null && text.matches("[0-9]{1,8}") ? Integer.parseInt(text) : -1;
    }

    /** 严格解码有界文本，不消费 Netty 缓冲区，也不改变其引用计数。 */
    private static String decode(Object value) throws CharacterCodingException {
        if (value instanceof String text) {
            return text.length() <= OperationStatistics.MAX_LENGTH ? text : null;
        }
        ByteBuffer bytes;
        if (value instanceof byte[] array && array.length <= OperationStatistics.MAX_LENGTH) {
            bytes = ByteBuffer.wrap(array);
        } else if (value instanceof ByteBuf buffer && buffer.readableBytes() <= OperationStatistics.MAX_LENGTH) {
            bytes = buffer.nioBuffer(buffer.readerIndex(), buffer.readableBytes());
        } else {
            return null;
        }
        return StandardCharsets.UTF_8.newDecoder().decode(bytes).toString();
    }
}
