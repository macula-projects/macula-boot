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

package dev.macula.boot.starter.cloud.gateway.bff;

import java.time.Duration;
import java.util.List;

import org.redisson.api.RBucketReactive;
import org.redisson.api.RScript;
import org.redisson.api.RScriptReactive;
import org.redisson.api.RedissonReactiveClient;
import org.redisson.client.codec.StringCodec;

import cn.hutool.crypto.digest.DigestUtil;
import reactor.core.publisher.Mono;
import tools.jackson.databind.json.JsonMapper;

/**
 * 保存跨实例登录事务与会话。刷新租约和会话使用同一个 Redis Cluster slot。
 *
 * @author Macula
 * @since 6.1.0
 */
public class RedisBffSessionRepository {

    private static final String TOUCH = """
            if redis.call('GET', KEYS[1]) ~= ARGV[1] then return 0 end
            return redis.call('PEXPIRE', KEYS[1], ARGV[2])
            """;
    private static final String CLAIM = """
            if redis.call('GET', KEYS[1]) ~= ARGV[1] then return 0 end
            if redis.call('SET', KEYS[2], ARGV[2], 'NX', 'PX', ARGV[3]) then return 1 end
            return 0
            """;
    private static final String FINISH = """
            if redis.call('GET', KEYS[2]) ~= ARGV[2] then return 0 end
            if redis.call('GET', KEYS[1]) ~= ARGV[1] then
                redis.call('DEL', KEYS[2])
                return 0
            end
            if ARGV[3] == '' then
                redis.call('DEL', KEYS[1])
            else
                redis.call('SET', KEYS[1], ARGV[3], 'PX', ARGV[4])
            end
            redis.call('DEL', KEYS[2])
            return 1
            """;
    private static final String RELEASE = """
            if redis.call('GET', KEYS[1]) ~= ARGV[1] then return 0 end
            return redis.call('DEL', KEYS[1])
            """;
    private static final String LOGOUT = """
            redis.call('DEL', KEYS[2])
            return redis.call('DEL', KEYS[1])
            """;

    private final RedissonReactiveClient redis;
    private final RScriptReactive script;
    private final JsonMapper mapper;
    private final String prefix;

    /** 按公开 Origin 和 OAuth 客户端隔离会话，使用限定类型的 JSON。 */
    public RedisBffSessionRepository(RedissonReactiveClient redis, BffProperties properties) {
        this.redis = redis;
        this.script = redis.getScript(StringCodec.INSTANCE);
        this.mapper = JsonMapper.builder().build();
        this.prefix = "macula:gateway:bff:v2:" + DigestUtil.sha256Hex(
                properties.origin().toASCIIString() + "\n" + properties.oauth().clientId()) + ":";
    }

    /** 以随机浏览器事务标识写入短期授权请求。 */
    Mono<Boolean> createLogin(String id, Login login) {
        return Mono.defer(() -> bucket(prefix + "login:" + id)
                .setIfAbsent(mapper.writeValueAsString(login), BffProperties.LOGIN_TTL));
    }

    /** 原子取出一次性登录事务。 */
    Mono<Login> consumeLogin(String id) {
        return bucket(prefix + "login:" + id).getAndDelete().map(value -> mapper.readValue(value, Login.class));
    }

    /** 保存独立的新会话，不覆盖已存在的标识。 */
    Mono<Boolean> create(String id, Session session, Duration ttl) {
        return Mono.defer(() -> bucket(key(id)).setIfAbsent(mapper.writeValueAsString(session), ttl));
    }

    /** 不更新空闲期限地读取会话及其版本。 */
    Mono<Snapshot> read(String id) {
        return bucket(key(id)).get().map(value -> new Snapshot(value, mapper.readValue(value, Session.class)));
    }

    /** 刷新空闲 TTL 前校验原值，避免已退出或已刷新会话被重新写入。 */
    Mono<Boolean> touch(String id, Snapshot snapshot, Duration ttl) {
        return run(TOUCH, List.of(key(id)), snapshot.raw(), ttl.toMillis());
    }

    /** 对同一版本争抢带超时的独占刷新租约。 */
    Mono<Boolean> claim(String id, Snapshot snapshot, String owner, Duration lease) {
        return run(CLAIM, keys(id), snapshot.raw(), owner, lease.toMillis());
    }

    /** 按当前版本与租约写回刷新结果，或删除已被 IAM 拒绝的会话。 */
    Mono<Boolean> finish(String id, Snapshot snapshot, String owner, Session next, Duration ttl) {
        return Mono.defer(() -> run(FINISH, keys(id), snapshot.raw(), owner,
                next == null ? "" : mapper.writeValueAsString(next), ttl.toMillis()));
    }

    /** 仅释放当前请求持有的租约。 */
    Mono<Boolean> release(String id, String owner) {
        return run(RELEASE, List.of(key(id) + ":refresh"), owner);
    }

    /** 原子撤销本地会话与当时的刷新租约。 */
    Mono<Boolean> logout(String id) {
        return run(LOGOUT, keys(id));
    }

    /** 获取指定前缀下的字符串记录。 */
    private RBucketReactive<String> bucket(String key) {
        return redis.getBucket(key, StringCodec.INSTANCE);
    }

    /** 确保一个会话的 Lua 操作只使用一个 Cluster slot。 */
    private String key(String id) {
        return prefix + "s:{" + id + "}";
    }

    /** 返回原始会话和刷新租约键。 */
    private List<Object> keys(String id) {
        return List.of(key(id), key(id) + ":refresh");
    }

    /** 把 Redis 脚本的整数结果映射为操作是否成功。 */
    private Mono<Boolean> run(String source, List<Object> keys, Object... arguments) {
        return script.<Long>eval(RScript.Mode.READ_WRITE, source, RScript.ReturnType.LONG, keys, arguments)
                .map(value -> value == 1L);
    }

    /**
     * 浏览器登录期间保存的 state 和 PKCE verifier。
     * @since 6.1.0
     */
    record Login(String state, String verifier) {
        /** 避免打印临时 OAuth 凭据。 */
        @Override
        public String toString() {
            return "BffLogin";
        }
    }

    /**
     * 一次 SPA 会话及对应服务端 OAuth 凭据。
     * @since 6.1.0
     */
    record Session(String access, String refresh, long accessExpiry, long absoluteExpiry, String csrf) {
        /** 避免打印长期会话凭据。 */
        @Override
        public String toString() {
            return "BffSession";
        }
    }

    /**
     * 包括用于条件写入的原始会话值。
     * @since 6.1.0
     */
    record Snapshot(String raw, Session session) {
        /** 避免打印原始凭据。 */
        @Override
        public String toString() {
            return "BffSessionSnapshot";
        }
    }
}
