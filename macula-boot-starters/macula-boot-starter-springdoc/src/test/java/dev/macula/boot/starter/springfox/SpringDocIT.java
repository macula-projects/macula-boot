/*
 * Copyright (c) 2024-2026 Macula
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

package dev.macula.boot.starter.springfox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.util.Base64;
import java.util.concurrent.TimeUnit;

/**
 * 验证独立 HTTPS 管理端口、文档默认关闭、管理身份与现有业务安全链。
 *
 * @author Rain
 * @since 6.1.0
 */
class SpringDocIT {

    private static final String BUSINESS_BEARER = "Bearer business-test-token";
    private static final String OPENAPI = "/internal/manage/openapi";

    /**
     * 从两个真实端口验证端点映射、监控权限、证书校验和业务 JWT。
     *
     * @param directory 临时密钥存储目录
     * @throws Exception 测试监听或请求失败时
     */
    @Test
    void servesOpenApiOnlyOnAuthenticatedHttpsManagementPort(@TempDir Path directory) throws Exception {
        Path keyStore = directory.resolve("management.p12");
        createKeyStore(keyStore);
        int managementPort;
        try (var socket = new ServerSocket(0)) {
            managementPort = socket.getLocalPort();
        }
        try (var app = start("--management.server.port=" + managementPort,
                "--management.server.base-path=/internal", "--management.endpoints.web.base-path=/manage",
                "--management.server.ssl.enabled=true", "--management.server.ssl.key-store=" + keyStore,
                "--management.server.ssl.key-store-password=test-store-password",
                "--management.endpoints.web.exposure.include=health,openapi,beans,metrics,prometheus,swagger-ui",
                "--macula.security.management.enabled=true", "--macula.security.management.username=system-test",
                "--macula.security.management.password=test-system-password",
                "--macula.security.management.monitor-username=monitor-test",
                "--macula.security.management.monitor-password=test-monitor-password",
                "--macula.security.management.anonymous-health=true")) {
            var client = trustedClient(keyStore);
            var business = HttpClient.newHttpClient();
            String management = "https://localhost:" + managementPort;
            String application = businessUrl(app);
            String system = basic("system-test", "test-system-password");
            String monitor = basic("monitor-test", "test-monitor-password");

            assertThat(send(client, management + OPENAPI, null, "GET").statusCode()).isEqualTo(401);
            assertThat(send(client, management + OPENAPI, basic("system-test", "wrong"), "GET").statusCode())
                .isEqualTo(401);
            assertThat(send(client, management + OPENAPI, BUSINESS_BEARER, "GET").statusCode()).isEqualTo(401);
            assertThat(send(client, management + OPENAPI, monitor, "GET").statusCode()).isEqualTo(403);
            var document = send(client, management + OPENAPI, system, "GET");
            assertThat(document.statusCode()).isEqualTo(200);
            assertThat(document.body()).contains("\"openapi\"", "/plain").doesNotContain("/hidden");
            assertThat(send(client, management + OPENAPI, system, "POST").statusCode()).isIn(401, 403);
            assertThat(send(client, management + "/internal/manage/beans", system, "GET").statusCode())
                .isEqualTo(403);
            assertThat(send(client, management + "/internal/manage/swagger-ui", system, "GET").statusCode())
                .isEqualTo(403);
            for (String endpoint : new String[]{"metrics", "prometheus"}) {
                String url = management + "/internal/manage/" + endpoint;
                assertThat(send(client, url, null, "GET").statusCode()).as(endpoint).isEqualTo(401);
                assertThat(send(client, url, BUSINESS_BEARER, "GET").statusCode()).as(endpoint).isEqualTo(401);
                assertThat(send(client, url, system, "GET").statusCode()).as(endpoint).isEqualTo(403);
                var metrics = send(client, url, monitor, "GET");
                assertThat(metrics.statusCode()).as(endpoint).isEqualTo(200);
                assertThat(metrics.body()).contains(endpoint.equals("metrics") ? "jvm.memory.used" : "jvm_memory_used_bytes");
                assertThat(send(business, application + "/actuator/" + endpoint, BUSINESS_BEARER, "GET").statusCode())
                    .as(endpoint).isEqualTo(404);
            }
            var health = send(client, management + "/internal/manage/health", null, "GET");
            assertThat(health.statusCode()).isEqualTo(200);
            assertThat(health.body()).contains("\"status\":\"UP\"").doesNotContain("\"details\"", "\"components\"");
            assertThatThrownBy(() -> send(business, management + OPENAPI, null, "GET"))
                .isInstanceOf(javax.net.ssl.SSLHandshakeException.class);

            for (String path : new String[]{"/v3/api-docs", "/swagger-ui.html", "/swagger-ui/index.html", OPENAPI}) {
                assertThat(send(business, application + path, BUSINESS_BEARER, "GET").statusCode())
                    .as(path).isEqualTo(404);
            }
            assertThat(send(business, application + "/swagger/find", null, "GET").statusCode()).isEqualTo(401);
            assertThat(send(business, application + "/swagger/find", BUSINESS_BEARER, "GET").statusCode())
                .isEqualTo(200);
        }
    }

    /**
     * 未配置管理认证时，原生开关和已移除的本地开关都不能恢复业务端口映射。
     *
     * @throws Exception 启动或请求失败时
     */
    @Test
    void keepsBusinessDocsDisabled() throws Exception {
        var client = HttpClient.newHttpClient();
        try (var app = start("--springdoc.api-docs.enabled=true", "--springdoc.swagger-ui.enabled=true")) {
            assertThat(send(client, businessUrl(app) + "/v3/api-docs", BUSINESS_BEARER, "GET").statusCode())
                .isEqualTo(404);
        }
        try (var app = start("--macula.springdoc.local-docs-enabled=true")) {
            assertThat(send(client, businessUrl(app) + "/v3/api-docs", BUSINESS_BEARER, "GET").statusCode())
                .isEqualTo(404);
        }
    }

    /** 非本地环境默认支持内网 HTTP，仍要求独立端口和文档专用认证。 */
    @Test
    void authenticatesManagementHttpWithoutLocalProfile() throws Exception {
        int port;
        try (var socket = new ServerSocket(0)) {
            port = socket.getLocalPort();
        }
        String[] args = {
            "--management.server.port=" + port, "--management.server.ssl.enabled=false",
            "--management.server.base-path=/internal", "--management.endpoints.web.base-path=/manage",
            "--macula.security.management.enabled=true",
            "--macula.security.management.username=local-test", "--macula.security.management.password=local-test-secret",
            "--management.endpoints.web.exposure.include=openapi,health,swagger-ui", "--springdoc.swagger-ui.enabled=true"
        };
        try (var app = new SpringApplicationBuilder(SpringDocApplication.class)
            .profiles("dev").properties("server.port=0", "spring.main.banner-mode=off").run(args)) {
            var client = HttpClient.newHttpClient();
            String management = "http://localhost:" + port + OPENAPI;
            String ui = "http://localhost:" + port + "/internal/manage/swagger-ui";
            for (String path : new String[]{"/manage/swagger-ui/index.html", "/webjars/swagger-ui/index.html"}) {
                assertThat(send(client, businessUrl(app) + path, BUSINESS_BEARER, "GET").statusCode()).isEqualTo(404);
            }
            String credentials = basic("local-test", "local-test-secret");
            assertThat(send(client, ui, null, "GET").statusCode()).isEqualTo(401);
            assertThat(send(client, ui, credentials, "GET").statusCode()).isBetween(300, 399);
            assertThat(send(client, ui + "/swagger-config", credentials, "GET").statusCode()).isEqualTo(200);
            assertThat(send(client, ui + "/index.html", credentials, "GET").statusCode()).isEqualTo(200);
            assertThat(send(client, management, null, "GET").statusCode()).isEqualTo(401);
            assertThat(send(client, management, basic("local-test", "local-test-secret"), "GET").statusCode()).isEqualTo(200);
            assertThat(send(client, businessUrl(app) + "/v3/api-docs", BUSINESS_BEARER, "GET").statusCode()).isEqualTo(404);
        }

    }

    /**
     * 启用管理认证后，缺少独立端口应阻止启动。
     */
    @Test
    void rejectsManagementAuthenticationWithoutAnIndependentPort() {
        assertThatThrownBy(() -> start("--macula.security.management.enabled=true"))
            .hasStackTraceContaining("Management authentication requires a fixed port");
    }

    /**
     * 启动测试应用并让业务监听器自动分配端口。
     *
     * @param args 额外的测试配置
     * @return 已启动应用
     */
    private ConfigurableApplicationContext start(String... args) {
        return new SpringApplicationBuilder(SpringDocApplication.class).properties("server.port=0",
            "spring.main.banner-mode=off").run(args);
    }

    /**
     * 读取已启动业务监听器的 URL。
     *
     * @param app 已启动应用
     * @return 业务端口 URL
     */
    private String businessUrl(ConfigurableApplicationContext app) {
        return "http://localhost:" + app.getEnvironment().getRequiredProperty("local.server.port");
    }

    /**
     * 在测试期间生成证书，无须使用仓库密钥。
     *
     * @param keyStore 生成的 PKCS12 文件路径
     * @throws Exception 密钥生成失败时
     */
    private void createKeyStore(Path keyStore) throws Exception {
        Path output = keyStore.resolveSibling("keytool.log");
        var keytool = Path.of(System.getProperty("java.home"), "bin", "keytool");
        var process = new ProcessBuilder(keytool.toString(), "-genkeypair", "-alias", "management",
            "-dname", "CN=localhost", "-ext", "SAN=dns:localhost", "-keyalg", "RSA", "-storetype", "PKCS12",
            "-keystore", keyStore.toString(), "-storepass", "test-store-password", "-validity", "2")
            .redirectErrorStream(true).redirectOutput(output.toFile()).start();
        if (!process.waitFor(30, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new IllegalStateException("Test certificate generation timed out");
        }
        assertThat(process.exitValue()).as(Files.readString(output)).isZero();
    }

    /**
     * 创建仅信任测试证书的 HTTPS 客户端，保留主机名验证。
     *
     * @param keyStore 测试证书存储
     * @return HTTPS 客户端
     * @throws Exception 信任材料无法加载时
     */
    private HttpClient trustedClient(Path keyStore) throws Exception {
        KeyStore store = KeyStore.getInstance("PKCS12");
        try (var input = Files.newInputStream(keyStore)) {
            store.load(input, "test-store-password".toCharArray());
        }
        var trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        trust.init(store);
        var ssl = SSLContext.getInstance("TLS");
        ssl.init(null, trust.getTrustManagers(), null);
        return HttpClient.newBuilder().sslContext(ssl).build();
    }

    /**
     * 构造测试专用 Basic 认证头。
     *
     * @param username 测试用户名
     * @param password 测试密码
     * @return 认证头值
     */
    private String basic(String username, String password) {
        return "Basic " + Base64.getEncoder()
            .encodeToString((username + ":" + password).getBytes(StandardCharsets.UTF_8));
    }

    /**
     * 对指定端口发出真实请求。
     *
     * @param client HTTP 客户端
     * @param url 测试端点 URL
     * @param auth 可选认证头
     * @param method HTTP 方法
     * @return 响应
     * @throws Exception 请求失败时
     */
    private HttpResponse<String> send(HttpClient client, String url, String auth, String method) throws Exception {
        var request = HttpRequest.newBuilder(URI.create(url)).method(method, HttpRequest.BodyPublishers.noBody());
        if (auth != null) {
            request.header("Authorization", auth);
        }
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }
}
