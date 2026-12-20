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

import org.apache.hc.client5.http.classic.HttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClientBuilder;
import org.apache.hc.client5.http.protocol.HttpClientContext;
import org.apache.hc.core5.http.ClassicHttpRequest;
import org.apache.hc.core5.http.ClassicHttpResponse;
import org.apache.hc.core5.http.HttpEntity;
import org.apache.hc.core5.http.io.HttpClientResponseHandler;
import org.apache.hc.core5.http.io.entity.HttpEntityWrapper;
import org.apache.hc.core5.http.message.HttpResponseWrapper;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * 保护直接使用 Apache HttpClient 5 Classic 的调用。已由 Feign 或 Spring 保护的请求无需再接入。
 *
 * @author Rain
 * @since 6.1.0
 */
public final class SentinelApacheHttpClientAdapter {
    private static final String PROTECTED = SentinelApacheHttpClientAdapter.class.getName();
    private final SentinelOperations operations;

    /** 复用应用的出站执行入口。 */
    public SentinelApacheHttpClientAdapter(SentinelOperations operations) {
        this.operations = operations;
    }

    /**
     * 使用调用者原有的客户端及响应处理器，包含响应体读取时间。
     *
     * @param operation 固定的业务操作名
     * @param client 调用者管理的同步客户端
     * @param request 原始请求
     * @param handler 响应处理器
     * @param <T> 处理结果类型
     * @return 响应处理结果
     * @throws IOException 网络或读取失败
     */
    public <T> T execute(String operation, HttpClient client, ClassicHttpRequest request,
                         HttpClientResponseHandler<T> handler) throws IOException {
        try (var scope = operations.http(operation)) {
            var context = HttpClientContext.create();
            context.setAttribute(PROTECTED, Boolean.TRUE);
            return client.execute(request, context, response -> {
                T body = handler.handleResponse(response);
                scope.response(response.getCode());
                return body;
            });
        }
    }

    /** 在重试链外申请一次资源。旧版 execute 已持有入口时跳过本层。 */
    public HttpClientBuilder customize(String operation, HttpClientBuilder builder) {
        return builder.addExecInterceptorFirst(PROTECTED, (request, execution, chain) -> {
            if (Boolean.TRUE.equals(execution.clientContext.getAttribute(PROTECTED))) {
                return chain.proceed(request, execution);
            }
            var scope = operations.http(operation);
            try {
                return new Response(chain.proceed(request, execution), scope);
            } catch (IOException | org.apache.hc.core5.http.HttpException | RuntimeException | Error failure) {
                scope.close();
                throw failure;
            }
        });
    }

    /**
     * 同步客户端在处理完实体后关闭响应，此时才释放并发名额。
     *
     * @since 6.1.0
     */
    private static final class Response extends HttpResponseWrapper implements ClassicHttpResponse {
        private final ClassicHttpResponse original;
        private final SentinelOperations.ResponseScope scope;

        /** 保留原连接释放行为。 */
        private Response(ClassicHttpResponse original, SentinelOperations.Scope scope) {
            super(original);
            this.original = original;
            this.scope = new SentinelOperations.ResponseScope(scope);
        }

        /** 原实体仍由客户端管理。 */
        @Override
        public HttpEntity getEntity() {
            var entity = original.getEntity();
            return entity == null ? null : new HttpEntityWrapper(entity) {
                /** 读取被截断的成功响应仍是传输故障。 */
                @Override
                public InputStream getContent() throws IOException {
                    try {
                        return scope.observe(super.getContent());
                    } catch (IOException failure) {
                        scope.close();
                        throw failure;
                    }
                }

                /** 直接向目标流复制实体时同样处理读取失败。 */
                @Override
                public void writeTo(OutputStream target) throws IOException {
                    try {
                        super.writeTo(target);
                    } catch (IOException failure) {
                        scope.close();
                        throw failure;
                    }
                }
            };
        }

        /** 透传实体替换。 */
        @Override
        public void setEntity(HttpEntity entity) {
            original.setEntity(entity);
        }

        /** 原响应关闭异常按传输失败处理。 */
        @Override
        public void close() throws IOException {
            try (scope) {
                original.close();
                scope.response(getCode());
            }
        }
    }
}
