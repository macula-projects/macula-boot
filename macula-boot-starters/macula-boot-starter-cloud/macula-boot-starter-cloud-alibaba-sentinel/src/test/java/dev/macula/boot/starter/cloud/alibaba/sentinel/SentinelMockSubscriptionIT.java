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
import com.alibaba.csp.sentinel.datasource.Converter;
import com.alibaba.nacos.api.PropertyKeyConst;
import com.alibaba.nacos.api.config.ConfigService;
import com.alibaba.nacos.api.config.listener.Listener;
import com.alibaba.nacos.api.exception.NacosException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.mock.env.MockEnvironment;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 通过受控的 SDK 边界验证远端查询、监听回调与断连的先后顺序，禁止连接开发环境或发布文件。
 *
 * @author Rain
 * @since 6.1.0
 */
@ExtendWith(OutputCaptureExtension.class)
class SentinelMockSubscriptionIT {
    private static final String DATA_ID = "orders-degrade-mocks";
    private static final String GROUP = "SENTINEL_GROUP";
    private static final String CONTENT = SentinelMockRegistryTest.document("c".repeat(64));
    private static final String PASSWORD = "fixture-secret-password";
    private final SentinelMockRegistry registry = new SentinelMockRegistry(List.of(
        SentinelMockRegistryTest.contract(), SentinelMockContract.jsonQueries(SentinelMockRegistryTest.Queries.class)));
    private final DefaultListableBeanFactory beans = new DefaultListableBeanFactory();
    private final MockEnvironment environment = new MockEnvironment().withProperty("spring.application.name", "orders");
    private final ConfigService service = mock(ConfigService.class);
    private final NacosDataSourceFactoryBean source = new NacosDataSourceFactoryBean();

    /** 独立静态响应经订阅加载，快照不携带正文，撤销通知先停用。 */
    @Test
    void readsAndRevokesJson() throws Exception {
        var content = SentinelMockRegistryTest.jsonDocument("{\"data\":{\"items\":[\"fixture-value\"]}}");
        when(service.getServerStatus()).thenReturn("UP");
        when(service.getConfigAndSignListener(eq(DATA_ID), eq(GROUP), anyLong(), any(Listener.class))).thenReturn(content);
        try (var subscription = subscription()) {
            subscription.check();
            assertThat(registry.snapshot()).containsEntry("digest", SentinelMockDocument.digest(content));
            assertThat(registry.snapshot().toString()).doesNotContain("fixture-value");
            subscription.receiveConfigInfo("[]");
            assertThat(registry.snapshot()).isEmpty();
        }
    }

    /** 与实际自动配置一致，从已注册的工厂和转换器核实物理订阅。 */
    SentinelMockSubscriptionIT() {
        Converter<String, String> converter = value -> value;
        beans.registerSingleton("sentinel-json-degrade-converter", converter);
        source.setConverter(converter);
        source.setNamespace("test");
        source.setServerAddr("fixture.invalid:8848");
        source.setGroupId(GROUP);
        source.setDataId("orders-degrade-rules");
        source.setUsername("fixture");
        source.setPassword(PASSWORD);
        beans.registerSingleton("degrade-sentinel-nacos-datasource", source);
    }

    /** 检查 SDK 连接参数与原生配置相同，不让第三方测试访问外部网络。 */
    private SentinelMockSubscription subscription() {
        return new SentinelMockSubscription(registry, beans, environment, properties -> {
            assertThat(properties.getProperty(PropertyKeyConst.NAMESPACE)).isEqualTo("test");
            assertThat(properties.getProperty(PropertyKeyConst.PASSWORD)).isEqualTo(PASSWORD);
            return service;
        });
    }

    /** 未首发的目标被任何声明或已注册原生订阅占用时，都不能读取或注册监听器。 */
    @Test
    void rejectsCollisionsBeforeFirstRead() {
        try (var subscription = subscription()) {
            environment.setProperty("spring.cloud.sentinel.datasource.other.nacos.data-id", DATA_ID);
            subscription.check();
            verifyNoInteractions(service);
            environment.setProperty("spring.cloud.sentinel.datasource.other.nacos.data-id", "orders-flow-rules");
            source.setDataId(DATA_ID);
            subscription.check();
            source.setDataId("orders-degrade-rules");
            source.setContextPath("/unsupported");
            subscription.check();
            source.setContextPath(null);
            beans.registerSingleton("second-sentinel-nacos-datasource", source);
            subscription.check();
            verifyNoInteractions(service);
            assertThat(registry.snapshot()).isEmpty();
        }
    }

    /** 断开连接立即停用，只采信新查询。回调中的正文和磁盘快照都不能启用模拟。 */
    @Test
    void verifiesRevocationOfflineRestartAndRecovery(CapturedOutput output) throws Exception {
        when(service.getServerStatus()).thenReturn("UP");
        when(service.getConfig(DATA_ID, GROUP, 3000)).thenReturn(CONTENT);
        when(service.getConfigAndSignListener(eq(DATA_ID), eq(GROUP), anyLong(), any(Listener.class)))
            .thenThrow(new NacosException(500, PASSWORD + CONTENT)).thenReturn(CONTENT, null, "not-json", CONTENT);
        try (var subscription = subscription()) {
            subscription.check();
            assertThat(registry.snapshot()).isEmpty();
            verify(service, never()).getConfig(any(), any(), anyLong());
            subscription.check();
            assertThat(registry.snapshot()).containsEntry("digest", SentinelMockDocument.digest(CONTENT));
            when(service.getServerStatus()).thenReturn("DOWN");
            subscription.check();
            assertThat(registry.snapshot()).isEmpty();
            when(service.getServerStatus()).thenReturn("UP");
            subscription.receiveConfigInfo(CONTENT);
            subscription.check();
            assertThat(registry.snapshot()).containsEntry("digest", SentinelMockDocument.digest("[]"));
            subscription.receiveConfigInfo(CONTENT);
            subscription.check();
            assertThat(registry.snapshot()).isEmpty();
            subscription.receiveConfigInfo(null);
            subscription.check();
            assertThat(registry.snapshot()).containsEntry("digest", SentinelMockDocument.digest(CONTENT));
            source.setNamespace("other");
            subscription.check();
            assertThat(registry.snapshot()).isEmpty();
            verify(service).removeListener(DATA_ID, GROUP, subscription);
        }
        verify(service).shutDown();
        assertThat(output.getAll()).doesNotContain(PASSWORD, CONTENT);
    }

    /** 模拟第一次远端读取返回前已收到撤销。后到的旧正文不能覆盖撤销。 */
    @Test
    void discardsLateReadAndClearsOnClose() throws Exception {
        when(service.getServerStatus()).thenReturn("UP");
        try (var subscription = subscription()) {
            when(service.getConfigAndSignListener(eq(DATA_ID), eq(GROUP), anyLong(), eq(subscription))).thenAnswer(call -> {
                subscription.receiveConfigInfo("[]");
                return CONTENT;
            }).thenReturn("[]");
            subscription.check();
            assertThat(registry.snapshot()).isEmpty();
            subscription.check();
            assertThat(registry.snapshot()).containsEntry("digest", SentinelMockDocument.digest("[]"));
        }
        assertThat(registry.snapshot()).isEmpty();
        verify(service).shutDown();
    }
}
