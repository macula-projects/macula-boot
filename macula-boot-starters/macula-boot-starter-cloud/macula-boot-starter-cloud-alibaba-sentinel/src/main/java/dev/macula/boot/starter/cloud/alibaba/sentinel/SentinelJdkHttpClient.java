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


import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import java.io.IOException;
import java.net.Authenticator;
import java.net.CookieHandler;
import java.net.ProxySelector;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandler;
import java.net.http.HttpResponse.PushPromiseHandler;
import java.net.http.WebSocket;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.Supplier;

/**
 * 为显式选定的 JDK 客户端保留原连接、取消和超时语义。异步入口由原始 Future 完成时释放。
 *
 * @author Rain
 * @since 6.1.0
 */
public final class SentinelJdkHttpClient extends HttpClient {
    private final SentinelOperations operations;
    private final String operation;
    private final HttpClient delegate;

    /**
     * 装配时按客户端绑定一个固定操作，避免同一请求重复统计。
     *
     * @since 6.1.0
     */
    public interface Factory {
        /** 仅装饰应用显式传入的客户端。 */
        HttpClient wrap(String operation, HttpClient client);
    }

    /** 已被保护的客户端不得在另一个操作下重复包装。 */
    public SentinelJdkHttpClient(SentinelOperations operations, String operation, HttpClient delegate) {
        if (delegate instanceof SentinelJdkHttpClient) {
            throw new IllegalArgumentException("Client already protected");
        }
        this.operations = operations;
        this.operation = operation;
        this.delegate = delegate;
    }

    /** 同步入口在完整返回或抛出异常后退出，不吞掉中断。 */
    @Override
    public <T> HttpResponse<T> send(HttpRequest request, BodyHandler<T> handler) throws IOException, InterruptedException {
        try (var scope = operations.http(operation)) {
            var response = delegate.send(request, handler);
            scope.response(response.statusCode());
            return response;
        } catch (SentinelOperations.Rejected blocked) {
            throw new IOException("Downstream request blocked");
        }
    }

    /** 保留底层客户端实现的取消传播。 */
    @Override
    public <T> CompletableFuture<HttpResponse<T>> sendAsync(HttpRequest request, BodyHandler<T> handler) {
        return exchange(() -> delegate.sendAsync(request, handler));
    }

    /** HTTP/2 推送与主请求共享调用边界。 */
    @Override
    public <T> CompletableFuture<HttpResponse<T>> sendAsync(HttpRequest request, BodyHandler<T> handler,
                                                           PushPromiseHandler<T> push) {
        return exchange(() -> delegate.sendAsync(request, handler, push));
    }

    /** 只注册观察回调，不将派生 Future 交给调用方，否则取消可能无法终止底层请求。 */
    private <T> CompletableFuture<HttpResponse<T>> exchange(Supplier<CompletableFuture<HttpResponse<T>>> start) {
        SentinelOperations.Scope scope;
        try {
            scope = operations.asyncHttp(operation);
        } catch (SentinelOperations.Rejected blocked) {
            return CompletableFuture.failedFuture(new IOException("Downstream request blocked"));
        }
        try {
            var original = start.get();
            original.whenComplete((response, failure) -> {
                try (scope) {
                    if (failure == null && response != null) {
                        scope.response(response.statusCode());
                    }
                }
            });
            return original;
        } catch (RuntimeException | Error failure) {
            scope.close();
            throw failure;
        }
    }

    /** 沿用原 Cookie 策略。 */
    @Override
    public Optional<CookieHandler> cookieHandler() {
        return delegate.cookieHandler();
    }

    /** 沿用原连接预算。 */
    @Override
    public Optional<Duration> connectTimeout() {
        return delegate.connectTimeout();
    }

    /** 沿用原重定向策略。 */
    @Override
    public Redirect followRedirects() {
        return delegate.followRedirects();
    }

    /** 沿用原代理。 */
    @Override
    public Optional<ProxySelector> proxy() {
        return delegate.proxy();
    }

    /** 沿用原 TLS 上下文。 */
    @Override
    public SSLContext sslContext() {
        return delegate.sslContext();
    }

    /** 沿用原 TLS 参数。 */
    @Override
    public SSLParameters sslParameters() {
        return delegate.sslParameters();
    }

    /** 沿用原认证器。 */
    @Override
    public Optional<Authenticator> authenticator() {
        return delegate.authenticator();
    }

    /** 保留原协议偏好。 */
    @Override
    public Version version() {
        return delegate.version();
    }

    /** 保留原任务执行器。 */
    @Override
    public Optional<Executor> executor() {
        return delegate.executor();
    }

    /** WebSocket 不在 HTTP 适配范围内。 */
    @Override
    public WebSocket.Builder newWebSocketBuilder() {
        return delegate.newWebSocketBuilder();
    }
}
