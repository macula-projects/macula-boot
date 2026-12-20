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
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 验证采集依赖管理链、独立端口和主动曝光。
 *
 * @author Macula
 * @since 6.1.0
 */
class DependencyAutoConfigurationTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
        .withConfiguration(AutoConfigurations.of(DependencyAutoConfiguration.class))
        .withPropertyValues("macula.security.management.enabled=true", "management.server.port=9100");

    /** 缺一项前置条件时不采集。 */
    @Test
    void requiresExplicitExposureAndManagementChain() {
        runner.withBean("managementSecurityFilterChain", Object.class, Object::new)
            .run(ctx -> assertThat(ctx).doesNotHaveBean(DependencyRegistry.class));
        var exposed = runner.withPropertyValues("management.endpoints.web.exposure.include=health,dependencies");
        exposed.run(ctx -> assertThat(ctx).doesNotHaveBean(DependencyEndpoint.class));
        var secured = exposed.withBean("managementSecurityFilterChain", Object.class, Object::new);
        secured.withPropertyValues("server.port=9100").run(ctx -> assertThat(ctx).doesNotHaveBean(DependencyEndpoint.class));
        secured.withPropertyValues("management.endpoints.web.exposure.exclude=dependencies")
            .run(ctx -> assertThat(ctx).doesNotHaveBean(DependencyEndpoint.class));
        secured.withClassLoader(new FilteredClassLoader("com.alibaba.druid", "org.redisson", "feign",
                "org.springframework.cloud.gateway", "org.apache.rocketmq"))
            .run(ctx -> assertThat(ctx).hasSingleBean(DependencyEndpoint.class));
        secured
            .run(ctx -> assertThat(ctx).hasSingleBean(DruidDependencyCollector.class));
        var registry = new DependencyRegistry();
        secured.withBean(DependencyRegistry.class, () -> registry)
            .run(ctx -> assertThat(ctx.getBean(DependencyRegistry.class)).isSameAs(registry));
    }
}
