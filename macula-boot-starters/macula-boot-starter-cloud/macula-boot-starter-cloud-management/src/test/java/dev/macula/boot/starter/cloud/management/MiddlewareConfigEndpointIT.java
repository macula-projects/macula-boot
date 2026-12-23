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

package dev.macula.boot.starter.cloud.management;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import tools.jackson.databind.json.JsonMapper;

import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 通过真实 Spring Boot 管理端口验证配置发现、管理安全链、统一账号和禁止缓存。
 *
 * @author Macula
 * @since 6.1.0
 */
@ExtendWith(OutputCaptureExtension.class)
class MiddlewareConfigEndpointIT {
    private static final String MIDDLEWARE_PATH = "/actuator/middlewareconfig";
    private static final String DIAGNOSTICS = "/actuator/applicationconfig";
    private static final String MANAGEMENT = "connections";
    private static final String MONITOR = "monitor";
    private static final String DOCUMENTS = "documents";
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();

    /**
     * 校验独立端口、统一身份、普通视图、重放、无效参数与日志脱敏。测试仅在回环地址启动。
     *
     * @param output 当前测试日志
     * @throws Exception 回环应用或 HTTP 请求失败时
     */
    @Test
    void exposesOnlyTheAuthenticatedManagementOperation(CapturedOutput output) throws Exception {
        int port;
        try (var socket = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            port = socket.getLocalPort();
        }
        try (var context = new SpringApplicationBuilder(Application.class).profiles("docker", "local").run(
            "--spring.application.name=orders", "--spring.main.banner-mode=off", "--server.address=127.0.0.1", "--server.port=0",
            "--management.server.address=127.0.0.1", "--management.server.port=" + port,
            "--management.endpoints.web.exposure.include=applicationconfig,middlewareconfig,health",
            "--spring.cloud.gateway.server.webflux.enabled=false", "--spring.cloud.discovery.enabled=false",
            "--macula.security.management.enabled=true", "--macula.security.management.username=" + MANAGEMENT,
            "--macula.security.management.password=connections-fixture",
            "--spring.datasource.url=jdbc:mysql://db/orders", "--spring.datasource.password=database-fixture",
            "--spring.data.redis.host=cache", "--spring.data.redis.password=redis-fixture",
            "--private.setting=private-fixture")) {
            String management = "http://127.0.0.1:" + port;
            String business = "http://127.0.0.1:" + context.getEnvironment().getRequiredProperty("local.server.port");
            String nonce = MiddlewareConfigSnapshot.newNonce();
            String path = MIDDLEWARE_PATH + "?nonce=" + nonce;
            assertThat(send(management + path, null, "GET").statusCode()).isEqualTo(401);
            assertThat(send(management + path, DOCUMENTS, "GET").statusCode()).isEqualTo(401);
            assertThat(send(management + path, MONITOR, "GET").statusCode()).isEqualTo(401);
            assertThat(send(management + path, MANAGEMENT, "POST").statusCode()).isIn(401, 403);
            assertThat(send(business + path, MANAGEMENT, "GET").statusCode()).isIn(401, 403, 404);
            assertThat(send(business + path, "business", "GET").statusCode()).isEqualTo(404);
            assertThat(send(management + DIAGNOSTICS, MANAGEMENT, "GET").statusCode()).isEqualTo(200);
            assertThat(send(management + "/actuator/health", MANAGEMENT, "GET").statusCode()).isEqualTo(200);
            var ordinary = send(management + DIAGNOSTICS + "?nonce=" + nonce, MANAGEMENT, "GET");
            assertThat(ordinary.statusCode()).isEqualTo(200);
            assertThat(ordinary.body()).contains("profiles", "settings", "documents").doesNotContain(nonce, "-fixture");
            assertThat(send(management + MIDDLEWARE_PATH, MANAGEMENT, "GET").statusCode()).isEqualTo(400);
            assertThat(send(management + MIDDLEWARE_PATH + "?nonce=short", MANAGEMENT, "GET").statusCode()).isEqualTo(400);

            var response = send(management + path, MANAGEMENT, "GET");
            assertThat(response.statusCode()).isEqualTo(200);
            assertThat(response.headers().firstValue("Cache-Control").orElse("")).contains("no-store");
            assertThat(response.body()).doesNotContain("private-fixture", "connections-fixture", "documents-fixture", "monitor-fixture");
            var snapshot = JsonMapper.builder().build().readValue(response.body(), MiddlewareConfigSnapshot.class);
            assertThat(snapshot.nonce()).isEqualTo(nonce);
            assertThat(response.body()).doesNotContain("migrations");
            String scripts = management + MIDDLEWARE_PATH + "?nonce=" + MiddlewareConfigSnapshot.newNonce() + "&migrations=list";
            assertThat(send(scripts, MONITOR, "GET").statusCode()).isEqualTo(401);
            var list = send(scripts, MANAGEMENT, "GET");
            assertThat(list.statusCode()).isEqualTo(200);
            assertThat(list.headers().firstValue("Cache-Control").orElse("")).contains("no-store");
            assertThat(list.body()).contains("migrations", "files").doesNotContain("\"sql\"");
            assertThat(send(scripts, MANAGEMENT, "GET").statusCode()).isEqualTo(400);
            assertThat(send(management + MIDDLEWARE_PATH + "?nonce=" + MiddlewareConfigSnapshot.newNonce()
                + "&migrations=application.yml", MANAGEMENT, "GET").statusCode()).isEqualTo(400);
            assertThat(snapshot.service()).isEqualTo("orders");
            assertThat(snapshot.profile()).isEqualTo("docker");
            assertThat(snapshot.values()).containsEntry("spring.datasource.password", "database-fixture")
                .containsEntry("spring.data.redis.password", "redis-fixture");
            assertThat(send(management + path, MANAGEMENT, "GET").statusCode()).isEqualTo(400);
        }
        assertThat(output.getAll()).doesNotContain("database-fixture", "redis-fixture", "connections-fixture", "private-fixture");
    }

    /** 每个 HTTP 请求独立携带认证头，不共享会话或跟随重定向。 */
    private HttpResponse<String> send(String url, String identity, String method) throws Exception {
        var request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(10))
            .method(method, HttpRequest.BodyPublishers.noBody());
        if ("business".equals(identity)) {
            request.header("Authorization", "Bearer business-fixture");
        } else if (identity != null) {
            byte[] basic = (identity + ":" + identity + "-fixture").getBytes(StandardCharsets.UTF_8);
            request.header("Authorization", "Basic " + Base64.getEncoder().encodeToString(basic));
        }
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    /**
     * 通过正常自动配置发现两个 Starter。排除真实客户端以保持验证独立于外部 Redis。
     *
     * @since 6.1.0
     */
    @SpringBootConfiguration
    @EnableAutoConfiguration(excludeName = {
        "dev.macula.boot.starter.redis.config.RedissonAutoConfiguration",
        "org.springframework.boot.data.redis.autoconfigure.DataRedisAutoConfiguration"
    })
    static class Application {
        /** 提供仅限回环测试的业务身份，确认业务端口没有该路由。 */
        @Bean
        JwtDecoder testJwtDecoder() {
            return token -> Jwt.withTokenValue(token).header("alg", "test").subject("business-user").build();
        }
    }
}
