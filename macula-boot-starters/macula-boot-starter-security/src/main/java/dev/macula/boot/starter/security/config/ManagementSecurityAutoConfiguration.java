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

package dev.macula.boot.starter.security.config;

import dev.macula.boot.security.EnvironmentValueMask;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.actuate.autoconfigure.web.server.ManagementServerProperties;
import org.springframework.boot.actuate.endpoint.SanitizingFunction;
import org.springframework.boot.actuate.endpoint.Show;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.health.autoconfigure.actuate.endpoint.HealthEndpointProperties;
import org.springframework.boot.security.autoconfigure.actuate.web.servlet.EndpointRequest;
import org.springframework.context.annotation.Bean;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.core.env.Environment;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.util.Assert;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.util.Objects;

/**
 * 在独立 Servlet 管理端口装配服务身份，业务端口仍使用应用自身的安全链。
 *
 * @author Rain
 * @since 6.1.0
 */
@AutoConfiguration
@ConditionalOnClass({ManagementServerProperties.class, EndpointRequest.class})
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnProperty(name = "macula.security.management.enabled", havingValue = "true")
@EnableConfigurationProperties({ManagementSecurityProperties.class, ManagementServerProperties.class,
    HealthEndpointProperties.class})
public class ManagementSecurityAutoConfiguration {

    // 管理端口要先于 IAM 和其他应用的业务链匹配。
    private static final int MANAGEMENT_SECURITY_ORDER = Ordered.HIGHEST_PRECEDENCE;
    private static final int DEFAULT_SERVER_PORT = 8080;
    private static final int MAX_BCRYPT_PASSWORD_BYTES = 72;
    private static final String OPENAPI = "openapi";
    private static final String HEALTH = "health";
    private static final String OPENAPI_AUTHORITY = "management:openapi";
    private static final String MONITOR_AUTHORITY = "management:monitor";
    private static final String MIDDLEWARE_AUTHORITY = "management:middleware";

    /**
     * 只处理系统环境原值，其他来源和占位符解析结果必须完全遮蔽。
     *
     * @return Actuator 环境值脱敏函数
     */
    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE)
    public static SanitizingFunction managementEnvironmentSanitizer() {
        return data -> {
            if (!(data.getPropertySource() instanceof SystemEnvironmentPropertySource source)
                || !StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME.equals(source.getName())
                || !(data.getValue() instanceof String value)
                || !Objects.equals(value, source.getSource().get(data.getKey()))) {
                return data.withSanitizedValue();
            }
            // 管理凭据可读取实际连接，env 不能返回任何凭据片段。
            String name = data.getKey().replace("_", "").replace("-", "").replace(".", "");
            if ("MACULASECURITYMANAGEMENTPASSWORD".equalsIgnoreCase(name)
                || "MACULASECURITYMANAGEMENTUSERNAME".equalsIgnoreCase(name)) {
                return data.withSanitizedValue();
            }
            return data.withValue(EnvironmentValueMask.display(data.getKey(), value));
        };
    }

    /**
     * 仅接管独立管理监听端口，显式启用的 Swagger UI 沿用文档只读权限。专用 Provider 不进入全局认证配置。
     *
     * @param http HTTP 安全配置
     * @param properties 专用服务身份
     * @param management 管理监听配置
     * @param healthProperties 健康端点及分组的展示设置
     * @param environment 应用环境
     * @return 管理端口安全链
     * @throws Exception 安全配置无法创建时
     */
    @Bean
    @Order(MANAGEMENT_SECURITY_ORDER)
    SecurityFilterChain managementSecurityFilterChain(HttpSecurity http, ManagementSecurityProperties properties,
                                                      ManagementServerProperties management, HealthEndpointProperties healthProperties,
                                                      Environment environment)
        throws Exception {
        Integer port = management.getPort();
        int serverPort = environment.getProperty("server.port", Integer.class, DEFAULT_SERVER_PORT);
        Assert.state(port != null && port > 0 && port <= 65535 && port != serverPort,
            () -> "Management authentication requires a fixed port different from server.port"
                + " (management.server.port=" + port + ", server.port=" + serverPort + ")");
        // 由管理监听器决定传输协议，启用 TLS 时禁止明文访问。
        boolean requireTls = management.getSsl() != null && management.getSsl().isEnabled();

        Assert.state(healthProperties.getShowDetails() == Show.NEVER
                && hidden(healthProperties.getShowComponents())
                && healthProperties.getGroup().values().stream()
                    .allMatch(group -> hidden(group.getShowDetails()) && hidden(group.getShowComponents())),
            "Management health endpoints must hide details and components");

        var encoder = new BCryptPasswordEncoder();
        var identity = account(properties.username(), properties.password(), encoder);
        var provider = new DaoAuthenticationProvider(new InMemoryUserDetailsManager(identity));
        provider.setPasswordEncoder(encoder);

        var documents = environment.getProperty("springdoc.swagger-ui.enabled", Boolean.class, false)
            ? EndpointRequest.to(OPENAPI, "swagger-ui") : EndpointRequest.to(OPENAPI);
        var health = EndpointRequest.to(HEALTH);
        var middleware = EndpointRequest.to("middlewareconfig");
        var monitoring = EndpointRequest.to("prometheus", "metrics", "logfile", "threaddump", "env",
            "sentinelruntime", "applicationconfig", "dependencies");
        return http
            // 使用容器实际监听端口，不信任 Host 或代理头。
            .securityMatcher(request -> request.getLocalPort() == port)
            .authenticationManager(new ProviderManager(provider))
            .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .requestCache(AbstractHttpConfigurer::disable)
            // Actuator env 通过 Servlet isUserInRole 判断权限，管理身份直接使用专用权限名。
            .servletApi(api -> api.rolePrefix(""))
            .httpBasic(Customizer.withDefaults())
            .authorizeHttpRequests(authorize -> authorize
                .requestMatchers(request -> requireTls && !request.isSecure()).denyAll()
                .requestMatchers(request -> isGet(request) && documents.matches(request)).hasAuthority(OPENAPI_AUTHORITY)
                // 仍须显式暴露中间件端点，仅允许 GET。
                .requestMatchers(request -> isGet(request) && middleware.matches(request)).hasAuthority(MIDDLEWARE_AUTHORITY)
                .requestMatchers(request -> properties.anonymousHealth() && isGet(request) && health.matches(request))
                    .permitAll()
                .requestMatchers(request -> isGet(request) && (health.matches(request) || monitoring.matches(request)))
                    .hasAuthority(MONITOR_AUTHORITY)
                .anyRequest().denyAll())
            .build();
    }

    /**
     * 检查健康展示是否关闭或继承已关闭的默认值。
     *
     * @param setting 展示选项
     * @return 是否隐藏
     */
    private boolean hidden(Show setting) {
        return setting == null || setting == Show.NEVER;
    }

    /**
     * 创建专用服务身份，凭据仅以 BCrypt 摘要进入认证存储。
     *
     * @param username 专用用户名
     * @param password 注入的密码
     * @param encoder 管理身份编码器
     * @return 已编码凭据的服务身份
     */
    private UserDetails account(String username, String password, BCryptPasswordEncoder encoder) {
        Assert.state(StringUtils.hasText(username) && !username.contains(":") && !username.contains("${")
                && StringUtils.hasText(password) && !password.contains("${")
                && password.getBytes(StandardCharsets.UTF_8).length <= MAX_BCRYPT_PASSWORD_BYTES,
            "Invalid management account credentials");
        return User.withUsername(username).password(encoder.encode(password))
            .authorities(OPENAPI_AUTHORITY, MONITOR_AUTHORITY, MIDDLEWARE_AUTHORITY).build();
    }

    /**
     * 限制服务身份只执行指定端点的 GET 操作。
     *
     * @param request 管理请求
     * @return 是否为 GET
     */
    private boolean isGet(HttpServletRequest request) {
        return HttpMethod.GET.matches(request.getMethod());
    }
}
