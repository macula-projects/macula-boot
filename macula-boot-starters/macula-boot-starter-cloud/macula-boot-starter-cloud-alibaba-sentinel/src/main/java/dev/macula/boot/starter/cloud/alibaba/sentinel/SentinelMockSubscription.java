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

import com.alibaba.cloud.sentinel.datasource.factorybean.NacosDataSourceFactoryBean;
import com.alibaba.csp.sentinel.datasource.nacos.NacosDataSource;
import com.alibaba.nacos.api.NacosFactory;
import com.alibaba.nacos.api.PropertyKeyConst;
import com.alibaba.nacos.api.config.ConfigService;
import com.alibaba.nacos.api.config.listener.Listener;
import com.alibaba.nacos.api.exception.NacosException;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.context.properties.source.ConfigurationPropertyName;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.context.properties.source.IterableConfigurationPropertySource;
import org.springframework.context.ApplicationListener;
import org.springframework.core.env.Environment;
import org.springframework.util.StringUtils;

import java.util.Properties;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * 唯读的独立订阅。只从已注册的原生熔断数据源复制连接参数，不把静态响应交给原生规则加载器。
 * SDK 回调可能来自磁盘或迟到的通知，只能使快照失效，不直接授予模拟能力。
 *
 * @author Rain
 * @since 6.1.0
 */
final class SentinelMockSubscription implements ApplicationListener<ApplicationReadyEvent>, Listener, AutoCloseable {
    private static final long QUERY_TIMEOUT_MS = 3000;
    private static final long CHECK_SECONDS = 2;
    private static final long REFRESH_NANOS = TimeUnit.SECONDS.toNanos(30);
    private static final ConfigurationPropertyName DATA_SOURCES = ConfigurationPropertyName.of("spring.cloud.sentinel.datasource");
    private static final String DEGRADE_CONVERTER = "sentinel-json-degrade-converter";
    private static final String UP = "UP";

    private final SentinelMockRegistry registry;
    private final ConfigurableListableBeanFactory beans;
    private final Environment environment;
    private final Connector connector;
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor(task -> {
        Thread thread = new Thread(task, "sentinel-mock-subscription");
        thread.setDaemon(true);
        return thread;
    });
    private final Object lifecycle = new Object();
    private Target pinned;
    private ConfigService client;
    private long revision;
    private long nextRead;
    private boolean started;
    private boolean closed;

    /**
     * SDK 构造边界，测试无需使用业务凭据或访问实际配置中心。
     *
     * @since 6.1.0
     */
    @FunctionalInterface
    interface Connector {
        /** 使用与原生熔断规则相同的认证方式建立独立连接。 */
        ConfigService connect(Properties properties) throws NacosException;
    }

    /**
     * 启动后固定物理连接与原生订阅，禁止刷新过程中悄悄切换到另一个平台。
     *
     * @since 6.1.0
     */
    private record Target(Properties connection, String original, String dataId, String binding) {
        /** 不回显连接凭据。 */
        @Override
        public String toString() {
            return "Target[redacted]";
        }
    }

    /** 生产环境只创建本订阅拥有的 SDK 客户端。 */
    SentinelMockSubscription(SentinelMockRegistry registry, ConfigurableListableBeanFactory beans, Environment environment) {
        this(registry, beans, environment, NacosFactory::createConfigService);
    }

    /** 允许离线测试控制远端读取与回调顺序。 */
    SentinelMockSubscription(SentinelMockRegistry registry, ConfigurableListableBeanFactory beans, Environment environment, Connector connector) {
        this.registry = registry;
        this.beans = beans;
        this.environment = environment;
        this.connector = connector;
    }

    /** SCA 完成单例注册后再检查，避免与原生订阅的启动顺序竞争。 */
    @Override
    public void onApplicationEvent(ApplicationReadyEvent event) {
        synchronized (lifecycle) {
            if (!started && !closed && registry.enabled() && event.getApplicationContext().getBeanFactory() == beans) {
                started = true;
                worker.scheduleWithFixedDelay(this::check, 0, CHECK_SECONDS, TimeUnit.SECONDS);
            }
        }
    }

    /** 只执行快速失效通知，避免阻塞 SDK 工作线程。 */
    @Override
    public Executor getExecutor() {
        return null;
    }

    /** 不信任通知原文。多个通知只保留最新代次，下一次轮询统一复核。 */
    @Override
    public void receiveConfigInfo(String ignored) {
        synchronized (lifecycle) {
            revision++;
            nextRead = 0;
            registry.invalidate();
        }
    }

    /** 串行核对工厂、连接状态和远端原文。断连或失配时沿用原本拒绝行为。 */
    synchronized void check() {
        try {
            long expected;
            synchronized (lifecycle) {
                if (closed || !registry.enabled()) {
                    return;
                }
                expected = revision;
            }
            var target = target();
            if (target == null || pinned != null && !pinned.equals(target)) {
                disconnect();
                return;
            }
            if (client == null) {
                pinned = target;
                var properties = new Properties();
                properties.putAll(target.connection);
                client = connector.connect(properties);
            }
            if (!UP.equals(client.getServerStatus())) {
                receiveConfigInfo(null);
                return;
            }
            synchronized (lifecycle) {
                if (nextRead != 0 && System.nanoTime() - nextRead < 0) {
                    return;
                }
            }
            // getConfig 会退回本机快照。签名监听接口直接查询服务端并复用同一监听身份。
            String document = client.getConfigAndSignListener(target.dataId, SentinelMockDocument.GROUP, QUERY_TIMEOUT_MS, this);
            boolean valid = UP.equals(client.getServerStatus()) && target.equals(target());
            synchronized (lifecycle) {
                if (closed || expected != revision || !valid) {
                    registry.invalidate();
                    nextRead = 0;
                    return;
                }
                registry.install(target.binding, document);
                nextRead = System.nanoTime() + REFRESH_NANOS;
            }
        } catch (NacosException | RuntimeException unavailable) {
            // SDK 错误可能带有连接参数或远端原文，不打印或传播异常。
            receiveConfigInfo(null);
        }
    }

    /** 声明和真实工厂都必须排除专用后缀，包括尚未在远端创建的文件。 */
    private Target target() {
        String dataId = SentinelMockDocument.dataId(environment.getProperty("spring.application.name"));
        if (hasReservedSource()) {
            return null;
        }
        NacosDataSourceFactoryBean chosen = null;
        for (String name : beans.getBeanNamesForType(NacosDataSource.class, false, false)) {
            if (!(beans.getSingleton(name) instanceof NacosDataSourceFactoryBean factory) || factory.getConverter() == null
                || !StringUtils.hasText(factory.getDataId()) || SentinelMockDocument.reserved(factory.getDataId())) {
                return null;
            }
            if (factory.getConverter() == beans.getSingleton(DEGRADE_CONVERTER)) {
                if (chosen != null) {
                    return null;
                }
                chosen = factory;
            }
        }
        if (chosen == null || !SentinelMockDocument.GROUP.equals(chosen.getGroupId()) || !StringUtils.hasText(chosen.getServerAddr())
            || StringUtils.hasLength(chosen.getEndpoint()) || StringUtils.hasLength(chosen.getContextPath())) {
            return null;
        }
        var config = new Properties();
        config.setProperty(PropertyKeyConst.SERVER_ADDR, chosen.getServerAddr());
        copy(config, PropertyKeyConst.NAMESPACE, chosen.getNamespace());
        copy(config, PropertyKeyConst.USERNAME, chosen.getUsername());
        copy(config, PropertyKeyConst.PASSWORD, chosen.getPassword());
        copy(config, PropertyKeyConst.ACCESS_KEY, chosen.getAccessKey());
        copy(config, PropertyKeyConst.SECRET_KEY, chosen.getSecretKey());
        String namespace = config.getProperty(PropertyKeyConst.NAMESPACE, "public");
        String digest = SentinelSnapshotEndpoint.bindingDigest(SentinelMockDocument.TYPE, chosen.getServerAddr(), namespace,
            SentinelMockDocument.GROUP, dataId);
        return new Target(config, chosen.getDataId(), dataId, digest);
    }

    /** 分层核实所有可枚举的原生声明，避免上层覆盖后遗漏仍会被其他实例消费的配置。 */
    private boolean hasReservedSource() {
        for (var layer : ConfigurationPropertySources.get(environment)) {
            if (!(layer instanceof IterableConfigurationPropertySource source)) {
                continue;
            }
            for (var key : source) {
                if (DATA_SOURCES.isAncestorOf(key) && "dataid".equals(key.getLastElement(ConfigurationPropertyName.Form.UNIFORM))
                    && "nacos".equals(key.getParent().getLastElement(ConfigurationPropertyName.Form.UNIFORM))) {
                    var property = source.getConfigurationProperty(key);
                    if (property == null || SentinelMockDocument.reserved(environment.resolveRequiredPlaceholders(property.getValue().toString()))) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /** 与 SCA 工厂保持一致，空参数不覆盖 SDK 默认值。 */
    private static void copy(Properties properties, String name, String value) {
        if (StringUtils.hasLength(value)) {
            properties.setProperty(name, value);
        }
    }

    /** 仅清理本类持有的连接，不关闭原生规则的数据源。 */
    private void disconnect() {
        receiveConfigInfo(null);
        if (client != null) {
            try {
                client.removeListener(pinned.dataId, SentinelMockDocument.GROUP, this);
            } finally {
                try {
                    client.shutDown();
                } catch (NacosException ignored) {
                    // 已失效，不暴露配置中心报错。
                } finally {
                    client = null;
                }
            }
        }
    }

    /** 先失效再等待在途读取结束，不允许晚到响应重新启用模拟。 */
    @Override
    public void close() {
        synchronized (lifecycle) {
            closed = true;
            registry.invalidate();
            worker.shutdownNow();
        }
        synchronized (this) {
            disconnect();
        }
    }
}
