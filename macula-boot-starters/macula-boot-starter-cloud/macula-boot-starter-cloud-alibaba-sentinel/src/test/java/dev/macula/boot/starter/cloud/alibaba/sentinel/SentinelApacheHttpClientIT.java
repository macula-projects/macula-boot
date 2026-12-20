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

import com.alibaba.csp.sentinel.adapter.apache.httpclient.SentinelApacheHttpClientBuilder;
import com.alibaba.csp.sentinel.adapter.apache.httpclient.config.SentinelApacheHttpClientConfig;
import com.alibaba.csp.sentinel.slots.block.SentinelRpcException;
import com.alibaba.csp.sentinel.slots.block.flow.FlowRule;
import com.alibaba.csp.sentinel.slots.block.flow.FlowRuleManager;
import com.alibaba.csp.sentinel.slots.clusterbuilder.ClusterBuilderSlot;
import com.sun.net.httpserver.HttpServer;
import org.apache.hc.client5.http.classic.methods.HttpGet;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.core5.http.io.entity.EntityUtils;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 两个 Apache 同步客户端在独立回环端点上分别验证。
 *
 * @author Rain
 * @since 6.1.0
 */
class SentinelApacheHttpClientIT {
    /** 5.x 覆盖响应体处理，4.x 显式指定静态提取器，两者受阻都不访问目标。 */
    @Test
    void guardsClassicAndOptInLegacy() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var calls = new AtomicInteger();
        server.createContext("/", exchange -> {
            try (exchange) {
                calls.incrementAndGet();
                boolean incomplete = "/partial".equals(exchange.getRequestURI().getPath());
                if (incomplete) {
                    exchange.getResponseHeaders().set("Connection", "close");
                }
                exchange.sendResponseHeaders(200, incomplete ? 10 : 1);
                exchange.getResponseBody().write('x');
            }
        });
        server.start();
        var saved = FlowRuleManager.getRules();
        var config = new SentinelApacheHttpClientConfig();
        config.setPrefix("http.");
        config.setExtractor(request -> "legacy.read");
        var adapter = new SentinelApacheHttpClientAdapter(SentinelOperations.enabled());
        String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/customers/47?private=fixture";
        try (var client = adapter.customize("classic.read", HttpClients.custom()).build();
             var legacy = new SentinelApacheHttpClientBuilder(config).build()) {
            String response = adapter.execute("classic.read", client, new HttpGet(url), result -> {
                assertThat(ClusterBuilderSlot.getClusterNode("http.classic.read").curThreadNum()).isOne();
                return EntityUtils.toString(result.getEntity());
            });
            assertThat(response).isEqualTo("x");
            var node = ClusterBuilderSlot.getClusterNode("http.classic.read");
            assertThat(node.curThreadNum()).isZero();
            String value = client.execute(new HttpGet(url), result -> {
                assertThat(node.curThreadNum()).isOne();
                return EntityUtils.toString(result.getEntity());
            });
            assertThat(value).isEqualTo("x");
            assertThatThrownBy(() -> client.execute(new HttpGet(java.net.URI.create(url).resolve("/partial")),
                result -> EntityUtils.toByteArray(result.getEntity()))).isInstanceOf(java.io.IOException.class);
            assertThat(node.totalException()).isOne();
            assertThat(node.curThreadNum()).isZero();
            try (var result = legacy.execute(new org.apache.http.client.methods.HttpGet(url))) {
                assertThat(org.apache.http.util.EntityUtils.toString(result.getEntity())).isEqualTo("x");
            }
            assertThat(ClusterBuilderSlot.getClusterNode("http.legacy.read").curThreadNum()).isZero();
            assertThat(ClusterBuilderSlot.getClusterNode("http.classic.read").curThreadNum()).isZero();
            FlowRuleManager.loadRules(List.of(new FlowRule("http.classic.read").setCount(0),
                new FlowRule("http.legacy.read").setCount(0)));
            assertThatThrownBy(() -> adapter.execute("classic.read", client, new HttpGet(url), result -> 1))
                .isInstanceOf(SentinelOperations.Rejected.class);
            assertThatThrownBy(() -> legacy.execute(new org.apache.http.client.methods.HttpGet(url)))
                .isInstanceOf(SentinelRpcException.class);
            assertThatThrownBy(() -> client.execute(new HttpGet(url), result -> 1))
                .isInstanceOf(SentinelOperations.Rejected.class);
            assertThat(calls).hasValue(4);
        } finally {
            FlowRuleManager.loadRules(saved);
            server.stop(0);
        }
    }
}
