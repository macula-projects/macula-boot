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

import java.time.Instant;
import java.util.UUID;

import dev.macula.boot.constants.CacheConstants;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.redisson.Redisson;
import org.redisson.api.RedissonClient;
import org.redisson.config.Config;
import org.redisson.spring.data.connection.RedissonConnectionFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.serializer.RedisSerializer;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 在真实共享 Redis 上验证 Gateway 节点之间的证明复用和过期处理。
 *
 * @author Rain
 * @since 6.1.0
 */
@EnabledIfEnvironmentVariable(named = "IAM_CALLBACK_REDIS_IT_PORT", matches = "[0-9]+")
class SensitiveMfaProofCacheIT {
    /** 同一证明可跨连接读取，过期、其他 Token 或接口范围均不能复用。 */
    @Test
    void sharesOnlyFreshScopedProofs() {
        var config = new Config();
        config.useSingleServer().setAddress("redis://127.0.0.1:" + System.getenv("IAM_CALLBACK_REDIS_IT_PORT"));
        var first = Redisson.create(config);
        var second = Redisson.create(config);
        try {
            var writer = new SensitiveMfaProofCache(template(first));
            var redis = template(second);
            var reader = new SensitiveMfaProofCache(redis);
            String digest = UUID.randomUUID().toString();
            Instant deadline = Instant.now().plusSeconds(8);
            writer.remember(digest, deadline).block();
            assertThat(reader.deadline(digest).block()).isEqualTo(deadline);
            assertThat(redis.opsForValue().get(CacheConstants.IAM_REDIS_PREFIX + "mfa:gateway-proof:v2:" + digest))
                .isEqualTo(deadline.toString());
            assertThat(reader.deadline(digest + "-other").block()).isNull();
            writer.remember(digest + "-expired", Instant.now().minusSeconds(1)).block();
            assertThat(reader.deadline(digest + "-expired").block()).isNull();
        } finally {
            second.shutdown();
            first.shutdown();
        }
    }

    /** 沿用既有 Gateway Redis 键和值的序列化配置。 */
    private RedisTemplate<String, Object> template(RedissonClient client) {
        var template = new RedisTemplate<String, Object>();
        template.setConnectionFactory(new RedissonConnectionFactory(client));
        template.setKeySerializer(RedisSerializer.string());
        template.setHashKeySerializer(RedisSerializer.string());
        template.afterPropertiesSet();
        return template;
    }
}
