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
import org.jspecify.annotations.Nullable;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * 请求内使用的中间件连接快照。含凭据，只能在受保护的管理网络传输，禁止记录或持久化。
 *
 * @param nonce 单次请求随机标识
 * @param service 应用名
 * @param profile 归一后的生效环境
 * @param bootId 本次进程启动标识
 * @param generation 本进程配置刷新序号
 * @param values 限定的 Spring 连接配置
 * @param migrations 仅在明确请求时包含本应用的只读 SQL 视图
 * @author Macula
 * @since 6.1.0
 */
public record MiddlewareConfigSnapshot(String nonce, String service, String profile, String bootId, long generation,
                                       Map<String, String> values,
                                       @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable MigrationScripts migrations) {
    private static final Set<String> PROFILES = Set.of("local", "docker", "dev", "test", "stg", "pet", "prd");
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final int NONCE_BYTES = 32;
    private static final int MAX_ENTRIES = 192;
    private static final int MAX_CONNECTION_BYTES = 60 * 1024;

    /** 默认的连接查询不读取迁移资源，保留原构造契约和响应形状。 */
    public MiddlewareConfigSnapshot(String nonce, String service, String profile, String bootId, long generation,
                                    Map<String, String> values) {
        this(nonce, service, profile, bootId, generation, values, null);
    }

    /** 在发送和接收两端校验身份、字段白名单和容量，拒绝部分有效的快照。 */
    public MiddlewareConfigSnapshot {
        validateNonce(nonce);
        if (service == null || !service.matches("[A-Za-z0-9_.-]{1,128}") || profile == null || !PROFILES.contains(profile)
            || bootId == null || !bootId.matches("[A-Za-z0-9_-]{1,128}") || generation < 0
            || values == null || values.size() > MAX_ENTRIES) {
            throw new IllegalArgumentException("Invalid middleware snapshot");
        }
        values = Collections.unmodifiableMap(new LinkedHashMap<>(values));
        values.forEach(EffectiveConnections::validate);
        if (EffectiveConnections.size(values) > MAX_CONNECTION_BYTES) {
            throw new IllegalArgumentException("Oversized middleware snapshot");
        }
    }

    /** 治理端每次访问单个实例前生成新的 256 位随机标识，禁止跨请求或实例复用。 */
    public static String newNonce() {
        var bytes = new byte[NONCE_BYTES];
        RANDOM.nextBytes(bytes);
        return ENCODER.encodeToString(bytes);
    }

    /** 检查无填充 Base64URL 编码的长度、字母表和尾位，避免等价的不同拼写。 */
    static void validateNonce(String nonce) {
        if (nonce == null || !nonce.matches("[A-Za-z0-9_-]{43}")
            || !nonce.equals(ENCODER.encodeToString(Base64.getUrlDecoder().decode(nonce)))) {
            throw new IllegalArgumentException("Invalid middleware nonce");
        }
    }

    /**
     * 仅接受平台已支持的单一环境，docker 允许额外加载 local 基础配置。
     *
     * @param activeProfiles 当前进程实际激活的 Spring Profile
     * @return 用于身份绑定的环境
     * @throws IllegalArgumentException 未激活、存在歧义或不支持时
     */
    public static String profile(String[] activeProfiles) {
        if (activeProfiles != null && activeProfiles.length == 1 && activeProfiles[0] != null
            && PROFILES.contains(activeProfiles[0])) {
            return activeProfiles[0];
        }
        if (activeProfiles != null && activeProfiles.length == 2
            && (("docker".equals(activeProfiles[0]) && "local".equals(activeProfiles[1]))
            || ("local".equals(activeProfiles[0]) && "docker".equals(activeProfiles[1])))) {
            return "docker";
        }
        throw new IllegalArgumentException("Ambiguous middleware profile");
    }

    /** 阻止异常诊断、容器对象打印等场景带出连接值、随机标识或别名。 */
    @Override
    public String toString() {
        return "MiddlewareConfigSnapshot[redacted]";
    }
}
