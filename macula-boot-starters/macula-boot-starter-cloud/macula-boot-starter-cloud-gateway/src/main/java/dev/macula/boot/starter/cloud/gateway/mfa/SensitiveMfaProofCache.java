/*
 * Copyright (c) 2026 Macula
 *   macula.dev, China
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
package dev.macula.boot.starter.cloud.gateway.mfa;

import java.time.Duration;
import java.time.Instant;

import dev.macula.boot.constants.CacheConstants;
import org.springframework.data.redis.core.RedisTemplate;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/**
 * 在 Gateway 共享 Redis 中记录 IAM 已验证的短期证明。
 *
 * @author Rain
 * @since 6.1.0
 */
public class SensitiveMfaProofCache {
    private static final String PREFIX = CacheConstants.IAM_REDIS_PREFIX + "mfa:gateway-proof:v2:";
    private static final Duration MAX_AGE = Duration.ofHours(1);
    private final RedisTemplate<String, Object> redis;

    /** 使用 Gateway 自己的 Redis 连接。 */
    public SensitiveMfaProofCache(RedisTemplate<String, Object> redis) {
        this.redis = redis;
    }

    /** 读取短期证明，Redis 不可用时回退至 IAM 实时检查。 */
    public Mono<Instant> deadline(String digest) {
        return Mono.fromCallable(() -> redis.opsForValue().get(PREFIX + digest))
                .subscribeOn(Schedulers.boundedElastic()).cast(String.class).map(Instant::parse)
                .filter(expires -> expires.isAfter(Instant.now())).onErrorResume(failure -> Mono.empty());
    }

    /** 仅保存 IAM 确认的绝对截止时间，读取不会延长 Redis TTL。 */
    public Mono<Void> remember(String digest, Instant expires) {
        return Mono.<Void>fromRunnable(() -> {
            var ttl = Duration.between(Instant.now(), expires);
            if (!ttl.isNegative() && !ttl.isZero() && ttl.compareTo(MAX_AGE) <= 0) {
                redis.opsForValue().set(PREFIX + digest, expires.toString(), ttl);
            }
        }).subscribeOn(Schedulers.boundedElastic()).onErrorResume(failure -> Mono.empty());
    }
}
