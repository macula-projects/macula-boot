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

import com.alibaba.csp.sentinel.slots.block.flow.FlowRule;
import com.alibaba.csp.sentinel.slots.block.flow.FlowRuleManager;
import com.alibaba.csp.sentinel.slots.clusterbuilder.ClusterBuilderSlot;
import io.grpc.CallOptions;
import io.grpc.Channel;
import io.grpc.ClientCall;
import io.grpc.Metadata;
import io.grpc.MethodDescriptor;
import io.grpc.ServerInterceptors;
import io.grpc.ServerServiceDefinition;
import io.grpc.ServiceDescriptor;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.inprocess.InProcessChannelBuilder;
import io.grpc.inprocess.InProcessServerBuilder;
import io.grpc.stub.ClientCalls;
import io.grpc.stub.ServerCalls;
import io.grpc.stub.StreamObserver;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 在进程内拦截实际 unary 请求，覆盖取消及无回调的传输失败。
 *
 * @author Rain
 * @since 6.1.0
 */
class SentinelGrpcIT {
    private final SentinelResourceIntrospector.Adapters resources = new SentinelResourceIntrospector.Adapters();
    private final SentinelGrpcAdapter adapter = new SentinelGrpcAdapter(resources);
    private final MethodDescriptor<String, String> read = method("Read", MethodDescriptor.MethodType.UNARY);
    private final MethodDescriptor<String, String> watch = method("Watch", MethodDescriptor.MethodType.SERVER_STREAMING);
    private final ServiceDescriptor service = new ServiceDescriptor("stock.V1", read, watch);

    /** 构造不依赖额外序列化框架的测试服务。 */
    private static MethodDescriptor<String, String> method(String name, MethodDescriptor.MethodType type) {
        var codec = new MethodDescriptor.Marshaller<String>() {
            /** 仅用于进程内传输。 */
            @Override
            public InputStream stream(String value) {
                return new ByteArrayInputStream(value.getBytes(StandardCharsets.UTF_8));
            }

            /** 还原原始测试值。 */
            @Override
            public String parse(InputStream stream) {
                try {
                    return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
                } catch (IOException failure) {
                    throw new UncheckedIOException(failure);
                }
            }
        };
        return MethodDescriptor.newBuilder(codec, codec).setType(type).setFullMethodName("stock.V1/" + name).build();
    }

    /** 客户端和服务端分别验证拒绝，流式请求原样到达服务。 */
    @Test
    void protectsUnaryOnlyAndPreservesStatus() throws Exception {
        var hits = new AtomicInteger();
        var implementation = ServerServiceDefinition.builder(service)
            .addMethod(read, ServerCalls.asyncUnaryCall((String value, StreamObserver<String> reply) -> {
                hits.incrementAndGet();
                if ("fail".equals(value)) {
                    reply.onError(Status.NOT_FOUND.asRuntimeException());
                } else if (!"wait".equals(value)) {
                    reply.onNext(value);
                    reply.onCompleted();
                }
            }))
            .addMethod(watch, ServerCalls.asyncServerStreamingCall((String value, StreamObserver<String> reply) -> {
                reply.onNext(value);
                reply.onCompleted();
            })).build();
        String name = InProcessServerBuilder.generateName();
        var server = InProcessServerBuilder.forName(name).directExecutor()
            .addService(ServerInterceptors.intercept(implementation, adapter.server(service))).build().start();
        var plain = InProcessChannelBuilder.forName(name).directExecutor().build();
        var channel = InProcessChannelBuilder.forName(name).directExecutor().intercept(adapter.client(service)).build();
        var saved = FlowRuleManager.getRules();
        try {
            assertThat(resources.find(read.getFullMethodName()).kind()).isEqualTo(SentinelResourceMetadata.Kind.UNKNOWN);
            assertThat(ClientCalls.blockingUnaryCall(channel, read, CallOptions.DEFAULT, "ok")).isEqualTo("ok");
            assertThatThrownBy(() -> ClientCalls.blockingUnaryCall(channel, read, CallOptions.DEFAULT, "fail"))
                .isInstanceOfSatisfying(StatusRuntimeException.class, ex ->
                    assertThat(ex.getStatus().getCode()).isEqualTo(Status.Code.NOT_FOUND));
            var node = ClusterBuilderSlot.getClusterNode(read.getFullMethodName());
            assertThat(node.curThreadNum()).isZero();
            var pending = ClientCalls.futureUnaryCall(channel.newCall(read, CallOptions.DEFAULT), "wait");
            assertThat(node.curThreadNum()).isEqualTo(2);
            pending.cancel(true);
            assertThat(node.curThreadNum()).isZero();
            var expired = CallOptions.DEFAULT.withDeadlineAfter(-1, TimeUnit.SECONDS);
            assertThatThrownBy(() -> ClientCalls.blockingUnaryCall(channel, read, expired, "expired"))
                .isInstanceOfSatisfying(StatusRuntimeException.class, ex ->
                    assertThat(ex.getStatus().getCode()).isEqualTo(Status.Code.DEADLINE_EXCEEDED));
            assertThat(node.curThreadNum()).isZero();
            FlowRuleManager.loadRules(List.of(new FlowRule(read.getFullMethodName()).setCount(0),
                new FlowRule(watch.getFullMethodName()).setCount(0)));
            for (var target : List.of(plain, channel)) {
                assertThatThrownBy(() -> ClientCalls.blockingUnaryCall(target, read, CallOptions.DEFAULT, "blocked"))
                    .isInstanceOfSatisfying(StatusRuntimeException.class, ex ->
                        assertThat(ex.getStatus().getCode()).isEqualTo(Status.Code.UNAVAILABLE));
            }
            assertThat(hits).hasValue(3);
            assertThat(ClientCalls.blockingServerStreamingCall(channel, watch, CallOptions.DEFAULT, "ok").next()).isEqualTo("ok");
            assertThat(resources.find(watch.getFullMethodName())).isNull();
            assertThat(node.curThreadNum()).isZero();
        } finally {
            FlowRuleManager.loadRules(saved);
            channel.shutdownNow();
            plain.shutdownNow();
            server.shutdownNow();
        }
    }

    /** 传输启动直接抛错而没有 onClose 时释放名额，后续取消也不会二次释放。 */
    @Test
    @SuppressWarnings("unchecked")
    void releasesOnStartFailureAndReusesCapacity() {
        Channel next = mock(Channel.class);
        ClientCall<String, String> transport = mock(ClientCall.class);
        var failure = new IllegalStateException("transport");
        when(next.newCall(eq(read), any())).thenReturn(transport);
        var callbacks = new AtomicReference<ClientCall.Listener<String>>();
        doThrow(failure).doAnswer(invocation -> {
            callbacks.set(invocation.getArgument(0));
            return null;
        }).when(transport).start(any(), any());
        var interceptor = adapter.client(service);
        var call = interceptor.interceptCall(read, CallOptions.DEFAULT, next);
        var node = ClusterBuilderSlot.getClusterNode(read.getFullMethodName());
        assertThat(node.curThreadNum()).isOne();
        assertThatThrownBy(() -> call.start(new ClientCall.Listener<>() { }, new Metadata())).isSameAs(failure);
        assertThat(node.curThreadNum()).isZero();
        call.cancel("duplicate", null);
        var second = interceptor.interceptCall(read, CallOptions.DEFAULT, next);
        second.start(new ClientCall.Listener<>() { }, new Metadata());
        assertThat(node.curThreadNum()).isOne();
        second.cancel("stop", null);
        callbacks.get().onClose(Status.CANCELLED, new Metadata());
        assertThat(node.curThreadNum()).isZero();
    }
}
