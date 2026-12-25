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


import com.alibaba.csp.sentinel.node.ClusterNode;
import com.alibaba.csp.sentinel.slots.block.flow.FlowRule;
import com.alibaba.csp.sentinel.slots.block.flow.FlowRuleManager;
import com.alibaba.csp.sentinel.slots.clusterbuilder.ClusterBuilderSlot;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 验证同步、异步及取消时的出站资源生命周期。
 *
 * @author Rain
 * @since 6.1.0
 */
class SentinelJdkHttpClientIT {
    /** 响应体完成前不能释放名额，取消和拒绝均不得产生第二次网络请求。 */
    @Test
    void guardsBothOverloadsAndPropagatesCancellation() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var started = new CountDownLatch(1);
        var finish = new CountDownLatch(1);
        var count = new AtomicInteger();
        server.createContext("/", exchange -> {
            try (exchange) {
                int call = count.incrementAndGet();
                exchange.sendResponseHeaders(call == 2 ? 503 : 200, 1);
                if (call == 3) {
                    started.countDown();
                    finish.await(5, TimeUnit.SECONDS);
                }
                exchange.getResponseBody().write(1);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        });
        server.start();
        var saved = FlowRuleManager.getRules();
        String key = "http.jdk.fixture";
        try {
            var client = new SentinelJdkHttpClient(SentinelOperations.enabled(), "jdk.fixture", HttpClient.newHttpClient());
            var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.getAddress().getPort())).build();
            var handler = HttpResponse.BodyHandlers.ofByteArray();
            assertThat(client.send(request, handler).statusCode()).isEqualTo(200);
            assertThat(client.sendAsync(request, handler, null).get(5, TimeUnit.SECONDS).statusCode()).isEqualTo(503);
            var node = ClusterBuilderSlot.getClusterNode(key);
            awaitRelease(node, 1);
            var pending = client.sendAsync(request, handler);
            assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(node.curThreadNum()).isOne();
            assertThat(pending.cancel(true)).isTrue();
            awaitRelease(node, 2);
            FlowRuleManager.loadRules(List.of(new FlowRule(key).setCount(0)));
            assertThatThrownBy(() -> client.send(request, handler)).isInstanceOf(IOException.class);
            assertThatThrownBy(() -> client.sendAsync(request, handler).join()).hasCauseInstanceOf(IOException.class);
            assertThat(count).hasValue(3);
        } finally {
            finish.countDown();
            FlowRuleManager.loadRules(saved);
            server.stop(0);
        }
    }

    /** get 或 cancel 可先于原 Future 的 whenComplete 回调返回。等待完整计数，期限短于服务端的阻塞时长。 */
    private void awaitRelease(ClusterNode node, long failures) {
        await().pollInterval(10, TimeUnit.MILLISECONDS).atMost(2, TimeUnit.SECONDS).untilAsserted(() -> {
            assertThat(node.curThreadNum()).isZero();
            assertThat(node.totalException()).isEqualTo(failures);
        });
    }

    /** 原始 Future 保持同一引用，启动异常和中断不残留并发占用。 */
    @Test
    void releasesOnStartFailureAndInterruption() throws Exception {
        var delegate = mock(HttpClient.class);
        var client = new SentinelJdkHttpClient(SentinelOperations.enabled(), "jdk.fail", delegate);
        var request = HttpRequest.newBuilder(URI.create("https://supplier.invalid")).build();
        var handler = HttpResponse.BodyHandlers.discarding();
        var original = new CompletableFuture<HttpResponse<Void>>();
        when(delegate.sendAsync(request, handler)).thenReturn(original).thenThrow(IllegalArgumentException.class);
        when(delegate.send(request, handler)).thenThrow(InterruptedException.class);
        assertThat(client.sendAsync(request, handler)).isSameAs(original);
        original.cancel(true);
        assertThat(original.completeExceptionally(new IOException())).isFalse();
        assertThatThrownBy(() -> client.sendAsync(request, handler)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> client.send(request, handler)).isInstanceOf(InterruptedException.class);
        var node = ClusterBuilderSlot.getClusterNode("http.jdk.fail");
        assertThat(node.totalException()).isEqualTo(3);
        assertThat(node.curThreadNum()).isZero();
    }
}
