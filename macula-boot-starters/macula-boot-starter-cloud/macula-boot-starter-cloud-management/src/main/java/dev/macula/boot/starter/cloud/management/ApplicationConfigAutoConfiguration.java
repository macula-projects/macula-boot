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

import org.springframework.boot.actuate.endpoint.web.annotation.WebEndpoint;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.io.ClassPathResource;
import org.springframework.util.Assert;

/**
 * 仅向已启用独立管理安全链的应用注册只读配置端点。
 *
 * @author Rain
 * @since 6.1.0
 */
@AutoConfiguration(afterName = "dev.macula.boot.starter.security.config.ManagementSecurityAutoConfiguration")
@ConditionalOnClass(WebEndpoint.class)
@ConditionalOnBean(name = "managementSecurityFilterChain")
@ConditionalOnProperty(name = "macula.security.management.enabled", havingValue = "true")
public class ApplicationConfigAutoConfiguration {

    /**
     * 只允许读取打包时的固定资源，禁止客户端提供路径或属性选择器。
     *
     * @param environment 当前应用的运行环境
     * @return 受管理链保护的端点
     */
    @Bean
    @ConditionalOnMissingBean
    ApplicationConfigEndpoint applicationConfigEndpoint(ConfigurableEnvironment environment) {
        int port = environment.getProperty("management.server.port", Integer.class, -1);
        Assert.state(port > 0 && port != environment.getProperty("server.port", Integer.class, 8080),
            "Configuration diagnostics require a dedicated management port");
        return new ApplicationConfigEndpoint(environment, new ClassPathResource("application.yml"));
    }
}
