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

package dev.macula.boot.starter.springdoc.config;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.config.ConfigDataEnvironmentPostProcessor;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Lazy;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.Environment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.util.Assert;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.handler.MappedInterceptor;
import org.springframework.web.servlet.resource.ResourceHttpRequestHandler;

import java.util.Map;

/**
 * 仅在独立管理端口认证装配后启用 OpenAPI 和可选的 Swagger UI。
 *
 * @author Rain
 * @since 6.1.0
 */
@AutoConfiguration
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class SpringdocManagementAutoConfiguration {

    private static final String MANAGEMENT_AUTH = "macula.security.management.enabled";
    private static final String API_DOCS = "springdoc.api-docs.enabled";
    private static final String SWAGGER_UI = "springdoc.swagger-ui.enabled";
    private static final String MANAGEMENT_PORT_MODE = "springdoc.use-management-port";
    private static final String SHOW_ACTUATOR = "springdoc.show-actuator";
    private static final String MANAGEMENT_CHAIN = "managementSecurityFilterChain";

    /**
     * 启动监听前核对生效配置及独立管理安全链，防止仅打开认证开关就暴露管理文档。
     *
     * @param context 应用上下文
     * @param environment 生效配置
     * @return 安全装配检查
     */
    @Bean
    @Lazy(false)
    SmartInitializingSingleton springdocManagementGuard(ConfigurableApplicationContext context, Environment environment) {
        return () -> {
            boolean docs = environment.getProperty(API_DOCS, Boolean.class, true);
            boolean ui = environment.getProperty(SWAGGER_UI, Boolean.class, true);
            boolean management = environment.getProperty(MANAGEMENT_AUTH, Boolean.class, false);
            if (docs || ui) {
                Assert.state(management && environment.getProperty(MANAGEMENT_PORT_MODE, Boolean.class, false)
                        && !environment.getProperty(SHOW_ACTUATOR, Boolean.class, false)
                        && context.containsBean(MANAGEMENT_CHAIN),
                    "Springdoc requires the independent management security chain");
            }
        };
    }

    /**
     * Springdoc 在两个 MVC 上下文中均注册 UI 资源，仅允许管理监听器提供这些文件。
     *
     * @param environment 应用环境
     * @return 限定 Swagger 静态资源的拦截器
     */
    @Bean
    @ConditionalOnProperty(name = SWAGGER_UI, havingValue = "true")
    MappedInterceptor swaggerResourceGuard(Environment environment) {
        int port = environment.getRequiredProperty("management.server.port", Integer.class);
        String base = environment.getProperty("management.endpoints.web.base-path", "/actuator").replaceAll("/+$", "");
        String[] paths = {base + "/swagger-ui/**", "/webjars/swagger-ui/**", "/swagger-ui/**"};
        return new MappedInterceptor(paths, new HandlerInterceptor() {
            /** 以实际监听端口区分管理请求，避免影响同路径的业务控制器。 */
            @Override
            public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
                if (handler instanceof ResourceHttpRequestHandler && request.getLocalPort() != port) {
                    response.setStatus(HttpServletResponse.SC_NOT_FOUND);
                    return false;
                }
                return true;
            }
        });
    }

    /**
     * 在 Springdoc 读取条件之前配置安全默认值，并关闭历史配置留下的业务端口文档。
     *
     * @since 6.1.0
     */
    public static final class Defaults implements EnvironmentPostProcessor, Ordered {

        /**
         * 读取部署模式并设置对应的 Springdoc 端点开关。
         *
         * @param environment 应用环境
         * @param application 启动应用
         */
        @Override
        public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
            boolean management = environment.getProperty(MANAGEMENT_AUTH, Boolean.class, false);
            boolean ui = management && environment.getProperty(API_DOCS, Boolean.class, true)
                && environment.getProperty(SWAGGER_UI, Boolean.class, false);
            environment.getPropertySources().addFirst(new MapPropertySource("maculaSpringdocSafety", Map.of(
                MANAGEMENT_PORT_MODE, true, SWAGGER_UI, ui, SHOW_ACTUATOR, false)));
            if (!management) {
                environment.getPropertySources().addFirst(
                    new MapPropertySource("maculaSpringdocDisabled", Map.of(API_DOCS, false)));
            }
        }

        /**
         * 在 ConfigData 和外部部署属性加载后读取模式。
         *
         * @return 配置读取顺序
         */
        @Override
        public int getOrder() {
            return ConfigDataEnvironmentPostProcessor.ORDER + 1;
        }
    }
}
