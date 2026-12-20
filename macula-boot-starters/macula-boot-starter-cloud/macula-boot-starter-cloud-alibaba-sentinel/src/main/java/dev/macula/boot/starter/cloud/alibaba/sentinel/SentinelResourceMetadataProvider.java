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

import java.util.Collection;

/**
 * 声明自定义及第三方适配器的静态埋点信息，不能采样请求参数或访问远端。
 *
 * @author Rain
 * @since 6.1.0
 */
@FunctionalInterface
public interface SentinelResourceMetadataProvider {
    /** 返回应用构建好的资源目录，声明本身不表示资源已在运行。 */
    Collection<SentinelResourceMetadata> resources();
}
