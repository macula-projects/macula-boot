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

package dev.macula.boot.starter.cloud.gateway.bff;

import java.util.concurrent.CountDownLatch;

/**
 * 在测试 classpath 启动两个本地网关和浏览器演示所需的 IAM/API fixture。
 *
 * @author Macula
 * @since 6.1.0
 */
public final class BffDemoManual {

    /** 工具类无需实例化。 */
    private BffDemoManual() {
    }

    /** 从环境读取测试秘密并启动同源演示后端。 */
    public static void main(String[] args) throws Exception {
        String secret = System.getenv("MACULA_BFF_DEMO_SECRET");
        if (secret == null || !secret.matches("[A-Za-z0-9_-]+") || System.getenv("MACULA_BFF_REDIS_PORT") == null) {
            throw new IllegalArgumentException("Set MACULA_BFF_DEMO_SECRET and MACULA_BFF_REDIS_PORT");
        }
        String origin = "https://localhost:5443";
        String config = System.getProperty("macula.bff.demo.config");
        if (config == null) {
            throw new IllegalArgumentException("Set -Dmacula.bff.demo.config to the demo application directory");
        }
        String[] options = {"--spring.profiles.active=bff-demo",
                "--spring.config.additional-location=" + java.nio.file.Path.of(config).toAbsolutePath().toUri()};
        try (var iam = new BffTestAuthorizationServer(5491, secret);
                var first = BffGatewayIT.gateway(iam, "bff-demo", 5492, origin, secret, options);
                var second = BffGatewayIT.gateway(iam, "bff-demo", 5493, origin, secret, options)) {
            new CountDownLatch(1).await();
        }
    }
}
