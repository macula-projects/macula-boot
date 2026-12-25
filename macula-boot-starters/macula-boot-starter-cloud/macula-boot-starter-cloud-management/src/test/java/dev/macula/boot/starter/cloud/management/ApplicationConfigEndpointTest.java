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
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.origin.OriginTrackedValue;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.mock.env.MockEnvironment;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 验证文件和运行配置的隔离、覆盖顺序、端口条件及二次脱敏。
 *
 * @author Rain
 * @since 6.1.0
 */
class ApplicationConfigEndpointTest {

    /** 未激活的环境只能出现在打包视图，敏感字段及注释不能出现在两类返回值中。 */
    @Test
    void showsActiveOverridesAndInactiveDocumentsWithoutSecrets() {
        var env = new MockEnvironment();
        env.setActiveProfiles("docker", "local");
        env.getPropertySources().addFirst(new MapPropertySource("Config resource 'class path resource [application.yml]'",
            Map.of("server.port", "${SERVER_PORT:8080}", "spring.cloud.sentinel.enabled", true,
                "db.password", "private-test", "api.name", "${PRIVATE_TOKEN}")));
        env.getPropertySources().addFirst(new MapPropertySource("systemEnvironment",
            Map.of("server.port", "9081", "PRIVATE_TOKEN", "never-expose", "UNRELATED", "other")));
        var yaml = """
            # never-expose
            server:
              port: ${SERVER_PORT:8080}
            db:
              password: private-test
            ---
            spring:
              config:
                activate:
                  on-profile: prd
            keys:
              - secret: raw-secret
            """;
        var result = new ApplicationConfigEndpoint(env, new ByteArrayResource(yaml.getBytes(StandardCharsets.UTF_8))).snapshot();
        assertThat(result.profiles()).containsExactly("docker", "local");
        assertThat(result.settings()).contains(new ApplicationConfigSnapshot.Setting("server.port", "${SERVER_PORT:8080}", "9081",
            "systemEnvironment"));
        assertThat(result.settings().toString()).contains("effective=true").doesNotContain("private-test", "never-expose", "UNRELATED", "prd");
        assertThat(result.yaml()).contains("8080", "---", "prd", "******").doesNotContain("private-test", "never-expose", "raw-secret");
    }

    /** 追溯跨配置源占位符，只向用户展示允许的引用，保留未激活的复杂环境条件。 */
    @Test
    void tracesPublicReferencesAndMasksIndirectSecrets() {
        var env = new MockEnvironment();
        env.getPropertySources().addFirst(new MapPropertySource("application.yml", Map.of(
            "spring.cloud.nacos.namespace", "${spring.config.nacos.namespace}",
            "spring.config.nacos.namespace", "${NACOS_NAMESPACE:public}",
            "spring.config.import[0]", "optional:nacos:${spring.application.name}.yml?refreshEnabled=true",
            "spring.application.name", "orders",
            "management.server.port", "${MANAGEMENT_PORT:9091}",
            "service.name", "${SERVICE_PIN}",
            "server.port", "8080")));
        env.getPropertySources().addFirst(new NacosPropertySource());
        env.getPropertySources().addFirst(new MapPropertySource("systemEnvironment",
            Map.of("NACOS_NAMESPACE", "tenant", "SERVICE_PIN", "never-expose", "MANAGEMENT_PORT", "${SERVICE_PIN}")));
        var packaged = new ByteArrayResource("""
            spring:
              config:
                activate:
                  on-profile: "(local | docker) & !prd"
            """.getBytes(StandardCharsets.UTF_8));
        var result = new ApplicationConfigEndpoint(env, packaged).snapshot();
        assertThat(result.settings()).contains(
            new ApplicationConfigSnapshot.Setting("spring.cloud.nacos.namespace", "${spring.config.nacos.namespace}",
                "tenant", "systemEnvironment"),
            new ApplicationConfigSnapshot.Setting("server.port", "8080", "9090", "nacos"),
            new ApplicationConfigSnapshot.Setting("feature.enabled", "true", "true", "nacos"));
        assertThat(result.settings().toString()).contains("optional:nacos:orders.yml?refreshEnabled=true")
            .doesNotContain("SERVICE_PIN", "never-expose");
        assertThat(result.yaml()).contains("(local | docker) & !prd");
    }

    /**
     * 复现 Config Data 的原生属性源命名，避免管理组件依赖特定注册中心。
     *
     * @since 6.1.0
     */
    private static final class NacosPropertySource extends MapPropertySource {
        /** 同时提供一项覆盖值和一项远端独有的配置。 */
        private NacosPropertySource() {
            super("orders.yml,DEFAULT_GROUP", Map.of("server.port", OriginTrackedValue.of(9090),
                "feature.enabled", OriginTrackedValue.of(true)));
        }
    }

    /** 端点默认关闭，启用后也必须具备独立端口与管理安全链。 */
    @Test
    void requiresSeparateSecuredPort() {
        var context = new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(ApplicationConfigAutoConfiguration.class));
        context.run(c -> assertThat(c).doesNotHaveBean(ApplicationConfigEndpoint.class));
        var enabled = context.withPropertyValues("macula.security.management.enabled=true", "management.server.port=5001");
        enabled.run(c -> assertThat(c).doesNotHaveBean(ApplicationConfigEndpoint.class));
        var secured = enabled.withBean("managementSecurityFilterChain", Object.class, Object::new);
        secured.run(c -> assertThat(c).hasSingleBean(ApplicationConfigEndpoint.class));
        secured.withPropertyValues("server.port=5001").run(c -> assertThat(c).hasFailed());
    }

    /** 治理端重建外部快照时，同样屏蔽嵌套敏感值、非法来源和非配置对象。 */
    @Test
    void sanitizesUntrustedSnapshotOnConstruction() {
        var setting = new ApplicationConfigSnapshot.Setting("api.key.name", "never-expose", "never-expose", "external-url");
        var result = new ApplicationConfigSnapshot(List.of("local", "invalid/path"), List.of(setting), List.of(
            Map.of("keys", List.of(Map.of("name", "never-expose")), "server", Map.of("port", 9080),
                "db", Map.of("address", "https://user:never-expose@example.org"))));
        assertThat(result.settings().get(0).source()).isEqualTo("other");
        assertThat(result.profiles()).containsExactly("local");
        assertThat(result.yaml()).contains("9080", "******").doesNotContain("never-expose");
        assertThat(result.settings().toString()).doesNotContain("never-expose");
        assertThatThrownBy(() -> new ApplicationConfigSnapshot.Setting("a\nb", "x", "y", "other"))
            .isInstanceOf(IllegalArgumentException.class);
    }

    /** 只保留网关基础规则的安全形式，不能由普通 URL 或自定义过滤器夹带凭据。 */
    @Test
    void exposesBasicGatewayDefinitionsWithoutArbitraryFilterArguments() {
        var route = Map.of("id", "orders", "uri", "lb://orders", "predicates", List.of("Path=/orders/**"),
            "filters", List.of("StripPrefix=1", "AddRequestHeader=X-Header,never-disclose"));
        var data = Map.of("spring", Map.of("cloud", Map.of("gateway", Map.of("server",
            Map.of("webflux", Map.of("routes", List.of(route, Map.of("uri", "lb://user:never-disclose@example"))))))));
        var first = new ApplicationConfigSnapshot(List.of(), List.of(), List.of(data));
        var snapshot = new ApplicationConfigSnapshot(List.of(), List.of(), first.documents());
        assertThat(snapshot.yaml()).contains("lb://orders", "Path=/orders/**", "StripPrefix=1", "******")
            .doesNotContain("never-disclose");
        assertThat(ApplicationConfigSnapshot.display("spring.cloud.gateway.server.webflux.routes[0].uri", "lb://orders"))
            .isEqualTo("lb://orders");
        assertThat(ApplicationConfigSnapshot.display("other.uri", "lb://orders")).isEqualTo("******");
        assertThat(ApplicationConfigSnapshot.display("spring.config.import[2]", "optional:nacos:orders.yml?group=OPS&refreshEnabled=true"))
            .isEqualTo("optional:nacos:orders.yml?group=OPS&refreshEnabled=true");
    }

    /** 新增的管理身份和连接配置不改变普通监控视图的脱敏边界。 */
    @Test
    void neverExposesMiddlewareCredentialsInOrdinaryView() {
        var env = new MockEnvironment();
        env.getPropertySources().addFirst(new MapPropertySource("application.yml", Map.of(
            "macula.security.management.username", "account-fixture",
            "macula.security.management.password", "management-fixture",
            "spring.data.redis.password", "redis-fixture", "rocketmq.producer.secret-key", "mq-fixture",
            "spring.datasource.password", "database-fixture")));
        var file = new ByteArrayResource("""
            macula:
              security:
                management:
                  username: account-fixture
                  password: management-fixture
            """.getBytes(StandardCharsets.UTF_8));
        var view = new ApplicationConfigEndpoint(env, file).snapshot();
        assertThat(view.settings()).hasSize(5).allSatisfy(setting -> {
            assertThat(setting.declared()).isEqualTo(ApplicationConfigSnapshot.MASK);
            assertThat(setting.effective()).isEqualTo(ApplicationConfigSnapshot.MASK);
        });
        assertThat(view.yaml()).contains("******").doesNotContain("-fixture");
    }

    /** 语法错误不能将文件片段或异常链原样送出。 */
    @Test
    void hidesParserFailure() {
        var resource = new ByteArrayResource("key: [never-expose".getBytes(StandardCharsets.UTF_8));
        assertThatThrownBy(() -> new ApplicationConfigEndpoint(new MockEnvironment(), resource).snapshot())
            .hasMessage("Application configuration is unavailable").hasNoCause();
    }
}
