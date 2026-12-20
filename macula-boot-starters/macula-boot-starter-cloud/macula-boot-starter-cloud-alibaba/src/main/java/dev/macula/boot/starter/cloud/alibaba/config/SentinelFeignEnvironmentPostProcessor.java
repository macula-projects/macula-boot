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

import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.util.ClassUtils;

import java.util.Map;

/**
 * 为显式启用 Sentinel 的 Alibaba 应用补充 OpenFeign 适配默认值。
 *
 * @author Rain
 * @since 6.1.0
 */
public final class SentinelFeignEnvironmentPostProcessor implements EnvironmentPostProcessor {

    private static final String SENTINEL_ENABLED = "spring.cloud.sentinel.enabled";
    private static final String FEIGN_SENTINEL_ENABLED = "feign.sentinel.enabled";

    /**
     * 配置加载后仅补充缺省开关，保留应用的显式设置。由 Alibaba 的自动配置选择 Builder，
     * 使应用自定义的 Feign.Builder 仍然优先。
     *
     * @param environment 当前应用环境
     * @param application 提供实际应用类加载器的启动入口
     */
    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        // Alibaba 的 Sentinel 总开关缺省时也会生效，只有显式启用才应改变原有 Feign 调用链。
        if (!"true".equalsIgnoreCase(environment.getProperty(SENTINEL_ENABLED))
            || environment.containsProperty(FEIGN_SENTINEL_ENABLED)) {
            return;
        }
        ClassLoader loader = application.getClassLoader();
        if (!ClassUtils.isPresent("feign.Feign", loader)
            || !ClassUtils.isPresent("org.springframework.cloud.openfeign.FeignClientFactory", loader)
            || !ClassUtils.isPresent("com.alibaba.csp.sentinel.SphU", loader)
            || !ClassUtils.isPresent("com.alibaba.cloud.sentinel.feign.SentinelFeign", loader)) {
            return;
        }
        environment.getPropertySources().addLast(
            new MapPropertySource("maculaSentinelFeignDefaults", Map.of(FEIGN_SENTINEL_ENABLED, true)));
    }
}
