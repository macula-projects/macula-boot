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

package dev.macula.boot.starter.cloud.alibaba.sentinel;


import dev.macula.boot.starter.feign.config.ExternalFeignConfiguration;
import dev.macula.boot.starter.feign.external.ExternalFeignException;
import tools.jackson.databind.JsonNode;

import java.lang.reflect.Method;
import java.util.function.Supplier;

/**
 * 在第三方 Feign 的完整方法边界仅创建一次固定名称的入口。
 *
 * @author Rain
 * @since 6.1.0
 */
public final class SentinelExternalFeignAdapter implements ExternalFeignConfiguration.Protection {
    private final SentinelOperations operations;
    private final SentinelMockRegistry mocks;

    /** 复用其他 HTTP 适配器的故障分类。 */
    public SentinelExternalFeignAdapter(SentinelOperations operations) {
        this(operations, null);
    }

    /** 仅独立外部 Feign 适配器使用可选的只读契约。 */
    SentinelExternalFeignAdapter(SentinelOperations operations, SentinelMockRegistry mocks) {
        this.operations = operations;
        this.mocks = mocks;
    }

    /** 快照只信任真正参与调用的注册表。 */
    boolean uses(SentinelMockRegistry registry) {
        return mocks == registry;
    }

    /**
     * 在业务异常处理之外兜底。调用方自行捕获并返回的值（含 null）或转换后的异常均优先。
     * 查询客户端与单方法入口都只在同一操作的原始熔断拒绝继续抛出时查找响应。
     * 查询组按真实方法核验，不能按同名操作把别的调用替换为模拟值。
     *
     * @param operation 第三方调用的固定操作名，不包括 http. 前缀
     * @param caller 包含业务自身降级逻辑的一次调用
     * @return 业务结果或实例已加载的静态 JSON
     * @throws ExternalFeignException 没有可用的兜底响应时保留原始失败
     */
    public static JsonNode withJsonFallback(String operation, Supplier<JsonNode> caller) {
        try {
            return caller.get();
        } catch (Degraded rejected) {
            if (rejected.operation.equals(operation) && rejected.registry != null
                && rejected.registry.feign(operation, rejected.method) instanceof JsonNode response) {
                return response;
            }
            throw rejected;
        }
    }

    /**
     * 仅标记 Sentinel 拒绝进入的受支持操作，沿用 REJECTED 分类，不携带请求、响应或原异常。
     *
     * @since 6.1.0
     */
    private static final class Degraded extends ExternalFeignException {
        private final String operation;
        private final transient Method method;
        private final transient SentinelMockRegistry registry;

        /** 只保留查找当前契约的依据，避免业务处理过程中已撤销的响应继续生效。 */
        private Degraded(String operation, Method method, SentinelMockRegistry registry) {
            super(Reason.REJECTED);
            this.operation = operation;
            this.method = method;
            this.registry = registry;
        }
    }

    /** 完整解码后才视为成功，正常 4xx 由业务解释。 */
    @Override
    public Object invoke(String operation, ExternalFeignConfiguration.Call call) throws Throwable {
        return invoke(operation, null, call);
    }

    /** 申请入口与真实调用分开。JSON 兜底先交还异常，旧字段模式保留类型构造逻辑，真实失败和半开探测不模拟。 */
    @Override
    public Object invoke(String operation, Method method, ExternalFeignConfiguration.Call call) throws Throwable {
        SentinelOperations.Scope scope;
        try {
            scope = operations.http(operation);
        } catch (SentinelOperations.Rejected blocked) {
            if (blocked.degraded() && method != null && mocks != null) {
                if (mocks.json(operation)) {
                    throw new Degraded(operation, method, mocks);
                }
                Object result = mocks.feign(operation, method);
                if (result != null) {
                    return result;
                }
            }
            throw new ExternalFeignException(ExternalFeignException.Reason.REJECTED);
        }
        try (scope) {
            try {
                Object result = call.execute();
                scope.response(200);
                return result;
            } catch (ExternalFeignException.Status status) {
                scope.response(status.status());
                throw status;
            }
        } catch (SentinelOperations.Rejected blocked) {
            throw new ExternalFeignException(ExternalFeignException.Reason.REJECTED);
        }
    }
}
