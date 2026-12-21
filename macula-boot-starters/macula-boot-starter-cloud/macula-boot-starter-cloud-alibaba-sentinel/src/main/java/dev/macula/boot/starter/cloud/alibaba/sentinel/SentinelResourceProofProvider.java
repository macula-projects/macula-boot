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

import java.util.List;

/**
 * 只读核对业务容器已安装的适配器，不发请求，也不为声明创建统计节点。
 *
 * @author Macula
 * @since 6.1.0
 */
public interface SentinelResourceProofProvider {

    /** 仅当声明类已接入实际保护链且原始名称可确定时返回 true。 */
    boolean supports(Class<?> type, String resource);

    /** 返回当前 MVC 拦截器覆盖的唯一模板，无法确认时返回 null。 */
    default Web web() {
        return null;
    }

    /**
     * 方法和路径用于校对接口，方法是否进入资源名由实际适配器决定。动态入口前缀需要治理端另外核实。
     *
     * @since 6.1.0
     */
    record Web(List<String> endpoints, boolean methodPrefix, String contextPath, boolean forwarded) {
        /** 固化当前快照，避免后续注册影响同批核验。 */
        public Web {
            endpoints = List.copyOf(endpoints);
        }
    }
}
