/*
 * Copyright (c) 2023 Macula
 *   macula.dev, China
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

import io.swagger.v3.oas.annotations.Hidden;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code SpringDocApplication} is
 *
 * @author rain
 * @since 2022/7/5 19:17
 */
@SpringBootApplication
public class SpringDocApplication {

    /**
     * 启动文档集成测试应用。
     *
     * @param args 应用属性
     */
    public static void main(String[] args) {
        SpringApplication.run(SpringDocApplication.class, args);
    }

    /**
     * 为集成测试提供确定的业务 Bearer 身份，并拒绝其他测试令牌。
     *
     * @return 测试 JWT 解码器
     */
    @Bean
    JwtDecoder testJwtDecoder() {
        return token -> {
            if (!"business-test-token".equals(token)) {
                throw new BadJwtException("Invalid test token");
            }
            return Jwt.withTokenValue(token).header("alg", "test").subject("business-user").build();
        };
    }

    /**
     * 用普通映射和隐藏映射校验 Springdoc 发现边界。
     *
     * @since 6.1.0
     */
    @RestController
    static class DiscoveryController {

        /**
         * 返回常规接口测试值。
         *
         * @return 测试响应
         */
        @GetMapping("/plain")
        String plain() {
            return "plain";
        }

        /**
         * 返回不应进入 OpenAPI 的测试值。
         *
         * @return 测试响应
         */
        @Hidden
        @GetMapping("/hidden")
        String hidden() {
            return "hidden";
        }
    }
}
