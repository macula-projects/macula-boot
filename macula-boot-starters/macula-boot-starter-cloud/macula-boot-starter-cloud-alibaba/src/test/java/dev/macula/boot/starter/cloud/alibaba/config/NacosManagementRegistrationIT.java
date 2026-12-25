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

package dev.macula.boot.starter.cloud.alibaba.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.alibaba.cloud.nacos.NacosServiceManager;
import com.alibaba.cloud.nacos.registry.NacosRegistration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;

import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.UUID;

/**
 * 在隔离 Nacos 中校验原生管理端口元数据及延迟注册时的业务端口。
 *
 * @author Rain
 * @since 6.1.0
 */
@EnabledIfEnvironmentVariable(named = "MACULA_TEST_NACOS_ADDRESS", matches = "(localhost|127\\.0\\.0\\.1):[0-9]+")
class NacosManagementRegistrationIT {

    private static final String GROUP = "MACULA_MANAGEMENT_IT";

    /**
     * 比对业务监听、管理监听与远端注册表中唯一的实例。
     *
     * @throws Exception 启动或读取注册表失败时
     */
    @Test
    void publishesManagementMetadataOnSingleBusinessInstance() throws Exception {
        int managementPort;
        try (var socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            managementPort = socket.getLocalPort();
        }
        String service = "macula-management-it-" + UUID.randomUUID();
        try (var app = new SpringApplicationBuilder(RegistrationApplication.class).run(
            "--spring.application.name=" + service, "--server.address=127.0.0.1", "--server.port=0",
            "--management.server.address=127.0.0.1", "--management.server.port=" + managementPort,
            "--management.endpoints.web.base-path=/management",
            "--spring.cloud.nacos.config.enabled=false", "--spring.cloud.sentinel.enabled=false",
            "--spring.cloud.nacos.discovery.server-addr=" + System.getenv("MACULA_TEST_NACOS_ADDRESS"),
            "--spring.cloud.nacos.discovery.group=" + GROUP, "--spring.cloud.nacos.discovery.ip=127.0.0.1",
            "--spring.cloud.nacos.discovery.register-enabled=false",
            "--spring.cloud.nacos.discovery.register-delayed=true")) {
            int businessPort = app.getEnvironment().getRequiredProperty("local.server.port", Integer.class);
            assertThat(businessPort).isNotEqualTo(managementPort);
            var health = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + managementPort + "/management/health"))
                .timeout(Duration.ofSeconds(5)).build();
            assertThat(HttpClient.newHttpClient().send(health, HttpResponse.BodyHandlers.discarding()).statusCode())
                .isEqualTo(200);

            var naming = app.getBean(NacosServiceManager.class).getNamingService();
            var registration = app.getBean(NacosRegistration.class);
            assertThat(app.getBeansOfType(NacosDelayRegistrationListener.class)).hasSize(1);
            assertThat(registration.getPort()).isEqualTo(businessPort);
            try {
                assertThat(naming.getAllInstances(service, GROUP, false)).singleElement().satisfies(instance -> {
                    assertThat(instance.getPort()).isEqualTo(businessPort);
                    assertThat(instance.getMetadata())
                        .containsEntry("management.port", Integer.toString(managementPort))
                        .containsEntry("management.address", "127.0.0.1")
                        .containsEntry("management.endpoints.web.base-path", "/management");
                });
            } finally {
                naming.deregisterInstance(service, GROUP, "127.0.0.1", businessPort, registration.getCluster());
            }
        }
    }

    /**
     * 使用生产自动配置启动最小测试服务。
     *
     * @since 6.1.0
     */
    @SpringBootConfiguration
    @EnableAutoConfiguration
    static class RegistrationApplication {
    }
}
