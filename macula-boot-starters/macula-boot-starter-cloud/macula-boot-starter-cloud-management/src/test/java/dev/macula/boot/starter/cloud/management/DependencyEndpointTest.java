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
import org.springframework.boot.actuate.endpoint.annotation.ReadOperation;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 限制依赖读取面的操作和参数。
 *
 * @author Macula
 * @since 6.1.0
 */
class DependencyEndpointTest {
    /** 唯一的读取操作仅接收可选的明细标志，默认不返回分组。 */
    @Test
    void permitsOnlyFixedReadOperation() throws Exception {
        var endpoint = new DependencyEndpoint(new DependencyRegistry());
        var method = DependencyEndpoint.class.getMethod("snapshot", Boolean.class);
        assertThat(DependencyEndpoint.class.getMethod("snapshot").isAnnotationPresent(ReadOperation.class)).isFalse();
        assertThat(endpoint.snapshot(null).databaseOperations()).isNull();
        assertThat(endpoint.snapshot(false).redisOperations()).isNull();
        assertThat(endpoint.snapshot(true).databaseOperations().operations()).isEmpty();
        assertThat(method.isAnnotationPresent(ReadOperation.class)).isTrue();
        assertThat(endpoint.snapshot().entries()).isEmpty();
    }
}
