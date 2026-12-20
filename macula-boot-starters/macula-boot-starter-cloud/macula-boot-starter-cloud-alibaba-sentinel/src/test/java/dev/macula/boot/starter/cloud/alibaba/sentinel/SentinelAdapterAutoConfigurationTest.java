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

import com.alibaba.csp.sentinel.SphU;
import dev.macula.boot.starter.feign.config.ExternalFeignConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 验证适配器仅在业务应用选择 Sentinel 且装配框架时可用。
 *
 * @author Rain
 * @since 6.1.0
 */
class SentinelAdapterAutoConfigurationTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
        .withConfiguration(AutoConfigurations.of(SentinelAdapterAutoConfiguration.class));
    private final ApplicationContextRunner enabled = runner.withPropertyValues("spring.cloud.sentinel.enabled=true");

    /** 缺省、关闭或裁剪核心依赖时仅保留原样调用。 */
    @Test
    void leavesApplicationsAlone() {
        for (var test : java.util.List.of(runner, runner.withPropertyValues("spring.cloud.sentinel.enabled=false"),
            enabled.withClassLoader(new FilteredClassLoader(SphU.class)))) {
            test.run(context -> {
                assertThat(context.getBean(SentinelOperations.class)).isSameAs(SentinelOperations.direct());
                assertThat(context).doesNotHaveBean(SentinelReactorAdapter.class)
                    .doesNotHaveBean(SentinelGrpcAdapter.class).doesNotHaveBean(SentinelApacheHttpClientAdapter.class)
                    .doesNotHaveBean(SentinelRocketMqAdapter.class);
            });
        }
    }

    /** 适配器按需创建，用户提供的执行入口优先。 */
    @Test
    void respectsUserBeansAndClasspath() {
        enabled.run(ctx -> {
            assertThat(ctx).hasSingleBean(SentinelOperations.class).hasSingleBean(SentinelReactorAdapter.class)
                .hasSingleBean(SentinelGrpcAdapter.class).hasSingleBean(SentinelApacheHttpClientAdapter.class)
                .hasSingleBean(SentinelRocketMqAdapter.class);
            assertThat(ctx.getBean(SentinelOperations.class)).isNotSameAs(SentinelOperations.direct());
        });
        enabled.withBean(SentinelOperations.class, SentinelOperations::direct).run(ctx ->
            assertThat(ctx.getBean(SentinelOperations.class)).isSameAs(SentinelOperations.direct()));
        enabled.withClassLoader(new FilteredClassLoader("io.grpc", "reactor.core", "org.apache.hc", "org.apache.rocketmq"))
            .run(ctx -> assertThat(ctx).hasNotFailed().doesNotHaveBean(SentinelReactorAdapter.class)
                .doesNotHaveBean(SentinelGrpcAdapter.class).doesNotHaveBean(SentinelApacheHttpClientAdapter.class)
                .doesNotHaveBean(SentinelRocketMqAdapter.class));
    }

    /** 独立开关及可选类路径只影响 Feign 保护，保留用户扩展点。 */
    @Test
    void isolatesOptionalFeignProtection() {
        enabled.run(ctx -> assertThat(ctx).hasSingleBean(SentinelExternalFeignAdapter.class)
            .hasSingleBean(SentinelRestClientInterceptor.Factory.class).hasSingleBean(SentinelJdkHttpClient.Factory.class));
        runner.run(ctx -> assertThat(ctx).doesNotHaveBean(SentinelExternalFeignAdapter.class));
        enabled.withPropertyValues("feign.sentinel.enabled=false")
            .run(ctx -> assertThat(ctx).doesNotHaveBean(SentinelExternalFeignAdapter.class));
        enabled.withClassLoader(new FilteredClassLoader("dev.macula.boot.starter.feign", "feign"))
            .run(ctx -> assertThat(ctx).hasNotFailed().doesNotHaveBean("sentinelExternalFeignAdapter"));
        enabled.withBean(ExternalFeignConfiguration.Protection.class, () -> (operation, action) -> action.execute())
            .run(ctx -> assertThat(ctx).hasSingleBean(ExternalFeignConfiguration.Protection.class)
                .doesNotHaveBean(SentinelExternalFeignAdapter.class));
    }
}
