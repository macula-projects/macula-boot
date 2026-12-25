/*
 * Copyright (c) 2023 Macula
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

package dev.macula.boot.starter.security.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 独立管理端口的服务身份及健康探针访问配置。
 *
 * @param enabled 是否启用独立管理认证
 * @param username 管理端口用户名
 * @param password 管理端口密码，由 Secret 注入
 * @param anonymousHealth 是否允许受网络限制的匿名探针
 * @author Rain
 * @since 6.1.0
 */
@ConfigurationProperties("macula.security.management")
public record ManagementSecurityProperties(boolean enabled, String username, String password,
                                           boolean anonymousHealth) {

    /**
     * 返回可用于诊断的属性类型，避免记录凭据。
     *
     * @return 不含配置值的描述
     */
    @Override
    public String toString() {
        return "ManagementSecurityProperties";
    }
}
