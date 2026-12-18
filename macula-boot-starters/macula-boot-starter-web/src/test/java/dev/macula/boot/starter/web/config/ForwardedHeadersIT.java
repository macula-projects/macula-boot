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

package dev.macula.boot.starter.web.config;

import static org.assertj.core.api.Assertions.assertThat;

import dev.macula.boot.starter.web.test.MaculaWebApplication;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.ApplicationContext;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.filter.ForwardedHeaderFilter;

/**
 * 通过真实 Servlet 容器验证只启用 framework 即可还原入口传递的客户端地址和公开 URL。
 *
 * @author Macula
 * @since 6.1.0
 */
@SpringBootTest(classes = {MaculaWebApplication.class, ForwardedHeadersIT.Probe.class},
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "server.address=127.0.0.1", "server.forward-headers-strategy=framework"
    })
class ForwardedHeadersIT {

    @LocalServerPort
    private int port;

    @Autowired
    private ApplicationContext context;

    /** 服务只注册 Spring 的默认过滤器，业务可直接读取外部地址。 */
    @Test
    void restoresPublicUrlWithSpringFilter() throws Exception {
        assertThat(context.getBeansOfType(FilterRegistrationBean.class).values().stream()
            .map(FilterRegistrationBean::getFilter).filter(ForwardedHeaderFilter.class::isInstance).toList())
            .singleElement().isExactlyInstanceOf(ForwardedHeaderFilter.class);
        assertThat(probe("198.51.100.8")).isEqualTo("198.51.100.8 iam.example.test https://iam.example.test:8443/iam/probe null");
        assertThat(probe("2001:db8::7")).isEqualTo("[2001:db8::7] iam.example.test https://iam.example.test:8443/iam/probe null");
    }

    /** 模拟外层入口覆盖所有转发字段后交给服务的单组信息。 */
    private String probe(String client) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/probe"))
            .header("X-Forwarded-For", client)
            .header("X-Forwarded-Proto", "https")
            .header("X-Forwarded-Host", "iam.example.test:8443")
            .header("X-Forwarded-Prefix", "/iam").build();
        var response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        return response.body();
    }

    /**
     * 原样回显业务可见的请求信息。
     *
     * @since 6.1.0
     */
    @RestController
    static class Probe {

        /** 写入原始响应以隔离统一响应包装。 */
        @GetMapping("/probe")
        void probe(HttpServletRequest request, HttpServletResponse response) throws IOException {
            response.getWriter().print(request.getRemoteAddr() + " " + request.getServerName() + " "
                    + request.getRequestURL() + " " + request.getHeader("X-Forwarded-For"));
        }
    }
}
