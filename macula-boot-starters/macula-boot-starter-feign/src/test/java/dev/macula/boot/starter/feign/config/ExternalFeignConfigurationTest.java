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

package dev.macula.boot.starter.feign.config;


import dev.macula.boot.starter.feign.external.ExternalFeignClient;
import dev.macula.boot.starter.feign.external.ExternalFeignException;
import dev.macula.boot.starter.feign.external.ExternalOperation;
import okhttp3.OkHttpClient;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.cloud.openfeign.support.SpringMvcContract;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.io.IOException;
import java.net.URI;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 不加载 Sentinel 验证第三方 Feign 的目标校验、参数隔离及错误边界。
 *
 * @author Rain
 * @since 6.1.0
 */
class ExternalFeignConfigurationTest {

    /**
     * 使用合成请求参数检查异常投影。
     *
     * @since 6.1.0
     */
    @FeignClient(name = "fixture", url = "https://fixture.invalid", configuration = ExternalFeignConfiguration.class)
    interface Api {
        /** 固定调用。 */
        @GetMapping("/read")
        @ExternalOperation("fixture.read")
        String read(@RequestParam("key") String key);

        /** 负例，尝试向动态地址发送。 */
        @GetMapping("/read")
        @ExternalOperation("fixture.redirect")
        String redirect(URI uri);
    }

    /** 新重载的默认实现保留原来的函数式策略，只执行一次。 */
    @Test
    void preservesCustomProtection() throws Throwable {
        var calls = new AtomicInteger();
        ExternalFeignConfiguration.Protection legacy = (operation, call) -> {
            assertThat(operation).isEqualTo("fixture.read");
            calls.incrementAndGet();
            return call.execute();
        };
        assertThat(legacy.invoke("fixture.read", Api.class.getMethod("read", String.class), () -> "ok")).isEqualTo("ok");
        assertThat(calls).hasValue(1);
    }

    /** 在默认配置中即拦截越界目标并裁剪连接异常。 */
    @Test
    void rejectsDynamicTargetsAndSanitizesTransportFailure() {
        var calls = new AtomicInteger();
        var config = new ExternalFeignConfiguration();
        var transport = new OkHttpClient.Builder().addInterceptor(chain -> {
            calls.incrementAndGet();
            throw new IOException("unexpected " + chain.request().url());
        }).build();
        var builder = config.externalFeignBuilder(new ExternalFeignClient(transport, (name, response) -> ""),
            new DefaultListableBeanFactory().getBeanProvider(ExternalFeignConfiguration.Protection.class));
        var api = builder.contract(new SpringMvcContract()).target(Api.class, "https://fixture.invalid");
        assertThat(config.externalFeignConfigurer().inheritParentConfiguration()).isFalse();
        assertThatThrownBy(() -> api.redirect(URI.create("https://other.invalid")))
            .isInstanceOf(ExternalFeignException.class).hasMessage("REJECTED").hasNoCause();
        assertThatThrownBy(() -> api.redirect(URI.create("https://fixture.invalid/override")))
            .isInstanceOf(ExternalFeignException.class).hasMessage("REJECTED");
        Thread.currentThread().interrupt();
        try {
            assertThatThrownBy(() -> api.read("interrupted")).hasMessage("INTERRUPTED");
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
        assertThat(calls).hasValue(0);
        assertThatThrownBy(() -> api.read("query-secret")).isInstanceOf(ExternalFeignException.class)
            .hasMessage("UNAVAILABLE").hasNoCause().hasNoSuppressedExceptions();
        assertThat(calls).hasValue(1);
    }
}
