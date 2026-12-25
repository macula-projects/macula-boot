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

package dev.macula.boot.starter.security.test;

import static org.assertj.core.api.Assertions.assertThat;

import dev.macula.boot.starter.security.config.ManagementSecurityAutoConfiguration;
import dev.macula.boot.starter.security.config.ManagementSecurityProperties;
import org.junit.jupiter.api.Test;
import org.springframework.boot.actuate.endpoint.SanitizableData;
import org.springframework.boot.actuate.endpoint.Sanitizer;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;

import java.util.List;
import java.util.Map;

/**
 * 验证可选管理安全链的自动配置边界。
 *
 * @author Rain
 * @since 6.1.0
 */
class ManagementSecurityAutoConfigurationTest {

    private final WebApplicationContextRunner contextRunner = new WebApplicationContextRunner()
        .withConfiguration(AutoConfigurations.of(ManagementSecurityAutoConfiguration.class));

    /**
     * 默认不装配管理安全链。
     */
    @Test
    void doesNotConfigureManagementSecurityByDefault() {
        contextRunner.run(context -> assertThat(context).doesNotHaveBean("managementSecurityFilterChain"));
    }

    /**
     * 不依赖 Actuator 的应用可以启动，管理安全开关不会加载不可用的类。
     */
    @Test
    void doesNotConfigureManagementSecurityWithoutActuator() {
        contextRunner.withClassLoader(new FilteredClassLoader("org.springframework.boot.actuate"))
            .withPropertyValues("macula.security.management.enabled=true")
            .run(context -> assertThat(context).doesNotHaveBean("managementSecurityFilterChain"));
    }

    /** Sentinel 本身启用时也不能隐式打开独立管理安全链。 */
    @Test
    void sentinelDoesNotEnableTheManagementListener() {
        contextRunner.withPropertyValues("spring.cloud.sentinel.enabled=true")
            .run(context -> assertThat(context).doesNotHaveBean("managementSecurityFilterChain"));
    }

    /**
     * 仅向已授权的管理身份展示低风险原值和长变量的首尾。
     */
    @Test
    void exposesOnlyOriginalSafeEnvironmentValues() {
        var sanitizer = new Sanitizer(List.of(ManagementSecurityAutoConfiguration.managementEnvironmentSanitizer()));
        var env = new SystemEnvironmentPropertySource("systemEnvironment",
            Map.of("TZ", "UTC", "LANG", "${SECRET}", "SECRET", "hidden", "DB_PASSWORD", "ab123456yz"));
        var config = new MapPropertySource("config", Map.of("TZ", "override"));
        var password = new SanitizableData(env, "DB_PASSWORD", "ab123456yz");
        assertThat(sanitizer.sanitize(password, true)).isEqualTo("ab******yz");
        assertThat(sanitizer.sanitize(password, false)).isEqualTo(SanitizableData.SANITIZED_VALUE);
        var timezone = new SanitizableData(env, "TZ", "UTC");
        assertThat(sanitizer.sanitize(timezone, true)).isEqualTo("UTC");
        assertThat(sanitizer.sanitize(timezone, false)).isEqualTo(SanitizableData.SANITIZED_VALUE);
        for (var data : List.of(new SanitizableData(env, "SECRET", "hidden"),
            new SanitizableData(config, "TZ", "override"), new SanitizableData(env, "LANG", "hidden"))) {
            assertThat(sanitizer.sanitize(data, true)).isEqualTo(SanitizableData.SANITIZED_VALUE);
        }
    }

    /** 验证配置白名单、敏感值长度边界及管理端重复处理。 */
    @Test
    void displaysConfigurationAndMasksCredentialsByLength() {
        var sanitizer = new Sanitizer(List.of(ManagementSecurityAutoConfiguration.managementEnvironmentSanitizer()));
        Map<String, Object> values = Map.of("SERVER_PORT", "9081", "MANAGEMENT_ENABLED", "true",
            "SPRING_PROFILES_ACTIVE", "docker", "NACOS_SERVER_ADDR", "nacos:8848", "NACOS_NAMESPACE", "MACULA5",
            "IAM_ISSUER_URI", "https://iam.example.org/login", "SHORT", "12345678", "PASSWORD", "123456789",
            "UNKNOWN", "123456789012345", "API_TOKEN", "1234567890123456");
        var env = new SystemEnvironmentPropertySource("systemEnvironment", values);
        var masks = Map.of("SHORT", "******", "PASSWORD", "12******89", "UNKNOWN", "12******45",
            "API_TOKEN", "1234********3456");
        values.forEach((key, value) -> {
            var data = new SanitizableData(env, key, value);
            assertThat(sanitizer.sanitize(data, true)).isEqualTo(masks.getOrDefault(key, value.toString()));
            assertThat(sanitizer.sanitize(data, false)).isEqualTo(SanitizableData.SANITIZED_VALUE);
        });
        for (String uri : List.of("https://user:password@issuer.test", "https://issuer.test/?token=fixture")) {
            var source = new SystemEnvironmentPropertySource("systemEnvironment", Map.of("IAM_ISSUER_URI", uri));
            var data = new SanitizableData(source, "IAM_ISSUER_URI", uri);
            assertThat(sanitizer.sanitize(data, true)).isNotEqualTo(uri);
        }
    }

    /** 管理端口只绑定一个账号，日志不能泄漏凭据。 */
    @Test
    void bindsOneAccount() {
        management().withPropertyValues("macula.security.management.username=operator",
            "macula.security.management.password=operator-fixture").run(context -> {
                assertThat(context).hasBean("managementSecurityFilterChain");
                var properties = context.getBean(ManagementSecurityProperties.class);
                assertThat(properties.username()).isEqualTo("operator");
                assertThat(properties.toString()).doesNotContain("operator");
            });
    }

    /** 仅旧变量、缺项和不符合 Basic 或 BCrypt 约束的值都不能启动。 */
    @Test
    void rejectsMissingOrMalformedCredentials() {
        String user = "macula.security.management.username=";
        String password = "macula.security.management.password=";
        for (String[] bad : List.of(new String[]{"MANAGEMENT_OPENAPI_USERNAME=docs", "MANAGEMENT_OPENAPI_PASSWORD=fixture"},
            new String[]{user + "operator"}, new String[]{password + "fixture"},
            new String[]{user + "colon:name", password + "fixture"},
            new String[]{user + "operator", password + "界".repeat(25)})) {
            management().withPropertyValues(bad).run(context -> {
                assertThat(context).hasFailed();
                assertThat(context.getStartupFailure()).hasRootCauseInstanceOf(IllegalStateException.class);
                assertThat(context.getStartupFailure().getMessage()).doesNotContain("fixture");
            });
        }
    }

    /** 监控的 env 接口完全遮蔽管理账号，即使是可按长度部分显示的长环境变量。 */
    @Test
    void hidesAllManagementCredentialFragmentsFromMonitoring() {
        var sanitizer = new Sanitizer(List.of(ManagementSecurityAutoConfiguration.managementEnvironmentSanitizer()));
        for (String name : List.of("MACULA_SECURITY_MANAGEMENT_USERNAME",
            "MACULA_SECURITY_MANAGEMENT_PASSWORD", "macula.security.management.password")) {
            var value = "long-service-credential";
            var source = new SystemEnvironmentPropertySource("systemEnvironment", Map.of(name, value));
            assertThat(sanitizer.sanitize(new SanitizableData(source, name, value), true))
                .isEqualTo(SanitizableData.SANITIZED_VALUE);
        }
    }

    /** 在模拟的 Servlet 上下文实际构建管理认证器，确保条件异常来自账号校验。 */
    private WebApplicationContextRunner management() {
        return contextRunner.withUserConfiguration(WebSecurity.class).withPropertyValues(
            "management.server.port=9100", "macula.security.management.enabled=true");
    }

    /**
     * 为单元测试提供 HttpSecurity，不启动真实监听器。
     *
     * @since 6.1.0
     */
    @Configuration(proxyBeanMethods = false)
    @EnableWebSecurity
    static class WebSecurity {
    }

    /** 仅列出依赖端点不会隐式打开管理服务。 */
    @Test
    void dependenciesDoNotExposeAnUnauthenticatedManagementPort() {
        contextRunner.withPropertyValues("management.endpoints.web.exposure.include=dependencies")
            .run(context -> assertThat(context).doesNotHaveBean("managementSecurityFilterChain"));
    }
}
