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
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpRequestExecution;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.ClientHttpResponse;

import java.io.ByteArrayInputStream;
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
    private final SentinelMockRegistry mocks;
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
        this(operations, operation, external, null);
    }

    /** 只为显式登记的外部专用客户端附加本地响应契约。 */
    SentinelRestClientInterceptor(SentinelOperations operations, String operation, SentinelResourceIntrospector.Adapters external,
                                  SentinelMockRegistry mocks) {
        this.mocks = mocks;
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
            if (blocked.degraded() && external != null && mocks != null && body.length == 0 && HttpMethod.GET.equals(request.getMethod())) {
                byte[] response = mocks.rest(operation, request.getURI());
                if (response != null) {
                    return new StaticResponse(response);
                }
            }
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
     * 模拟值只允许 JSON 200。响应头与状态均不可配置，每个请求持有独立字节流。
     *
     * @since 6.1.0
     */
    private static final class StaticResponse implements ClientHttpResponse {
        private final HttpHeaders headers = new HttpHeaders();
        private final InputStream body;

        /** 仅接受已经校验和编码的有限响应。 */
        private StaticResponse(byte[] response) {
            headers.setContentType(MediaType.APPLICATION_JSON);
            headers.setContentLength(response.length);
            body = new ByteArrayInputStream(response);
        }

        /** 返回固定的成功状态。 */
        @Override
        public HttpStatusCode getStatusCode() {
            return HttpStatus.OK;
        }

        /** 不暴露原始拒绝上下文。 */
        @Override
        public String getStatusText() {
            return HttpStatus.OK.getReasonPhrase();
        }

        /** 返回长度和格式，不携带请求凭据。 */
        @Override
        public HttpHeaders getHeaders() {
            return headers;
        }

        /** 交由原 RestClient 消息转换器读取。 */
        @Override
        public InputStream getBody() {
            return body;
        }

        /** 内存响应不持有网络连接或 Sentinel 入口。 */
        @Override
        public void close() {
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
