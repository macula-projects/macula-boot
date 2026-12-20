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


import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpRequest;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.client.ClientHttpRequestExecution;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.ClientHttpResponse;

import java.io.IOException;
import java.io.InputStream;

/**
 * 仅安装在专用 RestClient 上，直到响应读取失败或关闭才释放同步入口。
 *
 * @author Rain
 * @since 6.1.0
 */
public final class SentinelRestClientInterceptor implements ClientHttpRequestInterceptor {
    private final SentinelOperations operations;
    private final String operation;
    private final SentinelResourceIntrospector.Adapters external;

    /**
     * 只允许装配时传入固定的操作标识。
     *
     * @since 6.1.0
     */
    public interface Factory {
        /** 为单个专用客户端创建拦截器。 */
        SentinelRestClientInterceptor create(String operation);

        /** 显式声明向外部系统发起调用。旧版自定义工厂仍按原方式创建，不推断目标。 */
        default SentinelRestClientInterceptor external(String operation) {
            return create(operation);
        }
    }

    /** 请求地址和参数不参与命名。 */
    public SentinelRestClientInterceptor(SentinelOperations operations, String operation) {
        this(operations, operation, null);
    }

    /** 外部专用客户端在请求时只允许登记协议、方法和预先声明的操作名。 */
    SentinelRestClientInterceptor(SentinelOperations operations, String operation,
                                  SentinelResourceIntrospector.Adapters external) {
        this.operations = operations;
        this.operation = operation;
        this.external = external;
    }

    /** 请求失败时立即释放，已返回的响应由 RestClient 负责关闭。 */
    @Override
    public ClientHttpResponse intercept(HttpRequest request, byte[] body, ClientHttpRequestExecution execution) throws IOException {
        if (external != null) {
            // 与业务请求生命周期隔离，动态地址可能包含账号、签名和路径实参，不能参与资源命名。
            String scheme = request.getURI().getScheme();
            String protocol = "https".equalsIgnoreCase(scheme) ? "HTTPS" : "http".equalsIgnoreCase(scheme) ? "HTTP" : null;
            external.declareHttp(operation, "RestClient",
                new SentinelResourceMetadata.ExternalApi(protocol, request.getMethod().name(), null));
        }
        SentinelOperations.Scope scope;
        try {
            scope = operations.http(operation);
        } catch (SentinelOperations.Rejected blocked) {
            throw new IOException("Downstream request blocked");
        }
        try {
            return new Response(execution.execute(request, body), scope);
        } catch (IOException | RuntimeException | Error failure) {
            scope.close();
            throw failure;
        }
    }

    /**
     * 只对已关闭且读取未失败的响应登记实际状态。
     *
     * @since 6.1.0
     */
    private static final class Response implements ClientHttpResponse {
        private final ClientHttpResponse delegate;
        private final SentinelOperations.ResponseScope scope;

        /** 持有当前调用的入口。 */
        private Response(ClientHttpResponse delegate, SentinelOperations.Scope scope) {
            this.delegate = delegate;
            this.scope = new SentinelOperations.ResponseScope(scope);
        }

        /** 透传 HTTP 状态。 */
        @Override
        public HttpStatusCode getStatusCode() throws IOException {
            return delegate.getStatusCode();
        }

        /** 保留原状态文本。 */
        @Override
        public String getStatusText() throws IOException {
            return delegate.getStatusText();
        }

        /** 不复制也不记录响应头。 */
        @Override
        public HttpHeaders getHeaders() {
            return delegate.getHeaders();
        }

        /** 流式读取异常也要计入故障。 */
        @Override
        public InputStream getBody() throws IOException {
            try {
                return scope.observe(delegate.getBody());
            } catch (IOException failure) {
                scope.close();
                throw failure;
            }
        }

        /** 状态读取失败时仍要关闭原响应和入口。 */
        @Override
        public void close() {
            try {
                int status;
                try {
                    status = delegate.getStatusCode().value();
                } finally {
                    delegate.close();
                }
                scope.response(status);
            } catch (IOException ignored) {
                // close 无受检异常，未登记状态的入口按失败释放。
            } finally {
                scope.close();
            }
        }
    }
}
