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

/**
 * 在第三方 Feign 的完整方法边界仅创建一次固定名称的入口。
 *
 * @author Rain
 * @since 6.1.0
 */
public final class SentinelExternalFeignAdapter implements ExternalFeignConfiguration.Protection {
    private final SentinelOperations operations;

    /** 复用其他 HTTP 适配器的故障分类。 */
    public SentinelExternalFeignAdapter(SentinelOperations operations) {
        this.operations = operations;
    }

    /** 完整解码后才视为成功，正常 4xx 由业务解释。 */
    @Override
    public Object invoke(String operation, ExternalFeignConfiguration.Call call) throws Throwable {
        try (var scope = operations.http(operation)) {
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
