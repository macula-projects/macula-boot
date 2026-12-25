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

import static org.assertj.core.api.Assertions.assertThat;

import com.alibaba.cloud.sentinel.feign.SentinelFeign;
import com.alibaba.cloud.sentinel.feign.SentinelFeignAutoConfiguration;
import feign.Feign;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.cloud.openfeign.FeignClientFactory;

/**
 * 核对 Sentinel 的显式启用条件和 Alibaba 原生 Feign Builder 的退让行为。
 *
 * @author Rain
 * @since 6.1.0
 */
class SentinelFeignEnvironmentPostProcessorTest {

    private static final String ENABLE_SENTINEL = "spring.cloud.sentinel.enabled=true";
    private static final String FEIGN_ENABLED = "feign.sentinel.enabled";

    private final ApplicationContextRunner environmentRunner = new ApplicationContextRunner()
        .withInitializer(context -> new SentinelFeignEnvironmentPostProcessor()
            .postProcessEnvironment(context.getEnvironment(), new SpringApplication(context)));

    private final ApplicationContextRunner runner = environmentRunner
        .withBean(FeignClientFactory.class, FeignClientFactory::new)
        .withConfiguration(AutoConfigurations.of(SentinelFeignAutoConfiguration.class));

    /** 显式开启 Sentinel 后，使用 Alibaba 提供的原型 Builder。 */
    @Test
    void enablesAlibabaBuilderWhenSentinelIsExplicitlyEnabled() {
        runner.withPropertyValues(ENABLE_SENTINEL).run(context -> {
            assertThat(context.getEnvironment().getProperty(FEIGN_ENABLED, Boolean.class)).isTrue();
            assertThat(context.getBean(Feign.Builder.class)).isInstanceOf(SentinelFeign.Builder.class);
        });
    }

    /** 未指定总开关时，不因为 Alibaba 默认启用 Sentinel 而改变现有 Feign 行为。 */
    @Test
    void leavesFeignUntouchedWhenSentinelIsUnspecified() {
        runner.run(context -> {
            assertThat(context.getEnvironment().containsProperty(FEIGN_ENABLED)).isFalse();
            assertThat(context).doesNotHaveBean(Feign.Builder.class);
        });
    }

    /** 关闭总开关时不提供 Feign 默认值。 */
    @Test
    void leavesFeignUntouchedWhenSentinelIsDisabled() {
        runner.withPropertyValues("spring.cloud.sentinel.enabled=false").run(context -> {
            assertThat(context.getEnvironment().containsProperty(FEIGN_ENABLED)).isFalse();
            assertThat(context).doesNotHaveBean(Feign.Builder.class);
        });
    }

    /** 单独关闭 Feign 适配时保留应用的选择。 */
    @Test
    void respectsExplicitFeignOptOut() {
        runner.withPropertyValues(ENABLE_SENTINEL, FEIGN_ENABLED + "=false").run(context -> {
            assertThat(context.getEnvironment().getProperty(FEIGN_ENABLED, Boolean.class)).isFalse();
            assertThat(context).doesNotHaveBean(Feign.Builder.class);
        });
    }

    /** 仅显式开启 Feign 适配的存量应用继续由 Alibaba 的原生条件决定。 */
    @Test
    void preservesExplicitFeignOptInWithoutSentinelSwitch() {
        runner.withPropertyValues(FEIGN_ENABLED + "=true").run(context ->
            assertThat(context.getBean(Feign.Builder.class)).isInstanceOf(SentinelFeign.Builder.class));
    }

    /** 应用已提供 Builder 时，默认开关不会额外创建或替换 Builder。 */
    @Test
    void backsOffForApplicationBuilder() {
        var custom = Feign.builder();
        runner.withPropertyValues(ENABLE_SENTINEL).withBean(Feign.Builder.class, () -> custom).run(context -> {
            assertThat(context).hasSingleBean(Feign.Builder.class);
            assertThat(context.getBean(Feign.Builder.class)).isSameAs(custom);
        });
    }

    /**
     * 应用精简依赖后缺失适配所需的任一组件，启动时跳过默认值。
     *
     * @param packageName 本次排除的依赖包
     */
    @ParameterizedTest
    @ValueSource(strings = {"feign", "org.springframework.cloud.openfeign", "com.alibaba.csp.sentinel",
        "com.alibaba.cloud.sentinel.feign"})
    void skipsMissingDependencies(String packageName) {
        environmentRunner.withClassLoader(new FilteredClassLoader(packageName))
            .withPropertyValues(ENABLE_SENTINEL)
            .run(context -> assertThat(context.getEnvironment().containsProperty(FEIGN_ENABLED)).isFalse());
    }
}
