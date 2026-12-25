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

import com.alibaba.csp.sentinel.adapter.reactor.SentinelReactorTransformer;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.regex.Pattern;

/**
 * 保护调用方选定的响应式操作，不安装全局钩子或重复包裹网关路由。
 *
 * @author Rain
 * @since 6.1.0
 */
public final class SentinelReactorAdapter {
    private static final Pattern OPERATION = Pattern.compile("[a-zA-Z_][a-zA-Z0-9_-]{0,47}(?:[.][a-zA-Z_][a-zA-Z0-9_-]{0,47}){0,3}");
    private final SentinelResourceIntrospector.Adapters resources;

    /** 复用应用资源目录。 */
    SentinelReactorAdapter(SentinelResourceIntrospector.Adapters resources) {
        this.resources = resources;
    }

    /** 每次订阅时准入，调用方应推迟实际工作至订阅阶段。 */
    public <T> Mono<T> protect(String operation, Mono<T> source) {
        return source.transform(transformer(operation));
    }

    /** 一次订阅使用一个资源，保留原有背压、异常和取消信号。 */
    public <T> Flux<T> protect(String operation, Flux<T> source) {
        return source.transform(transformer(operation));
    }

    /** 只登记静态操作名，不把流中元素作为热点参数。 */
    private <T> SentinelReactorTransformer<T> transformer(String operation) {
        if (operation.length() > 160 || !OPERATION.matcher(operation).matches()) {
            throw new IllegalArgumentException("Invalid Reactor operation");
        }
        String name = "reactor." + operation;
        resources.declare(name, SentinelResourceMetadata.Kind.CUSTOM, "Reactor");
        return new SentinelReactorTransformer<>(name);
    }
}
