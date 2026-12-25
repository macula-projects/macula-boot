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

import com.alibaba.csp.sentinel.adapter.grpc.SentinelGrpcClientInterceptor;
import com.alibaba.csp.sentinel.adapter.grpc.SentinelGrpcServerInterceptor;
import io.grpc.CallOptions;
import io.grpc.Channel;
import io.grpc.ClientCall;
import io.grpc.ClientInterceptor;
import io.grpc.ForwardingClientCall;
import io.grpc.ForwardingClientCallListener;
import io.grpc.ForwardingServerCall;
import io.grpc.ForwardingServerCallListener;
import io.grpc.Metadata;
import io.grpc.MethodDescriptor;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;
import io.grpc.ServiceDescriptor;
import io.grpc.Status;

import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;

/**
 * 仅保护显式指定的 gRPC 服务的一元调用。禁止将该拦截器注册到 SDK 的内部通道。
 *
 * @author Rain
 * @since 6.1.0
 */
public final class SentinelGrpcAdapter {
    private final SentinelResourceIntrospector.Adapters resources;
    private final ClientInterceptor outbound = new SentinelGrpcClientInterceptor();
    private final ServerInterceptor inbound = new SentinelGrpcServerInterceptor();

    /** 记录描述符确定的方向，避免从第一个同名 Sentinel 节点推断双向调用。 */
    SentinelGrpcAdapter(SentinelResourceIntrospector.Adapters resources) {
        this.resources = resources;
    }

    /** 从可信的业务服务描述符提取一元方法，不读取元数据和请求消息。 */
    private Set<String> methods(ServiceDescriptor descriptor, SentinelResourceMetadata.Kind kind) {
        var names = descriptor.getMethods().stream().filter(m -> m.getType() == MethodDescriptor.MethodType.UNARY)
            .map(MethodDescriptor::getFullMethodName).collect(Collectors.toUnmodifiableSet());
        for (String name : names) {
            if (!SentinelResourceMetadata.grpcMethod(name)) {
                throw new IllegalArgumentException("Invalid gRPC method");
            }
            resources.declare(name, kind, "gRPC");
        }
        return names;
    }

    /** 返回仅用于指定业务 Channel 的客户端拦截器，其他服务和流式请求原样透传。 */
    public ClientInterceptor client(ServiceDescriptor descriptor) {
        var names = methods(descriptor, SentinelResourceMetadata.Kind.OUTBOUND);
        return new ClientInterceptor() {
            /** 只允许与注册描述符对应的一元调用进入官方适配器。 */
            @Override
            public <Q, S> ClientCall<Q, S> interceptCall(MethodDescriptor<Q, S> method, CallOptions options, Channel next) {
                if (method.getType() != MethodDescriptor.MethodType.UNARY || !names.contains(method.getFullMethodName())) {
                    return next.newCall(method, options);
                }
                var transport = new ClientTransport(next);
                var guarded = outbound.interceptCall(method, options, transport);
                return new ForwardingClientCall.SimpleForwardingClientCall<>(guarded) {
                    /** 官方拦截器在 newCall 取得资源。start 失败未必有 onClose，必须走取消路径。 */
                    @Override
                    public void start(Listener<S> listener, Metadata headers) {
                        try {
                            super.start(listener, headers);
                        } catch (RuntimeException | Error failure) {
                            try {
                                cancel("gRPC start failed", failure);
                            } catch (RuntimeException cleanup) {
                                if (cleanup != failure) {
                                    failure.addSuppressed(cleanup);
                                }
                            }
                            throw failure;
                        }
                    }

                    /** 官方实现的读取与清空分两步，取消与关闭需要串行进入。 */
                    @Override
                    public void cancel(String message, Throwable cause) {
                        synchronized (transport) {
                            super.cancel(message, cause);
                        }
                    }
                };
            }
        };
    }

    /**
     * 每次请求独立协调关闭与取消，保留实际通道的选项和监听器行为。
     *
     * @since 6.1.0
     */
    private static final class ClientTransport extends Channel {
        private final Channel next;

        /** 使用调用者已有通道。 */
        private ClientTransport(Channel next) {
            this.next = next;
        }

        /** 透传原通道身份。 */
        @Override
        public String authority() {
            return next.authority();
        }

        /** 关闭通知必须在调用官方监听器之前与取消互斥。 */
        @Override
        public <Q, S> ClientCall<Q, S> newCall(MethodDescriptor<Q, S> method, CallOptions options) {
            return new ForwardingClientCall.SimpleForwardingClientCall<>(next.newCall(method, options)) {
                /** 将保护范围缩小到本次调用的结束信号。 */
                @Override
                public void start(Listener<S> listener, Metadata headers) {
                    super.start(new ForwardingClientCallListener.SimpleForwardingClientCallListener<>(listener) {
                        /** 并发取消或关闭时只释放一次。 */
                        @Override
                        public void onClose(Status status, Metadata trailers) {
                            synchronized (ClientTransport.this) {
                                super.onClose(status, trailers);
                            }
                        }
                    }, headers);
                }
            };
        }
    }

    /** 为指定服务的一元方法保护服务端入口，保留原 gRPC 状态及传输语义。 */
    public ServerInterceptor server(ServiceDescriptor descriptor) {
        var names = methods(descriptor, SentinelResourceMetadata.Kind.INBOUND);
        return new ServerInterceptor() {
            /** 只让首次关闭或取消进入官方结束逻辑。 */
            @Override
            public <Q, S> ServerCall.Listener<Q> interceptCall(ServerCall<Q, S> call, Metadata headers,
                                                              ServerCallHandler<Q, S> next) {
                var method = call.getMethodDescriptor();
                if (method.getType() != MethodDescriptor.MethodType.UNARY || !names.contains(method.getFullMethodName())) {
                    return next.startCall(call, headers);
                }
                var finished = new AtomicBoolean();
                var protectedListener = inbound.interceptCall(call, headers, (guarded, original) ->
                    next.startCall(new ForwardingServerCall.SimpleForwardingServerCall<>(guarded) {
                        /** 与传输层取消竞争时，先到的信号完成资源。 */
                        @Override
                        public void close(Status status, Metadata trailers) {
                            if (finished.compareAndSet(false, true)) {
                                super.close(status, trailers);
                            }
                        }
                    }, original));
                return new ForwardingServerCallListener.SimpleForwardingServerCallListener<>(protectedListener) {
                    /** 仅在尚未关闭时向官方适配器通知取消。 */
                    @Override
                    public void onCancel() {
                        if (finished.compareAndSet(false, true)) {
                            super.onCancel();
                        }
                    }
                };
            }
        };
    }
}
