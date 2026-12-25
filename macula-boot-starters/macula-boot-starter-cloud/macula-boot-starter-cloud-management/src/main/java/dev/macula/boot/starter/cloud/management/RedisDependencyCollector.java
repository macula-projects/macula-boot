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

import dev.macula.boot.starter.redis.config.RedissonAutoConfigurationCustomizer;
import io.netty.bootstrap.Bootstrap;
import io.netty.channel.Channel;
import io.netty.channel.ChannelDuplexHandler;
import io.netty.channel.ChannelHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelPromise;
import io.netty.util.AttributeKey;
import org.redisson.api.NodeType;
import org.redisson.client.NettyHook;
import org.redisson.client.protocol.CommandData;
import org.redisson.client.protocol.CommandsData;
import org.redisson.config.Config;
import org.redisson.connection.ConnectionListener;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;

import java.net.InetSocketAddress;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 在 Macula Redisson 配置入口串接用户 NettyHook，以命令响应为准统计耗时与失败。
 *
 * @author Macula
 * @since 6.1.0
 */
@Order(Ordered.LOWEST_PRECEDENCE)
public final class RedisDependencyCollector implements RedissonAutoConfigurationCustomizer {

    private static final String KIND = "REDIS";
    private static final String ALIAS = "redis";
    private final DependencyRegistry registry;
    private final Map<String, CommandObserver> observers = new HashMap<>();

    /** 配置定制器没有客户端 Bean 名，只使用固定逻辑别名。 */
    RedisDependencyCollector(DependencyRegistry registry) {
        this.registry = registry;
    }

    /** 仅在真正创建客户端时声明依赖，重复定制同一配置不能重复安装。 */
    @Override
    public void customize(Config configuration) {
        customize(configuration, ALIAS);
    }

    /** 手工创建的客户端在 Redisson.create 前按非敏感逻辑名分别安装，只包装一次原钩子。 */
    public synchronized void customize(Config configuration, String alias) {
        if (!DependencyRegistry.validName(alias) || observers.size() >= DependencyRegistry.LIMIT && !observers.containsKey(alias)) {
            return;
        }
        try {
            var userHook = configuration.getNettyHook();
            if (!(userHook instanceof MonitoringHook)) {
                var observer = observers.computeIfAbsent(alias, name -> {
                    registry.declare(KIND, name, "", "CONFIGURED");
                    var created = new CommandObserver(registry, name);
                    registry.refreshOnSnapshot(created::sample);
                    return created;
                });
                configuration.setNettyHook(new MonitoringHook(userHook, observer));
                if (!(configuration.getConnectionListener() instanceof RecoveryListener)) {
                    configuration.setConnectionListener(new RecoveryListener(configuration.getConnectionListener(), observer));
                }
            }
        } catch (RuntimeException ignored) {
            // 采集失败不影响客户端按原配置启动。
        }
    }

    /**
     * 可选依赖检查同时覆盖 Macula 定制入口和 Redisson 的协议层。
     *
     * @since 6.1.0
     */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass({RedissonAutoConfigurationCustomizer.class, NettyHook.class, CommandData.class, CommandsData.class})
    static class Registration {
        /** 只对本采集器回退，保留应用提供的其他定制器。 */
        @Bean
        @ConditionalOnMissingBean
        RedisDependencyCollector redisDependencyCollector(DependencyRegistry registry) {
            return new RedisDependencyCollector(registry);
        }
    }

    /**
     * 用户回调的执行次数、顺序和异常传播保持不变。
     *
     * @since 6.1.0
     */
    private record MonitoringHook(NettyHook delegate, CommandObserver observer) implements NettyHook {

        /** 将引导配置原样交给已有定制器。 */
        @Override
        public void afterBoostrapInitialization(Bootstrap bootstrap) {
            delegate.afterBoostrapInitialization(bootstrap);
        }

        /** 在编码前观察出站命令，不更改用户配置的通道处理器。 */
        @Override
        public void afterChannelInitialization(Channel channel) {
            delegate.afterChannelInitialization(channel);
            try {
                if (channel.pipeline().get(CommandObserver.class) == null) {
                    channel.pipeline().addLast(observer);
                }
            } catch (RuntimeException ignored) {
                // 通道仍可由原有处理器正常工作。
            }
        }
    }

    /**
     * Redisson 的连接事件按节点去重。只有同一客户端的同一节点断开后再次上线才计一次恢复。
     * 地址仅用于配对未恢复的事件，限制集合大小并禁止向注册表输出地址。
     *
     * @since 6.1.0
     */
    @SuppressWarnings("deprecation")
    private static final class RecoveryListener implements ConnectionListener {
        private final ConnectionListener delegate;
        private final CommandObserver observer;
        private final Set<InetSocketAddress> disconnected = new HashSet<>();

        /** 各客户端独立配对，统计结果按应用汇总。 */
        private RecoveryListener(ConnectionListener delegate, CommandObserver observer) {
            this.delegate = delegate;
            this.observer = observer;
        }

        /** 兼容只携带地址的连接回调。 */
        @Override
        public void onConnect(InetSocketAddress address) {
            recovered(address);
            if (delegate != null) {
                delegate.onConnect(address);
            }
        }

        /** 保留原始节点角色及用户回调语义。 */
        @Override
        public void onConnect(InetSocketAddress address, NodeType type) {
            recovered(address);
            if (delegate != null) {
                delegate.onConnect(address, type);
            }
        }

        /** 兼容只携带地址的断开回调。 */
        @Override
        public void onDisconnect(InetSocketAddress address) {
            lost(address);
            if (delegate != null) {
                delegate.onDisconnect(address);
            }
        }

        /** 断开事件不计为已恢复。 */
        @Override
        public void onDisconnect(InetSocketAddress address, NodeType type) {
            lost(address);
            if (delegate != null) {
                delegate.onDisconnect(address, type);
            }
        }

        /** 集合超限时保留连接与命令读数，停止推断累计恢复数。 */
        private synchronized void lost(InetSocketAddress address) {
            if (address != null && disconnected.size() < DependencyRegistry.LIMIT) {
                disconnected.add(address);
            } else if (!disconnected.contains(address)) {
                observer.incomplete = true;
            }
        }

        /** 初次建连与连接池扩容不增加计数。 */
        private synchronized void recovered(InetSocketAddress address) {
            if (disconnected.remove(address)) {
                observer.reconnects.incrementAndGet();
            }
        }
    }

    /**
     * 只监听完成信号，不持有命令、参数、返回值或异常。
     *
     * @since 6.1.0
     */
    @ChannelHandler.Sharable
    private static final class CommandObserver extends ChannelDuplexHandler {
        private static final AttributeKey<Boolean> COUNTED = AttributeKey.valueOf(CommandObserver.class, "counted");
        private final AtomicInteger connections = new AtomicInteger();
        private final AtomicLong reconnects = new AtomicLong();
        private volatile boolean incomplete;
        private static final Set<String> CONTROL = Set.of("AUTH", "HELLO", "PING", "INFO", "CLIENT", "CLUSTER",
            "SENTINEL", "SELECT", "READONLY", "QUIT", "ASKING", "MULTI", "EXEC", "DISCARD");
        private final DependencyRegistry registry;
        private final String alias;
        private final Set<CompletableFuture<?>> pending = Collections.synchronizedSet(
            Collections.newSetFromMap(new WeakHashMap<>()));

        /** 多条通道共享计量器，重试可能复用尚未完成的批次命令。 */
        private CommandObserver(DependencyRegistry registry, String alias) {
            this.registry = registry;
            this.alias = alias;
        }

        /** 从去重后的未完成信号和当前通道事件中读取统计，不遍历业务命令。 */
        private void sample() {
            registry.redis(alias, new DependencySnapshot.Redis(pending.size(), connections.get(),
                incomplete ? null : reconnects.get()));
        }

        /** 兼容用户预先激活的通道。 */
        @Override
        public void handlerAdded(ChannelHandlerContext context) {
            if (context.channel().isActive()) {
                connected(context.channel());
            }
        }

        /** 不消费入站通知，保持原有通道生命周期。 */
        @Override
        public void channelActive(ChannelHandlerContext context) {
            connected(context.channel());
            context.fireChannelActive();
        }

        /** Redisson 可能截获 inactive 事件，使用 closeFuture 保证每条通道只减一次。 */
        private void connected(Channel channel) {
            if (channel.attr(COUNTED).setIfAbsent(Boolean.TRUE) == null) {
                connections.incrementAndGet();
                channel.closeFuture().addListener(ignored -> connections.decrementAndGet());
            }
        }

        /** 将同一消息和写入信号向下传递一次，不把网络写入视作命令成功。 */
        @Override
        public void write(ChannelHandlerContext context, Object message, ChannelPromise promise) {
            try {
                if (message instanceof CommandData<?, ?> command) {
                    observe(command);
                } else if (message instanceof CommandsData batch && !batch.isSkipResult()) {
                    // 无回复批次没有各条命令的实际终态，不使用批次提交结果推算。
                    batch.getCommands().forEach(this::observe);
                }
            } catch (RuntimeException ignored) {
                // 无法识别的命令仍由 Redisson 原样处理。
            }
            context.write(message, promise);
        }

        /** 排除控制命令。仅让已处理的 Key 进入去重后的完成回调，不捕获参数或命令对象。 */
        private void observe(CommandData<?, ?> command) {
            var result = command.getPromise();
            if (result == null || result.isDone() || CONTROL.contains(command.getCommand().getName()) || !pending.add(result)) {
                return;
            }
            String template = RedisKeyPattern.of(command.getCommand().getName(), command.getParams());
            long started = System.nanoTime();
            // 只注册独立的后续阶段，保留客户端原始 Future 的异常和取消状态。
            result.whenComplete((value, error) -> {
                pending.remove(result);
                try {
                    long elapsed = System.nanoTime() - started;
                    registry.record(KIND, alias, "", elapsed, error != null);
                    registry.operation(KIND, alias, template, elapsed, error != null);
                } catch (RuntimeException ignored) {
                    // whenComplete 会把回调异常追加至原异常的 suppressed 列表，必须在回调内隔离。
                }
            });
        }
    }
}
