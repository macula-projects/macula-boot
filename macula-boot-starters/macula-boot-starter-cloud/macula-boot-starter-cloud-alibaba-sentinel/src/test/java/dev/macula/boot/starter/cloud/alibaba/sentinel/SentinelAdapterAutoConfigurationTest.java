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

    /** 只有应用显式开启、有声明、有依赖时才注册独立的加载组件。 */
    @Test
    void requiresAnExplicitContractAndNacos() {
        enabled.run(ctx -> assertThat(ctx).doesNotHaveBean(SentinelMockSubscription.class));
        enabled.withBean(SentinelMockContract.JsonQueries.class,
            () -> SentinelMockContract.jsonQueries(SentinelMockRegistryTest.Queries.class)).run(ctx -> {
            assertThat(ctx).hasSingleBean(SentinelMockSubscription.class);
            assertThat(ctx.getBean(SentinelMockRegistry.class).json("fixture.orders")).isTrue();
        });
        enabled.withBean(SentinelMockContract.class, SentinelMockRegistryTest::contract)
            .run(ctx -> assertThat(ctx).hasSingleBean(SentinelMockSubscription.class).hasSingleBean(SentinelMockRegistry.class));
        enabled.withClassLoader(new FilteredClassLoader("com.alibaba.nacos.api"))
            .withBean(SentinelMockContract.class, SentinelMockRegistryTest::contract)
            .run(ctx -> assertThat(ctx).hasNotFailed().doesNotHaveBean("sentinelMockSubscription"));
        runner.withBean(SentinelMockContract.class, SentinelMockRegistryTest::contract)
            .run(ctx -> assertThat(ctx).doesNotHaveBean(SentinelMockRegistry.class));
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

    /** 仅实际绑定同一个注册表的 Feign 保护器能证明本实例支持 JSON 兜底。 */
    @Test
    void verifiesInstalledJsonProtection() {
        var configured = enabled.withConfiguration(AutoConfigurations.of(SentinelManagementAutoConfiguration.class))
            .withBean("managementSecurityFilterChain", Object.class, Object::new)
            .withBean(SentinelMockContract.class, SentinelMockRegistryTest::jsonContract)
            .withPropertyValues("macula.security.management.enabled=true", "management.server.port=9011");
        configured.run(ctx -> {
            var registry = ctx.getBean(SentinelMockRegistry.class);
            registry.install("a".repeat(64), "[]");
            assertThat(ctx.getBean(SentinelSnapshotEndpoint.class).snapshot()).containsKey("mock");
            assertThat(SentinelAdapterAutoConfiguration.Adapters.ExternalFeign.bound(ctx.getBeanFactory(),
                new SentinelMockRegistry(java.util.List.of(SentinelMockRegistryTest.jsonContract())))).isFalse();
        });
        for (var missing : java.util.List.of(configured.withPropertyValues("feign.sentinel.enabled=false"),
            configured.withClassLoader(new FilteredClassLoader("dev.macula.boot.starter.feign", "feign")),
            configured.withBean(ExternalFeignConfiguration.Protection.class, () -> (operation, call) -> call.execute()))) {
            missing.run(ctx -> {
                ctx.getBean(SentinelMockRegistry.class).install("a".repeat(64), "[]");
                assertThat(ctx.getBean(SentinelSnapshotEndpoint.class).snapshot()).doesNotContainKey("mock");
            });
        }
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
