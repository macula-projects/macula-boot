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

import com.alibaba.druid.filter.FilterAdapter;
import com.alibaba.druid.pool.DruidDataSource;
import dev.macula.boot.starter.redis.config.RedissonAutoConfigurationCustomizer;
import io.netty.bootstrap.Bootstrap;
import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.redisson.Redisson;
import org.redisson.api.NodeType;
import org.redisson.api.RScript;
import org.redisson.connection.ConnectionListener;
import org.redisson.client.NettyHook;
import org.redisson.client.RedisException;
import org.redisson.client.codec.StringCodec;
import org.redisson.client.protocol.CommandData;
import org.redisson.client.protocol.CommandsData;
import org.redisson.client.protocol.RedisCommands;
import org.redisson.config.Config;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.net.InetSocketAddress;
import java.sql.SQLException;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/**
 * 验证 Druid 实际执行、连接池即时读数以及 Redisson 命令级异步计量。
 *
 * @author Macula
 * @since 6.1.0
 */
class DataDependencyIT {

    private final ApplicationContextRunner context = new ApplicationContextRunner()
        .withBean(DependencyRegistry.class)
        .withUserConfiguration(DruidDependencyCollector.Registration.class, RedisDependencyCollector.Registration.class);

    /** 两个连接池共用同一个 H2 内存库，分别记录语句执行、批量和失败。 */
    @Test
    void measuresStatementsAndLivePoolsSeparately() {
        var existing = new FilterAdapter() { };
        var writer = pool(1);
        writer.getProxyFilters().add(existing);
        context.withBean("writer", DruidDataSource.class, () -> writer)
            .withBean("reader", DruidDataSource.class, () -> pool(3))
            .run(ctx -> {
                var registry = ctx.getBean(DependencyRegistry.class);
                var reader = ctx.getBean("reader", DruidDataSource.class);
                assertThat(writer.getProxyFilters()).contains(existing);
                assertThat(entry(registry, "writer").calls()).isZero();
                assertThat(entry(registry, "reader").max()).isEqualTo(3);
                try (var connection = writer.getConnection(); var statement = connection.createStatement()) {
                    statement.execute("create table private_fixture (id int primary key)");
                    try (var prepared = connection.prepareStatement("insert into private_fixture values (?)")) {
                        prepared.setInt(1, 1);
                        prepared.executeUpdate();
                        prepared.setInt(1, 2);
                        prepared.addBatch();
                        prepared.setInt(1, 3);
                        prepared.addBatch();
                        assertThat(prepared.executeBatch()).hasSize(2);
                        assertThatThrownBy(prepared::executeUpdate).isInstanceOf(SQLException.class);
                    }
                    assertThat(entry(registry, "writer").active()).isEqualTo(1);
                    assertThat(entry(registry, "reader").active()).isZero();
                    try (var other = reader.getConnection();
                         var query = other.createStatement();
                         var rows = query.executeQuery("select count(*) from private_fixture")) {
                        assertThat(rows.next()).isTrue();
                        assertThat(rows.getInt(1)).isEqualTo(3);
                        assertThat(entry(registry, "reader").active()).isEqualTo(1);
                    }
                }
                var result = entry(registry, "writer");
                assertThat(result.kind()).isEqualTo("DATABASE");
                assertThat(result.active()).isZero();
                assertThat(result.waiting()).isZero();
                assertThat(result.pool().idle()).isEqualTo(writer.getPoolingCount()).isOne();
                assertThat(result.pool().activePeak()).isOne();
                assertThat(entry(registry, "reader").pool().idle()).isOne();
                assertThat(result.calls()).isEqualTo(4);
                assertThat(result.failures()).isEqualTo(1);
                assertThat(result.totalNanos()).isPositive();
                assertThat(entry(registry, "reader").calls()).isOne();
                assertThat(registry.snapshot().toString()).doesNotContain("jdbc:", "private_fixture", "select count");
                var details = registry.snapshot(true).databaseOperations();
                assertThat(details.toString()).contains("private_fixture").doesNotContain("jdbc:");
                assertThat(details.operations()).extracting(DependencySnapshot.Operation::template)
                    .anyMatch(t -> t.startsWith("INSERT INTO private_fixture"))
                    .anyMatch(t -> t.startsWith("SELECT ") && t.contains("FROM private_fixture"))
                    .contains("BATCH");
                assertThat(details.operations().stream().mapToLong(DependencySnapshot.Operation::calls).sum())
                    .isEqualTo(result.calls() + 1);
                assertThat(details.operations().stream().mapToLong(DependencySnapshot.Operation::failures).sum()).isOne();
            });
    }

    /** 等待数应随借还连接刷新，采集时不得向已满的连接池再申请连接。 */
    @Test
    void readsWaitingThreadsWithoutBorrowingConnections() {
        var dataSource = pool(1);
        context.withBean("busy", DruidDataSource.class, () -> dataSource).run(ctx -> {
            var registry = ctx.getBean(DependencyRegistry.class);
            var waiter = new FutureTask<>(() -> {
                try (var connection = dataSource.getConnection()) {
                    return !connection.isClosed();
                }
            });
            try (var held = dataSource.getConnection()) {
                new Thread(waiter, "fixture-pool-waiter").start();
                await().atMost(Duration.ofSeconds(3)).untilAsserted(() ->
                    assertThat(entry(registry, "busy").waiting()).isEqualTo(1));
            }
            assertThat(waiter.get(3, TimeUnit.SECONDS)).isTrue();
            assertThat(entry(registry, "busy").waiting()).isZero();
            assertThat(entry(registry, "busy").calls()).isZero();
            assertThat(entry(registry, "busy").pool().waitMillis()).isEqualTo(dataSource.getNotEmptyWaitMillis());
        });
    }

    /** 保留直写普通值，凭据按字段处理，预编译参数不参与重建。 */
    @Test
    void showsJdbcTextWithoutBoundValues() {
        var dataSource = pool(1);
        context.withBean("mapped", DruidDataSource.class, () -> dataSource).run(ctx -> {
            try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
                statement.execute("create table monitor_fixture (id bigint, username varchar(50), password varchar(50))");
                statement.execute("select * from monitor_fixture where username = 'private-name' and password = 'abcdefghi'");
                try (var prepared = connection.prepareStatement("select * from monitor_fixture where username = ?")) {
                    prepared.setString(1, "private-bind");
                    prepared.executeQuery().close();
                }
            }
            var snapshot = ctx.getBean(DependencyRegistry.class).snapshot(true);
            assertThat(snapshot.toString()).contains("private-name", "ab****ghi").doesNotContain("abcdefghi", "private-bind");
            assertThat(snapshot.databaseOperations().operations())
                .filteredOn(op -> "SELECT * FROM monitor_fixture WHERE username = ?".equals(op.template()))
                .singleElement().satisfies(op -> assertThat(op.calls()).isOne());
        });
    }

    /** 网关自建的两个具名客户端保持独立，重复配置不重复安装。 */
    @Test
    void separatesNamedRedisClients() {
        var registry = new DependencyRegistry();
        var collector = new RedisDependencyCollector(registry);
        for (String alias : List.of("redis", "sysRedis")) {
            var config = new Config();
            collector.customize(config, alias);
            collector.customize(config, alias);
            var channel = new EmbeddedChannel();
            try {
                config.getNettyHook().afterChannelInitialization(channel);
                var request = command();
                channel.writeOutbound(request);
                request.getPromise().complete(null);
            } finally {
                channel.finishAndReleaseAll();
            }
        }
        var details = registry.snapshot(true).redisOperations();
        assertThat(details.operations()).extracting(DependencySnapshot.Operation::alias)
            .containsExactlyInAnyOrder("redis", "sysRedis");
        assertThat(details.operations()).allMatch(row -> row.calls() == 1 && row.template().equals("GET private_key"));
    }

    /** 使用不带持久化参数的 H2 内存库，最后一个连接关闭后销毁。 */
    private DruidDataSource pool(int max) {
        var pool = new DruidDataSource();
        pool.setUrl("jdbc:h2:mem:dependency_fixture");
        pool.setTestWhileIdle(false);
        pool.setMaxActive(max);
        pool.setMaxWait(5000);
        return pool;
    }

    /** 保留原有 NettyHook，只在每条命令完成时记录一次，批次完成和网络写入不计数。 */
    @Test
    void composesRedisHooksAndObservesIndividualCommandResults() {
        var userHook = mock(NettyHook.class);
        context.withBean("existingCustomizer", RedissonAutoConfigurationCustomizer.class,
            () -> config -> config.setNettyHook(userHook)).run(ctx -> {
                var registry = ctx.getBean(DependencyRegistry.class);
                var config = new Config();
                ctx.getBeanProvider(RedissonAutoConfigurationCustomizer.class).orderedStream()
                    .forEach(customizer -> customizer.customize(config));
                assertThat(config.getNettyHook()).isNotSameAs(userHook);
                ctx.getBean(RedisDependencyCollector.class).customize(config);
                var hook = config.getNettyHook();
                var bootstrap = new Bootstrap();
                var channel = new EmbeddedChannel();
                try {
                    hook.afterBoostrapInitialization(bootstrap);
                    hook.afterChannelInitialization(channel);
                    verify(userHook).afterBoostrapInitialization(bootstrap);
                    verify(userHook).afterChannelInitialization(channel);
                    var ping = new CommandData<>(new CompletableFuture<>(), StringCodec.INSTANCE,
                        RedisCommands.PING, new Object[0]);
                    var cancelled = command();
                    var successful = command();
                    var rejected = command();
                    var batch = new CommandsData(new CompletableFuture<>(), List.of(successful, rejected), false, false);
                    channel.writeOutbound(ping, cancelled, batch, batch);
                    assertThat(channel.<Object>readOutbound()).isSameAs(ping);
                    assertThat(channel.<Object>readOutbound()).isSameAs(cancelled);
                    assertThat(channel.<Object>readOutbound()).isSameAs(batch);
                    assertThat(channel.<Object>readOutbound()).isSameAs(batch);
                    ping.getPromise().complete(null);
                    assertThat(entry(registry, "redis").calls()).isZero();
                    assertThat(entry(registry, "redis").redis()).isEqualTo(new DependencySnapshot.Redis(3, 1, 0L));
                    cancelled.getPromise().cancel(false);
                    successful.getPromise().complete(null);
                    var failure = new RedisException("private_value");
                    rejected.getPromise().completeExceptionally(failure);
                    batch.getPromise().completeExceptionally(failure);
                    assertThat(cancelled.getPromise()).isCancelled();
                    assertThat(rejected.cause()).isSameAs(failure);
                    var result = entry(registry, "redis");
                    assertThat(result.kind()).isEqualTo("REDIS");
                    assertThat(result.redis().inFlight()).isZero();
                    channel.close().syncUninterruptibly();
                    assertThat(entry(registry, "redis").redis().connections()).isZero();
                    assertThat(result.calls()).isEqualTo(3);
                    assertThat(result.failures()).isEqualTo(2);
                    assertThat(result.totalNanos()).isPositive();
                    assertThat(result.toString()).doesNotContain("private_key", "private_value");
                    var details = registry.snapshot(true).redisOperations();
                    assertThat(details.operations()).singleElement().satisfies(op -> {
                        assertThat(op.calls()).isEqualTo(3);
                        assertThat(op.failures()).isEqualTo(2);
                    });
                    assertThat(details.toString()).contains("private_key").doesNotContain("private_value");
                } finally {
                    channel.finishAndReleaseAll();
                }
            });
    }

    /** 首次建连和另一节点的上线不计为恢复，用户的监听器仍收到原始通知。 */
    @Test
    void countsOnlyConfirmedNodeRecoveries() {
        var registry = new DependencyRegistry();
        var original = mock(ConnectionListener.class);
        var config = new Config().setConnectionListener(original);
        var collector = new RedisDependencyCollector(registry);
        collector.customize(config);
        collector.customize(config);
        var listener = config.getConnectionListener();
        var first = new InetSocketAddress("127.0.0.1", 6001);
        var other = new InetSocketAddress("127.0.0.1", 6002);
        listener.onConnect(first, NodeType.MASTER);
        listener.onDisconnect(first, NodeType.MASTER);
        listener.onConnect(other, NodeType.MASTER);
        assertThat(entry(registry, "redis").redis().reconnects()).isZero();
        listener.onConnect(first, NodeType.MASTER);
        listener.onConnect(first, NodeType.MASTER);
        verify(original).onDisconnect(first, NodeType.MASTER);
        verify(original).onConnect(other, NodeType.MASTER);
        assertThat(entry(registry, "redis").redis().reconnects()).isOne();
        assertThat(registry.snapshot().toString()).doesNotContain("127.0.0.1");
    }

    /** 自定义注册表故障不允许改变业务异常，包括 CompletableFuture 添加的 suppressed 异常。 */
    @Test
    void leavesBusinessFailuresUntouchedWhenTheRegistryFails() {
        var registry = mock(DependencyRegistry.class);
        doThrow(new IllegalStateException("collector")).when(registry)
            .record(anyString(), anyString(), anyString(), anyLong(), anyBoolean());
        var config = new Config();
        new RedisDependencyCollector(registry).customize(config);
        var channel = new EmbeddedChannel();
        try {
            config.getNettyHook().afterChannelInitialization(channel);
            var command = command();
            channel.writeOutbound(command);
            var failure = new RedisException("business");
            command.getPromise().completeExceptionally(failure);
            verify(registry).record(anyString(), anyString(), anyString(), anyLong(), anyBoolean());
            assertThat(command.cause()).isSameAs(failure);
            assertThat(failure.getSuppressed()).isEmpty();
        } finally {
            channel.finishAndReleaseAll();
        }
    }

    /** 使用真实 Redisson 命令对象和独立完成信号，不连接外部服务。 */
    private CommandData<?, ?> command() {
        return new CommandData<>(new CompletableFuture<>(), StringCodec.INSTANCE,
            RedisCommands.GET, new Object[] {"private_key"});
    }

    /** 仅显式指定回环端口时访问隔离 Redis，使用独立测试键，结束时仅删除该键。 */
    @Test
    @EnabledIfSystemProperty(named = "macula.it.redis.port", matches = "[0-9]{1,5}")
    void recordsRealRedisFailuresAndBatch() {
        context.run(ctx -> {
            var registry = ctx.getBean(DependencyRegistry.class);
            var config = new Config();
            config.useSingleServer().setAddress("redis://127.0.0.1:" + System.getProperty("macula.it.redis.port"))
                .setConnectionMinimumIdleSize(1).setConnectionPoolSize(1).setPingConnectionInterval(0).setRetryAttempts(0);
            ctx.getBean(RedisDependencyCollector.class).customize(config);
            var client = Redisson.create(config);
            var key = "macula:cloud:system:apps:macula_it_" + UUID.randomUUID();
            var bucket = client.<String>getBucket(key, StringCodec.INSTANCE);
            try {
                var initial = entry(registry, "redis");
                assertThat(initial.redis().connections()).isPositive();
                bucket.set("private_value");
                var batch = client.createBatch();
                batch.getBucket(key, StringCodec.INSTANCE).getAsync();
                batch.getBucket(key, StringCodec.INSTANCE).isExistsAsync();
                assertThat(batch.execute().getResponses()).isEqualTo(List.of("private_value", true));
                assertThatThrownBy(() -> client.getAtomicLong(key).incrementAndGet()).isInstanceOf(RedisException.class);
                await().atMost(Duration.ofSeconds(3)).untilAsserted(() -> {
                    var current = entry(registry, "redis");
                    assertThat(current.calls() - initial.calls()).isEqualTo(4);
                    assertThat(current.redis().inFlight()).isZero();
                    assertThat(current.failures() - initial.failures()).isOne();
                    assertThat(current.toString()).doesNotContain(key, "private_value", "127.0.0.1");
                    var details = registry.snapshot(true).redisOperations();
                    assertThat(details.toString()).contains(key).doesNotContain("private_value");
                    assertThat(details.operations()).extracting(DependencySnapshot.Operation::template)
                        .contains("SET " + key, "GET " + key);
                });
                String second = "lookup:token:abcdefghi";
                client.getBuckets(StringCodec.INSTANCE).get(key, second);
                var script = client.getScript(StringCodec.INSTANCE);
                String response = script.eval(RScript.Mode.READ_WRITE, "return ARGV[1]", RScript.ReturnType.VALUE,
                    List.of(key, second), "private-arg");
                assertThat(response).isEqualTo("private-arg");
                await().atMost(Duration.ofSeconds(3)).untilAsserted(() -> {
                    var details = registry.snapshot(true).redisOperations();
                    assertThat(details.toString()).doesNotContain("private-arg", "return ARGV", "private_value", second);
                    assertThat(details.operations()).extracting(DependencySnapshot.Operation::template)
                        .anyMatch(t -> t.startsWith("MGET ") && t.contains(key) && t.contains("lookup:token:ab****ghi"))
                        .anyMatch(t -> t.startsWith("EVAL") && t.endsWith(key + " | lookup:token:ab****ghi"));
                });
            } finally {
                try {
                    bucket.delete();
                } finally {
                    client.shutdown();
                }
            }
        });
    }

    /** 每次重新取样以覆盖实时连接池状态。 */
    private DependencySnapshot.Entry entry(DependencyRegistry registry, String alias) {
        return registry.snapshot().entries().stream().filter(item -> item.alias().equals(alias)).findFirst().orElseThrow();
    }
}
