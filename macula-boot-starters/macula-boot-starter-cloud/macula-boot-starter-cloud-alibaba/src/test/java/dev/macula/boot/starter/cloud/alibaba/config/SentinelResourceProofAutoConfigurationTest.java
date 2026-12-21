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

package dev.macula.boot.starter.cloud.alibaba.config;

import dev.macula.boot.starter.cloud.alibaba.sentinel.SentinelResourceProofProvider;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 验证核验组件不强制应用启用 Sentinel 或引入 Servlet。
 *
 * @author Macula
 * @since 6.1.0
 */
class SentinelResourceProofAutoConfigurationTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
        .withConfiguration(AutoConfigurations.of(SentinelResourceProofAutoConfiguration.class));

    /** 默认关闭，缺少 MVC 时仍可查询其他资源，已有用户 Bean 优先。 */
    @Test
    void optionalAndOverridable() {
        runner.run(context -> assertThat(context).doesNotHaveBean(SentinelResourceProofProvider.class));
        var enabled = runner.withPropertyValues("spring.cloud.sentinel.enabled=true");
        enabled.withClassLoader(new FilteredClassLoader("org.springframework.web.servlet"))
            .run(context -> assertThat(context.getBean(SentinelResourceProofProvider.class).web()).isNull());
        SentinelResourceProofProvider custom = (type, resource) -> false;
        enabled.withBean(SentinelResourceProofProvider.class, () -> custom)
            .run(context -> assertThat(context.getBean(SentinelResourceProofProvider.class)).isSameAs(custom));
    }
}
