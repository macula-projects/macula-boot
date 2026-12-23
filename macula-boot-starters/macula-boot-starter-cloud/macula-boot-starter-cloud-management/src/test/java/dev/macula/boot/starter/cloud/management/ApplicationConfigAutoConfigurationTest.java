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
import org.springframework.cloud.context.environment.EnvironmentChangeEvent;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.mock.env.MockEnvironment;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 验证中间件端点的按需装配、请求标识、刷新一致性与普通配置视图隔离。
 *
 * @author Macula
 * @since 6.1.0
 */
class ApplicationConfigAutoConfigurationTest {
    private static final String EXPOSE = "management.endpoints.web.exposure.include=applicationconfig,middlewareconfig";
    private static final String USER = "macula.security.management.username=middleware-test";
    private static final String PASSWORD = "macula.security.management.password=middleware-fixture";
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
        .withConfiguration(AutoConfigurations.of(ApplicationConfigAutoConfiguration.class))
        .withPropertyValues("macula.security.management.enabled=true", "management.server.port=9100");
    private final ApplicationContextRunner secured = runner.withBean("managementSecurityFilterChain", Object.class, Object::new);

    /** 无安全链、缺少管理凭据或未明确曝光时均不注册。 */
    @Test
    void requiresManagementChainExplicitExposureAndBothCredentials() {
        runner.withPropertyValues(EXPOSE, USER, PASSWORD).run(c -> assertThat(c).doesNotHaveBean(MiddlewareConfigEndpoint.class));
        for (String[] properties : List.of(new String[]{EXPOSE}, new String[]{EXPOSE, USER}, new String[]{EXPOSE, PASSWORD},
            new String[]{USER, PASSWORD}, new String[]{"management.endpoints.web.exposure.include=*", USER, PASSWORD},
            new String[]{EXPOSE, USER, PASSWORD, "management.endpoints.web.exposure.exclude=middlewareconfig"},
            new String[]{EXPOSE, USER, PASSWORD, "management.endpoint.middlewareconfig.access=none"})) {
            secured.withPropertyValues(properties).run(c -> {
                assertThat(c).hasSingleBean(ApplicationConfigEndpoint.class);
                assertThat(c).doesNotHaveBean(MiddlewareConfigEndpoint.class);
            });
        }
        secured.withPropertyValues(EXPOSE, USER, PASSWORD, "macula.security.management.enabled=false")
            .run(c -> assertThat(c).doesNotHaveBean(MiddlewareConfigEndpoint.class));
    }

    /** 不引入强制 Cloud、数据库和消息依赖。环境变量可绑定管理账号，应用提供端点时自动退让。 */
    @Test
    void respectsOptionalClassesAndOverrides() {
        var enabled = secured.withPropertyValues(EXPOSE, USER, PASSWORD);
        enabled.withClassLoader(new FilteredClassLoader("org.springframework.boot.actuate"))
            .run(c -> assertThat(c).doesNotHaveBean(MiddlewareConfigEndpoint.class));
        enabled.withClassLoader(new FilteredClassLoader("org.springframework.cloud", "com.alibaba.druid", "org.redisson",
            "org.apache.rocketmq")).run(c -> assertThat(c).hasSingleBean(MiddlewareConfigEndpoint.class));
        var custom = new MiddlewareConfigEndpoint(new MockEnvironment());
        enabled.withBean(MiddlewareConfigEndpoint.class, () -> custom)
            .run(c -> assertThat(c.getBean(MiddlewareConfigEndpoint.class)).isSameAs(custom));
        secured.withPropertyValues(EXPOSE).withInitializer(context -> context.getEnvironment().getPropertySources()
            .addFirst(new SystemEnvironmentPropertySource("systemEnvironment", Map.of(
                "MACULA_SECURITY_MANAGEMENT_USERNAME", "middleware-test",
                "MACULA_SECURITY_MANAGEMENT_PASSWORD", "middleware-fixture"))))
            .run(c -> assertThat(c).hasSingleBean(MiddlewareConfigEndpoint.class));
    }

    /** A→B→A 后进程不变，修订单调增长，旧确认与请求标识不能重用。 */
    @Test
    void changesGenerationAcrossRefreshAndRejectsReplay() {
        secured.withPropertyValues(EXPOSE, USER, PASSWORD, "spring.application.name=orders").run(context -> {
            var endpoint = context.getBean(MiddlewareConfigEndpoint.class);
            var env = context.getEnvironment();
            env.setActiveProfiles("local", "docker");
            String key = "spring.data.redis.host";
            env.getPropertySources().addFirst(new MapPropertySource("NACOS[orders]", Map.of(key, "cache-a")));
            String nonce = MiddlewareConfigSnapshot.newNonce();
            var first = endpoint.snapshot(nonce);
            assertThat(first.profile()).isEqualTo("docker");
            assertThat(first.values()).containsOnlyKeys(key);
            assertThat(first.toString()).doesNotContain(nonce, "cache-a");
            assertThatThrownBy(first.values()::clear).isInstanceOf(UnsupportedOperationException.class);
            assertThat(endpoint.read(nonce).getStatus()).isEqualTo(400);
            for (String host : List.of("cache-b", "cache-a")) {
                env.getPropertySources().replace("NACOS[orders]", new MapPropertySource("NACOS[orders]", Map.of(key, host)));
                context.publishEvent(new EnvironmentChangeEvent(context, Set.of(key)));
                var current = endpoint.snapshot(MiddlewareConfigSnapshot.newNonce());
                assertThat(current.bootId()).isEqualTo(first.bootId());
                assertThat(current.values()).containsEntry(key, host);
                assertThat(current.generation()).isEqualTo(first.generation() + (host.equals("cache-b") ? 1 : 2));
            }
        });
    }

    /** 模拟属性绑定时的并发刷新，禁止返回混合两个修订的连接。 */
    @Test
    void rejectsAnInterleavedRefresh() {
        var env = new MockEnvironment().withProperty("spring.application.name", "orders");
        env.setActiveProfiles("prd");
        var endpoint = new MiddlewareConfigEndpoint(env);
        env.getPropertySources().addFirst(new MapPropertySource("changing", Map.of("spring.data.redis.host", "cache")) {
            /** 在 Binder 读取目标字段时通知当前实例发生了刷新。 */
            @Override
            public Object getProperty(String name) {
                if ("spring.data.redis.host".equals(name)) {
                    endpoint.onApplicationEvent(new EnvironmentChangeEvent(Set.of(name)));
                }
                return super.getProperty(name);
            }
        });
        assertThat(endpoint.read(MiddlewareConfigSnapshot.newNonce()).getStatus()).isEqualTo(503);
    }

    /** 接收端拒绝白名单外字段和伪造的失效标记，避免外部快照夹带原始配置。 */
    @Test
    void rejectsUnexpectedRemoteFields() {
        for (String key : List.of("private.token", "spring.datasource.custom.url", "spring.flyway.user",
            "spring.data.redis.extra.password", "spring.data.redis.unsupported", "rocketmq.producer.group")) {
            assertThatThrownBy(() -> new MiddlewareConfigSnapshot(MiddlewareConfigSnapshot.newNonce(), "orders", "prd",
                "process", 1, Map.of(key, "private-fixture"))).isInstanceOf(IllegalArgumentException.class)
                .hasNoCause().hasMessageNotContaining("private-fixture");
        }
    }

    /** 只接受约定的环境和规范随机标识，失败响应不包含底层异常。 */
    @Test
    void rejectsInvalidNonceAndAmbiguousProfiles() {
        var env = new MockEnvironment().withProperty("spring.application.name", "orders");
        var endpoint = new MiddlewareConfigEndpoint(env);
        for (String invalid : List.of("", "short", "x".repeat(43), "a".repeat(42) + "=", "x".repeat(128))) {
            assertThat(endpoint.read(invalid).getStatus()).isEqualTo(400);
        }
        for (String[] invalid : List.of(new String[0], new String[]{"custom"}, new String[]{"dev", "prd"},
            new String[]{"docker", "dev", "local"})) {
            env.setActiveProfiles(invalid);
            assertThatThrownBy(() -> MiddlewareConfigSnapshot.profile(invalid)).isInstanceOf(IllegalArgumentException.class);
            assertThat(endpoint.read(MiddlewareConfigSnapshot.newNonce()).getStatus()).isEqualTo(503);
            assertThatThrownBy(() -> endpoint.snapshot(MiddlewareConfigSnapshot.newNonce()))
                .isInstanceOf(IllegalStateException.class).hasNoCause();
        }
    }
}
