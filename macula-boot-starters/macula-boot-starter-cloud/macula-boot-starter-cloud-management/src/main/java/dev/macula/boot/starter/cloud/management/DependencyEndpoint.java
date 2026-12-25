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

import org.jspecify.annotations.Nullable;
import org.springframework.boot.actuate.endpoint.annotation.ReadOperation;
import org.springframework.boot.actuate.endpoint.web.annotation.WebEndpoint;

/**
 * 只公开固定的应用依赖摘要，不接受目标、路径或任意指标查询。
 *
 * @author Macula
 * @since 6.1.0
 */
@WebEndpoint(id = "dependencies")
public final class DependencyEndpoint {

    private final DependencyRegistry registry;

    /** 读取当前进程自己的计量器。 */
    public DependencyEndpoint(DependencyRegistry registry) {
        this.registry = registry;
    }

    /** 保留原有 Java 摘要入口。 */
    public DependencySnapshot snapshot() {
        return registry.snapshot();
    }

    /** 独立管理端口仅在显式请求明细时返回脱敏后的操作分组。 */
    @ReadOperation
    public DependencySnapshot snapshot(@Nullable Boolean details) {
        return Boolean.TRUE.equals(details) ? registry.snapshot(true) : snapshot();
    }
}
