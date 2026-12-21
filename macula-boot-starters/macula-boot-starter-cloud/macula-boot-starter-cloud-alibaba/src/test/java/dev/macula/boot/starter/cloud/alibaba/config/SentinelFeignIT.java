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

import com.alibaba.csp.sentinel.EntryType;
import com.alibaba.csp.sentinel.slots.clusterbuilder.ClusterBuilderSlot;
import com.sun.net.httpserver.HttpServer;
import dev.macula.boot.starter.cloud.alibaba.sentinel.SentinelResourceProofProvider;
import feign.Feign;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.cloud.openfeign.EnableFeignClients;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 用本地服务发现和真实 HTTP 请求验证 Alibaba Starter 对 OpenFeign 的 Sentinel 适配。
 *
 * @author Rain
 * @since 6.1.0
 */
class SentinelFeignIT {

    /**
     * Sentinel 按进程保留资源，先验证未启用的场景，再验证启用后出现逻辑服务名和路径模板。
     *
     * @param directory 存放测试专用的应用配置
     * @throws Exception 写入测试配置、启动回环服务或调用失败时
     */
    @Test
    void recordsOutboundTemplateOnlyForExplicitlyEnabledSentinel(@TempDir Path directory) throws Exception {
        // 通过真实配置文件启用，确保默认值计算发生在 Boot 加载配置之后。
        Path yaml = Files.writeString(directory.resolve("application.yml"), "spring.cloud.sentinel.enabled: true\n");
        String enabled = "--spring.config.location=" + yaml.toUri();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/stock/42", exchange -> {
            try (exchange) {
                byte[] body = "ok".getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "text/plain");
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
        });
        server.start();
        try {
            int port = server.getAddress().getPort();
            assertThat(callInventory(port)).isFalse();
            assertThat(callInventory(port, enabled, "--spring.cloud.sentinel.enabled=false")).isFalse();
            assertThat(callInventory(port, enabled, "--feign.sentinel.enabled=false")).isFalse();
            assertThat(callInventory(port, enabled, "--fixture.custom=true")).isFalse();
            assertThat(callInventory(port, enabled)).isTrue();
        } finally {
            server.stop(0);
        }
    }

    /**
     * 启动独立的客户端上下文，确认请求成功后检查 Sentinel 实际采集的出站资源。
     *
     * @param port 库存服务的回环端口
     * @param switches 本次启动使用的 Sentinel 开关
     * @return 是否记录了库存接口的出站模板
     */
    private static boolean callInventory(int port, String... switches) {
        try (var app = new SpringApplicationBuilder(FeignApplication.class).web(WebApplicationType.NONE)
            .properties("spring.application.name=macula-feign-it", "spring.main.banner-mode=off",
                "spring.cloud.nacos.config.enabled=false", "spring.cloud.nacos.discovery.enabled=false",
                "spring.cloud.discovery.client.simple.instances.inventory[0].uri=http://127.0.0.1:" + port)
            .run(switches)) {
            var client = app.getBean(InventoryClient.class);
            var proof = app.getBeanProvider(SentinelResourceProofProvider.class).getIfUnique();
            boolean eligible = proof != null && proof.supports(InventoryClient.class, "GET:http://inventory/stock/{sku}");
            assertThat(client.stock("42")).isEqualTo("ok");
            boolean observed = ClusterBuilderSlot.getClusterNodeMap().keySet().stream().anyMatch(resource ->
                resource.getEntryType() == EntryType.OUT && "GET:http://inventory/stock/{sku}".equals(resource.getName()));
            assertThat(eligible).isEqualTo(observed);
            return observed;
        }
    }

    /**
     * 通过正常的 Boot 启动流程加载 Starter 和指定的 Feign 客户端。
     *
     * @since 6.1.0
     */
    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    @EnableFeignClients(clients = InventoryClient.class)
    static class FeignApplication {
    }

    /**
     * 仅在库存客户端的子容器覆盖构建器，不影响其他测试上下文。
     *
     * @since 6.1.0
     */
    static class CustomBuilder {
        /** 让真实调用绕开 Sentinel，验证目录不会依据全局开关误判。 */
        @Bean
        @ConditionalOnProperty(name = "fixture.custom", havingValue = "true")
        Feign.Builder plainBuilder() {
            return Feign.builder();
        }
    }

    /**
     * 使用逻辑服务名访问本地库存服务。
     *
     * @since 6.1.0
     */
    @FeignClient(name = "inventory", configuration = CustomBuilder.class)
    public interface InventoryClient {

        /**
         * 按商品编码查询库存，资源名应始终使用路径模板。
         *
         * @param sku 商品编码
         * @return 库存服务响应
         */
        @GetMapping("/stock/{sku}")
        String stock(@PathVariable("sku") String sku);
    }
}
