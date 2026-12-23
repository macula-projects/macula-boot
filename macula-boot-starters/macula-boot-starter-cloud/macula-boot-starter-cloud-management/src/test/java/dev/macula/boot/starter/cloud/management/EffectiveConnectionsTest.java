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
import org.springframework.boot.origin.OriginTrackedValue;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.SimpleCommandLinePropertySource;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.mock.env.MockEnvironment;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 验证固定连接投影与 Spring 生效值一致，各域独立失败并拒绝猜测缺省地址。
 *
 * @author Macula
 * @since 6.1.0
 */
class EffectiveConnectionsTest {

    /** 仅有激活的应用文件时也可以读取连接，启动参数和系统环境按 Spring 既有优先级覆盖。 */
    @Test
    void resolvesOnlyEffectiveSpringFieldsWithoutRemoteDocuments() {
        var env = new MockEnvironment();
        env.getPropertySources().addFirst(new MapPropertySource("application.yml", Map.of(
            "spring.datasource.url", "jdbc:mysql://db:${MYSQL_PORT:3306}/orders",
            "spring.datasource.username", "declared",
            "spring.datasource.password", "${APP_PASSWORD}",
            "spring.datasource.druid.filter.wall.enabled", true,
            "spring.flyway.enabled", false,
            "spring.flyway.baselineOnMigrate", true,
            "spring.flyway.locations[0]", "classpath:db/migration",
            "spring.data.redis.host", "cache",
            "spring.data.redis.database", 5,
            "spring.data.redis.password", "${CACHE_PASSWORD:}")));
        env.getPropertySources().addFirst(new SystemEnvironmentPropertySource("systemEnvironment", Map.of(
            "MYSQL_PORT", "13306", "APP_PASSWORD", "db-value", "SPRING_DATASOURCE_USERNAME", "effective",
            "SPRING_DATA_REDIS_HOST", "overridden", "UNRELATED", "not-a-connection")));
        env.getPropertySources().addFirst(new SimpleCommandLinePropertySource("--spring.data.redis.host=argument",
            "--private.value=not-a-connection", "--macula.middleware.redis.prefix=order:"));
        assertThat(EffectiveConnections.read(env)).containsExactlyInAnyOrderEntriesOf(Map.of(
            "spring.datasource.url", "jdbc:mysql://db:13306/orders",
            "spring.datasource.username", "effective", "spring.datasource.password", "db-value",
            "spring.flyway.enabled", "false", "spring.flyway.baseline-on-migrate", "true",
            "spring.flyway.locations", "classpath:db/migration",
            "spring.data.redis.host", "argument", "spring.data.redis.database", "5",
            "spring.data.redis.password", ""));
    }

    /** 每次按优先级重新取值，模拟 Nacos 动态替换的来源包装值，避免缓存旧密码。 */
    @Test
    void rebindsRefreshedSourcesOnEveryCall() {
        var env = new MockEnvironment().withProperty("spring.data.redis.host", "file")
            .withProperty("spring.data.redis.password", "first");
        env.getPropertySources().addFirst(new MapPropertySource("NACOS[orders]", Map.of(
            "spring.data.redis.host", OriginTrackedValue.of("second"),
            "spring.data.redis.password", OriginTrackedValue.of("${DB_VALUE:second-password}"))));
        assertThat(EffectiveConnections.read(env)).containsEntry("spring.data.redis.host", "second")
            .containsEntry("spring.data.redis.password", "second-password");
        env.getPropertySources().remove("NACOS[orders]");
        assertThat(EffectiveConnections.read(env)).containsEntry("spring.data.redis.host", "file")
            .containsEntry("spring.data.redis.password", "first");
    }

    /** Druid 主库、分库和 dynamic 逐别名独立投影，保留原始大小写、下划线与短横线。 */
    @Test
    void preservesDataSourceAliasesAndOnlyConnectionFields() {
        var env = new MockEnvironment().withProperty("spring.datasource.druid.url", "jdbc:mysql://db/main")
            .withProperty("spring.datasource.username", "base")
            .withProperty("spring.datasource.druid.master.url", "jdbc:mysql://db/ids")
            .withProperty("spring.datasource.druid.master.username", "id-user")
            .withProperty("spring.datasource.druid.master.initialSize", "3")
            .withProperty("spring.datasource.dynamic.datasource.replica_A-1.url", "jdbc:mysql://reader/analytics")
            .withProperty("spring.datasource.dynamic.datasource.replica_A-1.password", "read-value")
            .withProperty("spring.datasource.dynamic.datasource.replica_A-1.hikari.maximum-pool-size", "10");
        assertThat(EffectiveConnections.read(env)).containsExactlyInAnyOrderEntriesOf(Map.of(
            "spring.datasource.druid.url", "jdbc:mysql://db/main", "spring.datasource.username", "base",
            "spring.datasource.druid.master.url", "jdbc:mysql://db/ids",
            "spring.datasource.druid.master.username", "id-user",
            "spring.datasource.dynamic.datasource.replica_A-1.url", "jdbc:mysql://reader/analytics",
            "spring.datasource.dynamic.datasource.replica_A-1.password", "read-value"));
    }

    /** 不同来源声明同名库、未解析的口令及超量分库都不可部分返回。 */
    @Test
    void isolatesAmbiguousOrUnresolvedDatabases() {
        var env = new MockEnvironment().withProperty("spring.data.redis.host", "cache")
            .withProperty("spring.datasource.druid.master.url", "jdbc:mysql://db/ids")
            .withProperty("spring.datasource.dynamic.datasource.master.url", "jdbc:mysql://db/other");
        assertThat(EffectiveConnections.read(env)).containsExactlyInAnyOrderEntriesOf(Map.of(
            "spring.datasource.unsupported", "true", "spring.data.redis.host", "cache"));
        var unresolved = new MockEnvironment().withProperty("spring.datasource.url", "jdbc:mysql://db/ids")
            .withProperty("spring.datasource.password", "${MISSING}");
        assertThat(EffectiveConnections.read(unresolved)).containsOnlyKeys("spring.datasource.unsupported");
        var many = new MockEnvironment();
        for (int index = 0; index < 33; index++) {
            many.setProperty("spring.datasource.druid.db" + index + ".url", "jdbc:mysql://db/db" + index);
        }
        assertThat(EffectiveConnections.read(many)).containsOnlyKeys("spring.datasource.unsupported");
    }

    /** 未知迁移选项只禁用迁移，保留数据库本身。 */
    @Test
    void blocksUnknownFlywaySettingsWithoutSendingThem() {
        for (String option : List.of("user", "password", "url", "locations[1]", "placeholders.secret", "init-sqls[0]")) {
            var env = new MockEnvironment().withProperty("spring.datasource.url", "jdbc:mysql://db/app")
                .withProperty("spring.flyway.enabled", "false").withProperty("spring.flyway." + option, "sensitive");
            assertThat(EffectiveConnections.read(env)).containsExactlyInAnyOrderEntriesOf(Map.of(
                "spring.datasource.url", "jdbc:mysql://db/app", "spring.flyway.unsupported", "true"));
        }
    }

    /** 网关分别使用两个 Redis 客户端的实际绑定，旧运维范围配置不进入快照。 */
    @Test
    void keepsBothGatewayClientsSeparate() {
        var env = new MockEnvironment().withProperty("spring.application.name", "macula-cloud-gateway")
            .withProperty("spring.data.redis.host", "unused")
            .withProperty("spring.redis.host", "primary").withProperty("spring.redis.password", "primary-value")
            .withProperty("spring.redis.system.host", "system").withProperty("spring.redis.system.database", "2")
            .withProperty("spring.redis.system.password", "system-value")
            .withProperty("macula.middleware.redis.dedicated", "true")
            .withProperty("macula.middleware.redis.prefix", "gw:")
            .withProperty("macula.middleware.redis.system.dedicated", "false")
            .withProperty("macula.middleware.redis.system.prefix", "sys:");
        assertThat(EffectiveConnections.read(env)).containsExactlyInAnyOrderEntriesOf(Map.of(
            "spring.redis.host", "primary", "spring.redis.password", "primary-value",
            "spring.redis.system.host", "system", "spring.redis.system.database", "2",
            "spring.redis.system.password", "system-value"));
        env.setProperty("spring.redis.system.cluster.nodes[0]", "node:6379");
        assertThat(EffectiveConnections.read(env)).containsEntry("spring.redis.host", "primary")
            .containsEntry("spring.redis.system.unsupported", "true")
            .doesNotContainKeys("spring.redis.system.password", "macula.middleware.redis.system.prefix");
    }

    /** 接收侧拒绝旧的 Redis 范围字段，RocketMQ 仍按独立规则校验。 */
    @Test
    void rejectsRetiredRedisScopeFields() {
        for (String suffix : List.of("prefix", "system.prefix", "dedicated", "system.dedicated")) {
            assertThatThrownBy(() -> EffectiveConnections.validate("macula.middleware.redis." + suffix, "true"))
                .isInstanceOf(IllegalArgumentException.class);
        }
        EffectiveConnections.validate("macula.middleware.rocketmq.dedicated", "true");
    }

    /** 禁止把单机默认参数当作集群或自定义客户端的连接，不读取 Redisson 的文件或内联配置。 */
    @Test
    void neverGuessesLocalOrCustomRedis() {
        assertThat(EffectiveConnections.read(new MockEnvironment())).isEmpty();
        for (String key : List.of("spring.data.redis.url", "spring.data.redis.sentinel.master",
            "spring.data.redis.cluster.nodes[0]", "spring.data.redis.ssl.bundle",
            "spring.redis.redisson.config", "spring.redis.redisson.file")) {
            var env = new MockEnvironment().withProperty("spring.data.redis.host", "ignored")
                .withProperty(key, "sensitive").withProperty("rocketmq.name-server", "mq:9876");
            assertThat(EffectiveConnections.read(env)).containsExactlyInAnyOrderEntriesOf(Map.of(
                "spring.data.redis.unsupported", "true", "rocketmq.name-server", "mq:9876"));
        }
    }

    /** 统一处理横线和驼峰绑定，支持列表及逗号形式的范围。 */
    @Test
    void readsSeparateRocketMqClientsAndScopes() {
        var env = new MockEnvironment().withProperty("rocketmq.nameServer", "mq:9876")
            .withProperty("rocketmq.producer.accessKey", "a").withProperty("rocketmq.producer.secret-key", "b")
            .withProperty("rocketmq.consumer.namespace", "orders").withProperty("rocketmq.producer.tls-enable", "true")
            .withProperty("rocketmq.producer.customized-trace-topic", "trace")
            .withProperty("rocketmq.producer.group", "not-a-scope")
            .withProperty("macula.middleware.rocketmq.topics[0]", "topic-a")
            .withProperty("macula.middleware.rocketmq.topics[1]", "topic-b")
            .withProperty("macula.middleware.rocketmq.groups", "g1,g2")
            .withProperty("macula.middleware.rocketmq.broker-ports[0]", "10911");
        assertThat(EffectiveConnections.read(env)).containsExactlyInAnyOrderEntriesOf(Map.of(
            "rocketmq.name-server", "mq:9876", "rocketmq.producer.access-key", "a",
            "rocketmq.producer.secret-key", "b", "rocketmq.consumer.namespace", "orders",
            "rocketmq.producer.tls-enable", "true", "rocketmq.producer.customized-trace-topic", "trace",
            "macula.middleware.rocketmq.topics", "topic-a,topic-b", "macula.middleware.rocketmq.groups", "g1,g2",
            "macula.middleware.rocketmq.broker-ports", "10911"));
    }

    /** 仅按已知的 MySQL 数据源语义投影，拒绝可重定向目标的自定义工厂及驱动参数。 */
    @Test
    void rejectsCustomPoolsAndConflictingAliases() {
        var env = new MockEnvironment().withProperty("spring.datasource.url", "jdbc:mysql://db/main")
            .withProperty("spring.datasource.type", "com.alibaba.druid.pool.DruidDataSource")
            .withProperty("spring.datasource.driver-class-name", "com.mysql.cj.jdbc.Driver");
        assertThat(EffectiveConnections.read(env)).containsOnlyKeys("spring.datasource.url");
        for (String key : List.of("type", "driver-class-name", "jndi-name", "hikari.jdbc-url",
            "hikari.dataSourceProperties.serverName", "druid.connection-properties")) {
            var custom = new MockEnvironment().withProperty("spring.datasource.url", "jdbc:mysql://db/main")
                .withProperty("spring.datasource." + key, "custom");
            assertThat(EffectiveConnections.read(custom)).containsOnlyKeys("spring.datasource.unsupported");
        }
        env.setProperty("spring.datasource.dynamic.datasource.main_db.url", "jdbc:mysql://db/one");
        env.setProperty("spring.datasource.dynamic.datasource.maindb.url", "jdbc:mysql://db/two");
        assertThat(EffectiveConnections.read(env)).containsOnlyKeys("spring.datasource.unsupported");
    }

    /** 属性数量超限时只标记当前类型，其他中间件仍可读取；不序列化非标量配置。 */
    @Test
    void isolatesAnOversizedSourceAndNonScalarValues() {
        var env = new MockEnvironment().withProperty("spring.data.redis.host", "cache")
            .withProperty("rocketmq.name-server", "mq:9876");
        for (int i = 0; i < 4100; i++) {
            env.setProperty("spring.datasource.druid.filter.option" + i, "true");
        }
        env.getPropertySources().addFirst(new MapPropertySource("NACOS", Map.of("spring.data.redis.password",
            Map.of("nested", "never-expose"))));
        assertThat(EffectiveConnections.read(env)).containsExactlyInAnyOrderEntriesOf(Map.of(
            "spring.datasource.unsupported", "true", "spring.data.redis.unsupported", "true", "rocketmq.name-server", "mq:9876"));
    }

    /** 超限或未解析的连接分别返回固定标记，不把失败的原始值带入消息。 */
    @Test
    void rejectsOversizedAndInvalidFieldsIndependently() {
        var env = new MockEnvironment().withProperty("spring.data.redis.host", "cache")
            .withProperty("spring.data.redis.password", "界".repeat(3000))
            .withProperty("rocketmq.name-server", "${MQ_SERVER}")
            .withProperty("spring.datasource.url", "jdbc:mysql://db/app")
            .withProperty("spring.datasource.password", "x".repeat(8193));
        assertThat(EffectiveConnections.read(env)).containsExactlyInAnyOrderEntriesOf(Map.of(
            "spring.datasource.unsupported", "true", "spring.data.redis.unsupported", "true", "rocketmq.unsupported", "true"));
    }
}
