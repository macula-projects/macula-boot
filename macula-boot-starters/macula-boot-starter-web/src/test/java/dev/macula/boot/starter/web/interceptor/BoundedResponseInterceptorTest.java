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


import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.mock.http.client.MockClientHttpResponse;

import java.io.ByteArrayInputStream;
import java.io.IOException;

/**
 * 验证有界回执的长度边界、原始状态和连接释放。
 *
 * @author Rain
 * @since 6.1.0
 */
class BoundedResponseInterceptorTest {
    private final BoundedResponseInterceptor interceptor = new BoundedResponseInterceptor(4);

    /** 等于上限时仍保留状态码、响应头及完整正文。 */
    @Test
    void acceptsExactLimit() throws IOException {
        var original = new MockClientHttpResponse(new byte[4], HttpStatus.BAD_REQUEST);
        original.getHeaders().set("X-Test", "fixture");
        try (var result = interceptor.intercept(mock(HttpRequest.class), new byte[0], (request, body) -> original)) {
            assertThat(result.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
            assertThat(result.getHeaders().getFirst("X-Test")).isEqualTo("fixture");
            assertThat(result.getBody().readAllBytes()).hasSize(4);
        }
    }

    /** 不按响应头预分配内存，超过上限只读取一个额外字节。 */
    @Test
    void stopsBeforeDrainingOversizedReceipts() throws IOException {
        var original = mock(ClientHttpResponse.class);
        var stream = new ByteArrayInputStream(new byte[100]);
        when(original.getBody()).thenReturn(stream);
        assertThatThrownBy(() -> interceptor.intercept(mock(HttpRequest.class), new byte[0], (request, body) -> original))
            .isInstanceOf(IOException.class);
        assertThat(stream.available()).isEqualTo(95);
        verify(original).close();
    }
}
