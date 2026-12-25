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

import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.actuate.endpoint.web.annotation.WebEndpoint;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.context.annotation.Conditional;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.type.AnnotatedTypeMetadata;
import org.springframework.util.Assert;
import org.springframework.util.ClassUtils;
import org.springframework.util.StringUtils;

import java.util.List;

/**
 * 仅向已启用独立管理安全链的应用注册只读配置端点。
 *
 * @author Rain
 * @since 6.1.0
 */
@AutoConfiguration(afterName = "dev.macula.boot.starter.security.config.ManagementSecurityAutoConfiguration")
@ConditionalOnClass(WebEndpoint.class)
@ConditionalOnBean(name = "managementSecurityFilterChain")
@ConditionalOnProperty(name = "macula.security.management.enabled", havingValue = "true")
public class ApplicationConfigAutoConfiguration {

    /**
     * 只允许读取打包时的固定资源，禁止客户端提供路径或属性选择器。
     *
     * @param environment 当前应用的运行环境
     * @return 受管理链保护的端点
     */
    @Bean
    @ConditionalOnMissingBean
    ApplicationConfigEndpoint applicationConfigEndpoint(ConfigurableEnvironment environment) {
        requireDedicatedPort(environment);
        return new ApplicationConfigEndpoint(environment, new ClassPathResource("application.yml"));
    }

    /** 仅配置管理身份并显式曝光后装配。无法确定唯一应用启动类时保留连接查询，拒绝脚本读取。 */
    @Bean
    @ConditionalOnMissingBean
    @Conditional(MiddlewareEnabled.class)
    MiddlewareConfigEndpoint middlewareConfigEndpoint(ConfigurableEnvironment environment, ListableBeanFactory beans) {
        requireDedicatedPort(environment);
        String[] names = beans.getBeanNamesForAnnotation(SpringBootConfiguration.class);
        Class<?> application = names.length == 1 ? beans.getType(names[0]) : null;
        return new MiddlewareConfigEndpoint(environment, application == null ? null : ClassUtils.getUserClass(application));
    }

    /** 即使另一个端点被用户 Bean 替换，也要独立校验监听端口。 */
    private void requireDedicatedPort(ConfigurableEnvironment environment) {
        int port = environment.getProperty("management.server.port", Integer.class, -1);
        Assert.state(port > 0 && port != environment.getProperty("server.port", Integer.class, 8080),
            "Configuration diagnostics require a dedicated management port");
    }

    /**
     * 中间件连接含凭据，必须同时配置管理身份并在曝光列表中明确列出端点。
     *
     * @since 6.1.0
     */
    static final class MiddlewareEnabled implements Condition {
        /** 排除项优先，缺少管理账号、切断访问或未显式曝光均不注册。 */
        @Override
        public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
            var env = context.getEnvironment();
            var binder = Binder.get(env);
            String prefix = "management.endpoints.web.exposure.";
            String id = MiddlewareConfigEndpoint.ID;
            List<String> excluded = binder.bind(prefix + "exclude", Bindable.listOf(String.class)).orElse(List.of());
            return !excluded.contains("*") && !excluded.contains(id)
                && !"none".equalsIgnoreCase(env.getProperty("management.endpoint." + id + ".access"))
                && binder.bind(prefix + "include", Bindable.listOf(String.class)).orElse(List.of()).contains(id)
                && StringUtils.hasText(binder.bind("macula.security.management.username", String.class).orElse(null))
                && StringUtils.hasText(binder.bind("macula.security.management.password", String.class).orElse(null));
        }
    }
}
