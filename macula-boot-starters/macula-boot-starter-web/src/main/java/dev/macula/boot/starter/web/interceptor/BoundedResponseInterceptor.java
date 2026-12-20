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

package dev.macula.boot.starter.web.interceptor;


import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpRequest;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.client.ClientHttpRequestExecution;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.util.Assert;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.channels.Channels;
import java.nio.channels.ClosedByInterruptException;

/**
 * 为只接收小型回执的 RestClient 限定正文长度。作为最后一个拦截器使用，超限和断流均按传输失败返回。
 *
 * @author Rain
 * @since 6.1.0
 */
public final class BoundedResponseInterceptor implements ClientHttpRequestInterceptor {
    private final int maxBytes;

    /** 为探测超限保留一个额外字节。 */
    public BoundedResponseInterceptor(int maxBytes) {
        Assert.isTrue(maxBytes > 0 && maxBytes < Integer.MAX_VALUE, "Invalid response limit");
        this.maxBytes = maxBytes;
    }

    /** 不信任 Content-Length。先关闭响应流，避免连接释放时继续排空超过上限的正文。 */
    @Override
    public ClientHttpResponse intercept(HttpRequest request, byte[] body, ClientHttpRequestExecution execution) throws IOException {
        try (var response = execution.execute(request, body);
             var stream = Channels.newInputStream(Channels.newChannel(response.getBody()))) {
            // JDK 17 等待响应体时可能吞掉中断。通过可中断通道关闭实际响应流，终止底层交换。
            byte[] bytes = stream.readNBytes(maxBytes + 1);
            if (bytes.length > maxBytes) {
                throw new IOException("HTTP response exceeds configured limit");
            }
            return new Receipt(response.getStatusCode(), response.getStatusText(), response.getHeaders(), bytes);
        } catch (ClosedByInterruptException interrupted) {
            Thread.currentThread().interrupt();
            throw interrupted;
        }
    }

    /**
     * 仅保留响应元数据与已校验长度的正文，不持有网络连接。
     *
     * @since 6.1.0
     */
    private static final class Receipt implements ClientHttpResponse {
        private final HttpStatusCode status;
        private final String text;
        private final HttpHeaders headers;
        private final byte[] bytes;

        /** 在关闭实际连接之前保存响应信息。 */
        private Receipt(HttpStatusCode status, String text, HttpHeaders headers, byte[] bytes) {
            this.status = status;
            this.text = text;
            this.headers = headers;
            this.bytes = bytes;
        }

        /** 保留原始 HTTP 状态用于上层业务判定。 */
        @Override
        public HttpStatusCode getStatusCode() {
            return status;
        }

        /** 透传响应状态文本。 */
        @Override
        public String getStatusText() {
            return text;
        }

        /** 透传原始响应头。 */
        @Override
        public HttpHeaders getHeaders() {
            return headers;
        }

        /** 只在有界内存中读取回执。 */
        @Override
        public InputStream getBody() {
            return new ByteArrayInputStream(bytes);
        }

        /** 网络流已在拦截器内释放。 */
        @Override
        public void close() {
        }
    }
}
