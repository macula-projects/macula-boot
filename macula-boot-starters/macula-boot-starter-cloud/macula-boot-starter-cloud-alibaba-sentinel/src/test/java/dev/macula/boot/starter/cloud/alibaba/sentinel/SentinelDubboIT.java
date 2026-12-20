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

import com.alibaba.csp.sentinel.EntryType;
import com.alibaba.csp.sentinel.ResourceTypeConstants;
import com.alibaba.csp.sentinel.config.SentinelConfig;
import com.alibaba.csp.sentinel.slotchain.StringResourceWrapper;
import com.alibaba.csp.sentinel.slots.clusterbuilder.ClusterBuilderSlot;
import org.apache.dubbo.common.URL;
import org.apache.dubbo.common.extension.ExtensionLoader;
import org.apache.dubbo.rpc.AppResponse;
import org.apache.dubbo.rpc.Filter;
import org.apache.dubbo.rpc.Invoker;
import org.apache.dubbo.rpc.RpcInvocation;
import org.apache.dubbo.rpc.cluster.filter.ClusterFilter;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 核对 Dubbo 3 官方扩展点、重载签名与方向证据。
 *
 * @author Rain
 * @since 6.1.0
 */
class SentinelDubboIT {
    private static final String PREFIX = "csp.sentinel.dubbo.resource.use.prefix";

    /**
     * 两个签名共用方法名，参数值不得进入资源。
     *
     * @since 6.1.0
     */
    interface Stock {
        /** 按货号查询。 */
        String find(String sku);

        /** 按库存编号查询。 */
        String find(int id);
    }

    /** 加载真实 SPI，分别验证显式排除与带前缀双向调用。 */
    @Test
    @SuppressWarnings({"unchecked", "deprecation"})
    void resolvesProviderAndConsumer() throws Exception {
        String previous = SentinelConfig.getConfig(PREFIX);
        String name = Stock.class.getName();
        var url = URL.valueOf("dubbo://127.0.0.1:20880/" + name);
        var providers = ExtensionLoader.getExtensionLoader(Filter.class);
        var consumers = ExtensionLoader.getExtensionLoader(ClusterFilter.class);
        String providerKey = "sentinel.dubbo.provider.filter";
        String consumerKey = "sentinel.dubbo.consumer.filter";
        var provider = providers.getExtension(providerKey);
        var consumer = consumers.getExtension(consumerKey);
        assertThat(providers.getActivateExtension(url, new String[0], "provider")).contains(provider);
        assertThat(consumers.getActivateExtension(url, new String[0], "consumer")).contains(consumer);
        assertThat(providers.getActivateExtension(url, new String[]{"-" + providerKey}, "provider")).doesNotContain(provider);
        assertThat(consumers.getActivateExtension(url, new String[]{"-" + consumerKey}, "consumer")).doesNotContain(consumer);
        Invoker<Stock> target = mock(Invoker.class);
        when(target.getInterface()).thenReturn(Stock.class);
        when(target.getUrl()).thenReturn(url);
        when(target.invoke(any())).thenReturn(new AppResponse("ok"));
        var catalog = new SentinelResourceIntrospector(new DefaultListableBeanFactory());
        try {
            SentinelConfig.setConfig(PREFIX, "true");
            for (var argument : new Class<?>[]{String.class, int.class}) {
                var invocation = new RpcInvocation(Stock.class.getMethod("find", argument), name, name,
                    new Object[]{argument == int.class ? 7 : "private"});
                assertThat(provider.invoke(target, invocation).getValue()).isEqualTo("ok");
                assertThat(consumer.invoke(target, invocation).getValue()).isEqualTo("ok");
                String operation = name + ":find(" + argument.getName() + ")";
                verifyDirection(catalog, "dubbo:provider:" + operation, EntryType.IN, SentinelResourceMetadata.Kind.INBOUND);
                verifyDirection(catalog, "dubbo:consumer:" + operation, EntryType.OUT, SentinelResourceMetadata.Kind.OUTBOUND);
            }
            var reversed = new StringResourceWrapper("dubbo:provider:" + name, EntryType.OUT, ResourceTypeConstants.COMMON_RPC);
            assertThat(catalog.describe(reversed, false).kind()).isEqualTo(SentinelResourceMetadata.Kind.UNKNOWN);
            SentinelConfig.setConfig(PREFIX, "false");
            var unprefixed = new StringResourceWrapper(name, EntryType.OUT, ResourceTypeConstants.COMMON_RPC);
            assertThat(catalog.describe(unprefixed, false).kind()).isEqualTo(SentinelResourceMetadata.Kind.UNKNOWN);
        } finally {
            SentinelConfig.setConfig(PREFIX, previous == null ? "false" : previous);
        }
    }

    /** 从实际运行节点验证资源名称和适配器证据。 */
    private void verifyDirection(SentinelResourceIntrospector catalog, String name, EntryType type, SentinelResourceMetadata.Kind kind) {
        var key = ClusterBuilderSlot.getClusterNodeMap().keySet().stream()
            .filter(resource -> resource.getName().equals(name)).findFirst().orElseThrow();
        assertThat(key.getEntryType()).isEqualTo(type);
        assertThat(catalog.describe(key, false).kind()).isEqualTo(kind);
        assertThat(catalog.describe(key, false).adapter()).isEqualTo("Dubbo");
    }
}
